package io.github.shuiyun

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

private val BottomInset = 190.dp
private val Side = 20.dp

/** 按下时轻微缩小，松手回弹（iOS 卡片的按压手感） */
@Composable
fun Modifier.pressable(onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val k by animateFloatAsState(if (pressed) .96f else 1f, spring(.6f, 600f), label = "press")
    return graphicsLayer { scaleX = k; scaleY = k }.clickable(src, null, onClick = onClick)
}

/** 大标题：可选的小号日期/说明在上方，右侧是头像。 */
@Composable
fun Header(s: AppState, title: String, caption: String? = null, back: (() -> Unit)? = null) {
    val p = LocalPal.current
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = Side, end = 16.dp, top = 14.dp, bottom = 10.dp)) {
        if (back != null) {
            Row(Modifier.clip(Capsule).clickable(onClick = back).padding(end = 10.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Ic.Back, null, Modifier.size(22.dp), tint = p.accent)
                Spacer(Modifier.width(4.dp))
                Text("返回", color = p.accent, style = Type.Body)
            }
            Spacer(Modifier.height(6.dp))
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                if (caption != null) Text(caption, color = p.sub, style = Type.Caption)
                Text(title, color = p.text, style = Type.Large, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (back == null) Box(
                Modifier.padding(bottom = 4.dp).size(36.dp).clip(Capsule)
                    .background(Brush.linearGradient(listOf(Color(0xFF8E9BB5), Color(0xFF5A6684))))
                    .clickable { s.sheet = if (s.loggedIn) Sheet.Account else Sheet.Login },
                contentAlignment = Alignment.Center,
            ) {
                Avatar(s, Modifier.fillMaxSize(), 22.dp)
            }
        }
    }
}

/** 头像：自己选的 > QQ 头像 > 人形图标 */
@Composable
fun Avatar(s: AppState, modifier: Modifier, iconSize: Dp) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(Ic.Person, "账号", Modifier.size(iconSize), tint = Color.White)
        val c = s.customAvatar
        if (c != null) Image(c, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (s.avatar != null) NetImage(s.avatar, Modifier.fillMaxSize(), Color.Transparent)
    }
}

/** 分区标题：标题（可点，带 ›）+ 右侧的小操作（文字或图标） */
@Composable
fun SectionTitle(title: String, action: String? = null, icon: ImageVector? = null, onTitle: (() -> Unit)? = null, onAction: (() -> Unit)? = null) {
    val p = LocalPal.current
    Row(Modifier.fillMaxWidth().padding(start = Side, end = 10.dp, top = 26.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(RoundedCornerShape(8.dp)).then(if (onTitle != null) Modifier.clickable(onClick = onTitle) else Modifier),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = p.text, style = Type.Title)
                if (onTitle != null) Icon(Ic.Chevron, null, Modifier.size(24.dp), tint = p.sub)
            }
        }
        if (onAction != null) Row(Modifier.clip(Capsule).clickable(onClick = onAction).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, null, Modifier.size(17.dp), tint = p.accent)
            if (action != null) Text(action, Modifier.padding(start = if (icon != null) 4.dp else 0.dp), color = p.accent, style = Type.Body)
        }
    }
}

@Composable
fun SongRow(song: Song, active: Boolean, onMore: () -> Unit, onClick: () -> Unit) {
    val p = LocalPal.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = Side, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NetImage(song.cover(150), Modifier.size(50.dp).clip(RoundedCornerShape(8.dp)), p.card)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(song.name, color = if (active) p.accent else p.text, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (Offline.has(song)) Icon(Ic.Downloaded, "已下载", Modifier.padding(end = 4.dp).size(13.dp), tint = p.sub)
                if (song.payPlay) Text("VIP", Modifier.padding(end = 5.dp).clip(RoundedCornerShape(3.dp)).background(p.fill)
                    .padding(horizontal = 3.dp), color = p.sub, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text(song.singer, color = p.sub, style = Type.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Ic.More, "更多", Modifier.size(44.dp).clip(Capsule).clickable(onClick = onMore).padding(12.dp), tint = p.sub)
    }
}

/** 下载图标右下角的小勾：已下载（播放页用） */
@Composable
fun DoneBadge(modifier: Modifier, size: Dp = 13.dp) {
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
            SongRow(song, song == current, onMore = { s.sheet = Sheet.SongMenu(song) }) { Playback.playList(songs, i) }
            Box(Modifier.padding(start = 84.dp).fillMaxWidth().height(0.5.dp).background(p.line))
        }
    }
}

