package com.example.danmuapiapp.xposed

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.graphics.Point
import android.graphics.Rect
import android.widget.ImageView
import com.example.danmuapiapp.R
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.danmuapiapp.data.overlay.*
import kotlin.math.roundToInt

internal data class OverlayPanelState(
    val info: String = "", val display: OverlayDisplaySettings = OverlayDisplaySettings(), val offset: Int = 0,
    val darkTheme: Boolean = false, val pkg: String = "",
    val query: EpisodeQuery? = null, val choice: OverlayChoice? = null, val manualClock: VideoClock? = null
)

private class PanelOwner : SavedStateRegistryOwner {
    private val events = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = events
    private val saved = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = saved.savedStateRegistry
    init {
        saved.performAttach()
        saved.performRestore(null)
        events.currentState = Lifecycle.State.RESUMED
    }
    fun close() { events.currentState = Lifecycle.State.DESTROYED }
}

internal data class OverlayButtonPosition(val horizontal: Float = 1f, val vertical: Float = 0.5f) {
    val docksLeft get() = horizontal < 0.5f
    fun docked() = copy(horizontal = if (docksLeft) 0f else 1f)
    fun x(travel: Int) = (horizontal * travel.coerceAtLeast(0)).roundToInt()
    fun y(travel: Int) = (vertical * travel.coerceAtLeast(0)).roundToInt()

    fun movedBy(dx: Float, dy: Float, travelX: Int, travelY: Int) = OverlayButtonPosition(
        if (travelX > 0) (horizontal + dx / travelX).coerceIn(0f, 1f) else horizontal,
        if (travelY > 0) (vertical + dy / travelY).coerceIn(0f, 1f) else vertical
    )
}

