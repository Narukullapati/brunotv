package com.bruno.tv.data

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf

/**
 * Resume positions saved by the built-in player (we control ExoPlayer, so the
 * position is recorded directly — far more reliable than player intent extras).
 * Key format: "vod:<streamId>" / "ep:<episodeId>" / "live:<channelId>".
 */
object ResumeStore {
    private const val PREFS = "resume_positions"
    val positions = mutableStateMapOf<String, Long>()   // key -> position ms
    val durations = mutableStateMapOf<String, Long>()   // key -> duration ms
    val titles = mutableStateMapOf<String, String>()    // key -> display title
    val icons = mutableStateMapOf<String, String>()     // key -> poster url
    val urls = mutableStateMapOf<String, String>()      // key -> stream url
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.all.forEach { (key, v) ->
            when {
                key.endsWith(":name") -> (v as? String)?.let { titles[key.removeSuffix(":name")] = it }
                key.endsWith(":icon") -> (v as? String)?.let { icons[key.removeSuffix(":icon")] = it }
                key.endsWith(":url") -> (v as? String)?.let { urls[key.removeSuffix(":url")] = it }
                key.endsWith(":dur") -> (v as? Long)?.let { durations[key.removeSuffix(":dur")] = it }
                else -> (v as? Long)?.let { positions[key] = it }
            }
        }
    }

    /** Drop the in-memory cache and re-read prefs (after a NAS pull). */
    fun reload(context: Context) {
        loaded = false
        positions.clear(); durations.clear(); titles.clear(); icons.clear(); urls.clear()
        load(context)
    }

    fun save(
        context: Context, key: String, positionMs: Long, durationMs: Long,
        title: String = "", icon: String = "", url: String = "",
    ) {
        if (positionMs < 15_000L) return
        positions[key] = positionMs
        if (durationMs > 0) durations[key] = durationMs
        if (title.isNotBlank()) titles[key] = title
        if (icon.isNotBlank()) icons[key] = icon
        if (url.isNotBlank()) urls[key] = url
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(key, positionMs)
            .putLong("$key:dur", durationMs)
            .putString("$key:name", titles[key] ?: "")
            .putString("$key:icon", icons[key] ?: "")
            .putString("$key:url", urls[key] ?: "")
            .apply()
        ProfileSync.resumeChanged()
    }

    fun clear(context: Context, key: String) {
        positions.remove(key)
        durations.remove(key)
        titles.remove(key)
        icons.remove(key)
        urls.remove(key)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(key)
            .remove("$key:dur")
            .remove("$key:name")
            .remove("$key:icon")
            .remove("$key:url")
            .apply()
        ProfileSync.resumeChanged()
    }

    fun clearAll(context: Context) {
        positions.clear(); durations.clear(); titles.clear(); icons.clear(); urls.clear()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        ProfileSync.resumeChanged()
    }
}