@Composable
fun LoginHint(s: AppState, text: String) {
    val p = LocalPal.current
    Column(
        Modifier.padding(horizontal = Side, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(p.card)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("登录 QQ 音乐", color = p.text, style = Type.Headline)
        Text(text, Modifier.padding(top = 4.dp), color = p.sub, style = Type.Sub)
        Spacer(Modifier.height(16.dp))
        Text("扫码登录", Modifier.pressable { s.sheet = Sheet.Login }.clip(Capsule).background(p.accent)
            .padding(horizontal = 28.dp, vertical = 11.dp), color = Color.White, style = Type.Headline)
    }
}

@Composable
fun Loading() = Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(Modifier.size(26.dp), color = LocalPal.current.sub, strokeWidth = 2.dp)
}

@Composable
private fun p0() = LocalPal.current.accent

private val weekdays = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
private fun today(): String = LocalDate.now().let { "${it.monthValue}月${it.dayOfMonth}日 ${weekdays[it.dayOfWeek.value - 1]}" }

/** 封面主色（异步取，取到前用占位色），切换时渐变过渡 */
@Composable
fun rememberTone(url: String?, fallback: Color): Color {
    var c by remember(url) { mutableStateOf<Color?>(null) }
    LaunchedEffect(url) { if (url != null) c = Images.tone(url) }
    val a by animateColorAsState(c ?: fallback, tween(600), label = "tone")
    return a
}

/** 首页大卡片：第一首的封面铺满，底部用封面主色渐隐，右下角播放 */
@Composable
fun HeroCard(songs: List<Song>, title: String, label: String, onOpen: () -> Unit) {
    val first = songs.firstOrNull() ?: return
    val tone = rememberTone(first.cover(500), Color(0xFF1C2E6B))
    Box(
        Modifier.padding(horizontal = Side).fillMaxWidth().aspectRatio(0.92f)
            .shadow(24.dp, RoundedCornerShape(26.dp), ambientColor = tone, spotColor = tone)
            .clip(RoundedCornerShape(26.dp)).background(tone)
            .pressable(onOpen),
    ) {
        NetImage(first.cover(500), Modifier.fillMaxWidth().aspectRatio(1f), tone)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent, .42f to Color.Transparent, .78f to tone, 1f to tone)))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 22.dp, end = 86.dp, bottom = 22.dp)) {
            Text(label, color = Color.White.copy(alpha = .75f), style = Type.Caption)
            Text(title, Modifier.padding(top = 2.dp), color = Color.White, style = Type.Large.copy(fontSize = 30.sp))
            Text("${first.name} · ${first.singer} 等 ${songs.size} 首", Modifier.padding(top = 4.dp),
                color = Color.White.copy(alpha = .8f), style = Type.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(20.dp).size(52.dp).pressable { Playback.playList(songs, 0) }
            .clip(Capsule).background(Color.White),
            contentAlignment = Alignment.Center) {
            Icon(Ic.Play, "播放", Modifier.size(26.dp), tint = tone)
        }
    }
}

