package com.tarsem.serialterminal

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * "Serial Print" और "Modern Data" दो view.
 * Modern Data सीरियल प्रिंट को पढ़कर रंगीन कार्ड बनाता है:
 * ऊपर मोटी बड़ी English लाइन, उसके नीचे पतली हिंदी लाइन (मतलब).
 */
class ModernDataView(
    private val activity: Activity,
    private val terminal: TextView,
    private val scroll: ScrollView,
    private val send: (String) -> Unit
) {
    private val dp = activity.resources.displayMetrics.density
    private val list = column()
    private val panel = ScrollView(activity)
    private val btnSerial = Button(activity)
    private val btnModern = Button(activity)
    private var last = ""

    private val refresh = object : Runnable {
        override fun run() {
            if (panel.visibility != View.VISIBLE) return
            val text = terminal.text.toString()
            if (text != last) {
                last = text
                render(text)
            }
            panel.postDelayed(this, 1500L)
        }
    }

    init {
        val parent = scroll.parent as ViewGroup
        val index = parent.indexOfChild(scroll)
        val tabs = LinearLayout(activity)
        listOf(btnSerial to "Serial Print", btnModern to "Modern Data").forEach { (b, t) ->
            b.text = t
            b.isAllCaps = false
            b.setTextColor(-1)
            tabs.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        panel.setBackgroundColor(0xFF050809.toInt())
        panel.addView(list)
        panel.visibility = View.GONE
        panel.layoutParams = LinearLayout.LayoutParams(scroll.layoutParams as LinearLayout.LayoutParams)
        parent.addView(panel, index + 1)
        parent.addView(tabs, index)
        btnSerial.setOnClickListener { show(false) }
        btnModern.setOnClickListener { show(true) }
        show(false)
    }

    private fun show(modern: Boolean) {
        scroll.visibility = if (modern) View.GONE else View.VISIBLE
        panel.visibility = if (modern) View.VISIBLE else View.GONE
        btnSerial.background = box(if (modern) 0xFF334155.toInt() else 0xFF15803D.toInt())
        btnModern.background = box(if (modern) 0xFF15803D.toInt() else 0xFF334155.toInt())
        panel.removeCallbacks(refresh)
        last = ""
        if (modern) panel.post(refresh)
    }

    private fun box(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = 12 * dp
    }

    private fun column() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val p = (8 * activity.resources.displayMetrics.density).toInt()
        setPadding(p, p, p, p)
    }

    /** label = छोटा रंगीन नाम, english = बड़ी मोटी लाइन, hindi = नीचे पतली लाइन */
    private fun card(label: String, english: String, hindi: String, color: Int) {
        val p = (12 * dp).toInt()
        val view = column()
        view.background = box(0xFF0F172A.toInt()).apply { setStroke((2 * dp).toInt(), color) }
        view.addView(TextView(activity).apply {
            text = label
            textSize = 12f
            setTextColor(color)
        })
        view.addView(TextView(activity).apply {
            text = english
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(-1)
            setTextIsSelectable(true)
            setPadding(0, p / 4, 0, 0)
        })
        if (hindi.isNotEmpty()) {
            view.addView(TextView(activity).apply {
                text = hindi
                textSize = 12f
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                setTextColor(0xFFCBD5E1.toInt())
                setPadding(0, p / 6, 0, 0)
            })
        }
        list.addView(view, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = p / 2 })
    }

    private fun render(raw: String) {
        val all = raw.replace(Regex("\u001B?\\[[0-9;]*m"), "")
        val start = all.lastIndexOf("AC_ON")
        val boot = if (start >= 0) all.substring(start) else all
        fun find(pattern: String): String? =
            Regex(pattern).findAll(boot).lastOrNull()?.groupValues?.get(1)?.trim()
        list.removeAllViews()

        list.addView(Button(activity).apply {
            text = "📂 पार्टीशन पढ़ें"
            isAllCaps = false
            setTextColor(-1)
            background = box(0xFF1D4ED8.toInt())
            setOnClickListener { send("ls -l /dev/block/platform/*/by-name/") }
        })

        val green = 0xFF4ADE80.toInt()
        val yellow = 0xFFFBBF24.toInt()
        val red = 0xFFEF4444.toInt()
        val grey = 0xFF94A3B8.toInt()
        val cyan = 0xFF38BDF8.toInt()

        val tail = boot.takeLast(400)
        when {
            "Kernel panic" in boot -> card("STATUS", "Kernel panic", "कर्नेल क्रैश हो गया — बोर्ड में सॉफ़्टवेयर/eMMC की दिक्कत", red)
            "shell@" in boot || "A N D R O I D" in boot -> card("STATUS", "Android is running", "Android चालू हो गया", green)
            "Starting kernel" in boot -> card("STATUS", "Kernel is running", "कर्नेल चल रहा है", yellow)
            "MStar >>#" in tail || "#M#" in tail -> card("STATUS", "Console ready", "कंसोल तैयार है — कमांड भेज सकते हैं", cyan)
            "U-Boot" in boot -> card("STATUS", "Bootloader (U-Boot)", "बूटलोडर चल रहा है", yellow)
            else -> card("STATUS", "Waiting for board data", "बोर्ड के डेटा का इंतज़ार…", grey)
        }

        val panelValue = find("u16Width=(\\d+, pstPanelInitData->u16Height=\\d+)")
            ?.replace(", pstPanelInitData->u16Height=", " x ")

        listOf(
            Triple("CHIP", find("CPU\\s+: (.+)"), "चिप (प्रोसेसर)"),
            Triple("BOARD", find("Board: (.+)"), "बोर्ड का नाम"),
            Triple("eMMC", find("eMMC (\\d+\\.\\d+ GB)"), "eMMC की साइज़"),
            Triple("RAM", find("Memory: .*= (\\d+MB) total"), "RAM की साइज़"),
            Triple("LINUX", find("Linux version (\\S+)"), "Linux का वर्ज़न"),
            Triple("PANEL", panelValue, "स्क्रीन पैनल का रेज़ोल्यूशन"),
            Triple("USB DEVICE", find("usb \\S+ Product: (?!Mstar)(.+)"), "USB में लगा डिवाइस")
        ).forEach { (label, value, hindi) ->
            if (value != null) card(label, value, hindi, cyan)
        }

        val errors = boot.lines().filter {
            Regex("\\[ERROR]|SERIAL ERROR|Kernel panic|registartion ERROR").containsMatchIn(it)
        }.distinct()
        if (errors.isNotEmpty()) {
            card("ERRORS (${errors.size})", errors.takeLast(5).joinToString("\n\n"), "ये गड़बड़ियाँ बोर्ड ने बताई हैं", red)
        }

        // सिर्फ़ eMMC (mmcblk0) के partition; size boot log से (512-byte blocks)
        val sizes = Regex("block_count=(\\d+)").findAll(boot).map { it.groupValues[1].toLong() }.toList()
        val parts = Regex("(\\w+) -> /dev/block/mmcblk0p(\\d+)").findAll(all)
            .associate { it.groupValues[2].toInt() to it.groupValues[1] }.toSortedMap()
        parts.forEach { (n, name) ->
            val size = sizes.getOrNull(n - 1)?.let {
                if (it >= 2048) "${it / 2048} MB" else "${it / 2} KB"
            } ?: ""
            card("PARTITION p$n  •  mmcblk0p$n", "$name  $size".trim(), "eMMC का पार्टीशन नंबर $n", 0xFFA78BFA.toInt())
        }
    }
}
