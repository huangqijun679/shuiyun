package io.github.shuiyun

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 已下载歌曲的索引（files/offline.json）：歌曲信息 + 「下载/水韵」里音频和歌词的 content:// 地址。
 * 播放时优先用本地文件，没网也能听；封面另存一份到 files/covers/，离线时列表和播放页也有图。
 */
object Offline {
    /** 系统播放器能直接放的格式；加密格式（mflac/mgg 等）只记录为“已下载”，不能在这里播放。 */
    val PLAYABLE = setOf("flac", "mp3", "m4a", "ogg", "wav")

    class Entry(val song: Song, val uri: String, val ext: String, val lrc: String?, val time: Long) {
        val playable get() = ext.lowercase() in PLAYABLE
        fun json(): JSONObject = JSONObject().put("song", song.json).put("uri", uri).put("ext", ext)
            .put("lrc", lrc ?: JSONObject.NULL).put("time", time)
    }

    /** mid → Entry；Compose 直接读它来画下载图标上的勾 */
    var entries by mutableStateOf<Map<String, Entry>>(emptyMap())
        private set

    /** 资料库「已下载」列表，最近下载的在前 */
    val songs: List<Song> get() = entries.values.sortedByDescending { it.time }.map { it.song }

    private lateinit var app: Context
    private val file get() = File(app.filesDir, "offline.json")
    val coverDir: File get() = File(app.filesDir, "covers")

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        entries = runCatching {
            val a = JSONArray(file.readText())
            List(a.length()) { a.getJSONObject(it) }.map { o ->
                Entry(Song(o.getJSONObject("song")), o.getString("uri"), o.getString("ext"),
                    o.optString("lrc").takeIf { it.isNotEmpty() && it != "null" }, o.optLong("time"))
            }.associateBy { it.song.mid }
        }.getOrDefault(emptyMap())
    }

    fun has(song: Song) = entries.containsKey(song.mid)

    /** 文件还在才返回；被用户在文件管理器里删掉的条目顺手清掉。 */
    suspend fun playableEntry(song: Song): Entry? {
        val e = entries[song.mid]?.takeIf { it.playable } ?: return null
        if (exists(e.uri)) return e
        remove(song.mid)
        return null
    }

    /** 启动时检查一遍，删掉文件已不存在的条目 */
    suspend fun prune() {
        val gone = entries.values.filter { !exists(it.uri) }.map { it.song.mid }
        if (gone.isNotEmpty()) { entries = entries - gone.toSet(); save() }
    }

    /** 重新下载（换音质）前先删旧文件，免得「下载」目录里多出一份 “(1)” */
    suspend fun dropFiles(song: Song) {
        val old = entries[song.mid] ?: return
        withContext(Dispatchers.IO) {
            runCatching { app.contentResolver.delete(Uri.parse(old.uri), null, null) }
            old.lrc?.let { runCatching { app.contentResolver.delete(Uri.parse(it), null, null) } }
        }
        remove(song.mid)
    }

    suspend fun add(song: Song, uri: Uri, ext: String, lrc: Uri?) {
        entries = entries + (song.mid to Entry(song, uri.toString(), ext, lrc?.toString(), System.currentTimeMillis()))
        save()
        saveCover(song)
    }

    private suspend fun remove(mid: String) {
        entries = entries - mid
        save()
    }

    suspend fun lyrics(e: Entry): List<LyricLine>? = withContext(Dispatchers.IO) {
        val lrc = e.lrc ?: return@withContext null
        runCatching {
            app.contentResolver.openInputStream(Uri.parse(lrc))!!.use { parseLrc(it.readBytes().decodeToString()) }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private suspend fun exists(uri: String): Boolean = withContext(Dispatchers.IO) {
        runCatching { app.contentResolver.openFileDescriptor(Uri.parse(uri), "r")!!.close(); true }.getOrDefault(false)
    }

    private suspend fun save() = withContext(Dispatchers.IO) {
        val a = JSONArray()
        entries.values.forEach { a.put(it.json()) }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(file)
    }

    private suspend fun saveCover(song: Song) = withContext(Dispatchers.IO) {
        val url = song.cover(300) ?: return@withContext
        val f = File(coverDir, "${song.albumMid}.jpg")
        if (f.exists()) return@withContext
        runCatching {
            coverDir.mkdirs()
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.setRequestProperty("Referer", "https://y.qq.com/")
            c.inputStream.use { inp -> f.outputStream().use { inp.copyTo(it) } }
        }.onFailure { f.delete() }
    }

    private val stamp = Regex("""\[(\d+):(\d+(?:\.\d+)?)]""")

    /** 与 Rust 端 lrc.rs 相同的规则：一行可带多个时间戳，[ti:] 等元信息和空行丢弃。 */
    fun parseLrc(src: String): List<LyricLine> {
        val out = ArrayList<LyricLine>()
        for (raw in src.lineSequence()) {
            var rest = raw.trim()
            val times = ArrayList<Long>()
            while (true) {
                val m = stamp.matchAt(rest, 0) ?: break
                times += m.groupValues[1].toLong() * 60_000 + (m.groupValues[2].toDouble() * 1000).toLong()
                rest = rest.substring(m.range.last + 1)
            }
            val text = rest.trim()
            if (text.isNotEmpty()) times.forEach { out += LyricLine(it, text) }
        }
        return out.sortedBy { it.ms }
    }
}
