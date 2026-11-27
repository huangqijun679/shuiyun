package io.github.shuiyun

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray

/**
 * 播放队列。ExoPlayer 里只放当前这一首：QQ 的播放地址带时效签名，切歌时才向 Rust 核心要地址。
 * UI 与 PlayerService 共用这个单例（同一进程）。
 */
object Playback {
    lateinit var player: ExoPlayer
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loadJob: Job? = null

    var queue by mutableStateOf<List<Song>>(emptyList())
        private set
    var index by mutableIntStateOf(-1)
        private set
    var playing by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(false)
        private set
    var lyrics by mutableStateOf<List<LyricLine>>(emptyList())
        private set
    var message: (String) -> Unit = {}

    val current: Song? get() = queue.getOrNull(index)

    enum class Mode(val label: String) { Loop("列表循环"), One("单曲循环"), Shuffle("随机播放") }
    var mode by mutableStateOf(Mode.Loop)
        private set
    /** 播放顺序：列表循环时就是 0..n-1，随机时是打乱后的排列（当前这首排第一），上一首/下一首沿着它走 */
    private var order: List<Int> = emptyList()
    private lateinit var prefs: android.content.SharedPreferences

    fun init(ctx: Context) {
        if (::player.isInitialized) return
        Offline.init(ctx)
        Recent.init(ctx)
        prefs = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        mode = runCatching { Mode.valueOf(prefs.getString("mode", "Loop")!!) }.getOrDefault(Mode.Loop)
        scope.launch { Offline.prune() }
        player = ExoPlayer.Builder(ctx.applicationContext)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED) {
                    if (mode == Mode.One) { player.seekTo(0); player.play() } else next()
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                message("播放出错：${error.errorCodeName}")
            }
        })
    }

    /** 列表循环 → 单曲循环 → 随机播放 */
    fun cycleMode() {
        mode = Mode.entries[(mode.ordinal + 1) % Mode.entries.size]
        prefs.edit().putString("mode", mode.name).apply()
        reorder()
        message(mode.label)
    }

    private fun reorder() {
        order = if (mode == Mode.Shuffle) {
            val rest = queue.indices.filter { it != index }.shuffled()
            if (index in queue.indices) listOf(index) + rest else rest
        } else queue.indices.toList()
    }

    /** 顺序表里 i 之后（d=1）或之前（d=-1）的那一首 */
    private fun neighbor(i: Int, d: Int): Int {
        if (order.size != queue.size) reorder()
        val pos = order.indexOf(i).takeIf { it >= 0 } ?: return (i + d + queue.size) % queue.size
        return order[(pos + d + order.size) % order.size]
    }

    fun playList(list: List<Song>, start: Int) {
        queue = list
        index = start
        reorder()
        playAt(start)
    }

    fun toggle() {
        if (current == null) return
        if (player.isPlaying) player.pause() else player.play()
    }

    /** 手动下一首：单曲循环模式下也照常切到下一首（和 Apple Music 一样） */
    fun next() { if (queue.isNotEmpty()) playAt(neighbor(index, 1)) }

    fun prev() {
        if (player.currentPosition > 3000) player.seekTo(0) else if (queue.isNotEmpty()) playAt(neighbor(index, -1))
    }

    fun playAt(i: Int, skipped: Int = 0) {
        val song = queue.getOrNull(i) ?: return
        index = i
        lyrics = emptyList()
        loadJob?.cancel()
        player.stop()
        buffering = true
        loadJob = scope.launch {
            // 已下载的歌直接放本地文件：不走网络，没网也能听
            val local = Offline.playableEntry(song)
            val url = local?.uri ?: try {
                Core.req("url", song.arg()) as? String
            } catch (e: Exception) {
                buffering = false
                message(if (Offline.has(song)) "《${song.name}》下载的是加密格式，离线无法播放" else (e.message ?: "获取播放地址失败"))
                return@launch
            }
            if (url == null) {
                buffering = false
                message("《${song.name}》需要 VIP 或暂无版权，已跳过")
                // 连续跳过整张队列就停下，避免死循环
                if (skipped + 1 < queue.size) playAt(neighbor(i, 1), skipped + 1)
                return@launch
            }
            val meta = MediaMetadata.Builder()
                .setTitle(song.name).setArtist(song.singer).setAlbumTitle(song.album)
                .setArtworkUri(song.cover(500)?.let(Uri::parse))
                .build()
            player.setMediaItem(MediaItem.Builder().setUri(url).setMediaId(song.mid).setMediaMetadata(meta).build())
            player.prepare()
            player.play()
            Recent.add(song)
            lyrics = local?.let { Offline.lyrics(it) } ?: runCatching {
                val a = Core.req("lyric", song.arg()) as JSONArray
                List(a.length()) { a.getJSONArray(it).let { l -> LyricLine(l.getLong(0), l.getString(1)) } }
            }.getOrDefault(emptyList())
        }
    }
}
