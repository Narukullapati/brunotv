package com.bruno.tv.data

import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import com.bruno.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class TmdbCast(val id: Int, val name: String, val character: String, val photo: String)

data class TmdbPerson(
    val name: String,
    val bio: String,
    val photo: String,
    val birthday: String,
    val place: String,
    val knownFor: String,
)

data class TmdbInfo(
    val id: Int,
    val title: String,
    val overview: String,
    val backdrop: String,
    val poster: String,
    val rating: Double,
    val cast: List<TmdbCast>,
    val genres: List<String> = emptyList(),
    val runtimeMins: Int = 0,
    val releaseDate: String = "",
    val tagline: String = "",
    val director: String = "",
    val language: String = "",
    val country: String = "",
)

/** Free TMDB metadata — story, cast photos, posters/backdrops for detail pages. */
object TmdbRepository {
    private const val API = "https://api.themoviedb.org/3"
    private const val IMG = "https://image.tmdb.org/t/p"

    fun enabled(): Boolean = BuildConfig.TMDB_API_KEY.isNotBlank()

    // Cache by normalized title so revisiting a detail page is instant.
    private val cache = mutableMapOf<String, TmdbInfo?>()

    /** Strips Xtream decorations: "IN-TE Salaar (2023) (Telugu)" → "Salaar". */
    fun cleanTitle(raw: String): String {
        var t = raw.trim()
        // Leading country/language code tokens — "IN-TE Salaar", "|EN| Film",
        // "FR - Nom" — are stripped only when every part is a known code, so
        // real titles ("Up", "Go", "Us") survive.
        while (true) {
            val m = LEAD_CODE_TOKEN.find(t) ?: break
            val parts = m.groupValues[1].uppercase().split('-')
            if (parts.all { it in COUNTRY_NAMES.keys || langCodeOk(it) }) {
                t = t.substring(m.range.last + 1).trim()
            } else break
        }
        while (t.endsWith(")")) {
            val open = t.lastIndexOf('(')
            if (open <= 0) break
            t = t.substring(0, open).trim()
        }
        return t.ifBlank { raw.trim() }
    }

    /** Language hinted by a leading code prefix — "IN-TE Salaar" → "te". */
    fun prefixLangOf(raw: String): String? {
        var t = raw.trim()
        while (true) {
            val m = LEAD_CODE_TOKEN.find(t) ?: return null
            val parts = m.groupValues[1].uppercase().split('-')
            if (!parts.all { it in COUNTRY_NAMES.keys || langCodeOk(it) }) return null
            parts.forEach { p ->
                LANG3_TO_2[p]?.let { return it }
                if (LANG_CODES.values.contains(p.lowercase())) return p.lowercase()
            }
            t = t.substring(m.range.last + 1).trim()
        }
    }

    private val LEAD_CODE_TOKEN =
        Regex("^[\\s|]*([A-Za-z]{2,3}(?:-[A-Za-z]{2,3})?)[\\s|\\-–—:]+")

    private val LANG3_TO_2 = mapOf(
        "ENG" to "en", "HIN" to "hi", "TEL" to "te", "TAM" to "ta",
        "MAL" to "ml", "KAN" to "kn", "BEN" to "bn", "PAN" to "pa",
        "MAR" to "mr", "GUJ" to "gu", "URD" to "ur", "SPA" to "es",
        "FRE" to "fr", "FRA" to "fr", "GER" to "de", "DEU" to "de",
        "ITA" to "it", "POR" to "pt", "RUS" to "ru", "JPN" to "ja",
        "KOR" to "ko", "CHI" to "zh", "ZHO" to "zh", "ARA" to "ar",
        "TUR" to "tr", "THA" to "th", "VIE" to "vi", "IND" to "id",
        "NEP" to "ne", "ORI" to "or", "ASM" to "as", "BHO" to "bho",
    )

    private fun langCodeOk(p: String) =
        LANG3_TO_2.containsKey(p) || LANG_CODES.values.contains(p.lowercase())

    fun yearOf(raw: String): Int? =
        Regex("(19|20)\\d{2}").find(raw)?.value?.toIntOrNull()

