package com.bruno.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.alpha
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
import com.bruno.tv.data.AppRepository
import com.bruno.tv.data.ResumeStore
import com.bruno.tv.data.Row
import com.bruno.tv.data.TvApp
import com.bruno.tv.data.SeriesItem
import com.bruno.tv.data.Vod
import com.bruno.tv.data.XtreamRepository
import com.bruno.tv.util.rememberUrlPainter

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
            focusedContainerColor = HisaFocus,
        ),
        scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.06f),
        border = androidx.tv.material3.CardDefaults.border(
            focusedBorder = androidx.tv.material3.Border(
                androidx.compose.foundation.BorderStroke(3.dp, HisaFocus), shape = shape,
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
                androidx.compose.foundation.BorderStroke(3.dp, HisaFocus), shape = shape,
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
    onSettings: () -> Unit = {},
    onProfiles: () -> Unit = {},
    restoreKey: String? = null,
    refocus: String? = null,
    focusNonce: Int = 0,
    onRefocused: () -> Unit = {},
) {
    val context = LocalContext.current
    ResumeStore.load(context)
    com.bruno.tv.data.FavoritesStore.load(context)
    var hero by remember { mutableStateOf<HeroInfo?>(null) }
    var stage by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableStateOf(0) }
    var showRefresh by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var clearFavsConfirm by remember { mutableStateOf(false) }
    var clearResumeConfirm by remember { mutableStateOf(false) }
    // Re-keys on profile switch too — each profile reads its own catalog cache.
    val profileId = com.bruno.tv.data.ProfileStore.activeId.value
    val rows by produceState<List<Row>>(emptyList(), refreshTick, profileId) {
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
    val newSeries by produceState<List<SeriesItem>>(emptyList(), refreshTick, profileId) {
        value = runCatching { XtreamRepository.loadSeries(force = refreshTick > 0).take(15) }
            .getOrDefault(emptyList())
    }
    val apps by produceState<List<TvApp>>(emptyList()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            AppRepository.loadTvApps(context)
        }
    }
    val loading = stage != null
    val accountOk = XtreamRepository.configured()
    val needAccount = {
        android.widget.Toast.makeText(
            context,
            "Update your Xtream account in Settings first",
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }
    // Movies tile grabs initial focus (unless a card is being restored after Back).
    val moviesFr = remember { FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(restoreKey, focusNonce) {
        if (refocus != null) {
            // Overlay just closed — Movies tile is the default landing focus.
            // Retry a few times: the request can race the overlay's disposal.
            var ok = false
            repeat(6) {
                if (!ok) {
                    kotlinx.coroutines.delay(80)
                    ok = runCatching { moviesFr.requestFocus(); true }.getOrDefault(false)
                }
            }
            onRefocused()
        } else if (restoreKey == null) runCatching { moviesFr.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
        // Full-screen backdrop: default wallpaper always, focused item's art on top.
        Image(
            painter = painterResource(com.bruno.tv.R.drawable.bg_default),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        val heroUrl = hero?.image
        if (!heroUrl.isNullOrBlank()) {
            rememberUrlPainter(heroUrl)?.let {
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
                    painter = painterResource(com.bruno.tv.R.drawable.bruno),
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
                // Last Xtream sync stamp — sits before the profile avatar.
                if (!loading && XtreamRepository.lastFetchedMs > 0L) {
                    Text(
                        "Updated " + java.text.SimpleDateFormat(
                            "MMM d, h:mm a", java.util.Locale.US,
                        ).format(java.util.Date(XtreamRepository.lastFetchedMs)),
                        fontSize = 12.sp, color = HisaMuted,
                    )
                    Spacer(Modifier.width(12.dp))
                }
                // Current profile avatar — opens the "Who's watching?" drawer.
                com.bruno.tv.data.ProfileStore.active()?.let { ap ->
                    var af by remember { mutableStateOf(false) }
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .onFocusChanged { af = it.isFocused }
                            .background(
                                Color(
                                    com.bruno.tv.data.ProfileStore.PALETTE[
                                        ap.colorIdx % com.bruno.tv.data.ProfileStore.PALETTE.size,
                                    ]
                                )
                            )
                            .then(
                                if (af) Modifier.border(2.dp, Color.White, CircleShape)
                                else Modifier
                            )
                            .clickable { onProfiles() }
                            .focusable(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            ap.name.firstOrNull()?.uppercase() ?: "?",
                            fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                }
                // Catalog refresh — syncs the active profile's Xtream data.
                Button(
                    onClick = {
                        if (accountOk) { showRefresh = true; refreshTick++ } else needAccount()
                    },
                    colors = ButtonDefaults.colors(
                        containerColor = Color.Black.copy(alpha = 0.6f),
                        contentColor = Color.White,
                        focusedContainerColor = HisaFocus,
                        focusedContentColor = Color.White,
                    ),
                ) { Text("⟳", fontSize = 24.sp) }
                Spacer(Modifier.width(10.dp))
                // Settings gear — opens Bruno TV settings (profiles, account).
                Button(
                    onClick = onSettings,
                    colors = ButtonDefaults.colors(
                        containerColor = Color.Black.copy(alpha = 0.6f),
                        contentColor = Color.White,
                        focusedContainerColor = HisaFocus,
                        focusedContentColor = Color.White,
                    ),
                ) { Text("⚙", fontSize = 24.sp) }
                Spacer(Modifier.width(10.dp))
                // About — app info, credits and version.
                Button(
                    onClick = { showAbout = true },
                    colors = ButtonDefaults.colors(
                        containerColor = Color.Black.copy(alpha = 0.6f),
                        contentColor = Color.White,
                        focusedContainerColor = HisaFocus,
                        focusedContentColor = Color.White,
                    ),
                ) { Text("ⓘ", fontSize = 22.sp) }
                Spacer(Modifier.width(10.dp))
                // Help — remote buttons and player-control reference.
                Button(
                    onClick = { showHelp = true },
                    colors = ButtonDefaults.colors(
                        containerColor = Color.Black.copy(alpha = 0.6f),
                        contentColor = Color.White,
                        focusedContainerColor = HisaFocus,
                        focusedContentColor = Color.White,
                    ),
                ) { Text("?", fontSize = 22.sp) }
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
                if (!accountOk) {
                    // Profile has no Xtream account — tiles stay disabled until configured.
                    Row(
                        Modifier
                            .padding(horizontal = 40.dp, vertical = 4.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(HisaTile)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("⚠", fontSize = 18.sp, color = HisaAccent)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                "No Xtream account for this profile",
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                            Text(
                                "Open ⚙ Settings → Account → Xtream account and enter " +
                                    "your server, username and password, then press Refresh.",
                                fontSize = 12.sp, color = HisaMuted,
                            )
                        }
                    }
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 40.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxWidth().height(130.dp),
                ) {
                    item {
                        BrowseTile(
                            "Movies",
                            XtreamRepository.cachedVod()?.size
                                ?.let { "${"%.1f".format(it / 1000f)}k+ titles" }
                                ?: "Catalog",
                            "▦",
                            modifier = Modifier
                                .focusRequester(moviesFr)
                                .alpha(if (accountOk) 1f else 0.35f),
                        ) {
                            if (accountOk) {
                                onNavigate(Screen.Category("vod", XtreamRepository.RECENT_ID, "Recently Added"))
                            } else needAccount()
                        }
                    }
                    item {
                        BrowseTile(
                            "Series", "Shows & episodes", "▤",
                            modifier = Modifier.alpha(if (accountOk) 1f else 0.35f),
                        ) {
                            if (accountOk) {
                                onNavigate(Screen.Category("series", XtreamRepository.RECENT_ID, "Recently Added"))
                            } else needAccount()
                        }
                    }
                    item {
                        BrowseTile(
                            "Live TV", "Channels", "◉",
                            modifier = Modifier.alpha(if (accountOk) 1f else 0.35f),
                        ) {
                            if (accountOk) onNavigate(Screen.Live) else needAccount()
                        }
                    }
                    item {
                        BrowseTile(
                            "Search", "Find anything", "⌕",
                            modifier = Modifier.alpha(if (accountOk) 1f else 0.35f),
                        ) {
                            if (accountOk) onNavigate(Screen.Search) else needAccount()
                        }
                    }
                    item {
                        BrowseTile(
                            "NAS", "Shared folder", "⛁",
                        ) {
                            onNavigate(Screen.Nas)
                        }
                    }
                }
                // Favorites — items starred on detail pages.
                val favs = com.bruno.tv.data.FavoritesStore.items()
                if (favs.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 40.dp, end = 40.dp, top = 14.dp, bottom = 4.dp),
                    ) {
                        Text(
                            "Favorites", fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold, color = HisaText,
                        )
                        Text(
                            "   hold OK on a card to remove",
                            fontSize = 11.sp, color = HisaMuted,
                        )
                        Spacer(Modifier.weight(1f))
                        ClearAllBtn { clearFavsConfirm = true }
                    }
                    ProgressiveItemsRow(
                        favs,
                        onClick = { onDetail(it) },
                        onFocused = { hero = heroFor(it) },
                        onLongClick = {
                            com.bruno.tv.data.FavoritesStore.toggle(context, it)
                            android.widget.Toast.makeText(
                                context, "Removed from favorites",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                }
                // Continue Watching — filtered to the active profile.
                val resumeEntries = ResumeStore.positions.entries
                    .filter { it.value > 15_000L && com.bruno.tv.data.ProfileStore.matches(it.key) }
                    .sortedByDescending { it.value }
                    .take(15)
                if (resumeEntries.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 40.dp, end = 40.dp, top = 14.dp, bottom = 4.dp),
                    ) {
                        Text(
                            "Continue Watching", fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold, color = HisaText,
                        )
                        Text(
                            "   hold OK on a card to remove",
                            fontSize = 11.sp, color = HisaMuted,
                        )
                        Spacer(Modifier.weight(1f))
                        ClearAllBtn { clearResumeConfirm = true }
                    }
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
                                onLongClick = {
                                    ResumeStore.clear(context, key)
                                    android.widget.Toast.makeText(
                                        context, "Removed from Continue Watching",
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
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
                            }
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
    // Detailed refresh modal — live stage while syncing, summary when done.
    if (showRefresh) {
        RefreshDialog(loading = loading, stage = stage) { showRefresh = false }
    }
    if (showAbout) {
        AboutDialog(onClose = { showAbout = false })
    }
    if (clearFavsConfirm) {
        ClearAllDialog(
            "favorites", com.bruno.tv.data.FavoritesStore.items().size,
            onClear = { com.bruno.tv.data.FavoritesStore.clear(context) },
        ) { clearFavsConfirm = false }
    }
    if (clearResumeConfirm) {
        ClearAllDialog(
            "continue watching entries",
            ResumeStore.positions.count {
                it.value > 15_000L && com.bruno.tv.data.ProfileStore.matches(it.key)
            },
            onClear = { ResumeStore.clearAll(context) },
        ) { clearResumeConfirm = false }
    }
    if (showHelp) {
        HelpDialog(onClose = { showHelp = false })
    }
}

/** Modal for the ⟳ refresh button — progress while syncing, result summary after. */
@Composable
private fun RefreshDialog(loading: Boolean, stage: String?, onClose: () -> Unit) {
    val okFr = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(430.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(26.dp),
        ) {
            Text(
                if (loading) "Movie catalog refreshing…" else "Movie catalog refreshed",
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold, color = Color.White,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "${XtreamRepository.accountServer()}  ·  ${XtreamRepository.accountUser()}",
                fontSize = 12.sp, color = HisaMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(18.dp))
            if (loading) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HisaSpinner(20)
                    Spacer(Modifier.width(14.dp))
                    Text(
                        stage ?: "Working…", fontSize = 14.sp, color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Keep this open — a 60k+ catalog can take a moment.",
                    fontSize = 12.sp, color = HisaMuted,
                )
            } else {
                val dVod = XtreamRepository.refreshDelta("vod")
                val dSer = XtreamRepository.refreshDelta("series")
                val dLive = XtreamRepository.refreshDelta("live")
                // Header for the per-category breakdown.
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(
                        "Category", fontSize = 12.sp, color = HisaMuted,
                        modifier = Modifier.width(140.dp),
                    )
                    Text(
                        "Total", fontSize = 12.sp, color = HisaMuted,
                        modifier = Modifier.width(80.dp),
                    )
                    Text(
                        "Added", fontSize = 12.sp, color = HisaMuted,
                        modifier = Modifier.width(64.dp),
                    )
                    Text("Removed", fontSize = 12.sp, color = HisaMuted)
                }
                RefreshStatRow(
                    "Movies", XtreamRepository.cachedVod()?.size ?: 0, dVod,
                )
                RefreshStatRow(
                    "Series", XtreamRepository.cachedSeries()?.size ?: 0, dSer,
                )
                RefreshStatRow(
                    "Live channels", XtreamRepository.cachedLive()?.size ?: 0, dLive,
                )
                RefreshInfoRow(
                    "Updated",
                    java.text.SimpleDateFormat(
                        "MMM d, h:mm a", java.util.Locale.US,
                    ).format(java.util.Date(XtreamRepository.lastFetchedMs)),
                )
                Spacer(Modifier.height(16.dp))
                Row {
                    Button(
                        onClick = onClose,
                        modifier = Modifier.focusRequester(okFr),
                        colors = ButtonDefaults.colors(
                            containerColor = HisaAccent,
                            contentColor = Color.White,
                            focusedContainerColor = HisaFocus,
                            focusedContentColor = Color.Black,
                        ),
                    ) { Text("Done", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(loading) {
        if (!loading) {
            kotlinx.coroutines.delay(120)
            runCatching { okFr.requestFocus() }
        }
    }
}

@Composable
private fun RefreshStatRow(label: String, total: Int, delta: Pair<Int, Int>?) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label, fontSize = 14.sp, color = HisaMuted,
            modifier = Modifier.width(140.dp),
        )
        Text(
            "%,d".format(total), fontSize = 14.sp, color = Color.White,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.width(80.dp),
        )
        Text(
            if (delta == null) "—" else "+${delta.first}", fontSize = 14.sp,
            color = Color(0xFF31D879), fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(64.dp),
        )
        Text(
            "−${delta?.second ?: 0}", fontSize = 14.sp,
            color = if ((delta?.second ?: 0) > 0) Color(0xFFFF6B6B) else HisaMuted,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun RefreshInfoRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(k, fontSize = 14.sp, color = HisaMuted, modifier = Modifier.width(150.dp))
        Text(v, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}


@Composable
internal fun ClearAllBtn(onClick: () -> Unit) {
    androidx.tv.material3.Button(
        onClick = onClick,
        colors = androidx.tv.material3.ButtonDefaults.colors(
            containerColor = HisaTile,
            contentColor = HisaMuted,
            focusedContainerColor = HisaFocus,
            focusedContentColor = Color.White,
        ),
    ) { Text("Clear all", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
internal fun ClearAllDialog(
    what: String, count: Int, onClear: () -> Unit, onClose: () -> Unit,
) {
    val clearFr = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(430.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(26.dp),
        ) {
            Text(
                "Clear $what?", fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold, color = Color.White,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "$count item" + (if (count == 1) "" else "s") + " will be removed.",
                fontSize = 14.sp, color = HisaMuted,
            )
            Spacer(Modifier.height(18.dp))
            Row {
                androidx.tv.material3.Button(
                    onClick = onClose,
                    colors = androidx.tv.material3.ButtonDefaults.colors(
                        containerColor = Color.White.copy(alpha = 0.14f),
                        contentColor = Color.White,
                        focusedContainerColor = HisaFocus,
                        focusedContentColor = Color.White,
                    ),
                ) { Text("Keep", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.width(12.dp))
                androidx.tv.material3.Button(
                    onClick = { onClear(); onClose() },
                    modifier = Modifier.focusRequester(clearFr),
                    colors = androidx.tv.material3.ButtonDefaults.colors(
                        containerColor = HisaAccent,
                        contentColor = Color.White,
                        focusedContainerColor = HisaFocus,
                        focusedContentColor = Color.White,
                    ),
                ) { Text("Clear all", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(150)
        runCatching { clearFr.requestFocus() }
    }
}
