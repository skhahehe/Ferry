//! WhatsApp-specific work on iPhone backups:
//!  - export: copy WhatsApp's files out of an unlocked backup into a Ferry archive
//!    (same tar + manifest + root-hash format as the Android app);
//!  - graft: put an archive's WhatsApp files into another iPhone's backup, re-encrypted
//!    with that backup's own keys, ready to restore onto that iPhone.

use crate::backup::{self, FileRecord, IosBackup, FLAG_DIR, FLAG_FILE};
use crate::FerryError;
use base64::Engine;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::io::{self, BufWriter, Read, Write};
use std::path::{Path, PathBuf};

pub const MANIFEST_ENTRY: &str = ".ferry_manifest.json";
pub const RECORDS_ENTRY: &str = ".ferry_ios_records.json";
const PREFIX: &str = "WhatsApp-iOS";
/// Just under 4 GiB, so FAT32 drives work.
const PART_LIMIT: u64 = 3_900 * 1024 * 1024;

/// Which WhatsApp. Business uses a different app ID.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum WhatsAppApp {
    Messenger,
    Business,
}

impl WhatsAppApp {
    pub fn bundle_id(self) -> &'static str {
        match self {
            WhatsAppApp::Messenger => "net.whatsapp.WhatsApp",
            WhatsAppApp::Business => "net.whatsapp.WhatsAppSMB",
        }
    }

    /// App container, shared group container and extensions all belong to WhatsApp.
    pub fn owns(self, domain: &str) -> bool {
        let Some((_, id)) = domain.split_once('-') else { return false };
        let base = self.bundle_id();
        id == base || id.starts_with(&format!("{base}.")) || id.starts_with(&format!("group.{base}."))
    }
}

// Same JSON shape as the Android app's manifest, so one verifier reads both.
#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct FileHashRecord {
    pub path: String,
    pub size: u64,
    pub sha256: String,
}

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct VerificationManifest {
    pub format: u32,
    pub package_name: String,
    pub created_at_millis: u64,
    pub file_count: u64,
    pub total_bytes: u64,
    pub files: Vec<FileHashRecord>,
    pub root_hash: String,
}

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
struct IosRecord {
    domain: String,
    relative_path: String,
    flags: i64,
    blob: String,
}

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
struct IosRecords {
    format: u32,
    bundle_id: String,
    source_device: String,
    source_ios: String,
    records: Vec<IosRecord>,
}

/// Sidecar next to the archive, matching the Android drive backup's ferry.json.
#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct ArchiveInfo {
    pub format: u32,
    pub platform: String,
    pub app_package: String,
    pub created_at_millis: u64,
    pub total_bytes: u64,
    pub file_count: u64,
    pub root_hash: String,
    pub gzip: bool,
    pub parts: Vec<String>,
    pub source_device: String,
    pub source_ios: String,
}

/// One hash over every file in path order. Identical to the Android app's `Hashing.rootHash`.
pub fn root_hash(records: &[FileHashRecord]) -> String {
    let mut sorted: Vec<&FileHashRecord> = records.iter().collect();
    sorted.sort_by(|a, b| a.path.cmp(&b.path));
    let mut h = Sha256::new();
    for r in sorted {
        h.update(format!("{}\0{}\0{}\n", r.path, r.size, r.sha256).as_bytes());
    }
    hex::encode(h.finalize())
}

fn now_millis() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}

struct HashingReader<R: Read> {
    inner: R,
    hash: Sha256,
    count: u64,
}

impl<R: Read> Read for HashingReader<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let n = self.inner.read(buf)?;
        self.hash.update(&buf[..n]);
        self.count += n as u64;
        Ok(n)
    }
}

/// Writes `name`, or `name.001`, `name.002`… once the first part fills up.
struct SplitWriter {
    dir: PathBuf,
    base: String,
    parts: Vec<String>,
    current: Option<BufWriter<File>>,
    written: u64,
}