internal class PlayerOverlayControls(
    private val context: Context, private val windows: WindowManager,
    private val changeDisplay: (String, OverlayDisplaySetting, Int) -> Unit,
    private val resetDisplay: (String) -> Unit,
    private val changeOffset: (Int) -> Unit,
    private val changeClock: (VideoClock) -> Unit,
    private val hideForVisit: () -> Unit,
    private val match: (OverlayPanelState, OverlayChoice?) -> Boolean
) {
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var owner: PanelOwner? = null
    private var state by mutableStateOf(OverlayPanelState())
    private var tip: TextView? = null
    private val clearTip = Runnable { removeTip() }
    private var button: FrameLayout? = null
    private var buttonPosition = OverlayButtonPosition()
    private var buttonExpanded = false
    private var buttonDarkTheme = false
    private var touchingButton = false
    private var videoActive = false
    private var navigateBack: () -> Unit = ::closePanel
    private val dock = Runnable { button?.let { layoutButton(it, expanded = false) } }
    private fun dp(n: Int) = (context.resources.displayMetrics.density * n).roundToInt()
    private fun params(width: Int, height: Int, panel: Boolean): WindowManager.LayoutParams {
        @Suppress("DEPRECATION")
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val flags = if (panel) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        return WindowManager.LayoutParams(width, height, type, flags or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            if (panel) x = dp(8)
        }
    }

    fun update(panel: OverlayPanelState, videoActive: Boolean, showButton: Boolean) {
        val playbackChanged = this.videoActive != videoActive
        state = panel
        this.videoActive = videoActive
        if (!showButton) {
            if (view != null) removeControl()
        } else if (owner == null) {
            val control = button
            val themeChanged = buttonDarkTheme != panel.darkTheme
            if (control == null) {
                showButton(expanded = !videoActive)
            } else if ((playbackChanged || themeChanged) && !touchingButton) {
                handler.removeCallbacks(dock)
                val expanded = !videoActive || (!playbackChanged && buttonExpanded)
                if (themeChanged) {
                    showButton(expanded)
                } else {
                    layoutButton(control, expanded)
                    if (expanded) scheduleDock()
                }
            }
        }
    }

    fun announce(message: String, success: Boolean) {
        if (owner != null) return
        removeTip()
        val dark = state.darkTheme
        val bubble = TextView(context).apply {
            text = message
            textSize = 13f
            setTextColor(if (dark) Color.WHITE else 0xff232731.toInt())
            setPadding(dp(12), dp(9), dp(12), dp(9))
            maxWidth = minOf(dp(312), context.resources.displayMetrics.widthPixels - dp(32))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(if (dark) 0xff26303b.toInt() else 0xfff4f5fa.toInt())
                cornerRadius = dp(14).toFloat()
            }
        }
        val lp = params(-2, -2, false).apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            @Suppress("DEPRECATION")
            val height = if (Build.VERSION.SDK_INT >= 30) windows.currentWindowMetrics.bounds.height()
                else context.resources.displayMetrics.heightPixels
            y = (height * 0.18f).roundToInt()
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (Build.VERSION.SDK_INT >= 31) alpha = 0.7f
        }
        if (runCatching { windows.addView(bubble, lp) }.isSuccess) {
            tip = bubble
            handler.postDelayed(clearTip, if (success) 3800 else 2200)
        }
    }

    private fun removeTip() {
        handler.removeCallbacks(clearTip)
        tip?.let { runCatching { windows.removeViewImmediate(it) } }
        tip = null
    }

    private fun closePanel() = showButton(expanded = true)

    @Suppress("DEPRECATION")
    private fun controlArea(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT < 30) {
            val size = Point()
            windows.defaultDisplay.getSize(size)
            return size.x to size.y
        }
        val metrics = windows.currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        return (metrics.bounds.width() - insets.left - insets.right) to
            (metrics.bounds.height() - insets.top - insets.bottom)
    }

    private fun buttonParams(expanded: Boolean, area: Pair<Int, Int> = controlArea()): WindowManager.LayoutParams {
        val (width, height) = area
        return params(dp(if (expanded) 56 else 22), dp(56), false).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            if (Build.VERSION.SDK_INT >= 30) {
                fitInsetsTypes = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                setFitInsetsIgnoringVisibility(true)
            }
            x = when {
                expanded -> buttonPosition.x(width - this.width)
                buttonPosition.docksLeft -> 0
                else -> (width - this.width).coerceAtLeast(0)
            }
            y = buttonPosition.y(height - this.height)
        }
    }

    private fun layoutButton(control: FrameLayout, expanded: Boolean, area: Pair<Int, Int> = controlArea()) {
        if (!expanded) buttonPosition = buttonPosition.docked()
        if (buttonExpanded != expanded) {
            val icon = control.getChildAt(0)
            val grip = control.getChildAt(1)
            icon.visibility = if (expanded) View.VISIBLE else View.GONE
            grip.visibility = if (expanded) View.GONE else View.VISIBLE
            val side = if (buttonPosition.docksLeft) Gravity.LEFT else Gravity.RIGHT
            (grip.layoutParams as FrameLayout.LayoutParams).gravity = Gravity.CENTER_VERTICAL or side
            buttonExpanded = expanded
        }
        runCatching { windows.updateViewLayout(control, buttonParams(expanded, area)) }
    }

    private fun showButton(expanded: Boolean) {
        removeControl()
        if (!expanded) buttonPosition = buttonPosition.docked()
        buttonExpanded = expanded
        val dark = state.darkTheme
        buttonDarkTheme = dark
        val control = FrameLayout(context).apply {
            contentDescription = "打开悬浮弹幕面板"
            isFocusable = true
            val icon = ImageView(context).apply {
                visibility = if (expanded) View.VISIBLE else View.GONE
                setImageResource(R.drawable.ic_qs_danmu_service)
                setColorFilter(if (dark) 0xffdce6fa.toInt() else 0xff4e6498.toInt())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(11), dp(11), dp(11), dp(11))
                val shape = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(if (dark) 0xff303949.toInt() else 0xffeff2fa.toInt())
                    setStroke(dp(1), if (dark) 0xff6a7892.toInt() else 0xffb3c2e3.toInt())
                }
                background = RippleDrawable(ColorStateList.valueOf(0x447f90b8), shape, null)
                elevation = dp(3).toFloat()
            }
            val grip = View(context).apply {
                visibility = if (expanded) View.GONE else View.VISIBLE
                background = GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setColor(if (dark) 0xffaebddd.toInt() else 0xff6277a7.toInt())
                }
            }
            addView(icon, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER))
            val side = if (buttonPosition.docksLeft) Gravity.LEFT else Gravity.RIGHT
            addView(grip, FrameLayout.LayoutParams(dp(7), dp(38), Gravity.CENTER_VERTICAL or side))
            if (Build.VERSION.SDK_INT >= 29) {
                addOnLayoutChangeListener { view, left, top, right, bottom, _, _, _, _ ->
                    view.systemGestureExclusionRects = listOf(Rect(0, 0, right - left, bottom - top))
                }
            }
            setOnClickListener { open() }
            var start = buttonPosition
            var area = 0 to 0
            val drag = dragGesture(
                onDown = {
                    start = buttonPosition
                    area = controlArea()
                    touchingButton = true
                    handler.removeCallbacks(dock)
                    isPressed = true
                },
                onMove = { dx, dy ->
                    isPressed = false
                    val (width, height) = area
                    buttonPosition = start.movedBy(dx, dy, width - dp(56), height - dp(56))
                    layoutButton(this, expanded = true, area)
                },
                onEnd = { clicked ->
                    isPressed = false
                    touchingButton = false
                    if (clicked) performClick() else scheduleDock()
                }
            )
            setOnTouchListener { _, event -> drag(event) }
        }
        if (runCatching { windows.addView(control, buttonParams(expanded)) }.isSuccess) {
            view = control
            button = control
            if (expanded) scheduleDock()
        }
    }

    private fun scheduleDock() {
        handler.removeCallbacks(dock)
        if (buttonExpanded && !touchingButton) {
            val delay = if (videoActive) 2_000L else 3_000L
            handler.postDelayed(dock, delay)
        }
    }

    private fun dragGesture(
        onDown: () -> Unit,
        onMove: (Float, Float) -> Unit,
        onEnd: (clicked: Boolean) -> Unit
    ): (MotionEvent) -> Boolean {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var moved = false
        var active = false
        return { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    moved = false
                    active = true
                    onDown()
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (active) {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    moved = moved || dx * dx + dy * dy > slop * slop
                    if (moved) onMove(dx, dy)
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        active = false
                        onEnd(!moved)
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> if (active) {
                    active = false
                    onEnd(false)
                }
            }
            true
        }
    }

    private fun open() {
        removeTip()
        removeControl()
        val life = PanelOwner()
        owner = life
        val content = ComposeView(context).apply {
            setViewTreeLifecycleOwner(life)
            setViewTreeSavedStateRegistryOwner(life)
            setContent {
                OverlayPanel(
                    state = state,
                    maxHeightDp = 460,
                    close = ::closePanel,
                    hide = hideForVisit,
                    changeDisplay = changeDisplay,
                    resetDisplay = resetDisplay,
                    changeOffset = changeOffset,
                    changeClock = changeClock,
                    match = match,
                    onBackChanged = { navigateBack = it }
                )
            }
        }
        val root = object : FrameLayout(context) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    // IME touches are outside this window too. Leave it open while editing.
                    if (ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) != true) {
                        post { if (view === this) closePanel() }
                    }
                    return true
                }
                return super.dispatchTouchEvent(event)
            }
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) {
                        if (ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) == true) {
                            ViewCompat.getWindowInsetsController(this)?.hide(WindowInsetsCompat.Type.ime())
                        } else navigateBack()
                    }
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        root.setViewTreeLifecycleOwner(life)
        root.setViewTreeSavedStateRegistryOwner(life)
        root.addView(content)
        // The window is bounded by available space; Compose scrolls the body while keeping the header reachable.
        val display = context.resources.displayMetrics
        val width = minOf(dp(430), display.widthPixels - dp(20)).coerceAtLeast(1)
        // WRAP_CONTENT lets the system remeasure the panel when the soft keyboard is shown.
        val lp = params(width, WindowManager.LayoutParams.WRAP_CONTENT, true).apply {
            gravity = Gravity.CENTER_VERTICAL or (if (buttonPosition.docksLeft) Gravity.LEFT else Gravity.RIGHT)
        }
        if (runCatching { windows.addView(root, lp) }.isSuccess) view = root else showButton(expanded = !videoActive)
    }

    private fun removeControl() {
        handler.removeCallbacks(dock)
        button = null
        touchingButton = false
        view?.let { runCatching { windows.removeViewImmediate(it) } }
        view = null
        owner?.close()
        owner = null
        navigateBack = ::closePanel
    }

    fun dismiss() {
        removeTip()
        removeControl()
    }
}
