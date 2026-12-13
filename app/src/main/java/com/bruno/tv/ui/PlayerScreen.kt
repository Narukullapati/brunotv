package com.bruno.tv.ui

import android.app.Activity
import android.net.Uri
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.bruno.tv.data.ResumeStore
import com.bruno.tv.data.SubtitleRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    // ---- control state ----
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsTick by remember { mutableIntStateOf(0) }   // bump = keep controls alive
    var isPlaying by remember { mutableStateOf(false) }
    var isLive by remember { mutableStateOf(false) }
    var posMs by remember { mutableLongStateOf(0L) }
    var durMs by remember { mutableLongStateOf(0L) }
    var tracksTick by remember { mutableIntStateOf(0) }     // bump on onTracksChanged
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var muted by remember { mutableStateOf(false) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var subDialog by remember { mutableStateOf(false) }
    var subQuery by remember { mutableStateOf("") }
    var audioMenu by remember { mutableStateOf(false) }
    var osdbList by remember { mutableStateOf<List<SubtitleRepository.SubResult>?>(null) }
    var osdbApplying by remember { mutableStateOf(false) }
    var osdbError by remember { mutableStateOf<String?>(null) }
    var osdbQuota by remember { mutableStateOf<SubtitleRepository.Quota?>(null) }
    var resultsFocused by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val rootFr = remember { FocusRequester() }
    val playFr = remember { FocusRequester() }
    val menuFr = remember { FocusRequester() }
    val seekFr = remember { FocusRequester() }
    var seekFocused by remember { mutableStateOf(false) }
    var aspectLabel by remember { mutableStateOf<String?>(null) }
    var speedIdx by remember { mutableIntStateOf(1) }          // index into SPEEDS
    var sleepMin by remember { mutableIntStateOf(0) }          // 0 = off
    var sleepAtMs by remember { mutableLongStateOf(0L) }
    var abA by remember { mutableLongStateOf(-1L) }
    var abB by remember { mutableLongStateOf(-1L) }
    var locked by remember { mutableStateOf(false) }
    var lockMsgTick by remember { mutableIntStateOf(0) }
    var showLockHint by remember { mutableStateOf(false) }
    var exitDialog by remember { mutableStateOf(false) }
    val stayFr = remember { FocusRequester() }
    val consumedKeys = remember { mutableSetOf<Key>() }

    fun togglePlay() { if (player.isPlaying) player.pause() else player.play() }
    fun showControls() { controlsVisible = true; controlsTick++ }

    // Apply a downloaded .srt mid-playback: rebuild the media item, keep position.
    fun applySubtitle(f: File) {
        val item = MediaItem.Builder().setUri(url)
            .setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(f))
                        .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                        .setLanguage("en")
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
            ).build()
        player.setMediaItem(item, player.currentPosition)
        player.prepare()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
    }

    LaunchedEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onRepeatModeChanged(mode: Int) { repeatMode = mode }
            override fun onTracksChanged(tracks: Tracks) { tracksTick++ }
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

    // Refresh position/live flags twice a second; drives the always-on
    // elapsed/left pill, the A-B loop, and the sleep timer.
    LaunchedEffect(player) {
        while (true) {
            isLive = player.isCurrentMediaItemLive
            posMs = player.currentPosition
            durMs = player.duration
            if (abA >= 0 && abB > abA && posMs >= abB) player.seekTo(abA)
            if (sleepAtMs > 0 && System.currentTimeMillis() >= sleepAtMs) {
                sleepAtMs = 0L; sleepMin = 0
                player.pause()
            }
            delay(500)
        }
    }

    // Auto-hide while playing; stays up when paused or a menu/dialog is open.
    LaunchedEffect(controlsVisible, controlsTick, isPlaying, subDialog, audioMenu) {
        if (controlsVisible && isPlaying && !subDialog && !audioMenu) {
            delay(7_000)
            controlsVisible = false
        }
    }
    // Move focus to the play button when the bar appears; back to the
    // video surface when it disappears so D-pad keys keep reaching us.
    LaunchedEffect(controlsVisible) {
        delay(120)
        runCatching {
            if (controlsVisible) {
                (if (isLive) playFr else seekFr).requestFocus()
            } else {
                rootFr.requestFocus()
            }
        }
    }
    LaunchedEffect(subDialog, audioMenu, osdbList != null) {
        if (!subDialog && !audioMenu) {
            delay(150)   // dialog closed — hand focus back to the seekbar
            runCatching {
                if (controlsVisible) (if (isLive) playFr else seekFr).requestFocus()
            }
            return@LaunchedEffect
        }
        if (subDialog && resultsFocused) return@LaunchedEffect   // already focused once; don't steal while typing
        delay(150)   // let the triggering key-press fully finish first
        runCatching { menuFr.requestFocus() }
        if (subDialog && osdbList != null) resultsFocused = true
    }

    // Fetch today's download quota whenever the dialog opens.
    LaunchedEffect(subDialog) {
        if (subDialog) osdbQuota = SubtitleRepository.fetchQuota()
    }

    // Search OpenSubtitles when the dialog opens; re-search as the user edits the title (debounced).
    LaunchedEffect(subDialog, subQuery) {
        if (!subDialog) { resultsFocused = false; return@LaunchedEffect }
        osdbList = null
        osdbError = null
        if (subQuery.isBlank()) return@LaunchedEffect
        delay(800)
        osdbList = SubtitleRepository.searchSubtitles(subQuery)
    }

    var showTitle by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(4_000); showTitle = false }
    LaunchedEffect(lockMsgTick, locked) {
        if (!locked) { showLockHint = false; return@LaunchedEffect }
        showLockHint = true
        delay(2_500)
        showLockHint = false
    }
    LaunchedEffect(aspectLabel) {
        if (aspectLabel != null) { delay(1_600); aspectLabel = null }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFr)
            .onPreviewKeyEvent { ev ->
                val down = ev.type == KeyEventType.KeyDown
                // Screen lock: swallow every key; BACK unlocks, anything else
                // re-shows the "locked" hint.
                if (locked) {
                    if (down) {
                        if (ev.key == Key.Back) { locked = false; showControls() }
                        else lockMsgTick++
                    }
                    return@onPreviewKeyEvent true
                }
                // Consume the KeyUp partner of any key we handled on KeyDown —
                // otherwise it can re-fire as a click on the newly focused button.
                if (!down) return@onPreviewKeyEvent consumedKeys.remove(ev.key)
                when (ev.key) {
                    Key.Back -> {
                        when {
                            subDialog || audioMenu -> {
                                subDialog = false; audioMenu = false
                            }
                            exitDialog -> exitDialog = false
                            controlsVisible -> controlsVisible = false
                            else -> exitDialog = true   // bar hidden → confirm exit
                        }
                        consumedKeys += ev.key
                        true
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        when {
                            exitDialog -> return@onPreviewKeyEvent false
                            !controlsVisible -> showControls()
                            // Seekbar-focused OK hides the bar; a focused button
                            // still receives its normal click.
                            seekFocused -> controlsVisible = false
                            else -> return@onPreviewKeyEvent false
                        }
                        consumedKeys += ev.key
                        true
                    }
                    Key.MediaPlayPause -> {
                        showControls(); togglePlay(); consumedKeys += ev.key; true
                    }
                    Key.MediaPlay -> {
                        showControls(); player.play(); consumedKeys += ev.key; true
                    }
                    Key.MediaPause -> {
                        showControls(); player.pause(); consumedKeys += ev.key; true
                    }
                    Key.MediaRewind -> {
                        showControls(); player.seekBack(); consumedKeys += ev.key; true
                    }
                    Key.MediaFastForward -> {
                        showControls(); player.seekForward(); consumedKeys += ev.key; true
                    }
                    else -> {
                        if (!controlsVisible && !exitDialog) {
                            when (ev.key) {
                                Key.DirectionLeft -> { player.seekBack(); showControls() }
                                Key.DirectionRight -> { player.seekForward(); showControls() }
                                else -> showControls()
                            }
                            consumedKeys += ev.key
                            true
                        } else {
                            controlsTick++   // navigating between buttons keeps the bar alive
                            false
                        }
                    }
                }
            }
            .focusable(),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    keepScreenOn = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    this.player = player
                }
            },
            update = { it.resizeMode = resizeMode },
            modifier = Modifier.fillMaxSize(),
        )
        if (showTitle && !controlsVisible) {
            Text(
                title, fontSize = 18.sp, color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(24.dp),
            )
        }

        // Top-right corner: Bruno TV wordmark flashes in with a random style,
        // above the always-on progress pill — "42m elapsed · 1h 26m left".
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .padding(20.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (com.bruno.tv.data.UiPrefs.animEnabled && !locked) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.alpha(0.55f),
                ) {
                    Text(
                        "BRUNO", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
                        color = HisaAccent,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "TV", fontSize = 13.sp, fontWeight = FontWeight.Light,
                        color = Color.White,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            if (!isLive && durMs > 0 && !locked) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${fmtLen(posMs)} elapsed", fontSize = 12.sp, color = Color.White,
                    )
                    Text(
                        "  ·  ${fmtLen(durMs - posMs)} left",
                        fontSize = 12.sp, color = HisaMuted,
                    )
                }
            }
        }

        // Transient "Aspect: Zoom" label when the mode cycles.
        if (aspectLabel != null) {
            Text(
                "Aspect: $aspectLabel",
                fontSize = 13.sp, color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 22.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        // ---- VLC-style control bar ----
        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(), exit = fadeOut(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f))
                        )
                    )
                    .padding(horizontal = 40.dp)
                    .padding(top = 48.dp, bottom = 20.dp),
            ) {
                Text(
                    title, fontSize = 14.sp, color = HisaMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                if (isLive) {
                    HisaBadge("LIVE")
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .focusRequester(seekFr)
                            .onFocusChanged { seekFocused = it.isFocused }
                            .onPreviewKeyEvent { e ->
                                when (e.key) {
                                    Key.DirectionLeft, Key.DirectionRight,
                                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                        if (e.type == KeyEventType.KeyDown) {
                                            controlsTick++
                                            when (e.key) {
                                                Key.DirectionLeft -> player.seekBack()
                                                Key.DirectionRight -> player.seekForward()
                                                else -> togglePlay()
                                            }
                                        }
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .focusable(),
                    ) {
                        Text(
                            fmtTime(posMs), fontSize = 12.sp,
                            color = if (seekFocused) Color.White else HisaMuted,
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier
                                .weight(1f)
                                .height(if (seekFocused) 6.dp else 4.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    Color.White.copy(alpha = if (seekFocused) 0.45f else 0.25f)
                                ),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(
                                        if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f)
                                        else 0f
                                    )
                                    .background(HisaAccent),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            fmtTime(durMs), fontSize = 12.sp,
                            color = if (seekFocused) Color.White else HisaMuted,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))

                // Audio track menu pops above the button row.
                if (audioMenu) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        val opts = remember(tracksTick) {
                            collectTracks(player, C.TRACK_TYPE_AUDIO)
                        }
                        TrackMenu(
                            title = "Audio Tracks",
                            options = opts.map { it.label },
                            offOption = false,
                            firstFr = menuFr,
                            onPick = { i ->
                                selectAudio(player, opts, i)
                                audioMenu = false
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    if (!isLive) {
                        CtrlBtn(com.bruno.tv.R.drawable.ic_bs_skip_start_fill, "Restart") {
                            controlsTick++; player.seekTo(0)
                        }
                        CtrlBtn(
                            com.bruno.tv.R.drawable.ic_bs_arrow_counterclockwise,
                            "Back 10s", badge = "10",
                        ) { controlsTick++; player.seekBack() }
                    }
                    CtrlBtn(
                        if (isPlaying) com.bruno.tv.R.drawable.ic_bs_pause_fill
                        else com.bruno.tv.R.drawable.ic_bs_play_fill,
                        if (isPlaying) "Pause" else "Play", big = true, fr = playFr,
                    ) { controlsTick++; togglePlay() }
                    if (!isLive) {
                        CtrlBtn(
                            com.bruno.tv.R.drawable.ic_bs_arrow_clockwise,
                            "Forward 10s", badge = "10",
                        ) { controlsTick++; player.seekForward() }
                        CtrlBtn(com.bruno.tv.R.drawable.ic_bs_skip_end_fill, "End") {
                            controlsTick++; if (durMs > 0) player.seekTo(durMs - 1_000)
                        }
                    }
                    CtrlBtn(
                        com.bruno.tv.R.drawable.ic_bs_aspect_ratio_fill, "Aspect ratio",
                    ) {
                        controlsTick++
                        resizeMode = when (resizeMode) {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT ->
                                AspectRatioFrameLayout.RESIZE_MODE_FILL
                            AspectRatioFrameLayout.RESIZE_MODE_FILL ->
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM ->
                                AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
                            AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH ->
                                AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
                            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                        aspectLabel = aspectName(resizeMode)
                    }
                    CtrlBtn(com.bruno.tv.R.drawable.ic_bs_badge_cc_fill, "Subtitles") {
                        controlsTick++; audioMenu = false
                        subQuery = subtitleQuery.ifBlank { title }
                        subDialog = true
                    }
                    CtrlBtn(com.bruno.tv.R.drawable.ic_bs_sliders, "Audio tracks") {
                        controlsTick++; subDialog = false; audioMenu = !audioMenu
                    }
                    CtrlBtn(
                        if (muted) com.bruno.tv.R.drawable.ic_bs_volume_mute_fill
                        else com.bruno.tv.R.drawable.ic_bs_volume_up_fill,
                        if (muted) "Unmute" else "Mute",
                    ) {
                        controlsTick++
                        muted = !muted
                        player.volume = if (muted) 0f else 1f
                    }
                    CtrlBtn(
                        com.bruno.tv.R.drawable.ic_bs_arrow_repeat, "Repeat",
                        active = repeatMode != Player.REPEAT_MODE_OFF,
                        badge = if (repeatMode == Player.REPEAT_MODE_ONE) "1" else null,
                    ) {
                        controlsTick++
                        player.repeatMode = when (repeatMode) {
                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
                            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
                            else -> Player.REPEAT_MODE_OFF
                        }
                    }
                    // MX-style extras — same single row.
                    CtrlBtn(
                        com.bruno.tv.R.drawable.ic_bs_speedometer2, "Playback speed",
                        badge = "x${SPEEDS[speedIdx]}", active = speedIdx != 1,
                    ) {
                        controlsTick++
                        speedIdx = (speedIdx + 1) % SPEEDS.size
                        player.setPlaybackSpeed(SPEEDS[speedIdx])
                    }
                    if (!isLive) {
                        CtrlBtn(
                            com.bruno.tv.R.drawable.ic_bs_arrow_left_right, "A-B repeat",
                            badge = when { abB >= 0 -> "AB"; abA >= 0 -> "A"; else -> null },
                            active = abA >= 0,
                        ) {
                            controlsTick++
                            when {
                                abA < 0 -> abA = player.currentPosition
                                abB < 0 -> abB = player.currentPosition
                                else -> { abA = -1L; abB = -1L }
                            }
                        }
                    }
                    CtrlBtn(
                        com.bruno.tv.R.drawable.ic_bs_moon_stars_fill, "Sleep timer",
                        badge = if (sleepMin > 0) "$sleepMin" else null,
                        active = sleepMin > 0,
                    ) {
                        controlsTick++
                        sleepMin = when (sleepMin) {
                            0 -> 15; 15 -> 30; 30 -> 45; 45 -> 60; else -> 0
                        }
                        sleepAtMs =
                            if (sleepMin > 0) System.currentTimeMillis() + sleepMin * 60_000L
                            else 0L
                    }
                    CtrlBtn(com.bruno.tv.R.drawable.ic_bs_lock_fill, "Lock controls") {
                        locked = true
                        subDialog = false; audioMenu = false; controlsVisible = false
                    }
                }
            }
        }

        // Locked overlay — keys are swallowed until BACK unlocks.
        if (locked) {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painterResource(com.bruno.tv.R.drawable.ic_bs_lock_fill), null,
                    Modifier.size(38.dp), colorFilter = ColorFilter.tint(Color.White),
                )
                if (showLockHint) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Locked — press BACK to unlock",
                        fontSize = 13.sp, color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.7f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Exit confirmation — shown when BACK is pressed with the bar hidden.
        LaunchedEffect(exitDialog) {
            if (exitDialog) {
                delay(150)
                runCatching { stayFr.requestFocus() }
            }
        }
        if (exitDialog) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF171A24))
                        .padding(horizontal = 30.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Exit playback?", fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold, color = Color.White,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Do you want to exit the player?",
                        fontSize = 13.sp, color = HisaMuted,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        DialogBtn("Stay", fr = stayFr) { exitDialog = false }
                        DialogBtn("Exit") {
                            (context as? androidx.activity.ComponentActivity)
                                ?.onBackPressedDispatcher?.onBackPressed()
                        }
                    }
                }
            }
        }

        // OpenSubtitles picker — matches for this movie; pick one to download + apply.
        if (subDialog) {
            SubtitleDialog(
                query = subQuery,
                onQueryChange = { subQuery = it },
                list = osdbList,
                applying = osdbApplying,
                error = osdbError,
                quota = osdbQuota,
                fr = menuFr,
                onOff = {
                    selectSubtitle(player, emptyList(), -1)
                    subDialog = false
                },
                onPick = { r ->
                    osdbApplying = true
                    osdbError = null
                    scope.launch {
                        val file = withContext(Dispatchers.IO) {
                            val link = SubtitleRepository.linkForFile(r.fileId)
                                ?: return@withContext null
                            val f = File(context.filesDir, "subs/osdb_${r.fileId}.srt")
                            if (SubtitleRepository.downloadSrt(link, f)) f else null
                        }
                        osdbApplying = false
                        if (file != null) {
                            runCatching { applySubtitle(file) }
                                .onSuccess { subDialog = false }
                                .onFailure { osdbError = it.message ?: "apply failed" }
                        } else {
                            osdbError = SubtitleRepository.lastError ?: "download failed"
                        }
                    }
                },
                onClose = { subDialog = false },
            )
        }
    }

    // Keep the screen awake the whole time the player is on screen (no daydream).
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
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

