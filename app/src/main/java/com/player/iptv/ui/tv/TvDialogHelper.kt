package com.player.iptv.ui.tv

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.Window
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.player.iptv.R
import com.player.iptv.databinding.DialogTvConfirmBinding

object TvDialogHelper {
    fun showConfirmDialog(
        context: Context,
        icon: String,
        title: String,
        message: String,
        confirmText: String? = null,
        confirmTextColor: Int? = null,
        onConfirm: () -> Unit,
    ) {
        if (context is Activity && (context.isFinishing || context.isDestroyed)) return
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val binding = DialogTvConfirmBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        binding.tvDialogIcon.text = icon
        binding.tvDialogTitle.text = title
        binding.tvDialogMessage.text = message
        binding.btnDialogConfirm.text =
            confirmText ?: context.getString(R.string.dialog_confirm_default)
        if (confirmTextColor != null) {
            binding.btnDialogConfirm.setTextColor(confirmTextColor)
        }

        TvFocusHelper.attachFocusAnimation(binding.btnDialogCancel, 1.06f)
        TvFocusHelper.attachFocusAnimation(binding.btnDialogConfirm, 1.06f)

        binding.btnDialogCancel.setOnClickListener {
            dialog.dismiss()
        }

        binding.btnDialogConfirm.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }

        if (context is LifecycleOwner) {
            val observer =
                object : DefaultLifecycleObserver {
                    override fun onDestroy(owner: LifecycleOwner) {
                        if (dialog.isShowing) {
                            dialog.dismiss()
                        }
                        owner.lifecycle.removeObserver(this)
                    }
                }
            context.lifecycle.addObserver(observer)
            dialog.setOnDismissListener {
                context.lifecycle.removeObserver(observer)
            }
        }

        dialog.show()

        binding.btnDialogCancel.post {
            binding.btnDialogCancel.requestFocus()
        }
    }
}
