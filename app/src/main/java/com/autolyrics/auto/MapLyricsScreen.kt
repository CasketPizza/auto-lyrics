package com.autolyrics.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.autolyrics.media.MediaTracker
import com.autolyrics.model.AlbumColors
import com.autolyrics.model.LyricsState
import com.autolyrics.model.LyricsStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class MapLyricsScreen(context: CarContext) :
    Screen(context), SurfaceCallback, DefaultLifecycleObserver {

    private data class Highlight(val start: Int, val end: Int)
    private data class Frame(
        val title: String = "Auto Lyrics",
        val current: String,
        val previous: String = "",
        val next: String = "",
        val translation: String = "",
        val highlight: Highlight? = null,
        val font: String = "sans-serif",
        val fontSize: Int = 16,
        val theme: MapPaneTheme = MapPaneTheme.DEFAULT,
    )

    private val tracker = MediaTracker.getInstance(context)
    private val prefs = context.getSharedPreferences("auto_lyrics_prefs", Context.MODE_PRIVATE)
    private val appManager = context.getCarService(AppManager::class.java)
    private val scope = MainScope()
    private val visibleArea = Rect()
    private val stableArea = Rect()
    private val backdropPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        alpha = MapPaneTheme.BACKDROP_ALPHA
    }
    private var themedArtwork: Bitmap? = null
    private var themedColors: AlbumColors? = null
    private var albumTheme = MapPaneTheme.DEFAULT
    private var surface: Surface? = null
    private var drawing: Job? = null
    private var lastFrame: Frame? = null

    init {
        lifecycle.addObserver(this)
    }

    override fun onGetTemplate(): Template = NavigationTemplate.Builder()
        .setActionStrip(ActionStrip.Builder().addAction(Action.APP_ICON).build())
        .build()

    override fun onStart(owner: LifecycleOwner) {
        appManager.setSurfaceCallback(this)
        drawing = scope.launch {
            while (isActive) {
                render()
                delay(100)
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        drawing?.cancel()
        drawing = null
    }

    override fun onDestroy(owner: LifecycleOwner) {
        scope.cancel()
        appManager.setSurfaceCallback(null)
        releaseSurface()
    }

    override fun onSurfaceAvailable(container: SurfaceContainer) {
        val next = container.surface
        if (surface !== next) {
            releaseSurface()
            surface = next
        }
        redraw()
    }

    override fun onSurfaceDestroyed(container: SurfaceContainer) = releaseSurface()

    override fun onVisibleAreaChanged(area: Rect) {
        visibleArea.set(area)
        redraw()
    }

    override fun onStableAreaChanged(area: Rect) {
        stableArea.set(area)
        redraw()
    }

    private fun releaseSurface() {
        surface?.release()
        surface = null
        lastFrame = null
    }

    private fun redraw() {
        lastFrame = null
        render()
    }

    private fun frame(state: LyricsState): Frame {
        val title = state.track?.title ?: "Auto Lyrics"
        val theme = themeFor(state)
        val status = when (state.status) {
            LyricsStatus.NO_MEDIA -> "Play a song to see lyrics"
            LyricsStatus.LOADING -> "Loading lyrics…"
            LyricsStatus.NOT_FOUND -> "No lyrics found for this track"
            LyricsStatus.ERROR -> "Error loading lyrics"
            LyricsStatus.FOUND, LyricsStatus.PLAIN_ONLY -> null
        }
        if (status != null) return Frame(title, status, theme = theme)
        if (state.lines.isEmpty()) return Frame(title, "♪", theme = theme)

        val position = tracker.getCurrentPositionMs() + prefs.getLong("aa_offset_ms", 0L)
        val synced = state.status == LyricsStatus.FOUND
        val index = if (synced) {
            state.lines.indexOfLast { it.timeMs <= position }
        } else {
            val duration = state.track?.durationMs ?: 0
            if (duration > 0) {
                (position.toDouble() / duration * state.lines.size).toInt()
                    .coerceIn(state.lines.indices)
            } else 0
        }
        val line = state.lines.getOrNull(index)
        val words = line?.words.orEmpty()
        val karaoke = synced && words.isNotEmpty() && prefs.getBoolean("aa_karaoke_enabled", true)
        val wordIndex = if (karaoke) words.indexOfLast { it.timeMs <= position } else -1
        val highlight = words.getOrNull(wordIndex)?.let { word ->
            val start = words.take(wordIndex).sumOf { it.text.length + 1 }
            Highlight(start, start + word.text.length)
        }
        return Frame(
            title = if (synced) title else "$title · Unsynced",
            current = if (karaoke) words.joinToString(" ") { it.text }
                else line?.text?.ifBlank { "♪" } ?: "♪",
            previous = state.lines.getOrNull(index - 1)?.text.orEmpty(),
            next = state.lines.getOrNull(index + 1)?.text.orEmpty(),
            translation = state.translatedLines?.getOrNull(index).orEmpty(),
            highlight = highlight,
            font = prefs.getString("lyrics_font_family", "sans-serif") ?: "sans-serif",
            fontSize = prefs.getInt("lyrics_font_size", 16),
            theme = theme,
        )
    }

    private fun themeFor(state: LyricsState): MapPaneTheme {
        if (!prefs.getBoolean(MapPaneTheme.ENABLED, true)) return MapPaneTheme.DEFAULT
        val artwork = state.albumArt
        val colors = state.albumColors
        if (themedArtwork !== artwork || themedColors != colors) {
            val backdrop = if (themedArtwork === artwork) albumTheme.backdrop
                else artwork?.let { MapPaneTheme.makeBackdrop(it) }
            albumTheme = MapPaneTheme.fromAlbum(colors, backdrop)
            themedArtwork = artwork
            themedColors = colors
        }
        return albumTheme
    }

    private fun render() {
        val output = surface?.takeIf { it.isValid } ?: return
        val frame = if (prefs.getBoolean(CarDisplayMode.MAP_PANE, false)) {
            frame(tracker.state.value)
        } else {
            Frame(current = "Reconnect Android Auto to switch panes")
        }
        if (frame == lastFrame) return
        try {
            val canvas = output.lockCanvas(null)
            try {
                draw(canvas, frame)
            } finally {
                output.unlockCanvasAndPost(canvas)
            }
            lastFrame = frame
        } catch (_: Surface.OutOfResourcesException) {
            lastFrame = null
        } catch (_: IllegalArgumentException) {
            lastFrame = null
        } catch (_: IllegalStateException) {
            lastFrame = null
        }
    }

    private fun draw(canvas: Canvas, frame: Frame) {
        canvas.drawColor(frame.theme.background)
        frame.theme.backdrop?.let { backdrop ->
            val side = maxOf(canvas.width, canvas.height)
            val left = (canvas.width - side) / 2
            val top = (canvas.height - side) / 2
            canvas.drawBitmap(backdrop, null, Rect(left, top, left + side, top + side), backdropPaint)
        }
        val area = Rect(0, 0, canvas.width, canvas.height)
        val safe = if (stableArea.isEmpty) visibleArea else stableArea
        if (!safe.isEmpty && !area.intersect(safe)) return
        val width = (area.width() * 0.84f).toInt().coerceAtLeast(1)
        val size = minOf(area.height(), width) * 0.085f
        val currentSize = size * (frame.fontSize / 16f).coerceIn(0.75f, 1.4f)
        val dim = frame.theme.secondary
        val current = SpannableString(frame.current)
        frame.highlight?.let {
            current.setSpan(ForegroundColorSpan(frame.theme.highlight), it.start, it.end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val rows = listOf(
            layout(frame.title, width, size * 0.52f, 1, dim, frame.font),
            layout(frame.previous, width, size * 0.62f, 1, dim, frame.font),
            layout(current, width, currentSize, 3, frame.theme.primary, frame.font, Typeface.BOLD),
            layout(frame.translation, width, size * 0.65f, 2, dim, frame.font),
            layout(frame.next, width, size * 0.62f, 1, dim, frame.font),
        ).filterNotNull()
        val gap = size * 0.28f
        val height = rows.sumOf { it.height } + gap * (rows.size - 1)
        canvas.save()
        canvas.clipRect(area)
        canvas.translate(area.exactCenterX() - width / 2f, area.exactCenterY() - height / 2f)
        for (row in rows) {
            row.draw(canvas)
            canvas.translate(0f, row.height + gap)
        }
        canvas.restore()
    }

    private fun layout(
        text: CharSequence, width: Int, size: Float, maxLines: Int, color: Int,
        font: String, style: Int = Typeface.NORMAL,
    ): StaticLayout? {
        if (text.isBlank()) return null
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            typeface = Typeface.create(font, style)
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setMaxLines(maxLines)
            .build()
    }
}
