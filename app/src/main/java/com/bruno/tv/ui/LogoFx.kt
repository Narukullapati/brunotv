package com.bruno.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import android.content.Context
import android.media.MediaPlayer
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** One-shot entrance styles for the Bruno TV wordmark. */
enum class LogoStyle { FLIP, FLASH, PULSE, SWING, ZOOM, SLIDE }

private fun strobe(p: Float): Float =
    if (p >= 1f) 1f else if ((p * 6).toInt() % 2 == 0) 1f else 0.15f

private fun backEase(p: Float): Float {
    val c1 = 1.70158f; val c3 = c1 + 1f; val q = p - 1f
    return 1f + c3 * q.pow(3) + c1 * q.pow(2)
}

/** Apply one LogoStyle transform for animation progress p (0..1). */
internal fun GraphicsLayerScope.applyLogoStyle(style: LogoStyle, p: Float, density: Density) {
    when (style) {
        LogoStyle.FLIP -> {
            rotationY = (1f - p) * 360f
            cameraDistance = 12f * density.density
            alpha = (p * 2f).coerceAtMost(1f)
        }
        LogoStyle.FLASH -> alpha = strobe(p)
        LogoStyle.PULSE -> {
            val s = 1f + 0.18f * sin(p * 4f * PI.toFloat()) * (1f - p)
            scaleX = s; scaleY = s
            alpha = (p * 3f).coerceAtMost(1f)
        }
        LogoStyle.SWING -> {
            rotationZ = sin(p * 3f * PI.toFloat()) * 10f * (1f - p)
            alpha = p
        }
        LogoStyle.ZOOM -> {
            val s = backEase(p)
            scaleX = s; scaleY = s
            alpha = (p * 3f).coerceAtMost(1f)
        }
        LogoStyle.SLIDE -> {
            translationX = (1f - p) * (1f - p) * -320f
            alpha = p
        }
    }
}

/**
 * "BRUNO TV" wordmark that plays a random (or given) entrance animation
 * once, then stays put — used as the player's top-right logo flash.
 */
@Composable
internal fun BrunoWordmark(
    fontSize: TextUnit = 20.sp,
    style: LogoStyle = LogoStyle.entries.random(),
    durationMs: Int = 1400,
) {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        anim.animateTo(1f, tween(durationMs, easing = LinearEasing))
    }
    val p = anim.value
    val density = LocalDensity.current

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.graphicsLayer { applyLogoStyle(style, p, density) },
    ) {
        Text("BRUNO", fontSize = fontSize, fontWeight = FontWeight.ExtraBold, color = HisaAccent)
        Spacer(Modifier.width(6.dp))
        Text("TV", fontSize = fontSize, fontWeight = FontWeight.Light, color = Color.White)
    }
}

/** Soft Rahman-style splash theme (piano + pad); self-releasing. */
internal fun playLogoFx(ctx: Context, volume: Float = 0.9f) {
    runCatching {
        MediaPlayer.create(ctx, com.bruno.tv.R.raw.splash_theme)?.apply {
            setVolume(volume, volume)
            setOnCompletionListener { it.release() }
            start()
        }
    }
}

/**
 * Bruno pet-photo watermark — static, semi-transparent, top-right corner
 * while playback runs.
 */
@Composable
internal fun BrunoLogoBadge(size: Dp = 44.dp, ghost: Float = 0.55f) {
    Image(
        painter = painterResource(com.bruno.tv.R.drawable.bruno),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .alpha(ghost)
            .size(size)
            .clip(RoundedCornerShape(10.dp)),
    )
}
