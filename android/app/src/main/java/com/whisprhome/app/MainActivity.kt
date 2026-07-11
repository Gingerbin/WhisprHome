package com.whisprhome.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.whisprhome.app.accessibility.FocusAccessibilityService
import com.whisprhome.app.data.BubbleSize
import com.whisprhome.app.data.HistoryRetention
import com.whisprhome.app.data.Prefs
import com.whisprhome.app.data.SetupBlob
import com.whisprhome.app.data.TranscriptHistoryStore
import com.whisprhome.app.databinding.ActivityMainBinding
import com.whisprhome.app.network.SpokenlyClient
import com.whisprhome.app.overlay.FloatingBubbleService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var historyStore: TranscriptHistoryStore
    private lateinit var client: SpokenlyClient
    private var suppressRetentionCallback = false
    private var suppressBubbleSizeCallback = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        Toast.makeText(
            this,
            if (granted) "Microphone allowed" else "Microphone permission denied",
            Toast.LENGTH_SHORT,
        ).show()
        refreshUi()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshUi() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = Prefs(this)
        historyStore = TranscriptHistoryStore(this)
        client = SpokenlyClient(prefs)

        binding.serverUrlInput.setText(prefs.serverUrl)
        binding.apiKeyInput.setText(prefs.apiKey)
        setupHistoryRetentionSpinner()
        setupBubbleSizeSpinner()

        binding.pasteSetupButton.setOnClickListener { pasteSetupFromClipboard() }
        binding.saveButton.setOnClickListener { saveConfig() }
        binding.checkServerButton.setOnClickListener { checkServer() }
        binding.overlayButton.setOnClickListener { openOverlaySettings() }
        binding.accessibilityButton.setOnClickListener { openAccessibilitySettings() }
        binding.micButton.setOnClickListener { requestMic() }
        binding.notificationsButton.setOnClickListener { requestNotifications() }
        binding.toggleBubbleButton.setOnClickListener { toggleBubble() }
        binding.clearHistoryButton.setOnClickListener {
            historyStore.clear()
            refreshHistory()
            Toast.makeText(this, "History cleared", Toast.LENGTH_SHORT).show()
        }

        applySetupIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applySetupIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun applySetupIntent(intent: Intent?) {
        val data = intent?.data?.toString()
        if (data.isNullOrBlank()) return
        val setup = SetupBlob.parse(data) ?: return
        applyPhoneSetup(setup.serverUrl, setup.apiKey, fromDeepLink = true)
    }

    private fun pasteSetupFromClipboard() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val raw = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        val setup = SetupBlob.parse(raw)
        if (setup == null) {
            Toast.makeText(
                this,
                "Clipboard is not a WhisprHome setup. On the PC click Copy phone setup first.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        applyPhoneSetup(setup.serverUrl, setup.apiKey, fromDeepLink = false)
    }

    private fun applyPhoneSetup(url: String, key: String, fromDeepLink: Boolean) {
        if (url.isNotBlank()) {
            prefs.serverUrl = url
            binding.serverUrlInput.setText(prefs.serverUrl)
        }
        if (key.isNotBlank()) {
            prefs.apiKey = key
            binding.apiKeyInput.setText(prefs.apiKey)
        }
        Toast.makeText(
            this,
            if (fromDeepLink) "Setup applied from link" else "Setup pasted — URL and API key saved",
            Toast.LENGTH_SHORT,
        ).show()
        refreshUi()
    }

    private fun setupHistoryRetentionSpinner() {
        val options = HistoryRetention.entries
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            options.map { it.label },
        )
        binding.historyRetentionSpinner.adapter = adapter
        suppressRetentionCallback = true
        binding.historyRetentionSpinner.setSelection(
            options.indexOf(prefs.historyRetention).coerceAtLeast(0),
            false,
        )
        suppressRetentionCallback = false
        binding.historyRetentionSpinner.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long,
                ) {
                    if (suppressRetentionCallback) return
                    prefs.historyRetention = options[position]
                    refreshHistory()
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
    }

    private fun setupBubbleSizeSpinner() {
        val options = BubbleSize.entries
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            options.map { it.label },
        )
        binding.bubbleSizeSpinner.adapter = adapter
        suppressBubbleSizeCallback = true
        binding.bubbleSizeSpinner.setSelection(
            options.indexOf(prefs.bubbleSize).coerceAtLeast(0),
            false,
        )
        suppressBubbleSizeCallback = false
        binding.bubbleSizeSpinner.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long,
                ) {
                    if (suppressBubbleSizeCallback) return
                    prefs.bubbleSize = options[position]
                    FloatingBubbleService.refreshBubbleSize(this@MainActivity)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
    }

    private fun saveConfig() {
        prefs.serverUrl = binding.serverUrlInput.text?.toString().orEmpty()
        prefs.apiKey = binding.apiKeyInput.text?.toString().orEmpty()
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        refreshUi()
    }

    private fun checkServer() {
        saveConfig()
        binding.serverStatusText.text = "Checking…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { client.healthCheck() }
            binding.serverStatusText.text = result.message
        }
    }

    private fun toggleBubble() {
        if (!canStartBubble()) {
            Toast.makeText(this, "Finish permissions first", Toast.LENGTH_SHORT).show()
            refreshUi()
            return
        }
        if (FloatingBubbleService.isRunning(this) || prefs.bubbleRunning) {
            FloatingBubbleService.stop(this)
            prefs.bubbleRunning = false
        } else {
            FloatingBubbleService.start(this)
            prefs.bubbleRunning = true
        }
        refreshUi()
    }

    private fun canStartBubble(): Boolean {
        return Settings.canDrawOverlays(this) &&
            FocusAccessibilityService.isEnabled(this) &&
            hasMicPermission() &&
            prefs.serverUrl.isNotBlank()
    }

    private fun refreshUi() {
        val overlayOk = Settings.canDrawOverlays(this)
        val a11yOk = FocusAccessibilityService.isEnabled(this)
        val micOk = hasMicPermission()
        val notifOk = hasNotificationPermission()
        val urlOk = prefs.serverUrl.isNotBlank()
        val running = FloatingBubbleService.isRunning(this) || prefs.bubbleRunning

        binding.overlayButton.text = if (overlayOk) "Overlay ✓" else getString(R.string.grant_overlay)
        binding.accessibilityButton.text =
            if (a11yOk) "Accessibility ✓" else getString(R.string.grant_accessibility)
        binding.micButton.text = if (micOk) "Microphone ✓" else getString(R.string.grant_mic)
        binding.notificationsButton.text =
            if (notifOk) "Notifications ✓" else getString(R.string.grant_notifications)

        binding.toggleBubbleButton.text =
            if (running) getString(R.string.stop_bubble) else getString(R.string.start_bubble)

        binding.readyStatusText.text = when {
            !urlOk -> "Paste setup from the PC Bridge (or enter the http://100.x.y.z URL + API key)."
            !overlayOk || !a11yOk || !micOk -> "Grant the permissions above, then start the floating mic."
            !running -> "Permissions look good. Start the floating mic."
            else -> getString(R.string.status_ready)
        }

        refreshHistory()
    }

    private fun refreshHistory() {
        binding.lastTranscriptText.text = historyStore.formatForDisplay()
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        startActivity(intent)
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun requestMic() {
        if (hasMicPermission()) {
            Toast.makeText(this, "Microphone already allowed", Toast.LENGTH_SHORT).show()
            return
        }
        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, "Not required on this Android version", Toast.LENGTH_SHORT).show()
            return
        }
        if (hasNotificationPermission()) {
            Toast.makeText(this, "Notifications already allowed", Toast.LENGTH_SHORT).show()
            return
        }
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
}
