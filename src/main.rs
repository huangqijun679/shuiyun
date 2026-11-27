mod api;
mod decrypt;
mod lrc;

use adw::prelude::*;
use api::{Api, Playlist, QrState, Quality, Song};
use gst::prelude::*;
use gtk::{gdk, gio, glib};
use std::cell::{Cell, RefCell};
use std::rc::Rc;
use std::sync::Arc;
use std::time::Duration;

const APP_ID: &str = "io.github.shuiyun";

/// 服务器给的加密格式扩展名（解密失败时才会留在音乐目录里）
const ENCRYPTED_EXT: &[&str] = &["mflac", "mgg", "mmp4", "qmcflac", "qmmp3", "qmcmp3"];

/// 基础样式：向 Apple Music 看齐（大标题、平铺列表、圆角封面、无边框控制按钮）
const CSS: &str = r#"
.largetitle { font-size: 2.1em; font-weight: 800; margin: 4px 4px 14px 4px; }
.subtitle { font-size: 1.1em; font-weight: 700; opacity: .55; margin: 0 4px 6px 4px; }
list.plain { background: transparent; }
list.plain > row { border-radius: 12px; transition: background 150ms ease; }
list.plain > row:not(:last-child) { box-shadow: inset 0 -1px alpha(currentColor, .07); }
list.plain > row:hover { background: alpha(currentColor, .04); }
list.plain > row:active { background: alpha(currentColor, .09); }
row.song { min-height: 64px; }
row.song .title { font-size: 1.05em; font-weight: 600; }
.navigation-sidebar > row { min-height: 50px; border-radius: 10px; font-size: 1.05em; font-weight: 600; }
.navigation-sidebar > row image { color: @accent_color; -gtk-icon-size: 20px; }
.ctrl { background: none; box-shadow: none; min-width: 56px; min-height: 56px; border-radius: 99px;
        transition: opacity 120ms ease, background 120ms ease; }
.ctrl:hover { background: alpha(currentColor, .06); }
.ctrl:active { opacity: .5; }
.ctrl image { -gtk-icon-size: 24px; }
.ctrl.play image { -gtk-icon-size: 38px; }
.ctrl.small image { -gtk-icon-size: 18px; }
.playerbar { padding: 4px 16px 8px 16px; }
.playerbar scale { padding: 6px 0; }
.playerbar scale trough { min-height: 5px; border-radius: 99px; }
.playerbar scale slider { min-width: 20px; min-height: 20px; }
.mini-art { border-radius: 8px; box-shadow: 0 2px 8px alpha(black, .25); }
.nowtitle { font-weight: 700; font-size: 1.05em; }
.artwork { border-radius: 16px; box-shadow: 0 18px 50px alpha(black, .35); }
.fade { transition: opacity 500ms ease; }
.backdrop { opacity: .45; }
.fade.hidden-art { opacity: 0; }
.bigtitle { font-size: 1.6em; font-weight: 800; }
.bigartist { font-size: 1.15em; font-weight: 600; color: @accent_color; }
.lyric { font-size: 1.75em; font-weight: 800; padding: 12px 10px; border-radius: 12px;
         opacity: .25; transition: opacity 350ms ease-out, background 200ms ease; }
.lyric:hover { background: alpha(currentColor, .05); }
.lyric.near { opacity: .45; }
.lyric.cur { opacity: 1; }
.vip { font-size: .75em; font-weight: 800; color: @accent_color; border: 1px solid @accent_color;
       border-radius: 5px; padding: 0 4px; }
.avatar-ring { border-radius: 99px; box-shadow: 0 0 0 2px alpha(currentColor, .18); }
.qr { background: white; border-radius: 12px; padding: 8px; }
entry.big, button.big { min-height: 48px; font-size: 1.05em; border-radius: 12px; }
"#;

/// 皮肤：只覆盖 libadwaita 的具名颜色
const SKIN_DEFAULT: &str = "@define-color accent_bg_color #fa2d48; @define-color accent_color #fa2d48;";
const SKIN_BLACK: &str = r#"
@define-color accent_bg_color #fa2d48; @define-color accent_color #ff375f; @define-color accent_fg_color #ffffff;
@define-color window_bg_color #000000; @define-color window_fg_color #f5f5f7;
@define-color view_bg_color #000000; @define-color view_fg_color #f5f5f7;
@define-color headerbar_bg_color #000000; @define-color headerbar_fg_color #f5f5f7;
@define-color headerbar_backdrop_color #000000; @define-color headerbar_shade_color rgba(255,255,255,.06);
@define-color sidebar_bg_color #0c0c0d; @define-color sidebar_fg_color #f5f5f7; @define-color sidebar_backdrop_color #0c0c0d;
@define-color card_bg_color #1c1c1e; @define-color card_fg_color #f5f5f7;
@define-color popover_bg_color #1c1c1e; @define-color popover_fg_color #f5f5f7;
@define-color dialog_bg_color #1c1c1e; @define-color dialog_fg_color #f5f5f7;
"#;
const SKIN_CLAUDE: &str = r#"
@define-color accent_bg_color #d97757; @define-color accent_color #c2613f; @define-color accent_fg_color #ffffff;
@define-color window_bg_color #f4eedf; @define-color window_fg_color #3d3929;
@define-color view_bg_color #faf6ec; @define-color view_fg_color #3d3929;
@define-color headerbar_bg_color #f4eedf; @define-color headerbar_fg_color #3d3929;
@define-color headerbar_backdrop_color #f4eedf; @define-color headerbar_shade_color rgba(61,57,41,.08);
@define-color sidebar_bg_color #ebe2cb; @define-color sidebar_fg_color #3d3929; @define-color sidebar_backdrop_color #ebe2cb;
@define-color card_bg_color #fffcf4; @define-color card_fg_color #3d3929;
@define-color popover_bg_color #fffcf4; @define-color popover_fg_color #3d3929;
@define-color dialog_bg_color #faf6ec; @define-color dialog_fg_color #3d3929;
"#;

fn apply_skin(provider: &gtk::CssProvider, skin: &str) {
    let (css, scheme) = match skin {
        "black" => (SKIN_BLACK, adw::ColorScheme::ForceDark),
        "claude" => (SKIN_CLAUDE, adw::ColorScheme::ForceLight),
        _ => (SKIN_DEFAULT, adw::ColorScheme::Default),
    };
    adw::StyleManager::default().set_color_scheme(scheme);
    provider.load_from_string(css);
}

fn settings_path() -> std::path::PathBuf {
    api::config_dir().join("settings.json")
}

fn load_setting(key: &str) -> Option<String> {
    let v: serde_json::Value = serde_json::from_str(&std::fs::read_to_string(settings_path()).ok()?).ok()?;
    v[key].as_str().map(str::to_string)
}

fn save_setting(key: &str, val: &str) {
    let mut v: serde_json::Value = std::fs::read_to_string(settings_path())
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_else(|| serde_json::json!({}));
    v[key] = val.into();
    let _ = std::fs::create_dir_all(api::config_dir());
    let _ = std::fs::write(settings_path(), v.to_string());
}

#[derive(Clone, Copy, PartialEq)]
enum Mode {
    Loop,
    One,
    Shuffle,
}

impl Mode {
    fn next(self) -> Mode {
        match self {
            Mode::Loop => Mode::One,
            Mode::One => Mode::Shuffle,
            Mode::Shuffle => Mode::Loop,
        }
    }
    fn icon(self) -> &'static str {
        match self {
            Mode::Loop => "media-playlist-repeat-symbolic",
            Mode::One => "media-playlist-repeat-song-symbolic",
            Mode::Shuffle => "media-playlist-shuffle-symbolic",
        }
    }
    fn label(self) -> &'static str {
        match self {
            Mode::Loop => "列表循环",
            Mode::One => "单曲循环",
            Mode::Shuffle => "随机播放",
        }
    }
}

