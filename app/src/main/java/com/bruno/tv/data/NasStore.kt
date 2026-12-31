package com.bruno.tv.data

import android.content.Context
import android.util.Log
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File as SmbFile
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * Local network share (SMB/NAS) client — browse \\host\share, stream files,
 * and keep downloaded subtitles in a shared "subs" folder.
 *
 * Paths are relative to the share root and always use '\' separators.
 * All calls block — use from a background thread only.
 */
object NasStore {

    private const val FILE = "bruno_nas"
    private var appCtx: Context? = null

    /** One browsable entry inside a share directory. */
    data class NasEntry(
        val name: String, val relPath: String, val isDir: Boolean,
        val size: Long, val modifiedMs: Long = 0L,
    )

    /** Last SMB failure — surfaced in Settings and the browser. */
    var lastError: String? = null
        private set

    fun init(context: Context) {
        if (appCtx == null) appCtx = context.applicationContext
    }

    private fun sp() = appCtx!!.getSharedPreferences(
        FILE + "_" + (ProfileStore.activeId.value ?: "default"), Context.MODE_PRIVATE,
    )

    var host: String
        get() = sp().getString("host", "").orEmpty()
        set(v) = save("host", v.trim().removePrefix("\\\\").removeSuffix("\\"))
    var share: String
        get() = sp().getString("share", "").orEmpty()
        set(v) = save("share", v.trim().removeSuffix("\\"))
    var user: String
        get() = sp().getString("user", "").orEmpty()
        set(v) = save("user", v.trim())
    var pass: String
        get() = sp().getString("pass", "").orEmpty()
        set(v) = save("pass", v)
    var domain: String
        get() = sp().getString("domain", "").orEmpty()
        set(v) = save("domain", v.trim())

    /** Folder inside the share where subtitle files live ("subs" by default). */
    var subDir: String
        get() = sp().getString("subdir", "subs").orEmpty()
        set(v) = save("subdir", v.trim().replace('/', '\\').removePrefix("\\").removeSuffix("\\"))

    private fun save(k: String, v: String) {
        sp().edit().putString(k, v).apply()
        close()   // credentials changed → drop the cached session
        ProfileSync.prefsChanged(
            FILE + "_" + (ProfileStore.activeId.value ?: "default"),
        )
    }

    fun configured(): Boolean = host.isNotBlank() && share.isNotBlank()

    /** smb:// URL for a share-relative path — played via SmbDataSource. */
    fun smbUrl(relPath: String) = "smb://$host/$share/$relPath"

    // ---------- session ----------

    private var client: SMBClient? = null
    private var disk: DiskShare? = null

    @Synchronized
    fun disk(): DiskShare {
        disk?.let { if (runCatching { it.isConnected }.getOrDefault(false)) return it }
        close()
        val cfg = SmbConfig.builder()
            .withTimeout(10, TimeUnit.SECONDS)
            .withSoTimeout(15, TimeUnit.SECONDS)
            .build()
        val c = SMBClient(cfg)
        val auth = if (user.isBlank()) {
            AuthenticationContext.guest()
        } else {
            AuthenticationContext(user, pass.toCharArray(), domain.ifBlank { null })
        }
        val d = c.connect(host).authenticate(auth).connectShare(share) as DiskShare
        client = c; disk = d
        return d
    }

    @Synchronized
    fun close() {
        runCatching { disk?.close() }
        runCatching { client?.close() }
        disk = null; client = null
    }

    /** Runs [block] on a live share — reconnects and retries once on a stale session. */
    private fun <T> withDisk(block: (DiskShare) -> T): T {
        try {
            return block(disk())
        } catch (t: Throwable) {
            close()
            return block(disk())
        }
    }

    // ---------- operations ----------

    /** Child entries of [relPath] ("" = share root), dirs first, name-sorted. */
    fun list(relPath: String): List<NasEntry> = withDisk { d ->
        val raw = if (relPath.isEmpty()) d.list("") else d.list(relPath)
        raw
            .filter { it.fileName != "." && it.fileName != ".." }
            .map { info ->
                val dir = info.fileAttributes.toLong() and
                    FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value.toLong() != 0L
                NasEntry(
                    name = info.fileName,
                    relPath = if (relPath.isEmpty()) info.fileName else "$relPath\\${info.fileName}",
                    isDir = dir,
                    size = info.endOfFile,
                    modifiedMs = runCatching {
                        info.lastWriteTime.toDate().time
                    }.getOrDefault(0L),
                )
            }
            .sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
    }

