package com.tarsem.serialterminal

import android.net.Uri
import android.os.Bundle
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Unpack: इमेज की पार्टिशन टेबल पढ़कर हर पार्टिशन का साइज़/पता दिखाता है
 * (काटना Image → Partition से होता है)।
 * Pack: काटी हुई .bin फाइलों को उनकी जगह पर वापस फुल इमेज में लिख देता है,
 * ताकि एक फाइल बन जाए। इमेज का साइज़ नहीं बदलता।
 */
class FirmwarePackActivity : AppCompatActivity() {
    private var imageUri: Uri? = null
    private var partitions = listOf<PartitionTableReader.Partition>()
    private var busy = false
    private lateinit var status: TextView
    private lateinit var list: ListView

    private val openImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { imageUri = uri; scan() }
    }
    private var target: PartitionTableReader.Partition? = null
    private val pickPartFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val p = target
        if (uri != null && p != null) writeBack(p, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        root.addView(TextView(this).apply {
            text = "📦 Pack / Unpack Firmware\nपहले इमेज की कॉपी खोलें। किसी पार्टिशन पर टैप करके " +
                "उसकी कटी-बदली हुई .bin फाइल चुनें — वह उसी पार्टिशन की जगह वापस लिखी जाएगी।"
            textSize = 13f
        })
        root.addView(Button(this).apply { text = "इमेज की कॉपी खोलें"; setOnClickListener { if (!busy) openImage.launch(arrayOf("*/*")) } })
        status = TextView(this).apply { text = "" }
        list = ListView(this)
        root.addView(status)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        list.setOnItemClickListener { _, _, pos, _ ->
            if (!busy) {
                target = partitions[pos]
                pickPartFile.launch(arrayOf("*/*"))
            }
        }
    }

    private fun scan() {
        val uri = imageUri ?: return
        busy = true
        status.text = "पार्टिशन टेबल पढ़ी जा रही है..."
        Thread {
            var found: List<PartitionTableReader.Partition>? = null
            val message = try {
                contentResolver.openFileDescriptor(uri, "r")!!.use { fd ->
                    FileInputStream(fd.fileDescriptor).channel.use { ch ->
                        found = PartitionTableReader.detect(ch, ch.size())
                    }
                }
                "${found!!.size} पार्टिशन मिले। किसी पर टैप करके उसकी फाइल वापस डालें।"
            } catch (e: Exception) { "नहीं पढ़ी गई: ${e.message}" }
            runOnUiThread {
                busy = false
                status.text = message
                found?.let {
                    partitions = it
                    list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
                        it.map { p -> "${p.name}  (${p.sizeBytes} bytes, offset 0x%X)".format(p.offsetBytes) })
                }
            }
        }.start()
    }

    private fun writeBack(part: PartitionTableReader.Partition, fileUri: Uri) {
        val img = imageUri ?: return
        busy = true
        status.text = "${part.name}: वापस लिखी जा रही है..."
        Thread {
            val message = try {
                val fileSize = contentResolver.openFileDescriptor(fileUri, "r")!!.use { it.statSize }
                require(fileSize <= part.sizeBytes) {
                    "चुनी फाइल (${fileSize} bytes) पार्टिशन (${part.sizeBytes} bytes) से बड़ी है"
                }
                contentResolver.openFileDescriptor(img, "rw")!!.use { fd ->
                    FileOutputStream(fd.fileDescriptor).channel.use { out ->
                        contentResolver.openInputStream(fileUri)!!.use { input ->
                            var pos = part.offsetBytes
                            val buf = ByteArray(1 shl 20)
                            var total = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(java.nio.ByteBuffer.wrap(buf, 0, n), pos)
                                pos += n; total += n
                            }
                            if (total < part.sizeBytes) {
                                // बाकी जगह zero से भरें ताकि पुराना डेटा न बचे
                                val zero = ByteArray(minOf(1 shl 20, (part.sizeBytes - total).toInt()))
                                var left = part.sizeBytes - total
                                while (left > 0) {
                                    val n = minOf(zero.size.toLong(), left).toInt()
                                    out.write(java.nio.ByteBuffer.wrap(zero, 0, n), pos)
                                    pos += n; left -= n
                                }
                            }
                        }
                        out.force(true)
                    }
                }
                "✔ ${part.name} वापस लिख दी गई (${fileSize} / ${part.sizeBytes} bytes)" +
                    if (fileSize < part.sizeBytes) "\nबाकी जगह zero से भरी गई।" else ""
            } catch (e: Exception) {
                "${part.name}: नहीं हो सका: ${e.message}"
            }
            runOnUiThread { busy = false; status.text = message }
        }.start()
    }
}
