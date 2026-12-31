package com.bruno.tv.data

import android.util.JsonReader
import android.util.Log
import com.bruno.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * OpenSubtitles REST client (api.opensubtitles.com) — free account tier.
 * Flow: login → search by movie name/year → request download link (srt).
 */
object SubtitleRepository {

    private const val BASE = "https://api.opensubtitles.com/api/v1"
    private var token: String? = null
    private var appCtx: android.content.Context? = null

    /** Last failure reason — shown in the CC picker's error message. */
    var lastError: String? = null
        private set

    /** Must be called once (MainActivity, after ProfileStore.init). */
    fun init(context: android.content.Context) {
        if (appCtx == null) appCtx = context.applicationContext
    }

    // ---- per-profile OpenSubtitles account ----

    private fun osdbPrefs() = appCtx!!.getSharedPreferences(
        "bruno_osdb_" + (ProfileStore.activeId.value ?: "default"),
        android.content.Context.MODE_PRIVATE,
    )

    /** Build defaults belong to the primary profile; others start blank. */
    private fun buildDefault(v: String) = if (XtreamRepository.isPrimaryProfile()) v else ""

    fun osdbApiKey(): String =
        osdbPrefs().getString("key", "").orEmpty().ifBlank { buildDefault(BuildConfig.OSDB_API_KEY) }

    fun osdbUser(): String =
        osdbPrefs().getString("user", "").orEmpty().ifBlank { buildDefault(BuildConfig.OSDB_USER) }

    fun osdbPass(): String =
        osdbPrefs().getString("pass", "").orEmpty().ifBlank { buildDefault(BuildConfig.OSDB_PASS) }

    fun osdbIsCustom(): Boolean = !osdbPrefs().getString("key", "").isNullOrBlank()

    fun saveOsdb(key: String, user: String, pass: String) {
        osdbPrefs().edit()
            .putString("key", key.trim())
            .putString("user", user.trim())
            .putString("pass", pass.trim())
            .apply()
        token = null
        ProfileSync.prefsChanged(
            "bruno_osdb_" + (ProfileStore.activeId.value ?: "default"),
        )
    }

    fun resetOsdb() {
        osdbPrefs().edit().clear().apply()
        token = null
        ProfileSync.prefsChanged(
            "bruno_osdb_" + (ProfileStore.activeId.value ?: "default"),
        )
    }

    /** Called by ProfileStore.setActive — the new profile's own creds take over. */
    fun onProfileChanged() {
        token = null
    }

    fun configured(): Boolean = osdbApiKey().isNotBlank() && osdbUser().isNotBlank()

    /**
     * Returns a downloadable .srt URL for the best English match, or null.
     * Safe to call on a background thread only.
     */
    suspend fun findSubtitleUrl(name: String): String? = withContext(Dispatchers.IO) {
        if (!configured()) return@withContext null
        var lastErr: Throwable? = null
        // 2 attempts max — a burned /download POST counts against the daily quota even on 503.
        repeat(2) { attempt ->
            runCatching {
                val t = token ?: login() ?: return@withContext null
                val fileId = search(name, t) ?: return@withContext null
                downloadLink(fileId, t)
            }.onSuccess { return@withContext it }
                .onFailure { lastErr = it; token = null }   // stale token → re-login next attempt
            if (attempt < 1) kotlinx.coroutines.delay(1_500L * (attempt + 1))
        }
        Log.w("TVLauncher", "subtitle lookup failed", lastErr)
        null
    }

    /** One OpenSubtitles hit — shown in the CC picker dialog. */
    data class SubResult(
        val fileId: Int,
        val release: String,
        val fileName: String,
        val downloads: Int,
        val hearingImpaired: Boolean,
    )

