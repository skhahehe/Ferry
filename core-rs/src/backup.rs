//! Reading (and, for restores, rewriting) a Finder/iTunes-style iPhone backup folder.
//!
//! Layout: `Info.plist`, `Manifest.plist` (keybag + manifest key), `Manifest.db`
//! (SQLite index: fileID, domain, relativePath, flags, file metadata blob), and each
//! file's contents at `<fileID[0..2]>/<fileID>`, where fileID = SHA1("domain-relativePath").

use crate::crypto;
use crate::keybag::Keybag;
use crate::FerryError;
use plist::{Dictionary, Value};
use rusqlite::{params, Connection, OpenFlags};
use sha1::{Digest, Sha1};
use std::fs::{self, File};
use std::io::{BufReader, Cursor, Read};
use std::path::{Path, PathBuf};

pub const FLAG_FILE: i64 = 1;
pub const FLAG_DIR: i64 = 2;

#[derive(Clone, Debug)]
pub struct FileRecord {
    pub file_id: String,
    pub domain: String,
    pub relative_path: String,
    pub flags: i64,
    pub blob: Vec<u8>,
}

/// What matters inside a file's metadata blob (an NSKeyedArchiver plist of an MBFile).
#[derive(Clone, Debug)]
pub struct FileMeta {
    pub protection_class: u32,
    pub size: u64,
    pub encryption_key: Option<Vec<u8>>,
}

#[derive(Clone, Debug)]
pub struct BackupSummary {
    pub path: PathBuf,
    pub device_name: String,
    pub product_version: String,
    pub udid: String,
    pub encrypted: bool,
    pub last_backup: Option<String>,
}

pub struct IosBackup {
    pub dir: PathBuf,
    pub summary: BackupSummary,
    keybag: Option<Keybag>,
    manifest_key: Option<Vec<u8>>,
    manifest_class_blob: Option<Vec<u8>>,
    /// Plain copy of Manifest.db: the original for unencrypted backups, a decrypted temp copy otherwise.
    db_path: PathBuf,
    _tmp: Option<tempfile::TempDir>,
}

pub fn file_id(domain: &str, relative_path: &str) -> String {
    let mut h = Sha1::new();
    h.update(domain.as_bytes());
    h.update(b"-");
    h.update(relative_path.as_bytes());
    hex::encode(h.finalize())
}

fn read_plist_dict(path: &Path) -> Result<Dictionary, FerryError> {
    Value::from_file(path)
        .map_err(|e| FerryError::Corrupt { detail: format!("{}: {e}", path.display()) })?
        .into_dictionary()
        .ok_or_else(|| FerryError::Corrupt { detail: format!("{} isn't a dictionary", path.display()) })
}

fn s(d: &Dictionary, k: &str) -> Option<String> {
    d.get(k).and_then(|v| v.as_string()).map(|s| s.to_string())
}

/// Lightweight look at a backup folder without unlocking it.
pub fn summarize(dir: &Path) -> Result<BackupSummary, FerryError> {
    let manifest = read_plist_dict(&dir.join("Manifest.plist"))?;
    let info = read_plist_dict(&dir.join("Info.plist")).unwrap_or_default();
    let lockdown = manifest.get("Lockdown").and_then(|v| v.as_dictionary()).cloned().unwrap_or_default();
    Ok(BackupSummary {
        path: dir.to_path_buf(),
        device_name: s(&info, "Device Name").or_else(|| s(&lockdown, "DeviceName")).unwrap_or_else(|| "iPhone".into()),
        product_version: s(&info, "Product Version").or_else(|| s(&lockdown, "ProductVersion")).unwrap_or_default(),
        udid: s(&info, "Unique Identifier")
            .or_else(|| s(&lockdown, "UniqueDeviceID"))
            .unwrap_or_else(|| dir.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default()),
        encrypted: manifest.get("IsEncrypted").and_then(|v| v.as_boolean()).unwrap_or(false),
        last_backup: info.get("Last Backup Date").and_then(|v| v.as_date()).map(|d| d.to_xml_format()),
    })
}

/// Every backup in Apple's default backup folders (or a folder the person picked).
pub fn find_backups(root: &Path) -> Vec<BackupSummary> {
    let mut out = Vec::new();
    if root.join("Manifest.plist").exists() {
        if let Ok(s) = summarize(root) {
            out.push(s);
        }
        return out;
    }
    if let Ok(entries) = fs::read_dir(root) {
        for e in entries.flatten() {
            if e.path().join("Manifest.plist").exists() {
                if let Ok(s) = summarize(&e.path()) {
                    out.push(s);
                }
            }
        }
    }
    out
}

