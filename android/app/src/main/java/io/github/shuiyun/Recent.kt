package io.github.shuiyun

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** 最近播放（最多 30 首），存在 SharedPreferences，首页和「歌单」页展示。 */
object Recent {
    private lateinit var prefs: android.content.SharedPreferences
    var songs by mutableStateOf<List<Song>>(emptyList())
        private set

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("recent", Context.MODE_PRIVATE)
        songs = runCatching {
            val a = JSONArray(prefs.getString("songs", "[]"))
            List(a.length()) { Song(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun add(song: Song) {
        if (!::prefs.isInitialized) return
        songs = (listOf(song) + songs.filter { it != song }).take(30)
        prefs.edit().putString("songs", JSONArray(songs.map { JSONObject(it.json.toString()) }).toString()).apply()
    }
}
