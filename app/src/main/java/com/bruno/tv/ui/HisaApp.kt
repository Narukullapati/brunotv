package com.bruno.tv.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.bruno.tv.data.Episode
import com.bruno.tv.data.LiveChannel
import com.bruno.tv.data.Vod
import com.bruno.tv.util.rememberUrlPainter

// ---------- navigation ----------

internal sealed class Screen {
    data object Home : Screen()
    data object Movies : Screen()
    data object Series : Screen()
    data object Live : Screen()
    data object Search : Screen()
    data object Settings : Screen()
    data object Profiles : Screen()
    data object Resume : Screen()
    data object Favorites : Screen()
    data object Nas : Screen()
    data class Category(val kind: String, val id: String, val name: String) : Screen()
    data class Detail(val item: Any) : Screen()
    data class Player(
        val url: String,
        val resumeKey: String,
        val title: String,
        val subtitleQuery: String,
        val icon: String = "",
    ) : Screen()
}

internal fun playScreenForVod(v: Vod) =
    Screen.Player(v.streamUrl(), com.bruno.tv.data.ProfileStore.scope(v.resumeKey()), v.name, v.name, v.icon)

internal fun playScreenForEpisode(e: Episode, seriesName: String) =
    Screen.Player(e.streamUrl(), com.bruno.tv.data.ProfileStore.scope(e.resumeKey()), "$seriesName — S${e.season}E${e.episodeNum}", seriesName, e.still)

private fun playScreenForLive(ch: LiveChannel) =
    Screen.Player(ch.streamUrl(), com.bruno.tv.data.ProfileStore.scope("live:${ch.streamId}"), ch.name, "", ch.icon)

// ---------- root ----------

