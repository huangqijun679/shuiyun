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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.asAndroidPath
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
            delay(100) // 100ms 一次，歌词换行更准时
        }
    }

    // 背景缓慢旋转漂移（只在播放时动），模糊只算一次，外层旋转只做合成
    val drift = rememberInfiniteTransition(label = "drift")
    val angle by drift.animateFloat(0f, 360f, infiniteRepeatable(tween(90_000, easing = LinearEasing)), label = "angle")
    val still = remember { mutableFloatStateOf(0f) }
    if (playing) still.floatValue = angle

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .graphicsLayer { translationY = dragY.coerceAtLeast(0f) }
            .clip(RoundedCornerShape(if (dragY > 0) 36.dp else 0.dp))
            .background(tone)
    ) {
        // 横屏时转动的背景要是个边长等于屏幕对角线的正方形，否则转到一半会露出四角
        val land = maxWidth > maxHeight
        val diag = kotlin.math.sqrt(maxWidth.value * maxWidth.value + maxHeight.value * maxHeight.value).dp
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            val layer = if (land) Modifier.align(Alignment.Center).requiredSize(diag).graphicsLayer { rotationZ = still.floatValue; scaleX = 1.3f; scaleY = 1.3f }
                else Modifier.fillMaxSize().graphicsLayer { rotationZ = still.floatValue; scaleX = 2.2f; scaleY = 2.2f }
            Box(layer) {
                val bg = Modifier.fillMaxSize().graphicsLayer { alpha = .85f }
                NetImage(song.cover(300), if (Build.VERSION.SDK_INT >= 31) bg.blur(90.dp) else bg, tone)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tone.copy(alpha = .25f), Color.Black.copy(alpha = .45f)))))
        }

        if (land) {
            Landscape(s, song, tone, playing, pos, dur) { Playback.player.seekTo(it); pos = it }
            return@BoxWithConstraints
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
                        if (v == 1) Lyrics(pos, { Playback.player.seekTo(it); pos = it }) else Comments(song, tone)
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
                    val linked = singerLinks(s, song)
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

/** 歌手名可点：多位歌手（A / B）各自是一个链接，点哪个搜哪个；去掉系统默认的紫色下划线，按下时变亮 */
private fun singerLinks(s: AppState, song: Song): AnnotatedString {
    val singers = song.singer.split(" / ").map { it.trim() }.filter { it.isNotEmpty() }
    val linkStyle = androidx.compose.ui.text.TextLinkStyles(
        style = androidx.compose.ui.text.SpanStyle(color = White.copy(alpha = .62f), textDecoration = androidx.compose.ui.text.style.TextDecoration.None),
        pressedStyle = androidx.compose.ui.text.SpanStyle(color = White),
    )
    return androidx.compose.ui.text.buildAnnotatedString {
        singers.forEachIndexed { i, name ->
            if (i > 0) append(" / ")
            withLink(androidx.compose.ui.text.LinkAnnotation.Clickable(name, linkStyle) { s.searchSinger(name) }) { append(name) }
        }
    }
}

/** 横屏沉浸式：藏掉系统栏，不放封面，歌词居中；控件全是贴着屏幕边缘的线条（见 EdgeControls）。 */
@Composable
private fun Landscape(s: AppState, song: Song, tone: Color, playing: Boolean, pos: Long, dur: Long, seek: (Long) -> Unit) {
    val host = LocalView.current
    DisposableEffect(Unit) {
        host.keepScreenOn = true // 横屏看歌词时不息屏
        val c = (host.context as? android.app.Activity)?.window?.let { WindowCompat.getInsetsController(it, host) }
        c?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { c?.show(WindowInsetsCompat.Type.systemBars()); host.keepScreenOn = false }
    }
    var dragging by remember { mutableStateOf<Float?>(null) }
    Box(Modifier.fillMaxSize()) {
        // 最底层：边缘线条控件（只接管靠近屏幕边缘的触摸，中间的触摸交给歌词）
        EdgeControls(pos, dur, null, playing, { dragging = it }, seek) // 横屏不提示高潮
        BoxWithConstraints(Modifier.fillMaxSize().displayCutoutPadding().padding(horizontal = 96.dp, vertical = 34.dp)) {
            WaveLyrics(pos, seek, 26.sp)
        }
        dragging?.let { f ->
            Text("${fmt((f * dur).toLong())} / ${fmt(dur)}", Modifier.align(Alignment.CenterEnd).padding(end = 34.dp)
                .clip(Capsule).background(Color.Black.copy(alpha = .28f)).padding(horizontal = 12.dp, vertical = 4.dp),
                color = White, style = Type.Caption.copy(fontWeight = FontWeight.Medium))
        }
    }
}

/** 沿屏幕边缘的圆角矩形，从上边中点出发顺时针一圈：前半圈（右半屏）是进度条，后半圈（左半屏）分三段按钮。 */
private class Edge(w: Float, h: Float, inset: Float, r: Float, gap: Float) {
    val path = androidx.compose.ui.graphics.Path().apply {
        val l = inset; val t = inset; val rt = w - inset; val b = h - inset
        moveTo(w / 2, t)
        lineTo(rt - r, t); arcTo(androidx.compose.ui.geometry.Rect(rt - 2 * r, t, rt, t + 2 * r), -90f, 90f, false)
        lineTo(rt, b - r); arcTo(androidx.compose.ui.geometry.Rect(rt - 2 * r, b - 2 * r, rt, b), 0f, 90f, false)
        lineTo(l + r, b); arcTo(androidx.compose.ui.geometry.Rect(l, b - 2 * r, l + 2 * r, b), 90f, 90f, false)
        lineTo(l, t + r); arcTo(androidx.compose.ui.geometry.Rect(l, t, l + 2 * r, t + 2 * r), 180f, 90f, false)
        lineTo(w / 2, t)
    }
    val pm = androidx.compose.ui.graphics.PathMeasure().apply { setPath(path, false) }
    val len = pm.length
    private val quarterArc = (Math.PI * r / 4).toFloat()
    /** 下边中点（右半圈的终点） */
    val half = 2 * (w - inset - r - w / 2) + (h - 2 * inset - 2 * r) + 2 * quarterArc * 2
    /** 左下、左上圆角的中点：左半圈在这两处切成 下一首 | 暂停 | 上一首 */
    private val d1 = half + (w / 2 - inset - r) + quarterArc
    private val d2 = d1 + quarterArc + (h - 2 * inset - 2 * r) + quarterArc
    val g = gap / 2
    val progress = (g)..(half - g)
    /** 0 = 下一首（左下），1 = 播放/暂停（左边），2 = 上一首（左上） */
    val buttons = listOf((half + g)..(d1 - g), (d1 + g)..(d2 - g), (d2 + g)..(len - g))
    fun at(frac: Float) = progress.start + frac * (progress.endInclusive - progress.start)
    fun segment(a: Float, b: Float) = androidx.compose.ui.graphics.Path().also { if (b > a) pm.getSegment(a, b, it, true) }
    /** 离触点最近的路径位置（弧长）和距离 */
    fun nearest(p: Offset): Pair<Float, Float> {
        var best = 0f; var bd = Float.MAX_VALUE
        for (k in 0..720) {
            val d = len * k / 720
            val dd = (pm.getPosition(d) - p).getDistance()
            if (dd < bd) { bd = dd; best = d }
        }
        return best to bd
    }
}

/**
 * 横屏的边缘线条控件。右半屏：从上边中点顺时针到下边中点是进度条，可以沿边拖，高潮起点有白色小点（点它跳高潮）。
 * 左半屏：左上一段是上一首、左边一段是播放/暂停、左下一段是下一首，段与段之间留缝，线条向外散一圈光晕。
 */
@Composable
private fun EdgeControls(pos: Long, dur: Long, climax: LongRange?, playing: Boolean, onDrag: (Float?) -> Unit, seek: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    var pressed by remember { mutableIntStateOf(-1) }
    val stroke by animateFloatAsState(if (dragging != null) 7f else 3.5f, spring(.6f, 500f), label = "edge")
    val glow = List(3) { i -> animateFloatAsState(if (pressed == i) 1f else if (i == 1 && playing) .7f else .5f, tween(180), label = "glow$i").value }
    val frac = dragging ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val hi = climax?.takeIf { dur > 0 && it.first < dur }
    val hiStart = hi?.let { it.first.toFloat() / dur }
    val hiEnd = hi?.let { (it.last.toFloat() / dur).coerceAtMost(1f) }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        val e = remember(w, h) { with(density) { Edge(w, h, 9.dp.toPx(), 30.dp.toPx(), 22.dp.toPx()) } }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(dur, hi, e) {
                    val band = 40.dp.toPx(); val snap = 24.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val (d0, dist) = e.nearest(down.position)
                        if (dist > band) return@awaitEachGesture
                        down.consume()
                        if (d0 <= e.half) {
                            // 进度条：拖到左半屏时卡在两端，不会绕圈
                            fun toFrac(d: Float): Float = when {
                                d > e.half -> if (d > e.half + (e.len - e.half) / 2) 0f else 1f
                                else -> ((d - e.progress.start) / (e.progress.endInclusive - e.progress.start)).coerceIn(0f, 1f)
                            }
                            if (dur <= 0) return@awaitEachGesture
                            var f = toFrac(d0); var moved = false
                            dragging = f; onDrag(f)
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                                f = toFrac(e.nearest(c.position).first)
                                dragging = f; onDrag(f); c.consume()
                            }
                            val dot = hiStart?.let { e.pm.getPosition(e.at(it)) }
                            if (!moved && dot != null && (down.position - dot).getDistance() <= snap) seek(hi!!.first)
                            else seek((f * dur).toLong())
                            dragging = null; onDrag(null)
                        } else {
                            // 按钮：按下变亮，手指还在边带里松开才算点击
                            val i = e.buttons.indexOfFirst { d0 >= it.start - e.g && d0 <= it.endInclusive + e.g }.coerceAtLeast(0)
                            pressed = i
                            var inside = true
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                inside = e.nearest(c.position).second <= band * 1.5f
                                c.consume()
                            }
                            pressed = -1
                            if (inside) when (i) { 0 -> Playback.next(); 1 -> Playback.toggle(); else -> Playback.prev() }
                        }
                    }
                }
                .drawBehind {
                    // 左半边压一层很淡的暗色，让白色光晕在浅色封面背景上也看得见
                    drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = .28f), .4f to Color.Transparent))
                    val cap = androidx.compose.ui.graphics.StrokeCap.Round
                    val st = androidx.compose.ui.graphics.drawscope.Stroke(stroke.dp.toPx(), cap = cap)
                    // 右半：进度条
                    drawPath(e.segment(e.progress.start, e.progress.endInclusive), White.copy(alpha = .18f), style = st)
                    if (hiStart != null && hiEnd != null) drawPath(e.segment(e.at(hiStart), e.at(hiEnd)), White.copy(alpha = .2f), style = st)
                    drawPath(e.segment(e.progress.start, e.at(frac)), White.copy(alpha = if (dragging != null) 1f else .85f), style = st)
                    if (hiStart != null) {
                        val c = e.pm.getPosition(e.at(hiStart))
                        drawCircle(White.copy(alpha = .25f), radius = 8.dp.toPx(), center = c)
                        drawCircle(White, radius = 4.5.dp.toPx(), center = c)
                    }
                    // 左半：三段按钮线条 + 外散光晕（模糊画笔叠在实线下面）
                    drawIntoCanvas { canvas ->
                        e.buttons.forEachIndexed { i, r ->
                            val seg = e.segment(r.start, r.endInclusive)
                            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                                style = android.graphics.Paint.Style.STROKE
                                strokeCap = android.graphics.Paint.Cap.ROUND
                                strokeWidth = (8 + 8 * glow[i]).dp.toPx()
                                color = android.graphics.Color.argb((235 * glow[i]).toInt().coerceAtMost(255), 255, 255, 255)
                                maskFilter = android.graphics.BlurMaskFilter((14 + 12 * glow[i]).dp.toPx(), android.graphics.BlurMaskFilter.Blur.NORMAL)
                            }
                            canvas.nativeCanvas.drawPath(seg.asAndroidPath(), paint)
                        }
                    }
                    e.buttons.forEachIndexed { i, r ->
                        drawPath(e.segment(r.start, r.endInclusive), White.copy(alpha = .55f + .45f * glow[i]),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(3.5.dp.toPx(), cap = cap))
                    }
                }
        )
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
private fun Lyrics(pos: Long, seek: (Long) -> Unit, top: Dp = 140.dp, bottom: Dp = 260.dp, size: TextUnit = 28.sp, centered: Boolean = false) {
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
    val third = with(LocalDensity.current) { top.roundToPx() }
    val half = with(LocalDensity.current) { (size * 1.25f).toPx().toInt() + 20.dp.roundToPx() }
    LaunchedEffect(cur) {
        if (cur >= 0 && System.currentTimeMillis() - lastDrag > 2500) {
            // 居中模式：上下各留半屏留白，再把当前行往上推半行高，让它正好落在中线上
            if (centered) state.animateScrollToItem(cur, (state.layoutInfo.visibleItemsInfo.find { it.index == cur }?.size ?: half) / 2)
            else state.animateScrollToItem(cur, -third)
        }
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
        contentPadding = PaddingValues(top = top, bottom = bottom),
    ) {
        itemsIndexed(lines) { i, line ->
            val d = kotlin.math.abs(i - cur)
            val alpha by animateFloatAsState(when (d) { 0 -> 1f; 1 -> .45f; else -> .25f }, tween(420), label = "a")
            val scale by animateFloatAsState(if (d == 0) 1f else .94f, spring(.7f, 300f), label = "s")
            Text(
                line.text,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { seek(line.ms) }
                    .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(if (centered) .5f else 0f, .5f) }
                    .then(if (Build.VERSION.SDK_INT >= 31 && d >= 2 && !dragged) Modifier.blur(1.5.dp) else Modifier)
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                color = White, fontSize = size, fontWeight = FontWeight.Bold, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null, lineHeight = size * 1.25f, letterSpacing = (-0.4).sp,
            )
        }
    }
}

