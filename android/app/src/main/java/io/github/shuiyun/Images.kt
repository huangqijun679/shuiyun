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
import androidx.compose.ui.graphics.asAndroidBitmap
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

    private val tones = HashMap<String, Color>()

    /** 封面的主色调：缩成 12×12 取饱和度最高的一批像素的平均色，再压暗一点，给卡片和播放页做底色 */
    suspend fun tone(url: String): Color? {
        tones[url]?.let { return it }
        val bmp = load(url) ?: return null
        val c = withContext(Dispatchers.Default) {
            val small = android.graphics.Bitmap.createScaledBitmap(bmp.asAndroidBitmap(), 12, 12, true)
            val px = IntArray(144).also { small.getPixels(it, 0, 12, 0, 0, 12, 12) }
            val hsv = FloatArray(3)
            val ranked = px.map { p -> android.graphics.Color.colorToHSV(p, hsv); Triple(p, hsv[1] * (0.3f + hsv[2]), hsv[2]) }
                .sortedByDescending { it.second }.take(40)
            var r = 0f; var g = 0f; var b = 0f
            ranked.forEach { (p, _, _) -> r += android.graphics.Color.red(p); g += android.graphics.Color.green(p); b += android.graphics.Color.blue(p) }
            val n = ranked.size.coerceAtLeast(1) * 255f
            android.graphics.Color.colorToHSV(android.graphics.Color.rgb((r / n * 255).toInt(), (g / n * 255).toInt(), (b / n * 255).toInt()), hsv)
            hsv[1] = (hsv[1] * 1.1f).coerceIn(0.25f, 0.85f); hsv[2] = hsv[2].coerceIn(0.28f, 0.55f)
            Color(android.graphics.Color.HSVToColor(hsv))
        }
        tones[url] = c
        return c
    }

    /** QQ 没设头像时给的是一张纯色空白图：像素几乎没有变化就当作没有头像 */
    suspend fun isBlank(url: String): Boolean {
        val bmp = load(url) ?: return true
        return withContext(Dispatchers.Default) {
            val small = android.graphics.Bitmap.createScaledBitmap(bmp.asAndroidBitmap(), 8, 8, true)
            val px = IntArray(64).also { small.getPixels(it, 0, 8, 0, 0, 8, 8) }
            val lum = px.map { (android.graphics.Color.red(it) + android.graphics.Color.green(it) + android.graphics.Color.blue(it)) / 3 }
            lum.max() - lum.min() < 12
        }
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