impl SplitWriter {
    fn new(dir: &Path, base: &str) -> Self {
        Self { dir: dir.to_path_buf(), base: base.to_string(), parts: Vec::new(), current: None, written: 0 }
    }

    fn next(&mut self) -> io::Result<()> {
        if let Some(mut w) = self.current.take() {
            w.flush()?;
        }
        if self.parts.len() == 1 {
            let first = format!("{}.001", self.base);
            fs::rename(self.dir.join(&self.base), self.dir.join(&first))?;
            self.parts[0] = first;
        }
        let name = if self.parts.is_empty() { self.base.clone() } else { format!("{}.{:03}", self.base, self.parts.len() + 1) };
        self.current = Some(BufWriter::with_capacity(1 << 20, File::create(self.dir.join(&name))?));
        self.parts.push(name);
        self.written = 0;
        Ok(())
    }

    fn finish(mut self) -> io::Result<Vec<String>> {
        if self.current.is_none() {
            self.next()?;
        }
        if let Some(mut w) = self.current.take() {
            w.flush()?;
            w.get_ref().sync_all()?;
        }
        Ok(self.parts)
    }
}

impl Write for SplitWriter {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        if self.current.is_none() || self.written >= PART_LIMIT {
            self.next()?;
        }
        let n = (buf.len() as u64).min(PART_LIMIT - self.written) as usize;
        let w = self.current.as_mut().expect("opened above").write(&buf[..n])?;
        self.written += w as u64;
        Ok(w)
    }

    fn flush(&mut self) -> io::Result<()> {
        if let Some(w) = self.current.as_mut() {
            w.flush()?;
        }
        Ok(())
    }
}

