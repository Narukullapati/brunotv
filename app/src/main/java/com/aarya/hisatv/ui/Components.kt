package com.aarya.hisatv.ui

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
    is com.aarya.hisatv.data.Vod -> "v:${item.streamId}"
    is com.aarya.hisatv.data.SeriesItem -> "s:${item.seriesId}"
    is com.aarya.hisatv.data.LiveChannel -> "l:${item.streamId}"
    is com.aarya.hisatv.data.Episode -> "e:${item.id}"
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
    restoreFocus: Boolean = false,
) {
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    if (restoreFocus) {
        LaunchedEffect(Unit) { fr.requestFocus() }
    }
    val mod = if (restoreFocus) Modifier.focusRequester(fr) else Modifier
    // Top-right info chip: rating (genre isn't in the list payload — it's on the detail page).
    val infoBadge = when (item) {
        is com.aarya.hisatv.data.Vod ->
            item.rating.toFloatOrNull()?.takeIf { it > 0 }?.let { "★ %.1f".format(it * 2) }
        is com.aarya.hisatv.data.SeriesItem ->
            item.rating.toFloatOrNull()?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }
        else -> null
    }
    when (item) {
        is com.aarya.hisatv.data.Vod ->
            HisaCard(item.name, item.icon, topBadge = infoBadge, modifier = mod, onClick = onClick, onFocused = onFocused)
        is com.aarya.hisatv.data.SeriesItem ->
            HisaCard(item.name, item.cover, topBadge = infoBadge, modifier = mod, onClick = onClick, onFocused = onFocused)
        is com.aarya.hisatv.data.LiveChannel ->
            HisaCard(item.name, item.icon, modifier = mod, wide = true, onClick = onClick, onFocused = onFocused)
        else -> HisaCard("", "", modifier = mod, onClick = onClick)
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
    restoreKey: String? = null,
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
        itemsIndexed(shown) { _, item ->
            ItemCard(
                item,
                onClick = { onClick(item) },
                onFocused = { onFocused(item) },
                restoreFocus = itemKey(item) == restoreKey,
            )
        }
    }
}
