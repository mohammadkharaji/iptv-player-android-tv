package com.player.iptv.ui.tv

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.Window
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import com.player.iptv.R

object TvDialogHelper {

    fun showConfirmDialog(
        context: Context,
        icon: String,
        title: String,
        message: String,
        confirmText: String = "تأیید",
        confirmTextColor: Int? = null,
        onConfirm: () -> Unit
    ) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_tv_confirm, null)
        dialog.setContentView(view)

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val tvIcon = view.findViewById<TextView>(R.id.tvDialogIcon)
        val tvTitle = view.findViewById<TextView>(R.id.tvDialogTitle)
        val tvMessage = view.findViewById<TextView>(R.id.tvDialogMessage)
        val btnCancel = view.findViewById<AppCompatButton>(R.id.btnDialogCancel)
        val btnConfirm = view.findViewById<AppCompatButton>(R.id.btnDialogConfirm)

        tvIcon.text = icon
        tvTitle.text = title
        tvMessage.text = message
        btnConfirm.text = confirmText
        if (confirmTextColor != null) {
            btnConfirm.setTextColor(confirmTextColor)
        }

        TvFocusHelper.attachFocusAnimation(btnCancel, 1.06f)
        TvFocusHelper.attachFocusAnimation(btnConfirm, 1.06f)

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        btnConfirm.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }

        dialog.show()

        btnCancel.post {
            btnCancel.requestFocus()
        }
    }
}
