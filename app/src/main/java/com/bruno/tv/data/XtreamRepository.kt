package com.bruno.tv.data

import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import com.bruno.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class Vod(
    val streamId: Int,
    val name: String,
    val icon: String,
    val ext: String,
    val added: Long,
    val categoryId: String = "",
    val rating: String = "",
) {
    fun streamUrl(): String = XtreamRepository.streamUrl("movie", streamId, ext)
    fun resumeKey() = "vod:$streamId"
}

data class SeriesItem(
    val seriesId: Int,
    val name: String,
    val cover: String,
    val rating: String,
    val categoryId: String,
    val added: Long,
)

data class Episode(
    val id: Int,
    val episodeNum: Int,
    val season: Int,
    val title: String,
    val ext: String,
    val plot: String,
    val durationSecs: Int,
    val still: String,
) {
    fun streamUrl() = XtreamRepository.streamUrl("series", id, ext)
    fun resumeKey() = "ep:$id"
}

data class LiveChannel(
    val streamId: Int,
    val name: String,
    val icon: String,
    val categoryId: String,
) {
    fun streamUrl(): String = XtreamRepository.streamUrl("live", streamId, "m3u8")
}

data class VodDetail(
    val plot: String,
    val genre: String,
    val director: String,
    val cast: String,
    val durationSecs: Int,
    val releaseDate: String,
    val imdb: String,
    val backdrop: String,
)

data class Season(
    val number: Int,
    val name: String,
    val cover: String,
    val episodeCount: Int,
)

data class SeriesDetail(
    val plot: String,
    val genre: String,
    val cast: String,
    val director: String,
    val releaseDate: String,
    val backdrop: String,
    val episodes: List<Episode>,
    val seasons: List<Season>,
)

data class Row(val title: String, val items: List<Any>)

object XtreamRepository {
    private var vod: List<Vod>? = null
    private var series: List<SeriesItem>? = null
    private var live: List<LiveChannel>? = null
    private var vodCats: Map<String, String> = emptyMap()
    private var seriesCats: Map<String, String> = emptyMap()
    private var liveCats: Map<String, String> = emptyMap()
    private var catalogDir: java.io.File? = null
    private val vodMutex = kotlinx.coroutines.sync.Mutex()
    private val seriesMutex = kotlinx.coroutines.sync.Mutex()
    private val liveMutex = kotlinx.coroutines.sync.Mutex()
    // Ids added in the most recent fetch vs the previous snapshot (the "Recently Added" delta).
    private var recentVodIds: List<Int>? = null
    private var recentSeriesIds: List<Int>? = null
    /** (added, removed) counts from the most recent refresh, per kind. */
    private val lastDelta = mutableMapOf<String, Pair<Int, Int>>()
    var lastFetchedMs: Long = 0
        private set

    const val RECENT_ID = "recent"

    private var appCtx: android.content.Context? = null

    /** Must be called once (MainActivity, after ProfileStore.init). */
    fun init(context: android.content.Context) {
        if (appCtx == null) {
            appCtx = context.applicationContext
            applyProfileDirs(firstRun = true)
        }
    }

    // ---- per-profile scoping: account prefs + catalog cache dir ----

    private fun prefsName(base: String) = base + "_" + (ProfileStore.activeId.value ?: "default")

    private fun accountPrefs() = appCtx!!
        .getSharedPreferences(prefsName("bruno_account"), android.content.Context.MODE_PRIVATE)

    /** The first profile in the list ("Home") owns the built-in + legacy account. */
    fun isPrimaryProfile(): Boolean =
        ProfileStore.profiles.firstOrNull()?.id.let {
            it == null || it == ProfileStore.activeId.value
        }

