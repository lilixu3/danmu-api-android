package com.example.danmuapiapp.data.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.graphics.Rect
import android.view.WindowInsets
import android.view.Choreographer
import android.view.View
import kotlinx.coroutines.*

internal class PlayerDanmuView(context: Context) : View(context), Choreographer.FrameCallback {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = 19f * density
        isFakeBoldText = false
    }
    private var style = OverlayStyle()
    private var offsetMs = 0
    private val lineHeight get() = (style.size + 7) * density
    private val vsync = Choreographer.getInstance()
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var layoutJob: Job? = null
    private var cutouts = emptyList<Rect>()
    private var visibleRows = emptyList<Int>()
    private var comments: List<OverlayComment> = emptyList()
    private var presentation: CommentPresentation? = null
    private var clock = VideoClock(0, 0, 0f)
    private var framePending = false
    private var elapsedMinusNanoMs = 0L
    private var requestedHighFrameRate: Boolean? = null

    fun show(data: List<OverlayComment>, playback: VideoClock, newStyle: OverlayStyle, offset: Int) {
        val wasHidden = visibility != VISIBLE
        val changed = clock != playback || offsetMs != offset || wasHidden
        visibility = VISIBLE
        offsetMs = offset
        clock = playback
        if (comments !== data || newStyle != style) {
            style = newStyle
            paint.textSize = style.size * density
            paint.typeface = if (Build.VERSION.SDK_INT >= 28) {
                Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), style.weight, false)
            } else if (style.weight <= 300) {
                Typeface.create("sans-serif-light", Typeface.NORMAL)
            } else {
                Typeface.create("sans-serif", if (style.weight >= 600) Typeface.BOLD else Typeface.NORMAL)
            }
            paint.isFakeBoldText = Build.VERSION.SDK_INT < 28 && style.weight >= 600
            comments = data
            layoutLines()
        }
        if (changed) {
            presentation?.sync(playback, offset, SystemClock.elapsedRealtime(), reset = wasHidden)
            if (Build.VERSION.SDK_INT >= 35) {
                val wantsHighFrameRate = playback.speed > 0f
                if (requestedHighFrameRate != wantsHighFrameRate) {
                    requestedHighFrameRate = wantsHighFrameRate
                    requestedFrameRate = if (wantsHighFrameRate) {
                        REQUESTED_FRAME_RATE_CATEGORY_HIGH
                    } else {
                        REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
                    }
                }
            }
            requestFrame()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        elapsedMinusNanoMs = SystemClock.elapsedRealtime() - System.nanoTime() / 1_000_000L
        layoutLines()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = layoutLines()

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= 28) {
            val bounds = insets.displayCutout?.boundingRects.orEmpty()
            if (cutouts != bounds) {
                cutouts = bounds.map { Rect(it) }
                layoutLines()
            }
        }
        return super.onApplyWindowInsets(insets)
    }

    private fun layoutLines() {
        layoutJob?.cancel()
        presentation = null
        invalidate()
        if (!isAttachedToWindow || width <= 0 || height <= 0 || comments.isEmpty()) return
        val viewport = width
        val rows = (height / lineHeight).toInt().coerceAtLeast(1)
        visibleRows = (0 until rows).filter { row ->
            cutouts.none { it.left < width && it.right > 0 && it.top < (row + 1) * lineHeight && it.bottom > row * lineHeight }
        }
        val laneCount = if (style.rows == 0) visibleRows.size else minOf(style.rows, visibleRows.size)
        if (laneCount == 0) return
        val data = comments
        val metrics = Paint(paint)
        val travelMs = style.travelMs
        layoutJob = scope.launch {
            val lines = withContext(Dispatchers.Default) {
                layoutComments(data, viewport, laneCount, 12 * density, travelMs) { text ->
                    ensureActive()
                    metrics.measureText(text)
                }
            }
            if (lines.isNotEmpty()) {
                presentation = CommentPresentation(lines, viewport, laneCount, 12 * density, travelMs).also {
                    it.sync(clock, offsetMs, SystemClock.elapsedRealtime())
                }
                requestFrame()
            }
        }
    }

    private fun requestFrame() {
        if (framePending || !isAttachedToWindow || visibility != VISIBLE || presentation == null) return
        framePending = true
        vsync.postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        framePending = false
        val again = presentation?.frame(frameTimeNanos / 1_000_000L + elapsedMinusNanoMs) == true
        invalidate()
        if (again) requestFrame()
    }

    override fun onDraw(canvas: Canvas) {
        val scene = presentation ?: return
        for (i in scene.active.indices) {
            val cue = scene.active[i]
            val line = cue.line
            val x = line.xAfter(scene.motionMs - cue.enteredAt, width, style.travelMs)
            val y = (visibleRows[line.row] + 1) * lineHeight - 4 * density
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (1.3f + (style.weight - 300) / 400f * 0.7f).coerceIn(1.1f, 2f) * density
            paint.color = Color.BLACK
            canvas.drawText(line.item.text, x, y, paint)
            paint.style = Paint.Style.FILL
            paint.color = line.item.color
            canvas.drawText(line.item.text, x, y, paint)
        }
    }

    override fun onDetachedFromWindow() {
        layoutJob?.cancel()
        vsync.removeFrameCallback(this)
        framePending = false
        super.onDetachedFromWindow()
    }
}
