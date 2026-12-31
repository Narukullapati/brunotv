package com.bruno.tv.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * NAS-backed profile roaming. When a NAS is configured, the share's
 * "BrunoTV" folder is the canonical store:
 *
 *   BrunoTV\profiles.txt            — "id|name|color" lines (the profile index)
 *   BrunoTV\<id>\stamp.txt          — epoch ms of the last remote write
 *   BrunoTV\<id>\prefs\<name>.txt   — serialized SharedPreferences
 *   BrunoTV\<id>\catalog\*          — catalog cache mirror (TSVs, playlist.m3u)
 *
 * Local storage keeps only the ACTIVE profile's data:
 *  - Switch out: push the outgoing profile to NAS, then wipe its local copy.
 *  - Switch in:  pull the profile's data from NAS before activating.
 *  - Any local change (account save, favorites, refresh…) pushes back to NAS.
 *
 * A per-profile stamp decides direction: remote newer → pull, local newer →
 * push. All failures are logged + swallowed — the app works NAS-less.
 */
object ProfileSync {

    private const val ROOT = "BrunoTV"
    private const val PREFS = "bruno_sync"
    private const val K_ENABLED = "enabled"
    private const val TAG = "ProfileSync"

    private var ctx: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val debouncers = ConcurrentHashMap<String, Job>()

    /** Human-readable last operation — shown in Settings. */
    val lastSync = mutableStateOf<String?>(null)

    var enabled: Boolean
        get() = ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getBoolean(K_ENABLED, true) ?: true
        set(v) {
            ctx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.edit()?.putBoolean(K_ENABLED, v)?.apply()
        }

    fun init(context: Context) {
        if (ctx == null) ctx = context.applicationContext
    }

    fun available(): Boolean = enabled && ctx != null && NasStore.configured()

    // ---------- per-profile file sets ----------

    private fun prefNames(id: String) = listOf(
        "bruno_account_$id", "bruno_ui_$id", "bruno_nas_$id",
        "bruno_osdb_$id", "favorites_$id",
    )

    private fun catalogDir(id: String) = File(ctx!!.filesDir, "catalog_$id")
    private fun stampFile(id: String) = File(ctx!!.filesDir, "syncstamp_$id")
    private fun remoteDir(id: String) = "$ROOT\\$id"
    private fun sp(name: String) = ctx!!.getSharedPreferences(name, Context.MODE_PRIVATE)

    // ---------- stamp / direction ----------

    /** "<remoteStamp>\n<localChangeMs>" — remote we mirror + our dirty time. */
    private fun localStamp(id: String): Pair<Long, Long> {
        val l = runCatching { stampFile(id).readText().lines() }.getOrNull()
        return (l?.getOrNull(0)?.trim()?.toLongOrNull() ?: 0L) to
            (l?.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L)
    }

    private fun writeLocalStamp(id: String, remote: Long, changed: Long) {
        runCatching { stampFile(id).writeText("$remote\n$changed") }
    }

    private fun remoteStamp(id: String): Long =
        NasStore.readBytes("${remoteDir(id)}\\stamp.txt")
            ?.let { runCatching { String(it).trim().toLong() }.getOrDefault(0L) } ?: -1L

    private fun markDirty(id: String) {
        val (remote, _) = localStamp(id)
        writeLocalStamp(id, remote, System.currentTimeMillis())
    }

    // ---------- prefs serialization ----------

    private fun esc(s: String) = s
        .replace("\\", "\\\\").replace("\n", "\\n")
        .replace("\t", "\\t").replace("\r", "\\r")

