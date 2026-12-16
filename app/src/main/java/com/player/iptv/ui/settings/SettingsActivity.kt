package com.player.iptv.ui.settings

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.player.iptv.IptvApplication
import com.player.iptv.R
import com.player.iptv.core.session.SessionManager
import com.player.iptv.core.update.AppUpdateManager
import com.player.iptv.core.update.UpdateCheckResult
import com.player.iptv.data.repository.IptvRepository
import com.player.iptv.data.repository.SyncProgress
import com.player.iptv.tv.TvChannelSyncScheduler
import com.player.iptv.ui.login.LoginActivity
import com.player.iptv.ui.tv.TvDialogHelper
import com.player.iptv.ui.tv.TvFocusHelper
import com.player.iptv.ui.update.UpdateDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var sessionManager: SessionManager
    private lateinit var iptvRepository: IptvRepository
    private lateinit var updateManager: AppUpdateManager

    private lateinit var tvSettingsUser: TextView
    private lateinit var tvSettingsServer: TextView
    private lateinit var tvSettingsExp: TextView
    private lateinit var tvSettingsConnections: TextView
    private lateinit var tvSettingsMac: TextView
    private lateinit var tvSettingsVersion: TextView

    private lateinit var btnSettingsRefresh: Button
    private lateinit var btnSettingsClearCache: Button
    private lateinit var btnSettingsCheckUpdate: Button
    private lateinit var btnSettingsLogin: Button
    private lateinit var btnSettingsLogout: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        sessionManager = SessionManager(this)
        updateManager = AppUpdateManager(this)
        iptvRepository = IptvRepository(
            (application as IptvApplication).database,
            sessionManager
        )

        initViews()
        populateInfo()
    }

    private fun initViews() {
        tvSettingsUser = findViewById(R.id.tvSettingsUser)
        tvSettingsServer = findViewById(R.id.tvSettingsServer)
        tvSettingsExp = findViewById(R.id.tvSettingsExp)
        tvSettingsConnections = findViewById(R.id.tvSettingsConnections)
        tvSettingsMac = findViewById(R.id.tvSettingsMac)
        tvSettingsVersion = findViewById(R.id.tvSettingsVersion)

        btnSettingsRefresh = findViewById(R.id.btnSettingsRefresh)
        btnSettingsClearCache = findViewById(R.id.btnSettingsClearCache)
        btnSettingsCheckUpdate = findViewById(R.id.btnSettingsCheckUpdate)
        btnSettingsLogin = findViewById(R.id.btnSettingsLogin)
        btnSettingsLogout = findViewById(R.id.btnSettingsLogout)

        TvFocusHelper.attachButtonFocus(btnSettingsRefresh)
        TvFocusHelper.attachButtonFocus(btnSettingsClearCache)
        TvFocusHelper.attachButtonFocus(btnSettingsCheckUpdate)
        TvFocusHelper.attachButtonFocus(btnSettingsLogin)
        TvFocusHelper.attachButtonFocus(btnSettingsLogout)

        btnSettingsRefresh.setOnClickListener {
            Toast.makeText(this, "همگام‌سازی در حال انجام است...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                iptvRepository.syncAll { progress ->
                    when (progress) {
                        is SyncProgress.Completed -> {
                            TvChannelSyncScheduler.enqueueImmediateSync(this@SettingsActivity)
                            runOnUiThread {
                                Toast.makeText(this@SettingsActivity, "همگام‌سازی با موفقیت انجام شد", Toast.LENGTH_SHORT).show()
                            }
                        }
                        is SyncProgress.Failed -> {
                            runOnUiThread {
                                Toast.makeText(this@SettingsActivity, "خطا در همگام‌سازی: ${progress.error}", Toast.LENGTH_SHORT).show()
                            }
                        }
                        else -> {}
                    }
                }
            }
        }

        btnSettingsClearCache.setOnClickListener {
            lifecycleScope.launch {
                val db = (application as IptvApplication).database
                withContext(Dispatchers.IO) {
                    db.clearAllTables()
                }
                Toast.makeText(this@SettingsActivity, "حافظه دیتابیس پاک شد", Toast.LENGTH_SHORT).show()
            }
        }

        btnSettingsCheckUpdate.setOnClickListener {
            btnSettingsCheckUpdate.isEnabled = false
            btnSettingsCheckUpdate.text = "⏳ در حال بررسی به‌روزرسانی..."
            lifecycleScope.launch {
                val result = updateManager.checkForUpdate(force = true)
                btnSettingsCheckUpdate.isEnabled = true
                btnSettingsCheckUpdate.text = "⬆ بررسی به‌روزرسانی برنامه"
                when (result) {
                    is UpdateCheckResult.Available -> {
                        if (!isFinishing && !isDestroyed) {
                            UpdateDialog.show(
                                activity = this@SettingsActivity,
                                updateManager = updateManager,
                                info = result.info,
                                isManualCheck = true
                            )
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        Toast.makeText(
                            this@SettingsActivity,
                            "برنامه به‌روز است (نسخه ${updateManager.currentVersionName()})",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    is UpdateCheckResult.Error -> {
                        Toast.makeText(
                            this@SettingsActivity,
                            result.message,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

        btnSettingsLogin.setOnClickListener {
            val intent = Intent(this, LoginActivity::class.java)
            startActivity(intent)
        }

        btnSettingsLogout.setOnClickListener {
            TvDialogHelper.showConfirmDialog(
                context = this,
                icon = "🚪",
                title = "خروج از حساب کاربری",
                message = "آیا مطمئن هستید که می‌خواهید از حساب «${sessionManager.username}» خارج شوید؟ اطلاعات کانال‌ها و سشن پاک خواهد شد.",
                confirmText = "تأیید و خروج",
                confirmTextColor = getColor(R.color.accent_live)
            ) {
                lifecycleScope.launch {
                    sessionManager.clearSession()
                    TvChannelSyncScheduler.clearOnLogout(this@SettingsActivity)
                    val db = (application as IptvApplication).database
                    withContext(Dispatchers.IO) {
                        db.clearAllTables()
                    }
                    val intent = Intent(this@SettingsActivity, LoginActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    }
                    startActivity(intent)
                    finish()
                }
            }
        }

        btnSettingsRefresh.requestFocus()
    }

    private fun populateInfo() {
        tvSettingsUser.text = "نام کاربری: ${sessionManager.username}"
        tvSettingsServer.text = "آدرس سرور: ${sessionManager.serverUrl}"
        tvSettingsExp.text = "تاریخ انقضا: ${sessionManager.expirationDate.ifEmpty { "نامحدود" }}"
        tvSettingsConnections.text = "حداکثر اتصال همزمان: ${sessionManager.maxConnections}"
        tvSettingsMac.text = "MAC: ${sessionManager.getDeviceMacAddress(this)}"
        tvSettingsVersion.text = "نسخه فعلی: ${updateManager.currentVersionName()}"
    }
}
