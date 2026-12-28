//! The handful of primitives iOS backups use: PBKDF2, AES key wrap (RFC 3394),
//! and AES-256-CBC with a zero IV (each file has its own random key, so the IV
//! never repeats under one key).

use aes::cipher::generic_array::GenericArray;
use aes::cipher::{BlockDecryptMut, BlockEncryptMut, KeyIvInit};
use aes::Aes256;
use aes_kw::KekAes256;
use std::io::{self, Read, Write};

type CbcDec = cbc::Decryptor<Aes256>;
type CbcEnc = cbc::Encryptor<Aes256>;

const ZERO_IV: [u8; 16] = [0u8; 16];

/// iOS 10.2+ backup password stretching: PBKDF2-SHA256 (DPSL, DPIC), then PBKDF2-SHA1 (SALT, ITER).
pub fn passcode_key(password: &[u8], dpsl: &[u8], dpic: u32, salt: &[u8], iter: u32) -> [u8; 32] {
    let mut first = [0u8; 32];
    pbkdf2::pbkdf2_hmac::<sha2::Sha256>(password, dpsl, dpic, &mut first);
    let mut key = [0u8; 32];
    pbkdf2::pbkdf2_hmac::<sha1::Sha1>(&first, salt, iter, &mut key);
    key
}

/// RFC 3394 unwrap. `None` means the key-encryption key is wrong (bad password).
pub fn unwrap_key(kek: &[u8], wrapped: &[u8]) -> Option<Vec<u8>> {
    if kek.len() != 32 {
        return None;
    }
    KekAes256::new(GenericArray::from_slice(kek)).unwrap_vec(wrapped).ok()
}

pub fn wrap_key(kek: &[u8], key: &[u8]) -> Vec<u8> {
    KekAes256::new(GenericArray::from_slice(kek))
        .wrap_vec(key)
        .expect("32-byte keys always wrap")
}

/// Decrypts a whole buffer and strips PKCS#7 padding if present.
pub fn decrypt_all(key: &[u8], data: &[u8]) -> Option<Vec<u8>> {
    if !data.len().is_multiple_of(16) || key.len() != 32 {
        return None;
    }
    let mut out = data.to_vec();
    let mut dec = CbcDec::new(GenericArray::from_slice(key), &ZERO_IV.into());
    for block in out.as_chunks_mut::<16>().0 {
        dec.decrypt_block_mut(GenericArray::from_mut_slice(block));
    }
    if let Some(&pad) = out.last() {
        let p = pad as usize;
        if (1..=16).contains(&p) && out.len() >= p && out[out.len() - p..].iter().all(|&b| b == pad) {
            out.truncate(out.len() - p);
        }
    }
    Some(out)
}

/// Encrypts a whole buffer with PKCS#7 padding.
pub fn encrypt_all(key: &[u8], data: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(data.len() + 16);
    let mut w = EncryptWriter::new(key, &mut out);
    w.write_all(data).expect("Vec writes can't fail");
    w.finish().expect("Vec writes can't fail");
    out
}

/// Streams AES-256-CBC decryption, yielding exactly `size` plaintext bytes.
pub struct DecryptReader<R: Read> {
    inner: R,
    dec: CbcDec,
    remaining: u64,
    buf: Vec<u8>,
    pos: usize,
    len: usize,
}

impl<R: Read> DecryptReader<R> {
    pub fn new(inner: R, key: &[u8], size: u64) -> Self {
        Self {
            inner,
            dec: CbcDec::new(GenericArray::from_slice(key), &ZERO_IV.into()),
            remaining: size,
            buf: vec![0u8; 256 * 1024],
            pos: 0,
            len: 0,
        }
    }
}

impl<R: Read> Read for DecryptReader<R> {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        if self.remaining == 0 || out.is_empty() {
            return Ok(0);
        }
        if self.pos == self.len {
            // Fill a whole number of blocks.
            let mut filled = 0;
            while filled < self.buf.len() {
                let n = self.inner.read(&mut self.buf[filled..])?;
                if n == 0 {
                    break;
                }
                filled += n;
            }
            let whole = filled - filled % 16;
            if whole == 0 {
                return Err(io::Error::new(io::ErrorKind::UnexpectedEof, "encrypted file is shorter than its recorded size"));
            }
            if whole != filled {
                return Err(io::Error::new(io::ErrorKind::InvalidData, "encrypted file isn't a whole number of blocks"));
            }
            for block in self.buf[..whole].as_chunks_mut::<16>().0 {
                self.dec.decrypt_block_mut(GenericArray::from_mut_slice(block));
            }
            self.pos = 0;
            self.len = whole;
        }
        let n = out.len().min(self.len - self.pos).min(self.remaining.min(usize::MAX as u64) as usize);
        out[..n].copy_from_slice(&self.buf[self.pos..self.pos + n]);
        self.pos += n;
        self.remaining -= n as u64;
        Ok(n)
    }
}

/// Streams AES-256-CBC encryption with PKCS#7 padding. Call [`EncryptWriter::finish`].
pub struct EncryptWriter<W: Write> {
    inner: W,
    enc: CbcEnc,
    pending: Vec<u8>,
}

impl<W: Write> EncryptWriter<W> {
    pub fn new(key: &[u8], inner: W) -> Self {
        Self { inner, enc: CbcEnc::new(GenericArray::from_slice(key), &ZERO_IV.into()), pending: Vec::with_capacity(256 * 1024 + 16) }
    }

    pub fn finish(mut self) -> io::Result<W> {
        let pad = 16 - (self.pending.len() % 16);
        self.pending.extend(std::iter::repeat_n(pad as u8, pad));
        self.flush_blocks()?;
        self.inner.flush()?;
        Ok(self.inner)
    }

    fn flush_blocks(&mut self) -> io::Result<()> {
        let whole = self.pending.len() - self.pending.len() % 16;
        for block in self.pending[..whole].as_chunks_mut::<16>().0 {
            self.enc.encrypt_block_mut(GenericArray::from_mut_slice(block));
        }
        self.inner.write_all(&self.pending[..whole])?;
        self.pending.drain(..whole);
        Ok(())
    }
}

impl<W: Write> Write for EncryptWriter<W> {
    fn write(&mut self, data: &[u8]) -> io::Result<usize> {
        self.pending.extend_from_slice(data);
        if self.pending.len() >= 256 * 1024 {
            self.flush_blocks()?;
        }
        Ok(data.len())
    }

    fn flush(&mut self) -> io::Result<()> {
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wrap_round_trip() {
        let kek = [7u8; 32];
        let key = [9u8; 32];
        let w = wrap_key(&kek, &key);
        assert_eq!(w.len(), 40);
        assert_eq!(unwrap_key(&kek, &w).unwrap(), key);
        assert!(unwrap_key(&[8u8; 32], &w).is_none());
    }

    #[test]
    fn cbc_stream_matches_whole() {
        let key = [3u8; 32];
        for len in [0usize, 1, 15, 16, 17, 300_000] {
            let data: Vec<u8> = (0..len).map(|i| (i * 31) as u8).collect();
            let ct = encrypt_all(&key, &data);
            assert_eq!(ct.len() % 16, 0);
            assert_eq!(decrypt_all(&key, &ct).unwrap(), data);
            let mut r = DecryptReader::new(&ct[..], &key, len as u64);
            let mut back = Vec::new();
            r.read_to_end(&mut back).unwrap();
            assert_eq!(back, data);
        }
    }
}
