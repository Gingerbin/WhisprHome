package com.whisprhome.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class TranscriptEntry(
    val id: String,
    val text: String,
    val createdAtMs: Long,
)

class TranscriptHistoryStore(context: Context) {
    private val file = File(context.filesDir, "transcript_history.json")
    private val prefs = Prefs(context)
    private val lock = Any()

    fun add(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        if (prefs.historyRetention == HistoryRetention.NONE) {
            prefs.lastTranscript = cleaned
            return
        }
        synchronized(lock) {
            val entries = loadUnlocked().toMutableList()
            entries.add(
                0,
                TranscriptEntry(
                    id = "${System.currentTimeMillis()}-${entries.size}",
                    text = cleaned,
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
            val pruned = pruneUnlocked(entries)
            saveUnlocked(pruned)
            prefs.lastTranscript = cleaned
        }
    }

    fun list(): List<TranscriptEntry> = synchronized(lock) {
        val pruned = pruneUnlocked(loadUnlocked().toMutableList())
        saveUnlocked(pruned)
        pruned
    }

    fun clear() = synchronized(lock) {
        saveUnlocked(emptyList())
        prefs.lastTranscript = ""
    }

    fun formatForDisplay(entries: List<TranscriptEntry> = list()): String {
        if (prefs.historyRetention == HistoryRetention.NONE) {
            return prefs.lastTranscript.ifBlank { "—" }
        }
        if (entries.isEmpty()) return "—"
        val formatter = SimpleDateFormat("EEE HH:mm", Locale.getDefault()).apply {
            timeZone = TimeZone.getDefault()
        }
        return entries.joinToString("\n\n") { entry ->
            val whenText = formatter.format(Date(entry.createdAtMs))
            "$whenText\n${entry.text}"
        }
    }

    private fun pruneUnlocked(entries: MutableList<TranscriptEntry>): List<TranscriptEntry> {
        val retention = prefs.historyRetention
        when (val duration = retention.durationMs) {
            null -> Unit // eternal
            0L -> return emptyList()
            else -> {
                val cutoff = System.currentTimeMillis() - duration
                entries.removeAll { it.createdAtMs < cutoff }
            }
        }
        // Soft cap so the file can't grow forever even on Eternal.
        if (entries.size > MAX_ENTRIES) {
            return entries.take(MAX_ENTRIES)
        }
        return entries
    }

    private fun loadUnlocked(): List<TranscriptEntry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val root = JSONObject(file.readText())
            val array = root.optJSONArray("entries") ?: JSONArray()
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val text = obj.optString("text")
                    if (text.isBlank()) continue
                    add(
                        TranscriptEntry(
                            id = obj.optString("id", i.toString()),
                            text = text,
                            createdAtMs = obj.optLong("createdAtMs", 0L),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveUnlocked(entries: List<TranscriptEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("text", entry.text)
                    .put("createdAtMs", entry.createdAtMs),
            )
        }
        file.writeText(JSONObject().put("entries", array).toString())
    }

    companion object {
        private const val MAX_ENTRIES = 500
    }
}
