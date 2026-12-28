//! Talking to a connected iPhone over USB, the way Finder does: list devices,
//! make a full backup, and restore one. Built on the `idevice` crate (pure Rust).
//!
//! Needs Apple's USB service on the computer: built into macOS; on Windows it comes
//! with Apple Devices or iTunes; on Linux, `usbmuxd`.

use crate::{FerryError, ProgressListener};
use idevice::lockdown::LockdownClient;
use idevice::mobilebackup2::{BackupDelegate, BackupProgress, DirEntryInfo, FsBackupDelegate, MobileBackup2Client, RestoreOptions};
use idevice::provider::IdeviceProvider;
use idevice::usbmuxd::{UsbmuxdAddr, UsbmuxdConnection};
use idevice::{IdeviceError, IdeviceService};
use std::future::Future;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::pin::Pin;
use std::sync::Arc;

#[derive(Clone, Debug, uniffi::Record)]
pub struct DeviceInfo {
    pub udid: String,
    pub name: String,
    pub ios_version: String,
    /// Whether this iPhone's backups are password-protected ("Encrypt local backup").
    pub encrypts_backups: Option<bool>,
}

fn dev_err(e: impl std::fmt::Display) -> FerryError {
    FerryError::Device { detail: e.to_string() }
}

/// Plain words for "the computer's iPhone USB service isn't there", per system.
fn no_usb_service() -> FerryError {
    let detail = if cfg!(target_os = "windows") {
        "Ferry can't see iPhones yet. Install Apple Devices from the Microsoft Store (or iTunes), then reconnect the iPhone."
    } else if cfg!(target_os = "macos") {
        "Ferry can't see iPhones right now. Unplug the iPhone, plug it back in, and unlock it."
    } else {
        "Ferry can't see iPhones yet. Install usbmuxd (for example: sudo apt install usbmuxd), then reconnect the iPhone."
    };
    FerryError::Device { detail: detail.into() }
}

async fn provider_for(udid: &str) -> Result<Box<dyn IdeviceProvider>, FerryError> {
    let mut mux = UsbmuxdConnection::default().await.map_err(|_| no_usb_service())?;
    let dev = mux
        .get_devices()
        .await
        .map_err(dev_err)?
        .into_iter()
        .find(|d| d.udid == udid)
        .ok_or_else(|| FerryError::Device { detail: "That iPhone isn't connected any more.".into() })?;
    Ok(Box::new(dev.to_provider(UsbmuxdAddr::default(), "ferry")))
}

pub async fn list_devices() -> Result<Vec<DeviceInfo>, FerryError> {
    let mut mux = UsbmuxdConnection::default().await.map_err(|_| no_usb_service())?;
    let mut out = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for d in mux.get_devices().await.map_err(dev_err)? {
        if !seen.insert(d.udid.clone()) {
            continue; // same phone over USB and Wi‑Fi
        }
        let provider = d.to_provider(UsbmuxdAddr::default(), "ferry");
        let mut info = DeviceInfo { udid: d.udid.clone(), name: "iPhone".into(), ios_version: String::new(), encrypts_backups: None };
        if let Ok(mut lockdown) = LockdownClient::connect(&provider).await {
            if let Ok(v) = lockdown.get_value(Some("ProductVersion"), None).await {
                info.ios_version = v.as_string().unwrap_or_default().to_string();
            }
            // The rest needs a trusted ("Trust This Computer") session.
            if let Ok(pairing) = provider.get_pairing_file().await {
                if lockdown.start_session(&pairing).await.is_ok() {
                    if let Ok(v) = lockdown.get_value(Some("DeviceName"), None).await {
                        info.name = v.as_string().unwrap_or("iPhone").to_string();
                    }
                    if let Ok(v) = lockdown.get_value(Some("WillEncrypt"), Some("com.apple.mobile.backup")).await {
                        info.encrypts_backups = v.as_boolean();
                    }
                }
            }
        }
        out.push(info);
    }
    Ok(out)
}

/// Passes file work to idevice's own filesystem delegate and reports progress.
struct ListenerDelegate {
    fs: FsBackupDelegate,
    listener: Arc<dyn ProgressListener>,
}

type Fut<'a, T> = Pin<Box<dyn Future<Output = T> + Send + 'a>>;

