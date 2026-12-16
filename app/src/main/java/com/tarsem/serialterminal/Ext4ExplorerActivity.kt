package com.tarsem.serialterminal

import android.net.Uri
import android.os.Bundle
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.FileInputStream
import java.io.FileOutputStream

class Ext4ExplorerActivity : AppCompatActivity() {
    private var image: Uri? = null
    private var selected: Ext4Image.Item? = null
    private val path = mutableListOf(2L)
    private var items = listOf<Ext4Image.Item>()
    private var busy = false
    private lateinit var status: TextView
    private lateinit var listView: ListView

    private val openImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { image = uri; path.clear(); path.add(2L); refresh() }
    }
    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val item = selected
        if (uri != null && item != null) work("फाइल बाहर कॉपी हो गई", false) { fs ->
            contentResolver.openOutputStream(uri)!!.use { fs.extract(item.inode, it) }
        }
    }
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val item = selected
        if (uri != null && item != null) work("फाइल बदल दी गई", true) { fs ->
            contentResolver.openInputStream(uri)!!.use { fs.replace(item.inode, it) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        val open = Button(this).apply { text = "Mount (.bin खोलें)"; setOnClickListener { if (!busy) openImage.launch(arrayOf("*/*")) } }
        status = TextView(this).apply { text = "पहले इमेज की एक कॉपी बनाएँ, फिर कॉपी खोलें।" }
        listView = ListView(this)
        root.addView(open)
        root.addView(Button(this).apply {
            text = "Unmount (बंद करें)"
            setOnClickListener {
                if (!busy) { image = null; selected = null; items = listOf(); listView.adapter = null; path.clear(); path.add(2L); status.text = "Unmount हो गया" }
            }
        })
        root.addView(status)
        root.addView(listView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        listView.setOnItemClickListener { _, _, pos, _ ->
            val item = items[pos]
            if (busy) return@setOnItemClickListener
            if (item.isDir) { path.add(item.inode); refresh() }
            else if (item.isFile) {
                selected = item
                AlertDialog.Builder(this).setTitle(item.name)
                    .setItems(arrayOf("बाहर कॉपी करें", "दूसरी फाइल से बदलें")) { _, which ->
                        if (which == 0) saveFile.launch(item.name) else pickFile.launch(arrayOf("*/*"))
                    }.show()
            }
        }
    }

    private fun refresh() = work("खुल गया", false) { }

    private fun work(done: String, write: Boolean, action: (Ext4Image) -> Unit) {
        val uri = image ?: return
        val dir = path.last()
        busy = true
        status.text = "काम चल रहा है..."
        Thread {
            var list: List<Ext4Image.Item>? = null
            val message = try {
                contentResolver.openFileDescriptor(uri, if (write) "rw" else "r")!!.use { fd ->
                    val out = if (write) FileOutputStream(fd.fileDescriptor).channel else null
                    val fs = Ext4Image(FileInputStream(fd.fileDescriptor).channel, out)
                    action(fs)
                    list = fs.list(dir)
                }
                done
            } catch (e: Exception) {
                "नहीं हो सका: ${e.message}"
            }
            runOnUiThread {
                busy = false
                status.text = message
                list?.let { found ->
                    items = found
                    listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
                        found.map { (if (it.isDir) "📁 " else "📄 ") + it.name })
                }
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (path.size > 1 && !busy) { path.removeAt(path.lastIndex); refresh() }
        else @Suppress("DEPRECATION") super.onBackPressed()
    }
}
