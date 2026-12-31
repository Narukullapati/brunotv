package com.bruno.tv.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.bruno.tv.data.Episode
import com.bruno.tv.data.ResumeStore
import com.bruno.tv.data.SeriesDetail
import com.bruno.tv.data.SeriesItem
import com.bruno.tv.data.SubtitleRepository
import com.bruno.tv.data.Vod
import com.bruno.tv.data.VodDetail
import com.bruno.tv.data.XtreamRepository
import com.bruno.tv.util.rememberUrlPainter
import kotlinx.coroutines.launch

/** Detail page for a movie or series — Netflix-style info panel + actions. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun DetailScreen(item: Any, onPlay: (Screen.Player) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ResumeStore.load(context)
    com.bruno.tv.data.FavoritesStore.load(context)

    val vod = item as? Vod
    val seriesItem = item as? SeriesItem

    // Season picker state — null = show season thumbnails, else that season's episodes.
    var selectedSeason by remember(item) { mutableStateOf<Int?>(null) }
    var lastSeason by remember(item) { mutableStateOf<Int?>(null) }
    val seasonFr = remember { androidx.compose.ui.focus.FocusRequester() }
    val epFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.activity.compose.BackHandler(enabled = selectedSeason != null) {
        lastSeason = selectedSeason
        selectedSeason = null
    }

    var vodInfoDone by remember { mutableStateOf(false) }
    var seriesInfoDone by remember { mutableStateOf(false) }
    var seriesRefresh by remember { mutableStateOf(0) }
    var seriesRefreshing by remember { mutableStateOf(false) }
    val vodInfo by produceState<VodDetail?>(null, vod?.streamId) {
        vodInfoDone = false
        vod?.let { value = XtreamRepository.vodInfo(it.streamId) }
        vodInfoDone = true
    }
    val seriesInfo by produceState<SeriesDetail?>(null, seriesItem?.seriesId, seriesRefresh) {
        if (value == null) seriesInfoDone = false   // keep the screen up on refresh
        seriesItem?.let { value = XtreamRepository.seriesInfo(it.seriesId) }
        seriesInfoDone = true
        seriesRefreshing = false
    }

    val title = vod?.name ?: seriesItem?.name ?: ""
    var castPopup by remember { mutableStateOf<com.bruno.tv.data.TmdbCast?>(null) }
    var mxError by remember { mutableStateOf<String?>(null) }
    var trailerOpen by remember { mutableStateOf(false) }
    var trailerWasOpen by remember { mutableStateOf(false) }
    var infoOpen by remember { mutableStateOf(false) }
    var streamProbe by remember { mutableStateOf<StreamProbe?>(null) }
    var probing by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(infoOpen) {
        if (infoOpen && streamProbe == null && !probing) {
            probing = true
            val url = vod?.streamUrl()
                ?: seriesInfo?.episodes?.firstOrNull()?.streamUrl()
            streamProbe = url?.let { probeStream(context, it) }
                ?: StreamProbe(null, emptyList(), emptyList(), probed = false)
            probing = false
        }
    }
    val trailerFr = remember { androidx.compose.ui.focus.FocusRequester() }
    // Back from the trailer modal (or the YouTube app) → focus returns here.
    androidx.compose.runtime.LaunchedEffect(trailerOpen) {
        if (!trailerOpen && trailerWasOpen) {
            runCatching { trailerFr.requestFocus() }
        }
        trailerWasOpen = trailerOpen
    }
    // TMDB enrichment: story + cast photos + backdrop when Xtream lacks them.
    var tmdbDone by remember { mutableStateOf(false) }
    val tmdb by produceState<com.bruno.tv.data.TmdbInfo?>(null, title) {
        tmdbDone = false
        if (vod != null || seriesItem != null) {
            // Category name carries the language too ("TELUGU | 2026") -- pass it
            // when the title itself has no "(Telugu)" tag.
            val catId = vod?.categoryId ?: seriesItem?.categoryId
            val catName = com.bruno.tv.data.XtreamRepository
                .categoryMap(if (vod != null) "vod" else "series")[catId]
            value = com.bruno.tv.data.TmdbRepository.lookup(
                title, isSeries = seriesItem != null,
                langHint = com.bruno.tv.data.TmdbRepository.langCodeOfCategory(catName),
            )
        }
        tmdbDone = true
    }
    // Centered spinner while the movie info + TMDB cast are still loading.
    val infoLoading = (vod != null && !vodInfoDone) ||
        (seriesItem != null && !seriesInfoDone) || !tmdbDone

    val image = vodInfo?.backdrop?.takeIf { it.isNotBlank() }
        ?: seriesInfo?.backdrop?.takeIf { it.isNotBlank() }
        ?: tmdb?.backdrop?.takeIf { it.isNotBlank() }
        ?: vod?.icon ?: seriesItem?.cover ?: ""
    val plot = vodInfo?.plot?.takeIf { it.isNotBlank() }
        ?: seriesInfo?.plot?.takeIf { it.isNotBlank() }
        ?: tmdb?.overview ?: ""
    val meta = buildList {
        vod?.rating?.toFloatOrNull()?.takeIf { it > 0 }?.let { add("★ %.1f".format(it * 2)) }
        seriesItem?.rating?.toFloatOrNull()?.takeIf { it > 0 }?.let { add("★ %.1f".format(it)) }
        (Regex("(19|20)\\d{2}").find(title)?.value
            ?: tmdb?.releaseDate?.take(4))?.let { add(it) }
        tmdb?.language?.takeIf { it.isNotBlank() }?.let { add(it) }
        tmdb?.country?.takeIf { it.isNotBlank() }?.let { add(it) }
        (vodInfo?.genre?.takeIf { it.isNotBlank() }
            ?: seriesInfo?.genre?.takeIf { it.isNotBlank() }
            ?: tmdb?.genres?.take(3)?.joinToString(", ")?.takeIf { it.isNotBlank() }
            )?.let { add(it) }
        (vodInfo?.durationSecs?.takeIf { it > 0 }
            ?: tmdb?.runtimeMins?.takeIf { it > 0 }?.times(60)
            )?.let { add("${it / 60} min") }
        (vodInfo?.director?.takeIf { it.isNotBlank() }
            ?: seriesInfo?.director?.takeIf { it.isNotBlank() }
            ?: tmdb?.director?.takeIf { it.isNotBlank() }
            )?.let { add("Dir: $it") }
    }

    Box(Modifier.fillMaxSize()) {
        // Default wallpaper always underlays; item art draws on top when it loads.
        Image(
            painter = painterResource(com.bruno.tv.R.drawable.bg_default),
            contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        rememberUrlPainter(image)?.let {
            Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.45f), Color.Black.copy(alpha = 0.96f))
                )
            )
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 24.dp),
        ) {
            Text(
                title.substringBefore(" ("), fontSize = 34.sp,
                fontWeight = FontWeight.ExtraBold, color = Color.White,
            )
            Spacer(Modifier.height(8.dp))
            Row { meta.forEach { HisaBadge(it) } }
            Spacer(Modifier.height(12.dp))

            if (vod != null) {
                val resumeMs = ResumeStore.positions[com.bruno.tv.data.ProfileStore.scope(vod.resumeKey())] ?: 0L
                // Play/Resume grabs focus on entry — OK starts playback immediately.
                val playFr = remember { androidx.compose.ui.focus.FocusRequester() }
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    runCatching { playFr.requestFocus() }
                }
                Row {
                    ActionButton(
                        text = if (resumeMs > 15_000L) "Resume (${resumeMs / 60_000L}m)" else "Play",
                        primary = true,
                        modifier = Modifier.focusRequester(playFr),
                    ) {
                        onPlay(playScreenForVod(vod))
                    }
                    Spacer(Modifier.width(12.dp))
                    ActionButton(text = "Play in MX Player") {
                        scope.launch {
                            val uri = Uri.parse(vod.streamUrl())
                            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*")
                            intent.putExtra("return_result", true)
                            if (resumeMs > 15_000L) intent.putExtra("position", resumeMs.toInt())
                            val subUrl = SubtitleRepository.findSubtitleUrl(vod.name)
                            if (subUrl != null) {
                                val srt = java.io.File(context.filesDir, "subs/${vod.streamId}.srt")
                                if (SubtitleRepository.downloadSrt(subUrl, srt)) {
                                    val subUri = androidx.core.content.FileProvider.getUriForFile(
                                        context, "com.bruno.tv.files", srt,
                                    )
                                    intent.putExtra("subs", arrayOf(subUri))
                                    intent.putExtra("subs.enable", arrayOf(subUri))
                                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                            }
                            val mxPackages = listOf(
                                "com.mxtech.videoplayer.ad",
                                "com.mxtech.videoplayer.pro",
                            )
                            var started = false
                            for (pkg in mxPackages) {
                                intent.setPackage(pkg)
                                try {
                                    context.startActivity(intent)
                                    started = true
                                    com.bruno.tv.util.PlaybackBeacon.setExternal(context, true)
                                    break
                                } catch (e: android.content.ActivityNotFoundException) {
                                    continue // MX Player variant not installed — try next
                                } catch (e: Exception) {
                                    mxError = "MX Player failed to start:\n" +
                                        (e.message ?: e.javaClass.simpleName)
                                    started = true
                                    break
                                }
                            }
                            if (!started) {
                                mxError = "MX Player is not installed on this device.\n\n" +
                                    "Install it from the Play Store, or use Play to watch inside Bruno TV."
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    ActionButton(
                        text = if (com.bruno.tv.data.FavoritesStore.isFav(vod)) "★ Favorited" else "☆ Favorite",
                    ) { com.bruno.tv.data.FavoritesStore.toggle(context, vod) }
                    Spacer(Modifier.width(12.dp))
                    ActionButton(
                        text = "Trailer",
                        modifier = Modifier.focusRequester(trailerFr),
                    ) { trailerOpen = true }
                    Spacer(Modifier.width(12.dp))
                    ActionButton(text = "Info") { infoOpen = true }
                    Spacer(Modifier.width(12.dp))
                    ActionButton(text = "Back") { onBack() }
                }
                Spacer(Modifier.height(14.dp))
            }
            if (seriesItem != null) {
                Row {
                    ActionButton(
                        text = if (com.bruno.tv.data.FavoritesStore.isFav(seriesItem)) "★ Favorited" else "☆ Favorite",
                        primary = true,
                    ) { com.bruno.tv.data.FavoritesStore.toggle(context, seriesItem) }
                    Spacer(Modifier.width(12.dp))
                    ActionButton(
                        text = "Trailer",
                        modifier = Modifier.focusRequester(trailerFr),
                    ) { trailerOpen = true }
                    Spacer(Modifier.width(12.dp))
                    ActionButton(text = "Info") { infoOpen = true }
                    Spacer(Modifier.width(12.dp))
                    ActionButton(text = "Back") { onBack() }
                }
                Spacer(Modifier.height(14.dp))
            }
            tmdb?.tagline?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it, fontSize = 13.sp, color = HisaMuted,
                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(0.6f),
                )
                Spacer(Modifier.height(6.dp))
            }
            if (plot.isNotBlank()) {
                Text(
                    plot, fontSize = 14.sp, color = Color.White.copy(alpha = 0.85f),
                    maxLines = 4, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(0.6f),
                )
                Spacer(Modifier.height(10.dp))
            }
            // Everything else the panel reports — label/value pairs.
            val facts = buildList {
                (vodInfo?.releaseDate ?: seriesInfo?.releaseDate)
                    ?.takeIf { it.isNotBlank() }?.let { add("Released" to it) }
                vodInfo?.imdb?.takeIf { it.isNotBlank() }?.let { add("IMDB" to it) }
                addAll(vodInfo?.facts ?: seriesInfo?.facts ?: emptyList())
            }
            if (facts.isNotEmpty()) {
                Column(Modifier.fillMaxWidth(0.6f)) {
                    facts.forEach { (k, v) ->
                        Row(Modifier.padding(vertical = 1.dp)) {
                            Text(k, fontSize = 12.sp, color = HisaMuted,
                                modifier = Modifier.width(110.dp))
                            Text(v, fontSize = 12.sp,
                                color = Color.White.copy(alpha = 0.9f),
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            // Cast photos from TMDB; fall back to the Xtream text list.
            if (!tmdb?.cast.isNullOrEmpty()) {
                Text(
                    "Cast", fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    color = HisaText,
                )
                Spacer(Modifier.height(6.dp))
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    tmdb!!.cast.forEach { c ->
                        androidx.tv.material3.Card(
                            onClick = { castPopup = c },
                            modifier = Modifier.width(104.dp),
                            shape = androidx.tv.material3.CardDefaults.shape(
                                shape = RoundedCornerShape(10.dp),
                            ),
                            colors = androidx.tv.material3.CardDefaults.colors(
                                containerColor = Color.Transparent,
                                focusedContainerColor = HisaTileFocused,
                            ),
                            scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.07f),
                            border = androidx.tv.material3.CardDefaults.border(
                                focusedBorder = androidx.tv.material3.Border(
                                    androidx.compose.foundation.BorderStroke(2.dp, HisaFocus),
                                    shape = RoundedCornerShape(10.dp),
                                ),
                            ),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Box(
                                    Modifier
                                        .size(88.dp, 116.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(HisaTile)
                                ) {
                                    c.photo.takeIf { it.isNotBlank() }?.let { url ->
                                        rememberUrlPainter(url)?.let {
                                            Image(
                                                it, c.name, contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    c.name, fontSize = 11.sp, color = HisaText,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (c.character.isNotBlank()) Text(
                                    c.character, fontSize = 10.sp, color = HisaMuted,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            } else {
                vodInfo?.cast?.takeIf { it.isNotBlank() }?.let {
                    Text("Cast: $it", fontSize = 12.sp, color = HisaMuted, maxLines = 2)
                    Spacer(Modifier.height(6.dp))
                }
                seriesInfo?.cast?.takeIf { it.isNotBlank() }?.let {
                    Text("Cast: $it", fontSize = 12.sp, color = HisaMuted, maxLines = 2)
                    Spacer(Modifier.height(6.dp))
                }
            }
            Spacer(Modifier.height(14.dp))

            // Series: season thumbnails → pick one → episode thumbnails with numbers.
            if (seriesItem != null) {
                Spacer(Modifier.height(8.dp))
                if (seriesInfo == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HisaSpinner(20); Spacer(Modifier.width(10.dp))
                        Text("Loading episodes…", fontSize = 13.sp, color = HisaMuted)
                    }
                } else {
                    val seasonMap = seriesInfo!!.episodes.groupBy { it.season }.toSortedMap()
                    val covers = seriesInfo!!.seasons.associate { it.number to it.cover }
                    val multi = seasonMap.size > 1
                    // Single-season series skip the picker entirely.
                    val sel = selectedSeason ?: seasonMap.keys.firstOrNull()?.takeIf { !multi }
                    if (sel == null) {
                        Text(
                            "Seasons", fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold, color = HisaText,
                        )
                        Spacer(Modifier.height(8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(seasonMap.entries.toList()) { _, (num, eps) ->
                                SeasonCard(
                                    season = num,
                                    epCount = eps.size,
                                    imageUrl = covers[num]?.takeIf { it.isNotBlank() }
                                        ?: eps.firstOrNull()?.still?.takeIf { it.isNotBlank() }
                                        ?: seriesItem.cover.takeIf { it.isNotBlank() }
                                        ?: tmdb?.poster?.takeIf { it.isNotBlank() }
                                        ?: "",
                                    modifier = if (num == lastSeason)
                                        Modifier.focusRequester(seasonFr) else Modifier,
                                ) { selectedSeason = num }
                            }
                        }
                        androidx.compose.runtime.LaunchedEffect(lastSeason) {
                            if (lastSeason != null) runCatching { seasonFr.requestFocus() }
                        }
                    } else {
                        val eps = seasonMap[sel].orEmpty()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (multi) {
                                ActionButton(text = "‹ Seasons") {
                                    lastSeason = sel
                                    selectedSeason = null
                                }
                                Spacer(Modifier.width(14.dp))
                            }
                            Text(
                                "Season $sel  ·  ${eps.size} episodes", fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold, color = HisaText,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        // Pull TMDB stills when the provider gave us no episode images.
                        val tmdbStills by produceState<Map<Int, String>>(
                            emptyMap(), sel, tmdb?.id,
                        ) {
                            value = if (eps.any { it.still.isBlank() } &&
                                (tmdb?.id ?: 0) != 0
                            ) {
                                com.bruno.tv.data.TmdbRepository.seasonStills(tmdb!!.id, sel)
                            } else emptyMap()
                        }
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            eps.forEachIndexed { i, e ->
                                EpisodeThumb(
                                    e, seriesItem.name, onPlay,
                                    imageUrl = e.still.ifBlank {
                                        tmdbStills[e.episodeNum]
                                            ?: seriesInfo!!.backdrop.takeIf { it.isNotBlank() }
                                            ?: tmdb?.backdrop?.takeIf { it.isNotBlank() }
                                            ?: seriesItem.cover
                                    },
                                    modifier = if (i == 0 && multi)
                                        Modifier.focusRequester(epFocus) else Modifier,
                                )
                            }
                            RefreshEpTile(refreshing = seriesRefreshing) {
                                seriesRefreshing = true
                                seriesRefresh++
                            }
                        }
                        androidx.compose.runtime.LaunchedEffect(sel) {
                            if (selectedSeason != null) runCatching { epFocus.requestFocus() }
                        }
                    }
                }
            }
        }

        // Centered loading state while info + cast resolve.
        if (infoLoading) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HisaSpinner(40)
                    Spacer(Modifier.height(12.dp))
                    Text("Loading…", fontSize = 14.sp, color = HisaMuted)
                }
            }
        }

        // Cast member popup — large photo + TMDB bio.
        castPopup?.let { c ->
            val person by produceState<com.bruno.tv.data.TmdbPerson?>(null, c.id) {
                value = com.bruno.tv.data.TmdbRepository.person(c.id)
            }
            androidx.compose.ui.window.Dialog(onDismissRequest = { castPopup = null }) {
                Row(
                    Modifier
                        .width(760.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(HisaTile)
                        .padding(28.dp),
                ) {
                    Box(
                        Modifier
                            .size(190.dp, 250.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black)
                    ) {
                        (person?.photo ?: c.photo).takeIf { it.isNotBlank() }?.let { url ->
                            rememberUrlPainter(url)?.let {
                                Image(
                                    it, c.name, contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(24.dp))
                    Column {
                        Text(
                            c.name, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                        )
                        if (c.character.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text("as ${c.character}", fontSize = 14.sp, color = HisaAccent)
                        }
                        person?.let { p ->
                            val facts = listOfNotNull(
                                p.knownFor.takeIf { it.isNotBlank() },
                                p.birthday.takeIf { it.isNotBlank() },
                                p.place.takeIf { it.isNotBlank() },
                            )
                            if (facts.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    facts.joinToString("  ·  "), fontSize = 12.sp,
                                    color = HisaMuted, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (p.bio.isNotBlank()) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    p.bio, fontSize = 13.sp,
                                    color = Color.White.copy(alpha = 0.85f),
                                    maxLines = 9, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.verticalScroll(rememberScrollState()),
                                )
                            }
                        } ?: Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 12.dp),
                        ) {
                            HisaSpinner(16); Spacer(Modifier.width(8.dp))
                            Text("Loading…", fontSize = 12.sp, color = HisaMuted)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("Press Back to close", fontSize = 11.sp, color = HisaMuted)
                    }
                }
            }
        }

        // MX Player error dialog — missing app or launch failure.
        mxError?.let { msg ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { mxError = null }) {
                Column(
                    Modifier
                        .width(460.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(HisaTile)
                        .padding(28.dp),
                ) {
                    Text(
                        "MX Player", fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold, color = Color.White,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        msg, fontSize = 14.sp,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                    Spacer(Modifier.height(18.dp))
                    Row {
                        ActionButton(text = "OK", primary = true) { mxError = null }
                    }
                }
            }
        }

        // Info popup — every fact the panel reports + live stream probing
        // (audio languages + embedded subtitle tracks need a prepared player).
        if (infoOpen) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { infoOpen = false }) {
                Column(
                    Modifier
                        .width(520.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(HisaTile)
                        .padding(28.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        "Info", fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold, color = Color.White,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        title, fontSize = 14.sp, color = HisaMuted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(14.dp))

                    val infoFacts = buildList {
                        (vodInfo?.releaseDate ?: seriesInfo?.releaseDate)
                            ?.takeIf { it.isNotBlank() }?.let { add("Released" to it) }
                        vodInfo?.imdb?.takeIf { it.isNotBlank() }?.let { add("IMDB" to it) }
                        addAll(vodInfo?.facts ?: seriesInfo?.facts ?: emptyList())
                        seriesInfo?.let { s ->
                            if (s.seasons.isNotEmpty()) add("Seasons" to "${s.seasons.size}")
                            if (s.episodes.isNotEmpty()) add("Episodes" to "${s.episodes.size}")
                        }
                    }
                    infoFacts.forEach { (k, v) ->
                        Row(Modifier.padding(vertical = 1.dp)) {
                            Text(k, fontSize = 12.sp, color = HisaMuted,
                                modifier = Modifier.width(110.dp))
                            Text(v, fontSize = 12.sp,
                                color = Color.White.copy(alpha = 0.9f),
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Stream", fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold, color = HisaText,
                    )
                    Spacer(Modifier.height(6.dp))
                    val probe = streamProbe
                    when {
                        probing -> Text("Checking stream…", fontSize = 12.sp, color = HisaMuted)
                        probe == null || !probe.probed -> Text(
                            "Stream check unavailable — opens on first playback.",
                            fontSize = 12.sp, color = HisaMuted,
                        )
                        else -> {
                            probe.video?.let {
                                InfoRow("Video", it)
                            }
                            InfoRow(
                                "Audio",
                                if (probe.audio.isEmpty()) "None reported"
                                else probe.audio.joinToString(", "),
                            )
                            InfoRow(
                                "Subtitles",
                                if (probe.subs.isEmpty())
                                    "None embedded — downloadable via the CC menu while playing"
                                else probe.subs.joinToString(", ") + " (embedded)",
                            )
                        }
                    }

                    Spacer(Modifier.height(18.dp))
                    Row {
                        ActionButton(text = "Close", primary = true) { infoOpen = false }
                    }
                }
            }
        }

        // In-app trailer search + playback modal.
        if (trailerOpen) {
            TrailerModal(title, onClose = { trailerOpen = false })
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.padding(vertical = 1.dp)) {
        Text(label, fontSize = 12.sp, color = HisaMuted,
            modifier = Modifier.width(110.dp))
        Text(value, fontSize = 12.sp, color = Color.White.copy(alpha = 0.9f),
            maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
}

/** Track summary from a prepared stream. */
private data class StreamProbe(
    val video: String?,
    val audio: List<String>,
    val subs: List<String>,
    val probed: Boolean = true,
)

