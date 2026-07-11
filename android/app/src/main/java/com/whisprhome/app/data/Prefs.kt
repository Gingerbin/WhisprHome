package com.whisprhome.app.data

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL).orEmpty()
        set(value) = prefs.edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply()

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_API_KEY, value.trim()).apply()

    var lastTranscript: String
        get() = prefs.getString(KEY_LAST_TRANSCRIPT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_TRANSCRIPT, value).apply()

    var bubbleX: Int
        get() = prefs.getInt(KEY_BUBBLE_X, Int.MIN_VALUE)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_X, value).apply()

    var bubbleY: Int
        get() = prefs.getInt(KEY_BUBBLE_Y, Int.MIN_VALUE)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_Y, value).apply()

    var bubbleRunning: Boolean
        get() = prefs.getBoolean(KEY_BUBBLE_RUNNING, false)
        set(value) = prefs.edit().putBoolean(KEY_BUBBLE_RUNNING, value).apply()

    var historyRetention: HistoryRetention
        get() = HistoryRetention.fromKey(prefs.getString(KEY_HISTORY_RETENTION, HistoryRetention.THREE_DAYS.key))
        set(value) = prefs.edit().putString(KEY_HISTORY_RETENTION, value.key).apply()

    var bubbleSize: BubbleSize
        get() = BubbleSize.fromKey(prefs.getString(KEY_BUBBLE_SIZE, BubbleSize.MEDIUM.key))
        set(value) = prefs.edit().putString(KEY_BUBBLE_SIZE, value.key).apply()

    companion object {
        private const val PREFS_NAME = "whisprhome"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_LAST_TRANSCRIPT = "last_transcript"
        private const val KEY_BUBBLE_X = "bubble_x"
        private const val KEY_BUBBLE_Y = "bubble_y"
        private const val KEY_BUBBLE_RUNNING = "bubble_running"
        private const val KEY_HISTORY_RETENTION = "history_retention"
        private const val KEY_BUBBLE_SIZE = "bubble_size"
        const val DEFAULT_SERVER_URL = ""
    }
}
