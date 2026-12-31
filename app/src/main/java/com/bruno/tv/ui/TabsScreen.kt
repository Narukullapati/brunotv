package com.bruno.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.bruno.tv.data.LiveChannel
import com.bruno.tv.data.SeriesItem
import com.bruno.tv.data.Vod
import com.bruno.tv.data.XtreamRepository

private data class CatRow(val title: String, val items: List<Any>)

private fun kindLabel(kind: String) = when (kind) {
    "vod" -> "Movies"; "series" -> "Series"; else -> "Live"
}

private fun sortNameOf(item: Any) = when (item) {
    is Vod -> item.name; is SeriesItem -> item.name; is LiveChannel -> item.name
    else -> ""
}

private fun sortAddedOf(item: Any) = when (item) {
    is Vod -> item.added; is SeriesItem -> item.added; else -> 0L
}

@Composable
internal fun MoviesScreen(
    onDetail: (Any) -> Unit,
    restoreKey: String? = null,
    onFocused: (Any) -> Unit = {},
    focusNonce: Int = 0,
) {
    // Re-key on profile switch — each profile reads its own catalog.
    val profileId = com.bruno.tv.data.ProfileStore.activeId.value
    val rows by produceState<List<CatRow>>(emptyList(), profileId) {
        XtreamRepository.ensureCategories("vod")
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val all = runCatching { XtreamRepository.loadVod() }.getOrDefault(emptyList())
            // Cap at 150 items per category in one pass — groupBy would build
            // full lists (200k+ refs) before taking the slice.
            val (groups, counts) = XtreamRepository.groupCapped(all, 150) { it.categoryId }
            groups.entries
                .filter { it.key.isNotBlank() && (counts[it.key] ?: 0) >= 15 }
                .sortedByDescending { counts[it.key] ?: 0 }.take(12)
                .map { (id, items) ->
                    CatRow(XtreamRepository.categoryName("vod", id).trim(), items)
                }
        }
    }
    CategoryRows(
        rows, onClick = onDetail, onFocused = onFocused,
        restoreKey = restoreKey, focusNonce = focusNonce,
    )
}

@Composable
internal fun SeriesScreen(
    onDetail: (Any) -> Unit,
    restoreKey: String? = null,
    onFocused: (Any) -> Unit = {},
    focusNonce: Int = 0,
) {
    val profileId = com.bruno.tv.data.ProfileStore.activeId.value
    val rows by produceState<List<CatRow>>(emptyList(), profileId) {
        XtreamRepository.ensureCategories("series")
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val all = runCatching { XtreamRepository.loadSeries() }.getOrDefault(emptyList())
            val out = mutableListOf(CatRow("New series", all.take(60)))
            val (groups, counts) = XtreamRepository.groupCapped(all, 150) { it.categoryId }
            groups.entries
                .filter { it.key.isNotBlank() && (counts[it.key] ?: 0) >= 10 }
                .sortedByDescending { counts[it.key] ?: 0 }.take(10)
                .forEach { (id, items) ->
                    out += CatRow(XtreamRepository.categoryName("series", id).trim(), items)
                }
            out
        }
    }
    CategoryRows(
        rows, onClick = onDetail, onFocused = onFocused,
        restoreKey = restoreKey, focusNonce = focusNonce,
    )
}

@Composable
internal fun LiveScreen(
    onPlay: (LiveChannel) -> Unit,
    restoreKey: String? = null,
    onFocused: (Any) -> Unit = {},
    focusNonce: Int = 0,
) {
    val profileId = com.bruno.tv.data.ProfileStore.activeId.value
    val rows by produceState<List<CatRow>>(emptyList(), profileId) {
        XtreamRepository.ensureCategories("live")
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val all = runCatching { XtreamRepository.loadLive() }.getOrDefault(emptyList())
            val (groups, counts) = XtreamRepository.groupCapped(all, 150) { it.categoryId }
            groups.entries
                .filter { it.key.isNotBlank() && (counts[it.key] ?: 0) >= 5 }
                .sortedByDescending { counts[it.key] ?: 0 }.take(10)
                .map { (id, items) ->
                    CatRow(XtreamRepository.categoryName("live", id).trim(), items)
                }
        }
    }
    CategoryRows(rows, restoreKey = restoreKey, onFocused = onFocused, focusNonce = focusNonce) {
        item -> (item as? LiveChannel)?.let(onPlay)
    }
}

