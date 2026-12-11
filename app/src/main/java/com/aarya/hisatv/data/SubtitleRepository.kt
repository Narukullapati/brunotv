package com.aarya.hisatv.data

import android.util.JsonReader
import android.util.Log
import com.aarya.hisatv.BuildConfig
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

    fun configured(): Boolean =
        BuildConfig.OSDB_API_KEY.isNotBlank() && BuildConfig.OSDB_USER.isNotBlank()

    /**
     * Returns a downloadable .srt URL for the best English match, or null.
     * Safe to call on a background thread only.
     */
    suspend fun findSubtitleUrl(name: String): String? = withContext(Dispatchers.IO) {
        if (!configured()) return@withContext null
        var lastErr: Throwable? = null
        repeat(3) { attempt ->
            runCatching {
                val t = token ?: login() ?: return@withContext null
                val fileId = search(name, t) ?: return@withContext null
                downloadLink(fileId, t)
            }.onSuccess { return@withContext it }
                .onFailure { lastErr = it }
            if (attempt < 2) kotlinx.coroutines.delay(1_500L * (attempt + 1))
        }
        Log.w("TVLauncher", "subtitle lookup failed", lastErr)
        null
    }

    private fun login(): String? {
        val conn = post("$BASE/login", """{"username":"${BuildConfig.OSDB_USER}","password":"${BuildConfig.OSDB_PASS}"}""")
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
            "&languages=en&order_by=download_count&order_direction=desc"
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
            setRequestProperty("Api-Key", BuildConfig.OSDB_API_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", "AaryaTvLauncher v1")
        }

    private fun post(url: String, body: String, token: String? = null): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Api-Key", BuildConfig.OSDB_API_KEY)
            setRequestProperty("User-Agent", "AaryaTvLauncher v1")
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
            conn.inputStream.use { input ->
                dest.outputStream().use { input.copyTo(it) }
            }
            conn.disconnect()
            dest.length() > 0
        }.getOrDefault(false)
    }

    private fun <T> readJson(conn: HttpURLConnection, parse: (JsonReader) -> T): T? {
        return try {
            if (conn.responseCode !in 200..299) {
                Log.w("TVLauncher", "osdb http ${conn.responseCode} for ${conn.url}")
                throw java.io.IOException("osdb http ${conn.responseCode}")
            }
            JsonReader(InputStreamReader(conn.inputStream)).use { parse(it) }
        } finally {
            conn.disconnect()
        }
    }
}
