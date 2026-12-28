//! Ferry's engine for iPhone WhatsApp backups, shared with the desktop app via UniFFI.
//!
//! - Make a full iPhone backup over USB (no Finder or iTunes app needed, only Apple's USB driver).
//! - Unlock it with its backup password and export WhatsApp into a Ferry archive.
//! - Put an archive onto another iPhone: back that iPhone up, add WhatsApp to the backup
//!   (re-encrypted with its keys), check every file, then restore.

uniffi::setup_scaffolding!();

pub mod backup;
pub mod crypto;
pub mod keybag;
pub mod whatsapp;

#[cfg(feature = "device")]
pub mod device;

#[cfg(test)]
mod tests;

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

pub use whatsapp::{GraftReport, WhatsAppApp};

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum FerryError {
    #[error("That backup password isn't right.")]
    WrongPassword,
    #[error("Unlock the backup with its password first.")]
    Locked,
    #[error("{detail}")]
    NotFound { detail: String },
    #[error("The backup looks damaged: {detail}")]
    Corrupt { detail: String },
    #[error("{detail}")]
    Verification { detail: String },
    #[error("{detail}")]
    Device { detail: String },
    #[error("Couldn't read or write a file: {detail}")]
    Io { detail: String },
}

impl From<std::io::Error> for FerryError {
    fn from(e: std::io::Error) -> Self {
        FerryError::Io { detail: e.to_string() }
    }
}
impl From<rusqlite::Error> for FerryError {
    fn from(e: rusqlite::Error) -> Self {
        FerryError::Corrupt { detail: format!("backup index: {e}") }
    }
}
impl From<serde_json::Error> for FerryError {
    fn from(e: serde_json::Error) -> Self {
        FerryError::Corrupt { detail: format!("archive details: {e}") }
    }
}

