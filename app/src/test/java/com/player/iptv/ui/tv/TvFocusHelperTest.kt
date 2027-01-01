package com.player.iptv.ui.tv

import android.app.Application
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.animation.PathInterpolator
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.testutil.TestSqliteLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class TvFocusHelperTest {
    private lateinit var app: Application

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        TvFocusHelper.resetMotionCacheForTest()
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun whenAnimatorDurationScaleIsZero_animateFocusAppliesTargetScaleAndElevationImmediatelyWithZeroDuration() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val view = View(app)

        TvFocusHelper.animateCardFocus(view, true)
        assertTrue(TvFocusHelper.isReducedMotionEnabled(app))
        assertEquals(1.05f, view.scaleX, 0.0001f)
        assertEquals(1.05f, view.scaleY, 0.0001f)
        assertEquals(16f, view.translationZ, 0.0001f)

        TvFocusHelper.animateCardFocus(view, false)
        assertEquals(1.0f, view.scaleX, 0.0001f)
        assertEquals(1.0f, view.scaleY, 0.0001f)
        assertEquals(0f, view.translationZ, 0.0001f)
    }

    @Test
    fun whenAnimatorDurationScaleIsNormal_animateFocusUsesPathInterpolatorAndPositiveDurationWithoutCrashing() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f)
        val view = View(app)

        TvFocusHelper.animateButtonFocus(view, true)
        assertTrue(view.animate().interpolator is PathInterpolator)
        assertEquals(160L, view.animate().duration)
        Shadows.shadowOf(Looper.getMainLooper()).runToEndOfTasks()

        TvFocusHelper.animateRowFocus(view, true)
        assertTrue(view.animate().interpolator is PathInterpolator)
        assertEquals(160L, view.animate().duration)
        Shadows.shadowOf(Looper.getMainLooper()).runToEndOfTasks()
    }
}
