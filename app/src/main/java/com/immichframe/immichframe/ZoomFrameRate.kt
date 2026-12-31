package com.immichframe.immichframe

import android.animation.ValueAnimator
import android.content.Context
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.preference.PreferenceManager
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Limits how often the image zoom is redrawn.
 *
 * Without a limit the zoom is redrawn on every screen refresh (about 60 times per second),
 * even though the image moves by a small fraction of a pixel each time.
 */
object ZoomFrameRate {
    const val PREF_MODE = "zoomFrameRate"
    const val PREF_CUSTOM_FPS = "zoomCustomFrameRate"
    const val AUTOMATIC = "auto"
    const val CUSTOM = "custom"
    private const val UNLIMITED = "unlimited"

    const val END_SCALE = 1.2f

    private const val DEFAULT_CUSTOM_FPS = 15
    private const val MAX_CUSTOM_FPS = 60

    // Largest movement of the image edge in one step. Below one pixel it still looks smooth.
    private const val MAX_STEP_PX = 0.67

    // AccelerateDecelerateInterpolator is pi/2 times faster in the middle than on average.
    private const val PEAK_SPEED = Math.PI / 2

    /** How long the last zoomed image was shown, or null before the first one. */
    var imageDurationMs: Long? = null
        private set

    fun screenPx(context: Context): Int {
        val metrics = context.resources.displayMetrics
        return max(metrics.widthPixels, metrics.heightPixels)
    }

    /**
     * Automatic: the zoom always covers the same distance, so the number of steps depends only
     * on the screen size (about 300 on a 1280 px screen). The longer an image is shown, the
     * fewer frames per second are needed: 300 steps are 30 fps for 10 s and 15 fps for 20 s.
     */
    private fun automaticSteps(context: Context): Int {
        val edgeDistance = screenPx(context) * (END_SCALE - 1) / 2
        return ceil(edgeDistance * PEAK_SPEED / MAX_STEP_PX).toInt()
    }

    /** The rate Automatic uses, or null while it is not known how long images are shown. */
    fun recommendedFps(context: Context): Int? = imageDurationMs?.takeIf { it > 0 }?.let {
        (automaticSteps(context) * 1000.0 / it).roundToInt().coerceIn(1, MAX_CUSTOM_FPS)
    }

    fun apply(animator: ValueAnimator, context: Context) {
        imageDurationMs = animator.duration

        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val steps = when (prefs.getString(PREF_MODE, AUTOMATIC)) {
            UNLIMITED -> return
            CUSTOM -> {
                val fps = prefs.getInt(PREF_CUSTOM_FPS, DEFAULT_CUSTOM_FPS)
                (animator.duration * fps / 1000).toInt()
            }
            else -> automaticSteps(context)
        }.coerceAtLeast(1)

        // The view is only redrawn when its scale changes, so hold the scale between steps.
        val easing = AccelerateDecelerateInterpolator()
        animator.setInterpolator { easing.getInterpolation((it * steps).toInt() / steps.toFloat()) }
    }
}