/** 横向封面卡片列表（猜你喜欢 / 最近播放 / 已下载） */
@Composable
fun CoverRow(songs: List<Song>, size: Dp = 148.dp) {
    val p = LocalPal.current
    LazyRow(contentPadding = PaddingValues(horizontal = Side), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(songs, key = { i, so -> "$i${so.mid}" }) { i, song ->
            Column(Modifier.width(size).pressable { Playback.playList(songs, i) }) {
                Box {
                    NetImage(song.cover(300), Modifier.size(size).shadow(6.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)), p.card)
                    if (Offline.has(song)) Icon(Ic.Downloaded, null, Modifier.align(Alignment.BottomEnd).padding(8.dp).size(16.dp)
                        .clip(Capsule).background(Color.Black.copy(alpha = .35f)), tint = Color.White)
                }
                Text(song.name, Modifier.padding(top = 8.dp), color = p.text, style = Type.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.singer, color = p.sub, style = Type.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** 2×2 封面拼贴（每日30首 / 猜你喜欢的封面） */
@Composable
fun CollageCover(songs: List<Song>, modifier: Modifier) {
    val p = LocalPal.current
    val four = songs.take(4)
    Column(modifier.background(p.card)) {
        listOf(0, 2).forEach { r ->
            Row(Modifier.weight(1f)) {
                listOf(0, 1).forEach { c -> NetImage(four.getOrNull(r + c)?.cover(300), Modifier.weight(1f).fillMaxHeight(), p.card) }
            }
        }
    }
}

@Composable
fun HomeScreen(s: AppState) {
    if (s.showDaily) {
        SongList(s, s.daily) {
            CollectionHeader(s, "每日30首", "${today()} · 每天更新", s.daily, back = { s.showDaily = false }) { CollageCover(s.daily, it) }
            if (s.dailyLoading) Loading()
        }
        return
    }
    if (s.showGuess) {
        SongList(s, s.guess) {
            CollectionHeader(s, "猜你喜欢", "个性电台 · ${s.guess.size} 首", s.guess, back = { s.showGuess = false }) { CollageCover(s.guess, it) }
            Row(Modifier.fillMaxWidth().padding(horizontal = Side, vertical = 4.dp), horizontalArrangement = Arrangement.Center) {
                Row(Modifier.clip(Capsule).clickable { s.loadGuess() }.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ic.Refresh, null, Modifier.size(17.dp), tint = p0())
                    Text("换一批", Modifier.padding(start = 4.dp), color = p0(), style = Type.Body)
                }
            }
            if (s.guessLoading) Loading()
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomInset)) {
        item { Header(s, "现在就听", caption = today()) }
        if (!s.loggedIn) item { LoginHint(s, "登录后为你推荐每日歌曲") }
        if (s.dailyLoading && s.daily.isEmpty()) item { Loading() }
        if (s.daily.isNotEmpty()) item { HeroCard(s.daily, "每日30首", "为你推荐 · 每天更新") { s.showDaily = true } }
        if (s.guessLoading && s.guess.isEmpty() && s.daily.isNotEmpty()) item { Loading() }
        if (s.guess.isNotEmpty()) {
            item { SectionTitle("猜你喜欢", "换一批", Ic.Refresh, onTitle = { s.showGuess = true }) { s.loadGuess() } }
            item { CoverRow(s.guess) }
        }
        if (Recent.songs.isNotEmpty()) {
            item { SectionTitle("最近播放", onTitle = { s.tab = Tab.Library; s.showRecent = true }) }
            item { CoverRow(Recent.songs.take(15), 128.dp) }
        }
        if (Offline.songs.isNotEmpty()) {
            item { SectionTitle("已下载", onTitle = { s.tab = Tab.Library; s.showDownloads = true }) }
            item { CoverRow(Offline.songs.take(15), 128.dp) }
        }
    }
}

@Composable
fun SearchScreen(s: AppState) {
    val p = LocalPal.current
    val focus = LocalFocusManager.current
    SongList(s, s.results) {
        Header(s, "搜索")
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 2.dp).fillMaxWidth().height(40.dp)
                .clip(RoundedCornerShape(12.dp)).background(p.fill).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ic.Search, null, Modifier.size(19.dp), tint = p.sub)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.weight(1f)) {
                if (s.query.isEmpty()) Text("歌曲、歌手、专辑", color = p.sub, style = Type.Body)
                BasicTextField(
                    s.query, { s.query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = Type.Body.copy(color = p.text), cursorBrush = SolidColor(p.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); s.search() }),
                )
            }
            if (s.query.isNotEmpty()) Icon(Ic.Close, "清除", Modifier.size(28.dp).clip(Capsule).clickable { s.query = "" }.padding(6.dp), tint = p.sub)
        }
        if (s.searching) Loading()
        else if (s.results.isEmpty() && Recent.songs.isNotEmpty()) {
            SectionTitle("最近播放")
            CoverRow(Recent.songs.take(15), 128.dp)
        }
    }
}