/// Exports WhatsApp from an unlocked backup into `out_dir/<folder>/`. Returns the folder.
pub fn export(
    backup: &IosBackup,
    app: WhatsAppApp,
    out_dir: &Path,
    progress: &dyn Fn(u64, u64),
) -> Result<(PathBuf, ArchiveInfo), FerryError> {
    let records = backup.records(|d| app.owns(d))?;
    let files: Vec<&FileRecord> = records.iter().filter(|r| r.flags == FLAG_FILE).collect();
    if files.is_empty() {
        return Err(FerryError::NotFound { detail: format!("This backup has no {} data.", app_label(app)) });
    }
    let total: u64 = files.iter().map(|r| backup::parse_meta(&r.blob).map(|m| m.size).unwrap_or(0)).sum();

    let stamp = now_millis();
    let folder = out_dir.join(format!("Ferry_iPhone_Backup_{}", stamp / 1000));
    fs::create_dir_all(&folder)?;
    let base = "whatsapp_ios.tar";
    let mut tar = tar::Builder::new(SplitWriter::new(&folder, base));
    tar.mode(tar::HeaderMode::Deterministic);

    // 1. The iPhone's own record for every file, so a restore can recreate them exactly.
    let ios_records = IosRecords {
        format: 1,
        bundle_id: app.bundle_id().into(),
        source_device: backup.summary.device_name.clone(),
        source_ios: backup.summary.product_version.clone(),
        records: records
            .iter()
            .filter(|r| r.flags == FLAG_FILE || r.flags == FLAG_DIR)
            .map(|r| IosRecord {
                domain: r.domain.clone(),
                relative_path: r.relative_path.clone(),
                flags: r.flags,
                blob: base64::engine::general_purpose::STANDARD.encode(&r.blob),
            })
            .collect(),
    };
    append_bytes(&mut tar, RECORDS_ENTRY, &serde_json::to_vec(&ios_records)?)?;

    // 2. Directories, then files, decrypted and fingerprinted as they stream through.
    for r in records.iter().filter(|r| r.flags == FLAG_DIR) {
        let mut h = tar::Header::new_gnu();
        h.set_entry_type(tar::EntryType::Directory);
        h.set_size(0);
        h.set_mode(0o755);
        tar.append_data(&mut h, format!("{PREFIX}/{}/{}/", r.domain, r.relative_path), io::empty())?;
    }
    let mut hashes = Vec::with_capacity(files.len());
    let mut done = 0u64;
    for r in &files {
        let (reader, size) = backup.open_file(r)?;
        let mut hr = HashingReader { inner: reader, hash: Sha256::new(), count: 0 };
        let mut h = tar::Header::new_gnu();
        h.set_size(size);
        h.set_mode(0o644);
        let path = format!("{PREFIX}/{}/{}", r.domain, r.relative_path);
        tar.append_data(&mut h, &path, &mut hr)?;
        if hr.count != size {
            return Err(FerryError::Corrupt { detail: format!("{path} ended early") });
        }
        hashes.push(FileHashRecord { path, size, sha256: hex::encode(hr.hash.finalize()) });
        done += size;
        progress(done, total);
    }

    // 3. The manifest last, exactly like the Android archives.
    let manifest = VerificationManifest {
        format: 1,
        package_name: app.bundle_id().into(),
        created_at_millis: stamp,
        file_count: hashes.len() as u64,
        total_bytes: done,
        root_hash: root_hash(&hashes),
        files: hashes,
    };
    append_bytes(&mut tar, MANIFEST_ENTRY, &serde_json::to_vec(&manifest)?)?;
    let parts = tar.into_inner()?.finish()?;

    let info = ArchiveInfo {
        format: 1,
        platform: "ios".into(),
        app_package: app.bundle_id().into(),
        created_at_millis: stamp,
        total_bytes: manifest.total_bytes,
        file_count: manifest.file_count,
        root_hash: manifest.root_hash.clone(),
        gzip: false,
        parts: parts.clone(),
        source_device: backup.summary.device_name.clone(),
        source_ios: backup.summary.product_version.clone(),
    };
    fs::write(folder.join("ferry.json"), serde_json::to_vec_pretty(&info)?)?;
    let mut listing = format!("# Ferry iPhone backup of {}\n# ROOT_HASH {}\n# Check after extracting: sha256sum -c manifest.sha256\n", app.bundle_id(), manifest.root_hash);
    for f in &manifest.files {
        listing.push_str(&format!("{}  {}\n", f.sha256, f.path));
    }
    fs::write(folder.join("manifest.sha256"), listing)?;
    fs::write(folder.join("RESTORE_INSTRUCTIONS.txt"), restore_guide(app, &parts))?;
    Ok((folder, info))
}

fn append_bytes<W: Write>(tar: &mut tar::Builder<W>, name: &str, data: &[u8]) -> io::Result<()> {
    let mut h = tar::Header::new_gnu();
    h.set_size(data.len() as u64);
    h.set_mode(0o644);
    tar.append_data(&mut h, name, data)
}

fn app_label(app: WhatsAppApp) -> &'static str {
    match app {
        WhatsAppApp::Messenger => "WhatsApp",
        WhatsAppApp::Business => "WhatsApp Business",
    }
}

fn restore_guide(app: WhatsAppApp, parts: &[String]) -> String {
    let join = if parts.len() > 1 { format!("\nThis backup is in {} parts. Ferry joins them for you.\n", parts.len()) } else { String::new() };
    format!(
        "FERRY BACKUP OF {label} FROM AN IPHONE\n\n\
         This folder holds your {label} chats and media, with a fingerprint of every file.\n{join}\n\
         TO PUT IT ON AN IPHONE\n  \
         1. Install {label} on that iPhone from the App Store. Don't open it.\n  \
         2. Turn off Find My on that iPhone for a few minutes (Settings › your name › Find My).\n  \
         3. Open Ferry on your computer, connect the iPhone with a cable, choose Restore,\n     \
            and pick this folder. Ferry backs the iPhone up first, adds your chats, and restores.\n  \
         4. When it restarts, open {label} and verify the same phone number.\n\n\
         To just look at the files: extract whatsapp_ios.tar with any archive tool.\n",
        label = app_label(app),
    )
}

