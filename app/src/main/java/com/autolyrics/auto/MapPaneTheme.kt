package com.autolyrics.auto

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import com.autolyrics.model.AlbumColors

internal data class MapPaneTheme(
    val background: Int,
    val primary: Int,
    val secondary: Int,
    val highlight: Int,
    val backdrop: Bitmap? = null,
) {
    companion object {
        const val ENABLED = "aa_map_pane_album_theme"
        const val BACKDROP_ALPHA = 56
        private const val MIN_CONTRAST = 4.5
        val DEFAULT = MapPaneTheme(
            background = 0xff101721.toInt(),
            primary = Color.WHITE,
            secondary = 0xffa8bed1.toInt(),
            highlight = 0xffffd54f.toInt(),
        )

        fun fromAlbum(colors: AlbumColors?, backdrop: Bitmap?): MapPaneTheme {
            if (colors == null && backdrop == null) return DEFAULT

            val background = colors?.dominant ?: DEFAULT.background
            // Even a pure white part of the cover cannot be brighter than this composite.
            val brightestBackground = if (backdrop == null) background else ColorUtils.compositeColors(
                ColorUtils.setAlphaComponent(Color.WHITE, BACKDROP_ALPHA), background,
            )
            val primary = readable(colors?.textPrimary ?: DEFAULT.primary, brightestBackground)
            return MapPaneTheme(
                background = background,
                primary = primary,
                secondary = readable(
                    ColorUtils.blendARGB(background, primary, 0.82f), brightestBackground,
                ),
                highlight = readable(colors?.vibrant ?: DEFAULT.highlight, brightestBackground),
                backdrop = backdrop,
            )
        }

        fun makeBackdrop(art: Bitmap): Bitmap? {
            // The filtered, low-resolution thumbnail becomes a soft wash when enlarged.
            val thumbnail = Bitmap.createScaledBitmap(art, 16, 16, true)
            return if (thumbnail.config == Bitmap.Config.HARDWARE) {
                thumbnail.copy(Bitmap.Config.ARGB_8888, false)
            } else thumbnail
        }

        private fun readable(color: Int, background: Int): Int {
            val opaque = ColorUtils.setAlphaComponent(color, 255)
            for (step in 0 until 10) {
                val candidate = ColorUtils.blendARGB(opaque, Color.WHITE, step / 10f)
                if (ColorUtils.calculateContrast(candidate, background) >= MIN_CONTRAST) {
                    return candidate
                }
            }
            return Color.WHITE
        }
    }
}
