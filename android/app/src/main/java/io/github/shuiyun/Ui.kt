package io.github.shuiyun

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val BottomInset = 190.dp

@Composable
fun Header(s: AppState, title: String, back: (() -> Unit)? = null) {
    val p = LocalPal.current
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back != null) {
            Icon(Ic.Back, "返回", Modifier.size(40.dp).clip(Capsule).clickable(onClick = back).padding(8.dp), tint = p.accent)
            Spacer(Modifier.width(4.dp))
        }
        Text(
            title, Modifier.weight(1f), color = p.text, fontSize = if (back != null) 26.sp else 34.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier.size(40.dp).clip(Capsule).background(p.fill)
                .clickable { s.sheet = if (s.loggedIn) Sheet.Account else Sheet.Login },
            contentAlignment = Alignment.Center,
        ) {
            if (s.avatar != null) NetImage(s.avatar, Modifier.fillMaxSize())
            else Icon(Ic.Person, "登录", Modifier.size(22.dp), tint = p.sub)
        }
    }
}

@Composable
fun SongRow(song: Song, active: Boolean, onDownload: () -> Unit, onClick: () -> Unit) {
    val p = LocalPal.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NetImage(song.cover(90), Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(song.name, color = if (active) p.accent else p.text, fontSize = 16.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (song.payPlay) {
                    Text("VIP", Modifier.padding(end = 6.dp).clip(RoundedCornerShape(4.dp)).background(p.accent.copy(alpha = .15f))
                        .padding(horizontal = 4.dp), color = p.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Text(listOf(song.singer, song.album).filter { it.isNotEmpty() }.joinToString(" · "), color = p.sub,
                    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.size(44.dp).clip(Capsule).clickable(onClick = onDownload), contentAlignment = Alignment.Center) {
            Icon(Ic.Download, "下载", Modifier.size(22.dp), tint = p.sub)
            if (Offline.has(song)) DoneBadge(Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 8.dp))
        }
    }
}

/** 下载图标右下角的小勾：已下载 */
@Composable
fun DoneBadge(modifier: Modifier, size: androidx.compose.ui.unit.Dp = 13.dp) {
    val p = LocalPal.current
    Box(modifier.size(size).clip(Capsule).background(p.accent), contentAlignment = Alignment.Center) {
        Icon(Ic.Check, "已下载", Modifier.size(size * 0.72f), tint = Color.White)
    }
}

@Composable
fun SongList(s: AppState, songs: List<Song>, top: @Composable () -> Unit) {
    val p = LocalPal.current
    val current = Playback.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomInset)) {
        item { top() }
        itemsIndexed(songs, key = { i, so -> "$i${so.mid}" }) { i, song ->
            SongRow(song, song == current, onDownload = { s.sheet = Sheet.Quality(song) }) { Playback.playList(songs, i) }
            Box(Modifier.padding(start = 86.dp).fillMaxWidth().height(0.5.dp).background(p.line))
        }
    }
}

@Composable
fun LoginHint(s: AppState, text: String) {
    val p = LocalPal.current
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = p.sub, fontSize = 15.sp)
        Spacer(Modifier.height(16.dp))
        Text("登录", Modifier.clip(Capsule).background(p.accent).clickable { s.sheet = Sheet.Login }
            .padding(horizontal = 32.dp, vertical = 12.dp), color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Loading() = Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(Modifier.size(28.dp), color = LocalPal.current.sub, strokeWidth = 2.5.dp)
}

@Composable
fun HomeScreen(s: AppState) {
    val p = LocalPal.current
    SongList(s, s.guess) {
        Header(s, "推荐")
        if (!s.loggedIn) LoginHint(s, "QQ 音乐需要登录后才能播放")
        else Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("猜你喜欢", Modifier.weight(1f), color = p.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (s.guess.isNotEmpty()) Text("全部播放", Modifier.clip(Capsule).clickable { Playback.playList(s.guess, 0) }
                .padding(10.dp), color = p.accent, fontSize = 15.sp)
            Text("换一批", Modifier.clip(Capsule).clickable { s.loadGuess() }.padding(10.dp), color = p.accent, fontSize = 15.sp)
        }
        if (s.guessLoading) Loading()
    }
}

