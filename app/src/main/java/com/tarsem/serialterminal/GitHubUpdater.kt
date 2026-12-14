package com.tarsem.serialterminal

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

    fun checkForUpdates(context: Context, silentIfUpToDate: Boolean = true) {
        executor.execute {
            try {
                val apiUrl = "https://api.github.com/repos/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/releases/latest"
                val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "MStarSerialTerminal-Android")
                    connectTimeout = 10000
                    readTimeout = 10000
                }

                if (conn.responseCode != 200) {
                    if (!silentIfUpToDate) {
                        mainHandler.post {
                            Toast.makeText(context, "No release found on GitHub (${conn.responseCode})", Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@execute
                }

                val responseText = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(responseText)
                val tagName = json.optString("tag_name", "").removePrefix("v")
                val releaseNotes = json.optString("body", "New update available.")

                val remoteCodeRegex = Regex("VERSION_CODE:(\\d+)")
                val remoteCode = remoteCodeRegex.find(releaseNotes)?.groupValues?.get(1)?.toIntOrNull() ?: -1

                val isNewer = if (remoteCode > 0) {
                    remoteCode > BuildConfig.VERSION_CODE
                } else {
                    tagName.isNotEmpty() && tagName != BuildConfig.VERSION_NAME
                }

                if (!isNewer) {
                    if (!silentIfUpToDate) {
                        mainHandler.post {
                            Toast.makeText(context, "App is up to date (v${BuildConfig.VERSION_NAME})", Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@execute
                }

                val assets = json.optJSONArray("assets")
                var apkUrl: String? = null
                var apkName = "MStar-SerialTerminal-update.apk"
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", "")
                            apkName = name
                            break
                        }
                    }
                }

                if (apkUrl.isNullOrEmpty()) return@execute

                mainHandler.post {
                    AlertDialog.Builder(context)
                        .setTitle("New Update Available (v$tagName)")
                        .setMessage("Current: v${BuildConfig.VERSION_NAME}\nLatest: v$tagName\n\n$releaseNotes")
                        .setPositiveButton("Download & Install") { _, _ ->
                            downloadAndInstallApk(context, apkUrl, apkName)
                        }
                        .setNegativeButton("Later", null)
                        .show()
                }
            } catch (e: Exception) {
                if (!silentIfUpToDate) {
                    mainHandler.post {
                        Toast.makeText(context, "Update check failed: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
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
