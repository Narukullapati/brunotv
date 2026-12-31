package com.bruno.tv.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

/** Netflix-ish palette. */
val HisaBg = Color(0xFF0B0B0F)
val HisaTile = Color(0xFF1B1B22)
val HisaTileFocused = Color(0xFF2A2A33)
val HisaAccent = Color(0xFFE50914)
/** Selection/focus highlight — green, applied app-wide to borders and fills. */
val HisaFocus = Color(0xFF2E9E4F)
val HisaText = Color(0xFFF5F5F4)
val HisaMuted = Color(0xFFA1A1AA)

@Composable
fun HisaBadge(text: String, color: Color = HisaAccent) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
        modifier = Modifier
            .padding(end = 8.dp)
            .background(color, RoundedCornerShape(5.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Read-only "who's watching" chip — active profile color + initial + name.
 *  Shown on catalog/library screens so the active viewer is always visible. */
@Composable
fun ProfileBadge(modifier: Modifier = Modifier) {
    val p = com.bruno.tv.data.ProfileStore.active() ?: return
    androidx.compose.foundation.layout.Row(
        modifier
            .background(HisaBg.copy(alpha = 0.8f), RoundedCornerShape(50))
            .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(26.dp)
                .background(
                    Color(
                        com.bruno.tv.data.ProfileStore.PALETTE[
                            p.colorIdx % com.bruno.tv.data.ProfileStore.PALETTE.size,
                        ]
                    ),
                    androidx.compose.foundation.shape.CircleShape,
                ),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            Text(
                p.name.firstOrNull()?.uppercase() ?: "?",
                fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Color.White,
            )
        }
        androidx.compose.foundation.layout.Spacer(
            Modifier.width(8.dp),
        )
        Text(p.name, fontSize = 13.sp, color = HisaMuted)
    }
}

@Composable
fun HisaSpinner(size: Int = 22) {
    val angle by rememberInfiniteTransition(label = "spin").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "spin",
    )
    Canvas(Modifier.size(size.dp)) {
        drawArc(
            color = HisaAccent,
            startAngle = angle,
            sweepAngle = 280f,
            useCenter = false,
            style = Stroke(width = 3.dp.toPx()),
        )
    }
}

/** Full-screen centered spinner — shown while any load is in progress. */
@Composable
fun CenteredLoading(label: String = "Loading…") {
    Box(
        Modifier.fillMaxSize(),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        ) {
            HisaSpinner(40)
            androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
            Text(label, fontSize = 14.sp, color = HisaMuted)
        }
    }
}

@Composable
fun ProgressBar(fraction: Float) {
    Box(Modifier.height(3.dp).background(Color.White.copy(alpha = 0.25f))) {
        Box(
            Modifier
                .height(3.dp)
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .background(HisaAccent)
        )
    }
}

/** Stable identity for a catalog item — used to restore focus after navigation. */
internal fun itemKey(item: Any): String = when (item) {
    is com.bruno.tv.data.Vod -> "v:${item.streamId}"
    is com.bruno.tv.data.SeriesItem -> "s:${item.seriesId}"
    is com.bruno.tv.data.LiveChannel -> "l:${item.streamId}"
    is com.bruno.tv.data.Episode -> "e:${item.id}"
    is String -> item
    else -> ""
}

/** Reveal [chunkSize] items immediately, then append the next chunk in the
 *  background every [delayMs] until the whole list is shown. Keeps first paint
 *  fast on the Chromecast instead of composing hundreds of cards at once.
 *  [ensureCount] pre-reveals enough items to include a restored-focus target. */
@Composable
internal fun rememberProgressiveItems(
    items: List<Any>,
    chunkSize: Int = 15,
    delayMs: Long = 350,
    ensureCount: Int = 0,
): List<Any> {
    var shown by remember(items) {
        mutableIntStateOf(minOf(maxOf(chunkSize, ensureCount), items.size))
    }
    LaunchedEffect(items) {
        while (shown < items.size) {
            kotlinx.coroutines.delay(delayMs)
            shown = minOf(shown + chunkSize, items.size)
        }
    }
    return items.take(shown)
}

