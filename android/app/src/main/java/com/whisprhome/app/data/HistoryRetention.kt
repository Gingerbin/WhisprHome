package com.whisprhome.app.data

enum class HistoryRetention(val key: String, val label: String, val durationMs: Long?) {
    ETERNAL("eternal", "Eternal", null),
    ONE_MONTH("one_month", "One month", 30L * 24 * 60 * 60 * 1000),
    TWO_WEEKS("two_weeks", "Two weeks", 14L * 24 * 60 * 60 * 1000),
    ONE_WEEK("one_week", "One week", 7L * 24 * 60 * 60 * 1000),
    THREE_DAYS("three_days", "Three days", 3L * 24 * 60 * 60 * 1000),
    ONE_DAY("one_day", "One day", 24L * 60 * 60 * 1000),
    TWELVE_HOURS("twelve_hours", "Twelve hours", 12L * 60 * 60 * 1000),
    TWO_HOURS("two_hours", "Two hours", 2L * 60 * 60 * 1000),
    THIRTY_MINUTES("thirty_minutes", "Thirty minutes", 30L * 60 * 1000),
    NONE("none", "None", 0L);

    companion object {
        fun fromKey(key: String?): HistoryRetention =
            entries.firstOrNull { it.key == key } ?: THREE_DAYS
    }
}
