package com.tarsem.serialterminal

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Date
import java.util.Locale

/**
 * PC की mmc.exe (EMMC Reader) का फ़ोन वाला रूप:
 * ① USB DETECT  ② कितने सेक्टर पढ़ने हैं  ③ Save Location  →  START READ
 * पेन ड्राइव का कच्चा डेटा पढ़कर .img फ़ाइल बनाता है। ड्राइव पर कुछ नहीं लिखता।
 */
class UsbReadActivity : AppCompatActivity() {

    companion object {
        private const val ACTION_READ_PERMISSION = "com.tarsem.serialterminal.USB_READ_PERMISSION"
        private const val CHUNK_SECTORS = 1024
        private const val MAX_CONSECUTIVE_BAD = 2000
    }

    private lateinit var usbManager: UsbManager
    private lateinit var btnDetect: Button
    private lateinit var btnSave: Button
    private lateinit var btnStop: Button
    private lateinit var etStart: EditText
    private lateinit var etCount: EditText
    private lateinit var tvSaveName: TextView
    private lateinit var tvPercent: TextView
    private lateinit var tvStats: TextView
    private lateinit var tvResult: TextView
    private lateinit var progress: ProgressBar

    @Volatile private var disk: RawUsbDisk? = null
    @Volatile private var running = false
    @Volatile private var stopRequested = false
    @Volatile private var detached = false
    private var saveUri: Uri? = null

