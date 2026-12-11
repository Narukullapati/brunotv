package com.aarya.hisatv.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import com.aarya.hisatv.data.ResumeStore
import com.aarya.hisatv.data.SubtitleRepository
import kotlinx.coroutines.delay
import java.io.File

/** Built-in Netflix-style player — ExoPlayer with resume + auto subtitles. */
@Composable
internal fun PlayerScreen(
    url: String, resumeKey: String, title: String, subtitleQuery: String,
    icon: String = "",
) {
    val context = LocalContext.current
    ResumeStore.load(context)

    // Fetch the matching .srt up front so we can attach it to the MediaItem.
    val srtFile by produceState<File?>(null, subtitleQuery) {
        if (subtitleQuery.isBlank() || !SubtitleRepository.configured()) return@produceState
        val link = SubtitleRepository.findSubtitleUrl(subtitleQuery)
        if (link != null) {
            val f = File(context.filesDir, "subs/${resumeKey.hashCode()}.srt")
            if (SubtitleRepository.downloadSrt(link, f)) value = f
        }
    }

    val player = remember {
        ExoPlayer.Builder(context).setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000).build()
    }

    LaunchedEffect(player, srtFile) {
        val item = MediaItem.Builder().setUri(url).apply {
            srtFile?.let {
                setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(it))
                            .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                            .setLanguage("en")
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                    )
                )
            }
        }.build()
        player.setMediaItem(item)
        player.prepare()
        ResumeStore.positions[resumeKey]?.takeIf { it > 15_000L }?.let { player.seekTo(it) }
        player.playWhenReady = true
    }

    // Persist progress every 5s while playing; clear on completion.
    LaunchedEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) ResumeStore.clear(context, resumeKey)
            }
        })
        while (true) {
            delay(5_000)
            if (player.isPlaying && player.duration > 0) {
                ResumeStore.save(
                    context, resumeKey, player.currentPosition, player.duration,
                    title = title, icon = icon, url = url,
                )
            }
        }
    }

    var showTitle by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(4_000); showTitle = false }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    this.player = player
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (showTitle) {
            Text(
                title, fontSize = 18.sp, color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(24.dp),
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (player.duration > 0 && player.currentPosition < player.duration - 15_000L) {
                ResumeStore.save(
                    context, resumeKey, player.currentPosition, player.duration,
                    title = title, icon = icon, url = url,
                )
            }
            player.release()
        }
    }
}
