package com.whisprhome.app.data

import android.net.Uri

data class PhoneSetup(val serverUrl: String, val apiKey: String)

object SetupBlob {
    private const val HEADER = "whisprhome-setup:1"

    fun parse(raw: String?): PhoneSetup? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null

        if (text.startsWith("whisprhome://", ignoreCase = true)) {
            val uri = Uri.parse(text)
            if (!uri.scheme.equals("whisprhome", ignoreCase = true)) return null
            val url = uri.getQueryParameter("url").orEmpty().trim()
            val key = uri.getQueryParameter("key").orEmpty().trim()
            if (url.isEmpty() && key.isEmpty()) return null
            return PhoneSetup(url, key)
        }

        val lines = text.replace("\r\n", "\n").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val body = if (lines.first().startsWith("whisprhome-setup", ignoreCase = true)) {
            lines.drop(1)
        } else {
            lines
        }

        var url = ""
        var key = ""
        for (line in body) {
            val lower = line.lowercase()
            when {
                lower.startsWith("url=") -> url = line.substringAfter('=').trim()
                lower.startsWith("key=") -> key = line.substringAfter('=').trim()
            }
        }
        if (url.isEmpty() && key.isEmpty()) return null
        return PhoneSetup(url, key)
    }

    fun format(serverUrl: String, apiKey: String): String =
        "$HEADER\nurl=${serverUrl.trim()}\nkey=${apiKey.trim()}\n"
}
