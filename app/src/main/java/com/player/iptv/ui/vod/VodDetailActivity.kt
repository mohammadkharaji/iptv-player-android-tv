package com.player.iptv.ui.vod

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.constants.AppConstants
import com.player.iptv.core.session.SessionManager
import com.player.iptv.data.model.EpisodeModel
import com.player.iptv.data.model.SeasonModel
import com.player.iptv.data.model.SeriesInfoResponse
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.ui.player.PlayerActivity
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.launch

class VodDetailActivity : AppCompatActivity() {

    private lateinit var iptvRepository: IptvRepository
    private lateinit var sessionManager: SessionManager

    private lateinit var ivDetailPoster: ImageView
    private lateinit var tvDetailTitle: TextView
    private lateinit var tvDetailRating: TextView
    private lateinit var tvDetailYear: TextView
    private lateinit var tvDetailGenre: TextView
    private lateinit var tvDetailRunTime: TextView
    private lateinit var tvDetailPlot: TextView
    private lateinit var tvDetailCast: TextView

    private lateinit var btnPlayVod: AppCompatButton
    private lateinit var btnPlayFromStart: AppCompatButton
    private lateinit var btnVodFavorite: AppCompatButton
    private lateinit var watchProgressManager: com.player.iptv.core.session.WatchProgressManager

    // Series views
    private lateinit var layoutSeriesLoading: View
    private lateinit var layoutSeriesSection: View
    private lateinit var tvTotalSeasonsBadge: TextView
    private lateinit var rvSeasons: RecyclerView
    private lateinit var tvEpisodesHeader: TextView
    private lateinit var tvEpisodesCountBadge: TextView
    private lateinit var rvEpisodes: RecyclerView
    private lateinit var tvEpisodesEmpty: TextView

    private lateinit var seasonAdapter: SeasonAdapter
    private lateinit var episodeAdapter: EpisodeAdapter

    private var streamId: Int = -1
    private var streamName: String = ""
    private var streamType: String = AppConstants.TYPE_MOVIE
    private var containerExt: String = "mp4"
    private var seriesCoverUrl: String? = null

