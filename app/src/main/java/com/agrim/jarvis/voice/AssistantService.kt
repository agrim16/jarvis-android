package com.agrim.jarvis.voice

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.graphics.PixelFormat
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.agrim.jarvis.MainActivity
import androidx.core.app.NotificationCompat
import java.util.Locale

class AssistantService : Service(), RecognitionListener {
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var waitingForCommand = false
    private var wakeOverlay: View? = null
    private val handler by lazy { Handler(mainLooper) }
    private val conversationTimeout = Runnable {
        waitingForCommand = false
        updateNotification("Command received — waiting for Hey Jarvis")
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        getSharedPreferences("jarvis_state", MODE_PRIVATE).edit().putBoolean("voice_active", true).apply()
        startForeground(NOTIFICATION_ID, buildNotification("Waiting for Hey Jarvis"))
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            updateNotification("Speech recognition unavailable")
            return
        }
        recognizer = if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        } else {
            SpeechRecognizer.createSpeechRecognizer(this)
        }.also { it.setRecognitionListener(this) }
        listenAgain()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            recognizer?.cancel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun listenAgain() {
        if (listening || recognizer == null) return
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 30_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_200L)
        }
        try {
            listening = true
            recognizer?.startListening(request)
        } catch (_: Exception) {
            listening = false
            handler.postDelayed({ listenAgain() }, 900)
        }
    }

    override fun onReadyForSpeech(params: Bundle?) {
        updateNotification(if (waitingForCommand) "JARVIS active — speak now" else "Listening for Hey Jarvis")
    }
    override fun onEvent(eventType: Int, params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() { listening = false }

    override fun onPartialResults(partialResults: Bundle?) {
        val heard = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        if (!waitingForCommand && wakeDetected(heard)) {
            waitingForCommand = true
            bringUpAssistant(heard)
            updateNotification("Wake phrase detected — say your command")
        }
        if (waitingForCommand && heard.isNotBlank()) {
            sendBroadcast(Intent(ACTION_PARTIAL).setPackage(packageName).putExtra(EXTRA_COMMAND, heard))
        }
    }

    override fun onResults(results: Bundle?) {
        listening = false
        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()
        if (heard.isNotBlank()) {
            if (wakeDetected(heard)) {
                val remainder = heard.replace(Regex("(?i).*?\\b(?:hey\\s+)?jarvis\\b[,. ]*"), "").trim()
                bringUpAssistant(heard)
                if (remainder.isNotBlank()) {
                    sendCommand(remainder)
                    waitingForCommand = true
                    handler.removeCallbacks(conversationTimeout)
                    handler.postDelayed(conversationTimeout, 15_000)
                    updateNotification("Ready for a follow-up command")
                } else {
                    waitingForCommand = true
                    updateNotification("JARVIS active — say your command")
                }
            } else if (waitingForCommand) {
                sendCommand(heard)
                handler.removeCallbacks(conversationTimeout)
                handler.postDelayed(conversationTimeout, 15_000)
                updateNotification("Ready for a follow-up command")
            }
        }
        handler.postDelayed({ listenAgain() }, 550)
    }

    override fun onError(error: Int) {
        listening = false
        handler.postDelayed({ listenAgain() }, 850)
    }

    private fun wakeDetected(text: String) =
        Regex("\\b(hey\\s+)?jarvis\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)

    private fun bringUpAssistant(heard: String) {
        val launch = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_WAKE_TEXT, heard)
        }
        try { startActivity(launch) } catch (_: Exception) { }
        showWakeOverlay("Wake phrase detected. Tap to open JARVIS.")
        val tap = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS activated")
            .setContentText("Tap to open the assistant")
            .setContentIntent(tap).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH).build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(WAKE_ID, notification)
    }

    private fun sendCommand(command: String) {
        updateWakeOverlay("JARVIS heard: $command")
        getSharedPreferences("jarvis_state", MODE_PRIVATE).edit().putString("pending_command", command).apply()
        sendBroadcast(Intent(ACTION_COMMAND).setPackage(packageName).putExtra(EXTRA_COMMAND, command))
    }

    private fun showWakeOverlay(message: String) {
        if (Build.VERSION.SDK_INT < 26 || !Settings.canDrawOverlays(this)) return
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        removeWakeOverlay()
        val card = TextView(this).apply {
            text = "J.A.R.V.I.S  •  ACTIVE\\n$message\\nTap to open assistant"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.rgb(8, 27, 46))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.rgb(66, 217, 255))
            }
            elevation = dp(8).toFloat()
            setOnClickListener {
                removeWakeOverlay()
                val open = Intent(this@AssistantService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                try { startActivity(open) } catch (_: Exception) { }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(48)
        }
        try {
            manager.addView(card, params)
            wakeOverlay = card
            handler.postDelayed({ removeWakeOverlay() }, 20_000)
        } catch (_: Exception) {
            wakeOverlay = null
        }
    }

    private fun updateWakeOverlay(message: String) {
        (wakeOverlay as? TextView)?.text = "J.A.R.V.I.S  •  ACTIVE\\n$message\\nTap to open assistant"
    }

    private fun removeWakeOverlay() {
        val view = wakeOverlay ?: return
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view) } catch (_: Exception) { }
        wakeOverlay = null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildNotification(message: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS voice assistant").setContentText(message)
            .setOngoing(true)
            .addAction(0, "Stop", PendingIntent.getService(this, 1,
                Intent(this, AssistantService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .build()

    private fun updateNotification(message: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "JARVIS voice assistant", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.cancel()
        removeWakeOverlay()
        recognizer?.destroy()
        recognizer = null
        getSharedPreferences("jarvis_state", MODE_PRIVATE).edit().putBoolean("voice_active", false).apply()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.agrim.jarvis.STOP"
        const val ACTION_COMMAND = "com.agrim.jarvis.COMMAND"
        const val ACTION_PARTIAL = "com.agrim.jarvis.PARTIAL"
        const val EXTRA_COMMAND = "command"
        const val EXTRA_WAKE_TEXT = "wake_text"
        private const val CHANNEL_ID = "jarvis_voice"
        private const val NOTIFICATION_ID = 40
        private const val WAKE_ID = 41
    }
}
