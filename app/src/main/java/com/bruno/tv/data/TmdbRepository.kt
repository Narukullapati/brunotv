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
)

/** Free TMDB metadata — story, cast photos, posters/backdrops for detail pages. */
object TmdbRepository {
    private const val API = "https://api.themoviedb.org/3"
    private const val IMG = "https://image.tmdb.org/t/p"

    fun enabled(): Boolean = BuildConfig.TMDB_API_KEY.isNotBlank()

    // Cache by normalized title so revisiting a detail page is instant.
    private val cache = mutableMapOf<String, TmdbInfo?>()

    /** Strips Xtream decorations: "How to Rob a Bank (2026) (Telugu)" → "How to Rob a Bank". */
    fun cleanTitle(raw: String): String {
        var t = raw.trim()
        while (t.endsWith(")")) {
            val open = t.lastIndexOf('(')
            if (open <= 0) break
            t = t.substring(0, open).trim()
        }
        return t.ifBlank { raw.trim() }
    }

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

    suspend fun lookup(rawTitle: String, isSeries: Boolean): TmdbInfo? =
        withContext(Dispatchers.IO) {
            if (!enabled()) return@withContext null
            val title = cleanTitle(rawTitle)
            val key = "${if (isSeries) "tv" else "movie"}:$title"
            if (cache.containsKey(key)) return@withContext cache[key]
            val info = runCatching {
                val id = search(title, yearOf(rawTitle), langOf(rawTitle), isSeries)
                    ?: return@runCatching null
                fetchInfo(id, isSeries)
            }.onFailure { Log.w("BrunoTV", "tmdb lookup failed: ${it.message}") }.getOrNull()
            cache[key] = info
            info
        }

    private fun search(title: String, year: Int?, lang: String?, isSeries: Boolean): Int? {
        val type = if (isSeries) "tv" else "movie"
        var url = "$API/search/$type?api_key=${BuildConfig.TMDB_API_KEY}" +
            "&query=${URLEncoder.encode(title, "UTF-8")}&include_adult=false"
        if (year != null) url += if (isSeries) "&first_air_date_year=$year" else "&year=$year"
        return runCatching {
            get(url).use { r ->
                val candidates = mutableListOf<Pair<Int, String>>() // id, original_language
                r.beginObject()
                while (r.hasNext()) {
                    if (r.nextName() == "results" && r.peek() == JsonToken.BEGIN_ARRAY) {
                        r.beginArray()
                        while (r.hasNext() && candidates.size < 10) {
                            var id = 0; var origLang = ""
                            r.beginObject()
                            while (r.hasNext()) {
                                when (r.nextName()) {
                                    "id" -> id = nextInt(r) ?: 0
                                    "original_language" -> origLang = nextStr(r) ?: ""
                                    else -> r.skipValue()
                                }
                            }
                            r.endObject()
                            if (id != 0) candidates += id to origLang
                        }
                        while (r.hasNext()) r.skipValue()
                        r.endArray()
                    } else r.skipValue()
                }
                r.endObject()
                // Prefer the hit whose original language matches the title tag
                // (dubbed versions/remakes often share names across languages).
                (lang?.let { l -> candidates.firstOrNull { it.second == l }?.first }
                    ?: candidates.firstOrNull()?.first)
            }
        }.getOrNull() ?: runCatching {
            // Retry without the year filter when it yields no match.
            if (year == null) null else search(title, null, lang, isSeries)
        }.getOrNull()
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
                    )
                }
        }.getOrNull()
    }

    /** Reads an array of {name: ...} objects — genres[] and created_by[]. */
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
