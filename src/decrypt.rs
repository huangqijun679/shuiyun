//! QQ 音乐加密音频解密。
//!
//! 服务器可能给两种加密文件：
//! - **musicex 容器**：末尾 16 字节是 `[u32 footer 长度][4 保留][musicex\0]`，footer 里有歌曲 MID、
//!   资源文件名（.mgg/.mflac/.mmp4）和音频部分长度。
//! - **旧的裸加密音频**（qmc/mflac0107 等）：没有尾部，整份文件都是加密音频，密钥来自
//!   `vkey.GetVkeyServer` / `music.vkey.GetEVkey` 返回的 `ekey`。
//!
//! 两种都用同一套 QMC2 掩码解密（密钥 > 300 字节走 RC4，否则走 mapL），解出来后按头部判断真实格式。

use anyhow::{bail, Context, Result};
use base64::Engine;
use std::fs::File;
use std::io::{BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

const MAGIC: &[u8] = b"musicex\0";
const MIN_FOOTER: u64 = 192;
const BUFFER: usize = 256 * 1024;
const SEGMENT: u64 = 5120;

/// TC-TEA 用的固定常量（腾讯 TEA 变体，社区逆向结果）。
const SIMPLE_KEY: [u8; 8] = [0x69, 0x56, 0x46, 0x38, 0x2b, 0x20, 0x15, 0x0b];
const V2_PREFIX: &[u8] = b"QQMusic EncV2,Key:";
const V2_KEY_1: &[u8; 16] = b"386ZJY!@#*$%^&)(";
const V2_KEY_2: &[u8; 16] = b"**#!(#$%&^a1cZ,T";

/// musicex footer 里读到的信息。
#[derive(Debug, Clone)]
#[allow(dead_code)]
pub struct Footer {
    /// 加密音频部分长度（文件总长 - footer 长度）。
    pub audio_length: u64,
    pub song_mid: String,
    pub filename: String,
}

/// 读取 musicex 尾部。不是 musicex 容器时返回 `Ok(None)`（旧的裸加密音频就是这种情况）。
pub fn parse_footer(path: &Path) -> Result<Option<Footer>> {
    let mut f = File::open(path).context("打开文件失败")?;
    let len = f.metadata().context("读取文件大小失败")?.len();
    if len < MIN_FOOTER + 16 {
        return Ok(None);
    }
    f.seek(SeekFrom::End(-16)).context("读取尾部失败")?;
    let mut tail = [0u8; 16];
    if f.read_exact(&mut tail).is_err() {
        return Ok(None);
    }
    if &tail[8..] != MAGIC {
        return Ok(None);
    }
    let footer_len = u32::from_le_bytes(tail[..4].try_into().unwrap()) as u64;
    if footer_len < MIN_FOOTER || footer_len > len {
        bail!("musicex footer 长度非法");
    }
    f.seek(SeekFrom::Start(len - footer_len)).context("读取 footer 失败")?;
    let mut fd = vec![0u8; footer_len as usize];
    f.read_exact(&mut fd).context("读取 footer 失败")?;
    let song_mid = utf16_field(&fd, 0x0c, 60)?;
    let filename = utf16_field(&fd, 0x48, 68)?;
    if song_mid.is_empty() || filename.is_empty() {
        bail!("musicex footer 缺少歌曲 MID 或文件名");
    }
    Ok(Some(Footer { audio_length: len - footer_len, song_mid, filename }))
}

fn utf16_field(data: &[u8], start: usize, len: usize) -> Result<String> {
    let bytes = data.get(start..start + len).context("musicex footer 字段越界")?;
    if bytes.len() % 2 != 0 {
        bail!("musicex footer 的 UTF-16 字段长度非法");
    }
    let words: Vec<u16> = bytes
        .chunks(2)
        .map(|c| u16::from_le_bytes([c[0], c[1]]))
        .take_while(|w| *w != 0)
        .collect();
    String::from_utf16(&words).map_err(|_| anyhow::anyhow!("musicex footer 的 UTF-16 字段非法"))
}

/// 把 API 给的 ekey（base64，可能外面套了 EncV2 或 EncV1）还原成真正的掩码密钥。
pub fn derive_key(encoded: &str) -> Result<Vec<u8>> {
    let engine = base64::engine::general_purpose::STANDARD;
    let mut d = engine
        .decode(encoded.trim())
        .map_err(|_| anyhow::anyhow!("ekey 不是有效的 base64"))?;
    if d.starts_with(V2_PREFIX) {
        d = tea_decrypt(&d[V2_PREFIX.len()..], V2_KEY_1).context("base64EncV2 ekey 解密失败")?;
        d = tea_decrypt(&d, V2_KEY_2).context("base64EncV2 ekey 解密失败")?;
        let inner = std::str::from_utf8(&d).context("EncV2 ekey 不是 UTF-8")?;
        d = engine
            .decode(inner.trim())
            .map_err(|_| anyhow::anyhow!("EncV2 内层 ekey 不是 base64"))?;
    }
    if d.len() < 8 {
        bail!("ekey 太短");
    }
    if d.len() == 8 {
        return Ok(d);
    }
    // EncV1：前 8 字节是明文 key，后面是 TC-TEA 加密的 key 主体；API 有时直接给明文 key，
    // 这时 TC-TEA 会失败，就按原样用。
    let mut tea_key = [0u8; 16];
    for i in 0..8 {
        tea_key[i * 2] = SIMPLE_KEY[i];
        tea_key[i * 2 + 1] = d[i];
    }
    match tea_decrypt(&d[8..], &tea_key) {
        Ok(body) => {
            let mut key = d[..8].to_vec();
            key.extend(body);
            Ok(key)
        }
        Err(_) => Ok(d),
    }
}

/// 解出来的头部是不是能认的音频格式。
pub fn detect_format(data: &[u8]) -> &'static str {
    if data.starts_with(b"OggS") {
        "ogg"
    } else if data.starts_with(b"fLaC") {
        "flac"
    } else if data.len() >= 8 && &data[4..8] == b"ftyp" {
        "m4a"
    } else if data.starts_with(b"ID3") || data.first() == Some(&0xff) {
        "mp3"
    } else {
        "bin"
    }
}