    /** Xtream titles tag languages in parens — "(Telugu)", "(Hindi)", "(Bangla)". */
    private val LANG_CODES = mapOf(
        "telugu" to "te", "hindi" to "hi", "tamil" to "ta", "malayalam" to "ml",
        "kannada" to "kn", "bangla" to "bn", "bengali" to "bn", "english" to "en",
        "punjabi" to "pa", "marathi" to "mr", "gujarati" to "gu", "urdu" to "ur",
        "spanish" to "es", "french" to "fr", "turkish" to "tr", "japanese" to "ja",
        "korean" to "ko", "chinese" to "zh", "arabic" to "ar", "russian" to "ru",
        "german" to "de", "italian" to "it", "portuguese" to "pt", "thai" to "th",
        "indonesian" to "id", "vietnamese" to "vi", "nepali" to "ne",
        "odia" to "or", "assamese" to "as", "bhojpuri" to "bho",
    )

    fun langOf(raw: String): String? = Regex("\\(([^)]+)\\)").findAll(raw)
        .mapNotNull { LANG_CODES[it.groupValues[1].trim().lowercase()] }
        .firstOrNull()

    /** Category-name first token as ISO 639-1: "TELUGU | 2026" -> "te". */
    fun langCodeOfCategory(catName: String?): String? = catName
        ?.trim()?.split(' ', '|', '_', '-')
        ?.firstOrNull { it.isNotBlank() }
        ?.let { LANG_CODES[it.lowercase()] }

    private val CODE_TO_LANG = LANG_CODES.entries
        .associate { (name, code) -> code to name.replaceFirstChar { it.uppercase() } }

    private fun langName(code: String): String = CODE_TO_LANG[code] ?: code

    private val COUNTRY_NAMES = mapOf(
        "IN" to "India", "US" to "United States", "GB" to "United Kingdom",
        "KR" to "South Korea", "JP" to "Japan", "CN" to "China",
        "FR" to "France", "DE" to "Germany", "IT" to "Italy", "ES" to "Spain",
        "TR" to "Turkey", "RU" to "Russia", "AU" to "Australia", "CA" to "Canada",
        "MX" to "Mexico", "BR" to "Brazil", "TH" to "Thailand",
        "ID" to "Indonesia", "PK" to "Pakistan", "BD" to "Bangladesh",
        "NP" to "Nepal", "LK" to "Sri Lanka", "AE" to "UAE", "NG" to "Nigeria",
        "ZA" to "South Africa", "NL" to "Netherlands", "SE" to "Sweden",
        "PL" to "Poland", "AR" to "Argentina", "PH" to "Philippines",
        "VN" to "Vietnam", "MY" to "Malaysia", "SG" to "Singapore",
        "HK" to "Hong Kong", "TW" to "Taiwan", "IE" to "Ireland",
        "NZ" to "New Zealand", "PT" to "Portugal", "HU" to "Hungary",
        "RO" to "Romania", "CH" to "Switzerland", "IL" to "Israel",
        "SA" to "Saudi Arabia", "IR" to "Iran", "EG" to "Egypt",
        "KE" to "Kenya", "PE" to "Peru", "CL" to "Chile", "CO" to "Colombia",
        "UA" to "Ukraine", "GR" to "Greece", "CZ" to "Czechia",
    )

    private fun countryName(code: String): String = COUNTRY_NAMES[code] ?: code

    suspend fun lookup(rawTitle: String, isSeries: Boolean, langHint: String? = null): TmdbInfo? =
        withContext(Dispatchers.IO) {
            if (!enabled()) return@withContext null
            val title = cleanTitle(rawTitle)
            val lang = langOf(rawTitle) ?: prefixLangOf(rawTitle) ?: langHint
            // Same title in different languages is a different film — the hint
            // must be part of the cache key or one lookup poisons the rest.
            val key = "${if (isSeries) "tv" else "movie"}:$title:${lang ?: "-"}"
            if (cache.containsKey(key)) return@withContext cache[key]
            val info = runCatching {
                val id = search(title, yearOf(rawTitle), lang, isSeries)
                    ?: return@runCatching null
                fetchInfo(id, isSeries)
            }.onFailure { Log.w("BrunoTV", "tmdb lookup failed: ${it.message}") }.getOrNull()
            cache[key] = info
            info
        }