@Composable
fun HisaApp() {
    val context = LocalContext.current
    var stack by remember { mutableStateOf(listOf<Screen>(Screen.Home)) }
    val screen = stack.last()
    val overlay = screen is Screen.Settings || screen is Screen.Profiles
    // When an overlay closes, Home gets focus back on the button that opened it.
    var homeFocusNonce by remember { mutableStateOf(0) }
    var homeRefocus by remember { mutableStateOf<String?>(null) }
    var wasOverlay by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(overlay) {
        if (wasOverlay && !overlay) homeFocusNonce++
        wasOverlay = overlay
    }
    fun push(s: Screen) { stack = stack + s }
    fun pop() { if (stack.size > 1) stack = stack.dropLast(1) }
    // Back pops the stack; at a non-Home root it funnels to Home; on Home it
    // asks before exiting.
    var confirmExit by remember { mutableStateOf(false) }
    BackHandler(enabled = !confirmExit) {
        when {
            stack.size > 1 -> pop()
            screen !is Screen.Home -> stack = listOf(Screen.Home)
            else -> confirmExit = true
        }
    }
    var splash by remember { mutableStateOf(true) }
    // Search text + results live at app level — survives Detail → Back
    // round-trips and only recomputes when the query actually changes.
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Any>>(emptyList()) }
    var searchCatResults by remember {
        mutableStateOf<List<com.bruno.tv.data.XtreamRepository.CategoryHit>>(emptyList())
    }
    androidx.compose.runtime.LaunchedEffect(searchQuery) {
        searchResults = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            for (k in listOf("vod", "series", "live")) {
                runCatching { com.bruno.tv.data.XtreamRepository.ensureCategories(k) }
            }
            searchCatResults = com.bruno.tv.data.XtreamRepository.searchCategories(searchQuery)
            com.bruno.tv.data.XtreamRepository.search(searchQuery).take(120)
        }
    }
    val railScroll = androidx.compose.foundation.rememberScrollState()
    // Remembers the focused item per screen so focus restores on Back and on
    // rail→panel DPAD-right. Plain map (not state) — updated on every focus
    // move; readers only need it when composing/transferring focus.
    val lastFocus = remember { mutableMapOf<String, String>() }
    // Bumped when DPAD-right is pressed in the rail — content panels focus
    // their last-focused (or first) card.
    var panelNonce by remember { mutableIntStateOf(0) }
    fun routeKey(s: Screen): String = when (s) {
        is Screen.Home -> "home"
        is Screen.Movies -> "vod"
        is Screen.Series -> "series"
        is Screen.Live -> "live"
        is Screen.Category -> "cat:${s.kind}:${s.id}"
        is Screen.Resume -> "resume"
        is Screen.Favorites -> "favs"
        is Screen.Nas -> "nas"
        is Screen.Search -> "search"
        else -> ""
    }
    fun markFocus(item: Any) {
        val r = routeKey(stack.last())
        if (r.isNotEmpty()) lastFocus[r] = itemKey(item)
        // Any card gaining focus consumes the rail->panel transfer nonce, so a
        // stale bump can't re-grab focus when the grid later recomposes.
        panelNonce = 0
    }
    // Sidebar categories — computed once per section kind and held for the
    // whole session, so leaving/returning to the rail never reloads them.
    val railCatCache = remember {
        androidx.compose.runtime.mutableStateMapOf<String, List<Pair<String, String>>>()
    }
    val screenKind = kindFor(screen)
    // Library screens (Continue/Favorites) have no kind — the rail keeps the
    // last-browsed section's categories instead of collapsing.
    var lastContentKind by remember { mutableStateOf<String?>(null) }
    val railKind = screenKind ?: lastContentKind
    androidx.compose.runtime.LaunchedEffect(screenKind) {
        if (screenKind != null) lastContentKind = screenKind
    }
    // Right-side bar searches items of the current section.
    var itemQuery by remember(railKind) { mutableStateOf("") }
    var itemFieldFocused by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(railKind) {
        val k = railKind ?: return@LaunchedEffect
        if (railCatCache[k].isNullOrEmpty()) {
            railCatCache[k] = sidebarCategories(k)
        }
    }
    // Category item lists — computed once per category, kept for the session
    // so revisiting a list never re-filters the catalog.
    val catItemCache = remember {
        androidx.compose.runtime.mutableStateMapOf<String, List<Any>>()
    }
    // Profile switch invalidates every session cache — otherwise the rail
    // categories, category pages and search keep serving the previous
    // profile's catalog. Also lands the new profile back on Home.
    val activeProfileId = com.bruno.tv.data.ProfileStore.activeId.value
    androidx.compose.runtime.LaunchedEffect(activeProfileId) {
        railCatCache.clear()
        catItemCache.clear()
        searchQuery = ""
        searchResults = emptyList()
        searchCatResults = emptyList()
        itemQuery = ""
        lastFocus.clear()
        if (stack.size > 1 || stack.firstOrNull() !is Screen.Home) {
            stack = listOf(Screen.Home)
        }
    }
    val catScr = screen as? Screen.Category
    androidx.compose.runtime.LaunchedEffect(catScr?.let { "${it.kind}:${it.id}" }) {
        val c = catScr ?: return@LaunchedEffect
        val key = "${c.kind}:${c.id}"
        if (!catItemCache.containsKey(key)) {
            val list = categoryItems(c.kind, c.id)
            // Skip caching an empty result while the catalog isn't loaded —
            // retry next visit instead of pinning a false "No items".
            val catalogReady = when (c.kind) {
                "vod" -> !com.bruno.tv.data.XtreamRepository.cachedVod().isNullOrEmpty()
                "series" -> !com.bruno.tv.data.XtreamRepository.cachedSeries().isNullOrEmpty()
                else -> !com.bruno.tv.data.XtreamRepository.cachedLive().isNullOrEmpty()
            }
            if (list.isNotEmpty() || catalogReady) catItemCache[key] = list
        }
    }

    val view = LocalView.current
    Box(
        Modifier
            .fillMaxSize()
            .background(HisaBg)
            // Tick on every D-pad OK/Enter press — one handler covers all tiles,
            // rows, buttons and dialogs. Falls through (false) so the focused
            // element still receives the event.
            .onKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown &&
                    (ev.key == Key.DirectionCenter || ev.key == Key.Enter)
                ) {
                    view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                }
                false
            },
    ) {
        if (screen is Screen.Player) {
            PlayerScreen(
                url = screen.url, resumeKey = screen.resumeKey,
                title = screen.title, subtitleQuery = screen.subtitleQuery,
                icon = screen.icon,
            )
        } else {
            // Sidebar is hidden on Home, Search, Settings/Profiles drawers and Detail.
            val showRail = screen !is Screen.Home &&
                screen !is Screen.Search && screen !is Screen.Detail &&
                screen !is Screen.Settings && screen !is Screen.Profiles &&
                screen !is Screen.Nas
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().padding(start = if (showRail) 230.dp else 0.dp)) {
                    // Detail pushed over a section still reports the item's kind —
                    // suppress the bar+overlay there so Detail renders.
                    val searchKind = screenKind.takeIf { screen !is Screen.Detail }
                    Column(Modifier.fillMaxSize()) {
                    // Right-side search bar — items of the current section.
                    if (searchKind != null) {
                        ItemSearchBar(
                            itemQuery, { itemQuery = it },
                            onFocusChange = { itemFieldFocused = it },
                            onDown = { itemFieldFocused = false; panelNonce++ },
                            hint = "Search " + when (searchKind) {
                                "vod" -> "movies"; "series" -> "series"
                                else -> "channels"
                            } + "…",
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (searchKind != null && itemQuery.trim().length >= 2) {
                        KindSearchScreen(
                            searchKind, itemQuery.trim(),
                            onDetail = { markFocus(it); push(Screen.Detail(it)) },
                            onPlayLive = { markFocus(it); push(playScreenForLive(it)) },
                            onFocused = { markFocus(it) },
                            restoreKey = if (itemFieldFocused) null else lastFocus[routeKey(screen)],
                            focusNonce = if (itemFieldFocused) 0 else panelNonce,
                        )
                    } else when (screen) {
                        // Drawers overlay Home — it stays composed underneath.
                        is Screen.Home, is Screen.Settings, is Screen.Profiles -> HomeScreen(
                            onDetail = { markFocus(it); push(Screen.Detail(it)) },
                            onResume = { url, key, title ->
                                push(Screen.Player(url, key, title, title, com.bruno.tv.data.ResumeStore.icons[key] ?: ""))
                            },
                            onNavigate = { stack = listOf(it) },
                            onSettings = { homeRefocus = "gear"; push(Screen.Settings) },
                            onProfiles = { homeRefocus = "avatar"; push(Screen.Profiles) },
                            restoreKey = lastFocus["home"],
                            refocus = homeRefocus,
                            focusNonce = homeFocusNonce,
                            onRefocused = { homeRefocus = null },
                        )
                        is Screen.Movies -> MoviesScreen(
                            onDetail = { markFocus(it); push(Screen.Detail(it)) },
                            onFocused = { markFocus(it) },
                            restoreKey = lastFocus["vod"],
                            focusNonce = panelNonce,
                        )
                        is Screen.Series -> SeriesScreen(
                            onDetail = { markFocus(it); push(Screen.Detail(it)) },
                            onFocused = { markFocus(it) },
                            restoreKey = lastFocus["series"],
                            focusNonce = panelNonce,
                        )
                        is Screen.Live -> LiveScreen(
                            onPlay = { markFocus(it); push(playScreenForLive(it)) },
                            onFocused = { markFocus(it) },
                            restoreKey = lastFocus["live"],
                            focusNonce = panelNonce,
                        )
                        is Screen.Resume -> ContinueWatchingScreen(
                            onPlay = { url, key, title ->
                                push(Screen.Player(url, key, title, title, com.bruno.tv.data.ResumeStore.icons[key] ?: ""))
                            },
                            onFocused = { markFocus(it) },
                            restoreKey = lastFocus["resume"],
                            focusNonce = panelNonce,
                        )
                        is Screen.Favorites -> FavoritesScreen(
                            onDetail = { markFocus(it); push(Screen.Detail(it)) },
                            onPlayLive = { markFocus(it); push(playScreenForLive(it)) },
                            onFocused = { markFocus(it) },
                            restoreKey = lastFocus["favs"],
                            focusNonce = panelNonce,
                        )
                        is Screen.Category -> CategoryScreen(
                            screen.kind, screen.id, screen.name,
                            items = catItemCache["${screen.kind}:${screen.id}"],
                            onDetail = { markFocus(it); push(Screen.Detail(it)) },
                            onPlayLive = { markFocus(it); push(playScreenForLive(it)) },
                            onFocused = { markFocus(it) },
                            restoreKey = lastFocus[routeKey(screen)],
                            focusNonce = panelNonce,
                        )
                        is Screen.Search -> SearchScreen(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            results = searchResults,
                            categories = searchCatResults,
                            onCategory = { h -> push(Screen.Category(h.kind, h.id, h.name)) },
                            onDetail = { markFocus(it); push(Screen.Detail(it)) },
                            onPlayLive = { markFocus(it); push(playScreenForLive(it)) },
                            restoreKey = lastFocus["search"],
                        )
                        is Screen.Nas -> NasScreen(
                            onPlayFile = { e ->
                                push(
                                    Screen.Player(
                                        com.bruno.tv.data.NasStore.smbUrl(e.relPath),
                                        com.bruno.tv.data.ProfileStore.scope("nas:${e.relPath}"),
                                        e.name.substringBeforeLast('.'), e.name,
                                    )
                                )
                            },
                        )
                        is Screen.Detail -> DetailScreen(
                            item = screen.item,
                            onPlay = { push(it) },
                            onBack = { pop() },
                        )
                        else -> {}
                    }
                    // Settings drawer + profile modal overlay Home — it stays
                    // composed underneath and peeks through the dim scrim.
                    if (screen is Screen.Settings) {
                        SettingsScreen(onSwitchProfiles = { push(Screen.Profiles) })
                    }
                    if (screen is Screen.Profiles) {
                        ProfileDrawer(onClose = { pop() })
                    }
                    }
                    }
                }
                if (showRail) {
                    Sidebar(
                        current = screen,
                        railKind = railKind,
                        categories = railKind?.let { railCatCache[it].orEmpty() } ?: emptyList(),
                        activeCategoryId = stack.filterIsInstance<Screen.Category>().lastOrNull()?.id,
                        railScroll = railScroll,
                        onSelect = { stack = listOf(it) },
                        onCategory = { kind, id, name -> push(Screen.Category(kind, id, name)) },
                        onRight = { panelNonce++ },
                    ) {
                        (context as? Activity)?.finish()
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = splash,
            enter = fadeIn(),
            exit = fadeOut(tween(500)),
        ) {
            SplashScreen { splash = false }
        }

        // Exit confirmation — shown when Back is pressed on Home.
        if (confirmExit) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { confirmExit = false }) {
                Column(
                    Modifier
                        .width(420.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(HisaTile)
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Exit Bruno TV?", fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold, color = Color.White,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row {
                        Button(
                            onClick = { confirmExit = false },
                            colors = ButtonDefaults.colors(
                                containerColor = Color.White.copy(alpha = 0.16f),
                                contentColor = Color.White,
                                focusedContainerColor = HisaFocus,
                                focusedContentColor = Color.Black,
                            ),
                        ) { Text("Stay", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                        Spacer(Modifier.width(14.dp))
                        Button(
                            onClick = { (context as? Activity)?.finish() },
                            colors = ButtonDefaults.colors(
                                containerColor = HisaAccent,
                                focusedContainerColor = HisaFocus,
                                focusedContentColor = Color.White,
                            ),
                        ) { Text("Exit", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

// ---------- left sidebar (Netflix-style, expands on focus) ----------

private data class NavEntry(val icon: String, val label: String, val screen: Screen?)

/** The catalog kind represented by the current screen (drives sidebar categories). */
private fun kindFor(screen: Screen): String? = when (screen) {
    is Screen.Movies -> "vod"
    is Screen.Series -> "series"
    is Screen.Live -> "live"
    is Screen.Category -> screen.kind
    is Screen.Detail -> when (screen.item) {
        is Vod -> "vod"
        is com.bruno.tv.data.SeriesItem -> "series"
        is LiveChannel -> "live"
        else -> null
    }
    else -> null
}

/** Sidebar category list for a section — filtered to categories with content,
 *  "Recently Added" pinned first. Computed off the main thread. */
private suspend fun sidebarCategories(kind: String): List<Pair<String, String>> {
    com.bruno.tv.data.XtreamRepository.ensureCategories(kind)
    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val map = com.bruno.tv.data.XtreamRepository.categoryMap(kind)
        val withContent = when (kind) {
            "vod" -> com.bruno.tv.data.XtreamRepository.cachedVod()
                ?.groupBy { it.categoryId }?.filter { it.value.size >= 3 }?.keys
            "series" -> com.bruno.tv.data.XtreamRepository.cachedSeries()
                ?.groupBy { it.categoryId }?.filter { it.value.size >= 3 }?.keys
            else -> com.bruno.tv.data.XtreamRepository.cachedLive()
                ?.groupBy { it.categoryId }?.filter { it.value.size >= 3 }?.keys
        }
        val list = map.entries
            .filter { withContent == null || it.key in withContent }
            .map { it.key to it.value.trim() }
        if (kind == "vod" || kind == "series")
            listOf(com.bruno.tv.data.XtreamRepository.RECENT_ID to "Recently Added") + list
        else list
    }
}

/** Items of one category (or the Recently Added delta) — computed off-thread. */
private suspend fun categoryItems(kind: String, id: String): List<Any> =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        if (id == com.bruno.tv.data.XtreamRepository.RECENT_ID) {
            runCatching { com.bruno.tv.data.XtreamRepository.recentItems(kind) }
                .getOrDefault(emptyList())
        } else {
            (when (kind) {
                "vod" -> runCatching { com.bruno.tv.data.XtreamRepository.loadVod() }
                    .getOrDefault(emptyList()).filter { it.categoryId == id }
                "series" -> runCatching { com.bruno.tv.data.XtreamRepository.loadSeries() }
                    .getOrDefault(emptyList()).filter { it.categoryId == id }
                else -> runCatching { com.bruno.tv.data.XtreamRepository.loadLive() }
                    .getOrDefault(emptyList()).filter { it.categoryId == id }
            }).take(120)
        }
    }

@Composable
private fun Sidebar(
    current: Screen,
    railKind: String?,
    categories: List<Pair<String, String>>,
    activeCategoryId: String?,
    railScroll: androidx.compose.foundation.ScrollState,
    onSelect: (Screen) -> Unit,
    onCategory: (kind: String, id: String, name: String) -> Unit,
    onRight: () -> Unit = {},
    onExit: () -> Unit,
) {
    val kind = railKind
    // Keep the selected category scrolled into view when returning to the rail.
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.LaunchedEffect(categories, activeCategoryId) {
        val idx = categories.indexOfFirst { it.first == activeCategoryId }
        if (idx >= 0) {
            railScroll.scrollTo(maxOf(0, (idx - 3) * with(density) { 46.dp.roundToPx() }))
        }
    }
    Column(
        Modifier
            .width(230.dp)
            .fillMaxHeight()
            .background(HisaTile.copy(alpha = 0.85f))
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        // Brand pinned at the top — never scrolls away.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, bottom = 18.dp),
        ) {
            Image(
                painter = androidx.compose.ui.res.painterResource(com.bruno.tv.R.drawable.bruno),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "BRUNO TV",
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                color = HisaAccent,
                maxLines = 1,
                overflow = TextOverflow.Clip,
            )
        }
        // Scrollable area: Home + categories.
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(railScroll),
            horizontalAlignment = Alignment.Start,
        ) {
            RailItem(NavEntry("⌂", "Home", Screen.Home), current == Screen.Home, onRight = onRight) {
                onSelect(Screen.Home)
            }
            Text(
                "LIBRARY", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                color = HisaMuted,
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
            )
            RailItem(NavEntry("▶", "Continue", Screen.Resume), current == Screen.Resume, onRight = onRight) {
                onSelect(Screen.Resume)
            }
            RailItem(NavEntry("★", "Favorites", Screen.Favorites), current == Screen.Favorites, onRight = onRight) {
                onSelect(Screen.Favorites)
            }
            RailItem(
                NavEntry("✚", "Recently Added", null),
                activeCategoryId == com.bruno.tv.data.XtreamRepository.RECENT_ID,
                onRight = onRight,
            ) {
                kind?.let { onCategory(it, com.bruno.tv.data.XtreamRepository.RECENT_ID, "Recently Added") }
            }
            // Sub-categories of the section the user is browsing.
            if (kind != null) {
                Text(
                    "CATEGORIES", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    color = HisaMuted,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                )
                if (categories.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) { HisaSpinner(18) }
                } else categories.filter {
                    it.first != com.bruno.tv.data.XtreamRepository.RECENT_ID
                }.forEach { (id, name) ->
                    RailItem(NavEntry("▸", name, null), id == activeCategoryId, onRight = onRight) {
                        onCategory(kind, id, name)
                    }
                }
            }
        }
        // Exit pinned at the bottom.
        Spacer(Modifier.height(6.dp))
        RailItem(NavEntry("✕", "Exit", null), false, onRight = onRight) { onExit() }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RailItem(
    entry: NavEntry,
    selected: Boolean,
    onRight: () -> Unit = {},
    onClick: () -> Unit,
) {
    // Icon-only rail: the label floats in a Popup (never clipped by the rail).
    var focused by remember { mutableStateOf(false) }
    Box {
        Button(
            onClick = onClick,
            colors = ButtonDefaults.colors(
                containerColor = if (selected) HisaFocus.copy(alpha = 0.35f) else Color.Transparent,
                contentColor = HisaText,
                focusedContainerColor = HisaFocus,
                focusedContentColor = Color.White,
            ),
            modifier = Modifier
                .fillMaxWidth()
                // DPAD-right leaves the rail → content panel (last-focused
                // card, or the first one). Consumed here so focus never
                // falls on the search bar or a mid-panel card by geometry.
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionRight) {
                        onRight(); true
                    } else false
                }
                .onFocusChanged { focused = it.isFocused }
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
            ) {
                Text(entry.icon, fontSize = 15.sp, modifier = Modifier.width(22.dp))
                Text(
                    entry.label, fontSize = 14.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (focused && entry.label.length > 22) {
            val xOff = with(androidx.compose.ui.platform.LocalDensity.current) { 228.dp.roundToPx() }
            androidx.compose.ui.window.Popup(
                alignment = Alignment.CenterStart,
                offset = androidx.compose.ui.unit.IntOffset(xOff, 0),
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(HisaAccent)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        entry.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = Color.White, maxLines = 1, softWrap = false,
                    )
                }
            }
        }
    }
}

/** Right-side item search bar shown atop Movies/Series/Live content. */
@Composable
private fun ItemSearchBar(
    query: String, onQueryChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit = {}, onDown: () -> Unit = {}, hint: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(start = 40.dp, end = 40.dp, top = 14.dp, bottom = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(HisaTile)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text("⌕", fontSize = 15.sp, color = HisaMuted)
        Spacer(Modifier.width(9.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
            cursorBrush = SolidColor(HisaAccent),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onFocusChange(it.isFocused) }
                // DPAD-DOWN leaves the keyboard and lands on the grid below
                // (first card, or the last-focused one when there is a match).
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) {
                        onDown(); true
                    } else false
                },
            decorationBox = { inner ->
                if (query.isEmpty()) Text(hint, fontSize = 15.sp, color = HisaMuted)
                inner()
            },
        )
    }
}

// ---------- shared card ----------

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun HisaCard(
    title: String,
    iconUrl: String,
    badge: String? = null,
    badgeColor: Color = HisaAccent,
    topBadge: String? = null,
    progress: Float? = null,
    wide: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onFocused: () -> Unit = {},
) {
    val shape = RoundedCornerShape(10.dp)
    Card(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier
            .size(width = if (wide) 230.dp else 118.dp, height = if (wide) 130.dp else 172.dp)
            .onFocusChanged { if (it.isFocused) onFocused() },
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(
            containerColor = HisaTile,
            focusedContainerColor = HisaTileFocused,
        ),
        scale = CardDefaults.scale(focusedScale = 1.08f),
        border = CardDefaults.border(
            focusedBorder = Border(BorderStroke(3.dp, HisaFocus), shape = shape),
        ),
    ) {
        Box(Modifier.fillMaxSize()) {
            rememberUrlPainter(iconUrl)?.let {
                Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)))
                )
            )
            badge?.let {
                Text(
                    it, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart).padding(7.dp)
                        .clip(RoundedCornerShape(5.dp)).background(badgeColor)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            topBadge?.let {
                Text(
                    it, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    color = Color(0xFFFFC107),
                    modifier = Modifier
                        .align(Alignment.TopEnd).padding(7.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                Text(
                    title, fontSize = 12.sp, color = Color.White,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                )
                progress?.let { ProgressBar(it) }
            }
        }
    }
}
