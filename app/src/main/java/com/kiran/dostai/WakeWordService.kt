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
        private val WAKE_RE = Regex("\\b(?:hey|hi|ok|okay|hello|yo)\\s+(?:dost|dosth|dust|dose|toast)\\b[\\s,.:!?-]*(.*)$", RegexOption.IGNORE_CASE)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var running = false
    @Volatile private var fleetThread: Thread? = null
    private var lastWakeAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs(this).wakeEnabled = false
            running = false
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
            .setContentTitle("Dost.ai is listening")
            .setContentText("Say \"Hey Dost\" anytime or tap to speak")
            .setSmallIcon(R.drawable.ic_dost_launcher)
            .setContentIntent(openPi)
            .addAction(0, "Stop", stopPi)
            .setOngoing(true)
            .build()
    }

    private fun playChime() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 160)
            mainHandler.postDelayed({ tg.release() }, 250)
        } catch (_: Exception) {}
    }

    private fun scheduleRestart(delayMs: Long = 450) {
        if (!running) return
        mainHandler.removeCallbacksAndMessages("restart_tok")
        mainHandler.postAtTime({
            if (running) startSpeechLoop()
        }, "restart_tok", android.os.SystemClock.uptimeMillis() + delayMs)
    }

    private fun startSpeechLoop() {
        if (!running) return
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) { scheduleRestart(700) }
                    override fun onPartialResults(partialResults: Bundle?) {
                        val txt = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim() ?: return
                        val m = WAKE_RE.find(txt)
                        if (m != null && m.groupValues[1].trim().isEmpty()) {
                            triggerPopup("")
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val txt = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        val m = WAKE_RE.find(txt)
                        if (m != null) {
                            triggerPopup(m.groupValues[1].trim())
                            scheduleRestart(1800)
                        } else {
                            scheduleRestart(300)
                        }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            recognizer?.startListening(i)
        } catch (_: Exception) {
            scheduleRestart(1500)
        }
    }

    private fun triggerPopup(trailingCmd: String) {
        val now = System.currentTimeMillis()
        if (now - lastWakeAt < 2000 && trailingCmd.isEmpty()) return
        lastWakeAt = now
        playChime()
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
        running = false
        mainHandler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        super.onDestroy()
    }
}
