//! QQ 音乐非官方 Web 接口。接口与签名均来自开源社区的逆向结果，随时可能失效。
//! 播放只取普通音频（m4a/mp3）；下载优先取普通音频，付费加密格式（mflac/mgg/mmp4）用
//! 服务器给的 `ekey` 当场解密（见 `decrypt.rs`）。

use anyhow::{anyhow, bail, Context, Result};
use base64::Engine;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha1::{Digest, Sha1};
use std::collections::BTreeMap;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const UA: &str = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";
const REFERER: &str = "https://y.qq.com/";
const QQ_APPID: &str = "716027609";
const QQ_3RD_AID: &str = "100497308";
const WX_APPID: &str = "wx48db31d50e334801";

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct Song {
    pub mid: String,
    /// 数字 id（评论接口要用）；旧的缓存/下载记录里没有，为 0
    #[serde(default)]
    pub id: u64,
    /// QQ 标注的高潮/试听片段（毫秒），没有时为 0
    #[serde(default)]
    pub climax_begin: u32,
    #[serde(default)]
    pub climax_end: u32,
    pub media_mid: String,
    pub name: String,
    pub singer: String,
    pub album: String,
    pub album_mid: String,
    pub interval: u32,
    /// 1 = 需要付费/VIP 才能播放
    pub pay_play: u8,
    /// 1 = 需要付费/VIP 才能下载（官方只提供加密格式）
    pub pay_down: u8,
}

impl Song {
    fn from_json(v: &Value) -> Option<Song> {
        let mid = v["mid"].as_str()?.to_string();
        let singer = v["singer"]
            .as_array()
            .map(|a| a.iter().filter_map(|s| s["name"].as_str()).collect::<Vec<_>>().join(" / "))
            .unwrap_or_default();
        Some(Song {
            media_mid: v["file"]["media_mid"].as_str().filter(|s| !s.is_empty()).unwrap_or(&mid).to_string(),
            name: v["name"].as_str().or(v["title"].as_str()).unwrap_or("").to_string(),
            singer,
            album: v["album"]["name"].as_str().unwrap_or("").to_string(),
            album_mid: v["album"]["mid"].as_str().unwrap_or("").to_string(),
            interval: v["interval"].as_u64().unwrap_or(0) as u32,
            pay_play: v["pay"]["pay_play"].as_u64().unwrap_or(0) as u8,
            pay_down: v["pay"]["pay_down"].as_u64().unwrap_or(1) as u8,
            climax_begin: v["file"]["try_begin"].as_u64().unwrap_or(0) as u32,
            climax_end: v["file"]["try_end"].as_u64().unwrap_or(0) as u32,
            id: v["id"].as_u64().or_else(|| v["id"].as_str().and_then(|s| s.parse().ok())).unwrap_or(0),
            mid,
        })
    }

    pub fn cover_url(&self) -> Option<String> {
        (!self.album_mid.is_empty())
            .then(|| format!("https://y.qq.com/music/photo_new/T002R300x300M000{}.jpg", self.album_mid))
    }
}

/// 下载音质；所选音质没有时自动往下降一档
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Quality {
    Standard,
    High,
    Lossless,
}

/// 一次下载的结果。`path` 是要放进音乐库的文件：解密成功时是真实格式（flac/mp3/m4a），
/// 失败时是服务器给的加密文件；`format` 是它的扩展名，`note` 说明解密失败的原因。
#[derive(Clone, Debug)]
#[allow(dead_code)]
pub struct Downloaded {
    pub path: PathBuf,
    pub format: String,
    pub decrypted: bool,
    pub note: Option<String>,
}

#[derive(Clone, Debug, Serialize)]
pub struct Comment {
    pub nick: String,
    pub avatar: String,
    pub content: String,
    /// 秒级时间戳
    pub time: u64,
    pub praise: u64,
}

#[derive(Clone, Debug)]
pub struct Playlist {
    pub id: u64,
    /// 账号内的歌单序号（加歌/删歌要用）；旧接口拿不到时为 0
    pub dir_id: u64,
    pub name: String,
    pub count: u64,
    /// 歌单封面（https），可能为空
    pub pic: String,
}

const EXPIRED: &str = "未登录或登录已过期";

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct Session {
    pub uin: u64,
    pub musickey: String,
    /// 1 = 微信, 2 = QQ
    pub login_type: u8,
    // ---- 续期用（扫码登录时服务器一起返回；旧版本保存的会话没有这些字段）----
    #[serde(default)]
    pub refresh_key: String,
    #[serde(default)]
    pub refresh_token: String,
    #[serde(default)]
    pub openid: String,
    #[serde(default)]
    pub access_token: String,
    #[serde(default)]
    pub unionid: String,
    #[serde(default)]
    pub str_musicid: String,
    #[serde(default)]
    pub expired_at: i64,
    /// musickey 生成时间（秒）
    #[serde(default)]
    pub key_created: u64,
    /// musickey 有效期（秒）
    #[serde(default)]
    pub key_expires_in: u64,
}

impl Session {
    pub fn logged_in(&self) -> bool {
        self.uin != 0 && !self.musickey.is_empty()
    }

    /// 能否尝试续期。实测 QQ 登录只带 musicid + musickey 也能续期，
    /// 所以旧版本保存的会话（没有 refresh_key）同样可以续。
    pub fn can_refresh(&self) -> bool {
        self.logged_in()
    }

