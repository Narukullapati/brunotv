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
    /** Direct stream URL — set for M3U-sourced items; empty for Xtream API. */
    val directUrl: String = "",
) {
    fun streamUrl(): String =
        directUrl.ifBlank { XtreamRepository.streamUrl("movie", streamId, ext) }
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
    val releaseDate: String = "",
    /** Direct stream URL — set for M3U-sourced items; empty for Xtream API. */
    val directUrl: String = "",
) {
    fun streamUrl() =
        directUrl.ifBlank { XtreamRepository.streamUrl("series", id, ext) }
    fun resumeKey() = "ep:$id"
}

data class LiveChannel(
    val streamId: Int,
    val name: String,
    val icon: String,
    val categoryId: String,
    /** Direct stream URL — set for M3U-sourced items; empty for Xtream API. */
    val directUrl: String = "",
) {
    fun streamUrl(): String =
        directUrl.ifBlank { XtreamRepository.streamUrl("live", streamId, "m3u8") }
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
    /** Everything else the panel reports — label→value pairs for the info grid. */
    val facts: List<Pair<String, String>> = emptyList(),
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
    /** Everything else the panel reports — label→value pairs for the info grid. */
    val facts: List<Pair<String, String>> = emptyList(),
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
    /** M3U mode: parsed playlist state — playlist URL already expanded, and
     *  seriesId → episodes built from grouped playlist entries. */
    private var m3uParsedFor: String? = null
    private var m3uEpisodes: Map<Int, List<Episode>> = emptyMap()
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
        m3uParsedFor = null
        m3uEpisodes = emptyMap()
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

    /** M3U playlist URL — explicit `m3u` pref, or an Xtream get.php URL pasted
     *  into the Server field (auto-detected). */
    fun accountM3u(): String =
        accountPrefs().getString("m3u", "").orEmpty().ifBlank {
            accountServer().takeIf { it.contains("get.php", ignoreCase = true) }.orEmpty()
        }

    /** Playlist-driven account — catalog comes from an M3U file, not the API. */
    fun m3uMode(): Boolean = accountM3u().isNotBlank()

    fun accountIsCustom(): Boolean =
        !accountPrefs().getString("server", "").isNullOrBlank() ||
            !accountPrefs().getString("m3u", "").isNullOrBlank()

    fun saveAccount(server: String, user: String, pass: String, m3u: String = "") {
        accountPrefs().edit()
            .putString("server", server.trim())
            .putString("user", user.trim())
            .putString("pass", pass.trim())
            .putString("m3u", m3u.trim())
            .apply()
        clearCache()
        ProfileSync.prefsChanged("bruno_account_${ProfileStore.activeId.value}")
    }

    fun resetAccount() {
        accountPrefs().edit().clear().apply()
        clearCache()
        ProfileSync.prefsChanged("bruno_account_${ProfileStore.activeId.value}")
    }

    fun configured(): Boolean =
        m3uMode() || (accountServer().isNotBlank() && accountUser().isNotBlank())

    // ---------- per-profile category filter (e.g. "EN,IN") ----------

    /** Comma-separated allowed language/country prefixes for this profile's
     *  categories. Empty = show everything. */
    fun catAllow(): String = accountPrefs().getString("catAllow", "").orEmpty()

    fun saveCatAllow(v: String) {
        accountPrefs().edit().putString("catAllow", v.trim().uppercase()).apply()
        clearCache()
        ProfileSync.prefsChanged("bruno_account_${ProfileStore.activeId.value}")
    }

    private fun catAllowSet(): Set<String> =
        catAllow().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private val CAT_CODE_RE = Regex("^[A-Z]{2,3}$")
    /** First tokens that look like codes but aren't countries/languages. */
    private val NON_COUNTRY = setOf(
        "HD", "FHD", "UHD", "SD", "CAM", "TV", "PPV", "VIP", "XXX", "VOD",
        "HEVC", "H264", "H265", "4K", "8K", "DOC", "NEW", "TOP", "ALL", "INT",
        "WORLD", "GLOBAL", "MULTI", "LIVE", "EPG", "RAW", "WEB", "HDR", "SDR",
        "HDR", "WEB", "DUB", "SUB", "VIP", "NEW", "SKY",
    )
    /** Full words → ISO-ish code, so "ITALY - X" and "IT | X" both read as IT. */
    private val LANG_WORDS = mapOf(
        "ENGLISH" to "EN", "ENG" to "EN",
        "INDIA" to "IN", "INDIAN" to "IN", "IND" to "IN", "HINDI" to "IN",
        "TELUGU" to "IN", "TAMIL" to "IN", "KANNADA" to "IN", "MALAYALAM" to "IN",
        "PUNJABI" to "IN", "MARATHI" to "IN", "BENGALI" to "IN", "GUJARATI" to "IN",
        "URDU" to "IN", "ODIA" to "IN", "ASSAMESE" to "IN", "PUNJAB" to "IN",
        "ITALY" to "IT", "ITALIAN" to "IT", "ITALIA" to "IT",
        "FRANCE" to "FR", "FRENCH" to "FR", "GERMANY" to "DE", "GERMAN" to "DE",
        "SPAIN" to "ES", "SPANISH" to "ES", "ESPANA" to "ES",
        "PORTUGAL" to "PT", "PORTUGUESE" to "PT",
        "NETHERLANDS" to "NL", "DUTCH" to "NL",
        "ARABIC" to "AR", "ARAB" to "AR", "ARABIA" to "AR",
        "TURKISH" to "TR", "TURKEY" to "TR", "RUSSIA" to "RU", "RUSSIAN" to "RU",
        "POLAND" to "PL", "POLISH" to "PL", "ALBANIA" to "AL", "ALBANIAN" to "AL",
        "GREECE" to "GR", "GREEK" to "GR", "ROMANIA" to "RO", "ROMANIAN" to "RO",
        "BRAZIL" to "BR", "BRAZILIAN" to "BR",
        "MEXICO" to "MX", "LATINO" to "MX", "LATIN" to "MX",
        "USA" to "US", "AMERICA" to "US", "AMERICAN" to "US",
        "UK" to "UK", "BRITISH" to "UK", "CANADA" to "CA", "AUSTRALIA" to "AU",
        "PAKISTAN" to "PK", "PAKISTANI" to "PK", "AFGHAN" to "AF",
        "IRAN" to "IR", "PERSIAN" to "IR", "KURDISH" to "KU", "KURD" to "KU",
        "CHINA" to "CN", "CHINESE" to "CN", "JAPAN" to "JP", "JAPANESE" to "JP",
        "KOREA" to "KR", "KOREAN" to "KR", "THAI" to "TH", "VIETNAM" to "VN",
        "PHILIPPINES" to "PH", "FILIPINO" to "PH", "INDONESIA" to "ID",
        "MALAYSIA" to "MY", "SWEDEN" to "SE", "SWEDISH" to "SE",
        "NORWAY" to "NO", "NORWEGIAN" to "NO", "DENMARK" to "DK", "DANISH" to "DK",
        "FINLAND" to "FI", "FINNISH" to "FI", "UKRAINE" to "UA",
        "SERBIA" to "RS", "CROATIA" to "HR", "BOSNIA" to "BA",
        "BULGARIA" to "BG", "HUNGARY" to "HU", "CZECH" to "CZ", "SLOVAK" to "SK",
        "BANGLA" to "BD", "BANGLADESH" to "BD", "SRILANKA" to "LK",
        "AFRICA" to "ZA", "SOMALI" to "SO", "EXYU" to "YU",
    )

    /** The category's leading language/country code, or null when the name has
     *  no such prefix ("NETFLIX", "AMAZON PRIME", "Trending"…). */
    private fun catCode(name: String): String? {
        val head = name.trim().uppercase()
            .trimStart('|', '[', '(', ' ')
            .substringBefore('|').substringBefore(':').substringBefore('-')
            .substringBefore(']').substringBefore(')')
            .trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        if (head.isEmpty()) return null
        LANG_WORDS[head]?.let { return it }
        if (head in NON_COUNTRY) return null
        return if (head.matches(CAT_CODE_RE)) head else null
    }

    private fun catAllowed(name: String?): Boolean {
        val allow = catAllowSet()
        if (allow.isEmpty() || name.isNullOrBlank()) return true
        val code = catCode(name) ?: return true  // no prefix → regular category
        return code in allow
    }

    /** Drops disallowed categories + their items from the in-memory catalog. */
    private fun applyCatFilter() {
        if (catAllowSet().isEmpty()) return
        // Filter cat maps first, then keep items whose category survived —
        // a name lookup would miss (→ kept) once the map is already filtered.
        vodCats = vodCats.filterValues { catAllowed(it) }
        seriesCats = seriesCats.filterValues { catAllowed(it) }
        liveCats = liveCats.filterValues { catAllowed(it) }
        fun keep(catId: String, cats: Map<String, String>) =
            catId.isBlank() || catId in cats
        vod?.let { l -> vod = l.filter { keep(it.categoryId, vodCats) } }
        series?.let { l -> series = l.filter { keep(it.categoryId, seriesCats) } }
        live?.let { l -> live = l.filter { keep(it.categoryId, liveCats) } }
    }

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
        if (m3uMode()) {
            m3uCatalog(force)
            return@withContext
        }
        when (kind) {
            "vod" -> if (force) {
                vodCats = readCategories("get_vod_categories").also { saveCatsDisk("vod", it) }
            } else if (vodCats.isEmpty()) {
                vodCats = catsOrFetch("vod")
            }
            "series" -> if (force) {
                seriesCats = readCategories("get_series_categories").also { saveCatsDisk("series", it) }
            } else if (seriesCats.isEmpty()) {
                seriesCats = catsOrFetch("series")
            }
            "live" -> if (force) {
                liveCats = readCategories("get_live_categories").also { saveCatsDisk("live", it) }
            } else if (liveCats.isEmpty()) {
                liveCats = catsOrFetch("live")
            }
        }
        applyCatFilter()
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

    /** "TELUGU" when the item's category name contains it — shown as the
     *  top-left card badge so Telugu titles are easy to spot. */
    fun teluguBadge(kind: String, categoryId: String): String? {
        val name = categoryMap(kind)[categoryId] ?: return null
        return if (name.uppercase().contains("TELUGU")) "TELUGU" else null
    }

    fun clearCache() {
        vod = null; series = null; live = null
        vodCats = emptyMap(); seriesCats = emptyMap(); liveCats = emptyMap()
        recentVodIds = null; recentSeriesIds = null
        lastDelta.clear()
        // Zero the "synced" marker so the next load triggers the first-run
        // auto-sync against the NEW account's server — otherwise the catalog
        // stays empty until a manual Refresh.
        lastFetchedMs = 0
        m3uParsedFor = null
        m3uEpisodes = emptyMap()
        catalogDir?.listFiles()?.forEach { it.delete() }
    }

    // ---------- disk cache (tab-delimited, read once per process) ----------

    private fun esc(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    private fun saveMeta() = runCatching {
        catalogDir?.let { java.io.File(it, "meta.txt").writeText(lastFetchedMs.toString()) }
    }

    /** Per-kind "first sync ran" marker — vod/series/live sync on their own
     *  schedules, so the shared lastFetchedMs stamp would starve later kinds. */
    private fun kindFetchedMs(kind: String): Long {
        val d = catalogDir ?: return 0L
        return runCatching {
            java.io.File(d, "meta_$kind.txt").readText().trim().toLong()
        }.getOrDefault(0L)
    }

    private fun saveKindFetched(kind: String) {
        val d = catalogDir ?: return
        runCatching {
            java.io.File(d, "meta_$kind.txt")
                .writeText(System.currentTimeMillis().toString())
        }
    }

    private fun saveVodDisk(list: List<Vod>) = runCatching {
        val dir = catalogDir ?: return@runCatching
        java.io.File(dir, "vod.txt").bufferedWriter().use { w ->
            list.forEach { v ->
                w.write("${v.streamId}\t${esc(v.name)}\t${esc(v.icon)}\t${esc(v.ext)}\t${v.added}\t${v.categoryId}\t${esc(v.rating)}\t${esc(v.directUrl)}\n")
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
                        p[3], p[4].toLongOrNull() ?: 0L, p[5], p[6],
                        p.getOrElse(7) { "" })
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
                w.write("${c.streamId}\t${esc(c.name)}\t${esc(c.icon)}\t${c.categoryId}\t${esc(c.directUrl)}\n")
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
                    else LiveChannel(p[0].toIntOrNull() ?: return@mapNotNull null, p[1], p[2], p[3],
                        p.getOrElse(4) { "" })
                }.toList().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    /** Disk cache first; on a fresh install (no cache file) fetch once — a
     *  small request, so categories self-seed without a manual refresh. */
    private fun catsOrFetch(kind: String): Map<String, String> =
        loadCatsDisk(kind) ?: readCategories("get_${kind}_categories")
            .also { if (it.isNotEmpty()) saveCatsDisk(kind, it) }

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
     *  can't tell what's new (e.g. live channels on a first sync). */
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

    // ---------- M3U playlist mode ----------

    private data class M3uEntry(val name: String, val logo: String, val group: String, val url: String)
    private data class M3uEp(val url: String, val logo: String, val season: Int, val num: Int, val title: String)

    private val M3U_ATTR = Regex("([a-zA-Z0-9_-]+)=\"([^\"]*)\"")
    private val SEASON_EP = Regex("[sS](\\d{1,2})[eExX](\\d{1,3})")
    private val VOD_GROUP = Regex("movie|vod|film|cinema", RegexOption.IGNORE_CASE)
    private val SERIES_GROUP = Regex("series|show|episode", RegexOption.IGNORE_CASE)

    private fun parseM3u(lines: Sequence<String>): List<M3uEntry> {
        val out = ArrayList<M3uEntry>(4096)
        var name = ""; var logo = ""; var group = ""
        lines.forEach { raw ->
            val l = raw.trim()
            when {
                l.startsWith("#EXTINF", ignoreCase = true) -> {
                    val comma = l.lastIndexOf(',')
                    name = if (comma >= 0) l.substring(comma + 1).trim() else ""
                    logo = ""; group = ""
                    M3U_ATTR.findAll(if (comma >= 0) l.substring(0, comma) else l).forEach { m ->
                        when (m.groupValues[1].lowercase()) {
                            "tvg-logo" -> logo = m.groupValues[2]
                            "group-title" -> group = m.groupValues[2]
                        }
                    }
                }
                l.isNotEmpty() && !l.startsWith("#") -> {
                    if (name.isNotBlank() && (l.startsWith("http") || l.startsWith("rtmp"))) {
                        out += M3uEntry(name, logo, group, l)
                    }
                    name = ""; logo = ""; group = ""
                }
            }
        }
        return out
    }

    /** Fetches (or reads the cached) playlist and expands it into vod/series/
     *  live + category maps. Series episodes group by name minus the SxxExx
     *  marker. Ids are URL/name hashes so resume keys survive re-parses. */
    private suspend fun m3uCatalog(
        force: Boolean,
        onProgress: (suspend (String) -> Unit)? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val url = accountM3u()
        if (url.isBlank()) return@withContext false
        if (!force && m3uParsedFor == url && vod != null) return@withContext true
        val file = java.io.File(catalogDir ?: return@withContext false, "playlist.m3u")
        val haveDisk = !force && file.exists() && file.length() > 0
        if (!haveDisk) {
            // Stream straight to disk — playlists can be tens of MB; loading
            // them as a String OOMs on TV-sized heaps.
            onProgress?.invoke("Downloading playlist…")
            val c = conn(url, 180_000)
            val tmp = java.io.File(file.parentFile, "playlist.tmp")
            try {
                c.inputStream.use { inp ->
                    tmp.outputStream().buffered().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var n: Int
                        var total = 0L
                        while (inp.read(buf).also { n = it } >= 0) {
                            out.write(buf, 0, n)
                            total += n
                            if (total and 0x3FFFFFL == 0L) {
                                onProgress?.invoke("Downloading playlist… ${total / 1_048_576} MB")
                            }
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
            file.delete()
            tmp.renameTo(file)
        }
        onProgress?.invoke("Parsing playlist…")
        val entries = withContext(Dispatchers.Default) {
            file.bufferedReader().useLines { parseM3u(it) }
        }

        val vods = ArrayList<Vod>()
        val lives = ArrayList<LiveChannel>()
        val epsBySeries = LinkedHashMap<String, MutableList<M3uEp>>()
        val seriesGroup = HashMap<String, String>()
        val vCats = LinkedHashMap<String, String>()
        val lCats = LinkedHashMap<String, String>()
        val sCats = LinkedHashMap<String, String>()

        entries.forEach { e ->
            val path = runCatching { java.net.URI(e.url).path.orEmpty() }
                .getOrDefault(e.url)
            val g = e.group
            when {
                path.contains("/movie/") || VOD_GROUP.containsMatchIn(g) -> {
                    val cat = g.ifBlank { "Movies" }
                    if (catAllowed(g)) {
                        vCats[cat] = cat
                        vods += Vod(
                            e.url.hashCode(), e.name, e.logo,
                            path.substringAfterLast('.', "mp4"), 0L, cat, "", e.url,
                        )
                    }
                }
                path.contains("/series/") || SERIES_GROUP.containsMatchIn(g) ||
                    SEASON_EP.containsMatchIn(e.name) -> {
                    if (!catAllowed(g)) return@forEach
                    val m = SEASON_EP.find(e.name)
                    val sName = m?.let { e.name.substring(0, it.range.first) }
                        ?.trimEnd(' ', '-', '_', '.', '|', ':')
                        ?.ifBlank { null } ?: e.name
                    val cat = g.ifBlank { "Series" }
                    sCats[cat] = cat
                    seriesGroup[sName] = cat
                    epsBySeries.getOrPut(sName) { mutableListOf() } += M3uEp(
                        e.url, e.logo,
                        m?.groupValues?.get(1)?.toIntOrNull() ?: 1,
                        m?.groupValues?.get(2)?.toIntOrNull() ?: 1,
                        e.name,
                    )
                }
                else -> {
                    if (!catAllowed(g)) return@forEach
                    val cat = g.ifBlank { "Channels" }
                    lCats[cat] = cat
                    lives += LiveChannel(e.url.hashCode(), e.name, e.logo, cat, e.url)
                }
            }
        }

        val epMap = HashMap<Int, List<Episode>>()
        val seriesList = ArrayList<SeriesItem>()
        epsBySeries.forEach { (sName, eps) ->
            val sid = sName.hashCode()
            seriesList += SeriesItem(
                sid, sName, eps.first().logo, "", seriesGroup[sName] ?: "Series", 0L,
            )
            epMap[sid] = eps.sortedWith(compareBy({ it.season }, { it.num }))
                .mapIndexed { i, ep ->
                    Episode(
                        (sName + ep.url).hashCode(), ep.num, ep.season,
                        ep.title, ep.url.substringAfterLast('.', "mp4"),
                        "", 0, ep.logo, ep.url,
                    )
                }
        }

        vod = vods.sortedBy { it.name }
        series = seriesList.sortedBy { it.name }
        live = lives.sortedBy { it.name }
        vodCats = vCats; seriesCats = sCats; liveCats = lCats
        m3uEpisodes = epMap
        m3uParsedFor = url
        applyCatFilter()
        lastFetchedMs = System.currentTimeMillis()
        saveMeta()
        saveKindFetched("vod"); saveKindFetched("series"); saveKindFetched("live")
        Log.i("HisaTV", "M3U parsed: ${vods.size} vod, ${seriesList.size} series, ${lives.size} live")
        true
    }

    // ---------- catalog fetches (streaming JSON) ----------

    suspend fun loadVod(
        force: Boolean = false,
        onPartial: (suspend (List<Vod>) -> Unit)? = null,
        onProgress: (suspend (String) -> Unit)? = null,
    ): List<Vod> = withContext(Dispatchers.IO) {
        loadVodImpl(force, onPartial, onProgress)
        applyCatFilter()
        vod ?: emptyList()
    }

    private suspend fun loadVodImpl(
        force: Boolean,
        onPartial: (suspend (List<Vod>) -> Unit)?,
        onProgress: (suspend (String) -> Unit)?,
    ) = withContext(Dispatchers.IO) {
        if (locked()) return@withContext
        if (m3uMode()) {
            m3uCatalog(force, onProgress)
            vod?.let { onPartial?.invoke(it) }
            return@withContext
        }
        if (force) vod = null
        vod?.let { return@withContext }
        if (!force) {
            loadVodDisk()?.let {
                vod = it
                Log.i("HisaTV", "VOD from disk cache: ${it.size}")
                return@withContext
            }
            // No disk cache: only auto-sync on a fresh install (never synced).
            if (kindFetchedMs("vod") != 0L) return@withContext
            Log.i("HisaTV", "VOD first-run sync")
        }
        vodMutex.withLock {
            vod?.let { return@withLock it }
            if (catAllowSet().isNotEmpty() && vodCats.isEmpty())
                vodCats = catsOrFetch("vod")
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
                        // Filter at ingest: disallowed categories never enter
                        // memory/disk (only their id→name map lookup needed).
                        if (id != 0 && name.isNotBlank() && catAllowed(vodCats[cat] ?: ""))
                            out += Vod(id, name, icon, ext, added, cat, rating)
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
            // No baseline on first sync — approximate "new" as items added
            // to the server in the last 30 days; later syncs diff snapshots.
            val vodCutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
            lastDelta["vod"] = if (prevIds == null)
                out.count { it.added * 1000L > vodCutoff } to 0
                else newIds.count { it !in prevIds } to prevIds.count { it !in newIds }
            if (prevIds != null) {
                recentVodIds = vod!!.filter { it.streamId !in prevIds }.map { it.streamId }
                saveRecentIds("vod", recentVodIds!!)
                Log.i("HisaTV", "VOD delta: ${recentVodIds!!.size} new items")
            }
            saveVodDisk(vod!!)
            saveMeta()
            saveKindFetched("vod")
            Log.i("HisaTV", "VOD loaded: ${out.size}")
            vod!!
        }
    }

    suspend fun loadSeries(force: Boolean = false): List<SeriesItem> = withContext(Dispatchers.IO) {
        loadSeriesImpl(force)
        applyCatFilter()
        series ?: emptyList()
    }

    private suspend fun loadSeriesImpl(force: Boolean) = withContext(Dispatchers.IO) {
        if (locked()) return@withContext
        if (m3uMode()) {
            m3uCatalog(force)
            return@withContext
        }
        if (force) series = null
        series?.let { return@withContext }
        if (!force) {
            loadSeriesDisk()?.let {
                series = it
                Log.i("HisaTV", "Series from disk cache: ${it.size}")
                return@withContext
            }
            if (kindFetchedMs("series") != 0L) return@withContext
            Log.i("HisaTV", "Series first-run sync")
        }
        seriesMutex.withLock {
            series?.let { return@withLock }
            if (catAllowSet().isNotEmpty() && seriesCats.isEmpty())
                seriesCats = catsOrFetch("series")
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
                            if (id != 0 && name.isNotBlank() && catAllowed(seriesCats[cat] ?: ""))
                                out += SeriesItem(id, name, cover, rating, cat, added)
                        }
                        r.endArray()
                    }
                }
            }
            val prevIds = loadSeriesDisk()?.mapTo(HashSet()) { it.seriesId }
            series = out.sortedByDescending { it.added }
            val newIds = series!!.mapTo(HashSet()) { it.seriesId }
            val serCutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
            lastDelta["series"] = if (prevIds == null)
                out.count { it.added * 1000L > serCutoff } to 0
                else newIds.count { it !in prevIds } to prevIds.count { it !in newIds }
            if (prevIds != null) {
                recentSeriesIds = series!!.filter { it.seriesId !in prevIds }.map { it.seriesId }
                saveRecentIds("series", recentSeriesIds!!)
                Log.i("HisaTV", "Series delta: ${recentSeriesIds!!.size} new items")
            }
            saveSeriesDisk(series!!)
            saveKindFetched("series")
            Log.i("HisaTV", "Series loaded: ${out.size}")
            series!!
        }
    }

    suspend fun loadLive(force: Boolean = false): List<LiveChannel> = withContext(Dispatchers.IO) {
        loadLiveImpl(force)
        applyCatFilter()
        live ?: emptyList()
    }

    private suspend fun loadLiveImpl(force: Boolean) = withContext(Dispatchers.IO) {
        if (locked()) return@withContext
        if (m3uMode()) {
            m3uCatalog(force)
            return@withContext
        }
        if (force) live = null
        live?.let { return@withContext }
        if (!force) {
            loadLiveDisk()?.let {
                live = it
                Log.i("HisaTV", "Live from disk cache: ${it.size}")
                return@withContext
            }
            if (kindFetchedMs("live") != 0L) return@withContext
            Log.i("HisaTV", "Live first-run sync")
        }
        liveMutex.withLock {
            live?.let { return@withLock }
            if (catAllowSet().isNotEmpty() && liveCats.isEmpty())
                liveCats = catsOrFetch("live")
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
                            if (id != 0 && name.isNotBlank() && catAllowed(liveCats[cat] ?: ""))
                                out += LiveChannel(id, name, icon, cat)
                        }
                        r.endArray()
                    }
                }
            }
            val prevIds = loadLiveDisk()?.mapTo(HashSet()) { it.streamId }
            live = out
            val newIds = live!!.mapTo(HashSet()) { it.streamId }
            // Live channels carry no added date — first sync can't tell new,
            // so leave the delta unset (the dialog shows "—").
            if (prevIds == null) lastDelta.remove("live")
            else lastDelta["live"] =
                newIds.count { it !in prevIds } to prevIds.count { it !in newIds }
            saveLiveDisk(live!!)
            saveKindFetched("live")
            Log.i("HisaTV", "Live loaded: ${out.size}")
            live!!
        }
    }

    // ---------- details ----------

    suspend fun vodInfo(vodId: Int): VodDetail? = withContext(Dispatchers.IO) {
        if (locked()) return@withContext null
        // M3U playlists carry no metadata API — DetailScreen fills plot/cast
        // from TMDB instead; return a stub so the page renders.
        if (m3uMode()) return@withContext VodDetail("", "", "", "", 0, "", "", "")
        runCatching {
            var d = VodDetail("", "", "", "", 0, "", "", "")
            // Remaining panel fields surface in the Details grid on-screen.
            val rawFacts = linkedMapOf<String, String>()
            fun fact(label: String, v: String?) {
                if (!v.isNullOrBlank() && v != "0") rawFacts[label] = v
            }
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
                                    "cast", "actors" -> nextStr(r)?.let { if (d.cast.isBlank()) d = d.copy(cast = it) }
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
                                    "o_name" -> fact("Original title", nextStr(r))
                                    "country" -> fact("Country", nextStr(r))
                                    "age" -> fact("Age", nextStr(r))
                                    "mpaa_rating" -> fact("MPAA", nextStr(r))
                                    "rating" -> fact("Rating", nextStr(r))
                                    "duration" -> fact("Length", nextStr(r))
                                    "bitrate" -> nextStr(r)?.toIntOrNull()
                                        ?.takeIf { it > 0 }?.let { fact("Bitrate", "$it kbps") }
                                        ?: r.skipValue()
                                    "container_extension" -> fact("Format", nextStr(r)?.uppercase())
                                    "added" -> nextLong(r).takeIf { it > 0 }?.let {
                                        fact("Added", java.text.SimpleDateFormat("dd MMM yyyy",
                                            java.util.Locale.US).format(java.util.Date(it * 1000L)))
                                    }
                                    "video" -> {
                                        var codec = ""; var w = 0; var h = 0
                                        r.beginObject()
                                        while (r.hasNext()) when (r.nextName()) {
                                            "codec_name" -> codec = nextStr(r) ?: ""
                                            "width" -> w = nextInt(r) ?: 0
                                            "height" -> h = nextInt(r) ?: 0
                                            else -> r.skipValue()
                                        }
                                        r.endObject()
                                        val res = if (w > 0 && h > 0) " ${w}×$h" else ""
                                        fact("Video", "$codec$res".trim())
                                    }
                                    "audio" -> {
                                        var codec = ""; var layout = ""
                                        r.beginObject()
                                        while (r.hasNext()) when (r.nextName()) {
                                            "codec_name" -> codec = nextStr(r) ?: ""
                                            "channel_layout" -> layout = nextStr(r) ?: ""
                                            "channels" -> if (layout.isBlank())
                                                layout = nextStr(r) ?: "" else r.skipValue()
                                            else -> r.skipValue()
                                        }
                                        r.endObject()
                                        fact("Audio", listOf(codec, layout)
                                            .filter { it.isNotBlank() }.joinToString(" "))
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
            val order = listOf("Original title", "Country", "Age", "MPAA", "Rating",
                "Length", "Video", "Audio", "Bitrate", "Format", "Added")
            d.copy(facts = order.mapNotNull { k -> rawFacts[k]?.let { k to it } } +
                rawFacts.filterKeys { it !in order }.map { it.key to it.value })
        }.getOrNull()
    }

    suspend fun seriesInfo(seriesId: Int): SeriesDetail? = withContext(Dispatchers.IO) {
        if (locked()) return@withContext null
        if (m3uMode()) {
            // Episodes were grouped at playlist parse time — no series API.
            m3uCatalog(false)
            val eps = m3uEpisodes[seriesId] ?: return@withContext null
            val seasons = eps.map { it.season }.distinct().sorted()
                .map { Season(it, "Season $it", "", eps.count { e -> e.season == it }) }
            return@withContext SeriesDetail(
                "", "", "", "", "", "",
                eps.sortedWith(compareBy({ it.season }, { it.episodeNum })),
                seasons,
            )
        }
        runCatching {
            var plot = ""; var genre = ""; var cast = ""; var director = ""
            var release = ""; var backdrop = ""
            val rawFacts = linkedMapOf<String, String>()
            fun fact(label: String, v: String?) {
                if (!v.isNullOrBlank() && v != "0") rawFacts[label] = v
            }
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
                                    "rating_5based" -> fact("Rating", nextStr(r))
                                    "episode_run_time" -> nextStr(r)?.toIntOrNull()
                                        ?.takeIf { it > 0 }?.let { fact("Episode length", "$it min") }
                                        ?: r.skipValue()
                                    "last_modified" -> nextLong(r).takeIf { it > 0 }?.let {
                                        fact("Updated", java.text.SimpleDateFormat("dd MMM yyyy",
                                            java.util.Locale.US).format(java.util.Date(it * 1000L)))
                                    }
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
                                        var erelease = ""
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
                                                        "releasedate" -> erelease = nextStr(r) ?: ""
                                                        else -> r.skipValue()
                                                    }
                                                    r.endObject()
                                                }
                                                else -> r.skipValue()
                                            }
                                            r.endObject()
                                        }.onFailure { r.skipValue() }
                                        if (id != 0) eps += Episode(id, num, seasonNum, title, ext, eplot, dur, still, erelease)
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
            val order = listOf("Rating", "Episode length", "Updated")
            SeriesDetail(plot, genre, cast, director, release, backdrop,
                eps.sortedWith(compareBy({ it.season }, { it.episodeNum })),
                seasons.sortedBy { it.number },
                facts = order.mapNotNull { k -> rawFacts[k]?.let { k to it } } +
                    rawFacts.filterKeys { it !in order }.map { it.key to it.value })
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
            // Do NOT wipe disk snapshots — the loaders diff them against the
            // fresh fetch to compute the per-refresh Added/Removed counts.
            vod = null; series = null; live = null
            vodCats = emptyMap(); seriesCats = emptyMap(); liveCats = emptyMap()
            recentVodIds = null; recentSeriesIds = null
            if (m3uMode()) {
                runCatching { m3uCatalog(true, onProgress) }
                ProfileSync.catalogChanged()
                return@withContext buildRows(vod ?: emptyList())
            }
            // One Refresh click syncs everything: all category maps + all catalogs.
            onProgress?.invoke("Fetching categories…")
            vodCats = readCategories("get_vod_categories").also { saveCatsDisk("vod", it) }
            seriesCats = readCategories("get_series_categories").also { saveCatsDisk("series", it) }
            liveCats = readCategories("get_live_categories").also { saveCatsDisk("live", it) }
            runCatching { loadSeries(force = true) }
            runCatching { loadLive(force = true) }
            lastFetchedMs = System.currentTimeMillis()
            saveMeta()
            applyCatFilter()
            ProfileSync.catalogChanged()
        }
        if (vodCats.isEmpty() && !m3uMode()) vodCats = catsOrFetch("vod")
        val all = loadVod(
            force,
            onPartial = { partial -> onPartial?.invoke(buildRows(partial)) },
            onProgress = onProgress,
        )
        buildRows(all)
    }

    /** groupBy variant that keeps only the first [cap] items per key plus the
     *  true per-key count — never materializes full lists for 200k catalogs. */
    internal fun <T> groupCapped(
        items: Iterable<T>, cap: Int, key: (T) -> String,
    ): Pair<Map<String, List<T>>, Map<String, Int>> {
        val groups = LinkedHashMap<String, MutableList<T>>()
        val counts = HashMap<String, Int>()
        for (it in items) {
            val k = key(it)
            counts[k] = (counts[k] ?: 0) + 1
            val l = groups.getOrPut(k) { mutableListOf() }
            if (l.size < cap) l += it
        }
        return groups to counts
    }

    private fun buildRows(movies: List<Vod>): List<Row> {
        val rows = mutableListOf(Row("New movies", movies.take(150)))
        val byCat = groupCapped(movies, 60) { it.categoryId }.first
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

    /** Token-match items of one catalog kind ("john doe" → all tokens present).
     *  Used by the sidebar search on Movies/Series/Live screens. */
    fun searchKind(kind: String, query: String): List<Any> {
        if (locked()) return emptyList()
        val toks = query.trim().lowercase()
            .split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (toks.isEmpty() || query.trim().length < 2) return emptyList()
        val items: List<Any> = when (kind) {
            "vod" -> vod ?: return emptyList()
            "series" -> series ?: return emptyList()
            else -> live ?: return emptyList()
        }
        return items.filter { item ->
            val nm = when (item) {
                is Vod -> item.name; is SeriesItem -> item.name
                is LiveChannel -> item.name; else -> ""
            }.lowercase()
            toks.all { nm.contains(it) }
        }.take(120)
    }

    /** A category matched by search — kind + id navigate to its item grid. */
    data class CategoryHit(val kind: String, val id: String, val name: String, val count: Int)

    /** Token-match category names ("telugu fhd" → TELUGU | FHD) across all
     *  catalogs; every query token must appear in the name. */
    fun searchCategories(query: String): List<CategoryHit> {
        if (locked()) return emptyList()
        val tokens = query.trim().lowercase()
            .split(Regex("\\s+")).filter { it.length >= 1 }
        if (tokens.isEmpty() || query.trim().length < 2) return emptyList()
        val out = mutableListOf<CategoryHit>()
        for (kind in listOf("vod", "series", "live")) {
            val cats = categoryMap(kind)
            if (cats.isEmpty()) continue
            val counts = when (kind) {
                "vod" -> vod?.groupingBy { it.categoryId }?.eachCount()
                "series" -> series?.groupingBy { it.categoryId }?.eachCount()
                else -> live?.groupingBy { it.categoryId }?.eachCount()
            } ?: continue
            for ((id, name) in cats) {
                val ln = name.lowercase()
                if (tokens.all { ln.contains(it) }) {
                    out += CategoryHit(kind, id, name.trim(), counts[id] ?: 0)
                }
            }
        }
        return out.sortedByDescending { it.count }.take(24)
    }
}
