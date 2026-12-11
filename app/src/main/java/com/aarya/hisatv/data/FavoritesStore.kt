package com.aarya.hisatv.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * User-picked favorite movies/series, persisted in SharedPreferences as
 * tab-delimited rows so a favorite card survives app restarts and can be
 * reopened on the detail screen without another catalog lookup.
 */
object FavoritesStore {
    private const val PREFS = "favorites"

    var vods by mutableStateOf<List<Vod>>(emptyList())
        private set
    var series by mutableStateOf<List<SeriesItem>>(emptyList())
        private set
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        vods = p.getStringSet("vods", emptySet()).orEmpty().mapNotNull(::parseVod)
        series = p.getStringSet("series", emptySet()).orEmpty().mapNotNull(::parseSeries)
    }

    fun items(): List<Any> = vods + series

    fun isFav(item: Any): Boolean = when (item) {
        is Vod -> vods.any { it.streamId == item.streamId }
        is SeriesItem -> series.any { it.seriesId == item.seriesId }
        else -> false
    }

    fun toggle(context: Context, item: Any) {
        when (item) {
            is Vod -> {
                vods = if (isFav(item)) {
                    vods.filterNot { it.streamId == item.streamId }
                } else {
                    vods + item
                }
            }
            is SeriesItem -> {
                series = if (isFav(item)) {
                    series.filterNot { it.seriesId == item.seriesId }
                } else {
                    series + item
                }
            }
            else -> return
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet("vods", vods.map(::serVod).toSet())
            .putStringSet("series", series.map(::serSeries).toSet())
            .apply()
    }

    private fun clean(s: String) = s.replace("\t", " ").replace("\n", " ")

    private fun serVod(v: Vod) = listOf(
        v.streamId, clean(v.name), clean(v.icon), clean(v.ext),
        v.added, clean(v.categoryId), clean(v.rating),
    ).joinToString("\t")

    private fun parseVod(line: String): Vod? = runCatching {
        val f = line.split("\t")
        Vod(f[0].toInt(), f[1], f[2], f[3], f[4].toLong(), f[5], f[6])
    }.getOrNull()

    private fun serSeries(s: SeriesItem) = listOf(
        s.seriesId, clean(s.name), clean(s.cover),
        clean(s.rating), clean(s.categoryId), s.added,
    ).joinToString("\t")

    private fun parseSeries(line: String): SeriesItem? = runCatching {
        val f = line.split("\t")
        SeriesItem(f[0].toInt(), f[1], f[2], f[3], f[4], f[5].toLong())
    }.getOrNull()
}