impl IosBackup {
    /// Opens a backup. Encrypted backups need [`IosBackup::unlock`] before anything is read.
    pub fn open(dir: &Path) -> Result<Self, FerryError> {
        let summary = summarize(dir)?;
        let manifest = read_plist_dict(&dir.join("Manifest.plist"))?;
        let (keybag, manifest_class_blob) = if summary.encrypted {
            let kb = manifest
                .get("BackupKeyBag")
                .and_then(|v| v.as_data())
                .ok_or_else(|| FerryError::Corrupt { detail: "encrypted backup without a keybag".into() })?;
            let mk = manifest.get("ManifestKey").and_then(|v| v.as_data()).map(|d| d.to_vec());
            (Some(Keybag::parse(kb)?), mk)
        } else {
            (None, None)
        };
        Ok(Self {
            dir: dir.to_path_buf(),
            summary,
            keybag,
            manifest_key: None,
            manifest_class_blob,
            db_path: dir.join("Manifest.db"),
            _tmp: None,
        })
    }

    pub fn is_unlocked(&self) -> bool {
        self.keybag.is_none() || self.manifest_key.is_some()
    }

    pub fn unlock(&mut self, password: &str) -> Result<(), FerryError> {
        let Some(kb) = self.keybag.as_mut() else { return Ok(()) };
        kb.unlock(password)?;
        let blob = self
            .manifest_class_blob
            .clone()
            .ok_or_else(|| FerryError::Corrupt { detail: "encrypted backup without a manifest key".into() })?;
        let mk = kb.unwrap_tagged(&blob)?;
        let encrypted_db = fs::read(self.dir.join("Manifest.db"))?;
        let plain = crypto::decrypt_all(&mk, &encrypted_db)
            .ok_or_else(|| FerryError::Corrupt { detail: "Manifest.db didn't decrypt".into() })?;
        if !plain.starts_with(b"SQLite format 3\0") {
            return Err(FerryError::WrongPassword);
        }
        let tmp = tempfile::tempdir()?;
        let path = tmp.path().join("Manifest.db");
        fs::write(&path, plain)?;
        self.db_path = path;
        self._tmp = Some(tmp);
        self.manifest_key = Some(mk);
        Ok(())
    }

    fn require_unlocked(&self) -> Result<(), FerryError> {
        if self.is_unlocked() { Ok(()) } else { Err(FerryError::Locked) }
    }

    pub fn keybag(&self) -> Option<&Keybag> {
        self.keybag.as_ref()
    }

    pub fn db(&self) -> Result<Connection, FerryError> {
        self.require_unlocked()?;
        Ok(Connection::open_with_flags(&self.db_path, OpenFlags::SQLITE_OPEN_READ_WRITE)?)
    }

    pub fn records(&self, mut keep: impl FnMut(&str) -> bool) -> Result<Vec<FileRecord>, FerryError> {
        let db = self.db()?;
        let mut stmt = db.prepare("SELECT fileID, domain, relativePath, flags, file FROM Files ORDER BY domain, relativePath")?;
        let rows = stmt.query_map([], |r| {
            Ok(FileRecord {
                file_id: r.get(0)?,
                domain: r.get(1)?,
                relative_path: r.get(2)?,
                flags: r.get(3)?,
                blob: r.get::<_, Option<Vec<u8>>>(4)?.unwrap_or_default(),
            })
        })?;
        let mut out = Vec::new();
        for row in rows {
            let rec = row?;
            if keep(&rec.domain) {
                out.push(rec);
            }
        }
        Ok(out)
    }

    pub fn content_path(&self, file_id: &str) -> PathBuf {
        self.dir.join(&file_id[..2]).join(file_id)
    }

    /// A reader for a file's plain contents, decrypting on the fly if the backup is encrypted.
    pub fn open_file(&self, rec: &FileRecord) -> Result<(Box<dyn Read + Send>, u64), FerryError> {
        self.require_unlocked()?;
        let meta = parse_meta(&rec.blob)?;
        let f = BufReader::with_capacity(256 * 1024, File::open(self.content_path(&rec.file_id))?);
        match (&self.keybag, &meta.encryption_key) {
            (Some(kb), Some(wrapped)) => {
                let key = kb.unwrap_tagged(wrapped)?;
                Ok((Box::new(crypto::DecryptReader::new(f, &key, meta.size)), meta.size))
            }
            _ => {
                let size = fs::metadata(self.content_path(&rec.file_id))?.len();
                Ok((Box::new(f), size))
            }
        }
    }