@Composable
fun SearchScreen(s: AppState) {
    val p = LocalPal.current
    val focus = LocalFocusManager.current
    SongList(s, s.results) {
        Header(s, "搜索")
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().height(44.dp)
                .clip(RoundedCornerShape(12.dp)).background(p.fill).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ic.Search, null, Modifier.size(20.dp), tint = p.sub)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (s.query.isEmpty()) Text("歌曲、歌手、专辑", color = p.sub, fontSize = 16.sp)
                BasicTextField(
                    s.query, { s.query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = TextStyle(color = p.text, fontSize = 16.sp), cursorBrush = SolidColor(p.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); s.search() }),
                )
            }
        }
        if (s.searching) Loading()
    }
}

@Composable
fun LibraryScreen(s: AppState) {
    val p = LocalPal.current
    val open = s.openPlaylist
    if (s.showDownloads) {
        val list = Offline.songs
        SongList(s, list) {
            Header(s, "已下载", back = { s.showDownloads = false })
            if (list.isEmpty()) Text("还没有下载的歌曲。点歌曲右边的下载按钮，下载后没网也能听。",
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = p.sub, fontSize = 14.sp)
            else Text("全部播放 · ${list.size} 首（离线可听）",
                Modifier.padding(horizontal = 12.dp).clip(Capsule).clickable { Playback.playList(list, 0) }.padding(8.dp),
                color = p.accent, fontSize = 15.sp)
        }
        return
    }
    if (open != null) {
        SongList(s, s.playlistSongs) {
            Header(s, open.name, back = { s.openPlaylist = null })
            if (s.playlistSongs.isNotEmpty()) Text("全部播放 · ${s.playlistSongs.size} 首",
                Modifier.padding(horizontal = 12.dp).clip(Capsule).clickable { Playback.playList(s.playlistSongs, 0) }.padding(8.dp),
                color = p.accent, fontSize = 15.sp)
            if (s.loadingList) Loading()
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomInset)) {
        item {
            Header(s, "资料库")
            Row(Modifier.fillMaxWidth().clickable { s.showDownloads = true }.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(p.accent),
                    contentAlignment = Alignment.Center) { Icon(Ic.Download, null, Modifier.size(26.dp), tint = Color.White) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("已下载", color = p.text, fontSize = 16.sp)
                    Text("${Offline.entries.size} 首 · 离线可听", color = p.sub, fontSize = 13.sp)
                }
            }
            if (!s.loggedIn) LoginHint(s, "登录后显示你的歌单")
        }
        itemsIndexed(s.playlists, key = { _, pl -> pl.id }) { _, pl ->
            Row(Modifier.fillMaxWidth().clickable { s.open(pl) }.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(p.accent.copy(alpha = .14f)),
                    contentAlignment = Alignment.Center) { Icon(Ic.Queue, null, Modifier.size(26.dp), tint = p.accent) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(pl.name, color = p.text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${pl.count} 首", color = p.sub, fontSize = 13.sp)
                }
            }
        }
    }
}

