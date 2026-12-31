package com.bruno.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * YouTube Innertube client — search trailers and resolve direct stream URLs
 * so trailers play inside the app (no YouTube app launch).
 */
object YouTubeRepository {
    private const val KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val API = "https://www.youtube.com/youtubei/v1"

    data class Video(
        val id: String,
        val title: String,
        val channel: String,
        val duration: String,
        val thumb: String,
    )

    /** [hls] = HLS manifest URL; otherwise [video] is a direct file URL, muxed
     *  when [audio] is null. [external] = only gir-capped URLs exist — googlevideo
     *  serves just ~40% of those files, so the video must play in the YouTube app. */
    data class Stream(
        val video: String,
        val audio: String?,
        val hls: Boolean = false,
        val external: Boolean = false,
    )

    suspend fun search(query: String, limit: Int = 12): List<Video> =
        withContext(Dispatchers.IO) {
            val body = """{"context":{"client":{"clientName":"WEB",""" +
                """"clientVersion":"2.20240501.00.00","hl":"en"}},"query":"${
                    query.replace("\"", "\\\"")
                }"}"""
            val root = post(
                "$API/search?key=$KEY&prettyPrint=false", body,
                "com.google.android.youtube/20.10.38 (Linux; U; Android 15) gzip",
            )
                ?: return@withContext emptyList()
            val out = ArrayList<Video>()
            collectVideos(root, out, limit)
            out
        }

    /** Best playable stream: iOS HLS manifest preferred (segments fetch cleanly),
     *  else ANDROID adaptive video+audio (range-sliced by YtChunkedDataSource). */
    suspend fun streamFor(videoId: String): Stream? = withContext(Dispatchers.IO) {
        val iosBody = """{"context":{"client":{"clientName":"IOS",""" +
            """"clientVersion":"20.10.4","deviceModel":"iPhone16,2",""" +
            """"osName":"iPhone","osVersion":"18.3.2","hl":"en"}},""" +
            """"videoId":"$videoId","contentCheckOk":true,"racyCheckOk":true}"""
        val ios = post(
            "$API/player?key=$KEY&prettyPrint=false", iosBody,
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)",
        )
        android.util.Log.d(
            "BrunoYT",
            "ios vid=$videoId playability=" +
                ios?.optJSONObject("playabilityStatus")?.optString("status") +
                " hls=" + ios?.optJSONObject("streamingData")?.has("hlsManifestUrl") +
                " sd=" + (ios?.optJSONObject("streamingData") != null),
        )
        val hls = ios?.optJSONObject("streamingData")
            ?.optString("hlsManifestUrl")?.takeIf { it.isNotBlank() }
        if (hls != null) return@withContext Stream(hls, null, hls = true)

        val body = """{"context":{"client":{"clientName":"ANDROID",""" +
            """"clientVersion":"20.10.38","androidSdkVersion":35,"hl":"en"}},""" +
            """"videoId":"$videoId","contentCheckOk":true,"racyCheckOk":true}"""
        val root = post(
            "$API/player?key=$KEY&prettyPrint=false", body,
            "com.google.android.youtube/20.10.38 (Linux; U; Android 15) gzip",
        )
            ?: return@withContext null
        android.util.Log.d(
            "BrunoYT",
            "playability=" + root.optJSONObject("playabilityStatus")?.optString("status") +
                " reason=" + root.optJSONObject("playabilityStatus")?.optString("reason"),
        )
        val sd = root.optJSONObject("streamingData") ?: return@withContext null