/** 歌单详情的头部：大封面、名字、播放 / 随机播放两个按钮 */
@Composable
fun CollectionHeader(s: AppState, title: String, sub: String, songs: List<Song>, back: () -> Unit, cover: @Composable (Modifier) -> Unit) {
    val p = LocalPal.current
    Header(s, "", back = back)
    Column(Modifier.fillMaxWidth().padding(horizontal = Side), horizontalAlignment = Alignment.CenterHorizontally) {
        cover(Modifier.size(220.dp).shadow(24.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)))
        Text(title, Modifier.padding(top = 18.dp), color = p.text, style = Type.Title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(sub, Modifier.padding(top = 4.dp), color = p.sub, style = Type.Sub)
        if (songs.isNotEmpty()) Row(Modifier.padding(top = 18.dp, bottom = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton(Ic.Play, "播放", Modifier.weight(1f)) { Playback.playList(songs, 0) }
            PillButton(Ic.Shuffle, "随机播放", Modifier.weight(1f)) {
                if (Playback.mode != Playback.Mode.Shuffle) { while (Playback.mode != Playback.Mode.Shuffle) Playback.cycleMode() }
                Playback.playList(songs, songs.indices.random())
            }
        }
    }
}

@Composable
fun PillButton(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPal.current
    Row(modifier.pressable(onClick).height(48.dp).clip(RoundedCornerShape(14.dp)).background(p.card),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = p.accent)
        Spacer(Modifier.width(6.dp))
        Text(label, color = p.accent, style = Type.Headline)
    }
}

/** 自绘插画封面（和图标同一套画法，data/covers/ 里的 2000×2000 SVG 缩小而来） */
@Composable
fun ArtCover(res: Int, modifier: Modifier) {
    Image(painterResource(res), null, modifier, contentScale = ContentScale.Crop)
}

/** QQ 的「我喜欢」用的是官方默认粉色爱心图，换成自绘的 */
private fun Playlist.isLove() = pic.contains("cover_love") || name == "我喜欢"

@Composable
fun PlaylistCover(pl: Playlist, modifier: Modifier) {
    if (pl.isLove()) ArtCover(R.drawable.cover_love, modifier) else NetImage(pl.pic.ifEmpty { null }, modifier, LocalPal.current.card)
}