/**
 * Prepares a throwaway player just long enough to enumerate tracks —
 * that's the only reliable way to know embedded audio languages and
 * subtitle tracks; the Xtream API doesn't report them. ~12s cap.
 */
private suspend fun probeStream(
    context: android.content.Context, url: String,
): StreamProbe = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
    kotlinx.coroutines.withTimeoutOrNull(12_000) {
        kotlinx.coroutines.suspendCancellableCoroutine<StreamProbe> { cont ->
            val p = androidx.media3.exoplayer.ExoPlayer.Builder(context)
                .setMediaSourceFactory(
                    androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                        com.bruno.tv.data.MixedDataSource.Factory(context)
                    )
                )
                .build()
            fun done(v: StreamProbe) {
                if (cont.isActive) {
                    cont.resumeWith(Result.success(v))
                    runCatching { p.release() }
                }
            }
            p.addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == androidx.media3.common.Player.STATE_READY)
                        done(collectStreams(p))
                }
                override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                    done(StreamProbe(null, emptyList(), emptyList(), probed = false))
                }
            })
            p.setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
            p.prepare()
            cont.invokeOnCancellation { runCatching { p.release() } }
        }
    } ?: StreamProbe(null, emptyList(), emptyList(), probed = false)
}

private fun collectStreams(p: androidx.media3.common.Player): StreamProbe {
    var video: String? = null
    val audio = mutableListOf<String>()
    val subs = mutableListOf<String>()
    p.currentTracks.groups.forEach { g ->
        (0 until g.length).forEach { i ->
            val f = g.getTrackFormat(i)
            when (g.type) {
                androidx.media3.common.C.TRACK_TYPE_VIDEO -> if (video == null) {
                    val codec = f.sampleMimeType?.substringAfter('/') ?: ""
                    val res = if (f.width > 0 && f.height > 0) "${f.width}×${f.height}" else ""
                    video = listOf(codec, res).filter { it.isNotBlank() }
                        .joinToString(" ").ifBlank { null }
                }
                androidx.media3.common.C.TRACK_TYPE_AUDIO -> audio += trackLabel(f, i)
                androidx.media3.common.C.TRACK_TYPE_TEXT -> subs += trackLabel(f, i)
            }
        }
    }
    return StreamProbe(video, audio.distinct(), subs.distinct())
}