/// Implemented by the desktop UI to show what's happening.
#[uniffi::export(with_foreign)]
pub trait ProgressListener: Send + Sync {
    fn on_step(&self, step: String);
    fn on_progress(&self, done: u64, total: u64);
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct BackupInfo {
    pub path: String,
    pub device_name: String,
    pub ios_version: String,
    pub udid: String,
    pub encrypted: bool,
    pub last_backup: Option<String>,
}

impl From<backup::BackupSummary> for BackupInfo {
    fn from(s: backup::BackupSummary) -> Self {
        BackupInfo {
            path: s.path.to_string_lossy().into_owned(),
            device_name: s.device_name,
            ios_version: s.product_version,
            udid: s.udid,
            encrypted: s.encrypted,
            last_backup: s.last_backup,
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct WhatsAppSize {
    pub files: u64,
    pub bytes: u64,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ExportResult {
    pub folder: String,
    pub files: u64,
    pub bytes: u64,
    pub parts: u64,
    pub root_hash: String,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ArchiveSummary {
    pub app: WhatsAppApp,
    pub files: u64,
    pub bytes: u64,
    pub created_at_millis: u64,
    pub source_device: String,
    pub source_ios: String,
}

/// Where Finder/iTunes keep backups on this computer.
#[uniffi::export]
pub fn default_backup_root() -> String {
    let home = std::env::var("HOME").or_else(|_| std::env::var("USERPROFILE")).unwrap_or_default();
    let candidates: Vec<PathBuf> = if cfg!(target_os = "macos") {
        vec![Path::new(&home).join("Library/Application Support/MobileSync/Backup")]
    } else if cfg!(target_os = "windows") {
        let appdata = std::env::var("APPDATA").unwrap_or_default();
        vec![
            Path::new(&home).join("Apple/MobileSync/Backup"), // Apple Devices / Microsoft Store iTunes
            Path::new(&appdata).join("Apple Computer/MobileSync/Backup"),
        ]
    } else {
        vec![Path::new(&home).join(".local/share/ferry/backups")]
    };
    candidates
        .iter()
        .find(|p| p.exists())
        .unwrap_or(&candidates[0])
        .to_string_lossy()
        .into_owned()
}

/// Lists backups in `root` (a backup folder, or a folder of them).
#[uniffi::export]
pub fn find_backups(root: String) -> Vec<BackupInfo> {
    backup::find_backups(Path::new(&root)).into_iter().map(Into::into).collect()
}

#[uniffi::export]
pub fn read_archive(folder: String) -> Result<ArchiveSummary, FerryError> {
    let info = whatsapp::read_info(Path::new(&folder))?;
    Ok(ArchiveSummary {
        app: if info.app_package == WhatsAppApp::Business.bundle_id() { WhatsAppApp::Business } else { WhatsAppApp::Messenger },
        files: info.file_count,
        bytes: info.total_bytes,
        created_at_millis: info.created_at_millis,
        source_device: info.source_device,
        source_ios: info.source_ios,
    })
}

/// An opened backup. Unlock it once, then ask about or export WhatsApp.
#[derive(uniffi::Object)]
pub struct BackupSession {
    inner: Mutex<backup::IosBackup>,
}

#[uniffi::export]
impl BackupSession {
    #[uniffi::constructor]
    pub fn open(path: String) -> Result<Arc<Self>, FerryError> {
        Ok(Arc::new(Self { inner: Mutex::new(backup::IosBackup::open(Path::new(&path))?) }))
    }

    pub fn info(&self) -> BackupInfo {
        self.inner.lock().unwrap().summary.clone().into()
    }

    pub fn needs_password(&self) -> bool {
        !self.inner.lock().unwrap().is_unlocked()
    }

    /// Slow on purpose (Apple uses ~10 million key-stretching rounds). Run off the UI thread.
    pub fn unlock(&self, password: String) -> Result<(), FerryError> {
        self.inner.lock().unwrap().unlock(&password)
    }

    pub fn whatsapp_size(&self, app: WhatsAppApp) -> Result<WhatsAppSize, FerryError> {
        let b = self.inner.lock().unwrap();
        let recs = b.records(|d| app.owns(d))?;
        let files: Vec<_> = recs.iter().filter(|r| r.flags == backup::FLAG_FILE).collect();
        let bytes = files.iter().map(|r| backup::parse_meta(&r.blob).map(|m| m.size).unwrap_or(0)).sum();
        Ok(WhatsAppSize { files: files.len() as u64, bytes })
    }

    pub fn export_whatsapp(&self, app: WhatsAppApp, out_dir: String, listener: Arc<dyn ProgressListener>) -> Result<ExportResult, FerryError> {
        let b = self.inner.lock().unwrap();
        listener.on_step(format!("Copying {} out of the backup…", if app == WhatsAppApp::Business { "WhatsApp Business" } else { "WhatsApp" }));
        let (folder, info) = whatsapp::export(&b, app, Path::new(&out_dir), &|d, t| listener.on_progress(d, t))?;
        Ok(ExportResult {
            folder: folder.to_string_lossy().into_owned(),
            files: info.file_count,
            bytes: info.total_bytes,
            parts: info.parts.len() as u64,
            root_hash: info.root_hash,
        })
    }
}

// ───────────────────────────── With an iPhone connected ─────────────────────────────

#[cfg(feature = "device")]
pub use device::DeviceInfo;

#[cfg(feature = "device")]
#[uniffi::export(async_runtime = "tokio")]
pub async fn list_devices() -> Result<Vec<DeviceInfo>, FerryError> {
    device::list_devices().await
}

/// Makes a full backup of the iPhone `udid` into `root/<udid>/` and returns that folder.
#[cfg(feature = "device")]
#[uniffi::export(async_runtime = "tokio")]
pub async fn make_backup(udid: String, root: String, listener: Arc<dyn ProgressListener>) -> Result<String, FerryError> {
    let dir = device::make_backup(&udid, Path::new(&root), listener).await?;
    Ok(dir.to_string_lossy().into_owned())
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct RestoreReport {
    pub graft: GraftReport,
    /// The untouched backup taken before anything changed. Restore it to undo.
    pub safety_backup: String,
}

/// Puts a Ferry archive's WhatsApp onto the iPhone `udid`:
/// 1. backs the iPhone up into `work_dir/safety` (kept, so this can be undone);
/// 2. copies that backup to `work_dir/merged` and adds WhatsApp to it, checking every file;
/// 3. restores the merged backup. The iPhone keeps its own data and gains the chats.
///
/// `password` is the iPhone's backup password if "Encrypt local backup" is on.
#[cfg(feature = "device")]
#[uniffi::export(async_runtime = "tokio")]
pub async fn restore_whatsapp(
    archive: String,
    udid: String,
    password: Option<String>,
    work_dir: String,
    listener: Arc<dyn ProgressListener>,
) -> Result<RestoreReport, FerryError> {
    let archive = PathBuf::from(archive);
    whatsapp::read_info(&archive)?; // fail early on a wrong folder
    let work = PathBuf::from(work_dir);
    let safety_root = work.join("safety");
    let merged_root = work.join("merged");

    let safety = device::make_backup(&udid, &safety_root, listener.clone()).await?;

    listener.on_step("Adding your chats to the backup…".into());
    let merged = merged_root.join(&udid);
    if merged.exists() {
        std::fs::remove_dir_all(&merged)?;
    }
    copy_dir(&safety, &merged)?;
    let mut target = backup::IosBackup::open(&merged)?;
    if target.summary.encrypted {
        let pw = password.clone().ok_or(FerryError::Locked)?;
        target.unlock(&pw)?;
    }
    let l = listener.clone();
    let graft = whatsapp::graft(&archive, &target, &move |d, t| l.on_progress(d, t))?;
    drop(target);

    device::restore_backup(&udid, &merged_root, &udid, password, listener).await?;
    Ok(RestoreReport { graft, safety_backup: safety.to_string_lossy().into_owned() })
}

#[cfg(feature = "device")]
fn copy_dir(from: &Path, to: &Path) -> std::io::Result<()> {
    std::fs::create_dir_all(to)?;
    for e in std::fs::read_dir(from)? {
        let e = e?;
        let dest = to.join(e.file_name());
        if e.file_type()?.is_dir() {
            copy_dir(&e.path(), &dest)?;
        } else {
            std::fs::copy(e.path(), dest)?;
        }
    }
    Ok(())
}
