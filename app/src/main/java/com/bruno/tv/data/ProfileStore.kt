package com.bruno.tv.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

data class Profile(val id: String, val name: String, val colorIdx: Int)

/** Viewer profiles — Netflix-style. The active profile namespaces resume keys. */
object ProfileStore {
    private const val PREFS = "bruno_profiles"
    private var appCtx: Context? = null

    val profiles = mutableStateListOf<Profile>()
    val activeId = mutableStateOf<String?>(null)

    val PALETTE = listOf(
        0xFFE53935, 0xFF1E88E5, 0xFF43A047, 0xFFFDD835, 0xFF8E24AA, 0xFFFF7043,
    )

    fun init(context: Context) {
        if (appCtx != null) return
        appCtx = context.applicationContext
        val p = prefs()
        p.getString("list", "").orEmpty().lines()
            .filter { it.isNotBlank() }
            .forEach { line ->
                val s = line.split('|')
                if (s.size >= 2) {
                    profiles += Profile(s[0], s[1], s.getOrElse(2) { "0" }.toIntOrNull() ?: 0)
                }
            }
        activeId.value = p.getString("active", null)
        if (profiles.isEmpty()) add("Home")
        if (profiles.none { it.id == activeId.value }) {
            activeId.value = profiles.first().id
            persist()
        }
    }

    private fun prefs() = appCtx!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun persist() {
        prefs().edit()
            .putString("list", profiles.joinToString("\n") { "${it.id}|${it.name}|${it.colorIdx}" })
            .putString("active", activeId.value)
            .apply()
        runCatching { ProfileSync.indexChanged() }
    }

    /** Merge a remote profile index (NAS canonical): remote-only profiles are
     *  added, shared ids take the remote name/color. Returns true when the
     *  local list changed (caller pushes the merged index back). */
    fun mergeRemote(remote: List<Profile>): Boolean {
        var changed = false
        remote.forEach { r ->
            val i = profiles.indexOfFirst { it.id == r.id }
            if (i < 0) {
                profiles += r
                changed = true
            } else if (profiles[i].name != r.name || profiles[i].colorIdx != r.colorIdx) {
                profiles[i] = profiles[i].copy(name = r.name, colorIdx = r.colorIdx)
                changed = true
            }
        }
        if (profiles.none { it.id == activeId.value }) {
            activeId.value = profiles.firstOrNull()?.id
        }
        if (changed) persist()
        return changed || remote.size != profiles.size
    }

    fun add(name: String): Profile {
        val p = Profile(
            "u" + System.currentTimeMillis(),
            name.trim().ifBlank { "User" },
            profiles.size % PALETTE.size,
        )
        profiles += p
        if (profiles.size == 1) activeId.value = p.id
        persist()
        return p
    }

    fun rename(id: String, name: String) {
        val i = profiles.indexOfFirst { it.id == id }
        if (i >= 0) {
            profiles[i] = profiles[i].copy(name = name.trim().ifBlank { profiles[i].name })
            persist()
        }
    }

    fun remove(id: String) {
        if (profiles.size <= 1) return   // always keep at least one profile
        profiles.removeAll { it.id == id }
        if (activeId.value == id) activeId.value = profiles.firstOrNull()?.id
        persist()
        runCatching { ProfileSync.profileRemoved(id) }
    }

    fun setActive(id: String) {
        if (profiles.any { it.id == id } && activeId.value != id) {
            activeId.value = id
            persist()
            XtreamRepository.onProfileChanged()
            SubtitleRepository.onProfileChanged()
        }
    }

    fun active(): Profile? = profiles.firstOrNull { it.id == activeId.value }

    /** Prefix a resume key with the active profile (per-profile Continue Watching). */
    fun scope(key: String): String = activeId.value?.let { "p:$it:$key" } ?: key

    /** Whether a stored resume key belongs to the active profile.
     *  Unscoped legacy keys (pre-profile saves) belong to the primary profile. */
    fun matches(key: String): Boolean =
        if (key.startsWith("p:")) key.startsWith("p:${activeId.value}:")
        else activeId.value == profiles.firstOrNull()?.id
}
