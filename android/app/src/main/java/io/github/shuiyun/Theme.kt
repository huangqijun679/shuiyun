package io.github.shuiyun

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** 皮肤：跟随系统 / 黑色 / Claude 黄，和桌面版一致。 */
data class Pal(
    val dark: Boolean,
    val bg: Color,
    val text: Color,
    val sub: Color,
    val accent: Color,
    val glass: Color,      // 玻璃表面的着色
    val fill: Color,       // 输入框等填充色
    val line: Color,
)

val LightPal = Pal(false, Color(0xFFF7F7F9), Color(0xFF111114), Color(0x99111114), Color(0xFFFA2D48),
    Color(0x73FFFFFF), Color(0x14000000), Color(0x14000000))
val DarkPal = Pal(true, Color(0xFF0E0E10), Color(0xFFF5F5F7), Color(0x99F5F5F7), Color(0xFFFA2D48),
    Color(0x4D202024), Color(0x1FFFFFFF), Color(0x1AFFFFFF))
val BlackPal = Pal(true, Color.Black, Color(0xFFF5F5F7), Color(0x8CF5F5F7), Color(0xFFFA2D48),
    Color(0x26000000), Color(0x1FFFFFFF), Color(0x14FFFFFF))
val ClaudePal = Pal(false, Color(0xFFF4EEDF), Color(0xFF3D3929), Color(0x993D3929), Color(0xFFD97757),
    Color(0x73FBF7EC), Color(0x143D3929), Color(0x173D3929))

enum class Skin(val label: String) { System("跟随系统"), Black("黑色"), Claude("Claude 黄") }

val LocalPal = staticCompositionLocalOf { DarkPal }
