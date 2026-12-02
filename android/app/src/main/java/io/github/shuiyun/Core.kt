package io.github.shuiyun

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Rust 核心（libshuiyun_core.so）的薄封装。所有请求都在 IO 线程执行。 */
object Core {
    init { System.loadLibrary("shuiyun_core") }

    @JvmStatic private external fun call(op: String, args: String): String

    class CoreError(msg: String) : Exception(msg)

    suspend fun req(op: String, args: JSONObject = JSONObject()): Any? = withContext(Dispatchers.IO) {
        val r = JSONObject(call(op, args.toString()))
        if (r.has("err")) throw CoreError(friendly(r.getString("err")))
        r.opt("ok").takeUnless { it == JSONObject.NULL }
    }

    private val netErr = Regex("Dns Failed|Connection Failed|Network Error|timed out|failed to lookup|Connection refused", RegexOption.IGNORE_CASE)

    /** 没网时 ureq 的报错带整条请求地址，又长又难懂，换成一句人话 */
    private fun friendly(e: String) = if (netErr.containsMatchIn(e)) "网络不可用，可在「资料库 → 已下载」离线听歌" else e

    @Volatile private var ready = false

    /** 会话文件保存在应用私有目录 files/shuiyun/ 下 */
    fun ensureInit(ctx: android.content.Context) {
        if (ready) return
        call("init", JSONObject().put("dir", ctx.filesDir.absolutePath).toString())
        ready = true
    }

    suspend fun songs(op: String, args: JSONObject = JSONObject()): List<Song> =
        (req(op, args) as? JSONArray)?.let { a -> List(a.length()) { Song(a.getJSONObject(it)) } } ?: emptyList()
}

/** 与 Rust 的 api::Song 一一对应；原始 JSON 原样回传给 Rust。 */
class Song(val json: JSONObject) {
    val mid: String = json.optString("mid")
    /** 数字 id（评论用）；旧记录里没有时为 0，Rust 会按 mid 查 */
    val id: Long = json.optLong("id")
    /** 高潮片段（毫秒）；QQ 没标注时为 null */
    val climax: LongRange? = json.optLong("climax_begin").let { b -> val e = json.optLong("climax_end"); if (b > 0 && e > b) b..e else null }
    val name: String = json.optString("name")
    val singer: String = json.optString("singer")
    val album: String = json.optString("album")
    val albumMid: String = json.optString("album_mid")
    val interval: Int = json.optInt("interval")
    val payPlay: Boolean = json.optInt("pay_play") != 0
    val payDown: Boolean = json.optInt("pay_down") != 0

    fun cover(size: Int = 300): String? =
        albumMid.takeIf { it.isNotEmpty() }?.let { "https://y.qq.com/music/photo_new/T002R${size}x${size}M000$it.jpg" }

    fun arg() = JSONObject().put("song", json)
    override fun equals(other: Any?) = other is Song && other.mid == mid
    override fun hashCode() = mid.hashCode()
}

/** id = tid（读歌单用），dir = 账号内序号（加歌用，0 表示不能加） */
class Playlist(val id: Long, val name: String, val count: Int, val pic: String = "", val dir: Long = 0)

class LyricLine(val ms: Long, val text: String)
