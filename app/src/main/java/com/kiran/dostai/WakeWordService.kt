package com.kiran.dostai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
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
        const val NOTIF_ID = 1029
        const val ACTION_STOP = "com.kiran.dostai.STOP_WAKE"
        const val ACTION_PAUSE_FOR_ASSIST = "com.kiran.dostai.PAUSE_FOR_ASSIST"
        const val ACTION_RESUME_AFTER_ASSIST = "com.kiran.dostai.RESUME_AFTER_ASSIST"

        @Volatile
        var isAssistActive: Boolean = false

        @Volatile
        var instance: WakeWordService? = null

        private val WAKE_RE = Regex(
            "(?:^|\\b)(?:(?:hey|hi|ok|okay|hello|yo)\\s+)?(?:dost|dosth|dust|dose|toast)\\b[\\s,.:!?-]*(.*)$",
            RegexOption.IGNORE_CASE
        )

        fun pauseForAssist() {
            isAssistActive = true
            instance?.stopListeningCleanly()
        }

        fun resumeAfterAssist() {
            isAssistActive = false
            instance?.scheduleRestart(700L)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var running = false
    @Volatile private var fleetThread: Thread? = null
    private var lastWakeAt = 0L
    private var mutedNotifByUs = false
    private var mutedSysByUs = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs(this).wakeEnabled = false
            running = false
            stopListeningCleanly()
            destroyRecognizer()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        if (!running) {
            running = true
            mainHandler.post { startSpeechLoop() }
            startFleetSseListener()
        }
        return START_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Dost.ai Voice & Fleet", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openPi = PendingIntent.getActivity(
            this, 0, Intent(this, AssistActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Dost.ai is ready")
            .setContentText("Say \"Hey Dost\" anytime or tap to open popup")
            .setSmallIcon(R.drawable.ic_dost_launcher)
            .setContentIntent(openPi)
            .addAction(0, "Stop", stopPi)
            .setOngoing(true)
            .build()
    }

    private fun muteSpeechBeepsTemporarily() {
        try {
            val am = getSystemService(AudioManager::class.java) ?: return
            if (!am.isStreamMute(AudioManager.STREAM_NOTIFICATION)) {
                am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
                mutedNotifByUs = true
            }
            if (!am.isStreamMute(AudioManager.STREAM_SYSTEM)) {
                am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
                mutedSysByUs = true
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
        } catch (_: Exception) {
            mutedNotifByUs = false
            mutedSysByUs = false
        }
    }

    private fun playWakeChime() {
        restoreSpeechBeeps()
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 140)
            mainHandler.postDelayed({ tg.release() }, 220)
        } catch (_: Exception) {}
    }

    private fun stopListeningCleanly() {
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
        if (!running || isAssistActive) return
        mainHandler.removeCallbacksAndMessages("restart_tok")
        mainHandler.postAtTime({
            if (running && !isAssistActive) startSpeechLoop()
        }, "restart_tok", SystemClock.uptimeMillis() + delayMs)
    }

    private fun ensureRecognizer(): SpeechRecognizer {
        val existing = recognizer
        if (existing != null) return existing
        val sr = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    mainHandler.postDelayed({ restoreSpeechBeeps() }, 350L)
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    restoreSpeechBeeps()
                    if (isAssistActive) return
                    val backoff = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                        SpeechRecognizer.ERROR_AUDIO -> {
                            destroyRecognizer()
                            2600L
                        }
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 1400L
                        else -> 2200L
                    }
                    scheduleRestart(backoff)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (isAssistActive) return
                    val txt = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim() ?: return
                    val m = WAKE_RE.find(txt)
                    if (m != null && m.groupValues[1].trim().isEmpty()) {
                        triggerPopup("")
                    }
                }

                override fun onResults(results: Bundle?) {
                    restoreSpeechBeeps()
                    if (isAssistActive) return
                    val txt = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                    val m = WAKE_RE.find(txt)
                    if (m != null) {
                        triggerPopup(m.groupValues[1].trim())
                    } else {
                        scheduleRestart(1200L)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
        recognizer = sr
        return sr
    }

    private fun startSpeechLoop() {
        if (!running || isAssistActive) return
        try {
            val sr = ensureRecognizer()
            muteSpeechBeepsTemporarily()
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 12000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 12000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 8000L)
            }
            sr.startListening(i)
        } catch (_: Exception) {
            restoreSpeechBeeps()
            destroyRecognizer()
            scheduleRestart(2500L)
        }
    }

    private fun triggerPopup(trailingCmd: String) {
        val now = System.currentTimeMillis()
        if (now - lastWakeAt < 2500L && trailingCmd.isEmpty()) return
        lastWakeAt = now
        isAssistActive = true
        stopListeningCleanly()
        playWakeChime()
        val intent = Intent(this, AssistActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (trailingCmd.isNotEmpty()) putExtra("spoken_cmd", trailingCmd)
        }
        startActivity(intent)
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
        running = false
        mainHandler.removeCallbacksAndMessages(null)
        restoreSpeechBeeps()
        recognizer?.destroy()
        super.onDestroy()
    }
}