@Composable
fun LibraryScreen(s: AppState) {
    val p = LocalPal.current
    val open = s.openPlaylist
    if (s.showDownloads) {
        val list = Offline.songs
        SongList(s, list) {
            CollectionHeader(s, "已下载", if (list.isEmpty()) "下载后没网也能听" else "${list.size} 首 · 离线可听", list,
                back = { s.showDownloads = false }) { ArtCover(R.drawable.cover_downloaded, it) }
        }
        return
    }
    if (s.showRecent) {
        val list = Recent.songs
        SongList(s, list) {
            CollectionHeader(s, "最近播放", "${list.size} 首", list, back = { s.showRecent = false }) { ArtCover(R.drawable.cover_recent, it) }
        }
        return
    }
    if (open != null) {
        SongList(s, s.playlistSongs) {
            CollectionHeader(s, open.name, "${open.count} 首", s.playlistSongs, back = { s.openPlaylist = null }) {
                PlaylistCover(open, it)
            }
            if (s.loadingList) Loading()
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomInset)) {
        item {
            Header(s, "歌单")
            Row(Modifier.padding(horizontal = Side).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                QuickTile(R.drawable.cover_downloaded, "已下载", "${Offline.entries.size} 首", Modifier.weight(1f)) { s.showDownloads = true }
                QuickTile(R.drawable.cover_recent, "最近播放", "${Recent.songs.size} 首", Modifier.weight(1f)) { s.showRecent = true }
            }
            if (!s.loggedIn) { Spacer(Modifier.height(16.dp)); LoginHint(s, "登录后显示你的歌单") }
            else SectionTitle("我的歌单")
        }
        val cells: List<Playlist?> = if (s.loggedIn) s.playlists + null else emptyList()
        cells.chunked(2).forEach { row ->
            item(key = row.first()?.id ?: -1L) {
                Row(Modifier.padding(horizontal = Side).padding(bottom = 18.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { pl ->
                        if (pl == null) Column(Modifier.weight(1f).pressable { s.sheet = Sheet.NewPlaylist() }) {
                            NewPlaylistArt(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                            Text("添加歌单", Modifier.padding(top = 8.dp), color = p.text, style = Type.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium))
                            Text("同步到 QQ 音乐", color = p.sub, style = Type.Sub)
                        } else Column(Modifier.weight(1f).pressable { s.open(pl) }) {
                            PlaylistCover(pl, Modifier.fillMaxWidth().aspectRatio(1f).shadow(8.dp, RoundedCornerShape(14.dp))
                                .clip(RoundedCornerShape(14.dp)))
                            Text(pl.name, Modifier.padding(top = 8.dp), color = p.text, style = Type.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${pl.count} 首", color = p.sub, style = Type.Sub)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun QuickTile(cover: Int, title: String, sub: String, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPal.current
    Row(modifier.pressable(onClick).clip(RoundedCornerShape(18.dp)).background(p.card).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ArtCover(cover, Modifier.size(48.dp).shadow(4.dp, RoundedCornerShape(11.dp)).clip(RoundedCornerShape(11.dp)))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = p.text, style = Type.Body.copy(fontWeight = FontWeight.SemiBold))
            Text(sub, color = p.sub, style = Type.Sub)
        }
    }
}

/** iOS 26 风格：左边两个标签装在一个玻璃胶囊里，右边单独一个圆形玻璃搜索按钮。 */
@Composable
fun TabBar(s: AppState, backdrop: Backdrop) {
    val p = LocalPal.current
    val tabs = listOf(Tab.Home, Tab.Library)
    val sel = tabs.indexOf(s.tab)
    val pos by animateFloatAsState(sel.coerceAtLeast(0).toFloat(), spring(0.62f, 380f), label = "tab")
    val pillAlpha by animateFloatAsState(if (sel >= 0) 1f else 0f, tween(200), label = "pill")
    Row(Modifier.fillMaxWidth().height(62.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().glass(backdrop, Capsule, p.glass).padding(4.dp)) {
            val w = maxWidth / tabs.size
            Box(Modifier.offset(x = w * pos).width(w).fillMaxHeight().graphicsLayer { alpha = pillAlpha }.clip(Capsule)
                .background(if (p.dark) Color.White.copy(alpha = .14f) else Color.Black.copy(alpha = .07f)))
            Row(Modifier.fillMaxSize()) {
                tabs.forEach { t ->
                    val on = t == s.tab
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(Capsule)
                            .clickable(remember { MutableInteractionSource() }, null) {
                                if (t == s.tab && t == Tab.Library) { s.openPlaylist = null; s.showDownloads = false; s.showRecent = false }
                                if (t == s.tab && t == Tab.Home) { s.showGuess = false; s.showDaily = false }
                                s.tab = t
                            },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(if (t == Tab.Home) Ic.Home else Ic.Library, t.label, Modifier.size(24.dp), tint = if (on) p.accent else p.text)
                        Text(t.label, color = if (on) p.accent else p.text, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        val on = s.tab == Tab.Search
        Box(Modifier.size(62.dp).glass(backdrop, Capsule, if (on) p.fill else p.glass)
            .clickable(remember { MutableInteractionSource() }, null) { s.tab = Tab.Search },
            contentAlignment = Alignment.Center) {
            Icon(Ic.Search, "搜索", Modifier.size(25.dp), tint = if (on) p.accent else p.text)
        }
    }
}

@Composable
fun MiniPlayer(s: AppState, backdrop: Backdrop) {
    val p = LocalPal.current
    val song = Playback.current ?: return
    Row(
        Modifier.fillMaxWidth().height(58.dp).glass(backdrop, Capsule, p.glass)
            .clickable(remember { MutableInteractionSource() }, null) { s.showNow = true }
            .padding(start = 7.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NetImage(song.cover(150), Modifier.size(44.dp).shadow(4.dp, Capsule).clip(Capsule), p.card)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.name, color = p.text, style = Type.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.singer, color = p.sub, style = Type.Sub.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (Playback.buffering) CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp), color = p.text, strokeWidth = 2.dp)
        else Icon(if (Playback.playing) Ic.Pause else Ic.Play, "播放/暂停",
            Modifier.size(46.dp).clip(Capsule).clickable { Playback.toggle() }.padding(10.dp), tint = p.text)
        Icon(Ic.Next, "下一首", Modifier.size(46.dp).clip(Capsule).clickable { Playback.next() }.padding(11.dp), tint = p.text)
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
        Text(last, Modifier.statusBarsPadding().padding(16.dp).glass(backdrop, Capsule, p.bg.copy(alpha = .6f))
            .padding(horizontal = 20.dp, vertical = 12.dp), color = p.text, style = Type.Sub.copy(fontSize = 14.sp))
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
                Modifier.navigationBarsPadding().imePadding().padding(10.dp).fillMaxWidth()
                    .glass(backdrop, RoundedCornerShape(34.dp), p.bg.copy(alpha = if (p.dark) .62f else .7f), blurRadius = 16.dp)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(22.dp),
            ) {
                when (val sh = last) {
                    is Sheet.Quality -> QualitySheet(s, sh.song)
                    is Sheet.SongMenu -> SongMenuSheet(s, sh.song)
                    is Sheet.AddTo -> AddToSheet(s, sh.song)
                    is Sheet.NewPlaylist -> NewPlaylistSheet(s, sh.song)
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

/** 歌曲「…」菜单 */
@Composable
fun SongMenuSheet(s: AppState, song: Song) {
    val p = LocalPal.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        NetImage(song.cover(150), Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)), p.card)
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            SheetTitle(song.name)
            Text(song.singer, color = p.sub, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Spacer(Modifier.height(6.dp))
    MenuItem(Ic.Download, "下载") { s.sheet = Sheet.Quality(song) }
    MenuItem(Ic.AddList, "加入歌单") { s.sheet = if (s.loggedIn) Sheet.AddTo(song) else Sheet.Login }
}

@Composable
private fun MenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, onClick: () -> Unit) {
    val p = LocalPal.current
    Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.fill).clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = p.accent)
        Text(title, Modifier.padding(start = 14.dp), color = p.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 选择要加入的歌单（只列能加歌的，自己建的和「我喜欢」） */
@Composable
fun AddToSheet(s: AppState, song: Song) {
    val p = LocalPal.current
    SheetTitle("加入歌单")
    val lists = s.playlists.filter { it.dir != 0L }
    LazyColumn(Modifier.padding(top = 6.dp).heightIn(max = 420.dp)) {
        item {
            Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { s.sheet = Sheet.NewPlaylist(song) }
                .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                NewPlaylistArt(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)))
                Text("新建歌单", Modifier.padding(start = 14.dp), color = p.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        items(lists, key = { it.id }) { pl ->
            Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { s.addTo(pl, song) }
                .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                PlaylistCover(pl, Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)))
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Text(pl.name, color = p.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${pl.count} 首", color = p.sub, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun NewPlaylistSheet(s: AppState, song: Song?) {
    val p = LocalPal.current
    var name by remember { mutableStateOf("") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    SheetTitle("新建歌单")
    Text("会同步到你的 QQ 音乐", Modifier.padding(top = 4.dp), color = p.sub, fontSize = 13.sp)
    BasicTextField(name, { if (it.length <= 40) name = it }, Modifier.padding(top = 14.dp).fillMaxWidth().focusRequester(focus)
        .clip(RoundedCornerShape(14.dp)).background(p.fill).padding(horizontal = 14.dp, vertical = 14.dp),
        singleLine = true, textStyle = TextStyle(color = p.text, fontSize = 16.sp), cursorBrush = SolidColor(p.accent),
        decorationBox = { inner -> Box { if (name.isEmpty()) Text("歌单名称", color = p.sub, fontSize = 16.sp); inner() } })
    val ok = name.isNotBlank()
    Text("创建", Modifier.padding(top = 14.dp).fillMaxWidth().clip(Capsule).background(if (ok) p.accent else p.fill)
        .clickable(enabled = ok) { s.createPlaylist(name, song) }.padding(14.dp),
        color = if (ok) Color.White else p.sub, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

/** 「添加歌单」卡片：纯色底 + 细长十字 */
@Composable
fun NewPlaylistArt(modifier: Modifier) {
    val p = LocalPal.current
    Box(modifier.background(p.card).drawBehind {
        val len = size.minDimension * .34f
        val w = (size.minDimension * .022f).coerceAtLeast(1.5.dp.toPx())
        val c = center
        drawLine(p.sub, c.copy(y = c.y - len / 2), c.copy(y = c.y + len / 2), w, StrokeCap.Round)
        drawLine(p.sub, c.copy(x = c.x - len / 2), c.copy(x = c.x + len / 2), w, StrokeCap.Round)
    })
}

@Composable
fun AccountSheet(s: AppState) {
    val p = LocalPal.current
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) s.setAvatar(uri) }
    val choose = { pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(s, Modifier.size(60.dp).clip(Capsule).background(Brush.linearGradient(listOf(Color(0xFF8E9BB5), Color(0xFF5A6684))))
            .clickable { choose() }, 32.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            SheetTitle("已登录")
            Text("QQ ${s.uin}", color = p.sub, fontSize = 13.sp)
        }
    }
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("更换头像", Modifier.clip(Capsule).background(p.fill).clickable { choose() }.padding(horizontal = 16.dp, vertical = 9.dp),
            color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (s.customAvatar != null) Text("恢复 QQ 头像", Modifier.clip(Capsule).background(p.fill).clickable { s.clearAvatar() }
            .padding(horizontal = 16.dp, vertical = 9.dp), color = p.sub, fontSize = 14.sp)
    }
    if (s.avatar == null && s.customAvatar == null) Text("QQ 没有返回这个账号的头像（可能是 QQ 的隐私设置），可以从相册选一张。",
        Modifier.padding(top = 8.dp), color = p.sub, fontSize = 12.sp)
    Text("皮肤", Modifier.padding(top = 18.dp), color = p.sub, fontSize = 13.sp)
    Skin.entries.forEach { sk -> Choice(sk.label, "", sk == s.skin) { s.chooseSkin(sk) } }
    Text("下载的歌曲保存在 手机存储/Download/听屿", Modifier.padding(top = 14.dp), color = p.sub, fontSize = 13.sp)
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