/// 解密 `input`（音乐文件），写到同目录下的真实格式文件。
/// 返回 `(输出路径, 真实格式)`。footer 有就用 footer 的音频长度，没有就解整份文件。
pub fn to_plain(input: &Path, ekey: &str) -> Result<(PathBuf, &'static str)> {
    let key = derive_key(ekey).context("ekey 无效")?;
    let footer = parse_footer(input)?;
    let file_len = input.metadata().context("读取文件大小失败")?.len();
    let audio_len = match footer.as_ref() {
        Some(f) => f.audio_length.min(file_len),
        None => file_len,
    };

    let mut f = File::open(input).context("打开文件失败")?;
    f.seek(SeekFrom::Start(0)).ok();
    let mut reader = f.take(audio_len);
    let mut first = vec![0u8; BUFFER.min(audio_len as usize)];
    let read = reader.read(&mut first).context("读取音频失败")?;
    if read == 0 {
        bail!("加密音频部分为空");
    }
    first.truncate(read);
    decrypt_chunk(&mut first, &key, 0);
    let format = detect_format(&first);
    if format == "bin" {
        bail!("ekey 无效，或文件不是本客户端支持的加密格式");
    }

    let dir = input.parent().context("文件没有父目录")?;
    let stem = input.file_stem().and_then(|s| s.to_str()).unwrap_or("decrypted");
    let out = sibling_path(dir, stem, format);
    // 写文件失败时不留下半截输出
    let written = (|| -> Result<()> {
        let mut writer = BufWriter::new(File::create(&out).context("创建输出文件失败")?);
        writer.write_all(&first)?;
        let mut done = read as u64;
        let mut buf = vec![0u8; BUFFER];
        while done < audio_len {
            let want = (audio_len - done).min(BUFFER as u64) as usize;
            let n = reader.read(&mut buf[..want]).unwrap_or(0);
            if n == 0 {
                break;
            }
            decrypt_chunk(&mut buf[..n], &key, done);
            writer.write_all(&buf[..n])?;
            done += n as u64;
        }
        writer.flush()?;
        Ok(())
    })();
    if let Err(e) = written {
        let _ = std::fs::remove_file(&out);
        return Err(e);
    }
    Ok((out, format))
}