    /** Points the catalog cache + account prefs at the active profile.
     *  Only the primary profile adopts the pre-profile (legacy) cache + account;
     *  every other profile starts blank so the user enters their own info. */
    private fun applyProfileDirs(firstRun: Boolean = false) {
        val ctx = appCtx ?: return
        val dir = java.io.File(ctx.filesDir, prefsName("catalog"))
        if (firstRun && isPrimaryProfile() && !dir.exists()) {
            java.io.File(ctx.filesDir, "catalog").takeIf { it.exists() }?.renameTo(dir)
        }
        dir.mkdirs()
        catalogDir = dir
        lastFetchedMs = runCatching {
            java.io.File(dir, "meta.txt").readText().trim().toLong()
        }.getOrDefault(0L)
        // One-time migration of the legacy single-account into the primary profile.
        val legacy = ctx.getSharedPreferences("bruno_account", android.content.Context.MODE_PRIVATE)
        val cur = accountPrefs()
        if (isPrimaryProfile() && cur.getString("server", "").isNullOrBlank() &&
            !legacy.getString("server", "").isNullOrBlank()
        ) {
            cur.edit()
                .putString("server", legacy.getString("server", ""))
                .putString("user", legacy.getString("user", ""))
                .putString("pass", legacy.getString("pass", ""))
                .apply()
        }
    }

    /** Called by ProfileStore.setActive — drops in-memory state so the new
     *  profile's own account + catalog cache take over. */
    fun onProfileChanged() {
        vod = null; series = null; live = null
        vodCats = emptyMap(); seriesCats = emptyMap(); liveCats = emptyMap()
        recentVodIds = null; recentSeriesIds = null
        lastDelta.clear()
        lastFetchedMs = 0
        applyProfileDirs()
    }

    // ---- Xtream account: prefs override; build defaults only on the primary profile ----

    private fun buildDefault(v: String) = if (isPrimaryProfile()) v else ""

    fun accountServer(): String =
        accountPrefs().getString("server", "").orEmpty().ifBlank { buildDefault(BuildConfig.IPTV_SERVER) }

    fun accountUser(): String =
        accountPrefs().getString("user", "").orEmpty().ifBlank { buildDefault(BuildConfig.IPTV_USER) }

    fun accountPass(): String =
        accountPrefs().getString("pass", "").orEmpty().ifBlank { buildDefault(BuildConfig.IPTV_PASS) }

    fun accountIsCustom(): Boolean =
        !accountPrefs().getString("server", "").isNullOrBlank()

    fun saveAccount(server: String, user: String, pass: String) {
        accountPrefs().edit()
            .putString("server", server.trim())
            .putString("user", user.trim())
            .putString("pass", pass.trim())
            .apply()
        clearCache()
    }

    fun resetAccount() {
        accountPrefs().edit().clear().apply()
        clearCache()
    }

    fun configured(): Boolean = accountServer().isNotBlank() && accountUser().isNotBlank()

    /** Profiles without an account can never see catalog data — hard guard. */
    private fun locked(): Boolean = !configured()

    private fun base() = "${accountServer().trimEnd('/')}/player_api.php" +
        "?username=${accountUser()}&password=${accountPass()}"

    fun streamUrl(kind: String, id: Int, ext: String): String =
        "${accountServer().trimEnd('/')}/$kind/" +
            "${accountUser()}/${accountPass()}/$id.$ext"

    /** Ensures the category id→name map for a kind is loaded.
     *  Disk-only unless [force] — no network sync without a Refresh click. */
    suspend fun ensureCategories(kind: String, force: Boolean = false) = withContext(Dispatchers.IO) {
        if (locked()) return@withContext
        when (kind) {
            "vod" -> if (force) {
                vodCats = readCategories("get_vod_categories").also { saveCatsDisk("vod", it) }
            } else if (vodCats.isEmpty()) {
                vodCats = loadCatsDisk("vod") ?: emptyMap()
            }
            "series" -> if (force) {
                seriesCats = readCategories("get_series_categories").also { saveCatsDisk("series", it) }
            } else if (seriesCats.isEmpty()) {
                seriesCats = loadCatsDisk("series") ?: emptyMap()
            }
            "live" -> if (force) {
                liveCats = readCategories("get_live_categories").also { saveCatsDisk("live", it) }
            } else if (liveCats.isEmpty()) {
                liveCats = loadCatsDisk("live") ?: emptyMap()
            }
        }
    }