    /**
     * All English matches for [name] (title + year are extracted from it).
     * Safe to call on a background thread only.
     */
    suspend fun searchSubtitles(name: String, limit: Int = 25): List<SubResult> =
        withContext(Dispatchers.IO) {
            if (!configured()) return@withContext emptyList()
            runCatching {
                val t = token ?: login() ?: return@withContext emptyList()
                val year = Regex("(19|20)\\d{2}").find(name)?.value
                val title = name.replace(Regex("\\s*\\(.*?\\)\\s*"), " ").trim().lowercase()
                var url = "$BASE/subtitles?query=${URLEncoder.encode(title, "UTF-8")}" +
                    "&languages=" + UiPrefs.subLang + "&order_by=download_count&order_direction=desc"
                if (year != null) url += "&year=$year"
                parseSubResults(get(url, t)).take(limit)
            }.getOrDefault(emptyList())
        }

    /** Fresh download link for a specific file — used by the picker. */
    suspend fun linkForFile(fileId: Int): String? = withContext(Dispatchers.IO) {
        if (!configured()) { lastError = "opensubtitles not configured"; return@withContext null }
        var lastErr: Throwable? = null
        // 2 attempts max — a burned /download POST counts against the daily quota even on 503.
        repeat(2) { attempt ->
            runCatching {
                val t = token ?: login() ?: throw java.io.IOException("osdb login failed")
                downloadLink(fileId, t)
            }.onSuccess { return@withContext it }
                .onFailure { lastErr = it; token = null }   // stale token → re-login next attempt
            if (attempt < 1) kotlinx.coroutines.delay(1_500L * (attempt + 1))
        }
        Log.w("TVLauncher", "subtitle link failed", lastErr)
        lastError = lastErr?.message ?: "link request failed"
        null
    }

    /** Today's download quota — shown in the CC dialog footer. */
    data class Quota(val remaining: Int, val allowed: Int, val resetIn: String)

    suspend fun fetchQuota(): Quota? = withContext(Dispatchers.IO) {
        if (!configured()) return@withContext null
        runCatching {
            val t = token ?: login() ?: return@withContext null
            readJson(get("$BASE/infos/user", t)) { r ->
                var rem = -1; var allowed = 0; var reset = ""
                r.beginObject()
                while (r.hasNext()) {
                    if (r.nextName() == "data") {
                        r.beginObject()
                        while (r.hasNext()) {
                            when (r.nextName()) {
                                "remaining_downloads" -> rem = r.nextInt()
                                "allowed_downloads" -> allowed = r.nextInt()
                                "reset_time" -> reset = r.nextString()
                                else -> r.skipValue()
                            }
                        }
                        r.endObject()
                    } else r.skipValue()
                }
                r.endObject()
                Quota(rem, allowed, reset)
            }
        }.getOrNull()?.takeIf { it.remaining >= 0 }
    }