/**
 * 横屏歌词：每一行各自用弹簧动画移动，从上往下依次晚 50ms 起步（越往下间隔越短），整屏像波浪一样滚过去；
 * 当前行在正中，离它越远越暗、越模糊。手指拖动时暂停跟随并去掉模糊，松手 2.5 秒后弹回。
 * 思路参考 AMLL（applemusic-like-lyrics）的歌词排版，代码是自己写的。
 */
@Composable
private fun WaveLyrics(pos: Long, seek: (Long) -> Unit, size: TextUnit) {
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
        (lo - 1).coerceAtLeast(0)
    }
    val ys = remember(lines) { List(lines.size) { androidx.compose.animation.core.Animatable(0f) } }
    val heights = remember(lines) { IntArray(lines.size) }
    var viewH by remember(lines) { mutableIntStateOf(0) }
    var measured by remember(lines) { mutableIntStateOf(0) } // 行高变了就 +1，触发重新排位
    val user = remember { androidx.compose.animation.core.Animatable(0f) }
    var touching by remember { mutableStateOf(false) }
    var lastTouch by remember { mutableLongStateOf(0L) }
    var prevCur by remember(lines) { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(cur, measured, viewH) {
        if (viewH == 0) return@LaunchedEffect
        // 目标位置：当前行的中线对齐歌词区的中线
        val tops = IntArray(lines.size); var acc = 0
        for (i in lines.indices) { tops[i] = acc; acc += heights[i] }
        val base = viewH / 2f - tops[cur] - heights[cur] / 2f
        val first = prevCur < 0
        val jump = !first && kotlin.math.abs(cur - prevCur) > 2 // 拖了进度：不做波浪，整体慢一点滑过去
        prevCur = cur
        var delayMs = 0f; var step = 50f
        for (i in lines.indices) {
            val target = base + tops[i]
            val a = ys[i]
            val near = (target + heights[i] > -viewH * .5f && target < viewH * 1.5f) ||
                (a.value + heights[i] > -viewH * .5f && a.value < viewH * 1.5f)
            if (first || !near) { launch { a.snapTo(target) }; continue }
            val d = delayMs.toLong()
            launch {
                if (!jump && d > 0) delay(d)
                a.animateTo(target, if (jump) spring(.85f, 90f) else spring(.8f, 170f))
            }
            if (!jump) { delayMs += step; if (i >= cur) step /= 1.05f }
        }
    }
    // 松手 2.5 秒后弹回跟随位置
    LaunchedEffect(touching, lastTouch) {
        if (touching || user.value == 0f) return@LaunchedEffect
        delay(2500)
        user.animateTo(0f, spring(.85f, 120f))
    }

    androidx.compose.ui.layout.Layout(
        content = {
            lines.forEachIndexed { i, line ->
                val d = kotlin.math.abs(i - cur)
                val alpha by animateFloatAsState(when (d) { 0 -> 1f; 1 -> .42f; 2 -> .3f; else -> .2f }, tween(500), label = "wa")
                val scale by animateFloatAsState(if (d == 0) 1f else .93f, spring(.8f, 120f), label = "ws")
                val blur = if (touching || d == 0) 0f else (d * 0.9f).coerceAtMost(4f)
                Text(
                    line.text,
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { seek(line.ms) }
                        .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(.5f, .5f) }
                        .then(if (Build.VERSION.SDK_INT >= 31 && blur > 0f) Modifier.blur(blur.dp) else Modifier)
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    color = White, fontSize = size, fontWeight = FontWeight.Bold, lineHeight = size * 1.25f,
                    letterSpacing = (-0.4).sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        },
        modifier = Modifier.fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Transparent, .16f to Color.Black, .84f to Color.Black, 1f to Color.Transparent),
                    blendMode = BlendMode.DstIn)
            }
            .pointerInput(lines) {
                detectVerticalDragGestures(
                    onDragStart = { touching = true },
                    onDragEnd = { touching = false; lastTouch = System.currentTimeMillis() },
                    onDragCancel = { touching = false; lastTouch = System.currentTimeMillis() },
                ) { c, d -> c.consume(); scope.launch { user.snapTo(user.value + d) } }
            },
    ) { ms, c ->
        val ps = ms.map { it.measure(c.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)) }
        var changed = c.maxHeight != viewH
        ps.forEachIndexed { i, p -> if (heights[i] != p.height) { heights[i] = p.height; changed = true } }
        if (changed) { viewH = c.maxHeight; measured++ }
        layout(c.maxWidth, c.maxHeight) {
            val off = user.value
            ps.forEachIndexed { i, p ->
                val y = ys[i].value + off
                if (y + p.height > 0 && y < c.maxHeight) p.placeRelative(0, y.toInt())
            }
        }
    }
}

