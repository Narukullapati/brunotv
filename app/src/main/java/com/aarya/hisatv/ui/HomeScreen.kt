package com.aarya.hisatv.ui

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import com.aarya.hisatv.data.AppRepository
import com.aarya.hisatv.data.ResumeStore
import com.aarya.hisatv.data.Row
import com.aarya.hisatv.data.TvApp
import com.aarya.hisatv.data.SeriesItem
import com.aarya.hisatv.data.Vod
import com.aarya.hisatv.data.XtreamRepository
import com.aarya.hisatv.util.rememberUrlPainter

@androidx.tv.material3.ExperimentalTvMaterial3Api
@Composable
private fun BrowseTile(
    label: String,
    sub: String,
    icon: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    androidx.tv.material3.Card(
        onClick = onClick,
        modifier = modifier
            .size(width = 220.dp, height = 116.dp)
            .onFocusChanged { focused = it.isFocused },
        shape = androidx.tv.material3.CardDefaults.shape(shape = shape),
        colors = androidx.tv.material3.CardDefaults.colors(
            containerColor = HisaTile,
            focusedContainerColor = HisaAccent,
        ),
        scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.06f),
        border = androidx.tv.material3.CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                androidx.compose.foundation.BorderStroke(3.dp, Color.White), shape = shape,
            ),
        ),
    ) {
        Column(
            Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Icon must flip to white on focus — red on red is invisible.
            Text(icon, fontSize = 26.sp, color = if (focused) Color.White else HisaAccent)
            Column {
                Text(label, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text(
                    sub, fontSize = 12.sp,
                    color = if (focused) Color.White.copy(alpha = 0.85f) else HisaMuted,
                )
            }
        }
    }
}

/** Rasterize an app Drawable for Compose, preserving its aspect ratio. */
private fun drawableToImage(d: android.graphics.drawable.Drawable, px: Int = 128): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    val iw = d.intrinsicWidth.takeIf { it > 0 } ?: px
    val ih = d.intrinsicHeight.takeIf { it > 0 } ?: px
    val scale = minOf(px.toFloat() / iw, px.toFloat() / ih)
    val w = (iw * scale).toInt().coerceAtLeast(1)
    val h = (ih * scale).toInt().coerceAtLeast(1)
    d.setBounds((px - w) / 2, (px - h) / 2, (px + w) / 2, (px + h) / 2)
    d.draw(canvas)
    return bmp.asImageBitmap()
}

@androidx.tv.material3.ExperimentalTvMaterial3Api
@Composable
private fun AppCard(app: TvApp, onClick: () -> Unit) {
    val bmp = remember(app) { drawableToImage(app.icon) }
    val shape = RoundedCornerShape(10.dp)
    androidx.tv.material3.Card(
        onClick = onClick,
        modifier = Modifier.size(118.dp),
        shape = androidx.tv.material3.CardDefaults.shape(shape = shape),
        colors = androidx.tv.material3.CardDefaults.colors(
            containerColor = HisaTile,
            focusedContainerColor = HisaTileFocused,
        ),
        scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.1f),
        border = androidx.tv.material3.CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                androidx.compose.foundation.BorderStroke(3.dp, HisaAccent), shape = shape,
            ),
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Image(
                bmp, app.label, contentScale = ContentScale.Fit,
                modifier = Modifier.size(76.dp).clip(RoundedCornerShape(16.dp)),
            )
        }
    }
}

/** Focused item descriptor for the hero — works for Vod/SeriesItem/etc. */
internal data class HeroInfo(val title: String, val subtitle: String, val image: String)

internal fun heroFor(item: Any): HeroInfo = when (item) {
    is Vod -> HeroInfo(
        item.name.substringBefore(" ("),
        listOfNotNull(
            (item.rating.toFloatOrNull()?.takeIf { it > 0 })?.let { "★ %.1f".format(it * 2) },
            Regex("(19|20)\\d{2}").find(item.name)?.value,
        ).joinToString("  ·  ").ifBlank { "Movie" },
        item.icon,
    )
    is SeriesItem -> HeroInfo(item.name.substringBefore(" ("), "Series", item.cover)
    else -> HeroInfo("Bruno TV", "", "")
}

@OptIn(
    androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)
