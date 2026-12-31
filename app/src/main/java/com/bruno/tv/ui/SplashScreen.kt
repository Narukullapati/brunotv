package com.bruno.tv.ui

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

// Splash: the studio-intro video (raw/bruno_intro.mp4 — golden film-reel badge
// against the night sky) plays once fullscreen, holds its last frame briefly,
// then hands over to Home. Rendered through TextureView (NOT SurfaceView —
// this TV's compositor won't draw hardware surfaces inside the app window).
// A "Loading…" card shows while the player prepares; on any failure (or when
// "animations" is off in Settings) the static intro card shows instead.
private const val MAX_SPLASH_MS = 5000L

// Shared branded pre-roll — plays res/raw/bruno_intro.mp4 once through a
// TextureView + MediaPlayer (TextureView, not SurfaceView: this TV's
// compositor won't draw hardware surfaces inside the app window).
// onEnd fires on completion or decode error.
@Composable
internal fun IntroVideo(onEnd: () -> Unit, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            var player: MediaPlayer? = null
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        runCatching {
                            player = MediaPlayer().apply {
                                setSurface(Surface(st))
                                setDataSource(
                                    ctx.resources.openRawResourceFd(com.bruno.tv.R.raw.bruno_intro),
                                )
                                isLooping = false
                                setOnPreparedListener { start() }
                                setOnCompletionListener { post { onEnd() } }
                                setOnErrorListener { _, _, _ -> post { onEnd() }; true }
                                prepareAsync()
                            }
                        }.onFailure { onEnd() }
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        player?.release()
                        player = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
internal fun SplashScreen(onDone: () -> Unit) {
    val animOn = com.bruno.tv.data.UiPrefs.animEnabled
    val finished = remember { booleanArrayOf(false) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun finish() {
        if (!finished[0]) {
            finished[0] = true
            onDone()
        }
    }

    // Safety timer — always exits even if the video stalls or errors.
    LaunchedEffect(Unit) {
        delay(if (animOn) MAX_SPLASH_MS else 700L)
        finish()
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (animOn && !failed) {
            AndroidView(
                factory = { ctx ->
                    var player: MediaPlayer? = null
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                runCatching {
                                    player = MediaPlayer().apply {
                                        setSurface(Surface(st))
                                        setDataSource(
                                            ctx.resources.openRawResourceFd(
                                                com.bruno.tv.R.raw.bruno_intro,
                                            ),
                                        )
                                        isLooping = false
                                        setOnPreparedListener {
                                            ready = true
                                            start()
                                        }
                                        setOnCompletionListener {
                                            postDelayed({ finish() }, 500)
                                        }
                                        setOnErrorListener { _, _, _ ->
                                            failed = true
                                            true
                                        }
                                        prepareAsync()
                                    }
                                }.onFailure { failed = true }
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}

                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                player?.release()
                                player = null
                                return true
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (!animOn || failed) {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageResource(
                            if (animOn) com.bruno.tv.R.drawable.bruno_intro
                            else com.bruno.tv.R.drawable.bruno_intro_first,
                        )
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (animOn && !ready && !failed) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "BRUNO TV",
                    color = HisaAccent,
                    fontSize = 28.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    letterSpacing = 4.sp,
                )
                Spacer(Modifier.height(14.dp))
                Text("Loading…", color = Color.White.copy(alpha = 0.6f), fontSize = 16.sp)
            }
        }
    }
}