    private var seriesDetails: SeriesInfoResponse? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_vod_detail)

        sessionManager = SessionManager(this)
        iptvRepository = IptvRepository(
            (application as IptvApplication).database,
            sessionManager
        )

        streamId = intent.getIntExtra(EXTRA_STREAM_ID, -1)
        streamName = intent.getStringExtra(EXTRA_STREAM_NAME) ?: "محتوا"
        seriesCoverUrl = intent.getStringExtra(EXTRA_STREAM_ICON)
        streamType = intent.getStringExtra(EXTRA_STREAM_TYPE) ?: AppConstants.TYPE_MOVIE
        containerExt = intent.getStringExtra(EXTRA_CONTAINER) ?: "mp4"

        initViews()
        loadLocalMetadata()

        if (streamType == AppConstants.TYPE_SERIES) {
            setupSeriesUI()
            loadSeriesOnlineDetails()
        } else {
            setupMovieUI()
            loadMovieOnlineDetails()
        }
    }

    private fun initViews() {
        ivDetailPoster = findViewById(R.id.ivDetailPoster)
        tvDetailTitle = findViewById(R.id.tvDetailTitle)
        tvDetailRating = findViewById(R.id.tvDetailRating)
        tvDetailYear = findViewById(R.id.tvDetailYear)
        tvDetailGenre = findViewById(R.id.tvDetailGenre)
        tvDetailRunTime = findViewById(R.id.tvDetailRunTime)
        tvDetailPlot = findViewById(R.id.tvDetailPlot)
        tvDetailCast = findViewById(R.id.tvDetailCast)

        btnPlayVod = findViewById(R.id.btnPlayVod)
        btnPlayFromStart = findViewById(R.id.btnPlayFromStart)
        btnVodFavorite = findViewById(R.id.btnVodFavorite)
        watchProgressManager = com.player.iptv.core.session.WatchProgressManager(this)

        layoutSeriesLoading = findViewById(R.id.layoutSeriesLoading)
        layoutSeriesSection = findViewById(R.id.layoutSeriesSection)
        tvTotalSeasonsBadge = findViewById(R.id.tvTotalSeasonsBadge)
        rvSeasons = findViewById(R.id.rvSeasons)
        tvEpisodesHeader = findViewById(R.id.tvEpisodesHeader)
        tvEpisodesCountBadge = findViewById(R.id.tvEpisodesCountBadge)
        rvEpisodes = findViewById(R.id.rvEpisodes)
        tvEpisodesEmpty = findViewById(R.id.tvEpisodesEmpty)

        tvDetailTitle.text = streamName

        if (!seriesCoverUrl.isNullOrEmpty()) {
            ivDetailPoster.load(seriesCoverUrl) {
                crossfade(true)
                placeholder(R.drawable.bg_tv_card)
                error(R.drawable.bg_tv_card)
            }
        }

        TvFocusHelper.attachFocusAnimation(btnPlayVod, 1.05f)
        TvFocusHelper.attachFocusAnimation(btnPlayFromStart, 1.05f)
        TvFocusHelper.attachFocusAnimation(btnVodFavorite, 1.05f)

        btnVodFavorite.setOnClickListener {
            val db = (application as IptvApplication).database
            lifecycleScope.launch {
                val stream = db.streamDao().getStreamById(streamId)
                if (stream != null) {
                    val newFav = !stream.isFavorite
                    db.streamDao().setFavorite(streamId, newFav)
                    updateFavoriteButton(newFav)
                    Toast.makeText(
                        this@VodDetailActivity,
                        if (newFav) "به علاقه‌مندی‌ها اضافه شد" else "از علاقه‌مندی‌ها حذف شد",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun updateFavoriteButton(isFavorite: Boolean) {
        btnVodFavorite.text = "علاقه‌مندی‌ها"
        btnVodFavorite.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (isFavorite) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark_outline,
            0, 0, 0
        )
        btnVodFavorite.setBackgroundResource(
            if (isFavorite) R.drawable.bg_detail_btn_glass_active else R.drawable.bg_detail_btn_glass
        )
    }

    private fun loadLocalMetadata() {
        val db = (application as IptvApplication).database
        lifecycleScope.launch {
            val stream = db.streamDao().getStreamById(streamId)
            stream?.let {
                updateFavoriteButton(it.isFavorite)
                tvDetailRating.text = if (!it.rating.isNullOrEmpty()) "★ ${it.rating}" else "★ 7.5"
                tvDetailGenre.text = if (streamType == AppConstants.TYPE_MOVIE) {
                    "فرمت: ${it.containerExtension?.uppercase() ?: "MP4"}"
                } else {
                    "سریال تلویزیونی (TV Series)"
                }
            }
        }
    }

    private fun setupMovieUI() {
        btnPlayVod.visibility = View.VISIBLE
        layoutSeriesSection.visibility = View.GONE
        layoutSeriesLoading.visibility = View.GONE

        refreshActionButtons()

        btnPlayVod.setOnClickListener {
            launchMoviePlayer(startFromZero = false)
        }

        btnPlayFromStart.setOnClickListener {
            launchMoviePlayer(startFromZero = true)
        }

        btnPlayVod.requestFocus()
    }

    private fun launchMoviePlayer(startFromZero: Boolean) {
        watchProgressManager.recordLastSeen(AppConstants.TYPE_MOVIE, streamId)
        val streamUrl = sessionManager.buildVodStreamUrl(streamId, containerExt)
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_STREAM_ID, streamId)
            putExtra(PlayerActivity.EXTRA_STREAM_NAME, streamName)
            putExtra(PlayerActivity.EXTRA_STREAM_URL, streamUrl)
            putExtra(PlayerActivity.EXTRA_STREAM_TYPE, streamType)
            putExtra(PlayerActivity.EXTRA_START_FROM_ZERO, startFromZero)
        }
        startActivity(intent)
    }

    private fun loadMovieOnlineDetails() {
        tvDetailPlot.text = "در حال بارگذاری خلاصه و اطلاعات فیلم..."
        lifecycleScope.launch {
            val response = iptvRepository.fetchVodDetails(streamId)
            val info = response?.info
            if (info != null) {
                if (!info.name.isNullOrEmpty()) {
                    tvDetailTitle.text = info.name
                }
                val ratingVal = info.rating?.takeIf { it.isNotBlank() }
                if (ratingVal != null) {
                    val rFormatted = ratingVal.toDoubleOrNull()?.let { "%.1f".format(it) } ?: ratingVal
                    tvDetailRating.text = "★ $rFormatted / 10"
                }
                if (!info.releaseDate.isNullOrEmpty()) {
                    tvDetailYear.visibility = View.VISIBLE
                    tvDetailYear.text = info.releaseDate.take(4)
                }
                if (!info.genre.isNullOrEmpty()) {
                    tvDetailGenre.text = info.genre
                }
                val runTime = info.duration ?: info.episodeRunTime?.let { "$it دقیقه" }
                if (!runTime.isNullOrEmpty()) {
                    tvDetailRunTime.visibility = View.VISIBLE
                    tvDetailRunTime.text = runTime
                }
                val plotText = info.plot?.takeIf { it.isNotBlank() } ?: info.description
                if (!plotText.isNullOrEmpty()) {
                    tvDetailPlot.text = plotText
                } else {
                    tvDetailPlot.text = "خلاصه داستانی برای این فیلم ثبت نشده است."
                }
                val castText = info.cast?.takeIf { it.isNotBlank() } ?: info.actors
                if (!castText.isNullOrEmpty()) {
                    tvDetailCast.visibility = View.VISIBLE
                    tvDetailCast.text = "بازیگران: $castText"
                }
                val posterUrl = info.coverBig ?: info.movieImage
                if (!posterUrl.isNullOrEmpty() && seriesCoverUrl.isNullOrEmpty()) {
                    seriesCoverUrl = posterUrl
                    ivDetailPoster.load(posterUrl) {
                        crossfade(true)
                    }
                }
            } else {
                tvDetailPlot.text = "خلاصه داستانی برای این فیلم در دسترس نیست."
            }
        }
    }

    private fun setupSeriesUI() {
        btnPlayVod.visibility = View.VISIBLE
        layoutSeriesSection.visibility = View.VISIBLE
        layoutSeriesLoading.visibility = View.VISIBLE

        refreshActionButtons()

        btnPlayVod.setOnClickListener {
            launchSeriesCta(startFromZero = false)
        }

        btnPlayFromStart.setOnClickListener {
            launchSeriesCta(startFromZero = true)
        }

        // 1. Setup Seasons RecyclerView (Horizontal)
        seasonAdapter = SeasonAdapter { season ->
            onSeasonSelected(season)
        }
        rvSeasons.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvSeasons.adapter = seasonAdapter

        // 2. Setup Episodes RecyclerView (Horizontal)
        episodeAdapter = EpisodeAdapter(seriesCoverUrl) { episode ->
            playEpisode(episode)
        }
        rvEpisodes.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvEpisodes.adapter = episodeAdapter
    }

    private fun loadSeriesOnlineDetails() {
        lifecycleScope.launch {
            val response = iptvRepository.fetchSeriesDetails(streamId)
            layoutSeriesLoading.visibility = View.GONE

            if (response != null) {
                seriesDetails = response

                // Update metadata from online info
                val info = response.info
                if (info != null) {
                    if (!info.name.isNullOrEmpty()) {
                        tvDetailTitle.text = info.name
                    }
                    if (!info.rating.isNullOrEmpty()) {
                        tvDetailRating.text = "★ ${info.rating} / 10"
                    }
                    if (!info.releaseDate.isNullOrEmpty()) {
                        tvDetailYear.visibility = View.VISIBLE
                        tvDetailYear.text = info.releaseDate.take(4)
                    }
                    if (!info.genre.isNullOrEmpty()) {
                        tvDetailGenre.text = info.genre
                    }
                    if (!info.episodeRunTime.isNullOrEmpty()) {
                        tvDetailRunTime.visibility = View.VISIBLE
                        tvDetailRunTime.text = "${info.episodeRunTime} دقیقه"
                    }
                    if (!info.plot.isNullOrEmpty()) {
                        tvDetailPlot.text = info.plot
                    }
                    if (!info.cast.isNullOrEmpty()) {
                        tvDetailCast.visibility = View.VISIBLE
                        tvDetailCast.text = "بازیگران: ${info.cast}"
                    }
                    if (!info.cover.isNullOrEmpty() && seriesCoverUrl.isNullOrEmpty()) {
                        seriesCoverUrl = info.cover
                        ivDetailPoster.load(info.cover) {
                            crossfade(true)
                        }
                    }
                }

                // Setup Seasons
                val seasonsList = mutableListOf<SeasonModel>()
                if (!response.seasons.isNullOrEmpty()) {
                    seasonsList.addAll(response.seasons)
                } else if (!response.episodes.isNullOrEmpty()) {
                    // Create season models from episodes map keys
                    response.episodes.keys.sortedBy { it.toIntOrNull() ?: 1 }.forEach { sKey ->
                        val sNum = sKey.toIntOrNull() ?: 1
                        val count = response.episodes[sKey]?.size ?: 0
                        seasonsList.add(SeasonModel(seasonNumber = sNum, name = "فصل $sNum", episodeCount = count))
                    }
                }

                if (seasonsList.isNotEmpty()) {
                    tvTotalSeasonsBadge.text = "${seasonsList.size} فصل"
                    seasonAdapter.submitList(seasonsList)

                    // Default select first season
                    val firstSeason = seasonsList.first()
                    onSeasonSelected(firstSeason)

                    // Auto-focus first season tab
                    rvSeasons.post {
                        rvSeasons.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                    }
                } else {
                    tvEpisodesEmpty.visibility = View.VISIBLE
                    tvEpisodesEmpty.text = "هیچ فصل و قسمتی برای این سریال ثبت نشده است"
                }
            } else {
                tvEpisodesEmpty.visibility = View.VISIBLE
                tvEpisodesEmpty.text = "خطا در دریافت لیست قسمت‌ها از سرور"
            }
        }
    }

    private fun onSeasonSelected(season: SeasonModel) {
        val sNum = season.seasonNumber
        val nameStr = season.name?.takeIf { it.isNotBlank() } ?: "فصل $sNum"
        tvEpisodesHeader.text = "قسمت‌های $nameStr"

        val episodes = getEpisodesForSeason(sNum)
        tvEpisodesCountBadge.text = "${episodes.size} قسمت"

        if (episodes.isNotEmpty()) {
            tvEpisodesEmpty.visibility = View.GONE
            rvEpisodes.visibility = View.VISIBLE
            episodeAdapter.submitList(episodes)
        } else {
            tvEpisodesEmpty.visibility = View.VISIBLE
            rvEpisodes.visibility = View.GONE
            tvEpisodesEmpty.text = "هیچ قسمتی برای $nameStr ثبت نشده است"
        }
    }

    private fun getEpisodesForSeason(seasonNumber: Int): List<EpisodeModel> {
        val allEpisodes = seriesDetails?.episodes ?: return emptyList()

        // 1. Try key by string season number (e.g. "1")
        allEpisodes[seasonNumber.toString()]?.let { return it }

        // 2. Try two-digit format (e.g. "01")
        allEpisodes["%02d".format(seasonNumber)]?.let { return it }

        // 3. Search across all lists where episode.season matches
        for ((_, list) in allEpisodes) {
            val matched = list.filter { it.season == seasonNumber }
            if (matched.isNotEmpty()) return matched
        }

        // 4. Fallback if only 1 season
        if (allEpisodes.size == 1) {
            return allEpisodes.values.first()
        }

        return emptyList()
    }

    private fun refreshActionButtons() {
        if (streamType == AppConstants.TYPE_MOVIE) {
            val resumePos = watchProgressManager.getResumePosition(streamId)
            btnPlayVod.text = if (resumePos > 0L) "ادامه پخش" else "پخش فیلم"
            btnPlayFromStart.visibility = if (resumePos > 0L) View.VISIBLE else View.GONE
        } else {
            val lastEp = watchProgressManager.getLastEpisode(streamId)
            val resumePos = if (lastEp != null) watchProgressManager.getResumePosition(lastEp.episodeId) else 0L
            btnPlayVod.text = if (resumePos > 0L) "ادامه پخش" else "پخش"
            btnPlayFromStart.visibility = if (resumePos > 0L) View.VISIBLE else View.GONE
        }
    }

    private fun launchSeriesCta(startFromZero: Boolean) {
        val lastEp = watchProgressManager.getLastEpisode(streamId)
        if (lastEp != null) {
            val matchedEp = findEpisodeById(lastEp.episodeId)
            if (matchedEp != null) {
                playEpisode(matchedEp, startFromZero)
                return
            }
            watchProgressManager.recordLastSeen(AppConstants.TYPE_SERIES, streamId)
            val url = sessionManager.buildSeriesStreamUrl(lastEp.episodeId, lastEp.containerExt)
            val intent = Intent(this, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_STREAM_ID, lastEp.episodeId)
                putExtra(PlayerActivity.EXTRA_STREAM_NAME, lastEp.title)
                putExtra(PlayerActivity.EXTRA_STREAM_URL, url)
                putExtra(PlayerActivity.EXTRA_STREAM_TYPE, AppConstants.TYPE_SERIES)
                putExtra(PlayerActivity.EXTRA_START_FROM_ZERO, startFromZero)
                putExtra(PlayerActivity.EXTRA_SERIES_ID, streamId)
            }
            startActivity(intent)
        } else {
            val firstSeason = seriesDetails?.episodes?.keys?.minByOrNull { it.toIntOrNull() ?: Int.MAX_VALUE }
            val firstEp = firstSeason?.let { seriesDetails?.episodes?.get(it)?.firstOrNull() }
            if (firstEp != null) {
                playEpisode(firstEp, startFromZero)
            } else {
                Toast.makeText(this, "لطفاً یک قسمت را انتخاب کنید", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshActionButtons()
        if (streamType == AppConstants.TYPE_SERIES && ::episodeAdapter.isInitialized) {
            episodeAdapter.notifyDataSetChanged()
        }
    }

    private fun getAllEpisodesOrdered(): List<EpisodeModel> {
        val episodesMap = seriesDetails?.episodes ?: return emptyList()
        return episodesMap.keys
            .sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
            .flatMap { key -> episodesMap[key].orEmpty() }
    }

    private fun findEpisodeById(episodeId: Int): EpisodeModel? {
        return getAllEpisodesOrdered().firstOrNull { it.id.toIntOrNull() == episodeId }
    }

    private fun buildRemainingEpisodeQueue(clickedEpisode: EpisodeModel, clickedEpId: Int): List<EpisodeModel> {
        val allOrdered = getAllEpisodesOrdered()
        val startIndex = allOrdered.indexOfFirst { it.id.toIntOrNull() == clickedEpId }
        if (startIndex < 0) return listOf(clickedEpisode)
        val endIndex = minOf(allOrdered.size, startIndex + MAX_EPISODE_QUEUE_SIZE)
        return allOrdered.subList(startIndex, endIndex)
    }

    private fun playEpisode(episode: EpisodeModel, startFromZero: Boolean = false) {
        val epId = episode.id.toIntOrNull() ?: return
        val ext = episode.containerExtension.takeIf { it.isNotBlank() } ?: "mp4"
        val fullTitle = "${streamName} - فصل ${episode.season} قسمت ${episode.episodeNum}"

        watchProgressManager.recordLastSeen(AppConstants.TYPE_SERIES, streamId)
        watchProgressManager.recordLastEpisode(streamId, epId, fullTitle, ext)

        val remainingQueue = buildRemainingEpisodeQueue(episode, epId)
        val validQueue = remainingQueue.mapNotNull { ep ->
            val qId = ep.id.toIntOrNull() ?: return@mapNotNull null
            val qExt = ep.containerExtension.takeIf { it.isNotBlank() } ?: "mp4"
            val qTitle = "${streamName} - فصل ${ep.season} قسمت ${ep.episodeNum}"
            val qUrl = sessionManager.buildSeriesStreamUrl(qId, qExt)
            Quad(qId, qTitle, qUrl, qExt)
        }

        val queueIds = IntArray(validQueue.size) { validQueue[it].id }
        val queueTitles = ArrayList<String>(validQueue.size).apply {
            validQueue.forEach { add(it.title) }
        }
        val queueUrls = ArrayList<String>(validQueue.size).apply {
            validQueue.forEach { add(it.url) }
        }
        val queueExts = ArrayList<String>(validQueue.size).apply {
            validQueue.forEach { add(it.ext) }
        }

        val episodeStreamUrl = sessionManager.buildSeriesStreamUrl(epId, ext)
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_STREAM_ID, epId)
            putExtra(PlayerActivity.EXTRA_STREAM_NAME, fullTitle)
            putExtra(PlayerActivity.EXTRA_STREAM_URL, episodeStreamUrl)
            putExtra(PlayerActivity.EXTRA_STREAM_TYPE, AppConstants.TYPE_SERIES)
            putExtra(PlayerActivity.EXTRA_START_FROM_ZERO, startFromZero)
            putExtra(PlayerActivity.EXTRA_SERIES_ID, streamId)
            putExtra(PlayerActivity.EXTRA_EPISODE_QUEUE_IDS, queueIds)
            putStringArrayListExtra(PlayerActivity.EXTRA_EPISODE_QUEUE_TITLES, queueTitles)
            putStringArrayListExtra(PlayerActivity.EXTRA_EPISODE_QUEUE_URLS, queueUrls)
            putStringArrayListExtra(PlayerActivity.EXTRA_EPISODE_QUEUE_EXTS, queueExts)
            putExtra(PlayerActivity.EXTRA_EPISODE_QUEUE_INDEX, 0)
        }
        startActivity(intent)
    }

    private data class Quad(val id: Int, val title: String, val url: String, val ext: String)

    companion object {
        const val EXTRA_STREAM_ID = "extra_stream_id"
        const val EXTRA_STREAM_NAME = "extra_stream_name"
        const val EXTRA_STREAM_ICON = "extra_stream_icon"
        const val EXTRA_STREAM_TYPE = "extra_stream_type"
        const val EXTRA_CONTAINER = "extra_container"
        private const val MAX_EPISODE_QUEUE_SIZE = 50
    }
}