const PAGES: [(&str, &str, &str); 4] = [
    ("search", "搜索", "system-search-symbolic"),
    ("rec", "为你推荐", "starred-symbolic"),
    ("lists", "我的歌单", "view-list-bullet-symbolic"),
    ("now", "正在播放", "audio-x-generic-symbolic"),
];

struct App {
    api: Arc<Api>,
    window: adw::ApplicationWindow,
    toasts: adw::ToastOverlay,
    sidebar: gtk::ListBox,
    login_stack: gtk::Stack,
    avatar: adw::Avatar,
    split: adw::OverlaySplitView,
    playbin: gst::Element,
    _bus_watch: RefCell<Option<gst::bus::BusWatchGuard>>,
    queue: RefCell<Vec<Song>>,
    index: Cell<usize>,
    mode: Cell<Mode>,
    /// 每次切歌递增，丢弃过期的异步结果
    play_token: Cell<u64>,
    lyrics: RefCell<Vec<lrc::Line>>,
    lyric_rows: RefCell<Vec<gtk::Label>>,
    cur_line: Cell<Option<usize>>,
    lyric_anim: adw::TimedAnimation,
    // 播放条
    title: gtk::Label,
    artist: gtk::Label,
    mini_art: gtk::Image,
    play_btn: gtk::Button,
    scale: gtk::Scale,
    time: gtk::Label,
    // 正在播放页
    cover: gtk::Picture,
    backdrop: gtk::Picture,
    big_title: gtk::Label,
    big_artist: gtk::Label,
    lyric_box: gtk::Box,
    lyric_scroll: gtk::ScrolledWindow,
    // 列表页
    search_list: SongList,
    search_query: RefCell<(String, u32)>,
    more_btn: gtk::Button,
    recommend_list: SongList,
    playlists: gtk::ListBox,
    playlist_data: RefCell<Vec<Playlist>>,
    nav: adw::NavigationView,
    pl_stack: gtk::Stack,
    pages: gtk::Stack,
    ticks: Cell<u32>,
}

type SongFn = Rc<dyn Fn(Song)>;

#[derive(Clone)]
struct SongList {
    list: gtk::ListBox,
    songs: Rc<RefCell<Vec<Song>>>,
    on_download: Rc<RefCell<Option<SongFn>>>,
}

fn plain_list() -> gtk::ListBox {
    let list = gtk::ListBox::new();
    list.add_css_class("plain");
    list.set_selection_mode(gtk::SelectionMode::None);
    list.set_valign(gtk::Align::Start);
    list
}

impl SongList {
    fn new() -> SongList {
        SongList { list: plain_list(), songs: Rc::default(), on_download: Rc::default() }
    }

    fn set(&self, songs: Vec<Song>, append: bool) {
        if !append {
            self.list.remove_all();
            self.songs.borrow_mut().clear();
        }
        let dl = self.on_download.borrow().clone();
        for s in &songs {
            self.list.append(&song_row(s, dl.as_ref()));
        }
        self.songs.borrow_mut().extend(songs);
    }

    fn connect(&self, app: &Rc<App>) {
        let weak = Rc::downgrade(app);
        *self.on_download.borrow_mut() = Some(Rc::new(move |s: Song| {
            if let Some(app) = weak.upgrade() {
                app.ask_download(vec![s]);
            }
        }));
        let songs = self.songs.clone();
        let app = Rc::downgrade(app);
        self.list.connect_row_activated(move |_, row| {
            if let Some(app) = app.upgrade() {
                app.play_list(songs.borrow().clone(), row.index() as usize);
            }
        });
    }
}

fn fmt_time(secs: u64) -> String {
    format!("{}:{:02}", secs / 60, secs % 60)
}

fn song_row(s: &Song, on_download: Option<&SongFn>) -> adw::ActionRow {
    let sub = if s.album.is_empty() { s.singer.clone() } else { format!("{} · {}", s.singer, s.album) };
    let row = adw::ActionRow::builder()
        .use_markup(false)
        .activatable(true)
        .title_lines(1)
        .subtitle_lines(1)
        .build();
    row.set_title(&s.name);
    row.set_subtitle(&sub);
    row.add_css_class("song");
    if s.pay_play == 1 {
        let vip = gtk::Label::new(Some("VIP"));
        vip.add_css_class("vip");
        vip.set_valign(gtk::Align::Center);
        row.add_suffix(&vip);
    }
    let dur = gtk::Label::new(Some(&fmt_time(s.interval as u64)));
    dur.add_css_class("dim-label");
    dur.add_css_class("numeric");
    row.add_suffix(&dur);
    if let Some(f) = on_download {
        let b = gtk::Button::from_icon_name("folder-download-symbolic");
        b.add_css_class("ctrl");
        b.add_css_class("small");
        b.set_valign(gtk::Align::Center);
        b.set_tooltip_text(Some("下载"));
        let (f, s) = (f.clone(), s.clone());
        b.connect_clicked(move |_| f(s.clone()));
        row.add_suffix(&b);
    }
    row
}

fn download_dir() -> std::path::PathBuf {
    glib::user_special_dir(glib::UserDirectory::Music)
        .unwrap_or_else(|| glib::home_dir().join("Music"))
        .join("水韵")
}

/// 在后台线程跑阻塞的网络请求，结果回到 GTK 主线程
fn bg<T: Send + 'static>(f: impl FnOnce() -> T + Send + 'static, cb: impl FnOnce(T) + 'static) {
    glib::spawn_future_local(async move {
        if let Ok(v) = gio::spawn_blocking(f).await {
            cb(v)
        }
    });
}

fn texture_from(bytes: &[u8], scale: Option<(i32, gtk::gdk_pixbuf::InterpType)>) -> Option<gdk::Texture> {
    let stream = gio::MemoryInputStream::from_bytes(&glib::Bytes::from(bytes));
    let pb = gtk::gdk_pixbuf::Pixbuf::from_stream(&stream, gio::Cancellable::NONE).ok()?;
    let pb = match scale {
        Some((size, interp)) => pb.scale_simple(size, size, interp)?,
        None => pb,
    };
    #[allow(deprecated)]
    Some(gdk::Texture::for_pixbuf(&pb))
}

/// 页面内容：外边距 + 可触摸滚动
fn scrolled(child: &impl IsA<gtk::Widget>) -> gtk::ScrolledWindow {
    let pad = gtk::Box::new(gtk::Orientation::Vertical, 0);
    child.as_ref().set_hexpand(true);
    pad.append(child);
    pad.set_margin_top(4);
    pad.set_margin_bottom(16);
    pad.set_margin_start(24);
    pad.set_margin_end(24);
    gtk::ScrolledWindow::builder().child(&pad).hscrollbar_policy(gtk::PolicyType::Never).vexpand(true).build()
}

fn large_title(text: &str) -> gtk::Label {
    let l = gtk::Label::new(Some(text));
    l.add_css_class("largetitle");
    l.set_xalign(0.0);
    l
}

/// 带扁平标题栏的页面
fn page(content: &impl IsA<gtk::Widget>, end: Option<&gtk::Widget>) -> adw::ToolbarView {
    let header = adw::HeaderBar::new();
    header.set_show_title(false);
    header.add_css_class("flat");
    if let Some(w) = end {
        header.pack_end(w);
    }
    let tv = adw::ToolbarView::new();
    tv.add_top_bar(&header);
    tv.set_content(Some(content));
    tv
}

/// 提示条默认按 Pango 标记解析，歌名或错误里的 & < 会让它变成空白，这里一律按纯文本显示
fn plain_toast(msg: &str) -> adw::Toast {
    let t = adw::Toast::new(msg);
    t.set_use_markup(false);
    t
}

fn status_page(title: &str, desc: &str, icon: &str) -> adw::StatusPage {
    adw::StatusPage::builder().title(title).description(desc).icon_name(icon).build()
}

impl App {
    fn toast(&self, msg: &str) {
        let t = plain_toast(msg);
        t.set_timeout(3);
        self.toasts.add_toast(t);
    }

