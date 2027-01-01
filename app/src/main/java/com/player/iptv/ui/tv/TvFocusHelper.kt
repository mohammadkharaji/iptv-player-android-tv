package com.player.iptv.ui.tv

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.animation.PathInterpolator

object TvFocusHelper {
    private const val FOCUS_DURATION_MS = 160L
    private const val MOTION_CACHE_TTL_MS = 5_000L
    private val focusInterpolator = PathInterpolator(0.23f, 1f, 0.32f, 1f)

    @Volatile
    private var cachedReducedMotion: Boolean = false

    @Volatile
    private var cachedReducedMotionAtMs: Long = Long.MIN_VALUE

    internal fun resetMotionCacheForTest() {
        cachedReducedMotionAtMs = Long.MIN_VALUE
        cachedReducedMotion = false
    }

    internal fun isReducedMotionEnabled(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        val last = cachedReducedMotionAtMs
        if (last != Long.MIN_VALUE && (now - last) in 0L until MOTION_CACHE_TTL_MS) {
            return cachedReducedMotion
        }
        val enabled =
            runCatching {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f,
                ) == 0f
            }.getOrDefault(false)
        cachedReducedMotion = enabled
        cachedReducedMotionAtMs = now
        return enabled
    }

    /**
     * Attaches a smooth zero-allocation TV focus zoom & elevation animation to any View.
     */
    fun attachFocusAnimation(
        view: View,
        scale: Float = 1.04f,
        translationZ: Float = 8f,
    ) {
        view.setOnFocusChangeListener { v, hasFocus ->
            animateFocus(v, hasFocus, scale, translationZ)
        }
    }

    /**
     * Preset for large TV cards (posters, feature tiles).
     */
    fun attachCardFocus(view: View) {
        attachFocusAnimation(view, scale = 1.05f, translationZ = 16f)
    }

    /**
     * Preset for TV buttons, OSD controls, and filter chips.
     */
    fun attachButtonFocus(view: View) {
        attachFocusAnimation(view, scale = 1.04f, translationZ = 8f)
    }

    /**
     * Preset for TV list rows (channels, categories, episodes).
     */
    fun attachRowFocus(view: View) {
        attachFocusAnimation(view, scale = 1.015f, translationZ = 4f)
    }

    fun animateCardFocus(
        v: View,
        hasFocus: Boolean,
    ) {
        animateFocus(v, hasFocus, scale = 1.05f, translationZ = 16f)
    }

    fun animateButtonFocus(
        v: View,
        hasFocus: Boolean,
    ) {
        animateFocus(v, hasFocus, scale = 1.04f, translationZ = 8f)
    }

    fun animateRowFocus(
        v: View,
        hasFocus: Boolean,
    ) {
        animateFocus(v, hasFocus, scale = 1.015f, translationZ = 4f)
    }

    fun animateFocus(
        v: View,
        hasFocus: Boolean,
        scale: Float = 1.04f,
        translationZ: Float = 8f,
    ) {
        val targetScale = if (hasFocus) scale else 1.0f
        val targetZ = if (hasFocus) translationZ else 0f

        v.animate().cancel()
        if (isReducedMotionEnabled(v.context)) {
            v.scaleX = targetScale
            v.scaleY = targetScale
            v.translationZ = targetZ
            return
        }
        v
            .animate()
            .scaleX(targetScale)
            .scaleY(targetScale)
            .translationZ(targetZ)
            .setDuration(FOCUS_DURATION_MS)
            .setInterpolator(focusInterpolator)
            .start()
    }
}