/** Poster-style season card for the season picker row. */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun SeasonCard(
    season: Int,
    epCount: Int,
    imageUrl: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    androidx.tv.material3.Card(
        onClick = onClick,
        modifier = modifier.width(150.dp),
        shape = androidx.tv.material3.CardDefaults.shape(shape = shape),
        colors = androidx.tv.material3.CardDefaults.colors(
            containerColor = HisaTile,
            focusedContainerColor = HisaTileFocused,
        ),
        scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.06f),
        border = androidx.tv.material3.CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                androidx.compose.foundation.BorderStroke(2.dp, HisaFocus), shape = shape,
            ),
        ),
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(185.dp)
                    .background(Color.Black),
            ) {
                // Big "S#" fills the card when the season has no artwork.
                Text(
                    "S$season", fontSize = 46.sp, fontWeight = FontWeight.ExtraBold,
                    color = HisaAccent.copy(alpha = 0.85f),
                    modifier = Modifier.align(Alignment.Center),
                )
                rememberUrlPainter(imageUrl)?.let {
                    Image(
                        it, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(Modifier.padding(10.dp)) {
                Text(
                    "Season $season", fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, color = Color.White,
                )
                Text("$epCount episodes", fontSize = 11.sp, color = HisaMuted)
            }
        }
    }
}

