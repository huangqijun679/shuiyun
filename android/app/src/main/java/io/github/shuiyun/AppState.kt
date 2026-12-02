package io.github.shuiyun

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class Tab(val label: String) { Home("现在就听"), Library("歌单"), Search("搜索") }

/// 任何播放器都能放的格式；服务器给的加密格式（mflac/mgg/mmp4）不在里面。
private val PLAYABLE = setOf("flac", "mp3", "m4a", "ogg", "wav")

sealed interface Sheet {
    data class Quality(val song: Song) : Sheet
    /** 歌曲右边「…」：下载 / 加入歌单 */
    data class SongMenu(val song: Song) : Sheet
    data class AddTo(val song: Song) : Sheet
    /** 新建歌单；带 song 时建好后顺手把这首歌加进去 */
    data class NewPlaylist(val song: Song? = null) : Sheet
    data object Account : Sheet
    data object Login : Sheet
}

class AppState(private val ctx: Context, val scope: CoroutineScope) {
    private val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var tab by mutableStateOf(Tab.Home)
    var loggedIn by mutableStateOf(false)
    var uin by mutableStateOf(0L)
    var avatar by mutableStateOf<String?>(null)
    /** 自己选的头像（QQ 对部分账号只返回空白头像），存在 files/avatar.jpg */
    var customAvatar by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
        private set
    private val avatarFile = File(ctx.filesDir, "avatar.jpg")
    var showGuess by mutableStateOf(false)
    var showDaily by mutableStateOf(false)
    var toast by mutableStateOf<String?>(null)
    var sheet by mutableStateOf<Sheet?>(null)
    var showNow by mutableStateOf(false)
    var skin by mutableStateOf(runCatching { Skin.valueOf(prefs.getString("skin", "System")!!) }.getOrDefault(Skin.System))
        private set

    var guess by mutableStateOf<List<Song>>(emptyList())
    var guessLoading by mutableStateOf(false)
    /** QQ 音乐「每日30首」，一天一份 */
    var daily by mutableStateOf<List<Song>>(emptyList())
    var dailyLoading by mutableStateOf(false)

    var query by mutableStateOf("")
    var results by mutableStateOf<List<Song>>(emptyList())
    var searching by mutableStateOf(false)

    var playlists by mutableStateOf<List<Playlist>>(emptyList())
    var openPlaylist by mutableStateOf<Playlist?>(null)
    var playlistSongs by mutableStateOf<List<Song>>(emptyList())
    var loadingList by mutableStateOf(false)
    var showDownloads by mutableStateOf(false)
    var showRecent by mutableStateOf(false)

    fun say(msg: String) { toast = msg }

    init {
        scope.launch(Dispatchers.IO) {
            if (avatarFile.exists()) customAvatar = android.graphics.BitmapFactory.decodeFile(avatarFile.path)?.let {
                it.asImageBitmap()
            }
        }
    }

