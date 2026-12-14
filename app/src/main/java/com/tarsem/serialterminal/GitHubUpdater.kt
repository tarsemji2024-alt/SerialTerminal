package com.tarsem.serialterminal

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object GitHubUpdater {

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    // इसी session में "Later" दबाया गया version, और एक साथ दो dialog रोकने के flag
    private var skippedCode = -1
    @Volatile private var busy = false

    fun checkForUpdates(activity: Activity, silentIfUpToDate: Boolean = true) {
        if (busy) return
        busy = true
        executor.execute {
            try {
                val base = "https://github.com/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/releases/latest/download"
                val conn = (URL("$base/version.json").openConnection() as HttpURLConnection).apply {
                    useCaches = false
                    connectTimeout = 10000
                    readTimeout = 10000
                }
                if (conn.responseCode != 200) throw Exception("version.json not found (${conn.responseCode})")
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val code = json.getInt("versionCode")
                val name = json.getString("versionName")
                val notes = json.optString("notes", "नया अपडेट आया है।")
                val apkUrl = json.optString("apkUrl", "$base/Tarsem-Led-Repair.apk")

                mainHandler.post {
                    if (activity.isFinishing || activity.isDestroyed) {
                        busy = false
                    } else if (code <= BuildConfig.VERSION_CODE) {
                        busy = false
                        if (!silentIfUpToDate) toast(activity, "App is up to date (v${BuildConfig.VERSION_NAME})")
                    } else if (silentIfUpToDate && code == skippedCode) {
                        busy = false
                    } else {
                        AlertDialog.Builder(activity)
                            .setTitle("New Update Available (v$name)")
                            .setMessage("Current: v${BuildConfig.VERSION_NAME}\nLatest: v$name\n\n$notes")
                            .setPositiveButton("Download & Install") { _, _ ->
                                downloadAndInstallApk(activity, apkUrl, "Tarsem-Led-Repair.apk")
                            }
                            .setNegativeButton("Later") { _, _ -> skippedCode = code }
                            .setOnDismissListener { busy = false }
                            .show()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    busy = false
                    if (!silentIfUpToDate) toast(activity, "Update check failed: ${e.message}")
                }
            }
        }
    }

    private fun toast(context: Context, text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    private fun downloadAndInstallApk(context: Context, apkUrl: String, fileName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(context, "Allow 'Install unknown apps' permission first", Toast.LENGTH_LONG).show()
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            return
        }

        val progressDialog = ProgressDialog(context).apply {
            setTitle("Downloading Update")
            setMessage("Downloading $fileName...")
            isIndeterminate = false
            max = 100
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            setCancelable(false)
            show()
        }

        executor.execute {
            try {
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                updatesDir.listFiles()?.forEach { it.delete() }
                val outFile = File(updatesDir, fileName)

                val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 30000
                }
                if (conn.responseCode != 200) throw Exception("HTTP ${conn.responseCode}")
                val fileLength = conn.contentLength
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0L
                        var count: Int
                        while (input.read(buffer).also { count = it } != -1) {
                            total += count
                            output.write(buffer, 0, count)
                            if (fileLength > 0) {
                                val pct = ((total * 100) / fileLength).toInt()
                                mainHandler.post { progressDialog.progress = pct }
                            }
                        }
                    }
                }

                mainHandler.post {
                    progressDialog.dismiss()
                    installApkFile(context, outFile)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    progressDialog.dismiss()
                    Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun installApkFile(context: Context, apkFile: File) {
        val apkUri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
    }
}
