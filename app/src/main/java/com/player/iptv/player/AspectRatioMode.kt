package com.player.iptv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import com.player.iptv.R

@OptIn(UnstableApi::class)
enum class AspectRatioMode(
    val displayName: String,
    @StringRes val displayNameRes: Int,
    val resizeMode: Int,
    val forcedAspectRatio: Float? = null,
) {
    FIT("تناسب تصویر (Fit)", R.string.aspect_fit, AspectRatioFrameLayout.RESIZE_MODE_FIT, null),
    FILL("کشش کامل (Fill)", R.string.aspect_fill, AspectRatioFrameLayout.RESIZE_MODE_FILL, null),
    ZOOM("زوم بدون تغییر نسبت (Zoom)", R.string.aspect_zoom, AspectRatioFrameLayout.RESIZE_MODE_ZOOM, null),
    FIXED_4_3("نسبت 4:3", R.string.aspect_4_3, AspectRatioFrameLayout.RESIZE_MODE_FIT, 4f / 3f),
    FIXED_16_9("نسبت 16:9", R.string.aspect_16_9, AspectRatioFrameLayout.RESIZE_MODE_FIT, 16f / 9f),
    ;

    fun displayName(context: Context): String = context.getString(displayNameRes)

    fun next(): AspectRatioMode {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }
}