@Composable
private fun CategoryRows(
    rows: List<CatRow>,
    restoreKey: String? = null,
    onFocused: (Any) -> Unit = {},
    focusNonce: Int = 0,
    onClick: (Any) -> Unit = {},
) {
    if (rows.isEmpty()) {
        CenteredLoading()
        return
    }
    // "First item" fallback applies only when no row holds the restore target.
    val anyTarget = restoreKey != null &&
        rows.any { r -> r.items.any { itemKey(it) == restoreKey } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            rows.forEachIndexed { i, row ->
                SectionTitle(row.title)
                ProgressiveItemsRow(
                    row.items,
                    onClick = onClick,
                    onFocused = onFocused,
                    restoreKey = restoreKey,
                    focusNonce = focusNonce,
                    firstRow = i == 0 && !anyTarget,
                )
            }
        }
        ProfileBadge(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 40.dp))
    }
}

/** Grid of all items inside one sidebar-selected category. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CategoryScreen(
    kind: String, id: String, name: String,
    items: List<Any>?, // null while the session cache computes it
    onDetail: (Any) -> Unit,
    onPlayLive: (LiveChannel) -> Unit = {},
    onFocused: (Any) -> Unit = {},
    restoreKey: String? = null,
    focusNonce: Int = 0,
) {
    // Sort: latest uploaded first by default; OK on the chip switches to A–Z.
    var sortByName by remember { mutableStateOf(false) }
    val list = remember(items, sortByName) {
        when {
            items == null -> emptyList()
            sortByName -> items.sortedBy { sortNameOf(it).lowercase() }
            else -> items.sortedByDescending { sortAddedOf(it) }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 40.dp, end = 40.dp, top = 16.dp, bottom = 6.dp),
            ) {
                Text(name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.width(12.dp))
                if (list.isNotEmpty()) Text("${list.size} items", fontSize = 13.sp, color = HisaMuted)
                if (items != null && list.isEmpty()) {
                    Text(
                        if (id == XtreamRepository.RECENT_ID) "No new items since last refresh"
                        else "No items", fontSize = 13.sp, color = HisaMuted,
                    )
                }
                Spacer(Modifier.weight(1f))
                androidx.tv.material3.Button(
                    onClick = { sortByName = !sortByName },
                    colors = androidx.tv.material3.ButtonDefaults.colors(
                        containerColor = HisaTile,
                        contentColor = HisaMuted,
                        focusedContainerColor = HisaFocus,
                        focusedContentColor = Color.White,
                    ),
                ) {
                    Text(
                        "Sort: " + if (sortByName) "A–Z" else "Latest",
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.width(12.dp))
                ProfileBadge()
            }
        val targetIdx = restoreKey?.let { k -> list.indexOfFirst { itemKey(it) == k } } ?: -1
        val gridScroll = rememberScrollState()
        // Lazy paging: first page only, append a page each time the user
        // scrolls near the bottom — huge categories never compose thousands
        // of cards at once.
        var shownCount by remember(list) {
            mutableIntStateOf(minOf(maxOf(36, if (targetIdx >= 0) targetIdx + 6 else 0), list.size))
        }
        LaunchedEffect(list) {
            androidx.compose.runtime.snapshotFlow { gridScroll.value to gridScroll.maxValue }
                .collect { (v, max) ->
                    if (max > 0 && v >= max - 600 && shownCount < list.size) {
                        shownCount = minOf(shownCount + 36, list.size)
                    }
                }
        }
        val shown = list.take(shownCount)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(gridScroll)
                .padding(horizontal = 40.dp),
        ) {
            shown.forEachIndexed { idx, item ->
                ItemCard(
                    item,
                    restoreFocus = itemKey(item) == restoreKey ||
                        (focusNonce > 0 && targetIdx < 0 && idx == 0),
                    focusNonce = focusNonce,
                    onFocused = { onFocused(item) },
                    onClick = {
                        when (item) {
                            is LiveChannel -> onPlayLive(item)
                            else -> onDetail(item)
                        }
                    },
                )
            }
        }
        }
        // Centered spinner while the category items load.
        if (items == null) CenteredLoading()
    }
}

/** Sidebar-search results — matching items of one catalog kind as a grid. */
@Composable
internal fun KindSearchScreen(
    kind: String,
    query: String,
    onDetail: (Any) -> Unit,
    onPlayLive: (LiveChannel) -> Unit = {},
    onFocused: (Any) -> Unit = {},
    restoreKey: String? = null,
    focusNonce: Int = 0,
) {
    val items by produceState<List<Any>?>(
        null, kind, query, com.bruno.tv.data.ProfileStore.activeId.value,
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                when (kind) {
                    "vod" -> XtreamRepository.loadVod()
                    "series" -> XtreamRepository.loadSeries()
                    else -> XtreamRepository.loadLive()
                }
            }
            XtreamRepository.searchKind(kind, query)
        }
    }
    CategoryScreen(
        kind, "", "Results for \"$query\"",
        items = items, onDetail = onDetail, onPlayLive = onPlayLive,
        onFocused = onFocused, restoreKey = restoreKey, focusNonce = focusNonce,
    )
}

