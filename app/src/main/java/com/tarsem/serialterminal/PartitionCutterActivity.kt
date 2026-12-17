package com.tarsem.serialterminal

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import kotlin.concurrent.thread

/**
 * Partition Cutter screen.
 *
 * MStar, MBR (primary) और GPT पार्टिशन टेबल पढ़ता है, और चुने हुए पार्टिशन को
 * अलग .bin फाइलों में सेव करता है। Source image पर कभी कुछ नहीं लिखता।
 */
private typealias Partition = PartitionTableReader.Partition

private val Partition.sizeLabel: String
    get() = formatBytes(sizeBytes)

private val Partition.offsetLabel: String
    get() = formatBytes(offsetBytes)

private fun formatBytes(bytes: Long): String {
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var i = 0
    while (value >= 1024 && i < units.lastIndex) {
        value /= 1024
        i++
    }
    return if (i == 0) "$bytes B"
    else String.format(java.util.Locale.US, "%.2f %s", value, units[i])
}

class PartitionCutterActivity : AppCompatActivity() {
    private lateinit var tvImage: TextView
    private lateinit var tvCount: TextView
    private lateinit var tvStatus: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var btnSaveSelection: Button
    private lateinit var btnSaveLocation: Button

    private var imageUri: Uri? = null
    private var outputTreeUri: Uri? = null
    private var partitions: List<Partition> = emptyList()
    private val selected = linkedSetOf<Int>()
    private var selectionConfirmed = false
    private var imageSize = 0L

    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            imageUri = uri
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            tvImage.text = queryDisplayName(uri) ?: "इमेज चुनी गई"
            scanImage(uri)
        }
    }

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            outputTreeUri = uri
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            if (!selectionConfirmed || selected.isEmpty()) {
                toast("पहले पार्टिशन चुनकर SAVE PARTITION दबाएँ।")
                return@registerForActivityResult
            }
            exportSelected(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_partition_cutter)
        findViewById<android.view.View>(R.id.btnOpenExplorer).setOnClickListener {
            startActivity(android.content.Intent(this, Ext4ExplorerActivity::class.java))
        }
        tvImage = findViewById(R.id.tvPartitionImage)
        tvCount = findViewById(R.id.tvPartitionCount)
        tvStatus = findViewById(R.id.tvPartitionStatus)
        listContainer = findViewById(R.id.partitionList)
        btnSaveSelection = findViewById(R.id.btnSavePartitionSelection)
        btnSaveLocation = findViewById(R.id.btnSavePartitionLocation)

        findViewById<Button>(R.id.btnImportPartitionImage).setOnClickListener {
            pickImage.launch(arrayOf("application/octet-stream", "application/x-raw-disk-image", "image/*", "*/*"))
        }
        btnSaveSelection.setOnClickListener {
            selected.clear()
            for (i in partitions.indices) {
                val cb = listContainer.findViewWithTag<CheckBox>("partition_$i")
                if (cb?.isChecked == true) selected.add(i)
            }
            if (selected.isEmpty()) {
                toast("कम-से-कम एक पार्टिशन चुनें।")
            } else {
                selectionConfirmed = true
                btnSaveLocation.isEnabled = true
                tvStatus.text = "${selected.size} पार्टिशन चुने गए। अब SAVE LOCATION दबाएँ।"
            }
        }
        btnSaveLocation.setOnClickListener {
            if (!selectionConfirmed || selected.isEmpty()) {
                toast("पहले पार्टिशन चुनकर SAVE PARTITION दबाएँ।")
            } else {
                pickFolder.launch(null)
            }
        }
    }

    private fun scanImage(uri: Uri) {
        partitions = emptyList()
        selected.clear()
        selectionConfirmed = false
        btnSaveSelection.isEnabled = false
        btnSaveLocation.isEnabled = false
        listContainer.removeAllViews()
        tvCount.text = "0 Partition"
        tvStatus.text = "इमेज पढ़ी जा रही है और पार्टिशन खोजे जा रहे हैं…"

        thread {
            try {
                val found = parsePartitions(uri)
                runOnUiThread {
                    partitions = found
                    renderPartitions()
                    tvCount.text = "${found.size} Partition"
                    val usable = found.count { isComplete(it) }
                    tvStatus.text = when {
                        found.isEmpty() -> "कोई पार्टिशन नहीं मिला।"
                        usable == 0 -> "${found.size} पार्टिशन की सूची मिली, पर इस फाइल में उनका डेटा नहीं है। पूरा eMMC डंप चुनें।"
                        usable < found.size -> "${found.size} में से $usable पार्टिशन इस इमेज में पूरे हैं। जरूरी पार्टिशन चुनें।"
                        else -> "${found.size} पार्टिशन मिले। जरूरी पार्टिशन मैन्युअली चुनें।"
                    }
                    btnSaveSelection.isEnabled = usable > 0
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvStatus.text = "इमेज पढ़ने में समस्या: ${e.message ?: "Unknown error"}"
                    toast("Partition scan असफल रहा।")
                }
            }
        }
    }

    private fun renderPartitions() {
        listContainer.removeAllViews()
        partitions.forEachIndexed { index, p ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                setBackgroundResource(R.drawable.bg_partition_row)
            }
            val check = CheckBox(this).apply {
                tag = "partition_$index"
                text = "${p.name}  •  ${p.sizeLabel}"
                textSize = 16f
                setTextColor(0xFFF2F7FF.toInt())
                isEnabled = isComplete(p)
                buttonTintList = android.content.res.ColorStateList.valueOf(0xFF18C9F0.toInt())
            }
            val detail = TextView(this).apply {
                text = "${p.type}   |   Offset: ${p.offsetLabel}   |   Start LBA: ${p.startLba}   |   Sectors: ${p.sectors}" +
                    if (isComplete(p)) "" else "\nइस इमेज में इसका पूरा डेटा नहीं है"
                textSize = 12f
                setTextColor(0xFFAAC4E2.toInt())
                setPadding(dp(34), 0, 0, 0)
            }
            row.addView(check)
            row.addView(detail)
            listContainer.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun isComplete(p: Partition) = p.offsetBytes + p.sizeBytes <= imageSize

    private fun parsePartitions(uri: Uri): List<Partition> {
        val pfd = contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("फाइल खुल नहीं सकी")
        pfd.use {
            FileInputStream(it.fileDescriptor).channel.use { channel ->
                imageSize = channel.size()
                return PartitionTableReader.detect(channel, imageSize)
            }
        }
    }

    private fun exportSelected(treeUri: Uri) {
        val snapshot = selected.map { partitions[it] }
        btnSaveLocation.isEnabled = false
        tvStatus.text = "منتخب पार्टिशन अलग फाइलों में सेव हो रहे हैं…"
        thread {
            val created = mutableListOf<String>()
            try {
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
                val pfd = contentResolver.openFileDescriptor(imageUri!!, "r")
                    ?: throw IllegalStateException("Source image नहीं खुली")
                pfd.use { descriptor ->
                    FileInputStream(descriptor.fileDescriptor).channel.use { source ->
                        snapshot.forEach { part ->
                            val safe = part.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "partition" }
                            val fileName = "${safe}.bin"
                            val outUri = DocumentsContract.createDocument(contentResolver, parent,
                                "application/octet-stream", fileName)
                                ?: throw IllegalStateException("$fileName नहीं बन सकी")
                            contentResolver.openFileDescriptor(outUri, "w")!!.use { outPfd ->
                                FileOutputStream(outPfd.fileDescriptor).channel.use { target ->
                                    var pos = part.offsetBytes
                                    var remaining = part.sizeBytes
                                    val buffer = ByteBuffer.allocateDirect(1024 * 1024)
                                    while (remaining > 0) {
                                        buffer.clear()
                                        buffer.limit(minOf(buffer.capacity().toLong(), remaining).toInt())
                                        val read = source.read(buffer, pos)
                                        if (read <= 0) throw IllegalStateException("फाइल का डेटा अधूरा पढ़ा गया: $fileName")
                                        buffer.flip()
                                        while (buffer.hasRemaining()) target.write(buffer)
                                        pos += read
                                        remaining -= read
                                    }
                                    target.force(true)
                                }
                            }
                            created.add(fileName)
                        }
                    }
                }
                runOnUiThread {
                    btnSaveLocation.isEnabled = true
                    tvStatus.text = "${created.size} पार्टिशन सेव हो गए।"
                    showExportComplete(created, treeUri)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    btnSaveLocation.isEnabled = true
                    tvStatus.text = "सेव नहीं हो सका: ${e.message}" +
                        if (snapshot.any { it.sizeBytes >= 4294967296L }) "\n4 GB या बड़ा पार्टिशन FAT32 कार्ड/पेनड्राइव पर सेव नहीं होता।" else ""
                    toast("Partition export असफल रहा।")
                }
            }
        }
    }

    private fun showExportComplete(files: List<String>, treeUri: Uri) {
        AlertDialog.Builder(this)
            .setTitle("पार्टिशन बन चुके हैं")
            .setMessage("चुने हुए ${files.size} पार्टिशन सेव हो गए:\n\n${files.joinToString("\n")}\n\nOK दबाकर फोल्डर खोलें या Cancel दबाकर वापस जाएँ।")
            .setPositiveButton("OK") { _, _ -> showSavedFiles(files) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSavedFiles(files: List<String>) {
        AlertDialog.Builder(this)
            .setTitle("Saved Partitions")
            .setItems(files.toTypedArray(), null)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0)
        }
        return uri.lastPathSegment
    }


    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

}