    private class Cand(
        val id: Int, val lang: String, val year: Int?,
        val title: String, val origTitle: String,
    )

    private fun normTitle(t: String): String = t.lowercase()
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ").trim()

    /** Results of one /search page — id + fields needed to score the hit. */
    private fun searchPage(title: String, year: Int?, isSeries: Boolean, page: Int): List<Cand> {
        val type = if (isSeries) "tv" else "movie"
        var url = "$API/search/$type?api_key=${BuildConfig.TMDB_API_KEY}" +
            "&query=${URLEncoder.encode(title, "UTF-8")}&include_adult=false&page=$page"
        if (year != null) url += if (isSeries) "&first_air_date_year=$year" else "&year=$year"
        return runCatching {
            val out = mutableListOf<Cand>()
            get(url).use { r ->
                r.beginObject()
                while (r.hasNext()) {
                    if (r.nextName() == "results" && r.peek() == JsonToken.BEGIN_ARRAY) {
                        r.beginArray()
                        while (r.hasNext()) {
                            var id = 0; var lang = ""; var yr: Int? = null
                            var t = ""; var ot = ""
                            r.beginObject()
                            while (r.hasNext()) {
                                when (r.nextName()) {
                                    "id" -> id = nextInt(r) ?: 0
                                    "original_language" -> lang = nextStr(r) ?: ""
                                    "release_date", "first_air_date" ->
                                        yr = (nextStr(r) ?: "").take(4).toIntOrNull()
                                    "title", "name" -> t = nextStr(r) ?: ""
                                    "original_title", "original_name" -> ot = nextStr(r) ?: ""
                                    else -> r.skipValue()
                                }
                            }
                            r.endObject()
                            if (id != 0) out += Cand(id, lang, yr, t, ot)
                        }
                        while (r.hasNext()) r.skipValue()
                        r.endArray()
                    } else r.skipValue()
                }
                r.endObject()
            }
            out
        }.getOrDefault(emptyList())
    }

    /** Pick the best hit. An exact title match beats popularity order (the
     *  famous same-named film always ranks first), the language hint wins
     *  over other languages, and the year breaks ties. When a language hint
     *  was given, a fuzzy-titled hit in the WRONG language is refused — a
     *  blank detail page is better than the wrong film's cast. */
    private fun search(title: String, year: Int?, lang: String?, isSeries: Boolean): Int? {
        val q = normTitle(title)
        fun exact(c: Cand) = normTitle(c.title) == q || normTitle(c.origTitle) == q
        fun score(c: Cand): Int {
            var sc = 0
            if (exact(c)) sc += 200
            if (lang != null && c.lang == lang) sc += 100
            if (year != null && c.year != null) {
                val d = kotlin.math.abs(c.year - year)
                if (d == 0) sc += 40 else if (d == 1) sc += 15
            }
            return sc
        }
        fun pick(cands: List<Cand>): Cand? {
            if (cands.isEmpty()) return null
            val best = cands.maxByOrNull { score(it) } ?: return null
            if (lang != null && best.lang != lang && !exact(best)) return null
            return best
        }
        var best = pick(searchPage(title, year, isSeries, 1))
        if (best == null && year != null) {
            // Year filter hid it — retry unfiltered.
            best = pick(searchPage(title, null, isSeries, 1))
        }
        if (best == null) {
            // Still nothing — the right film may rank below page 1.
            best = pick(searchPage(title, year, isSeries, 2))
            if (best == null && year != null) {
                best = pick(searchPage(title, null, isSeries, 2))
            }
        }
        return best?.id
    }

