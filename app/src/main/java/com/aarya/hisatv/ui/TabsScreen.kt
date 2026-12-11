package com.aarya.hisatv.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.aarya.hisatv.data.LiveChannel
import com.aarya.hisatv.data.SeriesItem
import com.aarya.hisatv.data.Vod
import com.aarya.hisatv.data.XtreamRepository

private data class CatRow(val title: String, val items: List<Any>)

@Composable
internal fun MoviesScreen(onDetail: (Any) -> Unit, restoreKey: String? = null) {
    val rows by produceState<List<CatRow>>(emptyList()) {
        XtreamRepository.ensureCategories("vod")
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val all = runCatching { XtreamRepository.loadVod() }.getOrDefault(emptyList())
            all.groupBy { it.categoryId }
                .filter { it.key.isNotBlank() && it.value.size >= 15 }
                .toList().sortedByDescending { it.second.size }.take(12)
                .map { (id, items) ->
                    CatRow(XtreamRepository.categoryName("vod", id).trim(), items.take(150))
                }
        }
    }
    CategoryRows(rows, onClick = onDetail, restoreKey = restoreKey)
}

@Composable
internal fun SeriesScreen(onDetail: (Any) -> Unit, restoreKey: String? = null) {
    val rows by produceState<List<CatRow>>(emptyList()) {
        XtreamRepository.ensureCategories("series")
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val all = runCatching { XtreamRepository.loadSeries() }.getOrDefault(emptyList())
            val out = mutableListOf(CatRow("New series", all.take(60)))
            all.groupBy { it.categoryId }
                .filter { it.key.isNotBlank() && it.value.size >= 10 }
                .toList().sortedByDescending { it.second.size }.take(10)
                .forEach { (id, items) ->
                    out += CatRow(XtreamRepository.categoryName("series", id).trim(), items.take(150))
                }
            out
        }
    }
    CategoryRows(rows, onClick = onDetail, restoreKey = restoreKey)
}

@Composable
internal fun LiveScreen(onPlay: (LiveChannel) -> Unit, restoreKey: String? = null) {
    val rows by produceState<List<CatRow>>(emptyList()) {
        XtreamRepository.ensureCategories("live")
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val all = runCatching { XtreamRepository.loadLive() }.getOrDefault(emptyList())
            all.groupBy { it.categoryId }
                .filter { it.key.isNotBlank() && it.value.size >= 5 }
                .toList().sortedByDescending { it.second.size }.take(10)
                .map { (id, items) ->
                    CatRow(XtreamRepository.categoryName("live", id).trim(), items.take(150))
                }
        }
    }
    CategoryRows(rows, restoreKey = restoreKey) { item -> (item as? LiveChannel)?.let(onPlay) }
}

@Composable
private fun CategoryRows(
    rows: List<CatRow>,
    restoreKey: String? = null,
    onClick: (Any) -> Unit = {},
) {
    if (rows.isEmpty()) {
        CenteredLoading()
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        rows.forEach { row ->
            SectionTitle(row.title)
            ProgressiveItemsRow(row.items, onClick = onClick, restoreKey = restoreKey)
        }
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
    restoreKey: String? = null,
) {
    val list = items ?: emptyList()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 40.dp, top = 16.dp, bottom = 6.dp),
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
            }
        val targetIdx = restoreKey?.let { k -> list.indexOfFirst { itemKey(it) == k } } ?: -1
        val shown = rememberProgressiveItems(
            list, ensureCount = if (targetIdx >= 0) targetIdx + 2 else 0,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 40.dp),
        ) {
            shown.forEach { item ->
                ItemCard(item, restoreFocus = itemKey(item) == restoreKey, onClick = {
                    when (item) {
                        is LiveChannel -> onPlayLive(item)
                        else -> onDetail(item)
                    }
                })
            }
        }
        }
        // Centered spinner while the category items load.
        if (items == null) CenteredLoading()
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
    onDetail: (Any) -> Unit,
    onPlayLive: (LiveChannel) -> Unit,
    restoreKey: String? = null,
) {
    val focus = remember { FocusRequester() }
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
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(HisaTile)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            decorationBox = { inner ->
                if (query.isEmpty()) Text("Search movies, series, channels…", fontSize = 20.sp, color = HisaMuted)
                inner()
            },
        )
        Spacer(Modifier.height(14.dp))
        val shown = rememberProgressiveItems(results)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        ) {
            shown.forEach { item ->
                ItemCard(item, restoreFocus = itemKey(item) == restoreKey, onClick = {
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