/** One circular control button — Bootstrap icon, white when focused. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CtrlBtn(
    icon: Int,
    desc: String,
    modifier: Modifier = Modifier,
    big: Boolean = false,
    active: Boolean = false,
    badge: String? = null,
    fr: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val tint = if (focused) Color.Black else Color.White
    Box {
        Button(
            onClick = onClick,
            colors = ButtonDefaults.colors(
                containerColor = if (active) HisaAccent else Color.White.copy(alpha = 0.14f),
                contentColor = Color.White,
                focusedContainerColor = Color.White,
                focusedContentColor = Color.Black,
            ),
            modifier = modifier
                .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
                .onFocusChanged { focused = it.isFocused },
        ) {
            Box(
                Modifier.size(if (big) 34.dp else 26.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painterResource(icon), desc,
                    Modifier.size(if (big) 30.dp else 20.dp),
                    colorFilter = ColorFilter.tint(tint),
                )
                if (badge != null) {
                    Text(
                        badge, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold,
                        color = tint,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
        // Bootstrap-style tooltip over the focused button.
        if (focused) {
            Text(
                desc, fontSize = 11.sp, color = Color.White, maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-34).dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.9f))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            )
        }
    }
}

/** Small text button for the exit-confirm dialog — white pill when focused. */
@Composable
private fun DialogBtn(
    label: String,
    fr: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var f by remember { mutableStateOf(false) }
    Text(
        label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        color = if (f) Color.Black else Color.White,
        modifier = Modifier
            .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
            .onFocusChanged { f = it.isFocused }
            .clip(RoundedCornerShape(8.dp))
            .background(if (f) Color.White else Color.White.copy(alpha = 0.12f))
            .clickable { onClick() }
            .focusable()
            .padding(horizontal = 22.dp, vertical = 9.dp),
    )
}

