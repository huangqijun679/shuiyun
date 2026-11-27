package io.github.shuiyun

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 皮肤：跟随系统 / 黑色 / Claude 黄，和桌面版一致。 */
data class Pal(
    val dark: Boolean,
    val bg: Color,
    val text: Color,
    val sub: Color,
    val accent: Color,
    val glass: Color,      // 玻璃表面的着色
    val fill: Color,       // 输入框、分组卡片的填充色
    val line: Color,
    val card: Color,       // 封面占位、分组卡片
)

// 主色取自图标的「月夜海」蓝；浅色接近 iOS 的系统背景，深色是纯净的近黑
val LightPal = Pal(false, Color(0xFFFFFFFF), Color(0xFF0B0B0F), Color(0x993C3C43), Color(0xFF2F62F0),
    Color(0x80FFFFFF), Color(0x0F767680), Color(0x1F3C3C43), Color(0xFFF2F2F7))
val DarkPal = Pal(true, Color(0xFF000000), Color(0xFFF5F5F7), Color(0x99EBEBF5), Color(0xFF6A93FF),
    Color(0x4D1C1C1E), Color(0x1F767680), Color(0x26EBEBF5), Color(0xFF1C1C1E))
val BlackPal = DarkPal.copy(glass = Color(0x33000000))
val ClaudePal = Pal(false, Color(0xFFF4EEDF), Color(0xFF3D3929), Color(0x993D3929), Color(0xFFD97757),
    Color(0x73FBF7EC), Color(0x143D3929), Color(0x173D3929), Color(0xFFEBE3CF))

enum class Skin(val label: String) { System("跟随系统"), Black("黑色"), Claude("Claude 黄") }

val LocalPal = staticCompositionLocalOf { DarkPal }

/** 字号层级参考 iOS：大标题收紧字距，正文用常规字重。 */
object Type {
    val Large = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp, lineHeight = 40.sp)
    val Title = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
    val Headline = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp)
    val Body = TextStyle(fontSize = 16.sp, letterSpacing = (-0.2).sp)
    val Sub = TextStyle(fontSize = 13.sp, letterSpacing = (-0.05).sp)
    val Caption = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp)
}
