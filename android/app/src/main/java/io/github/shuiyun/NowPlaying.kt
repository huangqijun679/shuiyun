package io.github.shuiyun

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.text.withLink
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import kotlinx.coroutines.delay

private val White = Color.White

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** 全屏播放页：封面主色 + 大幅模糊封面缓慢漂移做背景；纯图标按钮；点封面看歌词，下拉关闭。 */
@Composable
fun NowPlaying(s: AppState, backdrop: LayerBackdrop) {
    val song = Playback.current ?: return
    // 0 = 封面，1 = 歌词，2 = 评论
    var view by remember { mutableIntStateOf(0) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val playing = Playback.playing
    val tone = rememberTone(song.cover(500), Color(0xFF1C2E6B))

    LaunchedEffect(song, playing) {
        while (true) {
            pos = Playback.player.currentPosition
            dur = Playback.player.duration.takeIf { it > 0 } ?: (song.interval * 1000L)
            if (!playing) break
            delay(250)
        }
    }

    // 背景缓慢旋转漂移（只在播放时动），模糊只算一次，外层旋转只做合成
    val drift = rememberInfiniteTransition(label = "drift")
    val angle by drift.animateFloat(0f, 360f, infiniteRepeatable(tween(90_000, easing = LinearEasing)), label = "angle")
    val still = remember { mutableFloatStateOf(0f) }
    if (playing) still.floatValue = angle

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { translationY = dragY.coerceAtLeast(0f) }
            .clip(RoundedCornerShape(if (dragY > 0) 36.dp else 0.dp))
            .background(tone)
    ) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = still.floatValue; scaleX = 2.2f; scaleY = 2.2f }) {
                val bg = Modifier.fillMaxSize().graphicsLayer { alpha = .85f }
                NetImage(song.cover(300), if (Build.VERSION.SDK_INT >= 31) bg.blur(90.dp) else bg, tone)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tone.copy(alpha = .25f), Color.Black.copy(alpha = .45f)))))
        }

        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 28.dp)) {
            Box(
                Modifier.fillMaxWidth().height(34.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = { if (dragY > 220f) s.showNow = false; dragY = 0f },
                            onDragCancel = { dragY = 0f },
                        ) { _, d -> dragY += d }
                    }
                    .clickable(remember { MutableInteractionSource() }, null) { s.showNow = false },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(38.dp, 5.dp).clip(Capsule).background(White.copy(alpha = .4f))) }

            AnimatedContent(view, Modifier.weight(1f), label = "mode",
                transitionSpec = { fadeIn(tween(320)) togetherWith fadeOut(tween(200)) }) { v ->
                if (v != 0) Column(Modifier.fillMaxSize()) {
                    // 歌词/评论模式：顶部小封面 + 歌名，点一下回到封面
                    Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .clickable { view = 0 }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        NetImage(song.cover(150), Modifier.size(56.dp).shadow(10.dp, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp)), tone)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(song.name, color = White, style = Type.Headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.singer, color = White.copy(alpha = .6f), style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        if (v == 1) Lyrics(pos) { Playback.player.seekTo(it); pos = it } else Comments(song, tone)
                    }
                }
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val scale by animateFloatAsState(if (playing) 1f else .8f, spring(.62f, 180f), label = "cover")
                    NetImage(
                        song.cover(500),
                        Modifier.fillMaxWidth().aspectRatio(1f)
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .shadow(if (playing) 40.dp else 16.dp, RoundedCornerShape(12.dp), ambientColor = Color.Black, spotColor = Color.Black)
                            .clip(RoundedCornerShape(12.dp))
                            .pointerInput(song) {
                                var dx = 0f
                                detectHorizontalDragGestures(onDragEnd = {
                                    if (dx < -120) Playback.next() else if (dx > 120) Playback.prev(); dx = 0f
                                }) { _, d -> dx += d }
                            }
                            .pointerInput(song) { detectTapGestures { view = 1 } },
                        tone,
                    )
                }
            }

            Spacer(Modifier.height(22.dp))
            if (view == 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(song.name, color = White, style = Type.Title.copy(fontSize = 21.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // 歌手名可点：多位歌手（A / B）各自是一个链接，点哪个搜哪个
                    val singers = song.singer.split(" / ").map { it.trim() }.filter { it.isNotEmpty() }
                    // 去掉系统默认的链接样式（紫色下划线），按下时变亮
                    val linkStyle = androidx.compose.ui.text.TextLinkStyles(
                        style = androidx.compose.ui.text.SpanStyle(color = White.copy(alpha = .62f), textDecoration = androidx.compose.ui.text.style.TextDecoration.None),
                        pressedStyle = androidx.compose.ui.text.SpanStyle(color = White),
                    )
                    val linked = androidx.compose.ui.text.buildAnnotatedString {
                        singers.forEachIndexed { i, name ->
                            if (i > 0) append(" / ")
                            withLink(androidx.compose.ui.text.LinkAnnotation.Clickable(name, linkStyle) { s.searchSinger(name) }) { append(name) }
                        }
                    }
                    Text(linked, Modifier.padding(top = 2.dp), color = White.copy(alpha = .62f), style = Type.Body.copy(fontSize = 18.sp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(34.dp).clip(Capsule).background(White.copy(alpha = .16f)).clickable { s.sheet = Sheet.SongMenu(song) },
                    contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Icon(Ic.More, "下载", Modifier.size(20.dp), tint = White)
                    if (Offline.has(song)) DoneBadge(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp), 14.dp)
                }
            }

            Spacer(Modifier.height(18.dp))
            Progress(pos, dur, song.climax) { Playback.player.seekTo(it); pos = it }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(fmt(pos), color = White.copy(alpha = .5f), style = Type.Caption.copy(fontWeight = FontWeight.Medium))
                Spacer(Modifier.weight(1f))
                Text("-" + fmt(dur - pos), color = White.copy(alpha = .5f), style = Type.Caption.copy(fontWeight = FontWeight.Medium))
            }

            Row(Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                Glyph(Ic.Prev, 44.dp, 72.dp) { Playback.prev() }
                Glyph(if (playing) Ic.Pause else Ic.Play, 60.dp, 92.dp) { Playback.toggle() }
                Glyph(Ic.Next, 44.dp, 72.dp) { Playback.next() }
            }

            Box(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Row(Modifier.align(Alignment.CenterStart), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Glyph(Ic.Comment, 24.dp, 44.dp, if (view == 2) White else White.copy(alpha = .6f),
                        if (view == 2) White.copy(alpha = .18f) else Color.Transparent) { view = if (view == 2) 0 else 2 }
                }
                Text("${Playback.index + 1} / ${Playback.queue.size}", Modifier.align(Alignment.Center),
                    color = White.copy(alpha = .45f), style = Type.Caption.copy(fontWeight = FontWeight.Medium))
                val modeIcon = when (Playback.mode) {
                    Playback.Mode.Loop -> Ic.Repeat
                    Playback.Mode.One -> Ic.RepeatOne
                    Playback.Mode.Shuffle -> Ic.Shuffle
                }
                Box(Modifier.align(Alignment.CenterEnd)) {
                    Glyph(modeIcon, 24.dp, 44.dp, White.copy(alpha = .6f)) { Playback.cycleMode() }
                }
            }
        }
    }
}

