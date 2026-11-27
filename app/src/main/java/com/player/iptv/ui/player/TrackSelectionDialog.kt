package com.player.iptv.ui.player

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.player.iptv.R
import com.player.iptv.player.MediaTrackInfo

object TrackSelectionDialog {

    fun show(
        context: Context,
        title: String,
        tracks: List<MediaTrackInfo>,
        allowDisable: Boolean = false,
        onTrackSelected: (MediaTrackInfo?) -> Unit
    ) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tv_card)
            setPadding(40, 32, 40, 32)
            layoutParams = ViewGroup.LayoutParams(700, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val tvTitle = TextView(context).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 20f
            setPadding(0, 0, 0, 24)
        }
        layout.addView(tvTitle)

        val radioGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
        }

        if (allowDisable) {
            val noneRadio = RadioButton(context).apply {
                text = "غیرفعال (خاموش)"
                setTextColor(Color.LTGRAY)
                textSize = 16f
                id = -1
                isChecked = tracks.none { it.isSelected }
                isFocusable = true
            }
            radioGroup.addView(noneRadio)
        }

        tracks.forEachIndexed { index, track ->
            val rb = RadioButton(context).apply {
                text = "${track.name} [${track.language}]"
                setTextColor(Color.WHITE)
                textSize = 16f
                id = index
                isChecked = track.isSelected
                isFocusable = true
            }
            radioGroup.addView(rb)
        }

        layout.addView(radioGroup)

        val btnConfirm = Button(context).apply {
            text = "تأیید"
            setBackgroundResource(R.drawable.bg_tv_button)
            setTextColor(Color.parseColor("#0F1016"))
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                110
            ).apply {
                topMargin = 28
            }
            setOnClickListener {
                val checkedId = radioGroup.checkedRadioButtonId
                if (checkedId == -1) {
                    onTrackSelected(null)
                } else if (checkedId in tracks.indices) {
                    onTrackSelected(tracks[checkedId])
                }
                dialog.dismiss()
            }
        }
        layout.addView(btnConfirm)

        dialog.setContentView(layout)
        dialog.show()

        btnConfirm.requestFocus()
    }
}
