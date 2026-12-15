package com.tarsem.serialterminal

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** "Serial Print" और "Modern Data" दो view; Modern Data सीरियल प्रिंट को पढ़कर कार्ड बनाता है */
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
            if (text != last) { last = text; render(text) }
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
        parent.addView(panel, index + 1, scroll.layoutParams.let { LinearLayout.LayoutParams(it as LinearLayout.LayoutParams) })
        parent.addView(tabs, index)
        btnSerial.setOnClickListener { show(false) }
        btnModern.setOnClickListener { show(true) }
        show(false)
    }

    private fun show(modern: Boolean) {
        scroll.visibility = if (modern) View.GONE else View.VISIBLE
        panel.visibility = if (modern) View.VISIBLE else View.GONE
        btnSerial.background = box(if (modern) 0xFF334155 else 0xFF15803D)
        btnModern.background = box(if (modern) 0xFF15803D else 0xFF334155)
        panel.removeCallbacks(refresh)
        last = ""
        if (modern) panel.post(refresh)
    }

    private fun box(color: Long) = GradientDrawable().apply {
        setColor(color.toInt())
        cornerRadius = 12 * dp
    }

    private fun column() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val p = (8 * resources.displayMetrics.density).toInt()
        setPadding(p, p, p, p)
    }

    private fun card(title: String, body: String, color: Long = 0xFF38BDF8) {
        val p = (12 * dp).toInt()
        val view = column()
        view.background = box(0xFF0F172A).apply { setStroke((dp).toInt() + 1, color.toInt()) }
        view.addView(TextView(activity).apply {
            text = title
            textSize = 13f
            setTextColor(color.toInt())
        })
        view.addView(TextView(activity).apply {
            text = body
            textSize = 16f
            setTextColor(-1)
            setTextIsSelectable(true)
            setPadding(0, p / 3, 0, 0)
        })
        list.addView(view, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = p / 2 })
    }

    private fun render(raw: String) {
        val all = raw.replace(Regex("\u001B?\\[[0-9;]*m"), "")
        val boot = all.substring(all.lastIndexOf("AC_ON").coerceAtLeast(0))
        fun find(pattern: String) = Regex(pattern).findAll(boot).lastOrNull()?.groupValues?.get(1)?.trim()
        list.removeAllViews()

        list.addView(Button(activity).apply {
            text = "📂 पार्टीशन पढ़ें"
            isAllCaps = false
            setTextColor(-1)
            background = box(0xFF1D4ED8)
            setOnClickListener { send("ls -l /dev/block/platform/*/by-name/") }
        })

        val stage = when {
            "Kernel panic" in boot -> "❌ Kernel panic" to 0xFFEF4444
            "shell@" in boot || "A N D R O I D" in boot -> "✅ Android चालू हो गया" to 0xFF4ADE80
            "Starting kernel" in boot -> "⏳ Kernel चल रहा है" to 0xFFFBBF24
            "U-Boot" in boot -> "⏳ Bootloader (U-Boot)" to 0xFFFBBF24
            else -> "बोर्ड के डेटा का इंतज़ार…" to 0xFF94A3B8
        }
        card("अभी की स्थिति", stage.first, stage.second)

        listOf(
            "Chip" to find("CPU\\s+: (.+)"),
            "Board" to find("Board: (.+)"),
            "eMMC" to find("eMMC (\\d+\\.\\d+ GB)"),
            "RAM" to find("Memory: .*= (\\d+MB) total"),
            "Linux" to find("Linux version (\\S+)"),
            "Panel" to find("u16Width=(\\d+, pstPanelInitData->u16Height=\\d+)")?.replace(", pstPanelInitData->u16Height=", " × "),
            "USB डिवाइस" to find("usb \\S+ Product: (?!Mstar)(.+)")
        ).forEach { (title, value) -> if (value != null) card(title, value) }

        val errors = boot.lines().filter {
            Regex("\\[ERROR]|SERIAL ERROR|Kernel panic|registartion ERROR").containsMatchIn(it)
        }.distinct()
        if (errors.isNotEmpty()) card("⚠️ Errors (${errors.size})", errors.takeLast(5).joinToString("\n\n"), 0xFFEF4444)

        // सिर्फ़ eMMC (mmcblk0) के partition; size boot log से (512-byte blocks)
        val sizes = Regex("block_count=(\\d+)").findAll(boot).map { it.groupValues[1].toLong() }.toList()
        val parts = Regex("(\\w+) -> /dev/block/mmcblk0p(\\d+)").findAll(all)
            .associate { it.groupValues[2].toInt() to it.groupValues[1] }.toSortedMap()
        parts.forEach { (n, name) ->
            val size = sizes.getOrNull(n - 1)?.let {
                if (it >= 2048) "${it / 2048} MB" else "${it / 2} KB"
            } ?: ""
            card("p$n  •  mmcblk0p$n", "$name    $size", 0xFFA78BFA)
        }
    }
}