    /// 从登录/续期接口的 req.data 里取出会话；没给的字段沿用旧值
    fn from_login(d: &Value, login_type: u8, old: &Session) -> Option<Session> {
        let num = |k: &str| d[k].as_u64().or_else(|| d[k].as_str().and_then(|s| s.parse().ok()));
        let text = |k: &str, prev: &str| d[k].as_str().filter(|v| !v.is_empty()).unwrap_or(prev).to_string();
        let uin = num("musicid").or_else(|| num("str_musicid")).unwrap_or(0);
        let musickey = d["musickey"].as_str().unwrap_or("").to_string();
        if uin == 0 || musickey.is_empty() {
            return None;
        }
        Some(Session {
            uin,
            musickey,
            login_type,
            refresh_key: text("refresh_key", &old.refresh_key),
            refresh_token: text("refresh_token", &old.refresh_token),
            openid: text("openid", &old.openid),
            access_token: text("access_token", &old.access_token),
            unionid: text("unionid", &old.unionid),
            str_musicid: text("str_musicid", &old.str_musicid),
            expired_at: d["expired_at"].as_i64().unwrap_or(old.expired_at),
            key_created: num("musickeyCreateTime").unwrap_or_else(|| (now_ms() / 1000) as u64),
            key_expires_in: num("keyExpiresIn").unwrap_or(old.key_expires_in),
        })
    }
}

pub struct Api {
    agent: ureq::Agent,
    pub session: Mutex<Session>,
    guid: String,
}

fn https(u: &str) -> String {
    u.strip_prefix("http://").map(|r| format!("https://{r}")).unwrap_or_else(|| u.to_string())
}

fn now_ms() -> u128 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_millis()
}

pub fn config_dir() -> PathBuf {
    let base = std::env::var_os("XDG_CONFIG_HOME")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(std::env::var_os("HOME").unwrap_or_default()).join(".config"));
    let dir = base.join("shuiyun");
    // 改名前叫 qqmusic-rust：第一次启动时把旧目录（登录状态、设置）搬过来，免得重新登录
    let old = base.join("qqmusic-rust");
    if !dir.exists() && old.is_dir() {
        let _ = std::fs::rename(&old, &dir);
    }
    dir
}

/// QQ 登录用的 hash33（ptqrtoken / g_tk）
pub fn hash33(s: &str, init: i64) -> i64 {
    let mut h = init;
    for c in s.bytes() {
        h = h.wrapping_add((h << 5).wrapping_add(c as i64));
    }
    h & 0x7fff_ffff
}

/// musics.fcg 的请求签名（zzc 算法）
fn sign(body: &str) -> String {
    const P1: [usize; 8] = [23, 14, 6, 36, 16, 40, 7, 19];
    const P2: [usize; 8] = [16, 1, 32, 12, 19, 27, 8, 5];
    const SC: [u8; 20] = [89, 39, 179, 150, 218, 82, 58, 252, 177, 52, 186, 123, 120, 64, 242, 133, 143, 161, 121, 179];
    let h: Vec<u8> = Sha1::digest(body.as_bytes())
        .iter()
        .flat_map(|b| format!("{b:02X}").into_bytes())
        .collect();
    let pick = |idx: &[usize]| idx.iter().filter(|&&i| i < 40).map(|&i| h[i] as char).collect::<String>();
    let p3: Vec<u8> = SC
        .iter()
        .enumerate()
        .map(|(i, v)| v ^ u8::from_str_radix(std::str::from_utf8(&h[i * 2..i * 2 + 2]).unwrap(), 16).unwrap())
        .collect();
    let b64: String = base64::engine::general_purpose::STANDARD
        .encode(p3)
        .chars()
        .filter(|c| !matches!(c, '/' | '\\' | '+' | '='))
        .collect();
    format!("zzc{}{}{}", pick(&P1), b64, pick(&P2)).to_lowercase()
}

/// 从 Set-Cookie 里取出 name=value
fn collect_cookies(resp: &ureq::Response, jar: &mut BTreeMap<String, String>) {
    for c in resp.all("set-cookie") {
        if let Some((kv, _)) = c.split_once(';').or(Some((c, ""))) {
            if let Some((k, v)) = kv.split_once('=') {
                if !v.is_empty() {
                    jar.insert(k.trim().to_string(), v.trim().to_string());
                }
            }
        }
    }
}

fn cookie_header(jar: &BTreeMap<String, String>) -> String {
    jar.iter().map(|(k, v)| format!("{k}={v}")).collect::<Vec<_>>().join("; ")
}

/// 解析 QQ ptlogin 的 ptuiCB('x','y','url',...) 回调
fn parse_ptuicb(s: &str) -> Vec<String> {
    let inner = s.split_once('(').map(|x| x.1).unwrap_or("");
    inner.split("','").map(|p| p.trim_matches(|c| c == '\'' || c == ')' || c == ';' || c == ' ' || c == '\n').to_string()).collect()
}

pub enum QrState {
    Waiting,
    Scanned,
    Expired,
    Done,
}

pub struct QqQr {
    pub png: Vec<u8>,
    qrsig: String,
    /// 手机已确认、但换票（check_sig/OAuth）还没成功时保留的跳转地址和 cookie。
    /// ptqrlogin 只会返回一次成功，之后再轮询就是“已失效”，所以必须留着重试。
    pending: std::sync::Mutex<Option<(String, BTreeMap<String, String>)>>,
}

impl QqQr {
    pub fn sig(&self) -> &str {
        &self.qrsig
    }
    /// 进程被系统杀掉后，用保存下来的 qrsig 恢复轮询
    pub fn restore(qrsig: String) -> QqQr {
        QqQr { png: Vec::new(), qrsig, pending: Default::default() }
    }
}

pub struct WxQr {
    pub image: Vec<u8>,
    uuid: String,
    /// 微信已确认、但 code 换 musickey 还没成功时保留的 code
    pending: std::sync::Mutex<Option<String>>,
}

impl WxQr {
    pub fn sig(&self) -> &str {
        &self.uuid
    }
    pub fn restore(uuid: String) -> WxQr {
        WxQr { image: Vec::new(), uuid, pending: Default::default() }
    }
}

impl Api {
    pub fn new() -> Api {
        let agent = ureq::AgentBuilder::new()
            .timeout(Duration::from_secs(20))
            .redirects(0)
            .user_agent(UA)
            .build();
        let session = std::fs::read_to_string(config_dir().join("session.json"))
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        Api { agent, session: Mutex::new(session), guid: format!("{}", now_ms() % 10_000_000_000) }
    }

    pub fn session(&self) -> Session {
        self.session.lock().unwrap().clone()
    }

