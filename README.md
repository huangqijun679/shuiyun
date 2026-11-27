# 水韵 (Ripple)

水韵是一个轻量的第三方 QQ 音乐客户端（Linux 桌面 + 安卓）：Rust + GTK4/libadwaita + GStreamer。

**核心能力：下载 VIP 歌曲并自动转码成明文**——付费/VIP 歌曲官方只给加密格式（`.mflac`/`.mgg`），这里下载完当场用服务器给的 `ekey` 解密成真实格式（flac/mp3/m4a/ogg），存进音乐目录后任何播放器都能放，不需要装官方客户端、也不需要外部解密工具。解密是流式的，内存不随音质和文件大小上涨。

## 下载 VIP 歌曲：自动转码成明文

点一首歌右边的下载按钮、「正在播放」页的「下载」，或歌单页的「全部下载」→ 选音质 → 存到 `~/音乐/水韵`（XDG 音乐目录），同时写一份 `.lrc` 歌词。安卓版存到 `Download/水韵`。

流程（`src/api.rs` 的 `Api::download`）：

1. **先取普通音频**：服务器能给明文音源就用明文（VIP 账号多数歌都有无损明文 `F000.flac`），这种情况完全不需要解密，下完就是能放的 flac/mp3/m4a。
2. **只有付费下载的歌（`pay_down=1`）** 才会再取加密档：`F0M0.mflac`（无损）、`O800/O600/O400.mgg`（mp3 档）。同一音质档先试普通、再试加密；所选音质没有时自动降一档、再绕回无损那一档。
3. **加密文件当场解密**（`src/decrypt.rs`）：拿 `vkey` 响应里的 `ekey`（没带就再问一次 `music.vkey.GetEVkey`），解出真实格式后按头部决定扩展名，**解密成功就删掉加密原件**，音乐目录里只留一个能放的版本。
4. **解密失败**就保留加密原件，提示里说明原因（不会留下半截输出文件）。

音质档位：

| 选的音质 | 普通格式 | 加密格式 |
| --- | --- | --- |
| 无损 | `F000` → `.flac` | `F0M0` → `.mflac` |
| 高品质 320k | `M800` → `.mp3` | `O800` → `.mgg` |
| 标准 | `M500` → `.mp3` | `O600` → `.mgg` |
| 兜底 | `C400` → `.m4a` | `O400` → `.mgg` |

解密的实现（QMC2，社区逆向结果）：

- **ekey 还原**：base64 解出来；外面套 `QQMusic EncV2,Key:` 的走两层 TC-TEA + 内层 base64；`EncV1` 的前 8 字节是明文 key、后面是 TC-TEA 加密的 key 主体（TC-TEA 校验尾部 7 个 0，所以随机 key 不会被误当成主体）；API 有时直接给明文 key，就按原样用。
- **掩码算法按 key 长度分岔**：key > 300 字节走 RC4（前 128 字节单独用 skip 表，之后按 5120 字节分段，段内还要先丢掉 `hash/((id+1)*seed)` 个字节）；否则走 `mapL`——注意它不是普通循环移位，同一位移量往两边移再 OR，且偏移 32767 不回绕（回绕会坏掉 Ogg 页的 CRC）。
- **musicex 容器兼容官方客户端下的文件**：末尾 16 字节是 `[u32 footer 长度][4 保留][musicex\0]`，footer 里是 UTF-16 的歌曲 MID/文件名和音频部分长度；有尾部就只解密音频部分，没有尾部（旧的裸加密 qmc/mflac0107）就整份解密。
- **真实格式靠头部嗅探**，不靠扩展名：`fLaC`→flac、`OggS`→ogg、`….ftyp`→m4a、`ID3`/`0xFF`→mp3；嗅不出格式就说明 ekey 无效。
- 输出文件名冲突时依次用 `<歌手 - 歌名>.<ext>`、`…-decrypted.<ext>`、`… (n).<ext>`。

## 内存：mp3 和无损都一样，解密不整份读入

下载和解密都是边读边写，缓冲区固定 `BUFFER = 256 KiB`（`src/decrypt.rs:19`），所以峰值内存跟音质、跟一首歌多大无关——选无损不会比 mp3 多吃内存，只是磁盘体积大。实测（`/usr/bin/time -v`，纯 CLI 路径，不含 GTK 界面）：

| 场景 | 数据量 | 峰值 RSS | 耗时 |
| --- | --- | --- | --- |
| 下载一首无损 FLAC | 22.7 MB | 约 13 MB | 约 1.9 s |
| 解密一段裸加密音频（38 MB `.mflac` 往返一遍，含加密和两次校验哈希） | 38 MB | 约 4 MB | 约 0.7 s |

Rust 重构后这条路径没有任何一处把整份音频读进内存：下载用 `io::copy` 直接落到 `.part` 文件，解密用 `BufWriter` 分块写出；RC4 的查找表是 key 长度级别（几百字节），mapL 连表都不建。常见的整份读入式解码器（把 30–40 MB 全 load 进内存再解）会随文件涨到几十 MB，这里始终在几 MB。发布构建还开了 `lto=true`、`codegen-units=1`、`strip=true`、`panic="abort"`（`Cargo.toml`）。