    fn refresh_login_btn(&self) {
        let s = self.api.session();
        self.pl_stack.set_visible_child_name(if s.logged_in() { "list" } else { "empty" });
        if !s.logged_in() {
            self.login_stack.set_visible_child_name("text");
            self.avatar.set_custom_image(gdk::Paintable::NONE);
            return;
        }
        self.login_stack.set_visible_child_name("avatar");
        let api = self.api.clone();
        let avatar = self.avatar.clone();
        bg(move || api.avatar_url().and_then(|u| api.get_bytes(&u)), move |res| {
            if let Some(t) = res.ok().and_then(|b| texture_from(&b, None)) {
                avatar.set_custom_image(Some(&t));
            }
        });
    }

    fn toggle_fullscreen(&self) {
        if self.window.is_fullscreen() {
            self.window.unfullscreen();
        } else {
            self.show_page("now");
            self.window.fullscreen();
        }
    }

    fn show_page(&self, name: &str) {
        if let Some(i) = PAGES.iter().position(|p| p.0 == name) {
            self.sidebar.select_row(self.sidebar.row_at_index(i as i32).as_ref());
        }
    }

    // ---------------- 播放 ----------------

    fn play_list(self: &Rc<Self>, songs: Vec<Song>, index: usize) {
        *self.queue.borrow_mut() = songs;
        self.play_index(index, true);
    }

    /// forward: 遇到无法播放的歌时往哪个方向跳
    fn play_index(self: &Rc<Self>, index: usize, forward: bool) {
        let Some(song) = self.queue.borrow().get(index).cloned() else { return };
        self.index.set(index);
        let token = self.play_token.get() + 1;
        self.play_token.set(token);
        let _ = self.playbin.set_state(gst::State::Null);
        self.title.set_text(&song.name);
        self.artist.set_text(&song.singer);
        self.big_title.set_text(&song.name);
        self.big_artist.set_text(&song.singer);
        self.scale.set_range(0.0, song.interval.max(1) as f64);
        self.scale.set_value(0.0);
        self.time.set_text(&format!("0:00 / {}", fmt_time(song.interval as u64)));
        self.set_lyrics(String::new());
        // 封面淡出，新封面到了再淡入
        for w in [self.cover.upcast_ref::<gtk::Widget>(), self.backdrop.upcast_ref(), self.mini_art.upcast_ref()] {
            w.add_css_class("hidden-art");
        }

        let api = self.api.clone();
        let app = self.clone();
        let s = song.clone();
        let song2 = song.clone();
        bg(move || api.song_url(&s), move |res| {
            let song = song2;
            if app.play_token.get() != token {
                return;
            }
            match res {
                Ok(Some(url)) => {
                    app.playbin.set_property("uri", &url);
                    if app.playbin.set_state(gst::State::Playing).is_err() {
                        app.toast("GStreamer 无法开始播放");
                    }
                    app.play_btn.set_icon_name("media-playback-pause-symbolic");
                }
                Ok(None) => {
                    let vip = if song.pay_play == 1 { "需要 VIP/付费" } else { "当前账号无播放权限或无版权" };
                    app.toast(&format!("《{}》{}，已跳过", song.name, vip));
                    app.skip_unplayable(index, forward);
                }
                Err(e) => {
                    app.toast(&e.to_string());
                    app.play_btn.set_icon_name("media-playback-start-symbolic");
                }
            }
        });

        let api = self.api.clone();
        let app = self.clone();
        let s = song.clone();
        bg(move || api.lyric(&s), move |res| {
            if app.play_token.get() == token {
                app.set_lyrics(res.unwrap_or_default());
            }
        });

        if let Some(url) = song.cover_url() {
            let api = self.api.clone();
            let app = self.clone();
            bg(move || api.get_bytes(&url), move |res| {
                if app.play_token.get() != token {
                    return;
                }
                let Ok(bytes) = res else { return };
                if let Some(t) = texture_from(&bytes, None) {
                    app.cover.set_paintable(Some(&t));
                    app.mini_art.set_paintable(Some(&t));
                    app.cover.remove_css_class("hidden-art");
                    app.mini_art.remove_css_class("hidden-art");
                }
                // 背景：把封面缩到 12x12 再拉伸，靠线性插值得到柔和的模糊色块，不需要实时模糊
                if let Some(t) = texture_from(&bytes, Some((12, gtk::gdk_pixbuf::InterpType::Bilinear))) {
                    app.backdrop.set_paintable(Some(&t));
                    app.backdrop.remove_css_class("hidden-art");
                }
            });
        }
    }

    fn skip_unplayable(self: &Rc<Self>, from: usize, forward: bool) {
        let len = self.queue.borrow().len();
        // 只往前跳一轮，避免整张列表都不能播时死循环
        let next = if forward { from + 1 } else { from.wrapping_sub(1) };
        if next < len {
            self.play_index(next, forward);
        } else {
            self.play_btn.set_icon_name("media-playback-start-symbolic");
        }
    }

    fn next(self: &Rc<Self>, auto: bool) {
        let len = self.queue.borrow().len();
        if len == 0 {
            return;
        }
        let i = self.index.get();
        let n = match self.mode.get() {
            Mode::One if auto => i,
            Mode::Shuffle => rand::random::<usize>() % len,
            _ => (i + 1) % len,
        };
        self.play_index(n, true);
    }

    fn prev(self: &Rc<Self>) {
        let len = self.queue.borrow().len();
        if len == 0 {
            return;
        }
        // 播放超过 3 秒时，“上一首”先回到开头
        if self.position_ms() > 3000 {
            self.seek(0);
            return;
        }
        self.play_index((self.index.get() + len - 1) % len, false);
    }

    fn toggle(self: &Rc<Self>) {
        let (_, state, _) = self.playbin.state(gst::ClockTime::ZERO);
        match state {
            gst::State::Playing => {
                let _ = self.playbin.set_state(gst::State::Paused);
                self.play_btn.set_icon_name("media-playback-start-symbolic");
            }
            gst::State::Paused => {
                let _ = self.playbin.set_state(gst::State::Playing);
                self.play_btn.set_icon_name("media-playback-pause-symbolic");
            }
            _ => {
                if !self.queue.borrow().is_empty() {
                    self.play_index(self.index.get(), true);
                }
            }
        }
    }

    fn position_ms(&self) -> u64 {
        self.playbin.query_position::<gst::ClockTime>().map(|t| t.mseconds()).unwrap_or(0)
    }

    fn seek(&self, ms: u64) {
        let _ = self.playbin.seek_simple(
            gst::SeekFlags::FLUSH | gst::SeekFlags::KEY_UNIT,
            gst::ClockTime::from_mseconds(ms),
        );
    }

    fn tick(&self) {
        let (_, state, _) = self.playbin.state(gst::ClockTime::ZERO);
        if state != gst::State::Playing {
            return;
        }
        // 窗口最小化或被挂起时不刷新界面
        let hidden = self
            .window
            .surface()
            .and_downcast::<gdk::Toplevel>()
            .is_some_and(|t| t.state().intersects(gdk::ToplevelState::MINIMIZED | gdk::ToplevelState::SUSPENDED));
        if hidden {
            return;
        }
        // 不在“正在播放”页时，进度条每秒刷新一次就够了，歌词不用算
        let on_now = self.pages.visible_child_name().as_deref() == Some("now");
        let n = self.ticks.get().wrapping_add(1);
        self.ticks.set(n);
        if !on_now && n % 4 != 0 {
            return;
        }
        let pos = self.position_ms();
        let dur = self.playbin.query_duration::<gst::ClockTime>().map(|t| t.seconds()).unwrap_or(0);
        if dur > 0 {
            self.scale.set_range(0.0, dur as f64);
        }
        self.scale.set_value(pos as f64 / 1000.0);
        self.time.set_text(&format!("{} / {}", fmt_time(pos / 1000), fmt_time(dur)));
        if on_now {
            self.update_lyric(pos);
        }
    }