    fun categoryName(kind: String, id: String): String = when (kind) {
        "vod" -> vodCats[id] ?: "Movies"
        "series" -> seriesCats[id] ?: "Series"
        else -> liveCats[id] ?: "Channels"
    }

    fun cachedVod() = if (locked()) null else vod
    fun cachedSeries() = if (locked()) null else series
    fun cachedLive() = if (locked()) null else live
    fun categoryMap(kind: String): Map<String, String> = if (locked()) emptyMap() else when (kind) {
        "vod" -> vodCats
        "series" -> seriesCats
        else -> liveCats
    }

    fun clearCache() {
        vod = null; series = null; live = null
        vodCats = emptyMap(); seriesCats = emptyMap(); liveCats = emptyMap()
        recentVodIds = null; recentSeriesIds = null
        catalogDir?.listFiles()?.forEach { it.delete() }
    }

    // ---------- disk cache (tab-delimited, read once per process) ----------

    private fun esc(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    private fun saveMeta() = runCatching {
        catalogDir?.let { java.io.File(it, "meta.txt").writeText(lastFetchedMs.toString()) }
    }

    private fun saveVodDisk(list: List<Vod>) = runCatching {
        val dir = catalogDir ?: return@runCatching
        java.io.File(dir, "vod.txt").bufferedWriter().use { w ->
            list.forEach { v ->
                w.write("${v.streamId}\t${esc(v.name)}\t${esc(v.icon)}\t${esc(v.ext)}\t${v.added}\t${v.categoryId}\t${esc(v.rating)}\n")
            }
        }
    }

    private fun loadVodDisk(): List<Vod>? {
        val f = java.io.File(catalogDir ?: return null, "vod.txt")
        if (!f.exists()) return null
        return runCatching {
            f.bufferedReader().useLines { lines ->
                lines.mapNotNull { l ->
                    val p = l.split('\t')
                    if (p.size < 7) null
                    else Vod(p[0].toIntOrNull() ?: return@mapNotNull null, p[1], p[2],
                        p[3], p[4].toLongOrNull() ?: 0L, p[5], p[6])
                }.toList().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    private fun saveSeriesDisk(list: List<SeriesItem>) = runCatching {
        val dir = catalogDir ?: return@runCatching
        java.io.File(dir, "series.txt").bufferedWriter().use { w ->
            list.forEach { s ->
                w.write("${s.seriesId}\t${esc(s.name)}\t${esc(s.cover)}\t${esc(s.rating)}\t${s.categoryId}\t${s.added}\n")
            }
        }
    }

    private fun loadSeriesDisk(): List<SeriesItem>? {
        val f = java.io.File(catalogDir ?: return null, "series.txt")
        if (!f.exists()) return null
        return runCatching {
            f.bufferedReader().useLines { lines ->
                lines.mapNotNull { l ->
                    val p = l.split('\t')
                    if (p.size < 6) null
                    else SeriesItem(p[0].toIntOrNull() ?: return@mapNotNull null,
                        p[1], p[2], p[3], p[4], p[5].toLongOrNull() ?: 0L)
                }.toList().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    private fun saveLiveDisk(list: List<LiveChannel>) = runCatching {
        val dir = catalogDir ?: return@runCatching
        java.io.File(dir, "live.txt").bufferedWriter().use { w ->
            list.forEach { c ->
                w.write("${c.streamId}\t${esc(c.name)}\t${esc(c.icon)}\t${c.categoryId}\n")
            }
        }
    }

    private fun loadLiveDisk(): List<LiveChannel>? {
        val f = java.io.File(catalogDir ?: return null, "live.txt")
        if (!f.exists()) return null
        return runCatching {
            f.bufferedReader().useLines { lines ->
                lines.mapNotNull { l ->
                    val p = l.split('\t')
                    if (p.size < 4) null
                    else LiveChannel(p[0].toIntOrNull() ?: return@mapNotNull null, p[1], p[2], p[3])
                }.toList().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    private fun saveCatsDisk(kind: String, map: Map<String, String>) = runCatching {
        val dir = catalogDir ?: return@runCatching
        java.io.File(dir, "cats_$kind.txt").bufferedWriter().use { w ->
            map.forEach { (id, name) -> w.write("$id\t${esc(name)}\n") }
        }
    }

    private fun loadCatsDisk(kind: String): Map<String, String>? {
        val f = java.io.File(catalogDir ?: return null, "cats_$kind.txt")
        if (!f.exists()) return null
        return runCatching {
            f.bufferedReader().useLines { lines ->
                lines.mapNotNull { l ->
                    val p = l.split('\t')
                    if (p.size < 2) null else p[0] to p[1]
                }.toMap().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    private fun saveRecentIds(kind: String, ids: List<Int>) = runCatching {
        val dir = catalogDir ?: return@runCatching
        java.io.File(dir, "recent_$kind.txt").bufferedWriter().use { w ->
            ids.forEach { w.write("$it\n") }
        }
    }

    private fun loadRecentIds(kind: String): List<Int>? {
        val f = java.io.File(catalogDir ?: return null, "recent_$kind.txt")
        if (!f.exists()) return null
        return runCatching {
            f.bufferedReader().useLines { it.mapNotNull { l -> l.trim().toIntOrNull() }.toList() }
        }.getOrNull()
    }

    /** Items present in the latest fetch but absent from the previous snapshot.
     *  Null delta (never fetched twice) falls back to newest-by-added. */
    suspend fun recentItems(kind: String): List<Any> = withContext(Dispatchers.IO) {
        if (locked()) return@withContext emptyList()
        when (kind) {
            "vod" -> {
                val all = loadVod()
                val ids = recentVodIds ?: loadRecentIds("vod")?.also { recentVodIds = it }
                if (ids == null) all.take(120)
                else {
                    val set = ids.toHashSet()
                    all.asSequence().filter { it.streamId in set }.take(120).toList()
                }
            }
            "series" -> {
                val all = loadSeries()
                val ids = recentSeriesIds ?: loadRecentIds("series")?.also { recentSeriesIds = it }
                if (ids == null) all.take(120)
                else {
                    val set = ids.toHashSet()
                    all.asSequence().filter { it.seriesId in set }.take(120).toList()
                }
            }
            else -> emptyList()
        }
    }

    /** (added, removed) counts from the most recent refresh; null if that kind
     *  has never been fetched. First sync counts everything as added. */
    fun refreshDelta(kind: String): Pair<Int, Int>? = lastDelta[kind]

    // ---------- generic helpers ----------

    private fun conn(url: String, readMs: Int = 60_000): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = readMs
        }

    private fun nextStr(r: JsonReader): String? =
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else r.nextString()

    private fun nextInt(r: JsonReader): Int? =
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null }
        else try { r.nextInt() } catch (e: Exception) { r.nextString().toIntOrNull() }

    private fun nextLong(r: JsonReader): Long =
        when (r.peek()) {
            JsonToken.NUMBER -> r.nextLong()
            JsonToken.NULL -> { r.nextNull(); 0L }
            else -> r.nextString().toLongOrNull() ?: 0L
        }

    private fun readCategories(action: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        runCatching {
            conn("${base()}&action=$action", 30_000).use { c ->
                JsonReader(InputStreamReader(c.inputStream)).use { r ->
                    r.beginArray()
                    while (r.hasNext()) {
                        var id = ""; var name = ""
                        r.beginObject()
                        while (r.hasNext()) when (r.nextName()) {
                            "category_id" -> id = nextStr(r) ?: ""
                            "category_name" -> name = nextStr(r) ?: ""
                            else -> r.skipValue()
                        }
                        r.endObject()
                        if (id.isNotBlank()) map[id] = name.ifBlank { "Category $id" }
                    }
                    r.endArray()
                }
            }
        }
        return map
    }

    private inline fun HttpURLConnection.use(block: (HttpURLConnection) -> Unit) {
        try { block(this) } finally { disconnect() }
    }

    // ---------- catalog fetches (streaming JSON) ----------

    suspend fun loadVod(
        force: Boolean = false,
        onPartial: (suspend (List<Vod>) -> Unit)? = null,
        onProgress: (suspend (String) -> Unit)? = null,
    ): List<Vod> = withContext(Dispatchers.IO) {
        if (locked()) return@withContext emptyList()
        if (force) vod = null
        vod?.let { return@withContext it }
        if (!force) {
            loadVodDisk()?.let {
                vod = it
                Log.i("HisaTV", "VOD from disk cache: ${it.size}")
                return@withContext it
            }
            return@withContext emptyList() // no cache → no auto-sync; Refresh is the only trigger
        }
        vodMutex.withLock {
            vod?.let { return@withLock it }
            onProgress?.invoke("Fetching movie catalog…")
            val out = mutableListOf<Vod>()
            conn("${base()}&action=get_vod_streams").use { c ->
                JsonReader(InputStreamReader(c.inputStream)).use { r ->
                    r.beginArray()
                    while (r.hasNext()) {
                        var id = 0; var name = ""; var icon = ""; var ext = "mp4"
                        var added = 0L; var cat = ""; var rating = ""
                        runCatching {
                            r.beginObject()
                            while (r.hasNext()) when (r.nextName()) {
                                "stream_id" -> id = nextInt(r) ?: 0
                                "name" -> name = nextStr(r) ?: ""
                                "stream_icon" -> icon = nextStr(r) ?: ""
                                "container_extension" -> ext = nextStr(r) ?: "mp4"
                                "category_id" -> cat = nextStr(r) ?: ""
                                "rating_5based" -> rating = nextStr(r) ?: ""
                                "added" -> added = nextLong(r)
                                else -> r.skipValue()
                            }
                            r.endObject()
                        }.onFailure { r.skipValue() }
                        if (id != 0 && name.isNotBlank()) out += Vod(id, name, icon, ext, added, cat, rating)
                        if (out.size % 2000 == 0) {
                            onProgress?.invoke("Parsing movies… ${out.size}")
                            onPartial?.invoke(out.sortedByDescending { it.added })
                        }
                    }
                    r.endArray()
                }
            }
            // Delta vs the previous snapshot — must be read before saveVodDisk overwrites it.
            val prevIds = loadVodDisk()?.mapTo(HashSet()) { it.streamId }
            vod = out.sortedByDescending { it.added }
            lastFetchedMs = System.currentTimeMillis()
            val newIds = vod!!.mapTo(HashSet()) { it.streamId }
            lastDelta["vod"] = if (prevIds == null) out.size to 0
                else newIds.count { it !in prevIds } to prevIds.count { it !in newIds }
            if (prevIds != null) {
                recentVodIds = vod!!.filter { it.streamId !in prevIds }.map { it.streamId }
                saveRecentIds("vod", recentVodIds!!)
                Log.i("HisaTV", "VOD delta: ${recentVodIds!!.size} new items")
            }
            saveVodDisk(vod!!)
            saveMeta()
            Log.i("HisaTV", "VOD loaded: ${out.size}")
            vod!!
        }
    }

    suspend fun loadSeries(force: Boolean = false): List<SeriesItem> = withContext(Dispatchers.IO) {
        if (locked()) return@withContext emptyList()
        if (force) series = null
        series?.let { return@withContext it }
        if (!force) {
            loadSeriesDisk()?.let {
                series = it
                Log.i("HisaTV", "Series from disk cache: ${it.size}")
                return@withContext it
            }
            return@withContext emptyList()
        }
        seriesMutex.withLock {
            series?.let { return@withLock it }
            val out = mutableListOf<SeriesItem>()
            runCatching {
                conn("${base()}&action=get_series").use { c ->
                    JsonReader(InputStreamReader(c.inputStream)).use { r ->
                        r.beginArray()
                        while (r.hasNext()) {
                            var id = 0; var name = ""; var cover = ""; var rating = ""; var cat = ""
                            var added = 0L
                            runCatching {
                                r.beginObject()
                                while (r.hasNext()) when (r.nextName()) {
                                    "series_id" -> id = nextInt(r) ?: 0
                                    "name" -> name = nextStr(r) ?: ""
                                    "cover" -> cover = nextStr(r) ?: ""
                                    "rating" -> rating = nextStr(r) ?: ""
                                    "category_id" -> cat = nextStr(r) ?: ""
                                    "last_modified" -> added = nextLong(r)
                                    else -> r.skipValue()
                                }
                                r.endObject()
                            }.onFailure { r.skipValue() }
                            if (id != 0 && name.isNotBlank()) out += SeriesItem(id, name, cover, rating, cat, added)
                        }
                        r.endArray()
                    }
                }
            }
            val prevIds = loadSeriesDisk()?.mapTo(HashSet()) { it.seriesId }
            series = out.sortedByDescending { it.added }
            val newIds = series!!.mapTo(HashSet()) { it.seriesId }
            lastDelta["series"] = if (prevIds == null) out.size to 0
                else newIds.count { it !in prevIds } to prevIds.count { it !in newIds }
            if (prevIds != null) {
                recentSeriesIds = series!!.filter { it.seriesId !in prevIds }.map { it.seriesId }
                saveRecentIds("series", recentSeriesIds!!)
                Log.i("HisaTV", "Series delta: ${recentSeriesIds!!.size} new items")
            }
            saveSeriesDisk(series!!)
            Log.i("HisaTV", "Series loaded: ${out.size}")
            series!!
        }
    }

    suspend fun loadLive(force: Boolean = false): List<LiveChannel> = withContext(Dispatchers.IO) {
        if (locked()) return@withContext emptyList()
        if (force) live = null
        live?.let { return@withContext it }
        if (!force) {
            loadLiveDisk()?.let {
                live = it
                Log.i("HisaTV", "Live from disk cache: ${it.size}")
                return@withContext it
            }
            return@withContext emptyList()
        }
        liveMutex.withLock {
            live?.let { return@withLock it }
            val out = mutableListOf<LiveChannel>()
            runCatching {
                conn("${base()}&action=get_live_streams").use { c ->
                    JsonReader(InputStreamReader(c.inputStream)).use { r ->
                        r.beginArray()
                        while (r.hasNext()) {
                            var id = 0; var name = ""; var icon = ""; var cat = ""
                            runCatching {
                                r.beginObject()
                                while (r.hasNext()) when (r.nextName()) {
                                    "stream_id" -> id = nextInt(r) ?: 0
                                    "name" -> name = nextStr(r) ?: ""
                                    "stream_icon" -> icon = nextStr(r) ?: ""
                                    "category_id" -> cat = nextStr(r) ?: ""
                                    else -> r.skipValue()
                                }
                                r.endObject()
                            }.onFailure { r.skipValue() }
                            if (id != 0 && name.isNotBlank()) out += LiveChannel(id, name, icon, cat)
                        }
                        r.endArray()
                    }
                }
            }
            val prevIds = loadLiveDisk()?.mapTo(HashSet()) { it.streamId }
            live = out
            val newIds = live!!.mapTo(HashSet()) { it.streamId }
            lastDelta["live"] = if (prevIds == null) out.size to 0
                else newIds.count { it !in prevIds } to prevIds.count { it !in newIds }
            saveLiveDisk(live!!)
            Log.i("HisaTV", "Live loaded: ${out.size}")
            live!!
        }
    }

    // ---------- details ----------

    suspend fun vodInfo(vodId: Int): VodDetail? = withContext(Dispatchers.IO) {
        if (locked()) return@withContext null
        runCatching {
            var d = VodDetail("", "", "", "", 0, "", "", "")
            conn("${base()}&action=get_vod_info&vod_id=$vodId", 15_000).use { c ->
                JsonReader(InputStreamReader(c.inputStream)).use { r ->
                    r.beginObject()
                    while (r.hasNext()) {
                        if (r.nextName() == "info" || r.nextName() == "movie_data") {
                            r.beginObject()
                            while (r.hasNext()) {
                                when (r.nextName()) {
                                    "plot" -> d = d.copy(plot = nextStr(r) ?: "")
                                    "description" -> if (d.plot.isBlank()) d = d.copy(plot = nextStr(r) ?: "") else r.skipValue()
                                    "genre" -> d = d.copy(genre = nextStr(r) ?: "")
                                    "director" -> d = d.copy(director = nextStr(r) ?: "")
                                    "cast" -> d = d.copy(cast = nextStr(r) ?: "")
                                    "duration_secs" -> d = d.copy(durationSecs = nextInt(r) ?: 0)
                                    "releasedate" -> d = d.copy(releaseDate = nextStr(r) ?: "")
                                    "imdb_id" -> d = d.copy(imdb = nextStr(r) ?: "")
                                    "backdrop_path" -> {
                                        if (r.peek() == JsonToken.BEGIN_ARRAY) {
                                            r.beginArray()
                                            if (r.hasNext() && d.backdrop.isBlank()) d = d.copy(backdrop = nextStr(r) ?: "")
                                            while (r.hasNext()) r.skipValue()
                                            r.endArray()
                                        } else r.skipValue()
                                    }
                                    else -> r.skipValue()
                                }
                            }
                            r.endObject()
                        } else r.skipValue()
                    }
                    r.endObject()
                }
            }
            d
        }.getOrNull()
    }

    suspend fun seriesInfo(seriesId: Int): SeriesDetail? = withContext(Dispatchers.IO) {
        if (locked()) return@withContext null
        runCatching {
            var plot = ""; var genre = ""; var cast = ""; var director = ""
            var release = ""; var backdrop = ""
            val eps = mutableListOf<Episode>()
            val seasons = mutableListOf<Season>()
            conn("${base()}&action=get_series_info&series_id=$seriesId", 15_000).use { c ->
                JsonReader(InputStreamReader(c.inputStream)).use { r ->
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "info" -> {
                                r.beginObject()
                                while (r.hasNext()) when (r.nextName()) {
                                    "plot" -> plot = nextStr(r) ?: ""
                                    "genre" -> genre = nextStr(r) ?: ""
                                    "cast" -> cast = nextStr(r) ?: ""
                                    "director" -> director = nextStr(r) ?: ""
                                    "releaseDate" -> release = nextStr(r) ?: ""
                                    "backdrop_path" -> {
                                        if (r.peek() == JsonToken.BEGIN_ARRAY) {
                                            r.beginArray()
                                            if (r.hasNext()) backdrop = nextStr(r) ?: ""
                                            while (r.hasNext()) r.skipValue()
                                            r.endArray()
                                        } else r.skipValue()
                                    }
                                    else -> r.skipValue()
                                }
                                r.endObject()
                            }
                            "seasons" -> {
                                r.beginArray()
                                while (r.hasNext()) {
                                    var num = 0; var sname = ""; var cover = ""; var count = 0
                                    runCatching {
                                        r.beginObject()
                                        while (r.hasNext()) when (r.nextName()) {
                                            "season_number" -> num = nextInt(r) ?: 0
                                            "name" -> sname = nextStr(r) ?: ""
                                            "cover_big" -> nextStr(r)?.let { if (it.isNotBlank()) cover = it }
                                            "cover" -> nextStr(r)?.let { if (cover.isBlank() && it.isNotBlank()) cover = it }
                                            "episode_count" -> count = nextInt(r) ?: 0
                                            else -> r.skipValue()
                                        }
                                        r.endObject()
                                    }.onFailure { r.skipValue() }
                                    if (num > 0) seasons += Season(num, sname, cover, count)
                                }
                                r.endArray()
                            }
                            "episodes" -> {
                                // {"1": [ {...}, ... ], "2": [...]}
                                r.beginObject()
                                while (r.hasNext()) {
                                    val seasonNum = r.nextName().toIntOrNull() ?: 0
                                    r.beginArray()
                                    while (r.hasNext()) {
                                        var id = 0; var num = 0; var title = ""
                                        var ext = "mp4"; var eplot = ""; var dur = 0; var still = ""
                                        runCatching {
                                            r.beginObject()
                                            while (r.hasNext()) when (r.nextName()) {
                                                "id" -> id = nextInt(r) ?: 0
                                                "episode_num" -> num = nextInt(r) ?: 0
                                                "title" -> title = nextStr(r) ?: ""
                                                "container_extension" -> ext = nextStr(r) ?: "mp4"
                                                "info" -> {
                                                    r.beginObject()
                                                    while (r.hasNext()) when (r.nextName()) {
                                                        "plot" -> eplot = nextStr(r) ?: ""
                                                        "duration_secs" -> dur = nextInt(r) ?: 0
                                                        "movie_image" -> still = nextStr(r) ?: ""
                                                        else -> r.skipValue()
                                                    }
                                                    r.endObject()
                                                }
                                                else -> r.skipValue()
                                            }
                                            r.endObject()
                                        }.onFailure { r.skipValue() }
                                        if (id != 0) eps += Episode(id, num, seasonNum, title, ext, eplot, dur, still)
                                    }
                                    r.endArray()
                                }
                                r.endObject()
                            }
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                }
            }
            SeriesDetail(plot, genre, cast, director, release, backdrop,
                eps.sortedWith(compareBy({ it.season }, { it.episodeNum })),
                seasons.sortedBy { it.number })
        }.getOrNull()
    }

    // ---------- row building for the home screen ----------

    private val wantedVodSections = listOf(
        "TELUGU | 2026" to { n: String ->
            n.contains("TELUGU") && n.contains("2026") && !n.contains("CAM") && !n.contains("4K") },
        "TELUGU | 2026 CAM" to { n: String -> n.contains("TELUGU") && n.contains("2026") && n.contains("CAM") },
        "ENGLISH | FHD 2026" to { n: String -> n.contains("ENGLISH") && n.contains("2026") && !n.contains("CAM") },
    )

    private fun norm(s: String) = s.uppercase().replace(Regex("\\s+"), " ").trim()

    suspend fun homeRows(
        force: Boolean = false,
        onPartial: (suspend (List<Row>) -> Unit)? = null,
        onProgress: (suspend (String) -> Unit)? = null,
    ): List<Row> = withContext(Dispatchers.IO) {
        if (locked()) return@withContext emptyList()
        if (force) {
            clearCache()
            // One Refresh click syncs everything: all category maps + all catalogs.
            onProgress?.invoke("Fetching categories…")
            vodCats = readCategories("get_vod_categories").also { saveCatsDisk("vod", it) }
            seriesCats = readCategories("get_series_categories").also { saveCatsDisk("series", it) }
            liveCats = readCategories("get_live_categories").also { saveCatsDisk("live", it) }
            runCatching { loadSeries(force = true) }
            runCatching { loadLive(force = true) }
            lastFetchedMs = System.currentTimeMillis()
            saveMeta()
        }
        if (vodCats.isEmpty()) vodCats = loadCatsDisk("vod") ?: emptyMap()
        val all = loadVod(
            force,
            onPartial = { partial -> onPartial?.invoke(buildRows(partial)) },
            onProgress = onProgress,
        )
        buildRows(all)
    }

    private fun buildRows(movies: List<Vod>): List<Row> {
        val rows = mutableListOf(Row("New movies", movies.take(150)))
        val byCat = movies.groupBy { it.categoryId }
        wantedVodSections.forEach { (wanted, fallback) ->
            val wantedNorm = norm(wanted)
            vodCats.entries
                .filter { norm(it.value) == wantedNorm || fallback(it.value.uppercase()) }
                .sortedByDescending { norm(it.value) == wantedNorm }
                .firstNotNullOfOrNull { e ->
                    byCat[e.key]?.takeIf { it.isNotEmpty() }?.let { e.value.trim() to it }
                }
                ?.let { (name, ms) -> rows += Row(name, ms.take(60)) }
        }
        return rows
    }

    /** Search across all three catalogs; safe after they're loaded. */
    fun search(query: String): List<Any> {
        if (locked()) return emptyList()
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        val out = mutableListOf<Any>()
        vod?.filter { it.name.lowercase().contains(q) }?.take(40)?.let { out.addAll(it) }
        series?.filter { it.name.lowercase().contains(q) }?.take(20)?.let { out.addAll(it) }
        live?.filter { it.name.lowercase().contains(q) }?.take(20)?.let { out.addAll(it) }
        return out
    }
}
