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
class PartitionCutterActivity : AppCompatActivity() {

    private data class Partition(
        val name: String,
        val type: String,
        val startLba: Long,
        val sectors: Long,
        val sectorSize: Int
    ) {
        val offsetBytes: Long get() = startLba * sectorSize
        val sizeBytes: Long get() = sectors * sectorSize
        val sizeLabel: String get() = formatBytes(sizeBytes)
        val offsetLabel: String get() = formatBytes(offsetBytes)
    }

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
                val fileSize = channel.size()
                if (fileSize < 512) throw IllegalArgumentException("इमेज 512 bytes से छोटी है")
                val first = readAt(channel, 0, minOf(16 * 1024 * 1024L, fileSize).toInt())
                imageSize = fileSize

                // MStar टेबल में MBR का 55 AA निशान नहीं होता, इसलिए इसे पहले जाँचें।
                val mstar = MStarPartitionTable.parse(first)
                if (mstar.isNotEmpty()) {
                    return mstar.map {
                        Partition(it.name, "MStar", it.startSector, it.sectors, MStarPartitionTable.SECTOR)
                    }
                }

                if (u16(first, 510) == 0xAA55) {
                    // Protective MBR (type EE) indicates GPT; otherwise parse MBR entries.
                    val protective = (0 until 4).any { (first[446 + it * 16 + 4].toInt() and 0xFF) == 0xEE }
                    if (protective && fileSize >= 1024) {
                        val gpt = parseGpt(channel, fileSize)
                        if (gpt.isNotEmpty()) return gpt
                    }
                    val mbr = parseMbr(first, fileSize)
                    if (mbr.isNotEmpty() && !protective) return mbr
                }

                val byName = NamePartitionDetector.detect(first)
                if (byName.isNotEmpty()) {
                    return byName.map {
                        Partition(it.name, "नाम से पहचाना (जाँच लें)", it.startSector, it.sectors, MStarPartitionTable.SECTOR)
                    }
                }
                throw IllegalArgumentException("पार्टिशन टेबल नहीं मिली")
            }
        }
    }

    private fun parseGpt(channel: FileChannel, fileSize: Long): List<Partition> {
        val header = readAt(channel, 512, 512)
        if (String(header, 0, 8, Charsets.US_ASCII) != "EFI PART") return emptyList()
        val entryLba = i64(header, 72)
        val entryCount = u32(header, 80).coerceAtMost(4096L).toInt()
        val entrySize = u32(header, 84).coerceIn(128L, 4096L).toInt()
        if (entryCount <= 0 || entryLba < 2) return emptyList()
        val tableOffset = entryLba * 512L
        val tableBytes = entryCount.toLong() * entrySize
        if (tableOffset < 0 || tableOffset + tableBytes > fileSize) return emptyList()
        val table = readAt(channel, tableOffset, tableBytes.toInt())
        val result = mutableListOf<Partition>()
        for (i in 0 until entryCount) {
            val off = i * entrySize
            if (off + 128 > table.size) break
            val typeGuid = table.copyOfRange(off, off + 16)
            if (typeGuid.all { it == 0.toByte() }) continue
            val firstLba = i64(table, off + 32)
            val lastLba = i64(table, off + 40)
            if (firstLba < 0 || lastLba < firstLba) continue
            val nameBytes = table.copyOfRange(off + 56, off + minOf(entrySize, 128))
            val name = String(nameBytes, Charset.forName("UTF-16LE")).trimEnd('\u0000').ifBlank { "GPT_${i + 1}" }
            val type = "GPT " + guidString(typeGuid)
            result.add(Partition(name, type, firstLba, lastLba - firstLba + 1, 512))
        }
        return result
    }

    private fun parseMbr(data: ByteArray, fileSize: Long): List<Partition> {
        val result = mutableListOf<Partition>()
        val names = mapOf(0x07 to "NTFS/exFAT", 0x0B to "FAT32", 0x0C to "FAT32 LBA",
            0x83 to "Linux", 0x82 to "Linux swap", 0xEF to "EFI", 0x27 to "Recovery")
        for (i in 0 until 4) {
            val off = 446 + i * 16
            val type = data[off + 4].toInt() and 0xFF
            val start = u32(data, off + 8)
            val sectors = u32(data, off + 12)
            if (type == 0 || sectors == 0L) continue
            val byteEnd = (start + sectors) * 512L
            if (start < 0 || byteEnd > fileSize) continue
            result.add(Partition("Partition ${i + 1}", "MBR 0x%02X (%s)".format(type, names[type] ?: "Unknown"),
                start, sectors, 512))
        }
        return result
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

    private fun readAt(channel: FileChannel, offset: Long, length: Int): ByteArray {
        val buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
        var position = offset
        while (buffer.hasRemaining()) {
            val n = channel.read(buffer, position)
            if (n <= 0) throw IllegalArgumentException("Partition table अधूरा है")
            position += n
        }
        return buffer.array()
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or ((b[o+1].toLong() and 0xFF) shl 8) or
        ((b[o+2].toLong() and 0xFF) shl 16) or ((b[o+3].toLong() and 0xFF) shl 24)
    private fun i64(b: ByteArray, o: Int): Long = ByteBuffer.wrap(b, o, 8).order(ByteOrder.LITTLE_ENDIAN).long
    private fun guidString(b: ByteArray): String = b.take(4).reversed().joinToString("") { "%02X".format(it) } + "-" +
        b.slice(4..5).reversed().joinToString("") { "%02X".format(it) } + "-" +
        b.slice(6..7).reversed().joinToString("") { "%02X".format(it) } + "-" +
        b.slice(8..9).joinToString("") { "%02X".format(it) } + "-" +
        b.slice(10..15).joinToString("") { "%02X".format(it) }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private fun formatBytes(bytes: Long): String {
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            var value = bytes.toDouble()
            var i = 0
            while (value >= 1024 && i < units.lastIndex) { value /= 1024; i++ }
            return if (i == 0) "$bytes B" else String.format(java.util.Locale.US, "%.2f %s", value, units[i])
        }
    }
}