    /// 切回“正在播放”页时重新对齐歌词（离开期间没有更新）
    fn resync_lyrics(&self) {
        for r in self.lyric_rows.borrow().iter() {
            r.remove_css_class("cur");
            r.remove_css_class("near");
        }
        self.cur_line.set(None);
        self.update_lyric(self.position_ms());
    }

    // ---------------- 下载 ----------------

    fn ask_download(self: &Rc<Self>, songs: Vec<Song>) {
        if !self.api.session().logged_in() {
            return self.toast("请先登录");
        }
        if songs.is_empty() {
            return;
        }
        let enc = songs.iter().filter(|s| s.pay_down != 0).count();
        let heading = if songs.len() == 1 { format!("下载《{}》", songs[0].name) } else { format!("下载 {} 首歌", songs.len()) };
        let mut body = String::from("选择音质。所选音质没有时会自动换成最接近的。优先取服务器给的普通音频（flac/mp3/m4a）。");
        if enc > 0 {
            let who = if songs.len() == 1 { "这首歌".to_string() } else { format!("其中 {enc} 首") };
            body.push_str(&format!(
                "\n\n{who}需要 VIP 才能下载：没有普通音频时会下载加密格式（目前基本只有无损 mflac），并用服务器给的密钥当场解密；解密失败时保留加密原件，只能用官方客户端播放。"
            ));
        }
        let d = adw::AlertDialog::new(Some(&heading), Some(&body));
        d.add_responses(&[("cancel", "取消"), ("std", "标准"), ("hq", "高品质"), ("sq", "无损")]);
        d.set_response_appearance("hq", adw::ResponseAppearance::Suggested);
        d.set_default_response(Some("hq"));
        d.set_close_response("cancel");
        let app = self.clone();
        d.connect_response(None, move |_, r| {
            let q = match r {
                "std" => Quality::Standard,
                "hq" => Quality::High,
                "sq" => Quality::Lossless,
                _ => return,
            };
            app.download(songs.clone(), q);
        });
        d.present(Some(&self.window));
    }

    fn download(self: &Rc<Self>, songs: Vec<Song>, quality: Quality) {
        let total = songs.len();
        self.toast(&if total == 1 { format!("开始下载《{}》", songs[0].name) } else { format!("开始下载 {total} 首") });
        let api = self.api.clone();
        let app = self.clone();
        let dir = download_dir();
        let dir2 = dir.clone();
        let names: Vec<String> = songs.iter().map(|s| s.name.clone()).collect();
        bg(
            move || {
                songs
                    .iter()
                    .map(|s| api.download(s, &dir2, quality).map_err(|e| e.to_string()))
                    .collect::<Vec<_>>()
            },
            move |results| {
                let ok = results.iter().filter(|r| r.is_ok()).count();
                let dec = results.iter().filter(|r| matches!(r, Ok(d) if d.decrypted)).count();
                let stuck = results
                    .iter()
                    .filter(|r| matches!(r, Ok(d) if !d.decrypted && ENCRYPTED_EXT.contains(&d.format.as_str())))
                    .count();
                let msg = match (&results[..], &names[..]) {
                    ([Ok(d)], [n]) if d.decrypted => format!("已下载《{n}》· {}（已解密）", d.format.to_uppercase()),
                    ([Ok(d)], [n]) if !ENCRYPTED_EXT.contains(&d.format.as_str()) => {
                        format!("已下载《{n}》· {}", d.format.to_uppercase())
                    }
                    ([Ok(d)], [n]) => match &d.note {
                        Some(note) => format!("已下载《{n}》· 加密 {}，解密失败：{note}", d.format.to_uppercase()),
                        None => format!("已下载《{n}》· 加密 {}，需官方客户端播放", d.format.to_uppercase()),
                    },
                    ([Err(e)], _) => format!("下载失败：{e}"),
                    _ if dec > 0 && stuck == 0 => format!("下载完成 {ok}/{total} 首，其中 {dec} 首已解密成普通音频"),
                    _ if stuck > 0 => format!("下载完成 {ok}/{total} 首，其中 {stuck} 首没解密（加密格式）"),
                    _ => format!("下载完成 {ok}/{total} 首"),
                };
                let t = plain_toast(&msg);
                t.set_timeout(5);
                if ok > 0 {
                    t.set_button_label(Some("打开文件夹"));
                    let uri = gio::File::for_path(&dir).uri();
                    t.connect_button_clicked(move |_| {
                        let _ = gio::AppInfo::launch_default_for_uri(&uri, gio::AppLaunchContext::NONE);
                    });
                }
                app.toasts.add_toast(t);
            },
        );
    }

    // ---------------- 歌词 ----------------

    fn set_lyrics(self: &Rc<Self>, src: String) {
        while let Some(c) = self.lyric_box.first_child() {
            self.lyric_box.remove(&c);
        }
        let lines = lrc::parse(&src);
        let mut rows = Vec::new();
        if lines.is_empty() && !src.is_empty() {
            let l = gtk::Label::new(Some("暂无歌词"));
            l.add_css_class("lyric");
            l.set_xalign(0.0);
            self.lyric_box.append(&l);
        }
        for line in &lines {
            let l = gtk::Label::new(Some(&line.text));
            l.set_wrap(true);
            l.set_xalign(0.0);
            l.add_css_class("lyric");
            // 点歌词跳到这一句
            let click = gtk::GestureClick::new();
            let (app, ms) = (Rc::downgrade(self), line.ms);
            click.connect_released(move |_, _, _, _| {
                if let Some(a) = app.upgrade() {
                    a.seek(ms);
                }
            });
            l.add_controller(click);
            self.lyric_box.append(&l);
            rows.push(l);
        }
        *self.lyrics.borrow_mut() = lines;
        *self.lyric_rows.borrow_mut() = rows;
        self.cur_line.set(None);
        self.lyric_anim.pause();
        self.lyric_scroll.vadjustment().set_value(0.0);
    }

    fn update_lyric(&self, ms: u64) {
        let idx = lrc::index_at(&self.lyrics.borrow(), ms);
        if idx == self.cur_line.get() {
            return;
        }
        let rows = self.lyric_rows.borrow();
        let mark = |i: Option<usize>, on: bool| {
            let Some(i) = i else { return };
            for (j, class) in [(i.wrapping_sub(1), "near"), (i, "cur"), (i + 1, "near")] {
                if let Some(r) = rows.get(j) {
                    if on {
                        r.add_css_class(class);
                    } else {
                        r.remove_css_class("cur");
                        r.remove_css_class("near");
                    }
                }
            }
        };
        mark(self.cur_line.get(), false);
        mark(idx, true);
        self.cur_line.set(idx);
        let Some(row) = idx.and_then(|i| rows.get(i)) else { return };
        // 当前行平滑滚到视图上方 1/3 处
        if let Some(b) = row.compute_bounds(&self.lyric_box) {
            let adj = self.lyric_scroll.vadjustment();
            let target = (b.y() as f64 - adj.page_size() / 3.0).clamp(0.0, (adj.upper() - adj.page_size()).max(0.0));
            self.lyric_anim.set_value_from(adj.value());
            self.lyric_anim.set_value_to(target);
            self.lyric_anim.play();
        }
    }

    // ---------------- 数据加载 ----------------

    fn do_search(self: &Rc<Self>, query: String, page: u32) {
        if query.trim().is_empty() {
            return;
        }
        *self.search_query.borrow_mut() = (query.clone(), page);
        let api = self.api.clone();
        let app = self.clone();
        bg(move || api.search(&query, page), move |res| match res {
            Ok(songs) if songs.is_empty() && page == 1 => app.toast("没有搜到结果"),
            Ok(songs) => {
                app.more_btn.set_visible(songs.len() >= 30);
                app.search_list.set(songs, page > 1);
            }
            Err(e) => app.toast(&format!("搜索失败：{e}")),
        });
    }

    fn load_recommend(self: &Rc<Self>) {
        let api = self.api.clone();
        let app = self.clone();
        bg(move || api.guess_you_like(), move |res| match res {
            Ok(songs) => app.recommend_list.set(songs, false),
            Err(e) => app.toast(&format!("获取推荐失败：{e}")),
        });
    }

