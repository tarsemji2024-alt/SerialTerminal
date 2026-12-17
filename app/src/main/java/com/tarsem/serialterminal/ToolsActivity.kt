package com.tarsem.serialterminal

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** सभी टूल एक जगह। नया टूल जोड़ने के लिए एक और card() लाइन लिखें। */
class ToolsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 48, 40, 48) }
        box.addView(TextView(this).apply { text = "🛠 Tools"; textSize = 26f; setTextColor(Color.WHITE) })
        fun card(title: String, info: String, color: String, target: Class<*>) {
            val view = TextView(this).apply {
                text = "$title\n$info"; textSize = 17f; setTextColor(Color.WHITE); setPadding(40, 40, 40, 40)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#0F2140")); cornerRadius = 36f; setStroke(3, Color.parseColor(color))
                }
                setOnClickListener { startActivity(Intent(this@ToolsActivity, target)) }
            }
            box.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 32 })
        }
        card("💾 USB → Image", "USB / eMMC पढ़कर इमेज बनाएँ", "#38BDF8", UsbReadActivity::class.java)
        card("✂️ Image → Partition", "इमेज से पार्टिशन काटें", "#34D399", PartitionCutterActivity::class.java)
        card("🔢 Hex Editor", "देखें, खोजें, बदलें, Save As", "#FBBF24", HexEditorActivity::class.java)
        card("📂 Mount / Unmount", "पार्टिशन की फाइलें निकालें और बदलें", "#A78BFA", Ext4ExplorerActivity::class.java)
        card("📦 Pack / Unpack Firmware", "कटी पार्टिशन वापस इमेज में डालें", "#FB7185", FirmwarePackActivity::class.java)
        card("🔐 UBOOT Decrypt/Encrypt", "boot/recovery को AES key से खोलें/बंद करें", "#60A5FA", UbootCryptActivity::class.java)
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#071326")); addView(box) })
    }
}
