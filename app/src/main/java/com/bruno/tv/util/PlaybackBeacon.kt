package com.bruno.tv.util

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.bruno.tv.BuildConfig

/**
 * Tells the TV launcher overlay when Bruno TV is playing content (internal
 * player or an external player like MX Player), so it can show the BRUNO TV
 * watermark only during playback.
 *
 * Internal player: the overlay is pulse-driven — each broadcast extends its
 * ~5s TTL, and [pulse] is called on every D-pad/key press in PlayerScreen, so
 * the watermark flashes on for 5s per interaction and fades when idle.
 *
 * External player: Bruno can't see MX Player's keys, so a 3s heartbeat keeps
 * the watermark on for the whole external session. If the app dies mid-play
 * the overlay expires the flag on its own.
 */
object PlaybackBeacon {
    // Companion overlay app — set launcher.package in local.properties when
    // the launcher ships under a different package name.
    private val TARGET = BuildConfig.LAUNCHER_PACKAGE
    private val ACTION = "$TARGET.BRUNO_PLAYBACK"
    private const val HEARTBEAT_MS = 3_000L

    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var internal = false
    private var external = false
    private var beating = false

    // Only external playback needs the periodic heartbeat; internal is pulsed
    // per key press.
    private val heartbeat = object : Runnable {
        override fun run() {
            if (!external) { beating = false; return }
            send()
            handler.postDelayed(this, HEARTBEAT_MS)
        }
    }

    @JvmStatic fun setInternal(context: Context, on: Boolean) = update(context) { internal = on }
    @JvmStatic fun setExternal(context: Context, on: Boolean) = update(context) { external = on }

    /** Flash the watermark (~5s) — call on any key press during playback. */
    @JvmStatic
    fun pulse(context: Context) {
        app = context.applicationContext
        if (internal || external) send()
    }

    private fun update(context: Context, change: () -> Unit) {
        app = context.applicationContext
        change()
        if (internal || external) {
            send()   // show immediately when playback starts
            if (external && !beating) {
                beating = true
                handler.post(heartbeat)
            }
        } else {
            handler.removeCallbacks(heartbeat)
            beating = false
            send()   // send the "off" once
        }
    }

    private fun send() {
        val ctx = app ?: return
        runCatching {
            ctx.sendBroadcast(
                Intent(ACTION).setPackage(TARGET).putExtra("playing", internal || external),
            )
        }
    }
}
