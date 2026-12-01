//! 安卓 JNI 桥：Kotlin 侧只调用一个 `Core.call(op, json)`，返回 `{"ok":...}` 或 `{"err":"..."}`。
//! 网络请求都是阻塞的，由 Kotlin 在 IO 线程调用。

#[allow(dead_code)]
#[path = "../../../src/api.rs"]
mod api;
#[allow(dead_code)]
#[path = "../../../src/decrypt.rs"]
mod decrypt;
#[allow(dead_code)]
#[path = "../../../src/lrc.rs"]
mod lrc;

use anyhow::{anyhow, Result};
use api::{Api, QqQr, QrState, Quality, Song, WxQr};
use base64::Engine;
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde_json::{json, Value};
use std::path::Path;
use std::sync::{Mutex, OnceLock};

static API: OnceLock<Api> = OnceLock::new();
static QQ_QR: Mutex<Option<QqQr>> = Mutex::new(None);
static WX_QR: Mutex<Option<WxQr>> = Mutex::new(None);

fn api() -> Result<&'static Api> {
    API.get().ok_or_else(|| anyhow!("核心未初始化"))
}

fn song(v: &Value) -> Result<Song> {
    Ok(serde_json::from_value(v["song"].clone())?)
}

fn state(s: QrState) -> &'static str {
    match s {
        QrState::Waiting => "waiting",
        QrState::Scanned => "scanned",
        QrState::Expired => "expired",
        QrState::Done => "done",
    }
}

fn b64(bytes: &[u8]) -> String {
    base64::engine::general_purpose::STANDARD.encode(bytes)
}

fn dispatch(op: &str, a: Value) -> Result<Value> {
    if op == "init" {
        // 会话保存在 <filesDir>/shuiyun/session.json
        std::env::set_var("XDG_CONFIG_HOME", a["dir"].as_str().unwrap_or("."));
        API.get_or_init(Api::new);
        return Ok(Value::Null);
    }
    let api = api()?;
    Ok(match op {
        "session" => {
            let s = api.session();
            json!({"logged_in": s.logged_in(), "uin": s.uin, "login_type": s.login_type})
        }
        "search" => json!(api.search(a["q"].as_str().unwrap_or(""), a["page"].as_u64().unwrap_or(1) as u32)?),
        "url" => json!(api.song_url(&song(&a)?)?),
        "lyric" => {
            let lines = lrc::parse(&api.lyric(&song(&a)?)?);
            json!(lines.iter().map(|l| json!([l.ms, l.text])).collect::<Vec<_>>())
        }
        "playlists" => json!(api
            .user_playlists()?
            .iter()
            .map(|p| json!({"id": p.id, "dir": p.dir_id, "name": p.name, "count": p.count, "pic": p.pic}))
            .collect::<Vec<_>>()),
        "playlist" => json!(api.playlist_songs(a["id"].as_u64().unwrap_or(0))?),
        "guess" => json!(api.guess_you_like()?),
        "daily" => json!(api.daily30()?),
        "create_playlist" => {
            let (id, dir) = api.create_playlist(a["name"].as_str().unwrap_or(""))?;
            json!({"id": id, "dir": dir})
        }
        "add_to_playlist" => json!(api.add_to_playlist(a["dir"].as_u64().unwrap_or(0), &song(&a)?)?),
        "comments" => {
            let (list, total, more) = api.comments(a["id"].as_u64().unwrap_or(0), a["mid"].as_str().unwrap_or(""), a["page"].as_u64().unwrap_or(0) as u32)?;
            json!({"list": list, "total": total, "more": more})
        }
        "avatar" => json!(api.avatar_url()?),
        // 启动/回到前台时调用：快过期就用 refresh_key 续期，返回是否续期了
        "refresh" => json!(api.refresh_if_needed()?),
        "logout" => {
            api.logout();
            Value::Null
        }
        "qq_qr" => {
            let qr = api.qq_qr()?;
            let img = b64(&qr.png);
            let sig = qr.sig().to_string();
            *QQ_QR.lock().unwrap() = Some(qr);
            json!({"img": img, "sig": sig})
        }
        "qq_poll" => {
            let g = QQ_QR.lock().unwrap();
            let qr = g.as_ref().ok_or_else(|| anyhow!("二维码已失效"))?;
            json!(state(api.qq_qr_poll(qr)?))
        }
        "wx_qr" => {
            let qr = api.wx_qr()?;
            let img = b64(&qr.image);
            let sig = qr.sig().to_string();
            *WX_QR.lock().unwrap() = Some(qr);
            json!({"img": img, "sig": sig})
        }
        // 进程被杀后重新打开：用保存的 qrsig/uuid 接着轮询
        "qr_restore" => {
            let sig = a["sig"].as_str().unwrap_or("").to_string();
            if a["mode"] == "wx" {
                *WX_QR.lock().unwrap() = Some(WxQr::restore(sig));
            } else {
                *QQ_QR.lock().unwrap() = Some(QqQr::restore(sig));
            }
            Value::Null
        }
        "wx_poll" => {
            let g = WX_QR.lock().unwrap();
            let qr = g.as_ref().ok_or_else(|| anyhow!("二维码已失效"))?;
            json!(state(api.wx_qr_poll(qr)?))
        }
        "cookie" => {
            api.login_with_cookie(a["cookie"].as_str().unwrap_or(""))?;
            Value::Null
        }
        "download" => {
            let q = match a["quality"].as_str() {
                Some("lossless") => Quality::Lossless,
                Some("high") => Quality::High,
                _ => Quality::Standard,
            };
            let d = api.download(&song(&a)?, Path::new(a["dir"].as_str().unwrap_or(".")), q)?;
            json!({
                "path": d.path.to_string_lossy(),
                "format": d.format,
                "decrypted": d.decrypted,
                "note": d.note,
            })
        }
        _ => return Err(anyhow!("未知操作 {op}")),
    })
}

#[no_mangle]
pub extern "system" fn Java_io_github_shuiyun_Core_call<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    op: JString<'a>,
    args: JString<'a>,
) -> jstring {
    let op: String = env.get_string(&op).map(Into::into).unwrap_or_default();
    let args: String = env.get_string(&args).map(Into::into).unwrap_or_default();
    let a = serde_json::from_str(&args).unwrap_or(Value::Null);
    let out = match dispatch(&op, a) {
        Ok(v) => json!({ "ok": v }),
        Err(e) => json!({ "err": format!("{e:#}") }),
    };
    env.new_string(out.to_string()).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
