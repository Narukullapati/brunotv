package com.bruno.tv.ui

import android.app.Activity
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.bruno.tv.data.MixedDataSource
import com.bruno.tv.data.NasStore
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

    // Local subtitle for this item: a file cached under its stream key, or
    // a user-dropped file in Android/data/com.bruno.tv/files/(subs/) whose
    // name matches the title (.srt/.vtt/.ass/.ssa/.sub). No network needed.
    fun findLocalSub(): File? {
        val dirs = listOfNotNull(
            File(context.filesDir, "subs"),
            context.getExternalFilesDir("subs"),
            context.getExternalFilesDir(null),
        )
        val exts = setOf("srt", "vtt", "ass", "ssa", "sub")
        fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        val want = norm(subtitleQuery.ifBlank { title })
        val key = resumeKey.hashCode().toString()
        for (dir in dirs) {
            dir.listFiles()?.firstOrNull { f ->
                f.isFile && f.length() > 0 &&
                    f.extension.lowercase() in exts && f.nameWithoutExtension == key
            }?.let { return it }
        }
        if (want.isEmpty()) return null
        for (dir in dirs) {
            dir.listFiles()?.firstOrNull { f ->
                f.isFile && f.length() > 0 && f.extension.lowercase() in exts &&
                    norm(f.nameWithoutExtension).let { n ->
                        n.isNotEmpty() && (want.contains(n) || n.contains(want))
                    }
            }?.let { return it }
        }
        return null
    }

    // Subtitle priority: local file → (toggle ON → OpenSubtitles auto-fetch)
    // → embedded stream subs via autoShowText. Downloads never happen on
    // their own — the toggle is default OFF and manual CC picks stay manual.
    var autoSubs by remember { mutableStateOf(com.bruno.tv.data.UiPrefs.autoSubsEnabled) }
    val srtFile by produceState<File?>(null, autoSubs) {
        findLocalSub()?.let { value = it; return@produceState }
        // NAS share's subs folder — a file whose name matches this title.
        if (NasStore.configured()) {
            val hit = withContext(Dispatchers.IO) {
                NasStore.findSub(subtitleQuery.ifBlank { title })
            }
            if (hit != null) {
                val f = File(context.filesDir, "subs/${resumeKey.hashCode()}.srt")
                if (withContext(Dispatchers.IO) { NasStore.copyToLocal(hit, f) }) {
                    value = f
                }
                return@produceState
            }
        }
        if (!autoSubs || subtitleQuery.isBlank() || !SubtitleRepository.configured()) {
            return@produceState
        }
        val f = File(context.filesDir, "subs/${resumeKey.hashCode()}.srt")
        val link = SubtitleRepository.findSubtitleUrl(subtitleQuery)
        if (link != null && SubtitleRepository.downloadSrt(link, f)) value = f
    }

    val player = remember {
        ExoPlayer.Builder(context).setSeekBackIncrementMs(SEEK_STEP_MS)
            .setSeekForwardIncrementMs(SEEK_STEP_MS)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(MixedDataSource.Factory(context))
            )
            .build()
    }
    val introAnim = com.bruno.tv.data.UiPrefs.animEnabled

    LaunchedEffect(player) {
        val item = MediaItem.Builder().setUri(url).build()
        player.setMediaItem(item)
        player.prepare()
        ResumeStore.positions[resumeKey]?.takeIf { it > 15_000L }?.let { player.seekTo(it) }
        // Intro card plays first — hold playback paused (still buffers) until
        // the intro ends or is skipped, so stream audio doesn't bleed through.
        player.playWhenReady = !introAnim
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
    var nasPick by remember { mutableStateOf(false) }   // NAS subtitle browser open
    var subsOff by remember { mutableStateOf(false) }   // user picked "Subtitles: Off"
    var subQuery by remember { mutableStateOf("") }
    var audioMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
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

    // Seek feedback — repeated -10s/+10s presses accumulate ("« -30s") and
    // show the landing position; clears ~1.4s after the last press.
    var seekDeltaMs by remember { mutableLongStateOf(0L) }
    var seekTick by remember { mutableIntStateOf(0) }
    fun nudgeSeek(back: Boolean) {
        if (back) { player.seekBack(); seekDeltaMs -= SEEK_STEP_MS }
        else { player.seekForward(); seekDeltaMs += SEEK_STEP_MS }
        seekTick++
    }

    // Branded pre-roll: the studio intro plays over the player while the
    // stream buffers; content appears once the intro ended (or was skipped)
    // AND the stream rendered its first frame. "Animations off" skips the
    // video but keeps the Loading card until the first frame.
    var streamReady by remember { mutableStateOf(false) }
    var introDone by remember { mutableStateOf(!com.bruno.tv.data.UiPrefs.animEnabled) }
    var introSkipped by remember { mutableStateOf(false) }
    val introVisible = !(introDone || introSkipped) || !streamReady

    fun togglePlay() { if (player.isPlaying) player.pause() else player.play() }
    fun showControls() { controlsVisible = true; controlsTick++ }

    // Intro finished or skipped → release the stream's audio/video.
    LaunchedEffect(introDone, introSkipped) {
        if (introDone || introSkipped) player.playWhenReady = true
    }
    // Never trap the viewer on the intro card: force the reveal if the
    // stream hasn't produced a frame after 15s (player's own error UI can
    // take it from there).
    LaunchedEffect(Unit) {
        delay(15_000)
        streamReady = true
    }

    // Top-right elapsed/left pill flashes 5s on any key press (matches the
    // launcher overlay widgets), then hides until the next interaction.
    var pillVisible by remember { mutableStateOf(false) }
    LaunchedEffect(controlsTick) {
        pillVisible = controlsTick > 0
        delay(5_000)
        pillVisible = false
    }

    // Seek badge fades ~1.4s after the last seek press.
    LaunchedEffect(seekTick) {
        delay(1_400)
        seekDeltaMs = 0
    }

    // Apply a .srt/.vtt/.ssa mid-playback: rebuild the media item, keep position.
    fun applySubtitle(f: File) {
        subsOff = false
        val raw = runCatching {
            f.inputStream().use { it.readNBytes(4096) }
        }.getOrDefault(ByteArray(0))
        val head = String(raw, Charsets.ISO_8859_1)
        // ISO-8859-1 catches UTF-8/ASCII subs; a UTF-16 pass covers the rest.
        val head16 = String(raw, Charsets.UTF_16)
        if (!head.contains("-->") && !head.contains("[Script Info") &&
            !head16.contains("-->")
        ) {
            throw IllegalArgumentException("not a subtitle file")
        }
        val mime = when {
            head.contains("WEBVTT") -> MimeTypes.TEXT_VTT
            head.contains("[Script Info") -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        val item = MediaItem.Builder().setUri(url)
            .setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(f))
                        .setId("srt0")
                        .setMimeType(mime)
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

    // Auto-subs toggle ON → the fetched file attaches itself once it lands.
    LaunchedEffect(srtFile) { srtFile?.let { applySubtitle(it) } }

    // "From file…" — pick a sideloaded subtitle via the system document UI.
    val pickSub = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            osdbApplying = true
            val f = withContext(Dispatchers.IO) {
                runCatching {
                    // Saved under the stream key → auto-loads on later plays.
                    val dest = File(context.filesDir, "subs/${resumeKey.hashCode()}.srt")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { input.copyTo(it) }
                    }
                    dest.takeIf { it.length() > 0 }
                }.getOrNull()
            }
            osdbApplying = false
            if (f != null) {
                runCatching { applySubtitle(f) }
                    .onSuccess { subDialog = false }
                    .onFailure { osdbError = it.message ?: "apply failed" }
            } else osdbError = "couldn't read that file"
        }
    }

    LaunchedEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onRepeatModeChanged(mode: Int) { repeatMode = mode }
            override fun onTracksChanged(tracks: Tracks) {
                tracksTick++
                // Embedded (Xtream) or sideloaded subs: show by default unless
                // the user explicitly turned subtitles off.
                if (!subsOff) autoShowText(player, tracks)
            }
            override fun onRenderedFirstFrame() { streamReady = true }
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

    // Refresh position/live flags twice a second; drives the seekbar,
    // the A-B loop, and the sleep timer.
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
    LaunchedEffect(controlsVisible, controlsTick, isPlaying, subDialog, audioMenu, moreMenu) {
        if (controlsVisible && isPlaying && !subDialog && !audioMenu && !moreMenu) {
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
                playFr.requestFocus()
            } else {
                rootFr.requestFocus()
            }
        }
    }
    LaunchedEffect(subDialog, audioMenu, moreMenu, osdbList != null) {
        if (!subDialog && !audioMenu && !moreMenu) {
            delay(150)   // dialog closed — hand focus back to play
            runCatching {
                if (controlsVisible) playFr.requestFocus()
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
                // Flash the launcher watermark ~5s on any interaction.
                if (down) com.bruno.tv.util.PlaybackBeacon.pulse(context)
                // Intro card showing: OK/BACK skips it; everything else is
                // swallowed so the controls can't pop up under the overlay.
                if (introVisible && introAnim && !introDone && !introSkipped) {
                    if (down && (ev.key == Key.Back || ev.key == Key.DirectionCenter ||
                            ev.key == Key.Enter || ev.key == Key.NumPadEnter)
                    ) introSkipped = true
                    return@onPreviewKeyEvent true
                }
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
                            subDialog || audioMenu || moreMenu -> {
                                subDialog = false; audioMenu = false; moreMenu = false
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
                        showControls(); nudgeSeek(true); consumedKeys += ev.key; true
                    }
                    Key.MediaFastForward -> {
                        showControls(); nudgeSeek(false); consumedKeys += ev.key; true
                    }
                    else -> {
                        if (!controlsVisible && !exitDialog) {
                            when (ev.key) {
                                Key.DirectionLeft -> { nudgeSeek(true); showControls() }
                                Key.DirectionRight -> { nudgeSeek(false); showControls() }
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

        // Top-right corner: progress pill — "42m elapsed · 1h 26m left".
        // Flashes on any D-pad press, hides ~5s after the last interaction.
        if (pillVisible) {
            Column(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(20.dp),
                horizontalAlignment = Alignment.End,
            ) {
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
        }

        // Transient seek badge — accumulates repeated presses ("« -30s")
        // and shows where playback will land.
        if (seekDeltaMs != 0L && !locked) {
            Row(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painterResource(
                        if (seekDeltaMs < 0) com.bruno.tv.R.drawable.ic_bs_arrow_counterclockwise
                        else com.bruno.tv.R.drawable.ic_bs_arrow_clockwise,
                    ), null,
                    Modifier.size(22.dp), colorFilter = ColorFilter.tint(Color.White),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "${if (seekDeltaMs > 0) "+" else "−"}${kotlin.math.abs(seekDeltaMs) / 1000}s" +
                        "  ·  ${fmtTime(posMs)}",
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                )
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
                                                Key.DirectionLeft -> nudgeSeek(true)
                                                Key.DirectionRight -> nudgeSeek(false)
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

                // "More" menu — secondary controls live here so the main row
                // stays lean. Label shows the current value; cycling options
                // (aspect/repeat/speed/A-B/sleep) keep the menu open.
                if (moreMenu) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        val items = buildList {
                            if (!isLive) {
                                add("Restart" to {
                                    controlsTick++; player.seekTo(0); moreMenu = false
                                })
                                add("Skip to end" to {
                                    controlsTick++
                                    if (durMs > 0) player.seekTo(durMs - 1_000)
                                    moreMenu = false
                                })
                            }
                            add("Aspect ratio · ${aspectName(resizeMode)}" to {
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
                            })
                            add(
                                "Repeat · ${
                                    when (repeatMode) {
                                        Player.REPEAT_MODE_ONE -> "One"
                                        Player.REPEAT_MODE_ALL -> "All"
                                        else -> "Off"
                                    }
                                }" to {
                                    controlsTick++
                                    player.repeatMode = when (repeatMode) {
                                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
                                        Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
                                        else -> Player.REPEAT_MODE_OFF
                                    }
                                },
                            )
                            add("Speed · x${SPEEDS[speedIdx]}" to {
                                controlsTick++
                                speedIdx = (speedIdx + 1) % SPEEDS.size
                                player.setPlaybackSpeed(SPEEDS[speedIdx])
                            })
                            if (!isLive) {
                                add(
                                    "A-B repeat · ${
                                        when { abB >= 0 -> "A-B on"; abA >= 0 -> "Point A set"; else -> "Off" }
                                    }" to {
                                        controlsTick++
                                        when {
                                            abA < 0 -> abA = player.currentPosition
                                            abB < 0 -> abB = player.currentPosition
                                            else -> { abA = -1L; abB = -1L }
                                        }
                                    },
                                )
                            }
                            add(
                                "Sleep timer · ${if (sleepMin > 0) "$sleepMin min" else "Off"}" to {
                                    controlsTick++
                                    sleepMin = when (sleepMin) {
                                        0 -> 15; 15 -> 30; 30 -> 45; 45 -> 60; else -> 0
                                    }
                                    sleepAtMs =
                                        if (sleepMin > 0) System.currentTimeMillis() + sleepMin * 60_000L
                                        else 0L
                                },
                            )
                            add(
                                "Auto subs · ${if (autoSubs) "On" else "Off"}" to {
                                    controlsTick++
                                    autoSubs = !autoSubs
                                    com.bruno.tv.data.UiPrefs.autoSubsEnabled = autoSubs
                                },
                            )
                            add("Lock controls" to {
                                locked = true
                                subDialog = false; audioMenu = false; moreMenu = false
                                controlsVisible = false
                            })
                        }
                        TrackMenu(
                            title = "More",
                            options = items.map { it.first },
                            offOption = false,
                            firstFr = menuFr,
                            onPick = { i -> items[i].second() },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    // Left group — seek + subtitles.
                    if (!isLive) {
                        CtrlBtn(
                            com.bruno.tv.R.drawable.ic_bs_arrow_counterclockwise,
                            "Back 30s", badge = "30",
                        ) { controlsTick++; player.seekBack() }
                        CtrlBtn(
                            com.bruno.tv.R.drawable.ic_bs_arrow_clockwise,
                            "Forward 30s", badge = "30",
                        ) { controlsTick++; player.seekForward() }
                    }
                    CtrlBtn(com.bruno.tv.R.drawable.ic_bs_badge_cc_fill, "Subtitles") {
                        controlsTick++; audioMenu = false; moreMenu = false
                        subQuery = subtitleQuery.ifBlank { title }
                        subDialog = true
                    }

                    // Center — Play/Pause, the default-focused control.
                    CtrlBtn(
                        if (isPlaying) com.bruno.tv.R.drawable.ic_bs_pause_fill
                        else com.bruno.tv.R.drawable.ic_bs_play_fill,
                        if (isPlaying) "Pause" else "Play", big = true, fr = playFr,
                    ) { controlsTick++; togglePlay() }

                    // Right group — audio + everything else.
                    CtrlBtn(com.bruno.tv.R.drawable.ic_bs_music_note_beamed, "Audio tracks") {
                        controlsTick++; subDialog = false; moreMenu = false
                        audioMenu = !audioMenu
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
                        com.bruno.tv.R.drawable.ic_bs_three_dots, "More",
                        active = moreMenu,
                    ) {
                        controlsTick++; subDialog = false; audioMenu = false
                        moreMenu = !moreMenu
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

        // Subtitle picker — built-in (embedded) tracks first, then
        // OpenSubtitles matches to download + apply.
        if (subDialog) {
            val builtInTracks = collectTracks(player, C.TRACK_TYPE_TEXT)
            SubtitleDialog(
                query = subQuery,
                onQueryChange = { subQuery = it },
                list = osdbList,
                builtIn = builtInTracks.map { it.label },
                applying = osdbApplying,
                error = osdbError,
                quota = osdbQuota,
                fr = menuFr,
                onOff = {
                    subsOff = true
                    selectSubtitle(player, emptyList(), -1)
                    subDialog = false
                },
                onBuiltIn = { i ->
                    subsOff = false
                    selectSubtitle(player, builtInTracks, i)
                    subDialog = false
                },
                onFromFile = { pickSub.launch(arrayOf("*/*")) },
                onFromNas = {
                    if (NasStore.configured()) nasPick = true
                    else osdbError = "NAS not configured — set it in Settings"
                },
                onPick = { r ->
                    osdbApplying = true
                    osdbError = null
                    scope.launch {
                        val file = withContext(Dispatchers.IO) {
                            val f = File(context.filesDir, "subs/osdb_${r.fileId}.srt")
                            // Cached from an earlier pick — reuse, save quota.
                            if (f.isFile && f.length() > 0) return@withContext f
                            val link = SubtitleRepository.linkForFile(r.fileId)
                                ?: return@withContext null
                            if (SubtitleRepository.downloadSrt(link, f)) f else null
                        }
                        // Mirror downloads into the NAS subs folder — best effort.
                        if (file != null && NasStore.configured()) {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    NasStore.saveSub(
                                        r.release.ifBlank { r.fileName }
                                            .ifBlank { file.name }
                                            .let { if (it.contains('.')) it else "$it.srt" },
                                        file.readBytes(),
                                    )
                                }
                            }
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

        // NAS subtitle browser — pick a file on the share → copy → apply.
        if (nasPick) {
            NasPickDialog(
                onPick = { entry ->
                    nasPick = false
                    osdbApplying = true
                    scope.launch {
                        val f = File(context.filesDir, "subs/${resumeKey.hashCode()}.srt")
                        val ok = withContext(Dispatchers.IO) {
                            NasStore.copyToLocal(entry.relPath, f)
                        }
                        osdbApplying = false
                        if (ok) {
                            runCatching { applySubtitle(f) }
                                .onSuccess { subDialog = false }
                                .onFailure { osdbError = it.message ?: "apply failed" }
                        } else {
                            osdbError = NasStore.lastError ?: "couldn't copy from NAS"
                        }
                    }
                },
                onClose = { nasPick = false },
            )
        }

        // Branded pre-roll — the studio intro plays over the player while the
        // stream buffers; content reveals once the intro ended (or was
        // skipped) AND the stream rendered a frame. If the intro finishes
        // first, its last frame stays up with a Loading hint. With
        // "animations off" the video is skipped but the Loading card stays.
        if (introVisible) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (introAnim && !introDone && !introSkipped) {
                    IntroVideo(
                        onEnd = { introDone = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    AndroidView(
                        factory = { ctx ->
                            android.widget.ImageView(ctx).apply {
                                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                                setImageResource(com.bruno.tv.R.drawable.bruno_intro)
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    Text(
                        "Loading…", fontSize = 16.sp,
                        color = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 60.dp),
                    )
                }
            }
        }
    }

    // Keep the screen awake the whole time the player is on screen (no daydream).
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    // Tell the launcher overlay Bruno TV is playing (internal player).
    DisposableEffect(Unit) {
        com.bruno.tv.util.PlaybackBeacon.setInternal(context, true)
        onDispose { com.bruno.tv.util.PlaybackBeacon.setInternal(context, false) }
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
                containerColor = if (active) HisaFocus else Color.White.copy(alpha = 0.14f),
                contentColor = Color.White,
                focusedContainerColor = HisaFocus,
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
            MenuTrack(g, i, trackLabel(g.getTrackFormat(i), i))
        }
    }

/** ISO-639-2 (3-letter) names — Locale covers the rest. */
private val ISO3_LANGS = mapOf(
    "eng" to "English", "hin" to "Hindi", "tel" to "Telugu", "tam" to "Tamil",
    "mal" to "Malayalam", "kan" to "Kannada", "ben" to "Bengali", "pan" to "Punjabi",
    "mar" to "Marathi", "guj" to "Gujarati", "urd" to "Urdu", "spa" to "Spanish",
    "fre" to "French", "fra" to "French", "ger" to "German", "deu" to "German",
    "ita" to "Italian", "por" to "Portuguese", "rus" to "Russian", "jpn" to "Japanese",
    "kor" to "Korean", "chi" to "Chinese", "zho" to "Chinese", "ara" to "Arabic",
    "tur" to "Turkish", "tha" to "Thai", "vie" to "Vietnamese", "ind" to "Indonesian",
    "nep" to "Nepali", "ori" to "Odia", "asm" to "Assamese", "bho" to "Bhojpuri",
)

/** "tel"/"te"/"und" → "Telugu"/"Telugu"/null via ISO map + Locale. */
internal fun langDisplay(code: String?): String? =
    code?.lowercase()?.takeIf { it != "und" && it.isNotBlank() }?.let { c ->
        ISO3_LANGS[c] ?: runCatching { java.util.Locale(c).displayLanguage }
            .getOrNull()?.takeIf { it.isNotBlank() && !it.equals(code, true) }
    }

/** "English", "Telugu · Commentary" — language name plus a meaningful label. */
internal fun trackLabel(f: Format, i: Int): String {
    val base = langDisplay(f.language) ?: f.label
        ?: f.language?.uppercase() ?: "Track ${i + 1}"
    return if (f.label != null && !f.label.equals(base, true) &&
        !f.label.equals(f.language, true)
    ) "$base · ${f.label}" else base
}

private fun selectAudio(player: Player, opts: List<MenuTrack>, i: Int) {
    val t = opts.getOrNull(i) ?: return
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.trackIndex))
        .build()
}

/**
 * Auto-selects a text track when the stream exposes one — prefers a group
 * carrying a DEFAULT-flagged track (sideloaded .srt), else the first group.
 * No-op when a text track is already selected or none exists.
 */
private fun autoShowText(player: Player, tracks: Tracks) {
    val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    if (textGroups.isEmpty() || textGroups.any { it.isSelected }) return
    val g = textGroups.firstOrNull { grp ->
        (0 until grp.length).any {
            grp.getTrackFormat(it).selectionFlags and C.SELECTION_FLAG_DEFAULT != 0
        }
    } ?: textGroups.first()
    val idx = (0 until g.length).indexOfFirst { g.isTrackSupported(it) }
    if (idx < 0) return
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, idx))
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
                    .background(if (f) HisaFocus else Color.Transparent)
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
    builtIn: List<String>,
    applying: Boolean,
    error: String?,
    quota: SubtitleRepository.Quota?,
    fr: FocusRequester,
    onOff: () -> Unit,
    onBuiltIn: (Int) -> Unit,
    onFromFile: () -> Unit,
    onFromNas: () -> Unit,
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
                fr = if (list.isNullOrEmpty() && builtIn.isEmpty()) fr else null,
                onClick = onOff,
            )
            SubRow(
                "From file…", meta = "pick a downloaded .srt / .vtt / .ass",
                fr = null,
                onClick = onFromFile,
            )
            SubRow(
                "From NAS…",
                meta = if (com.bruno.tv.data.NasStore.configured())
                    "browse \\\\${com.bruno.tv.data.NasStore.host}\\${com.bruno.tv.data.NasStore.share}"
                else "network share — not configured",
                fr = null,
                onClick = onFromNas,
            )
            Spacer(Modifier.height(10.dp))

            if (builtIn.isNotEmpty()) {
                Text(
                    "Built-in", fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold, color = HisaMuted,
                )
                Spacer(Modifier.height(4.dp))
                builtIn.forEachIndexed { i, label ->
                    SubRow(
                        label = label, meta = "from stream",
                        fr = if (i == 0) fr else null,
                    ) { onBuiltIn(i) }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "OpenSubtitles", fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold, color = HisaMuted,
                )
                Spacer(Modifier.height(4.dp))
            }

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
                            fr = if (r == list.first() && builtIn.isEmpty()) fr else null,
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
            .background(if (f) HisaFocus else Color.White.copy(alpha = 0.06f))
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

/** D-pad seek step — LEFT/RIGHT jumps 30s each way. */
private const val SEEK_STEP_MS = 30_000L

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
