package com.whisprhome.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.whisprhome.app.MainActivity
import com.whisprhome.app.R
import com.whisprhome.app.accessibility.FocusAccessibilityService
import com.whisprhome.app.audio.AudioRecorder
import com.whisprhome.app.data.Prefs
import com.whisprhome.app.data.TranscriptHistoryStore
import com.whisprhome.app.network.SpokenlyClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class FloatingBubbleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var prefs: Prefs
    private lateinit var historyStore: TranscriptHistoryStore
    private lateinit var client: SpokenlyClient
    private lateinit var recorder: AudioRecorder
    private lateinit var windowManager: WindowManager

    private var bubbleView: View? = null
    private var bubbleIcon: ImageView? = null
    private var bubbleRing: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var state = BubbleState.HIDDEN
    private var editableFocused = false
    private var transcribeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        historyStore = TranscriptHistoryStore(this)
        client = SpokenlyClient(prefs)
        recorder = AudioRecorder(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        createBubble()
        applyVisibility()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_FOCUS_CHANGED -> {
                editableFocused = intent.getBooleanExtra(EXTRA_EDITABLE, false)
                applyVisibility()
            }
            ACTION_RESIZE_BUBBLE -> applyBubbleSizeFromPrefs()
        }
        prefs.bubbleRunning = true
        return START_STICKY
    }

    override fun onDestroy() {
        transcribeJob?.cancel()
        recorder.cancel()
        removeBubble()
        prefs.bubbleRunning = false
        if (instance === this) instance = null
        scope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val channelId = "whisprhome_bubble"
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "WhisprHome mic",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle(getString(R.string.bubble_notification_title))
            .setContentText(getString(R.string.bubble_notification_text))
            .setSmallIcon(R.drawable.ic_mic)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun bubbleSizeDp(): Int = prefs.bubbleSize.sizeDp

    private fun createBubble() {
        if (bubbleView != null) return
        val sizePx = dp(bubbleSizeDp())
        val view = LayoutInflater.from(this).inflate(R.layout.view_floating_bubble, null)
        view.layoutParams = ViewGroup.LayoutParams(sizePx, sizePx)
        bubbleView = view
        bubbleIcon = view.findViewById(R.id.bubbleIcon)
        bubbleRing = view.findViewById(R.id.bubbleRing)
        applyIconSize(sizePx)

        val metrics = resources.displayMetrics
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (prefs.bubbleX != Int.MIN_VALUE) {
                prefs.bubbleX.coerceIn(0, metrics.widthPixels - sizePx)
            } else {
                metrics.widthPixels - sizePx - dp(12)
            }
            y = if (prefs.bubbleY != Int.MIN_VALUE) {
                prefs.bubbleY.coerceIn(0, metrics.heightPixels - sizePx)
            } else {
                metrics.heightPixels / 2
            }
        }
        layoutParams = params
        setupTouch(view, params)
        windowManager.addView(view, params)
        view.visibility = View.GONE
        state = BubbleState.HIDDEN
    }

    private fun applyIconSize(bubbleSizePx: Int) {
        val icon = bubbleIcon ?: return
        val iconPx = (bubbleSizePx * 0.5f).toInt().coerceAtLeast(dp(16))
        val lp = icon.layoutParams
        lp.width = iconPx
        lp.height = iconPx
        icon.layoutParams = lp
    }

    /** Rebuild overlay size after the user changes Small/Medium/Large in settings. */
    fun applyBubbleSizeFromPrefs() {
        val view = bubbleView ?: return
        val params = layoutParams ?: return
        val sizePx = dp(bubbleSizeDp())
        params.width = sizePx
        params.height = sizePx
        val metrics = resources.displayMetrics
        params.x = params.x.coerceIn(0, metrics.widthPixels - sizePx)
        params.y = params.y.coerceIn(0, metrics.heightPixels - sizePx)
        view.layoutParams = ViewGroup.LayoutParams(sizePx, sizePx)
        applyIconSize(sizePx)
        runCatching { windowManager.updateViewLayout(view, params) }
        layoutParams = params
    }

    private fun setupTouch(view: View, params: WindowManager.LayoutParams) {
        var downX = 0
        var downY = 0
        var startX = 0
        var startY = 0
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX.toInt()
                    downY = event.rawY.toInt()
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX.toInt() - downX
                    val dy = event.rawY.toInt() - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                        moved = true
                        params.x = startX + dx
                        params.y = startY + dy
                        windowManager.updateViewLayout(view, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        snapToEdge(params)
                        prefs.bubbleX = params.x
                        prefs.bubbleY = params.y
                        windowManager.updateViewLayout(view, params)
                    } else {
                        onBubbleTapped()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun snapToEdge(params: WindowManager.LayoutParams) {
        val metrics = resources.displayMetrics
        val sizePx = params.width.takeIf { it > 0 } ?: dp(bubbleSizeDp())
        val mid = metrics.widthPixels / 2
        params.x = if (params.x + sizePx / 2 < mid) dp(8) else metrics.widthPixels - sizePx - dp(8)
        params.y = params.y.coerceIn(dp(24), metrics.heightPixels - sizePx - dp(96))
    }

    private fun onBubbleTapped() {
        when (state) {
            BubbleState.IDLE -> startRecording()
            BubbleState.RECORDING -> stopAndTranscribe()
            BubbleState.TRANSCRIBING -> Unit
            BubbleState.HIDDEN -> Unit
        }
    }

    private fun startRecording() {
        try {
            recorder.start()
            setState(BubbleState.RECORDING)
            vibrate(30)
        } catch (e: Exception) {
            Toast.makeText(this, "Mic error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopAndTranscribe() {
        val file = recorder.stop() ?: return
        setState(BubbleState.TRANSCRIBING)
        vibrate(20)
        transcribeJob?.cancel()
        transcribeJob = scope.launch {
            try {
                val text = withContext(Dispatchers.IO) { client.transcribe(file) }
                historyStore.add(text)
                val inserted = FocusAccessibilityService.instance?.insertText(text) == true
                if (!inserted) {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(
                        android.content.ClipData.newPlainText("WhisprHome", text),
                    )
                    Toast.makeText(
                        this@FloatingBubbleService,
                        "Copied transcript (could not insert)",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                setState(if (editableFocused) BubbleState.IDLE else BubbleState.HIDDEN)
            } catch (e: Exception) {
                Toast.makeText(
                    this@FloatingBubbleService,
                    e.message ?: "Transcription failed",
                    Toast.LENGTH_LONG,
                ).show()
                setState(if (editableFocused) BubbleState.IDLE else BubbleState.HIDDEN)
            } finally {
                file.delete()
            }
        }
    }

    private fun applyVisibility() {
        if (state == BubbleState.RECORDING || state == BubbleState.TRANSCRIBING) {
            showBubbleKeepingState()
            return
        }
        if (editableFocused) {
            setState(BubbleState.IDLE)
        } else {
            setState(BubbleState.HIDDEN)
        }
    }

    private fun showBubbleKeepingState() {
        bubbleView?.visibility = View.VISIBLE
    }

    private fun setState(next: BubbleState) {
        state = next
        val view = bubbleView ?: return
        val icon = bubbleIcon ?: return
        val ring = bubbleRing ?: return
        when (next) {
            BubbleState.HIDDEN -> {
                view.visibility = View.GONE
            }
            BubbleState.IDLE -> {
                view.visibility = View.VISIBLE
                icon.setImageResource(R.drawable.ic_mic)
                icon.setColorFilter(ContextCompat.getColor(this, R.color.accent))
                ring.background = ContextCompat.getDrawable(this, R.drawable.bg_bubble_ring)
                view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            BubbleState.RECORDING -> {
                view.visibility = View.VISIBLE
                icon.setImageResource(R.drawable.ic_check)
                icon.setColorFilter(ContextCompat.getColor(this, R.color.accent_recording))
                view.animate().scaleX(1.08f).scaleY(1.08f).setDuration(120).start()
            }
            BubbleState.TRANSCRIBING -> {
                view.visibility = View.VISIBLE
                icon.setImageResource(R.drawable.ic_mic)
                icon.setColorFilter(ContextCompat.getColor(this, R.color.text_secondary))
                view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(120).start()
            }
        }
    }

    private fun removeBubble() {
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        bubbleIcon = null
        bubbleRing = null
        layoutParams = null
    }

    private fun vibrate(ms: Long) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = getSystemService(VibratorManager::class.java)
            manager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(ms)
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private enum class BubbleState {
        HIDDEN,
        IDLE,
        RECORDING,
        TRANSCRIBING,
    }

    companion object {
        private const val NOTIFICATION_ID = 42
        const val ACTION_STOP = "com.whisprhome.app.STOP_BUBBLE"
        const val ACTION_FOCUS_CHANGED = "com.whisprhome.app.FOCUS_CHANGED"
        const val ACTION_RESIZE_BUBBLE = "com.whisprhome.app.RESIZE_BUBBLE"
        const val EXTRA_EDITABLE = "editable"

        @Volatile
        var instance: FloatingBubbleService? = null
            private set

        fun start(context: Context) {
            val intent = Intent(context, FloatingBubbleService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingBubbleService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
            context.stopService(Intent(context, FloatingBubbleService::class.java))
        }

        fun refreshBubbleSize(context: Context) {
            if (instance == null) return
            val intent = Intent(context, FloatingBubbleService::class.java).apply {
                action = ACTION_RESIZE_BUBBLE
            }
            context.startService(intent)
        }

        fun setEditableFocus(editable: Boolean) {
            val svc = instance
            if (svc != null) {
                svc.editableFocused = editable
                svc.applyVisibility()
            }
        }

        fun isRunning(context: Context): Boolean = Prefs(context).bubbleRunning && instance != null
    }
}