## 其他功能

- 搜索（歌曲、歌手、专辑），分页加载；VIP 歌曲标有「VIP」
- 播放：播放/暂停、上一首/下一首、可拖动进度条、列表循环/单曲循环/随机，空格键切换播放/暂停
- 队列：点任意列表里的歌，就把整个列表设为播放队列
- 「正在播放」页：大封面 + 封面色模糊背景 + Apple Music 风格大字歌词；歌词切换淡入淡出、平滑滚动，点任意一句跳到那里（点底栏的封面/歌名可跳过去）
- 正在播放页右上角全屏按钮（也可按 F11），全屏收起侧边栏，Esc 退出
- 登录后侧边栏底部只显示头像（来自 QQ 音乐资料页，账号没设置时可能是空白）
- 界面向 Apple Music 看齐：左侧边栏导航、大标题、平铺列表、底部迷你播放条
- 皮肤（侧边栏顶部调色板按钮）：跟随系统 / 黑色（纯黑 OLED）/ Claude 黄（米黄底 + 陶土橙），选择会记住
- 登录：QQ 扫码、微信扫码，或粘贴 y.qq.com 的 Cookie。登录态保存在 `~/.config/shuiyun/session.json`（权限 600；旧版 `~/.config/qqmusic-rust` 首次启动自动搬过来）
- 我的歌单（自建歌单，含「我喜欢」）、猜你喜欢（个性电台）
- 按钮大、列表可触摸滚动、支持滑动返回，适合在 iPad 上用 Moonlight 串流后直接触控

## 编译 / 安装

```sh
./install.sh        # cargo build --release，然后装到 ~/.local/bin 和 ~/.local/share/applications
```

编译依赖（Ubuntu）：`libgtk-4-dev libadwaita-1-dev libgstreamer1.0-dev gstreamer1.0-plugins-good gstreamer1.0-libav`。

## 注意

- QQ 音乐**没有公开 API**，这里调的都是开源社区逆向出来的非官方接口（含 `musics.fcg` 的 `zzc` 签名），随时可能失效。
- **必须登录才能播放**：服务器已经不给未登录请求返回播放地址，免费歌也一样。
- 在线播放只取账号本来就有权限的普通 m4a/mp3（固定 96k m4a，失败回退 128k mp3），无权限的歌自动跳过并提示；**播放不做解密**，解密只在下载落盘时做。
- 只解密账号本来就有权限的歌，不绕过 VIP 限制。

## 还没做

- 「每日 30 首」（目前只有「猜你喜欢」）；收藏/订阅歌单；红心歌曲、编辑歌单
- 登录自动续期（musickey 过一段时间会失效，重新登录即可）
- MPRIS（系统媒体控制、媒体键、锁屏控制）、桌面通知
- 搜索历史、专辑/歌手详情页、MV、评论
- 在线播放的音质选择（下载可以选音质，播放不行）
- 专属应用图标（目前用系统的 `multimedia-audio-player` 图标）

## 调试

`QQMUSIC_SEARCH=关键词 shuiyun` 启动后直接搜索；`QQMUSIC_PAGE=now` 打开某一页；`QQMUSIC_PLAY=n` 搜索后播放第 n 首；`QQMUSIC_DL=n` 搜索后直接下载第 n 首；`QQMUSIC_MUTE=1` 把声音输出到 fakesink（不要用 playbin 的 mute 属性测试：PipeWire 会把静音状态按应用名记住）。

`QQMUSIC_DL_DIR=/tmp/x cargo test --release -- --ignored --nocapture` 用当前登录状态实测下载；加 `QQMUSIC_DL_QUERY="歌名 歌手" QQMUSIC_DL_NAME="歌名"` 只下载匹配的那一首。

## 安卓版（`android/`）

- 安装包：`Shuiyun-android.apk`（约 7 MB，arm64 手机 + x86_64 模拟器），传到手机直接安装。
- 架构：核心还是这份 Rust 代码（`src/api.rs`、`src/lrc.rs` 原样复用，编成 `libqqcore.so` 通过 JNI 调用），界面 Kotlin + Jetpack Compose，播放用 Media3（后台播放、通知栏和锁屏控制）。
- 下载与桌面版一致：可选音质，付费歌曲优先普通音频、没有就取加密格式并当场解密成明文，同样不整份读入内存。
- 液态玻璃：底部悬浮标签栏、迷你播放器、弹出面板、播放页按钮和进度条都是玻璃材质（[Kyant backdrop](https://github.com/Kyant0/AndroidLiquidGlass)：提亮、模糊、边缘透镜折射和色散）。Android 13+ 效果完整；Android 12 只有模糊；Android 10/11 是半透明磨砂。
- 手机本机登录：点「保存二维码到相册」，再用 QQ/微信「扫一扫 → 相册」选这张图。
- 播放页：下拉或点抓手关闭，左右滑封面切歌。
- 编译：`android/build.sh`（需要 JDK 17、Android SDK + NDK 27、`cargo-ndk`、Rust 安卓 target）。

安卓版还没做：歌单内搜索、播放队列编辑、桌面小部件、平板横屏专用布局。