@Composable
internal fun HomeScreen(
    onDetail: (Any) -> Unit,
    onResume: (url: String, key: String, title: String) -> Unit,
    onNavigate: (Screen) -> Unit = {},
    restoreKey: String? = null,
) {
    val context = LocalContext.current
    ResumeStore.load(context)
    com.aarya.hisatv.data.FavoritesStore.load(context)
    var hero by remember { mutableStateOf<HeroInfo?>(null) }
    var stage by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableStateOf(0) }
    val rows by produceState<List<Row>>(emptyList(), refreshTick) {
        stage = "Connecting…"
        value = runCatching {
            XtreamRepository.homeRows(
                force = refreshTick > 0,
                onPartial = { value = it },
                onProgress = { stage = it },
            )
        }.getOrDefault(emptyList())
        stage = null
    }
    val newSeries by produceState<List<SeriesItem>>(emptyList(), refreshTick) {
        value = runCatching { XtreamRepository.loadSeries(force = refreshTick > 0).take(15) }
            .getOrDefault(emptyList())
    }
    val apps by produceState<List<TvApp>>(emptyList()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            AppRepository.loadTvApps(context)
        }
    }
    val loading = stage != null
    // Movies tile grabs initial focus (unless a card is being restored after Back).
    val moviesFr = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(restoreKey) {
        if (restoreKey == null) runCatching { moviesFr.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
        // Full-screen backdrop for the focused item.
        hero?.image?.let { url ->
            rememberUrlPainter(url)?.let {
                Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.92f))
                )
            )
        )
        Column(Modifier.fillMaxSize()) {
            // Brand header (sidebar is hidden on Home, so the logo lives here).
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 40.dp, top = 12.dp, end = 40.dp),
            ) {
                Image(
                    painter = painterResource(com.aarya.hisatv.R.drawable.bruno),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "BRUNO TV", fontSize = 19.sp,
                    fontWeight = FontWeight.ExtraBold, color = HisaAccent,
                )
                Spacer(Modifier.weight(1f))
                // Settings gear — explicit white on a dark chip so it reads on any backdrop.
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
                            )
                        }
                    },
                    colors = ButtonDefaults.colors(
                        containerColor = Color.Black.copy(alpha = 0.6f),
                        contentColor = Color.White,
                        focusedContainerColor = HisaAccent,
                        focusedContentColor = Color.White,
                    ),
                ) { Text("⚙", fontSize = 24.sp) }
            }
            // Pinned hero strip — only when something is focused.
            hero?.let { h ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 40.dp, vertical = 8.dp)
                        .height(110.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.15f))
                ) {
                    Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                        Text(
                            h.title, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (h.subtitle.isNotBlank()) {
                            Row {
                                h.subtitle.split("  ·  ").forEach { HisaBadge(it) }
                            }
                            Text(
                                "Press OK for details", fontSize = 12.sp, color = HisaMuted,
                            )
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                // Browse tiles — pick a content type; sidebar then shows its categories.
                Text(
                    "Browse", fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold, color = HisaText,
                    modifier = Modifier.padding(start = 40.dp, top = 14.dp, bottom = 4.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 40.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxWidth().height(130.dp),
                ) {
                    item {
                        BrowseTile(
                            "Movies", "66k+ titles", "▦",
                            modifier = Modifier.focusRequester(moviesFr),
                        ) {
                            onNavigate(Screen.Category("vod", XtreamRepository.RECENT_ID, "Recently Added"))
                        }
                    }
                    item {
                        BrowseTile("Series", "Shows & episodes", "▤") {
                            onNavigate(Screen.Category("series", XtreamRepository.RECENT_ID, "Recently Added"))
                        }
                    }
                    item { BrowseTile("Live TV", "Channels", "◉") { onNavigate(Screen.Live) } }
                    item { BrowseTile("Search", "Find anything", "⌕") { onNavigate(Screen.Search) } }
                }
                // Favorites — items starred on detail pages.
                val favs = com.aarya.hisatv.data.FavoritesStore.items()
                if (favs.isNotEmpty()) {
                    Text(
                        "Favorites", fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold, color = HisaText,
                        modifier = Modifier.padding(start = 40.dp, top = 14.dp, bottom = 4.dp),
                    )
                    ProgressiveItemsRow(
                        favs,
                        onClick = { onDetail(it) },
                        onFocused = { hero = heroFor(it) },
                    )
                }
                // Continue Watching
                val resumeEntries = ResumeStore.positions.entries
                    .filter { it.value > 15_000L }
                    .sortedByDescending { it.value }
                    .take(15)
                if (resumeEntries.isNotEmpty()) {
                    Text(
                        "Continue Watching", fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold, color = HisaText,
                        modifier = Modifier.padding(start = 40.dp, top = 14.dp, bottom = 4.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 40.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                    ) {
                        itemsIndexed(resumeEntries.toList(), key = { _, e -> e.key }) { _, e ->
                            val key = e.key
                            val dur = ResumeStore.durations[key] ?: 0L
                            HisaCard(
                                title = ResumeStore.titles[key] ?: "Resume",
                                iconUrl = ResumeStore.icons[key] ?: "",
                                badge = "Resume ${e.value / 60_000L}m",
                                progress = if (dur > 0) e.value.toFloat() / dur else null,
                                wide = true,
                                onClick = {
                                    ResumeStore.urls[key]?.let { url ->
                                        onResume(url, key, ResumeStore.titles[key] ?: "")
                                    }
                                },
                                onFocused = {
                                    hero = HeroInfo(
                                        ResumeStore.titles[key] ?: "",
                                        "Resume at ${e.value / 60_000L}m",
                                        ResumeStore.icons[key] ?: "",
                                    )
                                },
                            )
                        }
                    }
                }
                // Movie + category rows
                rows.forEachIndexed { i, row ->
                    if (i == 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                row.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                                color = HisaText,
                                modifier = Modifier.padding(start = 40.dp, top = 14.dp, bottom = 4.dp),
                            )
                            Spacer(Modifier.weight(1f))
                            if (loading) {
                                HisaSpinner(18)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stage ?: "", fontSize = 12.sp, color = HisaMuted,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(320.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                            } else if (XtreamRepository.lastFetchedMs > 0L) {
                                HisaBadge(
                                    "Updated " + java.text.SimpleDateFormat(
                                        "MMM d, h:mm a", java.util.Locale.US,
                                    ).format(java.util.Date(XtreamRepository.lastFetchedMs)),
                                    color = Color(0xFF16A34A),
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Button(
                                onClick = { refreshTick++ },
                                colors = ButtonDefaults.colors(
                                    containerColor = Color.White,
                                    contentColor = Color.Black,
                                    focusedContainerColor = HisaAccent,
                                    focusedContentColor = Color.White,
                                ),
                                modifier = Modifier.padding(end = 40.dp),
                            ) { Text("⟳ Refresh", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    } else {
                        Text(
                            row.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                            color = HisaText,
                            modifier = Modifier.padding(start = 40.dp, top = 14.dp, bottom = 4.dp),
                        )
                    }
                    ProgressiveItemsRow(
                        row.items,
                        onClick = { onDetail(it) },
                        onFocused = { hero = heroFor(it) },
                        restoreKey = restoreKey,
                    )
                }
                // New series row
                if (newSeries.isNotEmpty()) {
                    Text(
                        "New series", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                        color = HisaText,
                        modifier = Modifier.padding(start = 40.dp, top = 14.dp, bottom = 4.dp),
                    )
                    ProgressiveItemsRow(
                        newSeries,
                        onClick = { onDetail(it) },
                        onFocused = { hero = heroFor(it) },
                        restoreKey = restoreKey,
                    )
                }
                if (rows.isEmpty() && loading) {
                    Spacer(Modifier.height(60.dp))
                }
                // All installed apps — click to launch.
                if (apps.isNotEmpty()) {
                    Text(
                        "Apps", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                        color = HisaText,
                        modifier = Modifier.padding(start = 40.dp, top = 14.dp, bottom = 4.dp),
                    )
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 40.dp, vertical = 6.dp),
                    ) {
                        apps.forEach { app ->
                            AppCard(app) { AppRepository.launch(context, app) }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
        // Centered spinner while the home rows are still loading.
        if (loading && rows.isEmpty()) {
            CenteredLoading(stage ?: "Loading…")
        }
        // No catalog cached yet — only the Refresh button triggers a sync.
        if (!loading && rows.isEmpty()) {
            Column(
                Modifier.align(Alignment.Center).padding(40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "No catalog loaded", fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold, color = Color.White,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Press the Refresh button to download movies, series and channels.",
                    fontSize = 13.sp, color = HisaMuted,
                )
            }
        }
    }
}