    private val pickSave = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val uri = res.data?.data
            if (uri != null) {
                saveUri = uri
                tvSaveName.text = displayName(uri)
                startRead()
            }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_READ_PERMISSION -> {
                    val device = usbDeviceFrom(intent)
                    if (device != null && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        openDisk(device)
                    } else {
                        runOnUiThread {
                            btnDetect.text = "USB DETECT"
                            Toast.makeText(this@UsbReadActivity, "USB अनुमति नहीं मिली। दोबारा Detect करके Allow करें।", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = usbDeviceFrom(intent)
                    val current = disk
                    if (device != null && current != null && device.deviceName == current.device.deviceName) {
                        detached = true
                        current.close()
                        disk = null
                        runOnUiThread {
                            btnDetect.text = "USB DETECT"
                            Toast.makeText(this@UsbReadActivity, "पेन ड्राइव निकल गई", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun usbDeviceFrom(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_usb_read)
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        if (usbManager.deviceList.values.none { RawUsbDisk.isMassStorage(it) }) Notice.show(this, Notice.PENDRIVE)

        btnDetect = findViewById(R.id.btnDetect)
        btnSave = findViewById(R.id.btnSave)
        btnStop = findViewById(R.id.btnStop)
        etStart = findViewById(R.id.etStart)
        etCount = findViewById(R.id.etCount)
        tvSaveName = findViewById(R.id.tvSaveName)
        tvPercent = findViewById(R.id.tvPercent)
        tvStats = findViewById(R.id.tvStats)
        tvResult = findViewById(R.id.tvResult)
        progress = findViewById(R.id.progress)

        val filter = IntentFilter().apply {
            addAction(ACTION_READ_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }

        btnDetect.setOnClickListener { detect() }
        btnSave.setOnClickListener { chooseSaveLocation() }
        btnStop.setOnClickListener {
            stopRequested = true
            btnStop.isEnabled = false
            btnStop.text = "रोक रहे हैं…"
        }
        findViewById<android.view.View>(R.id.warningCard).postDelayed({
            findViewById<android.view.View>(R.id.warningCard).visibility = android.view.View.GONE
        }, 10_000L)
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(receiver)
        } catch (e: Exception) {
        }
        stopRequested = true
        if (!running) disk?.close()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (running) {
            AlertDialog.Builder(this)
                .setMessage("पढ़ना चल रहा है। अभी बंद करने पर फ़ाइल अधूरी रहेगी। बंद करें?")
                .setPositiveButton("बंद करें") { _, _ ->
                    stopRequested = true
                    finish()
                }
                .setNegativeButton("रुकिए", null)
                .show()
        } else {
            super.onBackPressed()
        }
    }

    // ---------- ① USB DETECT ----------

    private fun detect() {
        if (running) return
        val list = usbManager.deviceList.values.filter { RawUsbDisk.isMassStorage(it) }
        if (list.isEmpty()) {
            btnDetect.text = "USB DETECT  ·  पेन ड्राइव नहीं मिली"
            Notice.show(this, Notice.PENDRIVE)
            return
        }
        val device = list[0]
        btnDetect.text = "USB कनेक्ट हो रही है…"
        if (usbManager.hasPermission(device)) {
            openDisk(device)
        } else {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(
                this, 1, Intent(ACTION_READ_PERMISSION).setPackage(packageName), flags
            )
            usbManager.requestPermission(device, pi)
            Toast.makeText(this, "USB अनुमति के लिए Allow दबाएँ", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openDisk(device: UsbDevice) {
        runOnUiThread { btnDetect.text = "USB खुल रही है…" }
        Thread {
            try {
                disk?.close()
                disk = null
                detached = false
                val d = RawUsbDisk(usbManager, device)
                d.open()
                disk = d
                val gib = d.blocks.toDouble() * d.blockSize / (1024.0 * 1024.0 * 1024.0)
                val name = (try { device.productName } catch (_: Exception) { null })
                    ?.takeIf { it.isNotBlank() } ?: "USB Storage"
                val sizeText = if (gib >= 1.0) String.format(Locale.US, "%.1f GB", gib)
                    else String.format(Locale.US, "%.0f MB", gib * 1024.0)
                runOnUiThread {
                    btnDetect.text = "✓  $name  ·  $sizeText"
                    btnDetect.contentDescription = "USB detected: $name, $sizeText"
                }
            } catch (e: Exception) {
                val msg = e.message ?: e.toString()
                runOnUiThread {
                    btnDetect.text = "USB DETECT"
                    Toast.makeText(this, "USB नहीं खुली: $msg", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    // ---------- ③ Save Location ----------

    private fun chooseSaveLocation() {
        if (disk == null) {
            Toast.makeText(this, "पहले USB DETECT दबाकर पेन ड्राइव चुनें", Toast.LENGTH_SHORT).show()
            return
        }
        val startValue = parseNum(etStart.text.toString())
        val countValue = parseNum(etCount.text.toString())
        if (startValue == null || startValue < 0 || countValue == null || countValue <= 0) {
            Toast.makeText(this, "शुरुआती और कुल सेक्टर की सही संख्या भरें", Toast.LENGTH_LONG).show()
            return
        }
        val capacity = disk?.blocks ?: 0L
        if (startValue >= capacity || countValue > capacity - startValue) {
            Toast.makeText(this, "चुनी गई सेक्टर रेंज पेन ड्राइव की क्षमता से बाहर है", Toast.LENGTH_LONG).show()
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, "emmc_backup_$stamp.img")
        }
        pickSave.launch(intent)
    }

    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getString(0)
                    if (!n.isNullOrEmpty()) return n
                }
            }
        } catch (e: Exception) {
        }
        return uri.lastPathSegment ?: uri.toString()
    }

    // ---------- ② अंक: दशमलव या hex ----------

    private fun parseNum(text: String): Long? {
        val t = text.trim().replace(",", "").replace("_", "").replace(" ", "")
        if (t.isEmpty()) return null
        return try {
            when {
                t.startsWith("0x", ignoreCase = true) -> t.substring(2).toLong(16)
                t.endsWith("h", ignoreCase = true) -> t.substring(0, t.length - 1).toLong(16)
                else -> t.toLong()
            }
        } catch (e: NumberFormatException) {
            null
        }
    }

    // ---------- START READ ----------

    private fun startRead() {
        if (running) return
        val d = disk
        if (d == null) {
            Toast.makeText(this, "पहले USB DETECT दबाइए", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = saveUri
        if (uri == null) {
            Toast.makeText(this, "पहले Save Location चुनिए", Toast.LENGTH_SHORT).show()
            return
        }
        val startText = etStart.text.toString()
        val start = if (startText.isBlank()) 0L else parseNum(startText)
        if (start == null || start < 0) {
            tvResult.text = "✖ शुरुआती सेक्टर सही भरिए (0 या उससे ज़्यादा)।"
            return
        }
        if (start >= d.blocks) {
            tvResult.text = "✖ शुरुआती सेक्टर ड्राइव से बाहर है। कुल सेक्टर: ${d.blocks}"
            return
        }
        val countText = etCount.text.toString()
        val total: Long
        if (countText.isBlank()) {
            total = d.blocks - start
        } else {
            val n = parseNum(countText)
            if (n == null || n <= 0) {
                tvResult.text = "✖ कुल सेक्टर की गिनती 0 से ज़्यादा होनी चाहिए।"
                return
            }
            total = n
        }
        if (start + total > d.blocks) {
            tvResult.text = "✖ इस ड्राइव में कुल ${d.blocks} सेक्टर हैं। शुरुआत $start से ज़्यादा से ज़्यादा " +
                "${d.blocks - start} सेक्टर पढ़ सकते हैं।"
            return
        }

        running = true
        stopRequested = false
        detached = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setControlsEnabled(false)
        tvResult.text = "रीडिंग चल रही है…"
        progress.progress = 0
        tvPercent.text = "0.0%"
        btnStop.visibility = android.view.View.VISIBLE
        btnStop.isEnabled = true
        btnStop.text = "■ रोकें"
        tvStats.text = "रीडिंग शुरू हो रही है…"
        Thread { readLoop(d, uri, start, total, true) }.start()
    }

    private fun readLoop(d: RawUsbDisk, uri: Uri, start: Long, total: Long, wantHash: Boolean) {
        val bs = d.blockSize
        val t0 = System.currentTimeMillis()
        var pfd: ParcelFileDescriptor? = null
        var out: FileOutputStream? = null
        var done = 0L
        var bad = 0L
        var consecutiveBad = 0
        var error: String? = null
        var hashHex: String? = null
        var lastUi = 0L
        try {
            pfd = contentResolver.openFileDescriptor(uri, "wt") ?: throw IOException("फ़ाइल नहीं खुली")
            out = FileOutputStream(pfd.fileDescriptor)
            val digest = if (wantHash) MessageDigest.getInstance("SHA-256") else null
            val buf = ByteArray(CHUNK_SECTORS * bs)

            while (done < total && !stopRequested) {
                if (detached) throw IOException("पेन ड्राइव निकल गई")
                val n = minOf(CHUNK_SECTORS.toLong(), total - done).toInt()
                val lba = start + done

                if (d.readSectors(lba, n, buf, 0)) {
                    consecutiveBad = 0
                } else {
                    // चंक में गड़बड़ी: सेक्टर-सेक्टर पढ़ो, ख़राब सेक्टर की जगह zero
                    for (s in 0 until n) {
                        if (stopRequested || detached) break
                        var ok = d.readSectors(lba + s, 1, buf, s * bs)
                        if (!ok) ok = d.readSectors(lba + s, 1, buf, s * bs)
                        if (ok) {
                            consecutiveBad = 0
                        } else {
                            Arrays.fill(buf, s * bs, (s + 1) * bs, 0.toByte())
                            bad++
                            consecutiveBad++
                            if (consecutiveBad >= MAX_CONSECUTIVE_BAD) {
                                throw IOException("लगातार बहुत सेक्टर नहीं पढ़े गए, ड्राइव जवाब नहीं दे रही")
                            }
                        }
                    }
                    if (stopRequested || detached) break
                }

                out.write(buf, 0, n * bs)
                digest?.update(buf, 0, n * bs)
                done += n

                val now = System.currentTimeMillis()
                if (now - lastUi >= 300) {
                    lastUi = now
                    val doneNow = done
                    val badNow = bad
                    runOnUiThread { showProgress(doneNow, total, badNow, bs, t0) }
                }
            }

            out.flush()
            if (digest != null && !stopRequested && error == null && done >= total) {
                val sb = StringBuilder()
                for (b in digest.digest()) sb.append(String.format("%02x", b))
                hashHex = sb.toString()
            }
        } catch (e: Exception) {
            error = e.message ?: e.toString()
        } finally {
            try {
                pfd?.fileDescriptor?.sync()
            } catch (e: Exception) {
            }
            try {
                out?.close()
            } catch (e: Exception) {
            }
            try {
                pfd?.close()
            } catch (e: Exception) {
            }
        }

        val finalDone = done
        val finalBad = bad
        val finalError = error
        val finalHash = hashHex
        val seconds = (System.currentTimeMillis() - t0) / 1000
        runOnUiThread {
            showProgress(finalDone, total, finalBad, bs, t0)
            finishRead(uri, finalDone, finalBad, bs, seconds, finalError, finalHash)
        }
    }

    private fun showProgress(done: Long, total: Long, bad: Long, bs: Int, t0: Long) {
        val pct = if (total > 0) done * 100.0 / total else 0.0
        progress.progress = (pct * 10).toInt()
        tvPercent.text = String.format(Locale.US, "%.1f%%", pct)
        val bytes = done * bs
        val elapsed = (System.currentTimeMillis() - t0) / 1000.0
        val speed = if (elapsed > 0) bytes / elapsed else 0.0
        val remaining = total - done
        val eta = if (speed > 0) (remaining * bs / speed).toLong() else 0L
        tvStats.text = String.format(
            Locale.US,
            "पढ़े गए सेक्टर: %d / %d\nबाक़ी सेक्टर: %d\nपढ़ा हुआ डेटा: %s\nस्पीड: %.1f MB/s\nबचा समय: %s\nख़राब सेक्टर: %d",
            done, total, remaining, fmtBytes(bytes), speed / 1_000_000.0, fmtTime(eta), bad
        )
    }

    private fun finishRead(
        uri: Uri, done: Long, bad: Long, bs: Int, seconds: Long, error: String?, hashHex: String?
    ) {
        running = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setControlsEnabled(true)
        val sb = StringBuilder()
        when {
            error != null -> sb.append("✖ ").append(error).append("\n(अधूरी फ़ाइल बनी है)")
            stopRequested -> sb.append("■ रोक दिया गया (अधूरी फ़ाइल बनी है)।")
            else -> sb.append("✔ पढ़ना पूरा हुआ।")
        }
        sb.append("\nफ़ाइल: ").append(displayName(uri))
        sb.append("\nपढ़े गए: ").append(done).append(" सेक्टर (").append(fmtBytes(done * bs))
            .append(")   •   समय: ").append(fmtTime(seconds))
        if (bad > 0) sb.append("\n⚠ ").append(bad).append(" ख़राब सेक्टर पढ़े नहीं जा सके, उनकी जगह zero भरा गया।")
        if (hashHex != null) sb.append("\nSHA-256: ").append(hashHex)
        if (error == null && !stopRequested) {
            sb.append("\n\n").append(Notice.NO_FORMAT)
            findViewById<android.view.View>(R.id.warningCard).visibility = android.view.View.VISIBLE
        }
        val report = sb.toString()
        tvResult.text = if (error == null && !stopRequested) "✓ बैकअप पूरा हुआ" else "रीडिंग पूरी नहीं हुई"
        btnStop.visibility = android.view.View.GONE
        btnStop.text = "■ रोकें"
        AlertDialog.Builder(this)
            .setTitle(if (error == null && !stopRequested) "USB बैकअप रिपोर्ट" else "रीडिंग रिपोर्ट")
            .setMessage(report)
            .setPositiveButton("OK", null)
            .setCancelable(false)
            .show()
    }

    private fun setControlsEnabled(enabled: Boolean) {
        btnDetect.isEnabled = enabled
        btnSave.isEnabled = enabled
        etStart.isEnabled = enabled
        etCount.isEnabled = enabled
        btnStop.isEnabled = !enabled
    }

    private fun fmtBytes(b: Long): String {
        return when {
            b >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", b / 1e9)
            b >= 1_000_000L -> String.format(Locale.US, "%.1f MB", b / 1e6)
            else -> "$b B"
        }
    }

    private fun fmtTime(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }
}