    private fun fetchInfo(id: Int, isSeries: Boolean): TmdbInfo? {
        val type = if (isSeries) "tv" else "movie"
        val credits = if (isSeries) "aggregate_credits" else "credits"
        return runCatching {
            get("$API/$type/$id?api_key=${BuildConfig.TMDB_API_KEY}&append_to_response=$credits")
                .use { r ->
                    var title = ""; var overview = ""; var backdrop = ""; var poster = ""
                    var rating = 0.0; val cast = mutableListOf<TmdbCast>()
                    val genres = mutableListOf<String>(); val directors = mutableListOf<String>()
                    var runtimeMins = 0; var releaseDate = ""; var tagline = ""
                    var lang = ""; var country = ""
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "title", "name" -> title = nextStr(r) ?: ""
                            "overview" -> overview = nextStr(r) ?: ""
                            "backdrop_path" -> nextStr(r)?.let { backdrop = "$IMG/w1280$it" }
                            "poster_path" -> nextStr(r)?.let { poster = "$IMG/w500$it" }
                            "vote_average" -> rating = if (r.peek() == JsonToken.NUMBER) r.nextDouble() else { r.skipValue(); 0.0 }
                            "runtime" -> runtimeMins = nextInt(r) ?: 0
                            "episode_run_time" -> {
                                if (r.peek() == JsonToken.BEGIN_ARRAY) {
                                    r.beginArray()
                                    if (r.hasNext() && runtimeMins == 0) runtimeMins = nextInt(r) ?: 0
                                    while (r.hasNext()) r.skipValue()
                                    r.endArray()
                                } else r.skipValue()
                            }
                            "release_date", "first_air_date" -> releaseDate = nextStr(r) ?: ""
                            "original_language" -> lang = nextStr(r) ?: ""
                            // TV: array of ISO codes; movie: [{iso_3166_1, name}]
                            "origin_country" -> {
                                val codes = mutableListOf<String>()
                                readStrings(r, codes)
                                country = codes.firstOrNull()?.let { countryName(it) } ?: ""
                            }
                            "production_countries" -> {
                                val names = mutableListOf<String>()
                                readNames(r, names)
                                country = names.firstOrNull() ?: ""
                            }
                            "tagline" -> tagline = nextStr(r) ?: ""
                            "genres" -> readNames(r, genres)
                            "created_by" -> readNames(r, directors)
                            "credits", "aggregate_credits" -> readCredits(r, cast, directors)
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (title.isBlank() && cast.isEmpty()) null
                    else TmdbInfo(
                        id, title, overview, backdrop, poster, rating, cast,
                        genres, runtimeMins, releaseDate, tagline,
                        directors.take(2).joinToString(", "),
                        language = langName(lang), country = country,
                    )
                }
        }.getOrNull()
    }