impl BackupDelegate for ListenerDelegate {
    fn get_free_disk_space(&self, path: &Path) -> u64 {
        self.fs.get_free_disk_space(path)
    }
    fn open_file_read<'a>(&'a self, path: &'a Path) -> Fut<'a, Result<Box<dyn Read + Send>, IdeviceError>> {
        self.fs.open_file_read(path)
    }
    fn create_file_write<'a>(&'a self, path: &'a Path) -> Fut<'a, Result<Box<dyn Write + Send>, IdeviceError>> {
        self.fs.create_file_write(path)
    }
    fn create_dir_all<'a>(&'a self, path: &'a Path) -> Fut<'a, Result<(), IdeviceError>> {
        self.fs.create_dir_all(path)
    }
    fn remove<'a>(&'a self, path: &'a Path) -> Fut<'a, Result<(), IdeviceError>> {
        self.fs.remove(path)
    }
    fn rename<'a>(&'a self, from: &'a Path, to: &'a Path) -> Fut<'a, Result<(), IdeviceError>> {
        self.fs.rename(from, to)
    }
    fn copy<'a>(&'a self, src: &'a Path, dst: &'a Path) -> Fut<'a, Result<(), IdeviceError>> {
        self.fs.copy(src, dst)
    }
    fn exists<'a>(&'a self, path: &'a Path) -> Fut<'a, bool> {
        self.fs.exists(path)
    }
    fn is_dir<'a>(&'a self, path: &'a Path) -> Fut<'a, bool> {
        self.fs.is_dir(path)
    }
    fn list_dir<'a>(&'a self, path: &'a Path) -> Fut<'a, Result<Vec<DirEntryInfo>, IdeviceError>> {
        self.fs.list_dir(path)
    }
    fn on_progress(&self, p: BackupProgress) {
        if p.overall_progress >= 0.0 {
            self.listener.on_progress((p.overall_progress * 10.0) as u64, 1000);
        }
    }
}

fn check_response(resp: Option<plist::Dictionary>, what: &str) -> Result<(), FerryError> {
    let Some(r) = resp else { return Ok(()) };
    let code = r.get("ErrorCode").and_then(|v| v.as_unsigned_integer()).unwrap_or(0);
    if code == 0 {
        return Ok(());
    }
    let desc = r.get("ErrorDescription").and_then(|v| v.as_string()).unwrap_or("unknown error");
    let lower = desc.to_lowercase();
    let detail = if lower.contains("find my") || lower.contains("fmip") {
        "Turn off Find My on this iPhone (Settings › your name › Find My), then try again. You can turn it back on afterwards.".to_string()
    } else if lower.contains("password") {
        "The iPhone didn't accept the backup password.".to_string()
    } else {
        format!("The iPhone stopped the {what} ({code}): {desc}")
    };
    Err(FerryError::Device { detail })
}

/// Makes a full backup into `root/<udid>/`. Returns that folder.
pub async fn make_backup(udid: &str, root: &Path, listener: Arc<dyn ProgressListener>) -> Result<PathBuf, FerryError> {
    std::fs::create_dir_all(root)?;
    let provider = provider_for(udid).await?;
    listener.on_step("Unlock your iPhone and tap Trust if it asks.".into());
    let mut client = MobileBackup2Client::connect(&*provider).await.map_err(dev_err)?;
    let mut opts = plist::Dictionary::new();
    opts.insert("ForceFullBackup".into(), plist::Value::Boolean(true));
    listener.on_step("Backing up your iPhone…".into());
    let delegate = ListenerDelegate { fs: FsBackupDelegate, listener: listener.clone() };
    let resp = client.backup_from_path(root, Some(udid), Some(opts), &delegate).await.map_err(dev_err)?;
    check_response(resp, "backup")?;
    let _ = client.disconnect().await;
    Ok(root.join(udid))
}

/// Restores `root/<source_udid>/` onto the iPhone `udid`. The iPhone restarts afterwards.
pub async fn restore_backup(
    udid: &str,
    root: &Path,
    source_udid: &str,
    password: Option<String>,
    listener: Arc<dyn ProgressListener>,
) -> Result<(), FerryError> {
    let provider = provider_for(udid).await?;
    let mut client = MobileBackup2Client::connect(&*provider).await.map_err(dev_err)?;
    // Settings and system files stay as they are; only app data comes back from the backup.
    let mut opts = RestoreOptions::new()
        .with_reboot(true)
        .with_preserve_settings(true)
        .with_system_files(false)
        .with_remove_items_not_restored(false);
    if let Some(pw) = password {
        opts = opts.with_password(pw);
    }
    listener.on_step("Restoring. Keep the cable connected; your iPhone will restart.".into());
    let delegate = ListenerDelegate { fs: FsBackupDelegate, listener: listener.clone() };
    let resp = client.restore_from_path(root, Some(source_udid), Some(opts), &delegate).await.map_err(dev_err)?;
    check_response(resp, "restore")
}
