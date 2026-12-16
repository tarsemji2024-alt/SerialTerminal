package com.tarsem.serialterminal

import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.FileInputStream
import java.io.FileOutputStream

class HexEditorActivity : AppCompatActivity() {
    private var uri: Uri? = null
    private var fd: ParcelFileDescriptor? = null
    private var doc: HexDoc? = null
    private var busy = false
    private var cursor = -1L
    private var cutStart = 0L
    private var cutLength = 0L
    private lateinit var status: TextView
    private lateinit var list: ListView

    private val adapter = object : BaseAdapter() {
        override fun getCount() = (((doc?.size ?: 0L) + 7) / 8).toInt()
        override fun getItem(p: Int): Any = p
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, old: View?, parent: ViewGroup): View {
            val view = old as? TextView ?: TextView(this@HexEditorActivity).apply {
                typeface = Typeface.MONOSPACE; textSize = 11f; setPadding(4, 8, 4, 8)
            }
            val d = doc ?: return view
            val pos = p * 8L
            val bytes = d.read(pos, 8)
            val hex = bytes.joinToString(" ") { "%02X".format(it) }.padEnd(23)
            val text = bytes.map { val c = it.toInt() and 0xFF; if (c in 32..126) c.toChar() else '.' }.joinToString("")
            view.text = "%09X  %s  %s".format(pos, hex, text)
            val edited = bytes.indices.any { d.isEdited(pos + it) }
            view.setTextColor(if (edited) 0xFFFFB020.toInt() else 0xFFE2E8F0.toInt())
            return view
        }
    }

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked != null) open(picked)
    }
    private val saveAs = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        val d = doc
        if (target != null && d != null) {
            if (target == uri) status.text = "Save As के लिए दूसरा नाम चुनें"
            else work("नई फाइल सेव हो गई") { contentResolver.openOutputStream(target)!!.use { d.copyTo(it, 0, d.size) } }
        }
    }
    private val saveCut = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        val d = doc
        if (target != null && d != null && target != uri) work("हिस्सा सेव हो गया") {
            contentResolver.openOutputStream(target)!!.use { d.copyTo(it, cutStart, cutLength) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF071326.toInt()); setPadding(12, 12, 12, 12)
        }
        fun row(vararg buttons: Pair<String, () -> Unit>) {
            val line = LinearLayout(this)
            for ((label, action) in buttons) line.addView(Button(this).apply {
                text = label; isAllCaps = false; textSize = 12f
                setOnClickListener { if (!busy) action() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            root.addView(line)
        }
        row("खोलें" to { pickImage() },
            "Save" to { save() },
            "Save As" to { if (doc != null) saveAs.launch("edited.bin") },
            "Undo" to { doc?.undo(); adapter.notifyDataSetChanged() })
        row("पते पर जाएँ" to { ask("पता: 0x1000, 4096 या s3C00 (सेक्टर)", "") { goTo(parse(it)) } },
            "खोजें" to { ask("text, या hex: के साथ (hex:41 4E)", "") { search(it) } },
            "हिस्सा निकालें" to { ask("शुरू और लंबाई, जैसे 0x200 0x1000", "") { cut(it) } })
        status = TextView(this).apply { setTextColor(0xFF7DD3FC.toInt()); text = "फाइल खोलें। बदलने के लिए लाइन दबाएँ।" }
        list = ListView(this).apply { isFastScrollEnabled = true }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, p, _ -> if (!busy) editRow(p * 8L) }
        root.addView(status)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun pickImage() {
        if (doc?.changed == true) {
            status.text = "पहले Save या Undo करें"
            return
        }
        openFile.launch(arrayOf("*/*"))
    }

    private fun open(picked: Uri) {
        try {
            val next = contentResolver.openFileDescriptor(picked, "r")!!
            val opened = HexDoc(FileInputStream(next.fileDescriptor).channel)
            fd?.close()
            fd = next; doc = opened; uri = picked; cursor = -1
            adapter.notifyDataSetChanged()
            list.setSelection(0)
            status.text = "साइज: ${opened.size} bytes"
        } catch (e: Exception) {
            status.text = "नहीं खुली: ${e.message}"
        }
    }

    private fun ask(title: String, value: String, done: (String) -> Unit) {
        if (doc == null) return
        val input = EditText(this).apply { setText(value) }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton("ठीक") { _, _ ->
                try { done(input.text.toString()) } catch (e: Exception) { status.text = "गलत लिखा: ${e.message}" }
            }
            .setNegativeButton("रद्द", null).show()
    }

    private fun parse(value: String): Long {
        val t = value.trim().lowercase()
        return when {
            t.startsWith("s") -> t.drop(1).removePrefix("0x").toLong(16) * 512
            t.startsWith("0x") -> t.drop(2).toLong(16)
            else -> t.toLong()
        }
    }

    private fun hexBytes(value: String): ByteArray {
        val t = value.filterNot { it.isWhitespace() }
        require(t.length % 2 == 0) { "हर byte के 2 अक्षर लिखें" }
        return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun goTo(pos: Long) {
        require(pos >= 0 && pos < (doc?.size ?: 0L)) { "पता फाइल के बाहर है" }
        list.setSelection((pos / 8).toInt())
        status.text = "पता 0x%X".format(pos)
    }

    private fun editRow(pos: Long) {
        val d = doc ?: return
        val old = d.read(pos, 8)
        ask("0x%X के bytes (hex)".format(pos), old.joinToString(" ") { "%02X".format(it) }) {
            val data = hexBytes(it)
            require(data.size == old.size) { "${old.size} bytes ही होने चाहिए, साइज नहीं बदल सकता" }
            d.put(pos, data)
            adapter.notifyDataSetChanged()
        }
    }

    private fun search(value: String) {
        val d = doc ?: return
        val what = if (value.startsWith("hex:")) hexBytes(value.drop(4)) else value.toByteArray()
        var found = -1L
        val from = cursor + 1
        work("", {
            if (found < 0) { cursor = -1; status.text = "नहीं मिला (दोबारा खोजने पर शुरू से)" }
            else { cursor = found; goTo(found) }
        }) { found = d.find(what, from) }
    }

    private fun cut(value: String) {
        val parts = value.trim().split(Regex("\\s+"))
        require(parts.size == 2) { "दो संख्या लिखें" }
        cutStart = parse(parts[0]); cutLength = parse(parts[1])
        val size = doc?.size ?: 0L
        require(cutStart >= 0 && cutLength > 0 && cutStart <= size - cutLength) { "हिस्सा फाइल के बाहर है" }
        saveCut.launch("part_%X.bin".format(cutStart))
    }

    private fun save() {
        val d = doc ?: return
        val target = uri ?: return
        if (!d.changed) { status.text = "कोई बदलाव नहीं है"; return }
        AlertDialog.Builder(this).setTitle("इसी फाइल में सेव करें?")
            .setPositiveButton("सेव") { _, _ ->
                work("सेव हो गई") {
                    contentResolver.openFileDescriptor(target, "rw")!!.use { out ->
                        d.saveInto(FileOutputStream(out.fileDescriptor).channel)
                    }
                }
            }
            .setNegativeButton("रद्द", null).show()
    }

    private fun work(done: String, after: () -> Unit = {}, action: () -> Unit) {
        busy = true
        list.isEnabled = false
        status.text = "काम चल रहा है..."
        Thread {
            val error = try { action(); null } catch (e: Exception) { e.message ?: "error" }
            runOnUiThread {
                busy = false
                list.isEnabled = true
                status.text = if (error == null) done else "नहीं हो सका: $error"
                adapter.notifyDataSetChanged()
                if (error == null) after()
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (busy) return
        if (doc?.changed != true) { @Suppress("DEPRECATION") super.onBackPressed(); return }
        AlertDialog.Builder(this).setTitle("बिना सेव किए बाहर जाएँ?")
            .setPositiveButton("बाहर") { _, _ -> finish() }
            .setNegativeButton("रुकें", null).show()
    }

    override fun onDestroy() {
        fd?.close()
        super.onDestroy()
    }
}