    /** Reads an array of {name: ...} objects — genres[] and created_by[]. */
    /** Reads an array of plain strings (origin_country[]). */
    private fun readStrings(r: JsonReader, out: MutableList<String>) {
        if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); return }
        r.beginArray()
        while (r.hasNext()) out += nextStr(r) ?: ""
        r.endArray()
    }

    private fun readNames(r: JsonReader, out: MutableList<String>) {
        if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); return }
        r.beginArray()
        while (r.hasNext()) {
            var name = ""
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() == "name") name = nextStr(r) ?: "" else r.skipValue()
            }
            r.endObject()
            if (name.isNotBlank()) out += name
        }
        r.endArray()
    }

    private fun readCredits(
        r: JsonReader, cast: MutableList<TmdbCast>, directors: MutableList<String>,
    ) {
        r.beginObject()
        while (r.hasNext()) {
            val key = r.nextName()
            if (key == "crew" && r.peek() == JsonToken.BEGIN_ARRAY) {
                r.beginArray()
                while (r.hasNext()) {
                    var name = ""; var job = ""
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "name" -> name = nextStr(r) ?: ""
                            "job" -> job = nextStr(r) ?: ""
                            "jobs" -> {
                                // aggregate_credits nests jobs[].
                                if (r.peek() == JsonToken.BEGIN_ARRAY) {
                                    r.beginArray()
                                    while (r.hasNext()) {
                                        r.beginObject()
                                        while (r.hasNext()) {
                                            if (r.nextName() == "job") job = nextStr(r) ?: job
                                            else r.skipValue()
                                        }
                                        r.endObject()
                                    }
                                    r.endArray()
                                } else r.skipValue()
                            }
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (job.equals("Director", true) && name.isNotBlank() && name !in directors) {
                        directors += name
                    }
                }
                r.endArray()
            } else if (key == "cast" && r.peek() == JsonToken.BEGIN_ARRAY) {
                r.beginArray()
                while (r.hasNext() && cast.size < 40) {
                    var id = 0; var name = ""; var character = ""; var photo = ""
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "id" -> id = nextInt(r) ?: 0
                            "name" -> name = nextStr(r) ?: ""
                            "character" -> character = nextStr(r) ?: ""
                            "profile_path" -> nextStr(r)?.let { photo = "$IMG/w185$it" }
                            // aggregate_credits nests roles[] instead of "character".
                            "roles" -> {
                                if (r.peek() == JsonToken.BEGIN_ARRAY) {
                                    r.beginArray()
                                    if (r.hasNext()) {
                                        r.beginObject()
                                        while (r.hasNext()) {
                                            if (r.nextName() == "character") character = nextStr(r) ?: ""
                                            else r.skipValue()
                                        }
                                        r.endObject()
                                    }
                                    while (r.hasNext()) r.skipValue()
                                    r.endArray()
                                } else r.skipValue()
                            }
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (name.isNotBlank()) cast += TmdbCast(id, name, character, photo)
                }
                while (r.hasNext()) r.skipValue()
                r.endArray()
            } else r.skipValue()
        }
        r.endObject()
    }

    /** Full person details for the cast popup (photo + bio). */
    suspend fun person(id: Int): TmdbPerson? = withContext(Dispatchers.IO) {
        if (!enabled() || id == 0) return@withContext null
        runCatching {
            get("$API/person/$id?api_key=${BuildConfig.TMDB_API_KEY}").use { r ->
                var name = ""; var bio = ""; var photo = ""
                var birthday = ""; var place = ""; var knownFor = ""
                r.beginObject()
                while (r.hasNext()) {
                    when (r.nextName()) {
                        "name" -> name = nextStr(r) ?: ""
                        "biography" -> bio = nextStr(r) ?: ""
                        "profile_path" -> nextStr(r)?.let { photo = "$IMG/h632$it" }
                        "birthday" -> birthday = nextStr(r) ?: ""
                        "place_of_birth" -> place = nextStr(r) ?: ""
                        "known_for_department" -> knownFor = nextStr(r) ?: ""
                        else -> r.skipValue()
                    }
                }
                r.endObject()
                if (name.isBlank()) null else TmdbPerson(name, bio, photo, birthday, place, knownFor)
            }
        }.getOrNull()
    }

    // Episode stills per season — one call returns every episode's still_path.
    private val seasonCache = mutableMapOf<String, Map<Int, String>>()

    /** TMDB still image (episode_number → url) for all episodes of a season. */
    suspend fun seasonStills(tvId: Int, season: Int): Map<Int, String> =
        withContext(Dispatchers.IO) {
            if (!enabled() || tvId == 0) return@withContext emptyMap()
            val key = "$tvId:$season"
            seasonCache[key]?.let { return@withContext it }
            val map = mutableMapOf<Int, String>()
            runCatching {
                get("$API/tv/$tvId/season/$season?api_key=${BuildConfig.TMDB_API_KEY}").use { r ->
                    r.beginObject()
                    while (r.hasNext()) {
                        if (r.nextName() == "episodes" && r.peek() == JsonToken.BEGIN_ARRAY) {
                            r.beginArray()
                            while (r.hasNext()) {
                                var num = 0; var still = ""
                                r.beginObject()
                                while (r.hasNext()) {
                                    when (r.nextName()) {
                                        "episode_number" -> num = nextInt(r) ?: 0
                                        "still_path" -> nextStr(r)?.let { still = "$IMG/w300$it" }
                                        else -> r.skipValue()
                                    }
                                }
                                r.endObject()
                                if (num > 0 && still.isNotBlank()) map[num] = still
                            }
                            r.endArray()
                        } else r.skipValue()
                    }
                    r.endObject()
                }
            }
            seasonCache[key] = map
            map
        }

    private fun nextInt(r: JsonReader): Int? =
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null }
        else try { r.nextInt() } catch (e: Exception) { r.nextString().toIntOrNull() }

    private fun nextStr(r: JsonReader): String? =
        if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else r.nextString()

    private fun get(url: String): JsonReader {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 12_000
        c.readTimeout = 15_000
        return JsonReader(InputStreamReader(c.inputStream))
    }

    private inline fun <T> JsonReader.use(block: (JsonReader) -> T): T {
        try { return block(this) } finally { close() }
    }
}
