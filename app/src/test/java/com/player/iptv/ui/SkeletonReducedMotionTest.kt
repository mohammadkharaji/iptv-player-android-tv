package com.player.iptv.ui

import android.animation.ObjectAnimator
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.testutil.MainDispatcherRule
import com.player.iptv.testutil.TestSqliteLoader
import com.player.iptv.ui.live.LiveChannelsActivity
import com.player.iptv.ui.vod.VodListActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(AndroidJUnit4::class)
@Config(application = IptvApplication::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class SkeletonReducedMotionTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var app: IptvApplication

    @Before
    fun setUp() {
        TestSqliteLoader.ensureLoaded()
        AppDatabase.clearInstanceForTests()
        app = ApplicationProvider.getApplicationContext()
        SessionManager.clearStoreForTests(app)
        WatchProgressManager.clearStoreForTests(app.container.database.watchProgressDao())
        runBlocking {
            withContext(Dispatchers.IO) {
                app.container.database.clearAllTables()
            }
        }
    }

    @After
    fun tearDown() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f)
        runBlocking {
            withTimeout(5_000L) {
                app.container.watchProgressManager.awaitPendingWrites()
                app.container.sessionManager.awaitPendingWrites()
            }
            withContext(Dispatchers.IO) {
                app.container.database.clearAllTables()
            }
        }
        WatchProgressManager.clearStoreForTests(app.container.database.watchProgressDao())
        SessionManager.clearStoreForTests(app)
        AppDatabase.clearInstanceForTests()
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!condition() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun liveChannelsActivity_whenReducedMotionEnabled_snapsSkeletonAlphaAndCleansUpOnDestroy() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val controller =
            Robolectric
                .buildActivity(LiveChannelsActivity::class.java)
                .create()
                .start()
                .resume()
        val activity = controller.get()
        try {
            val skeletonView = activity.findViewById<View>(R.id.skeletonLiveChannels)
            waitUntil { skeletonView.visibility == View.GONE }

            val showMethod =
                LiveChannelsActivity::class.java.getDeclaredMethod("showChannelSkeleton", Boolean::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
            val animatorField =
                LiveChannelsActivity::class.java.getDeclaredField("skeletonAnimator").apply {
                    isAccessible = true
                }

            showMethod.invoke(activity, true)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertEquals(View.VISIBLE, skeletonView.visibility)
            assertEquals(0.7f, skeletonView.alpha, 0.001f)
            val animator = animatorField.get(activity) as? ObjectAnimator
            assertTrue("No running infinite animator expected under reduced motion", animator?.isRunning != true)

            showMethod.invoke(activity, false)
            assertEquals(View.GONE, skeletonView.visibility)
            assertEquals(1.0f, skeletonView.alpha, 0.001f)
        } finally {
            controller.pause().stop().destroy()
        }

        val animatorField =
            LiveChannelsActivity::class.java.getDeclaredField("skeletonAnimator").apply {
                isAccessible = true
            }
        assertNull(animatorField.get(activity))
    }

    @Test
    fun vodListActivity_whenReducedMotionEnabled_snapsSkeletonAlphaAndCleansUpOnDestroy() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val controller =
            Robolectric
                .buildActivity(VodListActivity::class.java)
                .create()
                .start()
                .resume()
        val activity = controller.get()
        try {
            val emptyView = activity.findViewById<View>(R.id.layoutVodEmpty)
            waitUntil { emptyView.visibility == View.VISIBLE }

            val showMethod =
                VodListActivity::class.java.getDeclaredMethod("showVodSkeleton", Boolean::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
            val animatorField =
                VodListActivity::class.java.getDeclaredField("skeletonAnimator").apply {
                    isAccessible = true
                }

            showMethod.invoke(activity, true)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val skeletonView = activity.findViewById<View>(R.id.skeletonVodGrid)
            assertEquals(View.VISIBLE, skeletonView.visibility)
            assertEquals(0.7f, skeletonView.alpha, 0.001f)
            val animator = animatorField.get(activity) as? ObjectAnimator
            assertTrue("No running infinite animator expected under reduced motion", animator?.isRunning != true)

            showMethod.invoke(activity, false)
            assertEquals(View.GONE, skeletonView.visibility)
            assertEquals(1.0f, skeletonView.alpha, 0.001f)
        } finally {
            controller.pause().stop().destroy()
        }

        val animatorField =
            VodListActivity::class.java.getDeclaredField("skeletonAnimator").apply {
                isAccessible = true
            }
        assertNull(animatorField.get(activity))
    }
}