    fn save_session(&self, s: Session) -> Result<()> {
        let dir = config_dir();
        std::fs::create_dir_all(&dir)?;
        let path = dir.join("session.json");
        std::fs::write(&path, serde_json::to_string(&s)?)?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            std::fs::set_permissions(&path, std::fs::Permissions::from_mode(0o600))?;
        }
        *self.session.lock().unwrap() = s;
        Ok(())
    }

    pub fn logout(&self) {
        let _ = std::fs::remove_file(config_dir().join("session.json"));
        *self.session.lock().unwrap() = Session::default();
    }

    fn comm(&self) -> Value {
        let s = self.session();
        if s.logged_in() {
            json!({"ct": "19", "cv": "1859", "uin": s.uin.to_string(), "authst": s.musickey,
                   "tmeLoginType": s.login_type.to_string()})
        } else {
            json!({"ct": "19", "cv": "1859", "uin": "0"})
        }
    }

    fn auth_cookie(&self) -> String {
        let s = self.session();
        if s.logged_in() {
            format!(
                "uin={0}; qqmusic_key={1}; qm_keyst={1}; tmeLoginType={2}",
                s.uin, s.musickey, s.login_type
            )
        } else {
            String::new()
        }
    }

    /// 调用 musics.fcg 的单个模块方法，返回 req.data。
    /// 登录过期（1000）时先自动续期一次再重试。
    fn call(&self, module: &str, method: &str, param: Value) -> Result<Value> {
        match self.call_once(module, method, param.clone()) {
            Err(e) if e.to_string().starts_with(EXPIRED) && self.session().can_refresh() && self.refresh_login().is_ok() => {
                self.call_once(module, method, param)
            }
            r => r,
        }
    }

    fn call_once(&self, module: &str, method: &str, param: Value) -> Result<Value> {
        let body = json!({"comm": self.comm(), "req": {"module": module, "method": method, "param": param}});
        let body = serde_json::to_string(&body)?;
        let url = format!("https://u.y.qq.com/cgi-bin/musics.fcg?_={}&sign={}", now_ms(), sign(&body));
        let resp = self
            .agent
            .post(&url)
            .set("Referer", REFERER)
            .set("Content-Type", "application/json")
            .set("Cookie", &self.auth_cookie())
            .send_string(&body)?;
        let v: Value = serde_json::from_str(&resp.into_string()?)?;
        let code = v["req"]["code"].as_i64().unwrap_or(-1);
        match code {
            0 => Ok(v["req"]["data"].clone()),
            1000 => bail!("{EXPIRED}，请重新登录"),
            _ => bail!("接口返回错误 {code}（{module}.{method}）"),
        }
    }

    pub fn search(&self, query: &str, page: u32) -> Result<Vec<Song>> {
        let d = self.call(
            "music.search.SearchCgiService",
            "DoSearchForQQMusicDesktop",
            json!({"query": query, "num_per_page": 30, "page_num": page, "search_type": 0}),
        )?;
        Ok(songs_of(&d["body"]["song"]["list"]))
    }

    /// 获取可播放 URL。返回 Ok(None) 表示该账号无权播放（VIP/付费/无版权）。
    pub fn song_url(&self, song: &Song) -> Result<Option<String>> {
        let s = self.session();
        if !s.logged_in() {
            bail!("QQ 音乐现在要求登录后才能获取播放地址，请先登录");
        }
        for (pre, ext) in [("C400", "m4a"), ("M500", "mp3")] {
            if let Some((url, _)) = self.vkey_url(song, &format!("{pre}{}.{ext}", song.media_mid))? {
                return Ok(Some(url));
            }
        }
        Ok(None)
    }

    /// 取播放/下载 URL，以及服务器给的解密 key（`ekey`，可能为空）。
    fn vkey_url(&self, song: &Song, filename: &str) -> Result<Option<(String, String)>> {
        let d = self.call(
            "vkey.GetVkeyServer",
            "CgiGetVkey",
            json!({"guid": self.guid, "songmid": [song.mid], "songtype": [0], "uin": self.session().uin.to_string(),
                   "loginflag": 1, "platform": "20", "filename": [filename]}),
        )?;
        let mi = &d["midurlinfo"][0];
        let purl = mi["purl"].as_str().unwrap_or("");
        if purl.is_empty() {
            return Ok(None);
        }
        let sip = self.sip(&d);
        Ok(Some((format!("{sip}{purl}"), mi["ekey"].as_str().unwrap_or("").to_string())))
    }

    /// 下载用的 vkey（`songtype: 1`）：加密格式往往只有这条路给，返回的 `ekey` 用来解密。
    fn vkey_download(&self, song: &Song, filename: &str) -> Result<Option<(String, String)>> {
        let d = self.call(
            "vkey.GetVkeyServer",
            "CgiGetVkey",
            json!({"guid": self.guid, "songmid": [song.mid], "songtype": [1], "uin": self.session().uin.to_string(),
                   "loginflag": 1, "platform": "20", "filename": [filename]}),
        )?;
        let mi = &d["midurlinfo"][0];
        let purl = mi["purl"].as_str().unwrap_or("");
        if purl.is_empty() {
            return Ok(None);
        }
        let sip = self.sip(&d);
        Ok(Some((format!("{sip}{purl}"), mi["ekey"].as_str().unwrap_or("").to_string())))
    }

    /// 加密文件的解密 key。vkey 一般已经带在 `ekey` 里；没带时向 `music.vkey.GetEVkey` 要一次。
    fn evkey(&self, song: &Song, filename: &str, got: &str) -> String {
        if !got.is_empty() {
            return got.to_string();
        }
        self.call(
            "music.vkey.GetEVkey",
            "CgiGetEVkey",
            json!({"filename": [filename], "guid": self.guid, "songmid": [song.mid], "songtype": [1],
                   "uin": self.session().uin.to_string(), "loginflag": 1, "platform": "20", "ctx": 1}),
        )
        .ok()
        .and_then(|d| Some(d["midurlinfo"][0]["ekey"].as_str().unwrap_or("").to_string()))
        .unwrap_or_default()
    }

    fn sip(&self, d: &Value) -> String {
        d["sip"]
            .as_array()
            .and_then(|a| a.iter().filter_map(|x| x.as_str()).find(|x| x.starts_with("https")))
            .unwrap_or("https://isure.stream.qqmusic.qq.com/")
            .to_string()
    }

    /// 下载到 dir。先取服务器给的**普通**音频（flac/mp3/m4a，任何播放器都能放）；
    /// 只有付费下载的歌才取加密格式（mflac/mgg），并用服务器给的 `ekey` 当场解密。
    /// 解密失败时保留加密原件，`decrypted` 为 false 并在 `note` 里说明原因。
    pub fn download(&self, song: &Song, dir: &Path, quality: Quality) -> Result<Downloaded> {
        if !self.session().logged_in() {
            bail!("请先登录");
        }
        let encrypted = song.pay_down != 0;
        const PLAIN: [(&str, &str); 4] = [("F000", "flac"), ("M800", "mp3"), ("M500", "mp3"), ("C400", "m4a")];
        const ENC: [(&str, &str); 4] = [("F0M0", "mflac"), ("O800", "mgg"), ("O600", "mgg"), ("O400", "mgg")];
        let start = match quality {
            Quality::Lossless => 0,
            Quality::High => 1,
            Quality::Standard => 2,
        };
        // 同一音质档先试普通格式，再试加密格式；所选音质没有时自动降/升一档。
        let mut candidates: Vec<(&str, &str, bool)> = Vec::new();
        for i in (start..PLAIN.len()).chain((0..start).rev()) {
            candidates.push((PLAIN[i].0, PLAIN[i].1, false));
            if encrypted {
                candidates.push((ENC[i].0, ENC[i].1, true));
            }
        }
        let base: String = format!("{} - {}", song.singer, song.name)
            .chars()
            .map(|c| if c == '/' || c == '\\' || c.is_control() { '_' } else { c })
            .collect();
        std::fs::create_dir_all(dir)?;
        for (pre, ext, enc) in candidates {
            let filename = format!("{pre}{}.{ext}", song.media_mid);
            let got = if enc { self.vkey_download(song, &filename)? } else { self.vkey_url(song, &filename)? };
            let Some((url, ekey)) = got else { continue };
            let path = dir.join(format!("{base}.{ext}"));
            if !path.exists() {
                let part = dir.join(format!("{base}.{ext}.part"));
                // 服务器有时给了地址但 CDN 上没有这个音质的文件（404），换下一档
                let resp = match self.agent.get(&url).timeout(Duration::from_secs(900)).call() {
                    Ok(r) => r,
                    Err(ureq::Error::Status(..)) => continue,
                    Err(_) => bail!("网络错误，下载中断"),
                };
                let mut f = std::fs::File::create(&part)?;
                if std::io::copy(&mut resp.into_reader(), &mut f).is_err() {
                    let _ = std::fs::remove_file(&part);
                    bail!("网络错误，下载中断");
                }
                std::fs::rename(&part, &path)?;
            }
            if let Ok(lrc) = self.lyric(song) {
                if !lrc.trim().is_empty() {
                    let _ = std::fs::write(dir.join(format!("{base}.lrc")), lrc);
                }
            }
            if ext == "mflac" || ext == "mgg" || ext == "mmp4" {
                let key = self.evkey(song, &filename, &ekey);
                match crate::decrypt::to_plain(&path, &key) {
                    Ok((out, format)) => {
                        // 解密成功：加密原件没用了，删掉免得两个版本混在音乐目录里
                        let _ = std::fs::remove_file(&path);
                        return Ok(Downloaded { path: out, format: format.to_string(), decrypted: true, note: None });
                    }
                    Err(e) => {
                        return Ok(Downloaded {
                            path,
                            format: ext.to_string(),
                            decrypted: false,
                            note: Some(format!("{e:#}")),
                        });
                    }
                }
            }
            return Ok(Downloaded { path, format: ext.to_string(), decrypted: false, note: None });
        }
        bail!("《{}》没有可下载的音源（无权限或该音质不存在）", song.name)
    }

    pub fn lyric(&self, song: &Song) -> Result<String> {
        let d = self.call(
            "music.musichallSong.PlayLyricInfo",
            "GetPlayLyricInfo",
            json!({"songMID": song.mid, "songID": 0}),
        )?;
        let b = d["lyric"].as_str().unwrap_or("");
        Ok(String::from_utf8_lossy(&base64::engine::general_purpose::STANDARD.decode(b)?).into_owned())
    }

    pub fn get_bytes(&self, url: &str) -> Result<Vec<u8>> {
        let resp = self.agent.get(url).set("Referer", REFERER).call()?;
        let mut buf = Vec::new();
        resp.into_reader().take(8 << 20).read_to_end(&mut buf)?;
        Ok(buf)
    }

    pub fn user_playlists(&self) -> Result<Vec<Playlist>> {
        let s = self.session();
        if !s.logged_in() {
            bail!("请先登录");
        }
        let d = self.call("music.musicasset.PlaylistBaseRead", "GetPlaylistByUin", json!({"uin": s.uin.to_string()}));
        if let Ok(d) = &d {
            if let Some(list) = d["v_playlist"].as_array().filter(|l| !l.is_empty()) {
                return Ok(list
                    .iter()
                    .map(|p| Playlist {
                        id: p["tid"].as_u64().unwrap_or(0),
                        dir_id: p["dirId"].as_u64().unwrap_or(0),
                        name: p["dirName"].as_str().unwrap_or("").to_string(),
                        count: p["songNum"].as_u64().unwrap_or(0),
                        pic: https(p["picUrl"].as_str().or(p["bigpicUrl"].as_str()).unwrap_or("")),
                    })
                    .collect());
            }
        }
        // 旧接口兜底
        let url = format!(
            "https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss?hostuin={0}&sin=0&size=200&g_tk=5381&loginUin={0}&format=json&inCharset=utf-8&outCharset=utf-8",
            s.uin
        );
        let resp = self.agent.get(&url).set("Referer", REFERER).set("Cookie", &self.auth_cookie()).call()?;
        let v: Value = serde_json::from_str(&resp.into_string()?)?;
        let list = v["data"]["disslist"].as_array().ok_or_else(|| anyhow!("获取歌单失败：{}", v["msg"]))?;
        Ok(list
            .iter()
            .map(|p| Playlist {
                id: p["tid"].as_u64().unwrap_or(0),
                dir_id: p["dirid"].as_u64().unwrap_or(0),
                name: p["diss_name"].as_str().unwrap_or("").to_string(),
                count: p["song_cnt"].as_u64().unwrap_or(0),
                pic: https(p["diss_cover"].as_str().unwrap_or("")),
            })
            .filter(|p| p.id != 0)
            .collect())
    }

    /// 当前登录用户的头像地址
    pub fn avatar_url(&self) -> Result<String> {
        let s = self.session();
        let url = format!(
            "https://c.y.qq.com/rsc/fcgi-bin/fcg_get_profile_homepage.fcg?format=json&cid=205360838&userid={}&reqfrom=1",
            s.uin
        );
        let resp = self.agent.get(&url).set("Referer", REFERER).set("Cookie", &self.auth_cookie()).call()?;
        let v: Value = serde_json::from_str(&resp.into_string()?)?;
        let pic = v["data"]["creator"]["headpic"].as_str().filter(|p| !p.is_empty()).context("没有头像")?;
        Ok(pic.replacen("http://", "https://", 1))
    }

    pub fn playlist_songs(&self, id: u64) -> Result<Vec<Song>> {
        let d = self.call(
            "music.srfDissInfo.aiDissInfo",
            "uniform_get_Dissinfo",
            json!({"disstid": id, "song_begin": 0, "song_num": 1000, "onlysonglist": 0, "tag": 1, "userinfo": 1}),
        )?;
        Ok(songs_of(&d["songlist"]))
    }

    /// 在 QQ 音乐云端新建歌单，返回 (tid, dirId)
    pub fn create_playlist(&self, name: &str) -> Result<(u64, u64)> {
        let name = name.trim();
        if name.is_empty() {
            bail!("歌单名不能为空");
        }
        if !self.session().logged_in() {
            bail!("请先登录");
        }
        let d = self.call("music.musicasset.PlaylistBaseWrite", "AddPlaylist", json!({"dirName": name}))?;
        if d["retCode"].as_i64().unwrap_or(0) != 0 {
            bail!("新建歌单失败：{}", d["msg"].as_str().filter(|m| !m.is_empty()).unwrap_or("QQ 音乐拒绝了这个名字"));
        }
        let r = &d["result"];
        Ok((r["tid"].as_u64().unwrap_or(0), r["dirId"].as_u64().unwrap_or(0)))
    }

    /// 把歌加到自己的歌单（dirId，「我喜欢」也是其中一个）。返回 true 表示歌单里本来就有
    pub fn add_to_playlist(&self, dir_id: u64, song: &Song) -> Result<bool> {
        if dir_id == 0 {
            bail!("这个歌单不能加歌");
        }
        let id = if song.id != 0 { song.id } else { self.song_id(&song.mid)? };
        let d = self.call(
            "music.musicasset.PlaylistDetailWrite",
            "AddSonglist",
            json!({"dirId": dir_id, "v_songInfo": [{"songType": 0, "songId": id}]}),
        )?;
        if d["retCode"].as_i64().unwrap_or(0) != 0 {
            bail!("加入歌单失败：{}", d["msg"].as_str().unwrap_or(""));
        }
        Ok(d["result"]["songlist"][0]["existed"].as_i64().unwrap_or(0) != 0)
    }

    /// 每日 30 首：QQ 音乐首页推荐流「为你打造」里标题为「每日30首」的歌单卡片，
    /// 歌单 id 每个账号固定，内容每天更新一次。
    pub fn daily30(&self) -> Result<Vec<Song>> {
        if !self.session().logged_in() {
            bail!("请先登录");
        }
        let d = self.call("music.recommend.RecommendFeed", "get_recommend_feed", json!({"direction": 0, "page": 1, "s_num": 0}))?;
        let id = d["v_shelf"]
            .as_array()
            .into_iter()
            .flatten()
            .flat_map(|sh| sh["v_niche"].as_array().into_iter().flatten())
            .flat_map(|n| n["v_card"].as_array().into_iter().flatten())
            .find(|c| c["title"].as_str().is_some_and(|t| t.contains("每日30首")))
            .and_then(|c| c["id"].as_str().and_then(|s| s.parse::<u64>().ok()).or(c["id"].as_u64()))
            .context("推荐流里没有每日30首")?;
        self.playlist_songs(id)
    }

    /// 歌曲的数字 id（旧的播放/下载记录里只有 mid）
    pub fn song_id(&self, mid: &str) -> Result<u64> {
        let d = self.call("music.pf_song_detail_svr", "get_song_detail_yqq", json!({"song_type": 0, "song_mid": mid}))?;
        d["track_info"]["id"].as_u64().filter(|&i| i != 0).context("查不到这首歌")
    }

    /// 歌曲热门评论（只读），page 从 0 开始。返回 (评论, 总评论数, 是否还有更多)
    pub fn comments(&self, song_id: u64, mid: &str, page: u32) -> Result<(Vec<Comment>, u64, bool)> {
        let song_id = if song_id != 0 { song_id } else { self.song_id(mid)? };
        let d = self.call(
            "music.globalComment.CommentRead",
            "GetHotCommentList",
            json!({"BizType": 1, "BizId": song_id.to_string(), "LastCommentSeqNo": "", "PageSize": 20,
                   "PageNum": page, "HotType": 1, "WithAirborne": 0, "PicEnable": 1}),
        )?;
        let l = &d["CommentList"];
        let list = l["Comments"]
            .as_array()
            .into_iter()
            .flatten()
            .map(|c| Comment {
                nick: c["Nick"].as_str().unwrap_or("").to_string(),
                avatar: https(c["Avatar"].as_str().unwrap_or("")),
                content: c["Content"].as_str().unwrap_or("").trim().to_string(),
                time: c["PubTime"].as_u64().unwrap_or(0),
                praise: c["PraiseNum"].as_u64().unwrap_or(0),
            })
            .filter(|c| !c.content.is_empty())
            .collect();
        let total = d["TotalCmNum"].as_u64().or(l["Total"].as_u64()).unwrap_or(0);
        Ok((list, total, l["HasMore"].as_u64().unwrap_or(0) == 1))
    }

    /// “猜你喜欢”个性电台（需要登录）
    /// 猜你喜欢电台每次只给 5 首左右，而且只有一批接一批地要才会给新歌（并发请求会拿到同一批），
    /// 所以顺序多取几批、去重，凑够 GUESS_COUNT 首。
    pub fn guess_you_like(&self) -> Result<Vec<Song>> {
        const GUESS_COUNT: usize = 30;
        let mut out: Vec<Song> = Vec::new();
        let mut seen = std::collections::HashSet::new();
        let mut empty = 0;
        for _ in 0..12 {
            let d = match self.call(
                "music.radioProxy.MbTrackRadioSvr",
                "get_radio_track",
                json!({"id": 99, "num": 20, "from": 0, "scene": 0, "song_ids": [], "ext": {"bluetooth": ""}, "should_count_down": 1}),
            ) {
                Ok(d) => d,
                // 第一批就失败才报错；后面某批失败就先返回已经拿到的
                Err(e) if out.is_empty() => return Err(e),
                Err(_) => break,
            };
            let before = out.len();
            for s in songs_of(&d["tracks"]) {
                if seen.insert(s.mid.clone()) {
                    out.push(s);
                }
            }
            if out.len() >= GUESS_COUNT {
                break;
            }
            // 连续两批都没有新歌，说明电台给不出更多了
            if out.len() == before {
                empty += 1;
                if empty >= 2 {
                    break;
                }
            } else {
                empty = 0;
            }
        }
        out.truncate(GUESS_COUNT);
        Ok(out)
    }

    // ---------------- 登录：QQ 扫码 ----------------

    pub fn qq_qr(&self) -> Result<QqQr> {
        let url = format!(
            "https://ssl.ptlogin2.qq.com/ptqrshow?appid={QQ_APPID}&e=2&l=M&s=3&d=72&v=4&t=0.{}&daid=383&pt_3rd_aid={QQ_3RD_AID}",
            now_ms()
        );
        let resp = self.agent.get(&url).set("Referer", "https://xui.ptlogin2.qq.com/").call()?;
        let mut jar = BTreeMap::new();
        collect_cookies(&resp, &mut jar);
        let qrsig = jar.remove("qrsig").context("没有拿到 qrsig")?;
        let mut png = Vec::new();
        resp.into_reader().read_to_end(&mut png)?;
        Ok(QqQr { png, qrsig, pending: Default::default() })
    }

    pub fn qq_qr_poll(&self, qr: &QqQr) -> Result<QrState> {
        let retry = qr.pending.lock().unwrap().clone();
        if let Some((jump, jar)) = retry {
            self.qq_finish(&jump, jar)?;
            *qr.pending.lock().unwrap() = None;
            return Ok(QrState::Done);
        }
        let url = format!(
            "https://ssl.ptlogin2.qq.com/ptqrlogin?u1=https%3A%2F%2Fgraph.qq.com%2Foauth2.0%2Flogin_jump&ptqrtoken={}&ptredirect=0&h=1&t=1&g=1&from_ui=1&ptlang=2052&action=0-0-{}&js_ver=20102616&js_type=1&pt_uistyle=40&aid={QQ_APPID}&daid=383&pt_3rd_aid={QQ_3RD_AID}&has_onekey=1",
            hash33(&qr.qrsig, 0),
            now_ms()
        );
        let resp = self
            .agent
            .get(&url)
            .set("Referer", "https://xui.ptlogin2.qq.com/")
            .set("Cookie", &format!("qrsig={}", qr.qrsig))
            .call()?;
        let mut jar = BTreeMap::new();
        collect_cookies(&resp, &mut jar);
        let text = resp.into_string()?;
        let parts = parse_ptuicb(&text);
        match parts.first().map(String::as_str) {
            Some("66") => Ok(QrState::Waiting),
            Some("67") => Ok(QrState::Scanned),
            Some("65") => Ok(QrState::Expired),
            Some("0") => {
                let jump = parts.get(2).cloned().unwrap_or_default();
                *qr.pending.lock().unwrap() = Some((jump.clone(), jar.clone()));
                self.qq_finish(&jump, jar)?;
                *qr.pending.lock().unwrap() = None;
                Ok(QrState::Done)
            }
            _ => bail!("扫码状态异常：{}", parts.get(4).cloned().unwrap_or(text)),
        }
    }

    fn qq_finish(&self, jump: &str, mut jar: BTreeMap<String, String>) -> Result<()> {
        // 1. check_sig，拿到 p_skey 等 cookie
        let resp = self.agent.get(jump).set("Cookie", &cookie_header(&jar)).call()?;
        collect_cookies(&resp, &mut jar);
        let p_skey = jar.get("p_skey").cloned().context("登录失败：没有拿到 p_skey")?;
        let g_tk = hash33(&p_skey, 5381);
        // 2. 授权给 QQ 音乐（graph.qq.com OAuth）
        let resp = self
            .agent
            .post("https://graph.qq.com/oauth2.0/authorize")
            .set("Cookie", &cookie_header(&jar))
            .set("Referer", "https://graph.qq.com/")
            .send_form(&[
                ("response_type", "code"),
                ("client_id", QQ_3RD_AID),
                ("redirect_uri", "https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https://y.qq.com/"),
                ("scope", "get_user_info,get_app_friends"),
                ("state", "state"),
                ("switch", ""),
                ("from_ptlogin", "1"),
                ("src", "1"),
                ("update_auth", "1"),
                ("openapi", "1010_1030"),
                ("g_tk", &g_tk.to_string()),
                ("auth_time", &now_ms().to_string()),
                ("ui", &self.guid),
            ])?;
        let loc = resp.header("location").unwrap_or("").to_string();
        let code = loc
            .split(['?', '&'])
            .find_map(|kv| kv.strip_prefix("code="))
            .context("登录失败：OAuth 没有返回 code")?
            .to_string();
        // 3. 用 code 换 QQ 音乐的 musickey
        let body = json!({"comm": {"g_tk": g_tk, "platform": "yqq", "ct": 24, "cv": 0},
                          "req": {"module": "QQConnectLogin.LoginServer", "method": "QQLogin", "param": {"code": code}}});
        self.exchange_login(body, 2)
    }

    // ---------------- 登录：微信扫码 ----------------

    pub fn wx_qr(&self) -> Result<WxQr> {
        let url = format!(
            "https://open.weixin.qq.com/connect/qrconnect?appid={WX_APPID}&redirect_uri=https%3A%2F%2Fy.qq.com%2Fportal%2Fwx_redirect.html%3Flogin_type%3D2%26surl%3Dhttps%3A%2F%2Fy.qq.com%2F&response_type=code&scope=snsapi_login&state=STATE&href=https%3A%2F%2Fy.qq.com%2Fmediastyle%2Fmusic_v17%2Fsrc%2Fcss%2Fpopup_wechat.css%23wechat_redirect"
        );
        let html = self.agent.get(&url).call()?.into_string()?;
        let uuid = html
            .split("/connect/qrcode/")
            .nth(1)
            .and_then(|s| s.split(|c: char| c == '"' || c == '\'' || c == '?').next())
            .context("没有找到微信二维码")?
            .to_string();
        let image = self.get_bytes(&format!("https://open.weixin.qq.com/connect/qrcode/{uuid}"))?;
        Ok(WxQr { image, uuid, pending: Default::default() })
    }

    /// 微信长轮询（服务器会挂起最多约 25 秒）
    pub fn wx_qr_poll(&self, qr: &WxQr) -> Result<QrState> {
        let retry = qr.pending.lock().unwrap().clone();
        if let Some(code) = retry {
            self.wx_exchange(&code)?;
            *qr.pending.lock().unwrap() = None;
            return Ok(QrState::Done);
        }
        let url = format!("https://lp.open.weixin.qq.com/connect/l/qrconnect?uuid={}&_={}", qr.uuid, now_ms());
        let text = self.agent.get(&url).timeout(Duration::from_secs(40)).call()?.into_string()?;
        let errcode = text.split("wx_errcode=").nth(1).and_then(|s| s.split(';').next()).unwrap_or("");
        match errcode {
            "408" => Ok(QrState::Waiting),
            "404" => Ok(QrState::Scanned),
            "402" | "403" => Ok(QrState::Expired),
            "405" => {
                let code = text
                    .split("wx_code='")
                    .nth(1)
                    .and_then(|s| s.split('\'').next())
                    .filter(|c| !c.is_empty())
                    .context("微信没有返回 code")?;
                *qr.pending.lock().unwrap() = Some(code.to_string());
                self.wx_exchange(code)?;
                *qr.pending.lock().unwrap() = None;
                Ok(QrState::Done)
            }
            _ => bail!("微信扫码状态异常：{text}"),
        }
    }

    fn wx_exchange(&self, code: &str) -> Result<()> {
        let body = json!({"comm": {"tmeAppID": "qqmusic", "tmeLoginType": "1", "platform": "yqq", "ct": 24, "cv": 0},
                          "req": {"module": "music.login.LoginServer", "method": "Login",
                                  "param": {"code": code, "strAppid": WX_APPID}}});
        self.exchange_login(body, 1)
    }

    fn exchange_login(&self, body: Value, login_type: u8) -> Result<()> {
        let resp = self
            .agent
            .post("https://u.y.qq.com/cgi-bin/musicu.fcg")
            .set("Referer", REFERER)
            .set("Content-Type", "application/json")
            .send_string(&body.to_string())?;
        let v: Value = serde_json::from_str(&resp.into_string()?)?;
        let s = Session::from_login(&v["req"]["data"], login_type, &Session::default())
            .with_context(|| format!("换取 musickey 失败（code {}）", v["req"]["code"]))?;
        self.save_session(s)
    }

    // ---------------- 登录续期 ----------------

    /// 用 refresh_key/refresh_token 换一个新的 musickey（和官方网页版一样），不用重新扫码。
    pub fn refresh_login(&self) -> Result<()> {
        let s = self.session();
        if !s.can_refresh() {
            bail!("未登录");
        }
        self.do_refresh(s)
    }

    fn do_refresh(&self, s: Session) -> Result<()> {
        let str_musicid = if s.str_musicid.is_empty() { s.uin.to_string() } else { s.str_musicid.clone() };
        let param = if s.login_type == 1 {
            json!({"openid": s.openid, "refresh_token": s.refresh_token, "str_musicid": str_musicid,
                   "musickey": s.musickey, "unionid": s.unionid, "refresh_key": s.refresh_key, "loginMode": 2})
        } else {
            json!({"openid": s.openid, "access_token": s.access_token, "refresh_token": s.refresh_token,
                   "expired_in": s.expired_at, "musicid": s.uin, "musickey": s.musickey,
                   "refresh_key": s.refresh_key, "loginMode": 2})
        };
        let body = json!({"comm": {"ct": "19", "cv": "1859", "uin": s.uin.to_string(), "authst": s.musickey,
                                   "tmeAppID": "qqmusic", "tmeLoginType": s.login_type.to_string()},
                          "req": {"module": "music.login.LoginServer", "method": "Login", "param": param}});
        let resp = self
            .agent
            .post("https://u.y.qq.com/cgi-bin/musicu.fcg")
            .set("Referer", REFERER)
            .set("Content-Type", "application/json")
            .set("Cookie", &self.auth_cookie())
            .send_string(&body.to_string())?;
        let v: Value = serde_json::from_str(&resp.into_string()?)?;
        let code = v["req"]["code"].as_i64().unwrap_or(-1);
        if code != 0 {
            bail!("登录续期失败（code {code}），请重新扫码登录");
        }
        let new = Session::from_login(&v["req"]["data"], s.login_type, &s)
            .with_context(|| format!("登录续期失败：没有返回新的 musickey（code {code}）"))?;
        self.save_session(new)
    }

    /// 启动时调用：用掉一半有效期（最多 12 小时）就续期一次。返回是否续期了。
    pub fn refresh_if_needed(&self) -> Result<bool> {
        let s = self.session();
        if !s.can_refresh() {
            return Ok(false);
        }
        let now = (now_ms() / 1000) as u64;
        let limit = if s.key_expires_in > 0 { (s.key_expires_in / 2).min(12 * 3600) } else { 12 * 3600 };
        if s.key_created > 0 && now.saturating_sub(s.key_created) < limit {
            return Ok(false);
        }
        self.refresh_login()?;
        Ok(true)
    }

    // ---------------- 登录：粘贴 Cookie ----------------

    pub fn login_with_cookie(&self, cookie: &str) -> Result<()> {
        let mut map = BTreeMap::new();
        for kv in cookie.split(';') {
            if let Some((k, v)) = kv.split_once('=') {
                map.insert(k.trim().to_string(), v.trim().to_string());
            }
        }
        let key = map
            .get("qqmusic_key")
            .or(map.get("qm_keyst"))
            .cloned()
            .context("Cookie 里没有 qqmusic_key 或 qm_keyst")?;
        let wx = map.get("wxuin").is_some() || map.get("tmeLoginType").map(String::as_str) == Some("1");
        let uin_raw = map.get("uin").or(map.get("wxuin")).or(map.get("p_uin")).context("Cookie 里没有 uin")?;
        let uin: u64 = uin_raw.trim_start_matches(|c: char| !c.is_ascii_digit() || c == '0').parse().context("uin 格式不对")?;
        self.save_session(Session { uin, musickey: key, login_type: if wx { 1 } else { 2 }, ..Default::default() })
    }
}