/** iOS 26 风格的悬浮玻璃标签栏；选中指示器用弹簧动画滑动，有一点“果冻”感。 */
@Composable
fun TabBar(s: AppState, backdrop: Backdrop) {
    val p = LocalPal.current
    val tabs = Tab.entries
    val pos by animateFloatAsState(s.tab.ordinal.toFloat(), spring(0.62f, 380f), label = "tab")
    BoxWithConstraints(Modifier.fillMaxWidth().height(66.dp).glass(backdrop, Capsule, p.glass).padding(5.dp)) {
        val w = maxWidth / tabs.size
        Box(Modifier.offset(x = w * pos).width(w).fillMaxHeight().clip(Capsule).background(p.fill))
        Row(Modifier.fillMaxSize()) {
            tabs.forEach { t ->
                val sel = t == s.tab
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(Capsule)
                        .clickable(remember { MutableInteractionSource() }, null) {
                            if (t == s.tab && t == Tab.Library) { s.openPlaylist = null; s.showDownloads = false }
                            s.tab = t
                        },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    val icon = when (t) { Tab.Home -> Ic.Home; Tab.Search -> Ic.Search; Tab.Library -> Ic.Library }
                    Icon(icon, t.label, Modifier.size(25.dp), tint = if (sel) p.accent else p.text)
                    Text(t.label, color = if (sel) p.accent else p.text, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
fun MiniPlayer(s: AppState, backdrop: Backdrop) {
    val p = LocalPal.current
    val song = Playback.current ?: return
    Row(
        Modifier.fillMaxWidth().height(60.dp).glass(backdrop, Capsule, p.glass)
            .clickable(remember { MutableInteractionSource() }, null) { s.showNow = true }
            .padding(start = 8.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NetImage(song.cover(90), Modifier.size(44.dp).clip(Capsule))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.name, color = p.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.singer, color = p.sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (Playback.buffering) CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp), color = p.text, strokeWidth = 2.dp)
        else Icon(if (Playback.playing) Ic.Pause else Ic.Play, "播放/暂停",
            Modifier.size(46.dp).clip(Capsule).clickable { Playback.toggle() }.padding(10.dp), tint = p.text)
        Icon(Ic.Next, "下一首", Modifier.size(46.dp).clip(Capsule).clickable { Playback.next() }.padding(10.dp), tint = p.text)
    }
}

@Composable
fun Toast(s: AppState, backdrop: Backdrop, modifier: Modifier) {
    val p = LocalPal.current
    val msg = s.toast
    LaunchedEffect(msg) { if (msg != null) { delay(2800); s.toast = null } }
    AnimatedVisibility(msg != null, modifier, enter = fadeIn() + slideInVertically { -it }, exit = fadeOut() + slideOutVertically { -it }) {
        var last by remember { mutableStateOf("") }
        if (msg != null) last = msg
        Text(last, Modifier.statusBarsPadding().padding(16.dp).glass(backdrop, Capsule, p.bg.copy(alpha = .55f))
            .padding(horizontal = 20.dp, vertical = 12.dp), color = p.text, fontSize = 14.sp)
    }
}

// ---------------- 底部弹出的玻璃面板 ----------------

@Composable
fun SheetHost(s: AppState, backdrop: Backdrop) {
    val p = LocalPal.current
    val sheet = s.sheet
    AnimatedVisibility(sheet != null, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .3f))
            .clickable(remember { MutableInteractionSource() }, null) { s.sheet = null })
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(sheet != null, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
            var last by remember { mutableStateOf<Sheet>(Sheet.Account) }
            if (sheet != null) last = sheet
            Column(
                Modifier.navigationBarsPadding().padding(10.dp).fillMaxWidth()
                    .glass(backdrop, RoundedCornerShape(34.dp), p.bg.copy(alpha = if (p.dark) .62f else .7f), blurRadius = 16.dp)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(22.dp),
            ) {
                when (val sh = last) {
                    is Sheet.Quality -> QualitySheet(s, sh.song)
                    Sheet.Account -> AccountSheet(s)
                    Sheet.Login -> LoginSheet(s)
                }
            }
        }
    }
}

@Composable
private fun SheetTitle(t: String) =
    Text(t, color = LocalPal.current.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun Choice(title: String, sub: String, selected: Boolean = false, onClick: () -> Unit) {
    val p = LocalPal.current
    Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(if (selected) p.accent.copy(alpha = .16f) else p.fill).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = if (selected) p.accent else p.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(sub, color = p.sub, fontSize = 13.sp)
    }
}

@Composable
fun QualitySheet(s: AppState, song: Song) {
    val p = LocalPal.current
    SheetTitle("下载《${song.name}》")
    if (song.payDown) Text("这首歌需要付费下载：没有普通音频时会取官方加密格式（mflac）并当场解密成 FLAC；解密失败时保留加密原件，需用官方客户端播放。",
        Modifier.padding(top = 6.dp), color = p.sub, fontSize = 13.sp)
    Choice("标准", "128k MP3") { s.download(song, "standard") }
    Choice("高品质", "320k MP3") { s.download(song, "high") }
    Choice("无损", "FLAC") { s.download(song, "lossless") }
}

@Composable
fun AccountSheet(s: AppState) {
    val p = LocalPal.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        NetImage(s.avatar, Modifier.size(56.dp).clip(Capsule))
        Spacer(Modifier.width(14.dp))
        Column {
            SheetTitle("已登录")
            Text("QQ ${s.uin}", color = p.sub, fontSize = 13.sp)
        }
    }
    Text("皮肤", Modifier.padding(top = 18.dp), color = p.sub, fontSize = 13.sp)
    Skin.entries.forEach { sk -> Choice(sk.label, "", sk == s.skin) { s.chooseSkin(sk) } }
    Text("下载的歌曲保存在 手机存储/Download/水韵", Modifier.padding(top = 14.dp), color = p.sub, fontSize = 13.sp)
    Text("退出登录", Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.fill)
        .clickable { s.logout() }.padding(16.dp), color = Color(0xFFFF3B30), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
fun LoginSheet(s: AppState) {
    val p = LocalPal.current
    var mode by remember { mutableStateOf(QrLogin.mode.ifEmpty { "qq" }) }
    var cookie by remember { mutableStateOf("") }
    LaunchedEffect(mode) { QrLogin.ensure(mode) }
    val qr = QrLogin.qr
    val status = QrLogin.status

    SheetTitle("登录 QQ 音乐")
    Row(Modifier.padding(top = 14.dp).fillMaxWidth().clip(Capsule).background(p.fill).padding(4.dp)) {
        listOf("qq" to "QQ", "wx" to "微信", "cookie" to "Cookie").forEach { (k, label) ->
            Text(label, Modifier.weight(1f).clip(Capsule).background(if (mode == k) p.bg.copy(alpha = .9f) else Color.Transparent)
                .clickable { mode = k }.padding(vertical = 8.dp), color = p.text, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
    if (mode == "cookie") {
        Text("粘贴网页版 y.qq.com 的 Cookie（含 uin 和 qqmusic_key）", Modifier.padding(top = 14.dp), color = p.sub, fontSize = 13.sp)
        BasicTextField(cookie, { cookie = it }, Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 90.dp)
            .clip(RoundedCornerShape(14.dp)).background(p.fill).padding(12.dp),
            textStyle = TextStyle(color = p.text, fontSize = 13.sp), cursorBrush = SolidColor(p.accent))
        Text("登录", Modifier.padding(top = 12.dp).fillMaxWidth().clip(Capsule).background(p.accent).clickable {
            s.scope.launchCatching(s) {
                Core.req("cookie", org.json.JSONObject().put("cookie", cookie))
                s.sheet = null; s.say("登录成功"); s.refreshSession()
            }
        }.padding(14.dp), color = Color.White, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        return
    }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(220.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).clickable { QrLogin.start(mode) }.padding(12.dp),
            contentAlignment = Alignment.Center) {
            if (qr != null) Image(qr, "二维码", Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
            else CircularProgressIndicator(Modifier.size(28.dp), color = Color.Gray, strokeWidth = 2.5.dp)
        }
        Text(status, Modifier.padding(top = 12.dp), color = p.sub, fontSize = 14.sp)
        if (qr != null) Text("保存二维码到相册（本机扫码用）", Modifier.padding(top = 6.dp).clip(Capsule).clickable { s.saveQr(QrLogin.b64) }
            .padding(10.dp), color = p.accent, fontSize = 14.sp)
    }
}

fun kotlinx.coroutines.CoroutineScope.launchCatching(s: AppState, block: suspend () -> Unit) =
    launch { runCatching { block() }.onFailure { s.say(it.message ?: "出错了") } }
