package com.player.iptv.ui.home

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.data.repository.SyncProgress
import com.player.iptv.ui.live.LiveChannelsActivity
import com.player.iptv.ui.login.LoginActivity
import com.player.iptv.ui.settings.SettingsActivity
import com.player.iptv.ui.tv.TvDialogHelper
import com.player.iptv.ui.tv.TvFocusHelper
import com.player.iptv.ui.vod.VodListActivity
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class HomeActivity : AppCompatActivity() {

    private lateinit var sessionManager: SessionManager
    private lateinit var iptvRepository: IptvRepository

    // Ambient Backdrop
    private lateinit var ivAmbientBackground: ImageView
    private lateinit var ivHeroCinematicBackdrop: ImageView

    // Hero Showcase Views
    private lateinit var tvHeroBadge: TextView
    private lateinit var tvHeroTitle: TextView
    private lateinit var tvHeroDesc: TextView
    private lateinit var tvHeroLatestTag: TextView

    // Apple TV Floating Cards
    private lateinit var cardLiveTv: View
    private lateinit var cardMovies: View
    private lateinit var cardSeries: View
    private lateinit var cardFavorites: View

    private lateinit var ivLiveBackdrop: ImageView
    private lateinit var ivMovieBackdrop: ImageView
    private lateinit var ivSeriesBackdrop: ImageView

    private lateinit var tvLiveCount: TextView
    private lateinit var tvMovieCount: TextView
    private lateinit var tvSeriesCount: TextView

    private lateinit var btnSettings: ImageButton
    private lateinit var btnRefresh: Button
    private lateinit var btnLoginTop: Button
    private lateinit var btnLogoutTop: Button
    private lateinit var btnExitApp: Button
    private lateinit var tvUserAccount: TextView
    private lateinit var tvExpiryDate: TextView
    private lateinit var tvDeviceMacHome: TextView

    private var latestLiveName: String? = null
    private var latestMovieName: String? = null
    private var latestSeriesName: String? = null
    private var latestLiveIcon: String? = null
    private var latestMovieIcon: String? = null
    private var latestSeriesIcon: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        sessionManager = SessionManager(this)
        iptvRepository = IptvRepository(
            (application as IptvApplication).database,
            sessionManager
        )

        initViews()
        setupListeners()
        loadAccountInfo()
        observeCounts()
        checkAndAutoSync()
    }

    private fun checkAndAutoSync() {
        val db = (application as IptvApplication).database
        lifecycleScope.launch {
            val count = db.categoryDao().getCategoriesCount()
            if (count == 0) {
                refreshData()
            }
        }
    }

    private fun initViews() {
        ivAmbientBackground = findViewById(R.id.ivAmbientBackground)
        ivHeroCinematicBackdrop = findViewById(R.id.ivHeroCinematicBackdrop)

        tvHeroBadge = findViewById(R.id.tvHeroBadge)
        tvHeroTitle = findViewById(R.id.tvHeroTitle)
        tvHeroDesc = findViewById(R.id.tvHeroDesc)
        tvHeroLatestTag = findViewById(R.id.tvHeroLatestTag)

        cardLiveTv = findViewById(R.id.cardLiveTv)
        cardMovies = findViewById(R.id.cardMovies)
        cardSeries = findViewById(R.id.cardSeries)
        cardFavorites = findViewById(R.id.cardFavorites)

        ivLiveBackdrop = findViewById(R.id.ivLiveBackdrop)
        ivMovieBackdrop = findViewById(R.id.ivMovieBackdrop)
        ivSeriesBackdrop = findViewById(R.id.ivSeriesBackdrop)

        tvLiveCount = findViewById(R.id.tvLiveCount)
        tvMovieCount = findViewById(R.id.tvMovieCount)
        tvSeriesCount = findViewById(R.id.tvSeriesCount)

        btnSettings = findViewById(R.id.btnSettings)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnLoginTop = findViewById(R.id.btnLoginTop)
        btnLogoutTop = findViewById(R.id.btnLogoutTop)
        btnExitApp = findViewById(R.id.btnExitApp)

        tvUserAccount = findViewById(R.id.tvUserAccount)
        tvExpiryDate = findViewById(R.id.tvExpiryDate)
        tvDeviceMacHome = findViewById(R.id.tvDeviceMacHome)

        TvFocusHelper.attachFocusAnimation(btnSettings, 1.06f)
        TvFocusHelper.attachFocusAnimation(btnRefresh, 1.04f)
        TvFocusHelper.attachFocusAnimation(btnLoginTop, 1.04f)
        TvFocusHelper.attachFocusAnimation(btnLogoutTop, 1.04f)
        TvFocusHelper.attachFocusAnimation(btnExitApp, 1.04f)

        setupFocusChangeListeners()

        // Default focus on Live TV card
        cardLiveTv.post {
            cardLiveTv.requestFocus()
        }
    }

    private fun setupFocusChangeListeners() {
        cardLiveTv.setOnFocusChangeListener { _, hasFocus ->
            applyAppleTvCardFocus(
                focusedCard = cardLiveTv,
                hasFocus = hasFocus,
                ambientRes = R.drawable.bg_ambient_live,
                badgeText = "پخش زنده • شبکه‌های اختصاصی",
                titleText = "شبکه‌های زنده تلویزیونی",
                descText = "پخش مستقیم شبکه‌های سراسری ایران، ورزشی، سرگرمی، مستند و بین‌المللی با سریع‌ترین زمان بافرینگ و بدون قطعی.",
                tagText = "شبکه برتر: ${latestLiveName ?: "شبکه‌های ورزشی و خبری"}",
                backdropUrl = latestLiveIcon,
                fallbackArtRes = R.drawable.art_apple_live
            )
        }

        cardMovies.setOnFocusChangeListener { _, hasFocus ->
            applyAppleTvCardFocus(
                focusedCard = cardMovies,
                hasFocus = hasFocus,
                ambientRes = R.drawable.bg_ambient_movies,
                badgeText = "سینما • آرشیو فیلم‌های روز",
                titleText = "فیلم‌های سینمایی",
                descText = "بزرگترین آرشیو فیلم‌های سینمایی روز جهان با کیفیت ۴K و ۱۰۸۰p، دوبله فارسی اختصاصی و زیرنویس هماهنگ.",
                tagText = "جدیدترین: ${latestMovieName ?: "فیلم‌های روز"}",
                backdropUrl = latestMovieIcon,
                fallbackArtRes = R.drawable.art_apple_movies
            )
        }

        cardSeries.setOnFocusChangeListener { _, hasFocus ->
            applyAppleTvCardFocus(
                focusedCard = cardSeries,
                hasFocus = hasFocus,
                ambientRes = R.drawable.bg_ambient_series,
                badgeText = "سریال‌ها • مجموعه کامل",
                titleText = "سریال‌های روز دنیا",
                descText = "فصل‌های کامل محبوب‌ترین سریال‌های ایرانی و خارجی همراه با آخرین قسمت‌ها و به‌روزرسانی مستمر روزانه.",
                tagText = "جدیدترین: ${latestSeriesName ?: "سریال‌های برتر"}",
                backdropUrl = latestSeriesIcon,
                fallbackArtRes = R.drawable.art_apple_series
            )
        }

        cardFavorites.setOnFocusChangeListener { _, hasFocus ->
            applyAppleTvCardFocus(
                focusedCard = cardFavorites,
                hasFocus = hasFocus,
                ambientRes = R.drawable.bg_ambient_favorites,
                badgeText = "برگزیده‌ها و جدول پخش",
                titleText = "شبکه‌های برگزیده و راهنمای پخش",
                descText = "دسترسی سریع به لیست شبکه‌های نشان‌شده شما و جدول زمان‌بندی دقیق پخش برنامه‌ها.",
                tagText = "دسترسی سریع به علاقه‌مندی‌ها",
                backdropUrl = null,
                fallbackArtRes = R.drawable.art_apple_favorites
            )
        }
    }

    private fun applyAppleTvCardFocus(
        focusedCard: View,
        hasFocus: Boolean,
        ambientRes: Int,
        badgeText: String,
        titleText: String,
        descText: String,
        tagText: String,
        backdropUrl: String?,
        fallbackArtRes: Int
    ) {
        val allCards = listOf(cardLiveTv, cardMovies, cardSeries, cardFavorites)
        if (hasFocus) {
            // Scale and elevate focused card without changing LinearLayout child order
            focusedCard.animate()
                .scaleX(1.05f)
                .scaleY(1.05f)
                .alpha(1.0f)
                .translationZ(28f)
                .setDuration(250)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()

            // Dim other cards slightly for contrast (Apple TV style)
            allCards.filter { it != focusedCard }.forEach { otherCard ->
                otherCard.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .alpha(0.85f)
                    .translationZ(0f)
                    .setDuration(250)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }

            // Update ambient lighting
            ivAmbientBackground.setImageResource(ambientRes)

            // Update Hero Showcase
            tvHeroBadge.text = badgeText
            tvHeroTitle.text = titleText
            tvHeroDesc.text = descText
            tvHeroLatestTag.text = tagText

            // Load cinematic backdrop
            if (!backdropUrl.isNullOrEmpty()) {
                ivHeroCinematicBackdrop.load(backdropUrl) {
                    crossfade(400)
                    error(fallbackArtRes)
                }
            } else {
                ivHeroCinematicBackdrop.setImageResource(fallbackArtRes)
            }
        }
    }

    private fun setupListeners() {
        cardLiveTv.setOnClickListener {
            val intent = Intent(this, LiveChannelsActivity::class.java)
            startActivity(intent)
        }

        cardMovies.setOnClickListener {
            val intent = Intent(this, VodListActivity::class.java).apply {
                putExtra(VodListActivity.EXTRA_CONTENT_TYPE, AppConstants.TYPE_MOVIE)
            }
            startActivity(intent)
        }

        cardSeries.setOnClickListener {
            val intent = Intent(this, VodListActivity::class.java).apply {
                putExtra(VodListActivity.EXTRA_CONTENT_TYPE, AppConstants.TYPE_SERIES)
            }
            startActivity(intent)
        }

        cardFavorites.setOnClickListener {
            val intent = Intent(this, LiveChannelsActivity::class.java).apply {
                putExtra(LiveChannelsActivity.EXTRA_FILTER_FAVORITES, true)
            }
            startActivity(intent)
        }

        btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnRefresh.setOnClickListener {
            refreshData()
        }

        btnLoginTop.setOnClickListener {
            performLoginOrSwitchAccount()
        }

        btnLogoutTop.setOnClickListener {
            performLogout()
        }

        btnExitApp.setOnClickListener {
            performExitApp()
        }
    }

    private fun performLoginOrSwitchAccount() {
        val intent = Intent(this, LoginActivity::class.java)
        startActivity(intent)
    }

    private fun performLogout() {
        TvDialogHelper.showConfirmDialog(
            context = this,
            icon = "🚪",
            title = "خروج از حساب کاربری",
            message = "آیا مطمئن هستید که می‌خواهید از حساب «${sessionManager.username}» خارج شوید؟ سشن ورود و اطلاعات کانال‌ها پاک خواهد شد.",
            confirmText = "تأیید و خروج",
            confirmTextColor = getColor(R.color.accent_live)
        ) {
            lifecycleScope.launch {
                sessionManager.clearSession()
                val db = (application as IptvApplication).database
                db.clearAllTables()
                val intent = Intent(this@HomeActivity, LoginActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                startActivity(intent)
                finish()
            }
        }
    }

    private fun performExitApp() {
        TvDialogHelper.showConfirmDialog(
            context = this,
            icon = "⏻",
            title = "خروج از برنامه",
            message = "آیا می‌خواهید از برنامه E&M Player Pro خارج شوید؟",
            confirmText = "خروج از برنامه",
            confirmTextColor = getColor(R.color.accent_orange)
        ) {
            finishAffinity()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        performExitApp()
    }

    private fun loadAccountInfo() {
        tvUserAccount.text = sessionManager.username
        val expRaw = sessionManager.expirationDate
        val expSec = expRaw.toLongOrNull()
        tvExpiryDate.text = if (expSec != null && expSec > 0) {
            val sdf = java.text.SimpleDateFormat("yyyy/MM/dd", java.util.Locale.US)
            "اعتبار تا: ${sdf.format(java.util.Date(expSec * 1000L))}"
        } else if (expRaw.isNotEmpty()) {
            "اعتبار تا: $expRaw"
        } else {
            "اشتراک دائمی"
        }
        tvDeviceMacHome.text = "MAC: ${sessionManager.getDeviceMacAddress(this)}"
    }

    private fun observeCounts() {
        val db = (application as IptvApplication).database

        lifecycleScope.launch {
            db.streamDao().getStreamsByType(AppConstants.TYPE_LIVE).collectLatest { list ->
                tvLiveCount.text = "${list.size} شبکه"
            }
        }

        lifecycleScope.launch {
            db.streamDao().getStreamsByType(AppConstants.TYPE_MOVIE).collectLatest { list ->
                tvMovieCount.text = "${list.size} فیلم"
            }
        }

        lifecycleScope.launch {
            db.streamDao().getStreamsByType(AppConstants.TYPE_SERIES).collectLatest { list ->
                tvSeriesCount.text = "${list.size} سریال"
            }
        }

        // Load dynamic Apple TV poster backdrops & titles
        lifecycleScope.launch {
            iptvRepository.getFeaturedLiveStream().collectLatest { channel ->
                if (channel != null) {
                    latestLiveName = channel.name
                    latestLiveIcon = channel.streamIcon
                    if (cardLiveTv.hasFocus()) {
                        tvHeroLatestTag.text = "شبکه برتر: ${channel.name}"
                        if (!channel.streamIcon.isNullOrEmpty()) {
                            ivHeroCinematicBackdrop.load(channel.streamIcon) {
                                crossfade(400)
                                error(R.drawable.art_apple_live)
                            }
                        }
                    }
                }
            }
        }

        lifecycleScope.launch {
            iptvRepository.getLatestStream(AppConstants.TYPE_MOVIE).collectLatest { movie ->
                if (movie != null) {
                    latestMovieName = movie.name
                    latestMovieIcon = movie.streamIcon
                    if (!movie.streamIcon.isNullOrEmpty()) {
                        ivMovieBackdrop.load(movie.streamIcon) {
                            crossfade(true)
                            error(R.drawable.art_apple_movies)
                        }
                    }
                    if (cardMovies.hasFocus()) {
                        tvHeroLatestTag.text = "جدیدترین: ${movie.name}"
                        if (!movie.streamIcon.isNullOrEmpty()) {
                            ivHeroCinematicBackdrop.load(movie.streamIcon) {
                                crossfade(400)
                                error(R.drawable.art_apple_movies)
                            }
                        }
                    }
                }
            }
        }

        lifecycleScope.launch {
            iptvRepository.getLatestStream(AppConstants.TYPE_SERIES).collectLatest { series ->
                if (series != null) {
                    latestSeriesName = series.name
                    latestSeriesIcon = series.streamIcon
                    if (!series.streamIcon.isNullOrEmpty()) {
                        ivSeriesBackdrop.load(series.streamIcon) {
                            crossfade(true)
                            error(R.drawable.art_apple_series)
                        }
                    }
                    if (cardSeries.hasFocus()) {
                        tvHeroLatestTag.text = "جدیدترین: ${series.name}"
                        if (!series.streamIcon.isNullOrEmpty()) {
                            ivHeroCinematicBackdrop.load(series.streamIcon) {
                                crossfade(400)
                                error(R.drawable.art_apple_series)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun refreshData() {
        Toast.makeText(this, "در حال به‌روزرسانی محتوا...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            iptvRepository.syncAll { progress ->
                runOnUiThread {
                    when (progress) {
                        is SyncProgress.Completed -> {
                            Toast.makeText(this@HomeActivity, "همگام‌سازی انجام شد", Toast.LENGTH_SHORT).show()
                        }
                        is SyncProgress.Failed -> {
                            Toast.makeText(this@HomeActivity, "خطا: ${progress.error}", Toast.LENGTH_SHORT).show()
                        }
                        else -> {}
                    }
                }
            }
        }
    }
}