    fn load_playlists(self: &Rc<Self>) {
        let api = self.api.clone();
        let app = self.clone();
        bg(move || api.user_playlists(), move |res| match res {
            Ok(list) => {
                app.playlists.remove_all();
                for p in &list {
                    let row = adw::ActionRow::builder().use_markup(false).activatable(true).build();
                    row.set_title(&p.name);
                    row.set_subtitle(&format!("{} 首", p.count));
                    row.add_css_class("song");
                    row.add_suffix(&gtk::Image::from_icon_name("go-next-symbolic"));
                    app.playlists.append(&row);
                }
                *app.playlist_data.borrow_mut() = list;
            }
            Err(e) => app.toast(&format!("获取歌单失败：{e}")),
        });
    }

    fn open_playlist(self: &Rc<Self>, p: Playlist) {
        let list = SongList::new();
        list.connect(self);
        let spinner = gtk::Spinner::builder().spinning(true).height_request(48).build();
        let content = gtk::Box::new(gtk::Orientation::Vertical, 0);
        content.append(&large_title(&p.name));
        content.append(&spinner);
        content.append(&list.list);
        let all = gtk::Button::with_label("全部下载");
        all.add_css_class("pill");
        {
            let (app, songs) = (self.clone(), list.songs.clone());
            all.connect_clicked(move |_| app.ask_download(songs.borrow().clone()));
        }
        let tv = page(&scrolled(&content), Some(all.upcast_ref()));
        self.nav.push(&adw::NavigationPage::new(&tv, &p.name));
        let api = self.api.clone();
        let app = self.clone();
        bg(move || api.playlist_songs(p.id), move |res| {
            spinner.set_visible(false);
            match res {
                Ok(songs) => list.set(songs, false),
                Err(e) => app.toast(&format!("获取歌单歌曲失败：{e}")),
            }
        });
    }

    fn after_login(self: &Rc<Self>) {
        self.refresh_login_btn();
        self.load_playlists();
        self.load_recommend();
    }

    // ---------------- 登录对话框 ----------------

    fn show_login(self: &Rc<Self>) {
        let dialog = adw::Dialog::builder().title("登录 QQ 音乐").content_width(460).content_height(600).build();
        let alive = Rc::new(Cell::new(true));
        let stack = adw::ViewStack::new();

        let qq = QrPage::new("用手机 QQ 扫码登录");
        let wx = QrPage::new("用微信扫码登录");
        stack.add_titled(&qq.root, Some("qq"), "QQ 扫码");
        stack.add_titled(&wx.root, Some("wx"), "微信扫码");

        // Cookie 粘贴
        let cbox = gtk::Box::new(gtk::Orientation::Vertical, 12);
        cbox.set_margin_top(24);
        cbox.set_margin_start(24);
        cbox.set_margin_end(24);
        let hint = gtk::Label::new(Some(
            "在浏览器登录 y.qq.com 后，从开发者工具里复制 Cookie（需要包含 uin 和 qqmusic_key），粘贴到下面。",
        ));
        hint.set_wrap(true);
        let tv = gtk::TextView::builder().wrap_mode(gtk::WrapMode::Char).monospace(true).build();
        let tvs = gtk::ScrolledWindow::builder().child(&tv).min_content_height(200).vexpand(true).build();
        tvs.add_css_class("card");
        let ok = gtk::Button::with_label("用 Cookie 登录");
        ok.add_css_class("suggested-action");
        ok.add_css_class("big");
        cbox.append(&hint);
        cbox.append(&tvs);
        cbox.append(&ok);
        stack.add_titled(&cbox, Some("cookie"), "Cookie");

        let header = adw::HeaderBar::new();
        header.set_title_widget(Some(&adw::ViewSwitcher::builder().stack(&stack).policy(adw::ViewSwitcherPolicy::Wide).build()));
        if self.api.session().logged_in() {
            let out = gtk::Button::with_label("退出登录");
            out.add_css_class("destructive-action");
            let app = self.clone();
            let d = dialog.clone();
            out.connect_clicked(move |_| {
                app.api.logout();
                app.refresh_login_btn();
                app.playlists.remove_all();
                app.recommend_list.set(vec![], false);
                app.toast("已退出登录");
                d.close();
            });
            header.pack_start(&out);
        }
        let tbv = adw::ToolbarView::new();
        tbv.add_top_bar(&header);
        tbv.set_content(Some(&stack));
        dialog.set_child(Some(&tbv));

        {
            let app = self.clone();
            let d = dialog.clone();
            ok.connect_clicked(move |_| {
                let b = tv.buffer();
                let text = b.text(&b.start_iter(), &b.end_iter(), false).to_string();
                match app.api.login_with_cookie(&text) {
                    Ok(()) => {
                        app.toast("登录成功");
                        app.after_login();
                        d.close();
                    }
                    Err(e) => app.toast(&e.to_string()),
                }
            });
        }

        let a = alive.clone();
        dialog.connect_closed(move |_| a.set(false));

        qq.start(self, &dialog, &alive, LoginKind::Qq);
        // 微信二维码在切到该页时才生成
        {
            let app = self.clone();
            let d = dialog.clone();
            let alive = alive.clone();
            let started = Cell::new(false);
            stack.connect_visible_child_name_notify(move |s| {
                if s.visible_child_name().as_deref() == Some("wx") && !started.replace(true) {
                    wx.start(&app, &d, &alive, LoginKind::Wx);
                }
            });
        }
        dialog.present(Some(&self.window));
    }
}

#[derive(Clone, Copy)]
enum LoginKind {
    Qq,
    Wx,
}

enum AnyQr {
    Qq(api::QqQr),
    Wx(api::WxQr),
}

#[derive(Clone)]
struct QrPage {
    root: gtk::Box,
    pic: gtk::Picture,
    status: gtk::Label,
    refresh: gtk::Button,
    gen: Rc<Cell<u32>>,
}

impl QrPage {
    fn new(hint: &str) -> QrPage {
        let root = gtk::Box::new(gtk::Orientation::Vertical, 16);
        root.set_valign(gtk::Align::Center);
        root.set_halign(gtk::Align::Center);
        let pic = gtk::Picture::builder().width_request(260).height_request(260).can_shrink(false).build();
        let frame = gtk::Box::new(gtk::Orientation::Vertical, 0);
        frame.add_css_class("qr");
        frame.set_halign(gtk::Align::Center);
        frame.append(&pic);
        let status = gtk::Label::new(Some("正在获取二维码…"));
        status.add_css_class("title-4");
        let h = gtk::Label::new(Some(hint));
        h.add_css_class("dim-label");
        let refresh = gtk::Button::with_label("刷新二维码");
        refresh.add_css_class("pill");
        refresh.add_css_class("big");
        refresh.set_halign(gtk::Align::Center);
        root.append(&frame);
        root.append(&status);
        root.append(&h);
        root.append(&refresh);
        QrPage { root, pic, status, refresh, gen: Rc::default() }
    }

    fn start(&self, app: &Rc<App>, dialog: &adw::Dialog, alive: &Rc<Cell<bool>>, kind: LoginKind) {
        let page = self.clone();
        let (app2, d2, a2) = (app.clone(), dialog.clone(), alive.clone());
        self.refresh.connect_clicked(move |_| page.run(&app2, &d2, &a2, kind));
        self.run(app, dialog, alive, kind);
    }

