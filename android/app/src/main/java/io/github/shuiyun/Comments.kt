package io.github.shuiyun

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 一条评论（只读，来自 QQ 音乐热门评论） */
class Comment(j: JSONObject) {
    val nick: String = j.optString("nick")
    val avatar: String = j.optString("avatar")
    val content: String = j.optString("content")
    val time: Long = j.optLong("time")
    val praise: Long = j.optLong("praise")
}

private val White = Color.White

/** 播放页的评论面板：热门评论，滑到底自动加载下一页 */
@Composable
fun Comments(song: Song, tone: Color) {
    var list by remember(song.mid) { mutableStateOf<List<Comment>>(emptyList()) }
    var total by remember(song.mid) { mutableLongStateOf(0L) }
    var page by remember(song.mid) { mutableIntStateOf(0) }
    var more by remember(song.mid) { mutableStateOf(true) }
    var loading by remember(song.mid) { mutableStateOf(false) }
    var error by remember(song.mid) { mutableStateOf<String?>(null) }
    val state = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 4 } }

    LaunchedEffect(song.mid, nearEnd, page) {
        if (!nearEnd || !more || loading) return@LaunchedEffect
        loading = true
        runCatching {
            Core.req("comments", JSONObject().put("id", song.id).put("mid", song.mid).put("page", page)) as JSONObject
        }.onSuccess { r ->
            val a = r.optJSONArray("list") ?: JSONArray()
            val got = List(a.length()) { Comment(a.getJSONObject(it)) }
            list = list + got
            total = r.optLong("total")
            more = r.optBoolean("more") && got.isNotEmpty()
            error = null
            page++
        }.onFailure { error = it.message ?: "评论加载失败"; more = false }
        loading = false
    }

    LazyColumn(
        Modifier.fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Transparent, .04f to Color.Black, .9f to Color.Black, 1f to Color.Transparent),
                    blendMode = BlendMode.DstIn)
            },
        state = state, contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp),
    ) {
        item {
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.Bottom) {
                Text("热门评论", color = White, style = Type.Title.copy(fontSize = 20.sp))
                if (total > 0) Text("共 ${count(total)} 条", Modifier.padding(start = 8.dp, bottom = 2.dp),
                    color = White.copy(alpha = .5f), style = Type.Caption)
            }
        }
        items(list) { c -> CommentRow(c, tone) }
        item {
            Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                val msg = when {
                    error != null -> error!!
                    loading -> "加载中…"
                    list.isEmpty() -> "还没有评论"
                    !more -> "没有更多了"
                    else -> ""
                }
                Text(msg, color = White.copy(alpha = .45f), style = Type.Sub)
            }
        }
    }
}

@Composable
private fun CommentRow(c: Comment, tone: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        NetImage(c.avatar.ifEmpty { null }, Modifier.size(36.dp).clip(Capsule), tone)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c.nick, Modifier.weight(1f, fill = false), color = White.copy(alpha = .75f),
                    style = Type.Sub.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(date(c.time), color = White.copy(alpha = .4f), style = Type.Caption)
            }
            Text(c.content, Modifier.padding(top = 4.dp), color = White, style = Type.Body.copy(fontSize = 16.sp, lineHeight = 23.sp))
            if (c.praise > 0) Text("♥ ${count(c.praise)}", Modifier.padding(top = 6.dp), color = White.copy(alpha = .45f), style = Type.Caption)
        }
    }
    Box(Modifier.padding(start = 48.dp).fillMaxWidth().height(0.5.dp).background(White.copy(alpha = .12f)))
}

private fun count(n: Long) = if (n >= 10_000) "%.1f万".format(n / 10_000.0).replace(".0万", "万") else n.toString()

private fun date(sec: Long): String {
    if (sec < 946_684_800) return "" // 2000 年以前的是接口给的脏数据
    val d = Instant.ofEpochSecond(sec).atZone(ZoneId.systemDefault()).toLocalDate()
    return if (d.year == LocalDate.now().year) "${d.monthValue}月${d.dayOfMonth}日" else "${d.year}年${d.monthValue}月${d.dayOfMonth}日"
}
