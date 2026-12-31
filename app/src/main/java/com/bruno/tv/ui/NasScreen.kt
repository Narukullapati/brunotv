package com.bruno.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Text
import com.bruno.tv.data.NasStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** File extensions treated as playable video. */
private val VIDEO_EXTS = setOf(
    "mp4", "mkv", "avi", "ts", "m2ts", "m4v", "mov", "wmv",
    "webm", "mpg", "mpeg", "flv", "vob", "3gp", "m3u8",
)
private val SUB_EXTS = setOf("srt", "vtt", "ass", "ssa", "sub")
private val AUDIO_EXTS = setOf("mp3", "aac", "flac", "wav", "m4a", "ogg", "opus", "wma")
private val IMG_EXTS = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp")
private val DOC_EXTS = setOf("txt", "nfo", "md", "pdf")

/** Explorer-style icon + type label for a file name. */
private fun fileKind(name: String): Pair<String, String> {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        ext in VIDEO_EXTS -> "🎬" to "${ext.uppercase()} video"
        ext in SUB_EXTS -> "📄" to "${ext.uppercase()} subtitle"
        ext in AUDIO_EXTS -> "🎵" to "${ext.uppercase()} audio"
        ext in IMG_EXTS -> "🖼" to "${ext.uppercase()} image"
        ext in DOC_EXTS -> "📄" to "${ext.uppercase()} doc"
        ext == "apk" -> "📦" to "Android app"
        ext in setOf("zip", "rar", "7z") -> "🗜" to "Archive"
        else -> "📄" to if (ext.isBlank()) "File" else "${ext.uppercase()} file"
    }
}

private fun fmtNasSize(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toFloat())
    b >= 1L shl 20 -> "%.1f MB".format(b / (1L shl 20).toFloat())
    b >= 1L shl 10 -> "%.0f KB".format(b / (1L shl 10).toFloat())
    else -> "$b B"
}

private fun fmtNasDate(ms: Long): String =
    if (ms <= 0) "—" else SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(ms))

/**
 * Directory listing shared by the explorer screen and the pick dialog —
 * loads [path] off the main thread and retries once at the share root.
 */
private class BrowserState {
    var path by mutableStateOf("")
    var entries by mutableStateOf<List<NasStore.NasEntry>?>(null)
    var error by mutableStateOf<String?>(null)
    private var fellBack = false

    suspend fun load() {
        entries = null; error = null
        val res = withContext(Dispatchers.IO) { runCatching { NasStore.list(path) } }
        res.onSuccess { entries = it }.onFailure {
            if (!fellBack && path.isNotEmpty()) {
                fellBack = true
                path = ""
            } else {
                error = NasStore.lastError ?: it.message ?: "can't reach the share"
                entries = emptyList()
                NasStore.close()
            }
        }
    }

    fun up() {
        if (path.isNotEmpty()) path = path.substringBeforeLast('\\', "")
    }
}

// ------------------------------------------------------------------
// Explorer screen
// ------------------------------------------------------------------

/** Full-screen NAS browser — Windows-Explorer-style two-pane layout. */
@Composable
internal fun NasScreen(onPlayFile: (NasStore.NasEntry) -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 18.dp)) {
        Text(
            "NAS — Shared Folder", fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold, color = Color.White,
        )
        Spacer(Modifier.height(4.dp))
        if (!NasStore.configured()) {
            Text(
                "No share configured — open ⚙ Settings → Network share (NAS) " +
                    "and enter your server, share and login.",
                fontSize = 14.sp, color = HisaMuted,
            )
        } else {
            NasExplorer(onPlayFile)
        }
    }
}

