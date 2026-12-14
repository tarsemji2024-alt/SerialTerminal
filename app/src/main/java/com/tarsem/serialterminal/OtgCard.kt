package com.tarsem.serialterminal

import android.content.Context
import android.net.Uri
import android.provider.Settings

object OtgScan {
    // फ़ोन की settings में "otg" नाम वाली entries सिर्फ़ पढ़ता है (कुछ फ़ोन पर कुछ नहीं मिलेगा)
    fun read(context: Context): String {
        val found = mutableListOf<String>()
        val tables = listOf(Settings.System.CONTENT_URI, Settings.Global.CONTENT_URI, Settings.Secure.CONTENT_URI)
        for (uri: Uri in tables) {
            try {
                context.contentResolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(0) ?: continue
                        if (name.contains("otg", ignoreCase = true)) {
                            found.add("${uri.lastPathSegment}: $name = ${c.getString(1)}")
                        }
                    }
                }
            } catch (e: Exception) {
                // इस table को पढ़ने की अनुमति नहीं
            }
        }
        return if (found.isEmpty()) "फ़ोन ने कोई OTG setting नहीं बताई" else found.joinToString("\n")
    }
}