    /// Writes the (possibly modified) plain Manifest.db back into the backup folder,
    /// encrypting it with this backup's own manifest key.
    pub fn save_manifest_db(&self) -> Result<(), FerryError> {
        let plain = fs::read(&self.db_path)?;
        let out = match &self.manifest_key {
            Some(mk) => crypto::encrypt_all(mk, &plain),
            None => return Ok(()), // unencrypted: we edited it in place
        };
        let tmp = self.dir.join("Manifest.db.ferry-tmp");
        fs::write(&tmp, out)?;
        fs::rename(&tmp, self.dir.join("Manifest.db"))?;
        Ok(())
    }

    pub fn insert_record(&self, db: &Connection, rec: &FileRecord) -> Result<(), FerryError> {
        db.execute(
            "INSERT OR REPLACE INTO Files (fileID, domain, relativePath, flags, file) VALUES (?1, ?2, ?3, ?4, ?5)",
            params![rec.file_id, rec.domain, rec.relative_path, rec.flags, rec.blob],
        )?;
        Ok(())
    }
}

/// Reads ProtectionClass, Size and EncryptionKey out of an MBFile archive.
pub fn parse_meta(blob: &[u8]) -> Result<FileMeta, FerryError> {
    let v = Value::from_reader(Cursor::new(blob)).map_err(|e| FerryError::Corrupt { detail: format!("file record: {e}") })?;
    let objects = v
        .as_dictionary()
        .and_then(|d| d.get("$objects"))
        .and_then(|o| o.as_array())
        .ok_or_else(|| FerryError::Corrupt { detail: "file record has no objects".into() })?;
    let file = objects
        .get(1)
        .and_then(|o| o.as_dictionary())
        .ok_or_else(|| FerryError::Corrupt { detail: "file record has no MBFile".into() })?;
    let int = |k: &str| file.get(k).and_then(|v| v.as_unsigned_integer().or_else(|| v.as_signed_integer().map(|i| i as u64)));
    let encryption_key = match file.get("EncryptionKey") {
        Some(Value::Uid(uid)) => objects
            .get(uid.get() as usize)
            .and_then(|o| o.as_dictionary())
            .and_then(|d| d.get("NS.data"))
            .and_then(|d| d.as_data())
            .map(|d| d.to_vec()),
        _ => None,
    };
    Ok(FileMeta { protection_class: int("ProtectionClass").unwrap_or(0) as u32, size: int("Size").unwrap_or(0), encryption_key })
}

/// Returns a copy of an MBFile archive with its EncryptionKey replaced (or removed for plain backups).
pub fn with_encryption_key(blob: &[u8], new_key: Option<&[u8]>) -> Result<Vec<u8>, FerryError> {
    let mut v = Value::from_reader(Cursor::new(blob)).map_err(|e| FerryError::Corrupt { detail: format!("file record: {e}") })?;
    let objects = v
        .as_dictionary_mut()
        .and_then(|d| d.get_mut("$objects"))
        .and_then(|o| o.as_array_mut())
        .ok_or_else(|| FerryError::Corrupt { detail: "file record has no objects".into() })?;
    let uid = objects.get(1).and_then(|o| o.as_dictionary()).and_then(|d| match d.get("EncryptionKey") {
        Some(Value::Uid(u)) => Some(u.get() as usize),
        _ => None,
    });
    match (uid, new_key) {
        (Some(i), Some(k)) => {
            let holder = objects
                .get_mut(i)
                .and_then(|o| o.as_dictionary_mut())
                .ok_or_else(|| FerryError::Corrupt { detail: "file record key holder missing".into() })?;
            holder.insert("NS.data".into(), Value::Data(k.to_vec()));
        }
        (None, Some(k)) => {
            // Record came from an unencrypted backup: add a key object the way iOS writes it.
            let key_index = objects.len();
            objects.push(Value::Dictionary(Dictionary::from_iter([("NS.data".to_string(), Value::Data(k.to_vec()))])));
            if let Some(f) = objects.get_mut(1).and_then(|o| o.as_dictionary_mut()) {
                f.insert("EncryptionKey".into(), Value::Uid(plist::Uid::new(key_index as u64)));
            }
        }
        (Some(_), None) => {
            if let Some(f) = objects.get_mut(1).and_then(|o| o.as_dictionary_mut()) {
                f.remove("EncryptionKey");
            }
        }
        (None, None) => {}
    }
    let mut out = Vec::new();
    v.to_writer_binary(&mut out).map_err(|e| FerryError::Corrupt { detail: format!("file record: {e}") })?;
    Ok(out)
}