@Composable
private fun NasExplorer(onPlayFile: (NasStore.NasEntry) -> Unit) {
    val st = remember { BrowserState() }
    var roots by remember { mutableStateOf<List<NasStore.NasEntry>>(emptyList()) }
    var focused by remember { mutableStateOf<NasStore.NasEntry?>(null) }
    val rowFr = remember { FocusRequester() }

    LaunchedEffect(st.path) { st.load() }
    LaunchedEffect(Unit) {
        roots = runCatching {
            withContext(Dispatchers.IO) { NasStore.list("").filter { it.isDir } }
        }.getOrDefault(emptyList())
    }
    // Return focus to the first row after each folder change.
    LaunchedEffect(st.entries, st.error) {
        if (st.entries != null) {
            kotlinx.coroutines.delay(80)
            runCatching { rowFr.requestFocus() }
        }
    }
    // BACK inside a folder goes up one level; at root it exits the screen.
    BackHandler(enabled = st.path.isNotEmpty()) { st.up() }

    Row(Modifier.fillMaxSize()) {
        // ---- sidebar: quick access + top-level folders ----
        Column(
            Modifier
                .width(196.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
        ) {
            Text(
                "QUICK ACCESS", fontSize = 11.sp, color = HisaMuted,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
            SideItem("🖥", "Share root", sel = st.path.isEmpty()) { st.path = "" }
            SideItem(
                "📄", "Subtitles", sel = st.path == NasStore.subDir,
            ) { st.path = NasStore.subDir }
            if (roots.isNotEmpty()) {
                Text(
                    "FOLDERS", fontSize = 11.sp, color = HisaMuted,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
                )
                roots.forEach { r ->
                    SideItem(
                        "📁", r.name,
                        sel = st.path == r.relPath ||
                            st.path.startsWith(r.relPath + "\\"),
                    ) { st.path = r.relPath }
                }
            }
        }

        Spacer(Modifier.width(14.dp))

        // ---- main pane ----
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Breadcrumbs(st.path) { st.path = it }
            Spacer(Modifier.height(6.dp))
            // column headers — Explorer "Details" view
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.width(30.dp))
                Text(
                    "Name", fontSize = 11.sp, color = HisaMuted,
                    modifier = Modifier.weight(1f),
                )
                Text("Type", fontSize = 11.sp, color = HisaMuted, modifier = Modifier.width(96.dp))
                Text("Size", fontSize = 11.sp, color = HisaMuted, modifier = Modifier.width(76.dp))
                Text("Modified", fontSize = 11.sp, color = HisaMuted, modifier = Modifier.width(96.dp))
            }
            when {
                st.entries == null && st.error == null -> Text(
                    "Loading…", fontSize = 13.sp, color = HisaMuted,
                    modifier = Modifier.padding(12.dp),
                )
                st.error != null -> Text(
                    "NAS error: ${st.error}", fontSize = 13.sp, color = Color(0xFFEF9A9A),
                    modifier = Modifier.padding(12.dp),
                )
                else -> {
                    val shown = st.entries.orEmpty().filter { it.isDir }
                    val files = st.entries.orEmpty().filter { !it.isDir }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        if (st.path.isNotEmpty()) {
                            item("..") {
                                ExplorerRow(
                                    "⬅", "..", "Up one level", "", "",
                                    fr = rowFr, dim = false,
                                    onFocus = { focused = null },
                                    onClick = { st.up() },
                                )
                            }
                        }
                        var firstRow = st.path.isEmpty()
                        items(shown, key = { "d:" + it.relPath }) { e ->
                            ExplorerRow(
                                "📁", e.name, "File folder", "",
                                fmtNasDate(e.modifiedMs),
                                fr = if (firstRow) rowFr else null,
                                dim = false,
                                onFocus = { focused = e },
                                onClick = { st.path = e.relPath },
                            )
                            firstRow = false
                        }
                        items(files, key = { "f:" + it.relPath }) { e ->
                            val (icon, kind) = fileKind(e.name)
                            val playable = e.name.substringAfterLast('.', "")
                                .lowercase() in VIDEO_EXTS
                            ExplorerRow(
                                icon, e.name, kind, fmtNasSize(e.size),
                                fmtNasDate(e.modifiedMs),
                                fr = if (firstRow) rowFr else null,
                                dim = !playable,
                                onFocus = { focused = e },
                                onClick = { if (playable) onPlayFile(e) },
                            )
                            firstRow = false
                        }
                        if (shown.isEmpty() && files.isEmpty() && st.path.isEmpty()) {
                            item("empty") {
                                Text(
                                    "Folder is empty", fontSize = 13.sp, color = HisaMuted,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                    }
                }
            }
            // status bar
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val n = st.entries?.size ?: 0
                Text(
                    "$n object(s)", fontSize = 11.sp, color = HisaMuted,
                    modifier = Modifier.width(90.dp),
                )
                Text(
                    focused?.let { f ->
                        f.name + if (f.isDir) "" else "  ·  " + fmtNasSize(f.size)
                    }.orEmpty(),
                    fontSize = 11.sp, color = Color.White.copy(alpha = 0.8f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "OK = open · BACK = up", fontSize = 11.sp, color = HisaMuted,
                )
            }
        }
    }
}

@Composable
private fun Breadcrumbs(path: String, onJump: (String) -> Unit) {
    val segs = if (path.isEmpty()) emptyList() else path.split('\\')
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "🖥", fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp),
        )
        Crumb("\\\\${NasStore.host}\\${NasStore.share}", sel = path.isEmpty()) { onJump("") }
        segs.forEachIndexed { i, s ->
            Text("›", fontSize = 14.sp, color = HisaMuted, modifier = Modifier.padding(horizontal = 2.dp))
            val target = segs.subList(0, i + 1).joinToString("\\")
            Crumb(s, sel = i == segs.lastIndex) { onJump(target) }
        }
    }
}

