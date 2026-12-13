package com.bruno.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.bruno.tv.data.XtreamRepository
import com.bruno.tv.ui.HisaApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.bruno.tv.data.ProfileStore.init(this)
        XtreamRepository.init(this)
        com.bruno.tv.data.SubtitleRepository.init(this)
        com.bruno.tv.data.UiPrefs.init(this)
        setContent { HisaApp() }
    }
}