    /** 从相册选的图：居中裁成正方形、缩到 512，存成 jpg */
    fun setAvatar(uri: android.net.Uri) = scope.launch {
        runCatching {
            withContext(Dispatchers.IO) {
                val src = ctx.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }
                val side = minOf(src.width, src.height)
                val sq = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
                val out = android.graphics.Bitmap.createScaledBitmap(sq, 512, 512, true)
                avatarFile.outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                out
            }
        }.onSuccess { customAvatar = it.asImageBitmap(); say("头像已更换") }
            .onFailure { say("读取图片失败") }
    }

    fun clearAvatar() { avatarFile.delete(); customAvatar = null }

    fun chooseSkin(s: Skin) { skin = s; prefs.edit().putString("skin", s.name).apply() }

    fun refreshSession() = scope.launch {
        // 登录自动续期：快过期时用 refresh_key 换新的 musickey，失败不影响继续使用
        runCatching { Core.req("refresh") }
        val s = runCatching { Core.req("session") as JSONObject }.getOrNull() ?: return@launch
        loggedIn = s.optBoolean("logged_in")
        uin = s.optLong("uin")
        if (loggedIn) {
            avatar = runCatching { Core.req("avatar") as String }.getOrNull()?.takeUnless { Images.isBlank(it) }
            loadDaily(); loadGuess(); loadPlaylists()
        } else {
            avatar = null; guess = emptyList(); daily = emptyList(); playlists = emptyList()
        }
    }

    fun logout() = scope.launch {
        runCatching { Core.req("logout") }
        sheet = null
        refreshSession()
    }

    fun loadDaily() = scope.launch {
        dailyLoading = true
        runCatching { Core.songs("daily") }.onSuccess { daily = it }.onFailure { say(it.message ?: "每日30首加载失败") }
        dailyLoading = false
    }

    fun loadGuess() = scope.launch {
        guessLoading = true
        runCatching { Core.songs("guess") }.onSuccess { guess = it }.onFailure { say(it.message ?: "加载失败") }
        guessLoading = false
    }

    /** 播放页点歌手名：收起播放页，切到搜索并搜这个歌手 */
    fun searchSinger(name: String) {
        val q = name.trim()
        if (q.isEmpty()) return
        showNow = false
        tab = Tab.Search
        query = q
        results = emptyList()
        search()
    }

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        scope.launch {
            searching = true
            runCatching { Core.songs("search", JSONObject().put("q", q).put("page", 1)) }
                .onSuccess { results = it; if (it.isEmpty()) say("没有找到「$q」") }
                .onFailure { say(it.message ?: "搜索失败") }
            searching = false
        }
    }

    fun loadPlaylists() = scope.launch {
        runCatching {
            val a = Core.req("playlists") as JSONArray
            List(a.length()) { a.getJSONObject(it).let { p -> Playlist(p.getLong("id"), p.getString("name"), p.optInt("count"), p.optString("pic"), p.optLong("dir")) } }
        }.onSuccess { playlists = it }.onFailure { say(it.message ?: "歌单加载失败") }
    }

    /** 在 QQ 音乐云端新建歌单（会同步到手机 QQ 音乐） */
    fun createPlaylist(name: String, song: Song?) {
        if (!loggedIn) { sheet = Sheet.Login; return }
        scope.launch {
            runCatching {
                val r = Core.req("create_playlist", JSONObject().put("name", name.trim())) as JSONObject
                if (song != null) Core.req("add_to_playlist", song.arg().put("dir", r.optLong("dir")))
            }.onSuccess {
                sheet = null
                say(if (song != null) "已新建「${name.trim()}」并加入《${song.name}》" else "已新建歌单「${name.trim()}」")
                loadPlaylists()
            }.onFailure { say(it.message ?: "新建失败") }
        }
    }

    fun addTo(pl: Playlist, song: Song) {
        sheet = null
        scope.launch {
            runCatching { Core.req("add_to_playlist", song.arg().put("dir", pl.dir)) as Boolean }
                .onSuccess { existed -> say(if (existed) "「${pl.name}」里已经有这首歌了" else "已加入「${pl.name}」"); if (!existed) loadPlaylists() }
                .onFailure { say(it.message ?: "加入失败") }
        }
    }

    fun open(p: Playlist) {
        openPlaylist = p
        playlistSongs = emptyList()
        scope.launch {
            loadingList = true
            runCatching { Core.songs("playlist", JSONObject().put("id", p.id)) }
                .onSuccess { playlistSongs = it }.onFailure { say(it.message ?: "加载失败") }
            loadingList = false
        }
    }

    /** Rust 下载到缓存目录（加密格式会在 Rust 里解密），再通过 MediaStore 放进「下载/听屿」，无需存储权限。 */
    fun download(song: Song, quality: String) {
        sheet = null
        if (!loggedIn) { sheet = Sheet.Login; return }
        say("开始下载《${song.name}》…")
        scope.launch {
            val tmp = File(ctx.cacheDir, "dl").apply { mkdirs() }
            runCatching {
                val r = Core.req("download", song.arg().put("dir", tmp.absolutePath).put("quality", quality)) as JSONObject
                val audio = File(r.getString("path"))
                val lrc = File(audio.parentFile, audio.nameWithoutExtension + ".lrc")
                val fmt = r.optString("format", audio.extension)
                val decrypted = r.optBoolean("decrypted")
                val note = r.optString("note")
                Offline.dropFiles(song)
                val (audioUri, lrcUri) = withContext(Dispatchers.IO) {
                    val a = publish(audio)
                    val l = if (lrc.exists()) publish(lrc) else null
                    tmp.listFiles()?.forEach { it.delete() }
                    a to l
                }
                // 记进离线索引：下载图标打勾，能放的格式之后直接播本地文件
                Offline.add(song, audioUri, audio.extension, lrcUri)
                Triple(fmt, decrypted, note)
            }.onSuccess { (fmt, decrypted, note) ->
                val up = fmt.uppercase()
                say(when {
                    decrypted -> "已下载《${song.name}》· $up（已解密），在「下载/听屿」"
                    PLAYABLE.contains(fmt) -> "已下载《${song.name}》· $up，在「下载/听屿」"
                    note.isNotEmpty() -> "已下载《${song.name}》· 加密 $up，解密失败：$note"
                    else -> "已下载《${song.name}》· 加密 $up，需官方客户端播放"
                })
            }.onFailure { say(it.message ?: "下载失败") }
        }
    }

    private fun publish(f: File): android.net.Uri {
        val cr = ctx.contentResolver
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime(f.extension))
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/听屿")
        }
        val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("无法写入下载目录")
        cr.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
        return uri
    }

    private fun mime(ext: String) = when (ext.lowercase()) {
        "flac" -> "audio/flac"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        "lrc" -> "application/octet-stream"
        else -> "application/octet-stream"
    }

    /** 把登录二维码存进相册，方便用同一台手机的 QQ/微信「扫一扫 → 相册」登录。 */
    fun saveQr(b64: String) = scope.launch {
        runCatching {
            withContext(Dispatchers.IO) {
                val raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                val png = raw.size > 4 && raw[1] == 'P'.code.toByte()
                val v = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "shuiyun-login-${System.currentTimeMillis()}.${if (png) "png" else "jpg"}")
                    put(MediaStore.MediaColumns.MIME_TYPE, if (png) "image/png" else "image/jpeg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/听屿")
                }
                val cr = ctx.contentResolver
                val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
                cr.openOutputStream(uri)!!.use { it.write(raw) }
            }
        }.onSuccess { say("二维码已存到相册，用 QQ/微信 扫一扫 → 相册 选它") }
            .onFailure { say("保存失败：${it.message}") }
    }
}
