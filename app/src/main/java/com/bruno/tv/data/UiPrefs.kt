package com.bruno.tv.data

import android.content.Context

/** Small UI preferences — logo animation on/off etc. Scoped per profile. */
object UiPrefs {
    private const val FILE = "bruno_ui"
    private const val K_ANIM = "logo_anim"

    private var appCtx: Context? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        // One-time migration of the pre-profile settings file.
        val legacy = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val cur = sp()
        if (!cur.contains(K_ANIM) && legacy.contains(K_ANIM)) {
            cur.edit().putBoolean(K_ANIM, legacy.getBoolean(K_ANIM, true)).apply()
        }
    }

    private fun sp() = appCtx!!.getSharedPreferences(
        FILE + "_" + (ProfileStore.activeId.value ?: "default"), Context.MODE_PRIVATE,
    )

    var animEnabled: Boolean
        get() = sp().getBoolean(K_ANIM, true)
        set(v) { sp().edit().putBoolean(K_ANIM, v).apply() }
}