/** One track found inside player.currentTracks. */
private class MenuTrack(val group: Tracks.Group, val trackIndex: Int, val label: String)

private fun collectTracks(player: Player, type: Int): List<MenuTrack> =
    player.currentTracks.groups.filter { it.type == type }.flatMap { g ->
        (0 until g.length).map { i ->
            val f = g.getTrackFormat(i)
            MenuTrack(
                g, i,
                f.label ?: f.language?.uppercase() ?: "Track ${i + 1}",
            )
        }
    }

private fun selectAudio(player: Player, opts: List<MenuTrack>, i: Int) {
    val t = opts.getOrNull(i) ?: return
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.trackIndex))
        .build()
}

/** i < 0 disables subtitles entirely. */
private fun selectSubtitle(player: Player, opts: List<MenuTrack>, i: Int) {
    val b = player.trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, i < 0)
    if (i >= 0) {
        val t = opts[i]
        b.setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.trackIndex))
    }
    player.trackSelectionParameters = b.build()
}

@Composable
private fun TrackMenu(
    title: String,
    options: List<String>,
    offOption: Boolean,
    firstFr: FocusRequester,
    onPick: (Int) -> Unit,
) {
    val labels = if (offOption) listOf("Off") + options else options
    Column(
        Modifier
            .width(240.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HisaTile)
            .padding(6.dp),
    ) {
        Text(
            title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = HisaMuted,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
        if (labels.isEmpty()) {
            Text(
                "No tracks found", fontSize = 13.sp, color = HisaMuted,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        labels.forEachIndexed { i, label ->
            var f by remember { mutableStateOf(false) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .then(if (i == 0) Modifier.focusRequester(firstFr) else Modifier)
                    .onFocusChanged { f = it.isFocused }
                    .background(if (f) HisaAccent else Color.Transparent)
                    .clickable { onPick(i) }
                    .focusable()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, fontSize = 13.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** CC dialog: edit the title, then pick an OpenSubtitles match to download + apply. */
@Composable
private fun SubtitleDialog(
    query: String,
    onQueryChange: (String) -> Unit,
    list: List<SubtitleRepository.SubResult>?,
    applying: Boolean,
    error: String?,
    quota: SubtitleRepository.Quota?,
    fr: FocusRequester,
    onOff: () -> Unit,
    onPick: (SubtitleRepository.SubResult) -> Unit,
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(22.dp),
        ) {
            Text(
                "Subtitles", fontSize = 18.sp,
                fontWeight = FontWeight.Bold, color = Color.White,
            )
            Spacer(Modifier.height(10.dp))

            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                cursorBrush = SolidColor(HisaAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text("Type movie name…", fontSize = 15.sp, color = HisaMuted)
                    }
                    inner()
                },
            )
            Spacer(Modifier.height(14.dp))

            SubRow(
                "Subtitles: Off", meta = null,
                fr = if (list.isNullOrEmpty()) fr else null,
                onClick = onOff,
            )
            Spacer(Modifier.height(10.dp))

            when {
                applying -> Text(
                    "Downloading subtitle…", fontSize = 13.sp, color = HisaMuted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                list == null -> Text(
                    "Searching OpenSubtitles…", fontSize = 13.sp, color = HisaMuted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                list.isEmpty() -> Text(
                    "No matches found", fontSize = 13.sp, color = HisaMuted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                else -> LazyColumn(
                    Modifier.heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(list) { r ->
                        SubRow(
                            label = r.release.ifBlank { r.fileName },
                            meta = buildString {
                                append("en · ${r.downloads} downloads")
                                if (r.hearingImpaired) append(" · SDH")
                            },
                            fr = if (r == list.first()) fr else null,
                        ) { onPick(r) }
                    }
                }
            }
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Download failed: $error",
                    fontSize = 12.sp, color = Color(0xFFEF9A9A),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (quota != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Downloads left today: ${quota.remaining}/${quota.allowed}" +
                        " · resets in ${quota.resetIn}",
                    fontSize = 11.sp, color = HisaMuted,
                )
            }
        }
    }
}

/** One selectable row inside the subtitle dialog. */
@Composable
private fun SubRow(
    label: String,
    meta: String?,
    fr: FocusRequester?,
    onClick: () -> Unit,
) {
    var f by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
            .onFocusChanged { f = it.isFocused }
            .background(if (f) HisaAccent else Color.White.copy(alpha = 0.06f))
            .clickable { onClick() }
            .focusable()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                label, fontSize = 13.sp, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (meta != null) {
                Text(
                    meta, fontSize = 11.sp,
                    color = if (f) Color.White.copy(alpha = 0.9f) else HisaMuted,
                )
            }
        }
    }
}

private val SPEEDS = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

private fun aspectName(mode: Int) = when (mode) {
    AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Fill"
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Zoom"
    AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH -> "Fixed width"
    AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT -> "Fixed height"
    else -> "Fit"
}

/** Compact duration for the progress pill — "42m" or "1h 26m". */
private fun fmtLen(ms: Long): String {
    val m = (ms / 60_000).coerceAtLeast(0)
    return if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
}

private fun fmtTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
