package com.immichframe.immichframe

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.core.content.edit
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import androidx.preference.PreferenceManager
import kotlin.math.abs

/**
 * Draws a Back / Home / Recents bar at the bottom of the screen for devices without a system
 * navigation bar. It is an accessibility service only because that is what allows an app to
 * trigger those actions; it subscribes to no accessibility events and cannot read the screen.
 */
class NavigationBarService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    private enum class Mode { HIDDEN, COLLAPSED, EXPANDED }

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private var view: View? = null
    private var viewMode = Mode.HIDDEN
    private val visibilityObserver = Observer<Boolean> { update() }
    private var isConnected = false
    private val handler = Handler(Looper.getMainLooper())
    private val autoHide = Runnable { setCollapsed(true) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (isConnected) return
        isConnected = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = PreferenceManager.getDefaultSharedPreferences(this)
        prefs.registerOnSharedPreferenceChangeListener(this)
        slideshowInFront.observeForever(visibilityObserver)
        screenSaverInFront.observeForever(visibilityObserver)
        _isRunning.value = true
        update()
    }

    override fun onDestroy() {
        if (isConnected) {
            isConnected = false
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            slideshowInFront.removeObserver(visibilityObserver)
            screenSaverInFront.removeObserver(visibilityObserver)
            removeView()
            _occupiedHeight.value = 0
            _isRunning.value = false
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        when (key) {
            null, PREF_ENABLED, PREF_HEIGHT, PREF_HANDLE_HEIGHT, PREF_AUTO_HIDE, PREF_COLLAPSED ->
                update()
        }
    }

    private fun update() {
        val mode = when {
            !isConnected || !prefs.getBoolean(PREF_ENABLED, false) -> Mode.HIDDEN
            slideshowInFront.value == true || screenSaverInFront.value == true -> Mode.HIDDEN
            prefs.getBoolean(PREF_COLLAPSED, false) -> Mode.COLLAPSED
            else -> Mode.EXPANDED
        }
        val height = when (mode) {
            Mode.HIDDEN -> 0
            Mode.COLLAPSED -> heightFrom(PREF_HANDLE_HEIGHT)
            Mode.EXPANDED -> heightFrom(PREF_HEIGHT)
        }

        if (mode != viewMode) {
            removeView()
            val newView = when (mode) {
                Mode.HIDDEN -> null
                Mode.COLLAPSED -> createHandle()
                Mode.EXPANDED -> createBar()
            }
            if (newView != null) {
                try {
                    windowManager.addView(newView, layoutParams(mode, height))
                } catch (e: WindowManager.BadTokenException) {
                    Log.w("NavigationBarService", "Unable to show the bar: ${e.message}")
                    _occupiedHeight.value = 0
                    return
                }
            }
            view = newView
            viewMode = mode
        } else {
            view?.let {
                if (it.layoutParams.height != height) {
                    windowManager.updateViewLayout(it, layoutParams(mode, height))
                }
            }
        }
        if (_occupiedHeight.value != height) _occupiedHeight.value = height
        restartAutoHide()
    }

    private fun restartAutoHide() {
        handler.removeCallbacks(autoHide)
        val seconds = prefs.getString(PREF_AUTO_HIDE, null)?.toLongOrNull() ?: 0
        if (viewMode == Mode.EXPANDED && seconds > 0) handler.postDelayed(autoHide, seconds * 1000)
    }

    private fun heightFrom(pref: String) =
        dp(prefs.getInt(pref, DEFAULT_HEIGHT_DP).coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP))

    private fun removeView() {
        handler.removeCallbacks(autoHide)
        view?.let { windowManager.removeView(it) }
        view = null
        viewMode = Mode.HIDDEN
    }

    private fun layoutParams(mode: Mode, height: Int) = WindowManager.LayoutParams(
        // The handle is narrow so that it blocks as little as possible of the app underneath
        if (mode == Mode.COLLAPSED) dp(HANDLE_WIDTH_DP) else WindowManager.LayoutParams.MATCH_PARENT,
        height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        // ALT_FOCUSABLE_IM makes the bar move above the keyboard instead of covering its bottom row
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        title = "ImmichFrameNavigationBar"
        // Slides the window in and out. The system runs the animation, so a hidden bar stops
        // taking touches at once.
        windowAnimations = android.R.style.Animation_InputMethod
    }

    private fun setCollapsed(collapsed: Boolean) {
        // The preference listener applies the change
        prefs.edit { putBoolean(PREF_COLLAPSED, collapsed) }
    }

    private fun createBar(): View {
        val buttons = LinearLayout(this).apply {
            addView(createButton(R.drawable.ic_nav_back, R.string.navigation_bar_back) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            })
            addView(createButton(R.drawable.ic_nav_home, R.string.navigation_bar_home) {
                performGlobalAction(GLOBAL_ACTION_HOME)
            })
            addView(createButton(R.drawable.ic_nav_recents, R.string.navigation_bar_recents) {
                performGlobalAction(GLOBAL_ACTION_RECENTS)
            })
        }
        val hide = createButton(R.drawable.ic_nav_hide, R.string.navigation_bar_hide) {
            setCollapsed(true)
        }
        return SwipeLayout(
            this,
            swipeDown = true,
            onTouch = { restartAutoHide() },
        ) { setCollapsed(true) }.apply {
            setBackgroundColor(Color.BLACK)
            addView(
                buttons,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER_HORIZONTAL,
                )
            )
            addView(
                hide,
                FrameLayout.LayoutParams(
                    dp(HIDE_BUTTON_WIDTH_DP),
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.END,
                )
            )
        }
    }

    private fun createButton(icon: Int, description: Int, onClick: () -> Unit) =
        ImageButton(this).apply {
            setImageResource(icon)
            contentDescription = getString(description)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundResource(R.drawable.navigation_bar_button)
            layoutParams = LinearLayout.LayoutParams(
                dp(BUTTON_WIDTH_DP),
                LinearLayout.LayoutParams.MATCH_PARENT,
            )
            // Scale the icon with the bar
            addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
                val padding = (bottom - top) / 4
                if (v.paddingTop != padding) {
                    v.post { v.setPadding(0, padding, 0, padding) }
                }
            }
            setOnClickListener { onClick() }
        }

    private fun createHandle(): View =
        SwipeLayout(this, swipeDown = false) { setCollapsed(false) }.apply {
            contentDescription = getString(R.string.navigation_bar_show)
            setBackgroundResource(R.drawable.navigation_bar_handle)
            setOnClickListener { setCollapsed(false) }
        }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** Reports a vertical swipe in one direction, also when it starts on a child button. */
    @SuppressLint("ViewConstructor")
    private class SwipeLayout(
        context: Context,
        private val swipeDown: Boolean,
        private val onTouch: () -> Unit = {},
        private val onSwipe: () -> Unit,
    ) : FrameLayout(context) {
        private val minDistance = ViewConfiguration.get(context).scaledTouchSlop * 2
        private var startX = 0f
        private var startY = 0f
        private var swiped = false

        private fun detectSwipe(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    swiped = false
                }

                MotionEvent.ACTION_MOVE -> {
                    val distance = if (swipeDown) event.rawY - startY else startY - event.rawY
                    if (!swiped && distance > minDistance && distance > abs(event.rawX - startX)) {
                        swiped = true
                        // Runs after this event, because it removes this view from its window
                        post { onSwipe() }
                    }
                }
            }
            return swiped
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) onTouch()
            return super.dispatchTouchEvent(event)
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean = detectSwipe(event)

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!detectSwipe(event)) super.onTouchEvent(event)
            // Always consume, so that swipes starting between the buttons are seen too
            return true
        }
    }

    companion object {
        const val PREF_ENABLED = "navigationBar"
        const val PREF_HEIGHT = "navigationBarHeight"
        const val PREF_HANDLE_HEIGHT = "navigationBarHandleHeight"
        const val PREF_AUTO_HIDE = "navigationBarAutoHide"
        const val PREF_COLLAPSED = "navigationBarCollapsed"

        // Keep in sync with settings_view.xml
        private const val DEFAULT_HEIGHT_DP = 48
        private const val MIN_HEIGHT_DP = 24
        private const val MAX_HEIGHT_DP = 96

        private const val BUTTON_WIDTH_DP = 72
        private const val HIDE_BUTTON_WIDTH_DP = 48
        private const val HANDLE_WIDTH_DP = 160

        private val _isRunning = MutableLiveData(false)
        private val _occupiedHeight = MutableLiveData(0)

        /** Whether Android has the service switched on and connected. */
        val isRunning: LiveData<Boolean> = _isRunning

        /** Pixels at the bottom of the screen currently covered by the bar or its handle. */
        val occupiedHeight: LiveData<Int> = _occupiedHeight

        // The bar stays away while one of these is showing photos
        val slideshowInFront = MutableLiveData(false)
        val screenSaverInFront = MutableLiveData(false)

        /** Keeps the content of one of our own screens above the bar. */
        fun keepContentAboveBar(activity: ComponentActivity) {
            occupiedHeight.observe(activity) { height ->
                activity.findViewById<View>(android.R.id.content).setPadding(0, 0, 0, height)
            }
        }
    }
}
