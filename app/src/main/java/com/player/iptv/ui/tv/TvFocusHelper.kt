package com.player.iptv.ui.tv

import android.view.View
import android.view.animation.DecelerateInterpolator

object TvFocusHelper {

    private const val FOCUS_DURATION_MS = 160L
    private val focusInterpolator = DecelerateInterpolator()

    /**
     * Attaches a smooth zero-allocation TV focus zoom & elevation animation to any View.
     */
    fun attachFocusAnimation(view: View, scale: Float = 1.04f, translationZ: Float = 8f) {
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

    fun animateCardFocus(v: View, hasFocus: Boolean) {
        animateFocus(v, hasFocus, scale = 1.05f, translationZ = 16f)
    }

    fun animateButtonFocus(v: View, hasFocus: Boolean) {
        animateFocus(v, hasFocus, scale = 1.04f, translationZ = 8f)
    }

    fun animateRowFocus(v: View, hasFocus: Boolean) {
        animateFocus(v, hasFocus, scale = 1.015f, translationZ = 4f)
    }

    fun animateFocus(
        v: View,
        hasFocus: Boolean,
        scale: Float = 1.04f,
        translationZ: Float = 8f
    ) {
        val targetScale = if (hasFocus) scale else 1.0f
        val targetZ = if (hasFocus) translationZ else 0f

        v.animate().cancel()
        v.animate()
            .scaleX(targetScale)
            .scaleY(targetScale)
            .translationZ(targetZ)
            .setDuration(FOCUS_DURATION_MS)
            .setInterpolator(focusInterpolator)
            .start()
    }
}