/** 纯图标按钮（Apple Music 的播放控件）：按下时出现一圈淡白底并缩小 */
@Composable
private fun Glyph(icon: androidx.compose.ui.graphics.vector.ImageVector, iconSize: androidx.compose.ui.unit.Dp, touch: androidx.compose.ui.unit.Dp,
                  tint: Color = White, base: Color = Color.Transparent, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val k by animateFloatAsState(if (pressed) .86f else 1f, spring(.5f, 700f), label = "g")
    val bgA by animateFloatAsState(if (pressed) .16f else 0f, tween(120), label = "gb")
    Box(Modifier.size(touch).graphicsLayer { scaleX = k; scaleY = k }.clip(Capsule)
        .background(base).background(White.copy(alpha = bgA)).clickable(src, null, onClick = onClick),
        contentAlignment = Alignment.Center) {
        androidx.compose.material3.Icon(icon, null, Modifier.size(iconSize), tint = tint)
    }
}

/** 细进度条：平时 4dp，拖动时变粗并跟手。 */
@Composable
private fun Progress(pos: Long, dur: Long, climax: LongRange?, seek: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val h by animateFloatAsState(if (dragging != null) 11f else 4f, spring(.6f, 500f), label = "bar")
    val frac = dragging ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    // 高潮片段（QQ 的试听段）：进度条上提亮这一段，起点画一个小点；点到小点附近直接跳到高潮开头
    val hi = climax?.takeIf { dur > 0 && it.first < dur }
    val hiStart = hi?.let { it.first.toFloat() / dur }
    val hiEnd = hi?.let { (it.last.toFloat() / dur).coerceAtMost(1f) }
    val snap = with(LocalDensity.current) { 22.dp.toPx() }
    Box(
        Modifier.fillMaxWidth().height(24.dp)
            .pointerInput(dur, hi) {
                detectTapGestures { o ->
                    val dotX = hiStart?.let { it * size.width }
                    if (dotX != null && kotlin.math.abs(o.x - dotX) <= snap) seek(hi!!.first)
                    else seek((o.x / size.width * dur).toLong())
                }
            }
            .pointerInput(dur) {
                detectHorizontalDragGestures(
                    onDragStart = { o: Offset -> dragging = (o.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { dragging?.let { seek((it * dur).toLong()) }; dragging = null },
                    onDragCancel = { dragging = null },
                ) { change, _ -> dragging = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(h.dp).clip(Capsule).background(White.copy(alpha = .22f))) {
            if (hiStart != null && hiEnd != null) Box(Modifier.fillMaxHeight().fillMaxWidth(hiEnd).padding(start = 0.dp)
                .drawBehind { drawRect(White.copy(alpha = .22f), topLeft = androidx.compose.ui.geometry.Offset(size.width * hiStart / hiEnd, 0f)) })
            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(White.copy(alpha = if (dragging != null) 1f else .82f)))
        }
        if (hiStart != null) Box(Modifier.fillMaxWidth().height(24.dp).drawBehind {
            val c = androidx.compose.ui.geometry.Offset(size.width * hiStart, size.height / 2)
            drawCircle(White.copy(alpha = .25f), radius = 8.dp.toPx(), center = c)
            drawCircle(White, radius = 4.5.dp.toPx(), center = c)
        })
    }
}

/** 滚动歌词：当前行放大、变亮，上下渐隐；手指拖动时暂停自动滚动；点一行跳过去。 */
@Composable
private fun Lyrics(pos: Long, seek: (Long) -> Unit) {
    val lines = Playback.lyrics
    if (lines.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("暂无歌词", color = White.copy(alpha = .5f), fontSize = 18.sp)
        }
        return
    }
    val cur = remember(pos, lines) {
        var lo = 0; var hi = lines.size
        while (lo < hi) { val m = (lo + hi) / 2; if (lines[m].ms <= pos) lo = m + 1 else hi = m }
        lo - 1
    }
    val state = rememberLazyListState()
    val dragged by state.interactionSource.collectIsDraggedAsState()
    var lastDrag by remember { mutableLongStateOf(0L) }
    if (dragged) lastDrag = System.currentTimeMillis()
    val third = with(LocalDensity.current) { 140.dp.roundToPx() }
    LaunchedEffect(cur) {
        if (cur >= 0 && System.currentTimeMillis() - lastDrag > 2500) state.animateScrollToItem(cur, -third)
    }
    LazyColumn(
        Modifier.fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Transparent, .12f to Color.Black, .82f to Color.Black, 1f to Color.Transparent),
                    blendMode = BlendMode.DstIn)
            },
        state = state,
        contentPadding = PaddingValues(top = 140.dp, bottom = 260.dp),
    ) {
        itemsIndexed(lines) { i, line ->
            val d = kotlin.math.abs(i - cur)
            val alpha by animateFloatAsState(when (d) { 0 -> 1f; 1 -> .45f; else -> .25f }, tween(420), label = "a")
            val scale by animateFloatAsState(if (d == 0) 1f else .94f, spring(.7f, 300f), label = "s")
            Text(
                line.text,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { seek(line.ms) }
                    .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) }
                    .then(if (Build.VERSION.SDK_INT >= 31 && d >= 2 && !dragged) Modifier.blur(1.5.dp) else Modifier)
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                color = White, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 35.sp, letterSpacing = (-0.4).sp,
            )
        }
    }
}
