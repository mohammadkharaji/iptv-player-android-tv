package com.player.iptv.ui.settings

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.annotation.ExperimentalCoilApi
import com.player.iptv.BuildConfig
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.logging.AppLogger
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.session.WatchProgressManager
import com.player.iptv.core.update.AppUpdateManager
import com.player.iptv.core.update.UpdateCheckResult
import com.player.iptv.data.db.AppDatabase
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.data.repository.SyncProgress
import com.player.iptv.databinding.ActivitySettingsBinding
import com.player.iptv.di.AppContainer
import com.player.iptv.tv.PosterProxyProvider
import com.player.iptv.tv.TvChannelSyncScheduler
import com.player.iptv.ui.login.LoginActivity
import com.player.iptv.ui.tv.TvDialogHelper
import com.player.iptv.ui.tv.TvFocusHelper
import com.player.iptv.ui.update.UpdateDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private lateinit var container: AppContainer
    private lateinit var sessionManager: SessionManager
    private lateinit var database: AppDatabase
    private lateinit var iptvRepository: IptvRepository
    private lateinit var watchProgressManager: WatchProgressManager
    private lateinit var updateManager: AppUpdateManager

    private var isRefreshing: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        container = (application as IptvApplication).container
        sessionManager = container.sessionManager
        database = container.database
        iptvRepository = container.iptvRepository
        watchProgressManager = container.watchProgressManager
        updateManager = container.appUpdateManager

        initViews()
        lifecycleScope.launch {
            sessionManager.ensureLoaded()
            populateInfo()
        }
    }

    private fun initViews() {
        TvFocusHelper.attachButtonFocus(binding.btnSettingsRefresh)
        TvFocusHelper.attachButtonFocus(binding.btnSettingsClearCache)
        TvFocusHelper.attachButtonFocus(binding.btnSettingsCheckUpdate)
        TvFocusHelper.attachButtonFocus(binding.btnSettingsLogs)
        TvFocusHelper.attachButtonFocus(binding.btnSettingsLogin)
        TvFocusHelper.attachButtonFocus(binding.btnSettingsLogout)

        binding.btnSettingsCheckUpdate.visibility =
            if (BuildConfig.ENABLE_SELF_UPDATE) View.VISIBLE else View.GONE

        binding.btnSettingsRefresh.setOnClickListener {
            if (isRefreshing) return@setOnClickListener
            isRefreshing = true
            val originalText = binding.btnSettingsRefresh.text
            binding.btnSettingsRefresh.isEnabled = false
            binding.btnSettingsRefresh.text = getString(R.string.settings_btn_refreshing)
            Toast
                .makeText(
                    this,
                    getString(R.string.settings_sync_in_progress),
                    Toast.LENGTH_SHORT,
                ).show()

            lifecycleScope.launch {
                try {
                    iptvRepository.syncAll().collect { progress ->
                        when (progress) {
                            is SyncProgress.Completed -> {
                                AppDatabase.clearNeedsResyncV2(this@SettingsActivity)
                                TvChannelSyncScheduler.enqueueImmediateSync(this@SettingsActivity)
                                Toast
                                    .makeText(
                                        this@SettingsActivity,
                                        getString(R.string.settings_sync_success),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                            }
                            is SyncProgress.Failed -> {
                                Toast
                                    .makeText(
                                        this@SettingsActivity,
                                        getString(R.string.settings_sync_failed, progress.error),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                            }
                            else -> {}
                        }
                    }
                } finally {
                    isRefreshing = false
                    binding.btnSettingsRefresh.isEnabled = true
                    binding.btnSettingsRefresh.text = originalText
                }
            }
        }

        binding.btnSettingsClearCache.setOnClickListener {
            TvDialogHelper.showConfirmDialog(
                context = this,
                icon = "🗑",
                title = getString(R.string.settings_clear_cache_title),
                message = getString(R.string.settings_clear_cache_message),
                confirmText = getString(R.string.settings_clear_cache_confirm),
                confirmTextColor = getColor(R.color.accent_orange),
            ) {
                lifecycleScope.launch {
                    withContext(Dispatchers.IO + NonCancellable) {
                        database.epgDao().clearAll()
                        PosterProxyProvider.clearCache(this@SettingsActivity)
                        clearCoilDiskCache()
                    }
                    container.imageLoader.memoryCache?.clear()
                    AppDatabase.setNeedsResyncV2(this@SettingsActivity)
                    Toast
                        .makeText(
                            this@SettingsActivity,
                            getString(R.string.settings_clear_cache_done),
                            Toast.LENGTH_SHORT,
                        ).show()
                }
            }
        }

        binding.btnSettingsCheckUpdate.setOnClickListener {
            if (!BuildConfig.ENABLE_SELF_UPDATE) return@setOnClickListener
            binding.btnSettingsCheckUpdate.isEnabled = false
            binding.btnSettingsCheckUpdate.text = getString(R.string.settings_btn_checking_update)
            lifecycleScope.launch {
                val result = updateManager.checkForUpdate(force = true)
                binding.btnSettingsCheckUpdate.isEnabled = true
                binding.btnSettingsCheckUpdate.text = getString(R.string.settings_btn_check_update)
                when (result) {
                    is UpdateCheckResult.Available -> {
                        if (!isFinishing && !isDestroyed) {
                            UpdateDialog.show(
                                activity = this@SettingsActivity,
                                updateManager = updateManager,
                                info = result.info,
                                isManualCheck = true,
                            )
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        Toast
                            .makeText(
                                this@SettingsActivity,
                                getString(
                                    R.string.settings_up_to_date,
                                    updateManager.currentVersionName(),
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                    }
                    is UpdateCheckResult.Error -> {
                        Toast
                            .makeText(
                                this@SettingsActivity,
                                result.message,
                                Toast.LENGTH_LONG,
                            ).show()
                    }
                }
            }
        }

        binding.btnSettingsLogs.setOnClickListener {
            showLogsDialog()
        }

        binding.btnSettingsLogin.setOnClickListener {
            val intent =
                Intent(this, LoginActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
            startActivity(intent)
            finish()
        }

        binding.btnSettingsLogout.setOnClickListener {
            TvDialogHelper.showConfirmDialog(
                context = this,
                icon = "🚪",
                title = getString(R.string.settings_logout_title),
                message = getString(R.string.settings_logout_message, sessionManager.username),
                confirmText = getString(R.string.action_confirm_exit),
                confirmTextColor = getColor(R.color.accent_live),
            ) {
                val appCtx = applicationContext
                val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                lifecycleScope.launch {
                    cleanupScope
                        .launch {
                            watchProgressManager.clearAll()
                            database.clearAllTables()
                            PosterProxyProvider.clearCache(appCtx)
                            clearCoilDiskCache()
                        }.join()
                    container.imageLoader.memoryCache?.clear()
                    sessionManager.clearSession()
                    TvChannelSyncScheduler.clearOnLogout(appCtx)
                    val intent =
                        Intent(this@SettingsActivity, LoginActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        }
                    startActivity(intent)
                    finish()
                }
            }
        }

        binding.btnSettingsRefresh.requestFocus()
    }

    private fun showLogsDialog() {
        lifecycleScope.launch {
            val logContent =
                withContext(Dispatchers.IO) {
                    AppLogger.readRecentLines(200)
                }
            val displayText =
                buildString {
                    appendLine(getString(R.string.settings_logs_path_format, AppLogger.logFilePath()))
                    appendLine("---")
                    append(logContent.ifBlank { getString(R.string.settings_logs_empty) })
                }
            val padding = (20 * resources.displayMetrics.density).toInt()
            val textView =
                TextView(this@SettingsActivity).apply {
                    text = displayText
                    typeface = Typeface.MONOSPACE
                    textSize = 11f
                    setTextColor(getColor(R.color.text_primary))
                    setTextIsSelectable(true)
                    setPadding(padding, padding, padding, padding)
                }
            val scrollView =
                ScrollView(this@SettingsActivity).apply {
                    addView(textView)
                    post { fullScroll(View.FOCUS_DOWN) }
                }
            AlertDialog
                .Builder(this@SettingsActivity)
                .setTitle(R.string.settings_logs_title)
                .setView(scrollView)
                .setNeutralButton(R.string.settings_logs_clear) { _, _ ->
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) { AppLogger.clear() }
                        Toast
                            .makeText(
                                this@SettingsActivity,
                                R.string.settings_logs_cleared,
                                Toast.LENGTH_SHORT,
                            ).show()
                    }
                }.setPositiveButton(R.string.settings_logs_close, null)
                .show()
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun clearCoilDiskCache() {
        container.imageLoader.diskCache?.clear()
    }

    private suspend fun populateInfo() {
        val mac =
            withContext(Dispatchers.IO) {
                sessionManager.getDeviceMacAddress(this@SettingsActivity)
            }
        val expValue = formatExpirationDate(sessionManager.expirationDate)
        binding.tvSettingsUser.text = getString(R.string.settings_user_format, sessionManager.username)
        binding.tvSettingsServer.text = getString(R.string.settings_server_format, sessionManager.serverUrl)
        binding.tvSettingsExp.text = getString(R.string.settings_exp_format, expValue)
        binding.tvSettingsConnections.text =
            getString(R.string.settings_connections_format, sessionManager.maxConnections.toString())
        binding.tvSettingsMac.text = getString(R.string.settings_mac_format, mac)
        binding.tvSettingsVersion.text =
            getString(R.string.settings_version_format, updateManager.currentVersionName())
    }

    private fun formatExpirationDate(rawExp: String): String {
        val trimmed = rawExp.trim()
        if (trimmed.isEmpty() || trimmed == "0" || trimmed.equals("null", ignoreCase = true)) {
            return getString(R.string.settings_exp_unlimited)
        }
        val epoch = trimmed.toLongOrNull() ?: return trimmed
        if (epoch <= 0L) return getString(R.string.settings_exp_unlimited)
        val epochMs = if (epoch > 10_000_000_000L) epoch else epoch * 1000L
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(epochMs))
        }.getOrDefault(trimmed)
    }
}
