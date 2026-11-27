package io.github.shuiyun

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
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
private val GlassTint = Color(0x14FFFFFF)

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** 全屏播放页：模糊封面做背景，按钮和进度都是液态玻璃。下拉关闭。 */
@Composable
fun NowPlaying(s: AppState, backdrop: LayerBackdrop) {
    val song = Playback.current ?: return
    var lyricsMode by remember { mutableStateOf(false) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val playing = Playback.playing

    // 只在播放页可见、正在播放时每 250ms 读一次进度；暂停时不轮询
    LaunchedEffect(song, playing) {
        while (true) {
            pos = Playback.player.currentPosition
            dur = Playback.player.duration.takeIf { it > 0 } ?: (song.interval * 1000L)
            if (!playing) break
            delay(250)
        }
    }

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { translationY = dragY.coerceAtLeast(0f) }
            .clip(RoundedCornerShape(if (dragY > 0) 36.dp else 0.dp))
            .background(Color.Black)
    ) {
        // 背景：被玻璃折射的那一层
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) {
            val bg = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.6f; scaleY = 1.6f; alpha = .9f }
            NetImage(song.cover(300), if (Build.VERSION.SDK_INT >= 31) bg.blur(70.dp) else bg)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x33000000), Color(0x99000000)))))
        }

        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 26.dp)) {
            // 抓手：点击或下拉关闭
            Box(
                Modifier.fillMaxWidth().height(36.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = { if (dragY > 220f) s.showNow = false; dragY = 0f },
                            onDragCancel = { dragY = 0f },
                        ) { _, d -> dragY += d }
                    }
                    .clickable(remember { MutableInteractionSource() }, null) { s.showNow = false },
                contentAlignment = Alignment.Center,
            ) { Box(Modifier.size(42.dp, 5.dp).clip(Capsule).background(White.copy(alpha = .45f))) }

            AnimatedContent(lyricsMode, Modifier.weight(1f), label = "mode",
                transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }) { lyr ->
                if (lyr) Lyrics(pos) { Playback.player.seekTo(it); pos = it }
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val scale by animateFloatAsState(if (playing) 1f else .82f, spring(.6f, 200f), label = "cover")
                    NetImage(
                        song.cover(500),
                        Modifier.fillMaxWidth().aspectRatio(1f)
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .shadow(30.dp, RoundedCornerShape(14.dp))
                            .clip(RoundedCornerShape(14.dp))
                            .pointerInput(song) {
                                // 左右滑封面切歌
                                var dx = 0f
                                detectHorizontalDragGestures(onDragEnd = {
                                    if (dx < -120) Playback.next() else if (dx > 120) Playback.prev(); dx = 0f
                                }) { _, d -> dx += d }
                            },
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(song.name, color = White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.singer, color = White.copy(alpha = .65f), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    GlassButton(Ic.Download, backdrop, 44.dp, 22.dp, GlassTint, White) { s.sheet = Sheet.Quality(song) }
                    if (Offline.has(song)) DoneBadge(Modifier.align(Alignment.BottomEnd), 15.dp)
                }
            }

            Spacer(Modifier.height(14.dp))
            Progress(pos, dur, backdrop) { Playback.player.seekTo(it); pos = it }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(fmt(pos), color = White.copy(alpha = .55f), fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Text("-" + fmt(dur - pos), color = White.copy(alpha = .55f), fontSize = 12.sp)
            }

            Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                GlassButton(Ic.Prev, backdrop, 64.dp, 32.dp, GlassTint, White) { Playback.prev() }
                GlassButton(if (playing) Ic.Pause else Ic.Play, backdrop, 86.dp, 42.dp, GlassTint, White) { Playback.toggle() }
                GlassButton(Ic.Next, backdrop, 64.dp, 32.dp, GlassTint, White) { Playback.next() }
            }

            // 歌词 | 第几首/共几首（居中）| 播放顺序；收起播放页用顶部把手或下滑
            Box(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                Box(Modifier.align(Alignment.CenterStart)) {
                    GlassButton(Ic.Lyrics, backdrop, 44.dp, 22.dp, if (lyricsMode) Color(0x40FFFFFF) else GlassTint, White) { lyricsMode = !lyricsMode }
                }
                Text("${Playback.index + 1} / ${Playback.queue.size}", Modifier.align(Alignment.Center),
                    color = White.copy(alpha = .5f), fontSize = 13.sp)
                val modeIcon = when (Playback.mode) {
                    Playback.Mode.Loop -> Ic.Repeat
                    Playback.Mode.One -> Ic.RepeatOne
                    Playback.Mode.Shuffle -> Ic.Shuffle
                }
                Box(Modifier.align(Alignment.CenterEnd)) {
                    GlassButton(modeIcon, backdrop, 44.dp, 22.dp, GlassTint, White) { Playback.cycleMode() }
                }
            }
        }
    }
}

/** 玻璃进度条：拖动时变粗。 */
@Composable
private fun Progress(pos: Long, dur: Long, backdrop: LayerBackdrop, seek: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val h by animateFloatAsState(if (dragging != null) 14f else 7f, spring(.6f, 500f), label = "bar")
    val frac = dragging ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    Box(
        Modifier.fillMaxWidth().height(28.dp)
            .pointerInput(dur) {
                detectTapGestures { o -> seek((o.x / size.width * dur).toLong()) }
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
        Box(Modifier.fillMaxWidth().height(h.dp).glass(backdrop, Capsule, GlassTint, refraction = 4.dp, amount = 8.dp)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).clip(Capsule).background(White.copy(alpha = .88f)))
        }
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
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                color = White, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 34.sp,
            )
        }
    }
}
