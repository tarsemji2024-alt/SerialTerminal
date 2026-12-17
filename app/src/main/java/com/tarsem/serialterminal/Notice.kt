package com.tarsem.serialterminal

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/** स्क्रीन के ऊपर 5 सेकंड की सूचना। काम को रोकती नहीं। */
object Notice {
    private const val TAG = "top_notice"

    fun show(activity: Activity, message: String) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        root.findViewWithTag<TextView>(TAG)?.let { root.removeView(it) }
        val view = TextView(activity).apply {
            tag = TAG
            text = message
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(36, 30, 36, 30)
            elevation = 24f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B")); cornerRadius = 28f; setStroke(3, Color.parseColor("#FBBF24"))
            }
        }
        val params = FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(24, 72, 24, 0) }
        root.addView(view, params)
        view.postDelayed({ root.removeView(view) }, 5000L)
    }

    const val SERIAL = "🔌 OTG चालू करें → USB-Serial केबल लगाएँ → Connect दबाएँ"
    const val PENDRIVE = "🔌 फ़ोन में OTG चालू करें → पेन ड्राइव लगाएँ → USB DETECT दबाएँ"
    const val NO_FORMAT = "⚠ फ़ोन या कंप्यूटर यदि पेन ड्राइव को Format करने को कहे, तो कभी Format न करें। इससे बैकअप मिट सकता है।"
}
