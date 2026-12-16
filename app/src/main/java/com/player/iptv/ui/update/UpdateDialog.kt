package com.player.iptv.ui.update

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.lifecycle.lifecycleScope
import com.player.iptv.R
import com.player.iptv.core.update.AppUpdateManager
import com.player.iptv.core.update.UpdateInfo
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

object UpdateDialog {

    fun show(
        activity: AppCompatActivity,
        updateManager: AppUpdateManager,
        info: UpdateInfo,
        isManualCheck: Boolean = false
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_app_update, null)
        dialog.setContentView(view)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val density = activity.resources.displayMetrics.density
        val surfaceBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setColor(Color.parseColor("#F0121620"))
            setStroke((1f * density).toInt(), Color.parseColor("#2BFFFFFF"))
        }
        view.findViewById<View>(R.id.layoutUpdateRoot).background = surfaceBg

        val tvTitle = view.findViewById<TextView>(R.id.tvUpdateTitle)
        val tvVersions = view.findViewById<TextView>(R.id.tvUpdateVersions)
        val tvSize = view.findViewById<TextView>(R.id.tvUpdateSize)
        val tvReleaseNotes = view.findViewById<TextView>(R.id.tvUpdateReleaseNotes)
        val layoutProgress = view.findViewById<View>(R.id.layoutUpdateProgress)
        val tvStatus = view.findViewById<TextView>(R.id.tvUpdateStatus)
        val progressBar = view.findViewById<ProgressBar>(R.id.progressBarUpdate)
        val tvError = view.findViewById<TextView>(R.id.tvUpdateError)
        val btnPrimary = view.findViewById<AppCompatButton>(R.id.btnUpdatePrimary)
        val btnLater = view.findViewById<AppCompatButton>(R.id.btnUpdateLater)

        tvTitle.text = "نسخه جدید آماده است"
        val currentVer = updateManager.currentVersionName().removePrefix("v").removePrefix("V")
        val remoteVer = info.versionName.removePrefix("v").removePrefix("V")
        tvVersions.text = "v$currentVer  ←  v$remoteVer"

        if (info.apkSizeBytes > 0L) {
            tvSize.text = formatMb(info.apkSizeBytes)
            tvSize.visibility = View.VISIBLE
        } else {
            tvSize.visibility = View.GONE
        }

        tvReleaseNotes.text = info.releaseNotes.trim().ifEmpty {
            "بهبود عملکرد، رفع اشکالات و ارتقای پایداری برنامه."
        }

        TvFocusHelper.attachButtonFocus(btnPrimary)
        TvFocusHelper.attachButtonFocus(btnLater)

        var downloadJob: Job? = null
        var downloadedApk: File? = null
        var isDownloading = false

        fun launchInstaller(apkFile: File) {
            try {
                activity.startActivity(updateManager.buildInstallIntent(apkFile))
                dialog.dismiss()
            } catch (e: Exception) {
                tvError.visibility = View.VISIBLE
                tvError.text = "خطا در باز کردن نصب‌کننده: ${e.localizedMessage ?: "نامشخص"}"
            }
        }

        fun triggerInstall(apkFile: File) {
            if (!updateManager.canInstallPackages()) {
                tvError.visibility = View.VISIBLE
                tvError.text = "برای نصب نسخه جدید، لطفاً مجوز «نصب برنامه‌های ناشناس» را فعال کنید و سپس دوباره «نصب نسخه جدید» را بزنید."
                btnPrimary.text = "نصب نسخه جدید"
                try {
                    activity.startActivity(updateManager.buildUnknownSourcesIntent())
                } catch (_: ActivityNotFoundException) {
                    launchInstaller(apkFile)
                }
            } else {
                launchInstaller(apkFile)
            }
        }

        btnPrimary.setOnClickListener {
            if (isDownloading) {
                downloadJob?.cancel()
                downloadJob = null
                isDownloading = false
                layoutProgress.visibility = View.GONE
                btnPrimary.text = "دانلود و نصب"
                return@setOnClickListener
            }

            val existingApk = downloadedApk
            if (existingApk != null && existingApk.exists()) {
                triggerInstall(existingApk)
                return@setOnClickListener
            }

            isDownloading = true
            tvError.visibility = View.GONE
            layoutProgress.visibility = View.VISIBLE
            btnPrimary.text = "لغو دانلود"
            progressBar.isIndeterminate = info.apkSizeBytes <= 0L
            progressBar.progress = 0
            tvStatus.text = "در حال شروع دانلود..."

            downloadJob = activity.lifecycleScope.launch {
                val result = updateManager.downloadApk(info) { downloadedBytes, totalBytes, percent ->
                    activity.runOnUiThread {
                        if (!dialog.isShowing) return@runOnUiThread
                        if (totalBytes > 0L) {
                            progressBar.isIndeterminate = false
                            progressBar.progress = percent.coerceIn(0, 100)
                            tvStatus.text = "در حال دانلود... $percent٪ (${formatMb(downloadedBytes)} از ${formatMb(totalBytes)})"
                        } else {
                            progressBar.isIndeterminate = true
                            tvStatus.text = "در حال دانلود... ${formatMb(downloadedBytes)}"
                        }
                    }
                }

                isDownloading = false
                result.onSuccess { apkFile ->
                    downloadedApk = apkFile
                    progressBar.isIndeterminate = false
                    progressBar.progress = 100
                    tvStatus.text = "دانلود تکمیل شد (۱۰۰٪)"
                    btnPrimary.text = "نصب نسخه جدید"
                    if (dialog.isShowing && !activity.isFinishing && !activity.isDestroyed) {
                        triggerInstall(apkFile)
                    }
                }.onFailure { err ->
                    if (err is CancellationException) return@onFailure
                    btnPrimary.text = "تلاش مجدد"
                    tvError.visibility = View.VISIBLE
                    tvError.text = "خطا در دانلود به‌روزرسانی: ${err.localizedMessage ?: "اتصال اینترنت را بررسی کنید"}"
                    if (isManualCheck) {
                        Toast.makeText(activity, "دانلود ناموفق بود", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        btnLater.setOnClickListener {
            downloadJob?.cancel()
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            downloadJob?.cancel()
        }

        dialog.show()
        dialog.window?.setLayout((520f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)

        btnPrimary.post {
            btnPrimary.requestFocus()
        }
    }

    private fun formatMb(bytes: Long): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