fn songs_of(v: &Value) -> Vec<Song> {
    v.as_array().map(|a| a.iter().filter_map(Song::from_json).collect()).unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ptuicb() {
        let p = parse_ptuicb("ptuiCB('0','0','https://a.b/c?x=1','0','登录成功！', 'nick')");
        assert_eq!(p[0], "0");
        assert_eq!(p[2], "https://a.b/c?x=1");
    }

    #[test]
    fn sign_shape() {
        let s = sign("{}");
        assert!(s.starts_with("zzc"));
    }
}


#[cfg(test)]
mod live {
    use super::*;

    /// 续期接口实测（成功会写回 session.json）：cargo test --release -- --ignored --nocapture live::refresh
    #[test]
    #[ignore]
    fn refresh() {
        let api = Api::new();
        let before = api.session();
        println!("before: uin={} can_refresh={} created={} expires_in={}", before.uin, before.can_refresh(), before.key_created, before.key_expires_in);
        let r = if before.can_refresh() { api.refresh_login() } else { api.do_refresh(before.clone()) };
        let after = api.session();
        println!("result: {:?}", r.as_ref().err());
        println!("key changed: {}  refresh_key: {}  refresh_token: {}  created={} expires_in={}",
                 after.musickey != before.musickey, !after.refresh_key.is_empty(), !after.refresh_token.is_empty(),
                 after.key_created, after.key_expires_in);
        if r.is_ok() {
            println!("guess after refresh: {:?}", api.guess_you_like().map(|g| g.len()));
        }
    }

