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
    // TMDB enrichment: story + cast photos + backdrop when Xtream lacks them.
    var tmdbDone by remember { mutableStateOf(false) }
    val tmdb by produceState<com.bruno.tv.data.TmdbInfo?>(null, title) {
        tmdbDone = false
        if (vod != null || seriesItem != null) {
            value = com.bruno.tv.data.TmdbRepository.lookup(
                title, isSeries = seriesItem != null,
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
                                    androidx.compose.foundation.BorderStroke(2.dp, HisaAccent),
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
    }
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
                androidx.compose.foundation.BorderStroke(2.dp, HisaAccent), shape = shape,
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
                androidx.compose.foundation.BorderStroke(2.dp, HisaAccent), shape = shape,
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
                androidx.compose.foundation.BorderStroke(2.dp, HisaAccent), shape = shape,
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
            focusedContainerColor = if (primary) Color.White else HisaAccent,
            focusedContentColor = if (primary) Color.Black else Color.White,
        ),
    ) { Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}
