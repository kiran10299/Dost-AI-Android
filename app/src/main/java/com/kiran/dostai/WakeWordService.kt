package com.kiran.dostai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class WakeWordService : Service() {

    companion object {
        const val CHANNEL_ID = "dost_wake_channel"
        const val POPUP_CHANNEL_ID = "dost_popup_channel"
        const val NOTIF_ID = 1029
        const val POPUP_NOTIF_ID = 1030
        const val ACTION_STOP = "com.kiran.dostai.STOP_WAKE"

        @Volatile
        var isAssistActive: Boolean = false

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var pausedForCallOrScreen: Boolean = false

        @Volatile
        var lastHeardText: String = ""

        @Volatile
        var instance: WakeWordService? = null

        private val PREFIXED_WAKE_RE = Regex(
            "(?:^|\\b)(?:hey|hi|ok|okay|hello|yo|a)\\s+(?:dost|dosth|dos|das|dust|dose|toast|ghost|those|host|post)[\\s,.:!?-]*(.*)$",
            RegexOption.IGNORE_CASE
        )
        private val DIRECT_WAKE_RE = Regex(
            "(?:^|\\b)(?:dost|dosth)[\\s,.:!?-]*(.*)$",
            RegexOption.IGNORE_CASE
        )

        fun pauseForAssist() {
            isAssistActive = true
            instance?.stopListeningCleanly()
        }

        fun resumeAfterAssist() {
            isAssistActive = false
            instance?.scheduleRestart(900L)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var running = false
    @Volatile private var fleetThread: Thread? = null
    private var lastWakeAt = 0L
    private var mutedNotifByUs = false
    private var mutedSysByUs = false
    private var mutedMusicByUs = false
    private var pendingTrailingTrigger: Runnable? = null

    private val powerStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!running) return
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    pausedForCallOrScreen = true
                    mainHandler.removeCallbacks(watchdogRunnable)
                    stopListeningCleanly()
                    destroyRecognizer()
                    updateNotifText("Power-Save Idle (Screen Off · 0% Mic)")
                }
                Intent.ACTION_SCREEN_ON -> {
                    mainHandler.removeCallbacks(watchdogRunnable)
                    mainHandler.post(watchdogRunnable)
                }
                Intent.ACTION_BATTERY_LOW -> {
                    if (shouldPauseBackgroundMic()) {
                        pausedForCallOrScreen = true
                        stopListeningCleanly()
                        destroyRecognizer()
                        updateNotifText("Paused (Low Battery Saver)")
                    }
                }
            }
        }
    }

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val shouldPause = shouldPauseBackgroundMic()
            if (shouldPause && !pausedForCallOrScreen) {
                pausedForCallOrScreen = true
                stopListeningCleanly()
                updateNotifText("Paused cleanly (in call / power save)")
            } else if (!shouldPause && pausedForCallOrScreen && !isAssistActive) {
                pausedForCallOrScreen = false
                updateNotifText("Listening silently for \"Hey Dost\"...")
                scheduleRestart(700L)
            }
            val pm = getSystemService(PowerManager::class.java)
            if (pm == null || pm.isInteractive) {
                mainHandler.postDelayed(this, 2800L)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannels()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_BATTERY_LOW)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(powerStateReceiver, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(powerStateReceiver, f)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs(this).wakeEnabled = false
            running = false
            isRunning = false
            mainHandler.removeCallbacks(watchdogRunnable)
            stopListeningCleanly()
            destroyRecognizer()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification("Silent Call-Safe Listener Active")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        if (!running) {
            running = true
            isRunning = true
            mainHandler.post(watchdogRunnable)
            if (!shouldPauseBackgroundMic()) {
                mainHandler.post { startSpeechLoop() }
            }
            startFleetSseListener()
        }
        return START_STICKY
    }

    private fun shouldPauseBackgroundMic(): Boolean {
        if (isAssistActive) return true
        val am = getSystemService(AudioManager::class.java)
        if (am != null && am.mode != AudioManager.MODE_NORMAL) return true
        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return true
        if (Prefs(this).lowBatteryGuard) {
            val bm = getSystemService(BatteryManager::class.java)
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
            val charging = bm?.isCharging ?: false
            if (pct in 1..15 && !charging) return true
        }
        return false
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Dost.ai Background Listener", NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(POPUP_CHANNEL_ID, "Dost.ai Wakeup Overlay", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null)
                }
            )
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openPi = PendingIntent.getActivity(
            this, 0, Intent(this, AssistActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Dost.ai Call-Safe Mode")
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_dost_launcher)
            .setContentIntent(openPi)
            .addAction(0, "Stop", stopPi)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(true)
            .build()
    }

    private fun updateNotifText(text: String) {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIF_ID, buildNotification(text))
        } catch (_: Exception) {}
    }

    private fun muteSpeechBeepsTemporarily() {
        try {
            val am = getSystemService(AudioManager::class.java) ?: return
            if (am.mode != AudioManager.MODE_NORMAL) return
            if (!am.isStreamMute(AudioManager.STREAM_NOTIFICATION)) {
                am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
                mutedNotifByUs = true
            }
            if (!am.isStreamMute(AudioManager.STREAM_SYSTEM)) {
                am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
                mutedSysByUs = true
            }
            // Google SpeechRecognizer plays its start beep on STREAM_MUSIC on Android 12-15
            if (!am.isMusicActive && !am.isStreamMute(AudioManager.STREAM_MUSIC)) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                mutedMusicByUs = true
            }
        } catch (_: Exception) {}
    }

    private fun restoreSpeechBeeps() {
        try {
            val am = getSystemService(AudioManager::class.java) ?: return
            if (mutedNotifByUs) {
                am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
                mutedNotifByUs = false
            }
            if (mutedSysByUs) {
                am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0)
                mutedSysByUs = false
            }
            if (mutedMusicByUs) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                mutedMusicByUs = false
            }
        } catch (_: Exception) {
            mutedNotifByUs = false
            mutedSysByUs = false
            mutedMusicByUs = false
        }
    }

    private fun vibrateSubtle() {
        try {
            val vib = getSystemService(Vibrator::class.java)
            vib?.vibrate(VibrationEffect.createOneShot(34L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    private fun stopListeningCleanly() {
        pendingTrailingTrigger?.let { mainHandler.removeCallbacks(it) }
        pendingTrailingTrigger = null
        mainHandler.removeCallbacksAndMessages("restart_tok")
        mainHandler.post {
            try {
                recognizer?.cancel()
            } catch (_: Exception) {}
            restoreSpeechBeeps()
        }
    }

    private fun destroyRecognizer() {
        mainHandler.post {
            try {
                recognizer?.destroy()
            } catch (_: Exception) {}
            recognizer = null
            restoreSpeechBeeps()
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!running || shouldPauseBackgroundMic()) return
        mainHandler.removeCallbacksAndMessages("restart_tok")
        mainHandler.postAtTime({
            if (running && !shouldPauseBackgroundMic()) startSpeechLoop()
        }, "restart_tok", SystemClock.uptimeMillis() + delayMs)
    }

    private fun matchWakeCandidate(candidates: ArrayList<String>?): String? {
        if (candidates.isNullOrEmpty()) return null
        val customWord = Prefs(this).customWakeWord.trim().lowercase()
        val customRx = if (customWord.length >= 3 && customWord != "dost") {
            Regex("(?:^|\\b)(?:(?:hey|hi|ok|okay|hello)\\s+)?${Regex.escape(customWord)}\\b[\\s,.:!?-]*(.*)$", RegexOption.IGNORE_CASE)
        } else null

        for (raw in candidates) {
            val s = raw.trim()
            if (s.isEmpty()) continue
            PREFIXED_WAKE_RE.find(s)?.let { return it.groupValues[1].trim() }
            DIRECT_WAKE_RE.find(s)?.let { return it.groupValues[1].trim() }
            customRx?.find(s)?.let { return it.groupValues[1].trim() }
        }
        return null
    }

    private fun ensureRecognizer(): SpeechRecognizer {
        val existing = recognizer
        if (existing != null) return existing
        val sr = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    mainHandler.postDelayed({ restoreSpeechBeeps() }, 450L)
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    muteSpeechBeepsTemporarily()
                    mainHandler.postDelayed({ restoreSpeechBeeps() }, 450L)
                }

                override fun onError(error: Int) {
                    restoreSpeechBeeps()
                    if (shouldPauseBackgroundMic()) return
                    val backoff = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                        SpeechRecognizer.ERROR_AUDIO -> {
                            destroyRecognizer()
                            2500L
                        }
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 1100L
                        else -> 1600L
                    }
                    scheduleRestart(backoff)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (shouldPauseBackgroundMic()) return
                    val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
                    val first = list.firstOrNull()?.trim().orEmpty()
                    if (first.isNotEmpty()) {
                        lastHeardText = first
                        updateNotifText("Heard: \"$first\"")
                    }
                    val trailing = matchWakeCandidate(list) ?: return
                    if (trailing.isEmpty()) {
                        pendingTrailingTrigger?.let { mainHandler.removeCallbacks(it) }
                        pendingTrailingTrigger = null
                        triggerPopup("")
                    } else {
                        pendingTrailingTrigger?.let { mainHandler.removeCallbacks(it) }
                        val r = Runnable {
                            if (!shouldPauseBackgroundMic()) triggerPopup(trailing)
                        }
                        pendingTrailingTrigger = r
                        mainHandler.postDelayed(r, 850L)
                    }
                }

                override fun onResults(results: Bundle?) {
                    restoreSpeechBeeps()
                    if (shouldPauseBackgroundMic()) return
                    pendingTrailingTrigger?.let { mainHandler.removeCallbacks(it) }
                    pendingTrailingTrigger = null
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val first = list?.firstOrNull()?.trim().orEmpty()
                    if (first.isNotEmpty()) {
                        lastHeardText = first
                        updateNotifText("Heard: \"$first\"")
                    }
                    val trailing = matchWakeCandidate(list)
                    if (trailing != null) {
                        triggerPopup(trailing)
                    } else {
                        scheduleRestart(800L)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        recognizer = sr
        return sr
    }

    private fun startSpeechLoop() {
        if (!running || shouldPauseBackgroundMic()) return
        try {
            val sr = ensureRecognizer()
            muteSpeechBeepsTemporarily()
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            }
            sr.startListening(i)
        } catch (_: Exception) {
            restoreSpeechBeeps()
            destroyRecognizer()
            scheduleRestart(2000L)
        }
    }

    private fun triggerPopup(trailingCmd: String) {
        val now = System.currentTimeMillis()
        if (now - lastWakeAt < 2000L && trailingCmd.isEmpty()) return
        lastWakeAt = now
        isAssistActive = true
        stopListeningCleanly()
        vibrateSubtle()

        val intent = Intent(this, AssistActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (trailingCmd.isNotEmpty()) putExtra("spoken_cmd", trailingCmd)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {}

        if (!Settings.canDrawOverlays(this)) {
            try {
                val fsPi = PendingIntent.getActivity(
                    this, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val popupNotif = NotificationCompat.Builder(this, POPUP_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_dost_launcher)
                    .setContentTitle("⚡ Hey Dost Ready")
                    .setContentText(if (trailingCmd.isNotEmpty()) trailingCmd else "Tap to speak your command")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setFullScreenIntent(fsPi, true)
                    .setSilent(true)
                    .setAutoCancel(true)
                    .setTimeoutAfter(4000L)
                    .build()
                getSystemService(NotificationManager::class.java)?.notify(POPUP_NOTIF_ID, popupNotif)
            } catch (_: Exception) {}
        }
    }

    private fun startFleetSseListener() {
        fleetThread = thread(start = true, isDaemon = true) {
            val seen = HashSet<String>()
            while (running) {
                val prefs = Prefs(applicationContext)
                if (prefs.passphrase.isBlank()) {
                    Thread.sleep(4000)
                    continue
                }
                val topic = FleetAndAiClient.deriveFleetTopic(prefs.email, prefs.passphrase)
                try {
                    val conn = (URL("https://ntfy.sh/$topic/sse").openConnection() as HttpURLConnection).apply {
                        readTimeout = 90000
                        connectTimeout = 10000
                        setRequestProperty("Accept", "text/event-stream")
                    }
                    BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                        var line: String? = null
                        while (running && reader.readLine().also { line = it } != null) {
                            val ln = line?.trim() ?: continue
                            if (!ln.startsWith("data:")) continue
                            val outer = JSONObject(ln.removePrefix("data:").trim())
                            if (outer.optString("event") != "message") continue
                            val id = outer.optString("id")
                            if (id.isNotEmpty() && !seen.add(id)) continue
                            val cmd = JSONObject(outer.optString("message", "{}"))
                            val type = cmd.optString("type")
                            if (type == "ping_fleet") {
                                FleetAndAiClient.publishFleetCommand(
                                    prefs.email, prefs.passphrase,
                                    JSONObject().put("type", "pong_fleet").put("name", Build.MODEL).put("role", "phone").put("os", "android")
                                )
                            } else if (type == "clipboard_reply") {
                                val clipTxt = cmd.optString("text", "")
                                if (clipTxt.isNotBlank()) {
                                    mainHandler.post {
                                        try {
                                            val cm = getSystemService(ClipboardManager::class.java)
                                            cm?.setPrimaryClip(ClipData.newPlainText("PC Clipboard", clipTxt))
                                            Toast.makeText(applicationContext, "Copied PC clipboard to phone!", Toast.LENGTH_SHORT).show()
                                        } catch (_: Exception) {}
                                    }
                                }
                            } else if (type in listOf("open_url", "open_app")) {
                                val tgt = cmd.optString("target", "all").lowercase()
                                if (tgt in listOf("", "all", "every", "phone", "mobile", "android", Build.MODEL.lowercase())) {
                                    val app = cmd.optString("app")
                                    val url = cmd.optString("url")
                                    val query = cmd.optString("query")
                                    val action = cmd.optString("action", "open")
                                    val browser = cmd.optString("browser", "auto")
                                    val preferApp = cmd.optBoolean("prefer_app", true)
                                    val finalUrl = if (app == "youtube" && action == "play" && query.isNotEmpty()) {
                                        FleetAndAiClient.resolveYoutubeWatchUrl(query, url)
                                    } else url
                                    mainHandler.post {
                                        AppCommandRouter.launchOnAndroid(applicationContext, app, finalUrl, browser, preferApp)
                                    }
                                }
                            }
                        }
                    }
                    conn.disconnect()
                } catch (_: Exception) {
                    Thread.sleep(3000)
                }
            }
        }
    }

    override fun onDestroy() {
        instance = null
        isAssistActive = false
        isRunning = false
        pausedForCallOrScreen = false
        running = false
        try { unregisterReceiver(powerStateReceiver) } catch (_: Exception) {}
        mainHandler.removeCallbacksAndMessages(null)
        restoreSpeechBeeps()
        recognizer?.destroy()
        super.onDestroy()
    }
}
