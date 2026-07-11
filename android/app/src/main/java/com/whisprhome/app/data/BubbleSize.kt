package com.whisprhome.app.data

enum class BubbleSize(val key: String, val label: String, val sizeDp: Int) {
    SMALL("small", "Small (40)", 40),
    MEDIUM("medium", "Medium (60)", 60),
    LARGE("large", "Large (80)", 80);

    companion object {
        fun fromKey(key: String?): BubbleSize =
            entries.firstOrNull { it.key == key } ?: MEDIUM
    }
}