/// 同目录里找一个没被占用的输出文件名：先 `<stem>.<ext>`，再 `<stem>-decrypted.<ext>`，最后带编号。
fn sibling_path(dir: &Path, stem: &str, ext: &str) -> PathBuf {
    let base = dir.join(format!("{stem}.{ext}"));
    if !base.exists() {
        return base;
    }
    let alt = dir.join(format!("{stem}-decrypted.{ext}"));
    if !alt.exists() {
        return alt;
    }
    for i in 1..1000 {
        let c = dir.join(format!("{stem} ({i}).{ext}"));
        if !c.exists() {
            return c;
        }
    }
    dir.join(format!("{stem}-decrypted.{ext}"))
}

/// 按偏移量 `offset` 解密一段数据。密钥长度 > 300 用 RC4，否则用 mapL。
fn decrypt_chunk(data: &mut [u8], key: &[u8], offset: u64) {
    if key.len() > 300 {
        rc4_decrypt(data, key, offset);
    } else {
        map_decrypt(data, key, offset);
    }
}

fn map_decrypt(data: &mut [u8], key: &[u8], offset: u64) {
    for (i, byte) in data.iter_mut().enumerate() {
        // 只有超过 0x7fff 的位置才回绕；32767 本身要保持原值，否则 Ogg 页的 CRC 会坏掉。
        let mut off = offset + i as u64;
        if off > 0x7fff {
            off %= 0x7fff;
        }
        let index = ((off * off + 71214) % key.len() as u64) as usize;
        let shift = (index as u32 & 7) + 4;
        // QMStreamEncrypt 的 mapL 不是普通循环移位：同一位移量往两边移再 OR。
        let v = ((key[index] as u32) << shift) | ((key[index] as u32) >> shift);
        *byte ^= v as u8;
    }
}

struct Rc4 {
    key_len: usize,
    key: Vec<u8>,
    base: Vec<u8>,
    hash: u32,
}

impl Rc4 {
    fn new(key: &[u8]) -> Rc4 {
        let n = key.len();
        let mut base: Vec<u8> = (0..n as u16).map(|x| x as u8).collect();
        let mut j = 0usize;
        for i in 0..n {
            j = (j + base[i] as usize + key[i % n] as usize) % n;
            base.swap(i, j);
        }
        let mut hash = 1u32;
        for v in key {
            if *v == 0 {
                continue;
            }
            let next = hash.wrapping_mul(*v as u32);
            if next == 0 || next <= hash {
                break;
            }
            hash = next;
        }
        Rc4 { key_len: n, key: key.to_vec(), base, hash }
    }

    fn skip(&self, id: u64) -> usize {
        let seed = self.key[id as usize % self.key_len];
        if seed == 0 {
            return 0;
        }
        ((self.hash as f64 / ((id + 1) as f64 * seed as f64)) * 100.0) as usize % self.key_len
    }

    fn segment(&self, data: &mut [u8], offset: u64) {
        let n = self.key_len;
        let mut b = self.base.clone();
        let mut j = 0usize;
        let mut k = 0usize;
        let skip = (offset % SEGMENT) as usize + self.skip(offset / SEGMENT);
        for step in 0..skip + data.len() {
            j = (j + 1) % n;
            k = (k + b[j] as usize) % n;
            b.swap(j, k);
            if step >= skip {
                data[step - skip] ^= b[(b[j] as usize + b[k] as usize) % n];
            }
        }
    }
}

fn rc4_decrypt(data: &mut [u8], key: &[u8], offset: u64) {
    let r = Rc4::new(key);
    let len = data.len() as u64;
    let mut done: u64 = 0;
    while done < len {
        let at = offset + done;
        if at < 128 {
            let count = (128 - at).min(len - done) as usize;
            for i in 0..count {
                data[done as usize + i] ^= r.key[r.skip(at + i as u64)];
            }
            done += count as u64;
            continue;
        }
        let block_end = (at / SEGMENT + 1) * SEGMENT;
        let count = (block_end - at).min(len - done) as usize;
        r.segment(&mut data[done as usize..done as usize + count], at);
        done += count as u64;
    }
}

