package com.player.iptv.ui.tv

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator

object TvFocusHelper {

    /**
     * Attaches a smooth TV focus zoom & elevation animation to any View.
     */
    fun attachFocusAnimation(view: View, scale: Float = 1.04f) {
        view.setOnFocusChangeListener { v, hasFocus ->
            animateFocus(v, hasFocus, scale)
        }
    }

    fun animateFocus(v: View, hasFocus: Boolean, scale: Float = 1.04f) {
        val scaleX = if (hasFocus) scale else 1.0f
        val scaleY = if (hasFocus) scale else 1.0f
        val elevation = if (hasFocus) 16f else 0f

        v.elevation = elevation

        val animX = ObjectAnimator.ofFloat(v, View.SCALE_X, scaleX)
        val animY = ObjectAnimator.ofFloat(v, View.SCALE_Y, scaleY)

        AnimatorSet().apply {
            playTogether(animX, animY)
            duration = 180
            interpolator = DecelerateInterpolator()
            start()
        }
    }
}