/** Same footprint as an episode thumb — refetches the series for new episodes. */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun RefreshEpTile(refreshing: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    androidx.tv.material3.Card(
        onClick = { if (!refreshing) onClick() },
        modifier = Modifier.width(192.dp),
        shape = androidx.tv.material3.CardDefaults.shape(shape = shape),
        colors = androidx.tv.material3.CardDefaults.colors(
            containerColor = HisaTile,
            focusedContainerColor = HisaTileFocused,
        ),
        scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.06f),
        border = androidx.tv.material3.CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                androidx.compose.foundation.BorderStroke(2.dp, HisaFocus), shape = shape,
            ),
        ),
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(106.dp)
                    .background(Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center,
            ) {
                if (refreshing) HisaSpinner(34)
                else Text("⟳", fontSize = 40.sp, color = HisaAccent)
            }
            Text(
                if (refreshing) "Checking…" else "Get latest episodes",
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            )
        }
    }
}

/**
 * Opens YouTube search for "<name> <year> <language> trailer" — shows
 * results only; nothing is auto-played.
 */
private fun openYoutubeSearch(context: android.content.Context, rawTitle: String) {
    val q = trailerQuery(rawTitle)
    val intent = Intent(
        Intent.ACTION_VIEW,
        Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)),
    )
    val pkgs = listOf(
        "com.google.android.youtube.tv",
        "com.google.android.youtube",
        null,
    )
    for (pkg in pkgs) {
        intent.setPackage(pkg)
        try {
            context.startActivity(intent)
            return
        } catch (e: Exception) { /* try next package */ }
    }
    android.widget.Toast.makeText(context, "YouTube is not installed", android.widget.Toast.LENGTH_LONG).show()
}

