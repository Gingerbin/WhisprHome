package com.whisprhome.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.whisprhome.app.overlay.FloatingBubbleService

class FocusAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        serviceInfo = serviceInfo?.apply {
            eventTypes = AccessibilityEvent.TYPE_VIEW_FOCUSED or
                AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_CLICKED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = flags or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            notificationTimeout = 50
        }
        evaluateRootFocus()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            -> evaluateRootFocus()
        }
    }

    private fun evaluateRootFocus() {
        val root = rootInActiveWindow
        try {
            evaluateFocus(root)
        } finally {
            root?.recycle()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        FloatingBubbleService.setEditableFocus(false)
        super.onDestroy()
    }

    fun insertText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = findFocusedEditable(root) ?: run {
            root.recycle()
            return false
        }
        val inserted = tryInsert(focused, text)
        focused.recycle()
        root.recycle()
        return inserted
    }

    private fun evaluateFocus(node: AccessibilityNodeInfo?) {
        if (node == null) {
            FloatingBubbleService.setEditableFocus(false)
            return
        }
        val focused = findFocusedEditable(node)
        val packageName = focused?.packageName?.toString().orEmpty()
        val inputType = focused?.inputType ?: 0
        val sensitive = isSensitive(packageName, inputType)
        val show = focused != null && !sensitive
        focused?.recycle()
        FloatingBubbleService.setEditableFocus(show)
    }

    private fun findFocusedEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) {
            if (isEditable(focused)) return focused
            focused.recycle()
        }
        return findEditableRecursive(root)
    }

    private fun findEditableRecursive(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isFocused && isEditable(node)) {
            return AccessibilityNodeInfo.obtain(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findEditableRecursive(child)
            child.recycle()
            if (found != null) return found
        }
        return null
    }

    private fun isEditable(node: AccessibilityNodeInfo): Boolean {
        return node.isEditable ||
            node.className?.toString()?.contains("EditText", ignoreCase = true) == true ||
            node.className?.toString()?.contains("TextField", ignoreCase = true) == true
    }

    private fun isSensitive(packageName: String, inputType: Int): Boolean {
        val lower = packageName.lowercase()
        if (SENSITIVE_PACKAGES.any { lower.contains(it) }) return true
        val variation = inputType and 0x00000ff0
        return variation == 0x00000010 ||
            variation == 0x00000080 ||
            variation == 0x000000e0 ||
            variation == 0x00000020 ||
            (inputType and 0x00000003) == 0x00000003
    }

    /**
     * Many chat apps expose placeholder/hint ("Signal message", "Message") via
     * AccessibilityNodeInfo.text while the field is visually empty. Treat that as empty.
     */
    private fun realEditableText(node: AccessibilityNodeInfo): String {
        val raw = node.text?.toString().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString().orEmpty()
        } else {
            ""
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) {
            return ""
        }
        if (raw.isBlank()) return ""
        if (hint.isNotBlank() && raw.trim() == hint.trim()) return ""

        // Some apps report hint as text even when isShowingHintText is false.
        val lowered = raw.trim().lowercase()
        if (KNOWN_PLACEHOLDERS.any { lowered == it || lowered == "$it…" || lowered == "$it..." }) {
            return ""
        }
        return raw
    }

    private fun tryInsert(node: AccessibilityNodeInfo, text: String): Boolean {
        val existing = realEditableText(node)
        val merged = if (existing.isEmpty()) {
            text
        } else {
            val start = node.textSelectionStart.takeIf { it >= 0 } ?: existing.length
            val end = node.textSelectionEnd.takeIf { it >= 0 } ?: existing.length
            // Selection indexes from the node may still include hint length; clamp to real text.
            val safeStart = start.coerceIn(0, existing.length)
            val safeEnd = end.coerceIn(0, existing.length).coerceAtLeast(safeStart)
            existing.substring(0, safeStart) + text + existing.substring(safeEnd)
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, merged)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true
        }

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val previous = clipboard.primaryClip
        clipboard.setPrimaryClip(ClipData.newPlainText("WhisprHome", text))
        val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        if (previous != null) {
            clipboard.setPrimaryClip(previous)
        }
        return pasted
    }

    companion object {
        @Volatile
        var instance: FocusAccessibilityService? = null
            private set

        private val SENSITIVE_PACKAGES = listOf(
            "com.android.systemui",
            "banking",
            "paypal",
            "venmo",
            "chase",
            "wellsfargo",
            "bankofamerica",
            "capitalone",
        )

        private val KNOWN_PLACEHOLDERS = listOf(
            "message",
            "signal message",
            "type a message",
            "send a message",
            "write a message",
            "say something",
            "text message",
        )

        fun isEnabled(context: Context): Boolean {
            val expected = "${context.packageName}/${FocusAccessibilityService::class.java.canonicalName}"
            val enabled = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}