    /** Opens [relPath] for reading — caller closes. */
    fun openRead(relPath: String): SmbFile = withDisk { it.openFile(
        relPath,
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        SMB2ShareAccess.ALL,
        SMB2CreateDisposition.FILE_OPEN,
        null,
    ) }

    fun sizeOf(f: SmbFile): Long = f.fileInformation.standardInformation.endOfFile

    /** Copies a share file into [dest]; returns true on success. */
    fun copyToLocal(relPath: String, dest: java.io.File): Boolean = runCatching {
        dest.parentFile?.mkdirs()
        openRead(relPath).use { f ->
            f.inputStream.use { input ->
                dest.outputStream().use { input.copyTo(it) }
            }
        }
        dest.length() > 0
    }.onFailure { lastError = it.message; Log.w("NasStore", "copy failed", it) }
        .getOrDefault(false)

    /** Reads a whole share file; null when missing/failed. */
    fun readBytes(relPath: String): ByteArray? = runCatching {
        openRead(relPath).use { f -> f.inputStream.use { it.readBytes() } }
    }.onFailure { lastError = it.message }.getOrNull()

    /** True when [relPath] exists (file or folder). */
    fun exists(relPath: String): Boolean = withDisk { d ->
        runCatching { d.fileExists(relPath) }.getOrDefault(false) ||
            runCatching { d.folderExists(relPath) }.getOrDefault(false)
    }

    /** Deletes a single file; no-op when missing. */
    fun delete(relPath: String): Boolean = runCatching {
        withDisk { d -> if (d.fileExists(relPath)) d.rm(relPath) }
        true
    }.onFailure { lastError = it.message }.getOrDefault(false)

    /** Deletes [relPath] recursively (files + subdirs). */
    fun deleteTree(relPath: String) {
        runCatching {
            withDisk { d ->
                if (!d.folderExists(relPath)) return@withDisk
                for (e in list(relPath)) {
                    if (e.isDir) deleteTree(e.relPath) else runCatching { d.rm(e.relPath) }
                }
                runCatching { d.rmdir(relPath, false) }
            }
        }.onFailure { lastError = it.message }
    }

    /** Writes [bytes] to [relPath] on the share, creating parent dirs. */
    fun writeFile(relPath: String, bytes: ByteArray): Boolean = runCatching {
        withDisk { d ->
            ensureDirs(d, relPath.substringBeforeLast('\\', ""))
            d.openFile(
                relPath,
                EnumSet.of(AccessMask.GENERIC_WRITE),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                null,
            ).use { f -> f.write(bytes, 0, 0, bytes.size) }
        }
        true
    }.onFailure { lastError = it.message; Log.w("NasStore", "write failed", it) }
        .getOrDefault(false)

    private fun ensureDirs(d: DiskShare, relPath: String) {
        if (relPath.isBlank()) return
        var cur = ""
        for (part in relPath.split('\\')) {
            cur = if (cur.isEmpty()) part else "$cur\\$part"
            if (!d.folderExists(cur)) d.mkdir(cur)
        }
    }

    /** Saves a downloaded subtitle into the share's subs folder. */
    fun saveSub(fileName: String, bytes: ByteArray) {
        if (!configured()) return
        val safe = fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        writeFile("$subDir\\$safe", bytes)
    }

    /**
     * Finds a subtitle on the share for [wantTitle]: a file under [subDir]
     * whose normalized name contains the normalized title (or vice versa).
     */
    fun findSub(wantTitle: String): String? {
        if (!configured() || wantTitle.isBlank()) return null
        val exts = setOf("srt", "vtt", "ass", "ssa", "sub")
        fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        val want = norm(wantTitle)
        return runCatching {
            list(subDir).firstOrNull { e ->
                !e.isDir &&
                    e.name.substringAfterLast('.', "").lowercase() in exts &&
                    norm(e.name.substringBeforeLast('.')).let { n ->
                        n.isNotEmpty() && (want.contains(n) || n.contains(want))
                    }
            }?.relPath
        }.onFailure { lastError = it.message }.getOrNull()
    }

    /** Quick connectivity probe for the Settings screen. */
    fun testConnection(): String = try {
        val n = list("").size
        "connected — $n item(s) in \\\\$host\\$share"
    } catch (t: Throwable) {
        lastError = t.message
        "failed: ${t.message ?: t.javaClass.simpleName}"
    }
}
