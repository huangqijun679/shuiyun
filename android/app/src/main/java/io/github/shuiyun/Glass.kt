package io.github.shuiyun

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy

val Capsule = RoundedCornerShape(percent = 50)

/**
 * 液态玻璃：背景先提亮饱和（vibrancy），轻微模糊，再按形状边缘做透镜折射（Android 13+）。
 * Android 12 只有模糊，更老的系统退化为半透明磨砂色。
 */
fun Modifier.glass(
    backdrop: Backdrop,
    shape: Shape,
    tint: Color,
    blurRadius: Dp = 3.dp,
    refraction: Dp = 18.dp,
    amount: Dp = 36.dp,
): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { shape },
    effects = {
        vibrancy()
        blur(blurRadius.toPx())
        lens(refraction.toPx(), amount.toPx(), chromaticAberration = true)
    },
    onDrawSurface = { drawRect(tint) },
)

/** 圆形玻璃按钮，按下时像水滴一样微微放大。 */
@Composable
fun GlassButton(
    icon: ImageVector,
    backdrop: Backdrop,
    size: Dp = 56.dp,
    iconSize: Dp = 26.dp,
    tint: Color = LocalPal.current.glass,
    iconTint: Color = LocalPal.current.text,
    onClick: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 1.12f else 1f, spring(0.5f, 400f), label = "press")
    Box(
        Modifier
            .size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .glass(backdrop, Capsule, tint)
            .clickable(src, null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(iconSize), tint = iconTint) }
}