    fn run(&self, app: &Rc<App>, dialog: &adw::Dialog, alive: &Rc<Cell<bool>>, kind: LoginKind) {
        let my = self.gen.get() + 1;
        self.gen.set(my);
        self.status.set_text("正在获取二维码…");
        let page = self.clone();
        let app = app.clone();
        let dialog = dialog.clone();
        let alive = alive.clone();
        glib::spawn_future_local(async move {
            let api = app.api.clone();
            let qr = gio::spawn_blocking(move || match kind {
                LoginKind::Qq => api.qq_qr().map(AnyQr::Qq),
                LoginKind::Wx => api.wx_qr().map(AnyQr::Wx),
            })
            .await;
            let qr = match qr {
                Ok(Ok(q)) => Arc::new(q),
                Ok(Err(e)) => return page.status.set_text(&format!("获取失败：{e}")),
                Err(_) => return,
            };
            let tex = match &*qr {
                AnyQr::Qq(q) => texture_from(&q.png, Some((111 * 2, gtk::gdk_pixbuf::InterpType::Nearest))),
                AnyQr::Wx(q) => texture_from(&q.image, None),
            };
            page.pic.set_paintable(tex.as_ref());
            page.status.set_text("等待扫码");
            loop {
                if !alive.get() || page.gen.get() != my {
                    return;
                }
                let (api, qr2) = (app.api.clone(), qr.clone());
                let res = gio::spawn_blocking(move || match &*qr2 {
                    AnyQr::Qq(q) => api.qq_qr_poll(q),
                    AnyQr::Wx(q) => api.wx_qr_poll(q),
                })
                .await;
                if !alive.get() || page.gen.get() != my {
                    return;
                }
                match res {
                    Ok(Ok(QrState::Waiting)) => {}
                    Ok(Ok(QrState::Scanned)) => page.status.set_text("已扫码，请在手机上确认"),
                    Ok(Ok(QrState::Expired)) => return page.status.set_text("二维码已过期，请刷新"),
                    Ok(Ok(QrState::Done)) => {
                        app.toast("登录成功");
                        app.after_login();
                        dialog.close();
                        return;
                    }
                    Ok(Err(e)) => return page.status.set_text(&format!("登录失败：{e}")),
                    Err(_) => return,
                }
                if matches!(kind, LoginKind::Qq) {
                    glib::timeout_future(Duration::from_millis(1500)).await;
                }
            }
        });
    }
}

