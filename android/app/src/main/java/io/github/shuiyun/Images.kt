package io.github.shuiyun

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** 极简图片加载：HttpURLConnection + 内存 LRU（约 12MB），不引入 Coil/Glide。 */
object Images {
    private val cache = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun cached(url: String): ImageBitmap? = cache.get(url)

    private val albumRe = Regex("""M000(\w+)\.jpg""")

    suspend fun load(url: String): ImageBitmap? = cache.get(url) ?: withContext(Dispatchers.IO) {
        // 已下载歌曲的封面存在本地，优先用它（离线也能显示）
        val local = albumRe.find(url)?.let { java.io.File(Offline.coverDir, "${it.groupValues[1]}.jpg") }
        if (local != null && local.exists()) {
            BitmapFactory.decodeFile(local.path)?.asImageBitmap()?.let { cache.put(url, it); return@withContext it }
        }
        runCatching {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.setRequestProperty("Referer", "https://y.qq.com/")
            c.inputStream.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
        }.getOrNull()?.also { cache.put(url, it) }
    }

    suspend fun bytes(b64: String): ImageBitmap? = withContext(Dispatchers.Default) {
        val raw = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        BitmapFactory.decodeByteArray(raw, 0, raw.size)?.asImageBitmap()
    }
}

@Composable
fun NetImage(url: String?, modifier: Modifier, placeholder: Color = Color(0x22888888)) {
    var bmp by remember(url) { mutableStateOf(url?.let { Images.cached(it) }) }
    LaunchedEffect(url) { if (bmp == null && url != null) bmp = Images.load(url) }
    val b = bmp
    if (b != null) Image(b, null, modifier, contentScale = ContentScale.Crop)
    else Box(modifier.background(placeholder))
}