// ───────────────────────────── Graft ─────────────────────────────

#[derive(Clone, Debug, uniffi::Record)]
pub struct GraftReport {
    pub files: u64,
    pub bytes: u64,
    pub removed_old_files: u64,
    pub root_hash: String,
}

fn staged_path(target: &IosBackup, file_id: &str) -> PathBuf {
    let mut p = target.content_path(file_id).into_os_string();
    p.push(".ferry-new");
    PathBuf::from(p)
}

/// Reads an archive folder's ferry.json.
pub fn read_info(folder: &Path) -> Result<ArchiveInfo, FerryError> {
    let data = fs::read(folder.join("ferry.json")).map_err(|_| FerryError::NotFound { detail: "That folder isn't a Ferry iPhone backup.".into() })?;
    let info: ArchiveInfo = serde_json::from_slice(&data)?;
    if info.platform != "ios" {
        return Err(FerryError::NotFound { detail: "That's an Android backup. Restore it with the Ferry app on Android.".into() });
    }
    Ok(info)
}

/// Puts the archive's WhatsApp into `target` (an unlocked backup of the destination
/// iPhone), replacing any WhatsApp data already there. Files are checked against the
/// archive's manifest as they're written; the backup's index is only saved if every one
/// matches, so a damaged archive leaves `target` unchanged.
pub fn graft(folder: &Path, target: &IosBackup, progress: &dyn Fn(u64, u64)) -> Result<GraftReport, FerryError> {
    let info = read_info(folder)?;
    let mut reader: Box<dyn Read> = Box::new(io::empty());
    for p in &info.parts {
        let f = File::open(folder.join(p)).map_err(|_| FerryError::NotFound { detail: format!("Part {p} is missing from the backup folder.") })?;
        reader = Box::new(reader.chain(io::BufReader::with_capacity(1 << 20, f)));
    }
    let app = if info.app_package == WhatsAppApp::Business.bundle_id() { WhatsAppApp::Business } else { WhatsAppApp::Messenger };

    let mut db = target.db()?;
    let old: Vec<FileRecord> = target.records(|d| app.owns(d))?;
    let tx = db.transaction()?;
    tx.execute_batch("CREATE TEMP TABLE IF NOT EXISTS ferry_old(fileID TEXT PRIMARY KEY)")?;
    for r in &old {
        tx.execute("DELETE FROM Files WHERE fileID = ?1", [&r.file_id])?;
    }

    let mut archive = tar::Archive::new(reader);
    let mut records: Option<HashMap<String, IosRecord>> = None;
    let mut written: Vec<FileHashRecord> = Vec::new();
    let mut new_ids: HashSet<String> = HashSet::new();
    let mut manifest: Option<VerificationManifest> = None;
    let mut done = 0u64;

    for entry in archive.entries()? {
        let mut entry = entry?;
        let path = entry.path()?.to_string_lossy().into_owned();
        if path == RECORDS_ENTRY {
            let mut buf = Vec::new();
            entry.read_to_end(&mut buf)?;
            let r: IosRecords = serde_json::from_slice(&buf)?;
            records = Some(r.records.into_iter().map(|x| (format!("{}/{}", x.domain, x.relative_path), x)).collect());
            continue;
        }
        if path == MANIFEST_ENTRY {
            let mut buf = Vec::new();
            entry.read_to_end(&mut buf)?;
            manifest = Some(serde_json::from_slice(&buf)?);
            continue;
        }
        let recs = records.as_ref().ok_or_else(|| FerryError::Corrupt { detail: "archive is missing its file records".into() })?;
        let key = path.strip_prefix(&format!("{PREFIX}/")).unwrap_or(&path).trim_end_matches('/').to_string();
        let Some(rec) = recs.get(&key) else { continue };
        if !app.owns(&rec.domain) {
            return Err(FerryError::Corrupt { detail: format!("{} isn't WhatsApp data", rec.domain) });
        }
        let blob = base64::engine::general_purpose::STANDARD
            .decode(&rec.blob)
            .map_err(|_| FerryError::Corrupt { detail: "bad file record".into() })?;
        let fid = backup::file_id(&rec.domain, &rec.relative_path);

        if rec.flags == FLAG_DIR || entry.header().entry_type().is_dir() {
            target.insert_record(&tx, &FileRecord { file_id: fid, domain: rec.domain.clone(), relative_path: rec.relative_path.clone(), flags: FLAG_DIR, blob })?;
            continue;
        }

        let meta = backup::parse_meta(&blob)?;
        // Written under a temporary name: the real name may belong to a file the backup
        // still needs if this graft fails. Renamed into place only after every check passes.
        let dest = staged_path(target, &fid);
        fs::create_dir_all(dest.parent().expect("content paths have a parent"))?;
        let mut hr = HashingReader { inner: &mut entry, hash: Sha256::new(), count: 0 };
        let new_blob = match target.keybag() {
            Some(kb) => {
                let mut file_key = [0u8; 32];
                rand::RngCore::fill_bytes(&mut rand::rngs::OsRng, &mut file_key);
                let class = if kb.classes.contains_key(&meta.protection_class) { meta.protection_class } else { 3 };
                let tagged = kb.wrap_tagged(class, &file_key)?;
                let out = BufWriter::with_capacity(1 << 20, File::create(&dest)?);
                let mut w = crate::crypto::EncryptWriter::new(&file_key, out);
                io::copy(&mut hr, &mut w)?;
                w.finish()?.into_inner().map_err(|e| e.into_error())?.sync_data()?;
                backup::with_encryption_key(&blob, Some(&tagged))?
            }
            None => {
                let mut out = BufWriter::with_capacity(1 << 20, File::create(&dest)?);
                io::copy(&mut hr, &mut out)?;
                out.flush()?;
                backup::with_encryption_key(&blob, None)?
            }
        };
        target.insert_record(&tx, &FileRecord { file_id: fid.clone(), domain: rec.domain.clone(), relative_path: rec.relative_path.clone(), flags: FLAG_FILE, blob: new_blob })?;
        new_ids.insert(fid);
        done += hr.count;
        written.push(FileHashRecord { path: path.clone(), size: hr.count, sha256: hex::encode(hr.hash.finalize()) });
        progress(done, info.total_bytes);
    }

    // Check everything before the index is saved.
    let m = manifest.ok_or_else(|| FerryError::Corrupt { detail: "archive has no manifest".into() })?;
    let expected: HashMap<&str, &FileHashRecord> = m.files.iter().map(|f| (f.path.as_str(), f)).collect();
    let bad = written.iter().filter(|w| expected.get(w.path.as_str()).map(|e| e.sha256 != w.sha256 || e.size != w.size).unwrap_or(true)).count();
    let actual_root = root_hash(&written);
    if bad > 0 || written.len() != m.files.len() || actual_root != m.root_hash {
        drop(tx); // rolls back: the index is untouched
        for id in &new_ids {
            let _ = fs::remove_file(staged_path(target, id));
        }
        return Err(FerryError::Verification {
            detail: format!("{} of {} files didn't match their fingerprints, so nothing was changed.", bad.max(1), m.files.len()),
        });
    }
    // Everything checked out: move the new files into place, then save the index.
    for id in &new_ids {
        fs::rename(staged_path(target, id), target.content_path(id))?;
    }
    tx.commit()?;
    drop(db);
    target.save_manifest_db()?;

    // Old WhatsApp files that weren't overwritten are no longer referenced.
    let mut removed = 0;
    for r in old.iter().filter(|r| !new_ids.contains(&r.file_id)) {
        if fs::remove_file(target.content_path(&r.file_id)).is_ok() {
            removed += 1;
        }
    }
    Ok(GraftReport { files: written.len() as u64, bytes: done, removed_old_files: removed, root_hash: actual_root })
}
