package com.autolyrics

import android.app.Application
import com.autolyrics.auto.CarDisplayMode
import com.autolyrics.media.MediaTracker

class AutoLyricsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MediaTracker.init(this)
        CarDisplayMode.applySelection(this)
    }
}