@Composable
internal fun ItemCard(
    item: Any,
    onClick: () -> Unit,
    onFocused: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    restoreFocus: Boolean = false,
    focusNonce: Int = 0,
) {
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    if (restoreFocus) {
        // Keyed on focusNonce: a bump (rail DPAD-right → panel) re-requests
        // focus even when the card was already composed.
        LaunchedEffect(focusNonce) { fr.requestFocus() }
    }
    val mod = if (restoreFocus) Modifier.focusRequester(fr) else Modifier
    // Top-right info chip: rating (genre isn't in the list payload — it's on the detail page).
    val infoBadge = when (item) {
        is com.bruno.tv.data.Vod ->
            item.rating.toFloatOrNull()?.takeIf { it > 0 }?.let { "★ %.1f".format(it * 2) }
        is com.bruno.tv.data.SeriesItem ->
            item.rating.toFloatOrNull()?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }
        else -> null
    }
    // Top-left green chip: TELUGU when the item's category is Telugu.
    val teluguBadge = when (item) {
        is com.bruno.tv.data.Vod ->
            com.bruno.tv.data.XtreamRepository.teluguBadge("vod", item.categoryId)
        is com.bruno.tv.data.SeriesItem ->
            com.bruno.tv.data.XtreamRepository.teluguBadge("series", item.categoryId)
        is com.bruno.tv.data.LiveChannel ->
            com.bruno.tv.data.XtreamRepository.teluguBadge("live", item.categoryId)
        else -> null
    }
    val teluguGreen = androidx.compose.ui.graphics.Color(0xFF2E9E4F)
    when (item) {
        is com.bruno.tv.data.Vod ->
            HisaCard(com.bruno.tv.data.TmdbRepository.cleanTitle(item.name), item.icon, badge = teluguBadge, badgeColor = teluguGreen, topBadge = infoBadge, modifier = mod, onClick = onClick, onLongClick = onLongClick, onFocused = onFocused)
        is com.bruno.tv.data.SeriesItem ->
            HisaCard(com.bruno.tv.data.TmdbRepository.cleanTitle(item.name), item.cover, badge = teluguBadge, badgeColor = teluguGreen, topBadge = infoBadge, modifier = mod, onClick = onClick, onLongClick = onLongClick, onFocused = onFocused)
        is com.bruno.tv.data.LiveChannel ->
            HisaCard(item.name, item.icon, badge = teluguBadge, badgeColor = teluguGreen, modifier = mod, wide = true, onClick = onClick, onLongClick = onLongClick, onFocused = onFocused)
        else -> HisaCard("", "", modifier = mod, onClick = onClick, onLongClick = onLongClick)
    }
}

/** LazyRow that progressively reveals [items] in chunks of [chunkSize].
 *  When [restoreKey] matches an item, that card regains focus (and the row
 *  scrolls it into view) — used when returning from a detail/player screen. */
@Composable
internal fun ProgressiveItemsRow(
    items: List<Any>,
    onClick: (Any) -> Unit = {},
    onFocused: (Any) -> Unit = {},
    onLongClick: (Any) -> Unit = {},
    restoreKey: String? = null,
    focusNonce: Int = 0,
    firstRow: Boolean = false,
) {
    val targetIdx = restoreKey?.let { k -> items.indexOfFirst { itemKey(it) == k } } ?: -1
    val shown = rememberProgressiveItems(
        items, ensureCount = if (targetIdx >= 0) targetIdx + 2 else 0,
    )
    LazyRow(
        contentPadding = PaddingValues(horizontal = 40.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().height(200.dp),
    ) {
        itemsIndexed(shown) { idx, item ->
            ItemCard(
                item,
                onClick = { onClick(item) },
                onFocused = { onFocused(item) },
                onLongClick = { onLongClick(item) },
                restoreFocus = itemKey(item) == restoreKey ||
                    (firstRow && focusNonce > 0 && idx == 0),
                focusNonce = focusNonce,
            )
        }
    }
}
