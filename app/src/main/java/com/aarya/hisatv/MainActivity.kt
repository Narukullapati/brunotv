package com.aarya.hisatv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.aarya.hisatv.data.XtreamRepository
import com.aarya.hisatv.ui.HisaApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        XtreamRepository.init(this)
        setContent { HisaApp() }
    }
}