    #[test]
    #[ignore]
    fn daily_and_comments() {
        let api = Api::new();
        let d = api.daily30().unwrap();
        println!("daily30: {} 首, 首歌 {} id={}", d.len(), d[0].name, d[0].id);
        let (c, total, more) = api.comments(0, &d[0].mid, 0).unwrap();
        println!("song_id by mid = {:?}", api.song_id(&d[0].mid));
        println!("comments: {} 条 / 共 {total}, more={more}, top={:?}", c.len(), c.first().map(|c| (&c.nick, c.praise)));
        let (c2, _, _) = api.comments(d[0].id, "", 1).unwrap();
        println!("page2: {} 条, 与第一页不同={}", c2.len(), c2.first().map(|x| x.content.clone()) != c.first().map(|x| x.content.clone()));
    }

    #[test]
    #[ignore]
    fn guess() {
        let t = std::time::Instant::now();
        let g = Api::new().guess_you_like().unwrap();
        println!("guess: {} 首, {:?}", g.len(), t.elapsed());
    }

    /// 需要已登录：QQMUSIC_DL_DIR=/tmp/x cargo test --release -- --ignored --nocapture
    #[test]
    #[ignore]
    fn download() {
        let api = Api::new();
        let dir = PathBuf::from(std::env::var("QQMUSIC_DL_DIR").unwrap());
        // QQMUSIC_DL_QUERY="歌名 歌手"：只下载搜索结果第一首（无损起，没有就降档）
        if let Ok(q) = std::env::var("QQMUSIC_DL_QUERY") {
            let name = std::env::var("QQMUSIC_DL_NAME").unwrap_or_default();
            let all: Vec<Song> = (1..=2).flat_map(|p| api.search(&q, p).unwrap()).collect();
            for s in all.iter().filter(|s| name.is_empty() || s.name == name) {
                println!("{} - {} [{}] pay_down={} -> {:?}", s.singer, s.name, s.album, s.pay_down, api.download(s, &dir, Quality::Lossless));
            }
            return;
        }
        let mut songs: Vec<Song> = ["翻唱", "原创 独立音乐", "DJ 混音", "白噪音 雨声", "儿歌"].iter().flat_map(|q| api.search(q, 1).unwrap()).collect();
        songs.extend(api.search("陈奕迅 十年", 1).unwrap().into_iter().take(1));
        let free = songs.iter().find(|s| s.pay_down == 0).cloned();
        for s in free.into_iter().chain(songs.last().cloned()) {
            println!("{} pay_down={} -> {:?}", s.name, s.pay_down, api.download(&s, &dir, Quality::Lossless));
        }
    }
}