/** Small episode thumbnail — still image with E-number, duration and resume badges. */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun EpisodeThumb(
    e: Episode,
    seriesName: String,
    onPlay: (Screen.Player) -> Unit,
    modifier: Modifier = Modifier,
    imageUrl: String = e.still,
) {
    val resumeMs = ResumeStore.positions[com.bruno.tv.data.ProfileStore.scope(e.resumeKey())] ?: 0L
    val durMs = ResumeStore.durations[com.bruno.tv.data.ProfileStore.scope(e.resumeKey())] ?: 0L
    val shape = RoundedCornerShape(10.dp)
    androidx.tv.material3.Card(
        onClick = { onPlay(playScreenForEpisode(e, seriesName)) },
        modifier = modifier.width(192.dp),
        shape = androidx.tv.material3.CardDefaults.shape(shape = shape),
        colors = androidx.tv.material3.CardDefaults.colors(
            containerColor = HisaTile,
            focusedContainerColor = HisaTileFocused,
        ),
        scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.06f),
        border = androidx.tv.material3.CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                androidx.compose.foundation.BorderStroke(2.dp, HisaFocus), shape = shape,
            ),
        ),
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(106.dp)
                    .background(Color.Black),
            ) {
                rememberUrlPainter(imageUrl)?.let {
                    Image(
                        it, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Text(
                    "E${e.episodeNum}", fontSize = 10.sp,
                    fontWeight = FontWeight.Bold, color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart).padding(6.dp)
                        .clip(RoundedCornerShape(4.dp)).background(HisaAccent)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
                if (resumeMs > 15_000L) {
                    Text(
                        "Resume", fontSize = 9.sp,
                        fontWeight = FontWeight.Bold, color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopEnd).padding(6.dp)
                            .clip(RoundedCornerShape(4.dp)).background(HisaAccent)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                if (e.durationSecs > 0) {
                    Text(
                        "${e.durationSecs / 60}m", fontSize = 9.sp, color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd).padding(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.7f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                if (durMs > 0 && resumeMs > 15_000L) {
                    val p = (resumeMs.toFloat() / durMs).coerceIn(0f, 1f)
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(Color.White.copy(alpha = 0.25f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(p)
                                .height(3.dp)
                                .background(HisaAccent),
                        )
                    }
                }
            }
            Text(
                e.title.ifBlank { "Episode ${e.episodeNum}" },
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            )
            e.releaseDate.takeIf { it.isNotBlank() }?.let {
                Text(
                    it, fontSize = 10.sp, color = HisaMuted,
                    modifier = Modifier.padding(horizontal = 8.dp).padding(bottom = 6.dp),
                )
            }
        }
    }
}

@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun ActionButton(
    text: String,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.colors(
            containerColor = if (primary) HisaAccent else HisaTile,
            contentColor = Color.White,
            focusedContainerColor = HisaFocus,
            focusedContentColor = if (primary) Color.Black else Color.White,
        ),
    ) { Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

/** "<name> <year> <language> trailer" — matches the YouTube-search intent query. */
private fun trailerQuery(rawTitle: String): String {
    val name = com.bruno.tv.data.TmdbRepository.cleanTitle(rawTitle)
    val year = com.bruno.tv.data.TmdbRepository.yearOf(rawTitle)
    val lang = Regex("\\(([^)]+)\\)").findAll(rawTitle)
        .map { it.groupValues[1].trim() }
        .firstOrNull { it.toIntOrNull() == null }
    return listOfNotNull(name, year?.toString(), lang, "trailer").joinToString(" ")
}

/**
 * In-app trailer modal — YouTube search results inside Bruno TV;
 * OK plays the picked trailer in the embedded ExoPlayer surface.
 */
@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun TrailerModal(title: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var results by remember {
        mutableStateOf<List<com.bruno.tv.data.YouTubeRepository.Video>?>(null)
    }
    var failed by remember { mutableStateOf(false) }
    var playing by remember {
        mutableStateOf<com.bruno.tv.data.YouTubeRepository.Video?>(null)
    }
    var focusIdx by remember { mutableStateOf(0) }
    val cardFrs = remember {
        HashMap<Int, androidx.compose.ui.focus.FocusRequester>()
    }

    androidx.compose.runtime.LaunchedEffect(title) {
        val r = com.bruno.tv.data.YouTubeRepository.search(trailerQuery(title))
        if (r.isEmpty()) failed = true else results = r
    }
    // Back while playing → results; otherwise closes the modal.
    androidx.activity.compose.BackHandler(enabled = playing != null) { playing = null }
    androidx.activity.compose.BackHandler(enabled = playing == null) { onClose() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            // Focus trap — active only while browsing results (the player
            // needs every key for its own controls).
            .onKeyEvent { ev ->
                if (playing != null ||
                    ev.type != androidx.compose.ui.input.key.KeyEventType.KeyDown
                ) return@onKeyEvent false
                val n = results?.size ?: 0
                when (ev.key) {
                    androidx.compose.ui.input.key.Key.DirectionUp,
                    androidx.compose.ui.input.key.Key.DirectionDown -> true
                    androidx.compose.ui.input.key.Key.DirectionLeft -> focusIdx <= 0
                    androidx.compose.ui.input.key.Key.DirectionRight -> focusIdx >= n - 1
                    else -> false
                }
            },
    ) {
        Column(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth(0.88f)
                .fillMaxHeight(0.85f)
                .clip(RoundedCornerShape(20.dp))
                .background(HisaTile)
                .padding(28.dp),
        ) {
            Text(
                "Trailers — " +
                    com.bruno.tv.data.TmdbRepository.cleanTitle(title),
                fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                color = Color.White,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (playing != null) "Back ◄ returns to results"
                else "OK plays the trailer — some videos open in YouTube · Back ◄ closes",
                fontSize = 12.sp, color = HisaMuted,
            )
            Spacer(Modifier.height(16.dp))

            when {
                playing != null -> TrailerPlayer(playing!!) { playing = null }
                failed -> Column {
                    Text(
                        "Couldn't load YouTube results.",
                        fontSize = 14.sp, color = Color.White.copy(alpha = 0.85f),
                    )
                    Spacer(Modifier.height(14.dp))
                    ActionButton(text = "Open in YouTube app", primary = true) {
                        openYoutubeSearch(context, title)
                    }
                }
                results == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    HisaSpinner(20)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Searching YouTube…",
                        fontSize = 14.sp, color = HisaMuted,
                    )
                }
                else -> LazyRow {
                    itemsIndexed(results!!) { i, v ->
                        TrailerCard(
                            v,
                            modifier = Modifier.focusRequester(
                                cardFrs.getOrPut(i) {
                                    androidx.compose.ui.focus.FocusRequester()
                                }
                            ),
                            onFocused = { focusIdx = i },
                        ) { playing = v }
                        Spacer(Modifier.width(14.dp))
                    }
                }
            }
        }
        // Focus the first result on load, and re-focus the last-used card
        // every time the grid reappears (player closed / app regained focus).
        androidx.compose.runtime.LaunchedEffect(results, playing) {
            if (results != null && playing == null) {
                runCatching {
                    cardFrs.getOrPut(
                        focusIdx.coerceIn(0, results!!.size - 1)
                    ) { androidx.compose.ui.focus.FocusRequester() }.requestFocus()
                }
            }
        }
    }
}

@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
private fun TrailerCard(
    v: com.bruno.tv.data.YouTubeRepository.Video,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    androidx.tv.material3.Card(
        onClick = onClick,
        modifier = modifier
            .width(300.dp)
            .onFocusChanged { if (it.isFocused) onFocused() },
        shape = androidx.tv.material3.CardDefaults.shape(shape = shape),
        colors = androidx.tv.material3.CardDefaults.colors(
            containerColor = HisaBg,
            focusedContainerColor = HisaBg,
        ),
        scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.05f),
        border = androidx.tv.material3.CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                androidx.compose.foundation.BorderStroke(2.dp, HisaFocus),
                shape = shape,
            ),
        ),
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .background(HisaBg),
            ) {
                rememberUrlPainter(v.thumb)?.let {
                    Image(
                        it, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (v.duration.isNotBlank()) {
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color.Black.copy(alpha = 0.75f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(v.duration, fontSize = 10.sp, color = Color.White)
                    }
                }
            }
            Text(
                v.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp).padding(top = 8.dp),
            )
            Text(
                v.channel, fontSize = 11.sp, color = HisaMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

/** Embedded ExoPlayer surface — plays the resolved YouTube stream in-app. */
@Composable
private fun TrailerPlayer(
    v: com.bruno.tv.data.YouTubeRepository.Video,
    onEnded: () -> Unit,
) {
    val context = LocalContext.current
    var err by remember(v.id) { mutableStateOf(false) }
    val player = remember(v.id) { androidx.media3.exoplayer.ExoPlayer.Builder(context).build() }

    androidx.compose.runtime.DisposableEffect(player) {
        val lis = object : androidx.media3.common.Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == androidx.media3.common.Player.STATE_ENDED) onEnded()
            }
            override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                err = true
            }
        }
        player.addListener(lis)
        onDispose { player.release() }
    }

    androidx.compose.runtime.LaunchedEffect(v.id) {
        val s = com.bruno.tv.data.YouTubeRepository.streamFor(v.id)
        if (s == null) {
            err = true
            return@LaunchedEffect
        }
        if (s.external) {
            // Only gir-capped streams exist — they cut off mid-video in-app,
            // so hand the video to the YouTube app instead.
            runCatching {
                context.startActivity(
                    android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://www.youtube.com/watch?v=" + v.id),
                    ),
                )
            }
            onEnded()
            return@LaunchedEffect
        }
        // gir=yes googlevideo URLs only serve bounded &range= slices —
        // YtChunkedDataSource feeds ExoPlayer successive slices transparently.
        val f = androidx.media3.datasource.DefaultDataSource.Factory(
            context,
            androidx.media3.datasource.DataSource.Factory { com.bruno.tv.data.YtChunkedDataSource() },
        )
        val mediaSource = if (s.hls) {
            androidx.media3.exoplayer.hls.HlsMediaSource.Factory(f)
                .createMediaSource(androidx.media3.common.MediaItem.fromUri(s.video))
        } else if (s.audio != null) {
            androidx.media3.exoplayer.source.MergingMediaSource(
                androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(f)
                    .createMediaSource(androidx.media3.common.MediaItem.fromUri(s.video)),
                androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(f)
                    .createMediaSource(androidx.media3.common.MediaItem.fromUri(s.audio)),
            )
        } else {
            androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(f)
                .createMediaSource(androidx.media3.common.MediaItem.fromUri(s.video))
        }
        player.setMediaSource(mediaSource)
        player.prepare()
        player.play()
    }

    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .height(430.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black),
        ) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    androidx.media3.ui.PlayerView(ctx).apply {
                        this.player = player
                        useController = true
                        resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (err) {
                Text(
                    "Couldn't load this trailer — pick another result",
                    fontSize = 14.sp, color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            v.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(v.channel, fontSize = 12.sp, color = HisaMuted, maxLines = 1)
    }
}
