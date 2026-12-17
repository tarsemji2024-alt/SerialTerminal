package com.tarsem.serialterminal

import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class UbootCryptActivity : AppCompatActivity() {
    private var keyUri: Uri? = null
    private var imageUri: Uri? = null
    private var busy = false
    private lateinit var status: TextView
    private lateinit var tvKey: TextView
    private lateinit var tvImage: TextView

    private val pickKey = registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) { keyUri = it; tvKey.text = "Key: " + name(it) }
    }
    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) { imageUri = it; tvImage.text = "Image: " + name(it) }
    }
    private val saveOut = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        if (target != null) run(target)
    }
    private var pendingEncrypt = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40) }
        root.addView(TextView(this).apply {
            text = "🔐 UBOOT Decrypt / Encrypt\nboot/recovery को AES key से खोलें या बंद करें।\n" +
                "⚠ Mode (ECB) की पुष्टि नहीं है — पहले एक कॉपी पर जाँच लें।"
            textSize = 14f
        })
        tvKey = TextView(this).apply { text = "Key: चुना नहीं गया (16-byte AES key, जैसे AESboot.bin)" }
        tvImage = TextView(this).apply { text = "Image: चुना नहीं गया" }
        status = TextView(this).apply { text = "" }
        root.addView(Button(this).apply { text = "AES Key चुनें"; setOnClickListener { pickKey.launch(arrayOf("*/*")) } })
        root.addView(tvKey)
        root.addView(Button(this).apply { text = "Image चुनें (.aes या .img)"; setOnClickListener { pickImage.launch(arrayOf("*/*")) } })
        root.addView(tvImage)
        root.addView(Button(this).apply { text = "Decrypt → नई फाइल"; setOnClickListener { start(false) } })
        root.addView(Button(this).apply { text = "Encrypt → नई फाइल"; setOnClickListener { start(true) } })
        root.addView(status)
        setContentView(root)
    }

    private fun start(encrypt: Boolean) {
        if (busy) return
        if (keyUri == null || imageUri == null) { status.text = "पहले key और image दोनों चुनें"; return }
        pendingEncrypt = encrypt
        saveOut.launch(if (encrypt) "encrypted.aes" else "decrypted.img")
    }

    private fun run(target: Uri) {
        val key = keyUri!!; val img = imageUri!!; val encrypt = pendingEncrypt
        busy = true
        status.text = "काम चल रहा है..."
        Thread {
            val message = try {
                val keyBytes = contentResolver.openInputStream(key)!!.use { it.readBytes() }
                val data = contentResolver.openInputStream(img)!!.use { it.readBytes() }
                val out = UbootCrypt.process(keyBytes, data, encrypt)
                contentResolver.openOutputStream(target)!!.use { it.write(out) }
                if (!encrypt) {
                    if (UbootCrypt.looksDecrypted(out)) "✔ Decrypt हो गया, MStar निशान मिला — key सही लगती है।"
                    else "Decrypt हो गया, पर जाना-पहचाना निशान नहीं मिला। key या mode गलत हो सकता है।"
                } else "✔ Encrypt करके सेव कर दिया गया।"
            } catch (e: Exception) {
                "नहीं हो सका: ${e.message}"
            }
            runOnUiThread { busy = false; status.text = message }
        }.start()
    }

    private fun name(uri: Uri): String = uri.lastPathSegment ?: uri.toString()
}