    private fun unesc(s: String): String {
        val b = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (s[++i]) {
                    'n' -> b.append('\n'); 't' -> b.append('\t')
                    'r' -> b.append('\r'); else -> b.append(s[i])
                }
            } else b.append(s[i])
            i++
        }
        return b.toString()
    }

    private fun serialize(map: Map<String, *>): String = buildString {
        for ((k, v) in map) when (v) {
            is String -> append("$k\ts\t${esc(v)}\n")
            is Int -> append("$k\ti\t$v\n")
            is Long -> append("$k\tl\t$v\n")
            is Float -> append("$k\tf\t$v\n")
            is Boolean -> append("$k\tb\t$v\n")
            is Set<*> -> append("$k\tS\t" +
                v.filterIsInstance<String>().joinToString("") { esc(it) } + "\n")
            else -> {}
        }
    }

    private fun applyTo(
        prefs: SharedPreferences, text: String, clearFirst: Boolean = true,
    ) {
        val e = prefs.edit()
        if (clearFirst) e.clear()
        text.lines().forEach { line ->
            if (line.isBlank()) return@forEach
            val p = line.split('\t')
            if (p.size < 3) return@forEach
            when (p[1]) {
                "s" -> e.putString(p[0], unesc(p[2]))
                "i" -> e.putInt(p[0], p[2].toIntOrNull() ?: 0)
                "l" -> e.putLong(p[0], p[2].toLongOrNull() ?: 0L)
                "f" -> e.putFloat(p[0], p[2].toFloatOrNull() ?: 0f)
                "b" -> e.putBoolean(p[0], p[2] == "true")
                "S" -> e.putStringSet(
                    p[0],
                    p[2].split("").filter { it.isNotEmpty() }.map { unesc(it) }.toSet(),
                )
            }
        }
        e.apply()
    }

    /** Resume keys owned by [id] — "p:<id>:*", plus unscoped legacy keys for
     *  the primary (first) profile. */
    private fun resumeKeysFor(id: String): (String) -> Boolean {
        val primary = ProfileStore.profiles.firstOrNull()?.id == id
        return { k -> k.startsWith("p:$id:") || (primary && !k.startsWith("p:")) }
    }

    // ---------- push / pull ----------

    private fun pushPrefsFile(id: String, name: String): Boolean =
        NasStore.writeFile(
            "${remoteDir(id)}\\prefs\\$name.txt",
            serialize(sp(name).all).toByteArray(),
        )

    private fun pushResume(id: String): Boolean {
        val own = resumeKeysFor(id)
        val mine = sp("resume_positions").all.filterKeys { k -> own(baseKey(k)) }
        return NasStore.writeFile(
            "${remoteDir(id)}\\prefs\\resume.txt",
            serialize(mine).toByteArray(),
        )
    }

    /** "p:<id>:vod:123:name" → "p:<id>:vod:123" — strip the field suffixes. */
    private fun baseKey(k: String): String =
        k.removeSuffix(":name").removeSuffix(":icon")
            .removeSuffix(":url").removeSuffix(":dur")

    private fun pushCatalog(id: String): Boolean {
        val dir = catalogDir(id)
        val local = dir.listFiles()?.filter { it.isFile }.orEmpty()
        var ok = true
        for (f in local) {
            ok = NasStore.writeFile(
                "${remoteDir(id)}\\catalog\\${f.name}", f.readBytes(),
            ) && ok
        }
        // Mirror: drop remote files that no longer exist locally.
        runCatching {
            val keep = local.map { it.name }.toSet()
            NasStore.list("${remoteDir(id)}\\catalog")
                .filter { !it.isDir && it.name !in keep }
                .forEach { NasStore.delete(it.relPath) }
        }
        return ok
    }

    /** Uploads everything for [id] when local data changed; writes the stamp. */
    private suspend fun pushLocked(id: String): Boolean = withContext(Dispatchers.IO) {
        val (remote, changed) = localStamp(id)
        if (changed <= remote && remoteStamp(id) >= 0) return@withContext true // in sync
        if (remoteStamp(id) < 0 && changed <= 0 && !catalogDir(id).exists() &&
            sp(prefNames(id)[0]).all.isEmpty()
        ) return@withContext true // nothing to upload yet
        var ok = prefNames(id).all { true } // touch to keep order
        prefNames(id).forEach { ok = pushPrefsFile(id, it) && ok }
        ok = pushResume(id) && ok
        ok = pushCatalog(id) && ok
        val now = System.currentTimeMillis()
        if (ok) {
            NasStore.writeFile("${remoteDir(id)}\\stamp.txt", now.toString().toByteArray())
            writeLocalStamp(id, now, 0)
            lastSync.value = "pushed ${profileName(id)} · ${now.timeStr()}"
        } else {
            lastSync.value = "push failed (${profileName(id)})"
        }
        Log.i(TAG, "push $id ok=$ok")
        ok
    }

    private fun profileName(id: String) =
        ProfileStore.profiles.firstOrNull { it.id == id }?.name ?: id

    private fun Long.timeStr() =
        java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(java.util.Date(this))

    /** Downloads prefs + catalog for [id] when the remote is newer. */
    private suspend fun pullLocked(id: String): Boolean = withContext(Dispatchers.IO) {
        val remote = remoteStamp(id)
        if (remote < 0) return@withContext true   // nothing on NAS — fine
        val (synced, changed) = localStamp(id)
        if (remote <= synced && changed == 0L) return@withContext true // already current
        var ok = true
        // Prefs (each file is serialized <name>.txt → SharedPreferences <name>)
        runCatching {
            NasStore.list("${remoteDir(id)}\\prefs").forEach { e ->
                if (e.isDir || !e.name.endsWith(".txt")) return@forEach
                val name = e.name.removeSuffix(".txt")
                val bytes = NasStore.readBytes(e.relPath) ?: return@forEach
                val text = String(bytes)
                if (name == "resume") {
                    val own = resumeKeysFor(id)
                    // Drop this profile's local keys, then apply the remote set.
                    val p = sp("resume_positions")
                    val edit = p.edit()
                    p.all.keys.filter { own(baseKey(it)) }.forEach { edit.remove(it) }
                    edit.apply()
                    applyTo(p, text, clearFirst = false)
                    ResumeStore.reload(ctx!!)
                } else if (name in prefNames(id)) {
                    applyTo(sp(name), text)
                    if (name.startsWith("bruno_nas_")) NasStore.close()
                }
            }
        }.onFailure { ok = false; Log.w(TAG, "pull prefs", it) }
        // Catalog mirror — replace the local dir wholesale.
        runCatching {
            val remoteFiles = NasStore.list("${remoteDir(id)}\\catalog")
            if (remoteFiles.isNotEmpty()) {
                val dir = catalogDir(id)
                dir.listFiles()?.forEach { it.delete() }
                dir.mkdirs()
                remoteFiles.filter { !it.isDir }.forEach { e ->
                    ok = NasStore.copyToLocal(e.relPath, File(dir, e.name)) && ok
                }
            }
        }.onFailure { ok = false; Log.w(TAG, "pull catalog", it) }
        if (ok) {
            writeLocalStamp(id, remote, 0)
            lastSync.value = "pulled ${profileName(id)} · ${System.currentTimeMillis().timeStr()}"
        } else {
            lastSync.value = "pull failed (${profileName(id)})"
        }
        Log.i(TAG, "pull $id ok=$ok")
        ok
    }

    /** Removes [id]'s local copy — called after a successful push on switch-out,
     *  so only the active profile occupies local storage. */
    private fun pruneLocal(id: String) {
        runCatching { catalogDir(id).deleteRecursively() }
        prefNames(id).forEach { sp(it).edit().clear().apply() }
        val own = resumeKeysFor(id)
        val p = sp("resume_positions")
        val edit = p.edit()
        p.all.keys.filter { own(baseKey(it)) }.forEach { edit.remove(it) }
        edit.apply()
        stampFile(id).delete()
        Log.i(TAG, "pruned local $id")
    }

    // ---------- public API ----------

    /** Switch the active profile via NAS: push outgoing → pull incoming →
     *  activate → drop the outgoing profile's local copy. Suspend (network). */
    suspend fun switchTo(id: String) {
        val from = ProfileStore.activeId.value
        if (!available() || from == id) {
            ProfileStore.setActive(id)
            return
        }
        var pushedFrom = true
        mutex.withLock {
            if (from != null) {
                lastSync.value = "syncing…"
                pushedFrom = pushLocked(from)
            }
            pullLocked(id)
        }
        ProfileStore.setActive(id)
        // Keep only the active profile locally — but never lose unsynced data.
        if (from != null && pushedFrom) pruneLocal(from)
    }

    /** App start: merge the remote profile index, then refresh the active
     *  profile's data if another device changed it. */
    suspend fun startupSync() {
        if (!available()) return
        mutex.withLock {
            // --- profile index ---
            val remoteIdx = NasStore.readBytes("$ROOT\\profiles.txt")
                ?.let { String(it) }
            if (remoteIdx != null) {
                val remote = remoteIdx.lines().filter { it.isNotBlank() }
                    .mapNotNull { l ->
                        val s = l.split('|')
                        if (s.size >= 2) Profile(
                            s[0], s[1], s.getOrElse(2) { "0" }.toIntOrNull() ?: 0,
                        ) else null
                    }
                if (ProfileStore.mergeRemote(remote)) pushIndexLocked()
            } else {
                pushIndexLocked()   // first device seeds the NAS
            }
            // --- active profile data (pull if remote is newer) ---
            ProfileStore.activeId.value?.let { pullLocked(it) }
            // --- seed every profile that has no remote copy yet ---
            ProfileStore.profiles.forEach { p ->
                if (remoteStamp(p.id) < 0) {
                    Log.i(TAG, "seeding ${p.id} to NAS")
                    pushLocked(p.id)
                }
            }
        }
        // Data may have been replaced under the running UI — force reload.
        XtreamRepository.onProfileChanged()
        ResumeStore.reload(ctx!!)
        FavoritesStore.reload(ctx!!)
    }

    private fun pushIndexLocked() {
        val body = ProfileStore.profiles
            .joinToString("\n") { "${it.id}|${it.name}|${it.colorIdx}" }
        if (NasStore.writeFile("$ROOT\\profiles.txt", body.toByteArray())) {
            lastSync.value = "index synced · ${System.currentTimeMillis().timeStr()}"
        }
    }

    /** The profile list changed — push the new index. */
    fun indexChanged() {
        if (!available()) return
        scope.launch { mutex.withLock { pushIndexLocked() } }
    }

    /** [id] was deleted — drop its NAS folder + push the trimmed index. */
    fun profileRemoved(id: String) {
        if (!available()) return
        scope.launch {
            mutex.withLock {
                NasStore.deleteTree(remoteDir(id))
                pushIndexLocked()
            }
        }
    }

    /** A prefs file for the active profile changed — debounced push of just
     *  that file (keeps NAS current without rewriting the catalog). */
    fun prefsChanged(prefName: String, debounceMs: Long = 1_500) {
        val id = ProfileStore.activeId.value ?: return
        if (!available()) return
        markDirty(id)
        debouncers[prefName]?.cancel()
        debouncers[prefName] = scope.launch {
            delay(debounceMs)
            mutex.withLock {
                if (prefName == "resume_positions") pushResume(id)
                else pushPrefsFile(id, prefName)
                val now = System.currentTimeMillis()
                NasStore.writeFile(
                    "${remoteDir(id)}\\stamp.txt", now.toString().toByteArray(),
                )
                writeLocalStamp(id, now, 0)
                lastSync.value = "saved · ${now.timeStr()}"
            }
        }
    }

    /** Resume positions change constantly during playback — long debounce. */
    fun resumeChanged() = prefsChanged("resume_positions", debounceMs = 20_000)

    /** A catalog refresh wrote new disk files — upload the mirror. */
    fun catalogChanged() {
        val id = ProfileStore.activeId.value ?: return
        if (!available()) return
        markDirty(id)
        debouncers["catalog"]?.cancel()
        debouncers["catalog"] = scope.launch {
            delay(2_000)
            mutex.withLock { pushLocked(id) }
        }
    }
}