/** Full-screen "Continue Watching" library — every resumable item for the
 *  active profile, wide cards with resume progress. Long-press OK removes one,
 *  the header button clears all (with confirmation). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ContinueWatchingScreen(
    onPlay: (url: String, key: String, title: String) -> Unit,
    onFocused: (String) -> Unit = {},
    restoreKey: String? = null,
    focusNonce: Int = 0,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val entries = com.bruno.tv.data.ResumeStore.positions.entries
        .filter { it.value > 15_000L && com.bruno.tv.data.ProfileStore.matches(it.key) }
        .sortedByDescending { it.value }
    var clearConfirm by remember { mutableStateOf(false) }
    val targetIdx = restoreKey?.let { k -> entries.indexOfFirst { it.key == k } } ?: -1
    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 40.dp, end = 40.dp, top = 16.dp, bottom = 6.dp),
        ) {
            Text("Continue Watching", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.width(12.dp))
            if (entries.isEmpty()) {
                Text("Nothing to resume yet", fontSize = 13.sp, color = HisaMuted)
            } else {
                Text("${entries.size} items", fontSize = 13.sp, color = HisaMuted)
                Text("   hold OK on a card to remove", fontSize = 11.sp, color = HisaMuted)
            }
            Spacer(Modifier.weight(1f))
            if (entries.isNotEmpty()) ClearAllBtn { clearConfirm = true }
            Spacer(Modifier.width(16.dp))
            ProfileBadge()
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 40.dp),
        ) {
            entries.forEachIndexed { idx, e ->
                val key = e.key
                val dur = com.bruno.tv.data.ResumeStore.durations[key] ?: 0L
                val fr = remember(key) { FocusRequester() }
                val wantFocus = key == restoreKey ||
                    (focusNonce > 0 && targetIdx < 0 && idx == 0)
                if (wantFocus) {
                    LaunchedEffect(focusNonce) { fr.requestFocus() }
                }
                HisaCard(
                    title = com.bruno.tv.data.ResumeStore.titles[key] ?: "Resume",
                    iconUrl = com.bruno.tv.data.ResumeStore.icons[key] ?: "",
                    badge = "Resume ${e.value / 60_000L}m",
                    progress = if (dur > 0) e.value.toFloat() / dur else null,
                    wide = true,
                    modifier = if (wantFocus) Modifier.focusRequester(fr) else Modifier,
                    onClick = {
                        com.bruno.tv.data.ResumeStore.urls[key]?.let { url ->
                            onPlay(url, key, com.bruno.tv.data.ResumeStore.titles[key] ?: "")
                        }
                    },
                    onLongClick = {
                        com.bruno.tv.data.ResumeStore.clear(context, key)
                        android.widget.Toast.makeText(
                            context, "Removed from Continue Watching",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onFocused = { onFocused(key) },
                )
            }
        }
    }
    if (clearConfirm) {
        ClearAllDialog(
            "continue watching entries", entries.size,
            onClear = { com.bruno.tv.data.ResumeStore.clearAll(context) },
        ) { clearConfirm = false }
    }
}

/** Full-screen "Favorites" library — every favorited item across kinds.
 *  Long-press OK unfavorites one, the header button clears all. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FavoritesScreen(
    onDetail: (Any) -> Unit,
    onPlayLive: (LiveChannel) -> Unit = {},
    onFocused: (Any) -> Unit = {},
    restoreKey: String? = null,
    focusNonce: Int = 0,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val favs = com.bruno.tv.data.FavoritesStore.items()
    var clearConfirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 40.dp, end = 40.dp, top = 16.dp, bottom = 6.dp),
        ) {
            Text("Favorites", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.width(12.dp))
            if (favs.isEmpty()) {
                Text("No favorites yet", fontSize = 13.sp, color = HisaMuted)
            } else {
                Text("${favs.size} items", fontSize = 13.sp, color = HisaMuted)
                Text("   hold OK on a card to remove", fontSize = 11.sp, color = HisaMuted)
            }
            Spacer(Modifier.weight(1f))
            if (favs.isNotEmpty()) ClearAllBtn { clearConfirm = true }
            Spacer(Modifier.width(16.dp))
            ProfileBadge()
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 40.dp),
        ) {
            favs.forEachIndexed { idx, item ->
                ItemCard(
                    item,
                    restoreFocus = itemKey(item) == restoreKey || (focusNonce > 0 && idx == 0),
                    focusNonce = focusNonce,
                    onFocused = { onFocused(item) },
                    onClick = {
                        when (item) {
                            is LiveChannel -> onPlayLive(item)
                            else -> onDetail(item)
                        }
                    },
                    onLongClick = {
                        com.bruno.tv.data.FavoritesStore.toggle(context, item)
                        android.widget.Toast.makeText(
                            context, "Removed from favorites",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
            }
        }
    }
    if (clearConfirm) {
        ClearAllDialog(
            "favorites", favs.size,
            onClear = { com.bruno.tv.data.FavoritesStore.clear(context) },
        ) { clearConfirm = false }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = HisaText,
        modifier = Modifier.padding(start = 40.dp, top = 14.dp, bottom = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<Any>,
    categories: List<XtreamRepository.CategoryHit> = emptyList(),
    onCategory: (XtreamRepository.CategoryHit) -> Unit = {},
    onDetail: (Any) -> Unit,
    onPlayLive: (LiveChannel) -> Unit,
    restoreKey: String? = null,
) {
    val focus = remember { FocusRequester() }
    // While the field owns focus, result cards must not auto-focus (a restored
    // match recomposing on each keystroke would steal the keyboard).
    var fieldFocused by remember { androidx.compose.runtime.mutableStateOf(false) }
    var resultsNonce by remember { mutableIntStateOf(0) }
    // Preload catalogs so search covers everything (disk/memory only).
    produceState<Unit>(Unit) {
        runCatching { XtreamRepository.loadSeries() }
        runCatching { XtreamRepository.loadLive() }
        runCatching { XtreamRepository.loadVod() }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 10.dp)) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 20.sp),
            cursorBrush = SolidColor(HisaAccent),
            modifier = Modifier
                .focusRequester(focus)
                .onFocusChanged { fieldFocused = it.isFocused }
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) {
                        fieldFocused = false; resultsNonce++; true
                    } else false
                }
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(HisaTile)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            decorationBox = { inner ->
                if (query.isEmpty()) Text("Search movies, series, channels, categories…", fontSize = 20.sp, color = HisaMuted)
                inner()
            },
        )
        Spacer(Modifier.height(14.dp))
        // Matching categories (e.g. "telugu fhd" → TELUGU | FHD) — a chip opens
        // the whole category grid.
        if (categories.isNotEmpty()) {
            Text(
                "Categories", fontSize = 15.sp, color = HisaMuted,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(categories) { _, h ->
                    androidx.tv.material3.Button(
                        onClick = { onCategory(h) },
                        colors = androidx.tv.material3.ButtonDefaults.colors(
                            containerColor = HisaTile,
                            contentColor = Color.White,
                            focusedContainerColor = HisaFocus,
                            focusedContentColor = Color.White,
                        ),
                    ) {
                        Column {
                            Text(
                                h.name, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                            )
                            Text(
                                "${kindLabel(h.kind)} · " +
                                    "%,d".format(h.count) + " items",
                                fontSize = 11.sp,
                                color = Color.White.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        val shown = rememberProgressiveItems(results)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        ) {
            shown.forEachIndexed { idx, item ->
                ItemCard(item,
                    restoreFocus = !fieldFocused &&
                        (itemKey(item) == restoreKey || (resultsNonce > 0 && idx == 0)),
                    focusNonce = resultsNonce,
                    onFocused = { resultsNonce = 0 }, onClick = {
                    when (item) {
                        is LiveChannel -> onPlayLive(item)
                        else -> onDetail(item)
                    }
                })
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
}
