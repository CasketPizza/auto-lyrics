package com.autolyrics.auto

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

internal object CarDisplayMode {
    const val MAP_PANE = "aa_map_pane"

    fun usesMapPane(context: Context): Boolean =
        context.getSharedPreferences("auto_lyrics_prefs", Context.MODE_PRIVATE)
            .getBoolean(MAP_PANE, false)

    fun select(context: Context, mapPane: Boolean) {
        context.getSharedPreferences("auto_lyrics_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean(MAP_PANE, mapPane).apply()
        applySelection(context)
    }

    fun applySelection(context: Context) {
        val mediaService = Intent(context, LyricsBrowserService::class.java)
        if (usesMapPane(context)) {
            context.stopService(mediaService)
            setEnabled(context, LyricsBrowserService::class.java, false)
            setEnabled(context, MapLyricsService::class.java, true)
        } else {
            setEnabled(context, MapLyricsService::class.java, false)
            setEnabled(context, LyricsBrowserService::class.java, true)
            try {
                context.startService(mediaService)
            } catch (_: IllegalStateException) {
                // Android Auto can still bind the service if background startup is restricted.
            }
        }
    }

    private fun setEnabled(context: Context, service: Class<*>, enabled: Boolean) {
        val component = ComponentName(context, service)
        val manager = context.packageManager
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        if (manager.getComponentEnabledSetting(component) != state) {
            manager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        }
    }
}