fn tea_block(mut block: [u8; 8], key: &[u8; 16]) -> [u8; 8] {
    let mut v0 = u32::from_be_bytes([block[0], block[1], block[2], block[3]]);
    let mut v1 = u32::from_be_bytes([block[4], block[5], block[6], block[7]]);
    let k: [u32; 4] = [
        u32::from_be_bytes([key[0], key[1], key[2], key[3]]),
        u32::from_be_bytes([key[4], key[5], key[6], key[7]]),
        u32::from_be_bytes([key[8], key[9], key[10], key[11]]),
        u32::from_be_bytes([key[12], key[13], key[14], key[15]]),
    ];
    let mut sum = 0xe3779b90u32;
    for _ in 0..16 {
        v1 = v1.wrapping_sub(((v0 << 4).wrapping_add(k[2])) ^ (v0.wrapping_add(sum)) ^ ((v0 >> 5).wrapping_add(k[3])));
        v0 = v0.wrapping_sub(((v1 << 4).wrapping_add(k[0])) ^ (v1.wrapping_add(sum)) ^ ((v1 >> 5).wrapping_add(k[1])));
        sum = sum.wrapping_sub(0x9e3779b9);
    }
    block[..4].copy_from_slice(&v0.to_be_bytes());
    block[4..].copy_from_slice(&v1.to_be_bytes());
    block
}

/// 腾讯 TEA 解密（密文长度必须是 8 的倍数，尾部有 7 个 0 做校验）。
fn tea_decrypt(data: &[u8], key: &[u8; 16]) -> Result<Vec<u8>> {
    if data.len() < 16 || data.len() % 8 != 0 {
        bail!("TC-TEA 密文长度非法");
    }
    let mut previous = [0u8; 8];
    let mut current = [0u8; 8];
    current.copy_from_slice(&data[..8]);
    let mut block = tea_block(current, key);
    let padding = (block[0] & 7) as usize;
    let out_len = data
        .len()
        .checked_sub(10 + padding)
        .ok_or_else(|| anyhow::anyhow!("TC-TEA 填充非法"))?;
    let mut out = Vec::with_capacity(out_len);
    let mut input = 8usize;
    let mut pos = 1 + padding;
    let refill = |block: &mut [u8; 8], previous: &mut [u8; 8], current: &mut [u8; 8], input: &mut usize, pos: &mut usize| -> Result<()> {
        if *input + 8 > data.len() {
            bail!("TC-TEA 数据截断");
        }
        *previous = *current;
        current.copy_from_slice(&data[*input..*input + 8]);
        *input += 8;
        for i in 0..8 {
            block[i] ^= current[i];
        }
        *block = tea_block(*block, key);
        *pos = 0;
        Ok(())
    };
    // 密文头里有 2 个 salt 字节，跳过它们再取正文。
    for _ in 0..2 {
        if pos == 8 {
            refill(&mut block, &mut previous, &mut current, &mut input, &mut pos)?;
        }
        pos += 1;
    }
    while out.len() < out_len {
        if pos == 8 {
            refill(&mut block, &mut previous, &mut current, &mut input, &mut pos)?;
        }
        out.push(block[pos] ^ previous[pos]);
        pos += 1;
    }
    // 合法的 TC-TEA 正文后面是 7 个 0；不校验的话，长度刚好是 8 倍数的随机 key 会被当成 EncV1 主体。
    let mut zeros = 0usize;
    while zeros < 7 {
        if pos == 8 {
            refill(&mut block, &mut previous, &mut current, &mut input, &mut pos)?;
        }
        if block[pos] ^ previous[pos] != 0 {
            bail!("TC-TEA 尾部校验失败");
        }
        pos += 1;
        zeros += 1;
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn key_length_8_is_used_as_is() {
        let key = derive_key(&base64::engine::general_purpose::STANDARD.encode(b"12345678")).unwrap();
        assert_eq!(key.len(), 8);
    }

    #[test]
    fn format_detection_covers_common_containers() {
        assert_eq!(detect_format(b"fLaC\0\0\0\""), "flac");
        assert_eq!(detect_format(b"OggS\0"), "ogg");
        assert_eq!(detect_format(b"\0\0\0\0ftyp"), "m4a");
        assert_eq!(detect_format(b"ID3\0\0\0"), "mp3");
        assert_eq!(detect_format(b"whatever"), "bin");
    }

    #[test]
    fn map_rotation_matches_quirk() {
        // mapL 的双向移位，以及 32767 不回绕
        let key = vec![7u8; 32];
        let index = ((0x7fffu64 * 0x7fff + 71214) % 32) as usize;
        let shift = (index as u32 & 7) + 4;
        let mask = ((key[index] as u32) << shift | (key[index] as u32) >> shift) as u8;
        let mut a = vec![0x55u8; 16];
        map_decrypt(&mut a, &key, 0x7fff);
        assert_eq!(a[0], 0x55 ^ mask);
    }
}
