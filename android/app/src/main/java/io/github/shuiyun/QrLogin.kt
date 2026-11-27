package io.github.shuiyun

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * 扫码登录。放在进程级单例里而不是登录面板里：
 * - 切到 QQ/微信确认时，Activity 重建或面板重组都不会重新生成二维码；
 * - 后台时网络请求被系统冻结/中断，只重试，不停止轮询；
 * - 进程被杀，重新打开后用保存的 qrsig 接着轮询（手机上已确认的也能完成）。
 */
object QrLogin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private lateinit var prefs: android.content.SharedPreferences

    var mode by mutableStateOf("")
        private set
    var qr by mutableStateOf<ImageBitmap?>(null)
        private set
    var b64 by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set
    val active get() = job?.isActive == true

    /** 登录成功时回调（由 MainActivity 设置，刷新会话、关面板） */
    var onDone: (() -> Unit)? = null

    private const val TTL = 3 * 60_000L // QQ 二维码约 2 分钟过期，留点余量

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.getSharedPreferences("qrlogin", Context.MODE_PRIVATE)
    }

    /** 上次进程里还有没完成的扫码 → 恢复轮询。返回是否恢复了 */
    fun resumeSaved(): Boolean {
        if (active) return true
        val m = prefs.getString("mode", null) ?: return false
        val sig = prefs.getString("sig", null) ?: return false
        if (System.currentTimeMillis() - prefs.getLong("time", 0) > TTL) { clearSaved(); return false }
        mode = m
        b64 = prefs.getString("b64", "") ?: ""
        job = scope.launch {
            qr = runCatching { Images.bytes(b64) }.getOrNull()
            status = "正在确认登录…"
            runCatching { Core.req("qr_restore", JSONObject().put("mode", m).put("sig", sig)) }
                .onFailure { status = it.message ?: "恢复失败，点二维码刷新"; return@launch }
            poll(m)
        }
        return true
    }

    /** 打开登录面板时调用：同一种方式的二维码还在轮询就复用，不重新生成 */
    fun ensure(m: String) { if (!(active && mode == m)) start(m) }

    fun start(m: String) {
        job?.cancel()
        mode = m
        qr = null; b64 = ""
        if (m == "cookie") { status = ""; return }
        job = scope.launch {
            status = "正在获取二维码…"
            val r = try {
                Core.req(if (m == "qq") "qq_qr" else "wx_qr") as JSONObject
            } catch (e: Exception) {
                status = e.message ?: "获取失败，点二维码重试"; return@launch
            }
            b64 = r.getString("img")
            qr = Images.bytes(b64)
            prefs.edit().putString("mode", m).putString("sig", r.getString("sig"))
                .putString("b64", b64).putLong("time", System.currentTimeMillis()).apply()
            status = if (m == "qq") "用手机 QQ 扫码登录" else "用微信扫码登录"
            poll(m)
        }
    }

    /** 回到前台时立刻查一次，不用等下一轮 */
    fun poke() { wake.trySend(Unit) }

    private suspend fun poll(m: String) {
        var fails = 0
        var stale = status != (if (m == "qq") "用手机 QQ 扫码登录" else "用微信扫码登录")
        while (true) {
            withTimeoutOrNull(if (m == "qq") 2000L else 300L) { wake.receive() }
            val r = try {
                Core.req(if (m == "qq") "qq_poll" else "wx_poll") as String
            } catch (e: Exception) {
                // 后台时请求常被系统中断，这里只提示、继续重试；确认过的票据在 Rust 里留着
                fails++
                if (System.currentTimeMillis() - prefs.getLong("time", 0) > TTL) {
                    status = "二维码已过期，点二维码刷新"; clearSaved(); return
                }
                if (fails >= 2) { status = "网络不稳定，正在重试…"; stale = true }
                withTimeoutOrNull(minOf(1000L * fails, 5000L)) { wake.receive() }
                continue
            }
            fails = 0
            if (stale) { stale = false; status = if (m == "qq") "用手机 QQ 扫码登录" else "用微信扫码登录" }
            when (r) {
                "waiting" -> {}
                "scanned" -> status = "已扫码，请在手机上确认"
                "expired" -> { status = "二维码已过期，点二维码刷新"; clearSaved(); return }
                "done" -> {
                    clearSaved()
                    status = "登录成功"
                    qr = null; b64 = ""
                    onDone?.invoke()
                    return
                }
            }
        }
    }

    private fun clearSaved() = prefs.edit().clear().apply()
}