@Composable
private fun Crumb(label: String, sel: Boolean, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    Text(
        label, fontSize = 12.sp,
        color = if (sel) Color.White else HisaMuted,
        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .onFocusChanged { f = it.isFocused }
            .background(if (f) HisaFocus else Color.Transparent)
            .clickable { onClick() }
            .focusable()
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun SideItem(icon: String, label: String, sel: Boolean, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .onFocusChanged { f = it.isFocused }
            .background(
                if (f) HisaFocus
                else if (sel) Color.White.copy(alpha = 0.10f)
                else Color.Transparent,
            )
            .clickable { onClick() }
            .focusable()
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 14.sp, modifier = Modifier.width(26.dp))
        Text(
            label, fontSize = 13.sp,
            color = if (sel) Color.White else Color.White.copy(alpha = 0.8f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ExplorerRow(
    icon: String, name: String, kind: String, size: String, date: String,
    fr: FocusRequester?, dim: Boolean,
    onFocus: () -> Unit, onClick: () -> Unit,
) {
    var f by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
            .onFocusChanged { f = it.isFocused; if (f) onFocus() }
            .background(if (f) HisaFocus else Color.Transparent)
            .clickable { onClick() }
            .focusable()
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (dim) 0.45f else 1f
        Text(icon, fontSize = 15.sp, modifier = Modifier.width(30.dp))
        Text(
            name, fontSize = 14.sp, color = Color.White.copy(alpha = alpha),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            kind, fontSize = 11.sp, color = HisaMuted,
            modifier = Modifier.width(96.dp), maxLines = 1,
        )
        Text(
            size, fontSize = 11.sp, color = HisaMuted,
            modifier = Modifier.width(76.dp), maxLines = 1,
        )
        Text(
            date, fontSize = 11.sp, color = HisaMuted,
            modifier = Modifier.width(96.dp), maxLines = 1,
        )
    }
}

// ------------------------------------------------------------------
// Simple list variant — used by the subtitle pick dialog
// ------------------------------------------------------------------

/**
 * Compact share-directory listing — ".." row first, then folders,
 * then files whose extension is in [fileExts].
 */
@Composable
internal fun NasBrowserList(
    startPath: String,
    fileExts: Set<String>,
    fileIcon: String,
    fr: FocusRequester? = null,
    modifier: Modifier = Modifier,
    onPickFile: (NasStore.NasEntry) -> Unit,
) {
    val st = remember { BrowserState().also { it.path = startPath } }

    LaunchedEffect(st.path) { st.load() }

    Column(modifier) {
        Text(
            "\\\\${NasStore.host}\\${NasStore.share}" +
                if (st.path.isEmpty()) "" else "\\${st.path}",
            fontSize = 12.sp, color = HisaMuted, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
        when {
            st.entries == null && st.error == null -> Text(
                "Loading…", fontSize = 13.sp, color = HisaMuted,
                modifier = Modifier.padding(12.dp),
            )
            st.error != null -> Text(
                "NAS error: ${st.error}", fontSize = 13.sp, color = Color(0xFFEF9A9A),
                modifier = Modifier.padding(12.dp),
            )
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (st.path.isNotEmpty()) {
                    item("..") {
                        NasRow("⬅", "..", "up one level", fr = null) { st.up() }
                    }
                }
                val shown = st.entries.orEmpty().filter {
                    it.isDir || it.name.substringAfterLast('.', "").lowercase() in fileExts
                }
                if (shown.isEmpty() && st.path.isEmpty()) {
                    item("empty") {
                        Text(
                            "Folder is empty", fontSize = 13.sp, color = HisaMuted,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                items(shown, key = { it.relPath }) { e ->
                    NasRow(
                        if (e.isDir) "📁" else fileIcon, e.name,
                        if (e.isDir) "folder" else fmtNasSize(e.size),
                        fr = if (fr != null && e == shown.first()) fr else null,
                    ) {
                        if (e.isDir) st.path = e.relPath else onPickFile(e)
                    }
                }
            }
        }
    }
}

@Composable
private fun NasRow(icon: String, name: String, meta: String, fr: FocusRequester?, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (fr != null) Modifier.focusRequester(fr) else Modifier)
            .onFocusChanged { f = it.isFocused }
            .background(if (f) HisaFocus else Color.Transparent)
            .clickable { onClick() }
            .focusable()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icon, fontSize = 15.sp, modifier = Modifier.width(28.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name, fontSize = 14.sp, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(meta, fontSize = 11.sp, color = HisaMuted)
    }
}

/** NAS subtitle picker — opens inside the player's CC dialog. */
@Composable
internal fun NasPickDialog(onPick: (NasStore.NasEntry) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .width(560.dp)
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(HisaTile)
                .padding(22.dp),
        ) {
            Text(
                "Subtitles on NAS", fontSize = 18.sp,
                fontWeight = FontWeight.Bold, color = Color.White,
            )
            NasBrowserList(
                startPath = NasStore.subDir,
                fileExts = SUB_EXTS,
                fileIcon = "📄",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                onPickFile = onPick,
            )
        }
    }
}
