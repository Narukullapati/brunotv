package com.bruno.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.bruno.tv.data.XtreamRepository
import com.bruno.tv.ui.HisaApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.bruno.tv.data.ProfileStore.init(this)
        XtreamRepository.init(this)
        com.bruno.tv.data.SubtitleRepository.init(this)
        com.bruno.tv.data.UiPrefs.init(this)
        com.bruno.tv.data.NasStore.init(this)
        com.bruno.tv.data.ProfileSync.init(this)
        setContent { HisaApp() }
        // Pull the profile index + active profile's data from the NAS (no-op
        // when no NAS is configured or the remote is unchanged).
        lifecycleScope.launch {
            runCatching { com.bruno.tv.data.ProfileSync.startupSync() }
        }
    }

    override fun onResume() {
        super.onResume()
        // Returning to Bruno TV (e.g. from MX Player) ends external playback.
        com.bruno.tv.util.PlaybackBeacon.setExternal(this, false)
    }
}
