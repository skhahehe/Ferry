//! The backup keybag: a list of per-protection-class keys, each wrapped with a key
//! derived from the backup password. Format: TLV records of [4-byte tag][u32 BE length][value].

use crate::crypto;
use crate::FerryError;
use std::collections::BTreeMap;

const WRAP_PASSCODE: u32 = 2;

#[derive(Clone, Debug)]
pub struct ClassKey {
    pub class: u32,
    pub wrap: u32,
    pub wpky: Vec<u8>,
    pub key: Option<Vec<u8>>,
}

#[derive(Clone, Debug, Default)]
pub struct Keybag {
    pub salt: Vec<u8>,
    pub iter: u32,
    pub dpsl: Vec<u8>,
    pub dpic: u32,
    pub classes: BTreeMap<u32, ClassKey>,
}

fn be_u32(v: &[u8]) -> u32 {
    v.iter().fold(0u32, |acc, &b| (acc << 8) | b as u32)
}

impl Keybag {
    pub fn parse(data: &[u8]) -> Result<Self, FerryError> {
        let mut kb = Keybag::default();
        let mut seen_bag_uuid = false;
        let mut current: Option<ClassKey> = None;
        let mut i = 0usize;
        while i + 8 <= data.len() {
            let tag = &data[i..i + 4];
            let len = be_u32(&data[i + 4..i + 8]) as usize;
            let end = i + 8 + len;
            if end > data.len() {
                return Err(FerryError::Corrupt { detail: "keybag is truncated".into() });
            }
            let v = &data[i + 8..end];
            i = end;
            match tag {
                b"UUID" => {
                    if !seen_bag_uuid {
                        seen_bag_uuid = true; // the keybag's own UUID
                    } else {
                        if let Some(c) = current.take() {
                            kb.classes.insert(c.class, c);
                        }
                        current = Some(ClassKey { class: 0, wrap: 0, wpky: Vec::new(), key: None });
                    }
                }
                b"CLAS" => { if let Some(c) = current.as_mut() { c.class = be_u32(v) } }
                b"WRAP" => {
                    if let Some(c) = current.as_mut() { c.wrap = be_u32(v) }
                }
                b"WPKY" => { if let Some(c) = current.as_mut() { c.wpky = v.to_vec() } }
                b"SALT" if current.is_none() => kb.salt = v.to_vec(),
                b"ITER" if current.is_none() => kb.iter = be_u32(v),
                b"DPSL" if current.is_none() => kb.dpsl = v.to_vec(),
                b"DPIC" if current.is_none() => kb.dpic = be_u32(v),
                _ => {}
            }
        }
        if let Some(c) = current.take() {
            kb.classes.insert(c.class, c);
        }
        if kb.classes.is_empty() || kb.salt.is_empty() || kb.iter == 0 {
            return Err(FerryError::Corrupt { detail: "keybag has no keys".into() });
        }
        Ok(kb)
    }

    /// Derives the password key (deliberately slow: Apple uses ~10 million rounds) and unwraps every class key.
    pub fn unlock(&mut self, password: &str) -> Result<(), FerryError> {
        let pk = crypto::passcode_key(password.as_bytes(), &self.dpsl, self.dpic.max(1), &self.salt, self.iter);
        let mut any = false;
        for c in self.classes.values_mut() {
            if c.wrap & WRAP_PASSCODE != 0 {
                let k = crypto::unwrap_key(&pk, &c.wpky).ok_or(FerryError::WrongPassword)?;
                c.key = Some(k);
                any = true;
            }
        }
        if !any {
            return Err(FerryError::Corrupt { detail: "keybag has no password-protected keys".into() });
        }
        Ok(())
    }

    pub fn class_key(&self, class: u32) -> Result<&[u8], FerryError> {
        self.classes
            .get(&class)
            .and_then(|c| c.key.as_deref())
            .ok_or_else(|| FerryError::Corrupt { detail: format!("no key for protection class {class}") })
    }

    /// Unwraps a "4-byte little-endian class + RFC 3394 wrapped key" blob, as used by
    /// ManifestKey and each file's EncryptionKey.
    pub fn unwrap_tagged(&self, blob: &[u8]) -> Result<Vec<u8>, FerryError> {
        if blob.len() < 44 {
            return Err(FerryError::Corrupt { detail: "wrapped key is too short".into() });
        }
        let class = u32::from_le_bytes([blob[0], blob[1], blob[2], blob[3]]);
        crypto::unwrap_key(self.class_key(class)?, &blob[4..])
            .ok_or_else(|| FerryError::Corrupt { detail: "a key in the backup didn't unwrap".into() })
    }

    /// The reverse of [`Keybag::unwrap_tagged`], for writing files into a backup.
    pub fn wrap_tagged(&self, class: u32, key: &[u8]) -> Result<Vec<u8>, FerryError> {
        let mut out = class.to_le_bytes().to_vec();
        out.extend(crypto::wrap_key(self.class_key(class)?, key));
        Ok(out)
    }

    /// Builds a keybag blob with the given (already chosen) class keys. Used by tests to
    /// make realistic encrypted backups without an iPhone.
    #[cfg(test)]
    pub fn build(password: &str, salt: &[u8], iter: u32, dpsl: &[u8], dpic: u32, class_keys: &[(u32, [u8; 32])]) -> Vec<u8> {
        fn tlv(out: &mut Vec<u8>, tag: &[u8; 4], v: &[u8]) {
            out.extend_from_slice(tag);
            out.extend_from_slice(&(v.len() as u32).to_be_bytes());
            out.extend_from_slice(v);
        }
        let pk = crypto::passcode_key(password.as_bytes(), dpsl, dpic, salt, iter);
        let mut out = Vec::new();
        tlv(&mut out, b"VERS", &4u32.to_be_bytes());
        tlv(&mut out, b"TYPE", &1u32.to_be_bytes());
        tlv(&mut out, b"UUID", &[0xAB; 16]);
        tlv(&mut out, b"WRAP", &0u32.to_be_bytes());
        tlv(&mut out, b"SALT", salt);
        tlv(&mut out, b"ITER", &iter.to_be_bytes());
        tlv(&mut out, b"DPWT", &1u32.to_be_bytes());
        tlv(&mut out, b"DPIC", &dpic.to_be_bytes());
        tlv(&mut out, b"DPSL", dpsl);
        for (class, key) in class_keys {
            tlv(&mut out, b"UUID", &[*class as u8; 16]);
            tlv(&mut out, b"CLAS", &class.to_be_bytes());
            tlv(&mut out, b"WRAP", &WRAP_PASSCODE.to_be_bytes());
            tlv(&mut out, b"KTYP", &0u32.to_be_bytes());
            tlv(&mut out, b"WPKY", &crypto::wrap_key(&pk, key));
        }
        out
    }
}
