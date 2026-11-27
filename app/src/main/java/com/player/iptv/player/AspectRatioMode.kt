package com.player.iptv.player

import androidx.media3.ui.AspectRatioFrameLayout

enum class AspectRatioMode(val displayName: String, val resizeMode: Int) {
    FIT("تناسب تصویر (Fit)", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    FILL("کشش کامل (Fill)", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    ZOOM("زوم بدون تغییر نسبت (Zoom)", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FIXED_4_3("نسبت 4:3", AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH),
    FIXED_16_9("نسبت 16:9", AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT);

    fun next(): AspectRatioMode {
        val values = values()
        return values[(ordinal + 1) % values.size]
    }
}
