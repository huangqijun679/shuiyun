package io.github.shuiyun

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

class MainActivity : ComponentActivity() {
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Core.ensureInit(this)
        Playback.init(this)
        QrLogin.init(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        // 绑定 PlayerService，让通知栏/锁屏控制和后台播放生效
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlayerService::class.java))).buildAsync()

        setContent {
            val scope = rememberCoroutineScope()
            val s = remember { AppState(applicationContext, scope) }
            LaunchedEffect(Unit) {
                Playback.message = { s.say(it) }
                QrLogin.onDone = { s.sheet = null; s.say("登录成功"); s.refreshSession() }
                s.refreshSession()
                // 上次切去 QQ 确认时进程被系统杀掉了：接着把登录完成
                if (QrLogin.resumeSaved()) s.sheet = Sheet.Login
            }
            val sysDark = isSystemInDarkTheme()
            val pal = when (s.skin) {
                Skin.System -> if (sysDark) DarkPal else LightPal
                Skin.Black -> BlackPal
                Skin.Claude -> ClaudePal
            }
            // 只有播放页可以横过来（跟随系统的自动旋转/方向锁），其它页面一律竖屏
            val nowOpen = s.showNow && Playback.current != null
            LaunchedEffect(nowOpen) {
                requestedOrientation = if (nowOpen) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                    else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            val view = LocalView.current
            SideEffect {
                WindowCompat.getInsetsController(window, view).apply {
                    val light = !pal.dark && !s.showNow
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
            CompositionLocalProvider(LocalPal provides pal) { Root(s) }
        }
    }

    override fun onResume() {
        super.onResume()
        QrLogin.poke()
    }

    override fun onDestroy() {
        controller?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }
}

@Composable
fun Root(s: AppState) {
    val p = LocalPal.current
    val main = rememberLayerBackdrop()
    val now = rememberLayerBackdrop()

    BackHandler(s.sheet != null || s.showNow || s.openPlaylist != null || s.showDownloads || s.showRecent || s.showGuess || s.showDaily) {
        when {
            s.sheet != null -> s.sheet = null
            s.showNow -> s.showNow = false
            s.showDownloads -> s.showDownloads = false
            s.showRecent -> s.showRecent = false
            s.showGuess -> s.showGuess = false
            s.showDaily -> s.showDaily = false
            else -> s.openPlaylist = null
        }
    }

    Box(Modifier.fillMaxSize().background(p.bg)) {
        // 内容层：被标签栏/迷你播放器的玻璃折射
        Box(Modifier.fillMaxSize().layerBackdrop(main).background(p.bg)) {
            Crossfade(s.tab, animationSpec = tween(220), label = "tab") { t ->
                when (t) {
                    Tab.Home -> HomeScreen(s)
                    Tab.Search -> SearchScreen(s)
                    Tab.Library -> LibraryScreen(s)
                }
            }
        }

        // 状态栏下方的渐隐，内容滚上去时不和时间/电量图标重叠
        Box(
            Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars.add(WindowInsets(top = 18.dp)))
                .background(Brush.verticalGradient(listOf(p.bg, p.bg.copy(alpha = .85f), p.bg.copy(alpha = 0f))))
        )

        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MiniPlayer(s, main)
            TabBar(s, main)
        }

        AnimatedVisibility(
            s.showNow && Playback.current != null,
            enter = slideInVertically(spring(0.86f, 260f)) { it } + fadeIn(),
            exit = slideOutVertically(tween(280)) { it } + fadeOut(tween(280)),
        ) { NowPlaying(s, now) }

        SheetHost(s, if (s.showNow) now else main)
        Toast(s, if (s.showNow) now else main, Modifier.align(Alignment.TopCenter))
    }
}
