package com.player.iptv.ui.player

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.player.iptv.R
import com.player.iptv.player.MediaTrackInfo
import com.player.iptv.player.TrackHelper
import com.player.iptv.ui.tv.TvFocusHelper

object TrackSelectionDialog {
    private fun Int.dp(context: Context): Int = (this * context.resources.displayMetrics.density).toInt()

    fun show(
        context: Context,
        title: String,
        tracks: List<MediaTrackInfo>,
        allowDisable: Boolean = false,
        onDismiss: (() -> Unit)? = null,
        onTrackSelected: (MediaTrackInfo?) -> Unit,
    ) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val vazirmatn: Typeface? = ResourcesCompat.getFont(context, R.font.font_vazirmatn)
        val primaryText = ContextCompat.getColor(context, R.color.text_primary)
        val secondaryText = ContextCompat.getColor(context, R.color.text_secondary)
        val accentColor = ContextCompat.getColor(context, R.color.accent_primary)
        val darkText = ContextCompat.getColor(context, R.color.bg_dark)

        val surfaceBackground =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18.dp(context).toFloat()
                setColor(Color.parseColor("#EB121620"))
                setStroke(1.dp(context), Color.parseColor("#2BFFFFFF"))
            }

        val layout =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                background = surfaceBackground
                clipChildren = false
                clipToPadding = false
                setPadding(24.dp(context), 22.dp(context), 24.dp(context), 22.dp(context))
                layoutParams = ViewGroup.LayoutParams(420.dp(context), ViewGroup.LayoutParams.WRAP_CONTENT)
            }

        val tvTitle =
            TextView(context).apply {
                text = title
                setTextColor(primaryText)
                textSize = 20f
                typeface = vazirmatn
                setTypeface(vazirmatn, Typeface.BOLD)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setPadding(0, 0, 0, 14.dp(context))
            }
        layout.addView(tvTitle)

        val radioTint =
            ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf(-android.R.attr.state_checked),
                ),
                intArrayOf(accentColor, secondaryText),
            )

        val radioGroup =
            RadioGroup(context).apply {
                orientation = RadioGroup.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                clipChildren = false
                clipToPadding = false
            }

        var firstFocusableItem: View? = null

        fun createTrackRadio(
            label: String,
            itemId: Int,
            checked: Boolean,
            textColor: Int,
        ): RadioButton =
            RadioButton(context).apply {
                text = label
                id = itemId
                isChecked = checked
                isFocusable = true
                isClickable = true
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                textSize = 15f
                typeface = vazirmatn
                setTextColor(textColor)
                buttonTintList = radioTint
                setBackgroundResource(R.drawable.bg_tv_action_btn)
                setPadding(14.dp(context), 10.dp(context), 14.dp(context), 10.dp(context))
                layoutParams =
                    RadioGroup
                        .LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            bottomMargin = 6.dp(context)
                        }
                TvFocusHelper.attachRowFocus(this)
            }

        if (allowDisable) {
            val noneRadio =
                createTrackRadio(
                    label = context.getString(R.string.player_track_disable),
                    itemId = View.generateViewId(),
                    checked = tracks.none { it.isSelected },
                    textColor = secondaryText,
                ).apply { tag = -1 }
            radioGroup.addView(noneRadio)
            if (noneRadio.isChecked || firstFocusableItem == null) {
                firstFocusableItem = noneRadio
            }
        }

        tracks.forEachIndexed { index, track ->
            val rb =
                createTrackRadio(
                    label = TrackHelper.formatDisplayLabel(track),
                    itemId = View.generateViewId(),
                    checked = track.isSelected,
                    textColor = primaryText,
                ).apply { tag = index }
            radioGroup.addView(rb)
            if (track.isSelected || firstFocusableItem == null) {
                firstFocusableItem = rb
            }
        }

        if (tracks.isEmpty() && !allowDisable) {
            val tvEmpty =
                TextView(context).apply {
                    text = context.getString(R.string.player_track_empty)
                    setTextColor(secondaryText)
                    textSize = 14f
                    typeface = vazirmatn
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    setPadding(0, 8.dp(context), 0, 12.dp(context))
                }
            layout.addView(tvEmpty)
        } else {
            val maxScrollHeight =
                (context.resources.displayMetrics.heightPixels * 0.50f)
                    .toInt()
                    .coerceAtLeast(180.dp(context))
            val scrollView =
                object : ScrollView(context) {
                    override fun onMeasure(
                        widthMeasureSpec: Int,
                        heightMeasureSpec: Int,
                    ) {
                        val mode = MeasureSpec.getMode(heightMeasureSpec)
                        val size = MeasureSpec.getSize(heightMeasureSpec)
                        val cappedSize = if (mode == MeasureSpec.UNSPECIFIED) maxScrollHeight else minOf(size, maxScrollHeight)
                        super.onMeasure(
                            widthMeasureSpec,
                            MeasureSpec.makeMeasureSpec(cappedSize, MeasureSpec.AT_MOST),
                        )
                    }
                }.apply {
                    isVerticalScrollBarEnabled = true
                    clipChildren = false
                    clipToPadding = false
                    layoutParams =
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                }
            scrollView.addView(radioGroup)
            layout.addView(scrollView)
        }

        val btnConfirm =
            AppCompatButton(context).apply {
                text = context.getString(R.string.action_confirm)
                typeface = vazirmatn
                setTypeface(vazirmatn, Typeface.BOLD)
                textSize = 15f
                setBackgroundResource(R.drawable.bg_tv_button)
                setTextColor(darkText)
                isFocusable = true
                layoutParams =
                    LinearLayout
                        .LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            46.dp(context),
                        ).apply {
                            topMargin = 16.dp(context)
                        }
                TvFocusHelper.attachButtonFocus(this)
                setOnClickListener {
                    val checkedId = radioGroup.checkedRadioButtonId
                    val checkedView = if (checkedId != -1) radioGroup.findViewById<View>(checkedId) else null
                    val selectedIndex = checkedView?.tag as? Int
                    if (selectedIndex == -1) {
                        onTrackSelected(null)
                    } else if (selectedIndex != null && selectedIndex in tracks.indices) {
                        onTrackSelected(tracks[selectedIndex])
                    }
                    dialog.dismiss()
                }
            }
        layout.addView(btnConfirm)

        dialog.setContentView(layout)
        dialog.window?.setLayout(420.dp(context), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.setOnDismissListener { onDismiss?.invoke() }
        dialog.show()

        (firstFocusableItem ?: btnConfirm).requestFocus()
    }
}
