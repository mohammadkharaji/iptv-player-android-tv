package com.player.iptv.ui.update

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.player.iptv.R
import com.player.iptv.core.update.AppUpdateManager
import com.player.iptv.core.update.UpdateInfo
import com.player.iptv.databinding.DialogAppUpdateBinding
import com.player.iptv.ui.tv.TvFocusHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

object UpdateDialog {
    fun show(
        activity: AppCompatActivity,
        updateManager: AppUpdateManager,
        info: UpdateInfo,
        isManualCheck: Boolean = false,
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val binding = DialogAppUpdateBinding.inflate(LayoutInflater.from(activity))
        dialog.setContentView(binding.root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val density = activity.resources.displayMetrics.density
        val surfaceBg =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                setColor(Color.parseColor("#F0121620"))
                setStroke((1f * density).toInt(), Color.parseColor("#2BFFFFFF"))
            }
        binding.layoutUpdateRoot.background = surfaceBg

        binding.tvUpdateTitle.text = activity.getString(R.string.update_title)
        val currentVer = updateManager.currentVersionName().removePrefix("v").removePrefix("V")
        val remoteVer = info.versionName.removePrefix("v").removePrefix("V")
        binding.tvUpdateVersions.text =
            activity.getString(R.string.update_version_comparison, currentVer, remoteVer)

        if (info.apkSizeBytes > 0L) {
            binding.tvUpdateSize.text = formatMb(activity, info.apkSizeBytes)
            binding.tvUpdateSize.visibility = View.VISIBLE
        } else {
            binding.tvUpdateSize.visibility = View.GONE
        }

        binding.tvUpdateReleaseNotes.text =
            info.releaseNotes.trim().ifEmpty {
                activity.getString(R.string.update_default_notes)
            }

        TvFocusHelper.attachButtonFocus(binding.btnUpdatePrimary)
        TvFocusHelper.attachButtonFocus(binding.btnUpdateLater)

        var downloadJob: Job? = null
        var downloadedApk: File? = null
        var isDownloading = false

        fun launchInstaller(apkFile: File) {
            try {
                activity.startActivity(updateManager.buildInstallIntent(apkFile))
                dialog.dismiss()
            } catch (e: Exception) {
                binding.tvUpdateError.visibility = View.VISIBLE
                val detail = e.localizedMessage ?: activity.getString(R.string.update_unknown_error)
                binding.tvUpdateError.text =
                    activity.getString(R.string.update_installer_error, detail)
            }
        }

        fun triggerInstall(apkFile: File) {
            if (!updateManager.canInstallPackages()) {
                binding.tvUpdateError.visibility = View.VISIBLE
                binding.tvUpdateError.text =
                    activity.getString(R.string.update_unknown_sources_guidance)
                binding.btnUpdatePrimary.text = activity.getString(R.string.update_btn_install)
                try {
                    activity.startActivity(updateManager.buildUnknownSourcesIntent())
                } catch (_: ActivityNotFoundException) {
                    launchInstaller(apkFile)
                }
            } else {
                launchInstaller(apkFile)
            }
        }

        binding.btnUpdatePrimary.setOnClickListener {
            if (isDownloading) {
                downloadJob?.cancel()
                downloadJob = null
                isDownloading = false
                binding.layoutUpdateProgress.visibility = View.GONE
                binding.btnUpdatePrimary.text =
                    activity.getString(R.string.update_btn_download_install)
                return@setOnClickListener
            }

            val existingApk = downloadedApk
            if (existingApk != null && existingApk.exists()) {
                triggerInstall(existingApk)
                return@setOnClickListener
            }

            isDownloading = true
            binding.tvUpdateError.visibility = View.GONE
            binding.layoutUpdateProgress.visibility = View.VISIBLE
            binding.btnUpdatePrimary.text = activity.getString(R.string.update_btn_cancel_download)
            binding.progressBarUpdate.isIndeterminate = info.apkSizeBytes <= 0L
            binding.progressBarUpdate.progress = 0
            binding.tvUpdateStatus.text = activity.getString(R.string.update_status_starting)

            var currentJob: Job? = null
            currentJob =
                activity.lifecycleScope.launch {
                    val result =
                        updateManager.downloadApk(info) { downloadedBytes, totalBytes, percent ->
                            activity.runOnUiThread {
                                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                if (totalBytes > 0L) {
                                    binding.progressBarUpdate.isIndeterminate = false
                                    binding.progressBarUpdate.progress = percent.coerceIn(0, 100)
                                    binding.tvUpdateStatus.text =
                                        activity.getString(
                                            R.string.update_status_downloading_progress,
                                            percent.coerceIn(0, 100),
                                            formatMb(activity, downloadedBytes),
                                            formatMb(activity, totalBytes),
                                        )
                                } else {
                                    binding.progressBarUpdate.isIndeterminate = true
                                    binding.tvUpdateStatus.text =
                                        activity.getString(
                                            R.string.update_status_downloading_bytes,
                                            formatMb(activity, downloadedBytes),
                                        )
                                }
                            }
                        }

                    if (downloadJob !== currentJob) return@launch
                    isDownloading = false
                    downloadJob = null
                    result
                        .onSuccess { apkFile ->
                            downloadedApk = apkFile
                            binding.progressBarUpdate.isIndeterminate = false
                            binding.progressBarUpdate.progress = 100
                            binding.tvUpdateStatus.text =
                                activity.getString(R.string.update_status_completed)
                            binding.btnUpdatePrimary.text = activity.getString(R.string.update_btn_install)
                            if (dialog.isShowing && !activity.isFinishing && !activity.isDestroyed) {
                                triggerInstall(apkFile)
                            }
                        }.onFailure { err ->
                            if (err is CancellationException) return@onFailure
                            binding.btnUpdatePrimary.text = activity.getString(R.string.update_btn_retry)
                            binding.tvUpdateError.visibility = View.VISIBLE
                            val detail =
                                err.localizedMessage
                                    ?: activity.getString(R.string.update_check_internet)
                            binding.tvUpdateError.text =
                                activity.getString(R.string.update_download_error, detail)
                            if (isManualCheck) {
                                Toast
                                    .makeText(
                                        activity,
                                        activity.getString(R.string.update_download_failed_toast),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                            }
                        }
                }
            downloadJob = currentJob
        }

        binding.btnUpdateLater.setOnClickListener {
            downloadJob?.cancel()
            updateManager.markVersionSkipped(info.versionName)
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            downloadJob?.cancel()
        }

        dialog.show()
        dialog.window?.setLayout((520f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)

        binding.btnUpdatePrimary.post {
            binding.btnUpdatePrimary.requestFocus()
        }
    }

    private fun formatMb(
        context: Context,
        bytes: Long,
    ): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return context.getString(R.string.update_size_mb, mb)
    }
}