        var prog: JSONObject? = null      // muxed (audio+video) — preferred
        var bestV: JSONObject? = null
        var bestA: JSONObject? = null
        var anyV: JSONObject? = null      // smallest video, in case nothing fits
        fun clen(f: JSONObject): Long =
            Regex("[?&]clen=(\\d+)").find(f.optString("url"))
                ?.groupValues?.get(1)?.toLongOrNull() ?: Long.MAX_VALUE
        // gir URLs only serve their first 11MiB — stay under it with margin.
        val budget = 10.5 * 1024 * 1024
        fun scan(arr: JSONArray?, progressive: Boolean) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                if (!f.has("url")) continue   // signature-ciphered — skip
                val mime = f.optString("mimeType")
                when {
                    mime.contains("audio") ->
                        if (clen(f) <= budget &&
                            f.optInt("bitrate") > (bestA?.optInt("bitrate") ?: 0)
                        ) bestA = f
                    progressive ->
                        if (f.optInt("height") > (prog?.optInt("height") ?: 0)) prog = f
                    mime.contains("video") -> {
                        if (anyV == null || clen(f) < clen(anyV!!)) anyV = f
                        if (clen(f) <= budget &&
                            f.optInt("height") > (bestV?.optInt("height") ?: 0)
                        ) bestV = f
                    }
                }
            }
        }
        scan(sd.optJSONArray("formats"), true)
        scan(sd.optJSONArray("adaptiveFormats"), false)
        if (bestV == null) bestV = anyV   // everything exceeds the cap — take smallest

        val stream = when {
            prog != null -> Stream(prog.getString("url"), null)
            bestV != null -> Stream(
                bestV.getString("url"), bestA?.optString("url"),
                external = "gir=yes" in bestV.getString("url"),
            )
            else -> null
        }
        stream
    }

    /** Walks the search response for every videoRenderer block. */
    private fun collectVideos(node: Any?, out: MutableList<Video>, limit: Int) {
        if (out.size >= limit || node == null) return
        when (node) {
            is JSONObject -> {
                val v = node.optJSONObject("videoRenderer")
                if (v != null) {
                    val id = v.optString("videoId")
                    if (id.isNotBlank()) {
                        out += Video(
                            id,
                            runs(v.optJSONObject("title")),
                            runs(v.optJSONObject("ownerText")),
                            v.optJSONObject("lengthText")?.optString("simpleText") ?: "",
                            v.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                                ?.let { t -> t.optJSONObject(t.length() - 1)?.optString("url") }
                                ?: "",
                        )
                    }
                    return
                }
                val it = node.keys()
                while (it.hasNext()) collectVideos(node.opt(it.next()), out, limit)
            }
            is JSONArray -> for (i in 0 until node.length()) {
                collectVideos(node.opt(i), out, limit)
            }
        }
    }

    private fun runs(o: JSONObject?): String =
        o?.optJSONArray("runs")?.optJSONObject(0)?.optString("text") ?: ""

    private fun post(url: String, body: String, ua: String): JSONObject? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("User-Agent", ua)
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        JSONObject(c.inputStream.bufferedReader().readText())
    }.getOrNull()
}

/**
 * DataSource for gir=yes googlevideo URLs, which reject plain GETs, unbounded
 * Range headers, and whole-file &range= requests. Streams the media in bounded
 * &range= slices like the official YouTube clients do.
 */
class YtChunkedDataSource : androidx.media3.datasource.DataSource {
    private val chunk = 8L * 1024 * 1024
    private var inner: androidx.media3.datasource.DefaultHttpDataSource? = null
    private var uri: android.net.Uri? = null
    private var base = ""
    private var pos = 0L
    private var end = -1L       // exclusive end offset, -1 = unknown
    private var plain = false   // URL needs no slicing
    private val listeners = ArrayList<androidx.media3.datasource.TransferListener>()

    override fun addTransferListener(t: androidx.media3.datasource.TransferListener) {
        listeners.add(t)
        inner?.addTransferListener(t)
    }

    override fun open(spec: androidx.media3.datasource.DataSpec): Long {
        uri = spec.uri
        base = spec.uri.toString()
        val clen = Regex("[?&]clen=(\\d+)").find(base)?.groupValues?.get(1)?.toLongOrNull() ?: -1
        pos = spec.position
        plain = "gir=yes" !in base || clen < 0
        end = when {
            spec.length != androidx.media3.common.C.LENGTH_UNSET.toLong() -> spec.position + spec.length
            clen >= 0 -> clen
            else -> -1
        }
        if (plain) {
            inner = newInner()
            return inner!!.open(spec)
        }
        return end - pos
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (plain) return inner!!.read(b, off, len)
        if (pos >= end) return androidx.media3.common.C.RESULT_END_OF_INPUT
        if (inner == null) openSlice()
        var n = inner!!.read(b, off, len)
        if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) {
            closeInner()
            if (pos >= end) return androidx.media3.common.C.RESULT_END_OF_INPUT
            openSlice()
            n = inner!!.read(b, off, len)
            if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) return n
        }
        pos += n
        return n
    }

    override fun getUri(): android.net.Uri? = uri
    override fun getResponseHeaders(): Map<String, List<String>> =
        inner?.responseHeaders ?: emptyMap()

    override fun close() = closeInner()

    private fun openSlice() {
        val last = (pos + chunk).coerceAtMost(end) - 1
        val s = newInner()
        android.util.Log.d("BrunoYT", "slice range=$pos-$last")
        try {
            s.open(
                androidx.media3.datasource.DataSpec.Builder()
                    .setUri(android.net.Uri.parse("$base&range=$pos-$last"))
                    .build(),
            )
            android.util.Log.d("BrunoYT", "slice ok range=$pos-$last")
        } catch (e: Exception) {
            android.util.Log.d("BrunoYT", "slice FAIL range=$pos-$last ${e.message}")
            throw e
        }
        inner = s
    }

    private fun newInner() =
        androidx.media3.datasource.DefaultHttpDataSource.Factory().createDataSource()
            .also { s ->
            listeners.forEach(s::addTransferListener)
        }

    private fun closeInner() {
        inner?.close()
        inner = null
    }
}
