package com.aarya.hisatv.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/** Animated splash: brand scales/fades in, accent bar sweeps, then calls [onDone]. */
@Composable
internal fun SplashScreen(onDone: () -> Unit) {
    var started by remember { mutableStateOf(false) }
    val logoScale by animateFloatAsState(
        if (started) 1f else 0.55f,
        tween(900, easing = FastOutSlowInEasing), label = "logoScale",
    )
    val logoAlpha by animateFloatAsState(
        if (started) 1f else 0f, tween(700), label = "logoAlpha",
    )
    val barAlpha by animateFloatAsState(
        if (started) 1f else 0f, tween(500, delayMillis = 500), label = "barAlpha",
    )
    val tagAlpha by animateFloatAsState(
        if (started) 0.9f else 0f, tween(600, delayMillis = 800), label = "tagAlpha",
    )
    LaunchedEffect(Unit) {
        started = true
        delay(2000)
        onDone()
    }
    Box(Modifier.fillMaxSize().background(HisaBg)) {
        Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = androidx.compose.ui.res.painterResource(com.aarya.hisatv.R.drawable.bruno),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(150.dp)
                    .scale(logoScale)
                    .alpha(logoAlpha)
                    .clip(RoundedCornerShape(36.dp)),
            )
            Spacer(Modifier.height(26.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.scale(logoScale).alpha(logoAlpha),
            ) {
                Text(
                    "BRUNO", fontSize = 72.sp, fontWeight = FontWeight.ExtraBold,
                    color = HisaAccent, letterSpacing = 2.sp,
                )
                Spacer(Modifier.width(18.dp))
                Text(
                    "TV", fontSize = 72.sp, fontWeight = FontWeight.Light,
                    color = Color.White, letterSpacing = 6.sp,
                )
            }
            Spacer(Modifier.height(18.dp))
            // Sweeping accent bar under the brand.
            Box(
                Modifier
                    .width(340.dp * logoScale)
                    .height(4.dp)
                    .alpha(barAlpha)
                    .background(HisaAccent),
            )
            Spacer(Modifier.height(22.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.alpha(tagAlpha),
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