    private fun parseSubResults(conn: HttpURLConnection): List<SubResult> {
        val out = mutableListOf<SubResult>()
        readJson(conn) { r ->
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() == "data") {
                    r.beginArray()
                    while (r.hasNext()) {
                        r.beginObject()
                        var release = ""; var fileName = ""; var fileId = -1
                        var downloads = 0; var hi = false
                        while (r.hasNext()) {
                            if (r.nextName() == "attributes") {
                                r.beginObject()
                                while (r.hasNext()) {
                                    when (r.nextName()) {
                                        "release" -> release = r.nextString()
                                        "download_count" -> downloads = r.nextInt()
                                        "hearing_impaired" -> hi = r.nextBoolean()
                                        "files" -> {
                                            r.beginArray()
                                            if (r.hasNext()) {
                                                r.beginObject()
                                                while (r.hasNext()) {
                                                    when (r.nextName()) {
                                                        "file_id" -> fileId = r.nextInt()
                                                        "file_name" -> fileName = r.nextString()
                                                        else -> r.skipValue()
                                                    }
                                                }
                                                r.endObject()
                                            }
                                            while (r.hasNext()) r.skipValue()
                                            r.endArray()
                                        }
                                        else -> r.skipValue()
                                    }
                                }
                                r.endObject()
                            } else r.skipValue()
                        }
                        r.endObject()
                        if (fileId > 0) out.add(SubResult(fileId, release, fileName, downloads, hi))
                    }
                    r.endArray()
                } else r.skipValue()
            }
            r.endObject()
        }
        return out
    }

    private fun login(): String? {
        val conn = post("$BASE/login", """{"username":"${osdbUser()}","password":"${osdbPass()}"}""")
        return readJson(conn) { r ->
            var t: String? = null
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() == "token") t = r.nextString() else r.skipValue()
            }
            r.endObject()
            t
        }.also { token = it }
    }

    private fun search(name: String, token: String): Int? {
        // Strip bracketed tags like "(2026) (Telugu)" and pull out a year.
        val year = Regex("(19|20)\\d{2}").find(name)?.value
        // API 301-redirects to a lowercase query — send it lowercase directly.
        val title = name.replace(Regex("\\s*\\(.*?\\)\\s*"), " ").trim().lowercase()
        var url = "$BASE/subtitles?query=${URLEncoder.encode(title, "UTF-8")}" +
            "&languages=" + UiPrefs.subLang + "&order_by=download_count&order_direction=desc"
        if (year != null) url += "&year=$year"
        val conn = get(url, token)
        return readJson(conn) { r ->
            var fileId: Int? = null
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "data" -> {
                        r.beginArray()
                        if (r.hasNext()) {
                            // First result's attributes.files[0].file_id
                            r.beginObject()
                            while (r.hasNext()) {
                                if (r.nextName() == "attributes") {
                                    r.beginObject()
                                    while (r.hasNext()) {
                                        if (r.nextName() == "files") {
                                            r.beginArray()
                                            if (r.hasNext()) {
                                                r.beginObject()
                                                while (r.hasNext()) {
                                                    if (r.nextName() == "file_id") fileId = r.nextInt() else r.skipValue()
                                                }
                                                r.endObject()
                                            }
                                            while (r.hasNext()) r.skipValue()
                                            r.endArray()
                                        } else r.skipValue()
                                    }
                                    r.endObject()
                                } else r.skipValue()
                            }
                            r.endObject()
                        }
                        while (r.hasNext()) r.skipValue()
                        r.endArray()
                    }
                    else -> r.skipValue()
                }
            }
            r.endObject()
            fileId
        }
    }

    private fun downloadLink(fileId: Int, token: String): String? {
        val conn = post("$BASE/download", """{"file_id":$fileId}""", token)
        return readJson(conn) { r ->
            var link: String? = null
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() == "link") link = r.nextString() else r.skipValue()
            }
            r.endObject()
            link
        }
    }

    private fun get(url: String, token: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Api-Key", osdbApiKey())
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", "BrunoTv v1")
        }

    private fun post(url: String, body: String, token: String? = null): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Api-Key", osdbApiKey())
            setRequestProperty("User-Agent", "BrunoTv v1")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            OutputStreamWriter(outputStream).use { it.write(body) }
        }

    /** Downloads an .srt from [link] into [dest] (a file in our files dir). */
    fun downloadSrt(link: String, dest: java.io.File): Boolean {
        return runCatching {
            val conn = URL(link).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = true
            dest.parentFile?.mkdirs()
            var bytes = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            // Some links come back gzipped — decompress transparently.
            if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                bytes = java.util.zip.GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
            }
            // Reject HTML error pages / empty payloads — a real srt/vtt has "-->".
            val head = String(bytes, 0, minOf(bytes.size, 65_536), Charsets.ISO_8859_1)
            if (!head.contains("-->")) {
                lastError = "not a subtitle file"
                return@runCatching false
            }
            dest.writeBytes(bytes)
            true
        }.onFailure {
            Log.w("TVLauncher", "srt download failed", it)
            lastError = it.message ?: "srt download failed"
        }.getOrDefault(false)
    }

    private fun <T> readJson(conn: HttpURLConnection, parse: (JsonReader) -> T): T? {
        return try {
            if (conn.responseCode !in 200..299) {
                val body = runCatching {
                    conn.errorStream?.bufferedReader()?.readText()?.take(200)
                }.getOrNull().orEmpty()
                Log.w("TVLauncher", "osdb http ${conn.responseCode} for ${conn.url}: $body")
                throw java.io.IOException("osdb http ${conn.responseCode} $body".trim())
            }
            JsonReader(InputStreamReader(conn.inputStream)).use { parse(it) }
        } finally {
            conn.disconnect()
        }
    }
}
