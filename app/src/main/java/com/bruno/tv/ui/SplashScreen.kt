package com.bruno.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

// Timeline (ms) — letters flip in, flare sweeps, bar expands, brand breathes.
private const val LOGO_END = 800f
private const val LETTER_START = 350f
private const val LETTER_STAGGER = 75f
private const val LETTER_DUR = 600f
private const val FLARE_START = 1350f
private const val FLARE_DUR = 650f
private const val BAR_START = 1500f
private const val BAR_DUR = 500f
private const val TAG_START = 1700f
private const val TAG_DUR = 500f
private const val BREATHE_START = 2000f
private const val TOTAL_MS = 2650f

private fun win(t: Float, start: Float, dur: Float) =
    ((t - start) / dur).coerceIn(0f, 1f)

private fun easeOut(p: Float) = 1f - (1f - p) * (1f - p) * (1f - p)

/** Cinematic splash — letters flip in like a movie title, flare sweep, glow. */
@Composable
internal fun SplashScreen(onDone: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val letterStyle = remember { LogoStyle.entries.random() }
    val animOn = com.bruno.tv.data.UiPrefs.animEnabled
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) {
        android.util.Log.d("BrunoTV", "splash style=$letterStyle animOn=$animOn")
        if (animOn) playLogoFx(context)          // theme starts as the glow blooms
        progress.animateTo(
            1f, tween(if (animOn) TOTAL_MS.toInt() else 700, easing = LinearEasing),
        )
        delay(120)
        onDone()
    }
    // Animation off = every timeline window already complete → static brand.
    val t = if (animOn) progress.value * TOTAL_MS else TOTAL_MS
    val density = LocalDensity.current
    val letters = "BRUNO TV"
    val flarePx = with(density) { 1600.dp.toPx() }
    val breathe = win(t, BREATHE_START, TOTAL_MS - BREATHE_START)
    val brandScale = 1f + 0.035f * breathe            // slow zoom, movie-title breathing
    val glowP = easeOut(win(t, 250f, 1100f))

    Box(Modifier.fillMaxSize().background(HisaBg)) {
        // Radial accent glow blooming behind the brand.
        Box(
            Modifier
                .align(Alignment.Center)
                .size(760.dp)
                .alpha(0.5f * glowP)
                .background(
                    Brush.radialGradient(
                        listOf(HisaAccent.copy(alpha = 0.55f), Color.Transparent),
                    )
                ),
        )
        Column(
            Modifier
                .align(Alignment.Center)
                .graphicsLayer { scaleX = brandScale; scaleY = brandScale },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val lp = easeOut(win(t, 0f, LOGO_END))
            Image(
                painter = androidx.compose.ui.res.painterResource(com.bruno.tv.R.drawable.bruno),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(120.dp)
                    .graphicsLayer {
                        scaleX = 0.6f + 0.4f * lp
                        scaleY = scaleX
                        alpha = lp
                    }
                    .clip(RoundedCornerShape(30.dp)),
            )
            Spacer(Modifier.height(34.dp))

            // Letters flip in one by one — like a film title card.
            Row(verticalAlignment = Alignment.CenterVertically) {
                letters.forEachIndexed { i, ch ->
                    if (ch == ' ') {
                        Spacer(Modifier.width(22.dp))
                        return@forEachIndexed
                    }
                    val p = easeOut(win(t, LETTER_START + i * LETTER_STAGGER, LETTER_DUR))
                    Text(
                        ch.toString(),
                        fontSize = 84.sp,
                        fontWeight = if (i < 5) FontWeight.ExtraBold else FontWeight.Light,
                        color = if (i < 5) HisaAccent else Color.White,
                        modifier = Modifier.graphicsLayer {
                            applyLogoStyle(letterStyle, p, density)
                            // Letters still grow into place under every style.
                            if (letterStyle != LogoStyle.ZOOM) {
                                val s = 1.9f - 0.9f * p
                                scaleX *= s; scaleY *= s
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.height(22.dp))

            // Accent bar expands from the center, then a lens-flare streak
            // sweeps left→right across the brand.
            Box {
                val bp = easeOut(win(t, BAR_START, BAR_DUR))
                Box(
                    Modifier
                        .width((360 * bp).dp)
                        .height(4.dp)
                        .background(HisaAccent),
                )
                val fp = win(t, FLARE_START, FLARE_DUR)
                if (fp in 0.01f..0.99f) {
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .graphicsLayer {
                                translationX = -200f + (flarePx * 0.55f) * fp
                                alpha = if (fp < 0.5f) fp * 2f else (1f - fp) * 2f
                            }
                            .width(160.dp)
                            .height(3.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = 0.95f),
                                        Color.Transparent,
                                    )
                                )
                            ),
                    )
                }
            }
            Spacer(Modifier.height(26.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.alpha(win(t, TAG_START, TAG_DUR)),
            ) {
                HisaSpinner(20)
                Spacer(Modifier.width(12.dp))
                Text(
                    "Movies  ·  Series  ·  Live TV",
                    fontSize = 16.sp, color = HisaMuted, letterSpacing = 2.sp,
                )
            }
        }
    }
}