fn build_ui(gtk_app: &adw::Application) {
    // 窗口/任务栏图标：data/icons/io.github.shuiyun.svg，install.sh 装进 hicolor 主题
    gtk::Window::set_default_icon_name(APP_ID);
    let display = gdk::Display::default().unwrap();
    let provider = gtk::CssProvider::new();
    provider.load_from_string(CSS);
    gtk::style_context_add_provider_for_display(&display, &provider, gtk::STYLE_PROVIDER_PRIORITY_APPLICATION);
    let skin_provider = gtk::CssProvider::new();
    gtk::style_context_add_provider_for_display(&display, &skin_provider, gtk::STYLE_PROVIDER_PRIORITY_APPLICATION + 1);
    let skin = load_setting("skin").unwrap_or_else(|| "default".into());
    apply_skin(&skin_provider, &skin);

    let playbin = gst::ElementFactory::make("playbin").build().expect("缺少 GStreamer playbin 插件");
    // 只要音频，省掉视频/字幕解码
    playbin.set_property_from_str("flags", "audio+soft-volume");
    // 测试用静音：输出到 fakesink。不能用 mute 属性，PipeWire 会把静音状态记住
    if std::env::var_os("QQMUSIC_MUTE").is_some() {
        let sink = gst::ElementFactory::make("fakesink").property("sync", true).build().unwrap();
        playbin.set_property("audio-sink", &sink);
    }

    // ---- 播放条：左封面+歌名，中间控制，右边模式+时间 ----
    let title = gtk::Label::builder().xalign(0.0).ellipsize(gtk::pango::EllipsizeMode::End).build();
    title.add_css_class("nowtitle");
    let artist = gtk::Label::builder().xalign(0.0).ellipsize(gtk::pango::EllipsizeMode::End).build();
    artist.add_css_class("dim-label");
    // 用 Image 固定 52px，Picture 的自然尺寸会跟着封面原图变大
    let mini_art = gtk::Image::new();
    mini_art.set_pixel_size(52);
    mini_art.set_overflow(gtk::Overflow::Hidden);
    mini_art.add_css_class("mini-art");
    mini_art.add_css_class("fade");
    mini_art.add_css_class("hidden-art");
    let mk = |icon: &str| {
        let b = gtk::Button::from_icon_name(icon);
        b.add_css_class("ctrl");
        b.set_valign(gtk::Align::Center);
        b
    };
    let prev_btn = mk("media-skip-backward-symbolic");
    let play_btn = mk("media-playback-start-symbolic");
    play_btn.add_css_class("play");
    let next_btn = mk("media-skip-forward-symbolic");
    let mode_btn = mk(Mode::Loop.icon());
    mode_btn.add_css_class("small");
    mode_btn.set_tooltip_text(Some(Mode::Loop.label()));
    let scale = gtk::Scale::with_range(gtk::Orientation::Horizontal, 0.0, 1.0, 1.0);
    scale.set_draw_value(false);
    scale.set_hexpand(true);
    let time = gtk::Label::new(Some("0:00 / 0:00"));
    time.add_css_class("numeric");
    time.add_css_class("dim-label");

    let text = gtk::Box::new(gtk::Orientation::Vertical, 2);
    text.set_valign(gtk::Align::Center);
    text.append(&title);
    text.append(&artist);
    let info = gtk::Box::new(gtk::Orientation::Horizontal, 12);
    info.set_size_request(280, -1);
    info.append(&mini_art);
    info.append(&text);
    let center = gtk::Box::new(gtk::Orientation::Horizontal, 16);
    center.append(&prev_btn);
    center.append(&play_btn);
    center.append(&next_btn);
    let right = gtk::Box::new(gtk::Orientation::Horizontal, 8);
    right.set_halign(gtk::Align::End);
    right.set_size_request(280, -1);
    right.append(&time);
    right.append(&mode_btn);
    let controls = gtk::CenterBox::new();
    controls.set_start_widget(Some(&info));
    controls.set_center_widget(Some(&center));
    controls.set_end_widget(Some(&right));
    let bar = gtk::Box::new(gtk::Orientation::Vertical, 0);
    bar.add_css_class("playerbar");
    bar.append(&scale);
    bar.append(&controls);

    // ---- 搜索页 ----
    let search_list = SongList::new();
    let entry = gtk::SearchEntry::builder().placeholder_text("歌曲、歌手、专辑").hexpand(true).build();
    entry.add_css_class("big");
    entry.set_margin_bottom(12);
    let more = gtk::Button::with_label("加载更多");
    more.add_css_class("big");
    more.add_css_class("flat");
    more.set_visible(false);
    let sbox = gtk::Box::new(gtk::Orientation::Vertical, 0);
    sbox.append(&large_title("搜索"));
    sbox.append(&entry);
    sbox.append(&search_list.list);
    sbox.append(&more);
    let search_page = page(&scrolled(&sbox), None);

    // ---- 推荐页 ----
    let recommend_list = SongList::new();
    let rec_refresh = gtk::Button::with_label("换一批");
    rec_refresh.add_css_class("pill");
    let rbox = gtk::Box::new(gtk::Orientation::Vertical, 0);
    rbox.append(&large_title("为你推荐"));
    let sub = gtk::Label::new(Some("猜你喜欢"));
    sub.add_css_class("subtitle");
    sub.set_xalign(0.0);
    rbox.append(&sub);
    rbox.append(&recommend_list.list);
    let rec_page = page(&scrolled(&rbox), Some(rec_refresh.upcast_ref()));

    // ---- 歌单页 ----
    let playlists = plain_list();
    let pl_refresh = gtk::Button::from_icon_name("view-refresh-symbolic");
    pl_refresh.add_css_class("flat");
    let pl_stack = gtk::Stack::new();
    pl_stack.add_named(&status_page("还没有登录", "登录后这里会显示你创建的歌单", "avatar-default-symbolic"), Some("empty"));
    let plbox = gtk::Box::new(gtk::Orientation::Vertical, 0);
    plbox.append(&large_title("我的歌单"));
    plbox.append(&playlists);
    pl_stack.add_named(&scrolled(&plbox), Some("list"));
    let nav = adw::NavigationView::new();
    nav.add(&adw::NavigationPage::new(&page(&pl_stack, Some(pl_refresh.upcast_ref())), "我的歌单"));

    // ---- 正在播放页：模糊封面背景 + 大封面 + 左对齐大字歌词 ----
    let backdrop = gtk::Picture::builder().content_fit(gtk::ContentFit::Cover).can_shrink(true).build();
    backdrop.add_css_class("backdrop");
    backdrop.add_css_class("fade");
    backdrop.add_css_class("hidden-art");
    let cover = gtk::Picture::builder()
        .width_request(340)
        .height_request(340)
        .content_fit(gtk::ContentFit::Cover)
        .can_shrink(false)
        .build();
    cover.add_css_class("artwork");
    cover.add_css_class("fade");
    cover.add_css_class("hidden-art");
    cover.set_overflow(gtk::Overflow::Hidden);
    cover.set_halign(gtk::Align::Start);
    let big_title = gtk::Label::builder().wrap(true).xalign(0.0).label("未在播放").build();
    big_title.add_css_class("bigtitle");
    big_title.set_margin_top(12);
    let big_artist = gtk::Label::builder().wrap(true).xalign(0.0).build();
    big_artist.add_css_class("bigartist");
    let now_dl = gtk::Button::with_label("下载");
    now_dl.add_css_class("pill");
    now_dl.set_halign(gtk::Align::Start);
    now_dl.set_margin_top(8);
    let left = gtk::Box::new(gtk::Orientation::Vertical, 4);
    left.set_valign(gtk::Align::Center);
    left.set_margin_start(40);
    left.set_margin_end(16);
    left.set_size_request(340, -1);
    left.append(&cover);
    left.append(&big_title);
    left.append(&big_artist);
    left.append(&now_dl);
    let lyric_box = gtk::Box::new(gtk::Orientation::Vertical, 0);
    lyric_box.set_margin_top(160);
    lyric_box.set_margin_bottom(400);
    lyric_box.set_margin_end(32);
    let lyric_scroll = gtk::ScrolledWindow::builder()
        .child(&lyric_box)
        .hscrollbar_policy(gtk::PolicyType::Never)
        .hexpand(true)
        .vexpand(true)
        .build();
    let lyric_anim = adw::TimedAnimation::new(
        &lyric_scroll,
        0.0,
        0.0,
        450,
        adw::PropertyAnimationTarget::new(&lyric_scroll.vadjustment(), "value"),
    );
    lyric_anim.set_easing(adw::Easing::EaseOutCubic);
    let now_row = gtk::Box::new(gtk::Orientation::Horizontal, 24);
    now_row.append(&left);
    now_row.append(&lyric_scroll);
    let now_overlay = gtk::Overlay::new();
    now_overlay.set_child(Some(&backdrop));
    now_overlay.add_overlay(&now_row);
    let fs_btn = gtk::Button::from_icon_name("view-fullscreen-symbolic");
    fs_btn.add_css_class("flat");
    fs_btn.set_tooltip_text(Some("全屏"));
    let now_page = page(&now_overlay, Some(fs_btn.upcast_ref()));
    now_page.set_extend_content_to_top_edge(true);

    // ---- 主框架：左侧边栏 + 右内容（交叉淡入切换） ----
    let pages = gtk::Stack::new();
    pages.set_transition_type(gtk::StackTransitionType::Crossfade);
    pages.set_transition_duration(180);
    pages.add_named(&search_page, Some("search"));
    pages.add_named(&rec_page, Some("rec"));
    pages.add_named(&nav, Some("lists"));
    pages.add_named(&now_page, Some("now"));

    let sidebar = gtk::ListBox::new();
    sidebar.add_css_class("navigation-sidebar");
    for (_, label, icon) in PAGES {
        let b = gtk::Box::new(gtk::Orientation::Horizontal, 14);
        b.set_margin_start(8);
        b.append(&gtk::Image::from_icon_name(icon));
        b.append(&gtk::Label::new(Some(label)));
        sidebar.append(&b);
    }
    let skin_menu = gio::Menu::new();
    skin_menu.append(Some("跟随系统"), Some("win.skin::default"));
    skin_menu.append(Some("黑色"), Some("win.skin::black"));
    skin_menu.append(Some("Claude 黄"), Some("win.skin::claude"));
    let menu = gio::Menu::new();
    menu.append_section(Some("皮肤"), &skin_menu);
    let skin_btn = gtk::MenuButton::builder()
        .icon_name("preferences-desktop-appearance-symbolic")
        .menu_model(&menu)
        .tooltip_text("皮肤")
        .build();
    let side_header = adw::HeaderBar::new();
    side_header.set_show_end_title_buttons(false);
    side_header.set_title_widget(Some(&adw::WindowTitle::new("水韵", "")));
    side_header.pack_end(&skin_btn);
    // 未登录显示“登录”，登录后只显示头像
    let login_label = adw::ButtonContent::builder().icon_name("avatar-default-symbolic").label("登录").build();
    let avatar = adw::Avatar::new(44, None, false);
    avatar.set_halign(gtk::Align::Start);
    avatar.add_css_class("avatar-ring");
    let login_stack = gtk::Stack::new();
    login_stack.add_named(&login_label, Some("text"));
    login_stack.add_named(&avatar, Some("avatar"));
    let login_btn = gtk::Button::builder().child(&login_stack).build();
    login_btn.add_css_class("flat");
    login_btn.add_css_class("big");
    login_btn.set_margin_start(8);
    login_btn.set_margin_end(8);
    login_btn.set_margin_bottom(8);
    let side_tv = adw::ToolbarView::new();
    side_tv.set_size_request(230, -1);
    side_tv.add_top_bar(&side_header);
    side_tv.set_content(Some(&sidebar));
    side_tv.add_bottom_bar(&login_btn);

    let split = adw::OverlaySplitView::new();
    split.set_sidebar(Some(&side_tv));
    split.set_content(Some(&pages));
    split.set_min_sidebar_width(230.0);
    split.set_max_sidebar_width(230.0);

    // 提示条只盖在内容区上，不挡底部播放条
    let toasts = adw::ToastOverlay::new();
    toasts.set_child(Some(&split));
    let tv = adw::ToolbarView::new();
    tv.set_content(Some(&toasts));
    tv.add_bottom_bar(&bar);
    tv.set_bottom_bar_style(adw::ToolbarStyle::Raised);

    let window = adw::ApplicationWindow::builder()
        .application(gtk_app)
        .title("水韵")
        .default_width(1100)
        .default_height(760)
        .content(&tv)
        .build();

    // 皮肤切换
    let skin_action = gio::SimpleAction::new_stateful("skin", Some(glib::VariantTy::STRING), &skin.to_variant());
    skin_action.connect_activate(move |a, v| {
        let Some(name) = v.and_then(|v| v.get::<String>()) else { return };
        apply_skin(&skin_provider, &name);
        save_setting("skin", &name);
        a.set_state(&name.to_variant());
    });
    window.add_action(&skin_action);

    let app = Rc::new(App {
        api: Arc::new(Api::new()),
        window: window.clone(),
        toasts,
        sidebar: sidebar.clone(),
        login_stack,
        avatar,
        split: split.clone(),
        playbin: playbin.clone(),
        _bus_watch: RefCell::new(None),
        queue: RefCell::default(),
        index: Cell::new(0),
        mode: Cell::new(Mode::Loop),
        play_token: Cell::new(0),
        lyrics: RefCell::default(),
        lyric_rows: RefCell::default(),
        cur_line: Cell::new(None),
        lyric_anim,
        title,
        artist,
        mini_art,
        play_btn: play_btn.clone(),
        scale: scale.clone(),
        time,
        cover,
        backdrop,
        big_title,
        big_artist,
        lyric_box,
        lyric_scroll,
        search_list: search_list.clone(),
        search_query: RefCell::default(),
        more_btn: more.clone(),
        recommend_list: recommend_list.clone(),
        playlists: playlists.clone(),
        playlist_data: RefCell::default(),
        nav,
        pl_stack,
        pages: pages.clone(),
        ticks: Cell::new(0),
    });

    // ---- 信号 ----
    search_list.connect(&app);
    recommend_list.connect(&app);
    {
        let a = app.clone();
        sidebar.connect_row_selected(move |_, row| {
            if let Some(r) = row {
                let name = PAGES[r.index() as usize].0;
                a.pages.set_visible_child_name(name);
                if name == "now" {
                    a.resync_lyrics();
                }
            }
        });
        app.show_page("search");
        let a = app.clone();
        entry.connect_activate(move |e| {
            a.do_search(e.text().to_string(), 1);
            // 搜索后让出焦点：GTK4 的光标闪烁是逐帧淡入淡出，一直占着焦点会持续重绘
            GtkWindowExt::set_focus(&a.window, None::<&gtk::Widget>);
        });
        let a = app.clone();
        more.connect_clicked(move |_| {
            let (q, p) = a.search_query.borrow().clone();
            a.do_search(q, p + 1);
        });
        let a = app.clone();
        rec_refresh.connect_clicked(move |_| a.load_recommend());
        let a = app.clone();
        pl_refresh.connect_clicked(move |_| a.load_playlists());
        let a = app.clone();
        playlists.connect_row_activated(move |_, row| {
            let p = a.playlist_data.borrow().get(row.index() as usize).cloned();
            if let Some(p) = p {
                a.open_playlist(p);
            }
        });
        let a = app.clone();
        login_btn.connect_clicked(move |_| a.show_login());
        let a = app.clone();
        now_dl.connect_clicked(move |_| {
            let cur = a.queue.borrow().get(a.index.get()).cloned();
            match cur {
                Some(s) => a.ask_download(vec![s]),
                None => a.toast("还没有在播放的歌"),
            }
        });
        let a = app.clone();
        fs_btn.connect_clicked(move |_| a.toggle_fullscreen());
        // 全屏时收起侧边栏
        let a = app.clone();
        window.connect_fullscreened_notify(move |w| {
            let fs = w.is_fullscreen();
            a.split.set_show_sidebar(!fs);
            fs_btn.set_icon_name(if fs { "view-restore-symbolic" } else { "view-fullscreen-symbolic" });
            fs_btn.set_tooltip_text(Some(if fs { "退出全屏" } else { "全屏" }));
        });
        let a = app.clone();
        play_btn.connect_clicked(move |_| a.toggle());
        let a = app.clone();
        next_btn.connect_clicked(move |_| a.next(false));
        let a = app.clone();
        prev_btn.connect_clicked(move |_| a.prev());
        let a = app.clone();
        mode_btn.connect_clicked(move |b| {
            let m = a.mode.get().next();
            a.mode.set(m);
            b.set_icon_name(m.icon());
            b.set_tooltip_text(Some(m.label()));
            a.toast(m.label());
        });
        let a = app.clone();
        scale.connect_change_value(move |_, _, v| {
            a.seek((v.max(0.0) * 1000.0) as u64);
            glib::Propagation::Proceed
        });
        // 点播放条上的封面/歌名跳到“正在播放”
        let click = gtk::GestureClick::new();
        let a = app.clone();
        click.connect_released(move |_, _, _, _| a.show_page("now"));
        info.add_controller(click);

        let a = app.clone();
        let notick = std::env::var_os("QQMUSIC_NOTICK").is_some();
        glib::timeout_add_local(Duration::from_millis(250), move || {
            if !notick {
                a.tick();
            }
            glib::ControlFlow::Continue
        });

        let weak = Rc::downgrade(&app);
        let guard = playbin
            .bus()
            .unwrap()
            .add_watch_local(move |_, msg| {
                let Some(a) = weak.upgrade() else { return glib::ControlFlow::Break };
                match msg.view() {
                    gst::MessageView::Eos(_) => a.next(true),
                    // 开始播放时显式取消静音，覆盖 PipeWire 记住的旧静音状态
                    gst::MessageView::StateChanged(sc)
                        if sc.current() == gst::State::Playing
                            && msg.src() == Some(a.playbin.upcast_ref::<gst::Object>()) =>
                    {
                        a.playbin.set_property("mute", false);
                    }
                    gst::MessageView::Error(e) => {
                        a.toast(&format!("播放出错：{}", e.error()));
                        let _ = a.playbin.set_state(gst::State::Null);
                        a.play_btn.set_icon_name("media-playback-start-symbolic");
                    }
                    _ => {}
                }
                glib::ControlFlow::Continue
            })
            .unwrap();
        *app._bus_watch.borrow_mut() = Some(guard);

        // 空格 = 播放/暂停（搜索框外）
        let keys = gtk::EventControllerKey::new();
        keys.set_propagation_phase(gtk::PropagationPhase::Bubble);
        let a = app.clone();
        keys.connect_key_pressed(move |_, key, _, _| {
            if key == gdk::Key::space {
                a.toggle();
                return glib::Propagation::Stop;
            }
            if (key == gdk::Key::Escape && a.window.is_fullscreen()) || key == gdk::Key::F11 {
                a.toggle_fullscreen();
                return glib::Propagation::Stop;
            }
            glib::Propagation::Proceed
        });
        window.add_controller(keys);

        let a = app.clone();
        window.connect_close_request(move |_| {
            let _ = a.playbin.set_state(gst::State::Null);
            glib::Propagation::Proceed
        });
    }

    app.refresh_login_btn();
    if app.api.session().logged_in() {
        app.load_playlists();
        app.load_recommend();
    }
    // 登录自动续期：启动时检查一次，之后每 6 小时检查一次（用掉一半有效期才真正续期）
    let api = app.api.clone();
    let renew = move || {
        let api = api.clone();
        bg(move || api.refresh_if_needed(), |r| {
            if let Err(e) = r {
                eprintln!("登录续期：{e}");
            }
        });
    };
    renew();
    glib::timeout_add_seconds_local(6 * 3600, move || {
        renew();
        glib::ControlFlow::Continue
    });
    window.present();
    // 调试用：每 10 秒打印一次重绘帧数
    if std::env::var_os("QQMUSIC_FPS").is_some() {
        if let Some(clock) = window.frame_clock() {
            let n = Rc::new(Cell::new(0u32));
            let n2 = n.clone();
            clock.connect_after_paint(move |_| n2.set(n2.get() + 1));
            glib::timeout_add_seconds_local(10, move || {
                eprintln!("frames/10s: {}", n.replace(0));
                glib::ControlFlow::Continue
            });
        }
    }
    // 调试用：启动时直接搜索 / 打开某一页
    if let Ok(q) = std::env::var("QQMUSIC_SEARCH") {
        entry.set_text(&q);
        app.do_search(q, 1);
    }
    if let Ok(p) = std::env::var("QQMUSIC_PAGE") {
        app.show_page(&p);
    }
    if let Some(n) = std::env::var("QQMUSIC_PLAY").ok().filter(|n| !n.is_empty()) {
        // 搜索结果到了以后播放第 n 首
        let a = app.clone();
        glib::timeout_add_local_once(Duration::from_secs(6), move || {
            let songs = a.search_list.songs.borrow().clone();
            a.play_list(songs, n.parse().unwrap_or(0));
        });
    }
    if let Some(n) = std::env::var("QQMUSIC_DL").ok().filter(|n| !n.is_empty()) {
        // 搜索结果到了以后直接下载第 n 首（高品质）
        let a = app.clone();
        glib::timeout_add_local_once(Duration::from_secs(6), move || {
            let s = a.search_list.songs.borrow().get(n.parse().unwrap_or(0)).cloned();
            if let Some(s) = s {
                a.download(vec![s], Quality::High);
            }
        });
    }
}

fn main() -> glib::ExitCode {
    gst::init().expect("GStreamer 初始化失败");
    let app = adw::Application::builder().application_id(APP_ID).build();
    app.connect_activate(build_ui);
    app.run()
}
