package com.kiran.dostai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.text.method.ScrollingMovementMethod
import android.util.Base64
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

class AssistActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var tvHeader: TextView
    private lateinit var voiceOrbView: VoiceOrbView
    private lateinit var pbVoice: ProgressBar
    private lateinit var etCommand: EditText
    private lateinit var tvReply: TextView
    private lateinit var ivPreview: ImageView
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var busyRetried = false
    private var mutedMusic = false
    private var mutedNotif = false
    private val turnLog = mutableListOf<String>()
    private var pendingPhotoFile: File? = null
    private var pendingCameraPrompt: String = ""

    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingPhotoFile
        pendingPhotoFile = null
        if (success && file != null && file.exists()) {
            analyzeCapturedPhoto(file)
        } else {
            tvHeader.text = "⚡ CAMERA CANCELLED — TAP 📷 OR 🎙️"
            voiceOrbView.setStateMode("idle")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WakeWordService.pauseForAssist()
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
        setContentView(R.layout.activity_assist)

        prefs = Prefs(this)
        tvHeader = findViewById(R.id.tvAssistHeader)
        voiceOrbView = findViewById(R.id.voiceOrbView)
        pbVoice = findViewById(R.id.pbVoiceLevel)
        etCommand = findViewById(R.id.etAssistCommand)
        ivPreview = findViewById(R.id.ivAssistPreview)
        tvReply = findViewById<TextView>(R.id.tvAssistReply).apply {
            movementMethod = ScrollingMovementMethod()
        }

        // Smooth holographic card entrance
        findViewById<LinearLayout>(R.id.assistCardContainer)?.apply {
            alpha = 0f
            translationY = 70f
            animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("en", "IN")
            }
        }

        findViewById<FrameLayout>(R.id.assistBackdrop).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnAssistClose).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnAssistWebOs).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://kiran10299.github.io/dost-ai.html")))
            finish()
        }
        findViewById<Button>(R.id.btnAssistCamera).setOnClickListener {
            launchVisionCamera(etCommand.text.toString().trim())
        }
        findViewById<Button>(R.id.btnAssistMic).setOnClickListener {
            busyRetried = false
            WakeWordService.pauseForAssist()
            mainHandler.postDelayed({ startVoiceCapture() }, 200L)
        }
        findViewById<Button>(R.id.btnAssistRun).setOnClickListener {
            runCommand(etCommand.text.toString())
        }
        etCommand.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                runCommand(etCommand.text.toString())
                true
            } else false
        }

        val chipBtns = listOf(
            findViewById<Button>(R.id.chipNetflix),
            findViewById<Button>(R.id.chipYoutube),
            findViewById<Button>(R.id.chipWeather),
            findViewById<Button>(R.id.chipTimer),
            findViewById<Button>(R.id.chipTorch)
        )
        val rankedChips = SelfLearningMemory.getTopQuickChips(this)
        chipBtns.forEachIndexed { idx, btn ->
            val pair = rankedChips.getOrNull(idx)
            if (pair != null) {
                btn.text = pair.first
                btn.setOnClickListener { runCommand(pair.second) }
            }
        }

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        WakeWordService.pauseForAssist()
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(inIntent: Intent?) {
        busyRetried = false
        val spoken = inIntent?.getStringExtra("spoken_cmd")?.trim().orEmpty()
        val launchCam = inIntent?.getBooleanExtra("launch_camera", false) == true
        if (launchCam) {
            launchVisionCamera(spoken)
        } else if (spoken.isNotEmpty()) {
            etCommand.setText(spoken)
            runCommand(spoken)
        } else {
            tvHeader.text = "⚡ PREPARING VOICE ORB..."
            voiceOrbView.setStateMode("listening")
            mainHandler.postDelayed({ startVoiceCapture() }, 240L)
        }
    }

    private fun launchVisionCamera(promptHint: String = "") {
        pendingCameraPrompt = promptHint
        try {
            val dir = File(cacheDir, "vision").apply { mkdirs() }
            val file = File(dir, "snap_${System.currentTimeMillis()}.jpg")
            pendingPhotoFile = file
            val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            tvHeader.text = "📷 OPENING VISION CAMERA..."
            takePictureLauncher.launch(uri)
        } catch (e: Exception) {
            tvHeader.text = "⚠️ CAMERA ERROR"
            tvReply.text = "Could not open camera: ${e.message}"
        }
    }

    private fun analyzeCapturedPhoto(file: File) {
        val question = pendingCameraPrompt.ifBlank { etCommand.text.toString().trim() }
            .ifBlank { "Inspect what is in this photo and explain it clearly." }
        pendingCameraPrompt = ""
        tvHeader.text = "👁️ ANALYZING PHOTO..."
        voiceOrbView.setStateMode("thinking")
        tvReply.text = "You: [📷 Photo] $question\n⏳ Sending to Dost.ai Vision..."

        thread(start = true) {
            try {
                val rawBmp = BitmapFactory.decodeFile(file.absolutePath)
                if (rawBmp == null) throw IllegalStateException("Could not decode photo")
                val maxDim = 1024f
                val scale = minOf(1f, maxDim / maxOf(rawBmp.width, rawBmp.height))
                val tw = maxOf(1, (rawBmp.width * scale).toInt())
                val th = maxOf(1, (rawBmp.height * scale).toInt())
                val scaled = if (scale < 0.99f) Bitmap.createScaledBitmap(rawBmp, tw, th, true) else rawBmp
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                val dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

                mainHandler.post {
                    ivPreview.setImageBitmap(scaled)
                    ivPreview.visibility = View.VISIBLE
                }

                val ans = FleetAndAiClient.askVisionAssistant(applicationContext, question, dataUrl, prefs)
                // Save compact thumbnail + diagnosis to Vision Log & sync to Cloudflare KV
                runCatching {
                    val tScale = minOf(1f, 220f / maxOf(scaled.width, scaled.height))
                    val tw2 = maxOf(1, (scaled.width * tScale).toInt())
                    val th2 = maxOf(1, (scaled.height * tScale).toInt())
                    val thumb = Bitmap.createScaledBitmap(scaled, tw2, th2, true)
                    val tb = ByteArrayOutputStream()
                    thumb.compress(Bitmap.CompressFormat.JPEG, 62, tb)
                    val thumbUrl = "data:image/jpeg;base64," + Base64.encodeToString(tb.toByteArray(), Base64.NO_WRAP)
                    SelfLearningMemory.saveVisionLog(applicationContext, file.name, question, ans, thumbUrl)
                    FleetAndAiClient.syncMemoryVaultAsync(applicationContext, prefs)
                }
                mainHandler.post {
                    tvHeader.text = "👁️ DOST.AI VISION"
                    voiceOrbView.setStateMode("done")
                    pushTurnAndDisplay("[📷 Photo] $question", ans)
                    tts?.speak(ans.take(320), TextToSpeech.QUEUE_FLUSH, null, "dost_vision")
                }
            } catch (e: Exception) {
                mainHandler.post {
                    tvHeader.text = "⚠️ VISION FAILED"
                    voiceOrbView.setStateMode("idle")
                    tvReply.text = "Could not process photo: ${e.message}"
                }
            }
        }
    }

    private fun muteChimeBriefly() {
        try {
            val am = getSystemService(AudioManager::class.java) ?: return
            if (am.mode != AudioManager.MODE_NORMAL) return
            if (!am.isStreamMute(AudioManager.STREAM_NOTIFICATION)) {
                am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
                mutedNotif = true
            }
            if (!am.isMusicActive && !am.isStreamMute(AudioManager.STREAM_MUSIC)) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                mutedMusic = true
            }
        } catch (_: Exception) {}
    }

    private fun restoreChime() {
        try {
            val am = getSystemService(AudioManager::class.java) ?: return
            if (mutedNotif) {
                am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
                mutedNotif = false
            }
            if (mutedMusic) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                mutedMusic = false
            }
        } catch (_: Exception) {
            mutedNotif = false
            mutedMusic = false
        }
    }

    private fun startVoiceCapture() {
        if (isFinishing || isDestroyed) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            tvHeader.text = "⚠️ GRANT MIC PERMISSION IN DOST.AI APP"
            voiceOrbView.setStateMode("idle")
            return
        }
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        muteChimeBriefly()
        voiceOrbView.setStateMode("listening")
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    mainHandler.postDelayed({ restoreChime() }, 350L)
                    tvHeader.text = "⚡ HEY DOST — SPEAK NOW"
                    voiceOrbView.setStateMode("listening")
                    pbVoice.progress = 15
                    try {
                        getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(25L, VibrationEffect.DEFAULT_AMPLITUDE))
                    } catch (_: Exception) {}
                }

                override fun onBeginningOfSpeech() {
                    tvHeader.text = "🎙️ LISTENING..."
                    voiceOrbView.setStateMode("listening")
                }

                override fun onRmsChanged(rmsdB: Float) {
                    val lvl = ((rmsdB + 2f) * 8f).toInt().coerceIn(5, 100)
                    pbVoice.progress = lvl
                    voiceOrbView.setRmsLevel(lvl / 100f)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    pbVoice.progress = 0
                    tvHeader.text = "⚙️ THINKING..."
                    voiceOrbView.setStateMode("thinking")
                }

                override fun onError(error: Int) {
                    restoreChime()
                    pbVoice.progress = 0
                    voiceOrbView.setStateMode("idle")
                    if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && !busyRetried) {
                        busyRetried = true
                        WakeWordService.pauseForAssist()
                        mainHandler.postDelayed({ startVoiceCapture() }, 400L)
                        return
                    }
                    tvHeader.text = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "⚡ DIDN'T CATCH THAT — TAP 🎙️"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "⚡ NO SPEECH HEARD — TAP 🎙️"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "⚠️ NETWORK NEEDED FOR SPEECH"
                        else -> "⚡ TAP 🎙️ OR TYPE BELOW"
                    }
                }

                override fun onResults(results: Bundle?) {
                    restoreChime()
                    pbVoice.progress = 0
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = matches?.firstOrNull()?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        etCommand.setText(text)
                        runCommand(text)
                    } else {
                        voiceOrbView.setStateMode("idle")
                        tvHeader.text = "⚡ TAP 🎙️ OR TYPE BELOW"
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!p.isNullOrBlank()) etCommand.setText(p)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

        val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
        }
        try {
            speechRecognizer?.startListening(recIntent)
        } catch (_: Exception) {
            restoreChime()
            voiceOrbView.setStateMode("idle")
            tvHeader.text = "⚡ TAP 🎙️ OR TYPE BELOW"
        }
    }

    private fun pushTurnAndDisplay(userCmd: String, reply: String) {
        turnLog.add("You: $userCmd\nDost: $reply")
        while (turnLog.size > 3) turnLog.removeAt(0)
        tvReply.text = turnLog.joinToString("\n\n")
        tvReply.scrollTo(0, 0)
    }

    private fun runCommand(rawCmd: String) {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return
        if (Regex("\\b(?:open|launch|use|check|scan|inspect|look).*\\bcamera\\b|\\bvision\\s+camera\\b|\\bscan\\s+this\\b|\\blook\\s+at\\s+this\\b", RegexOption.IGNORE_CASE).containsMatchIn(cmd)) {
            launchVisionCamera(cmd)
            return
        }
        tvHeader.text = "⚙️ EXECUTING..."
        voiceOrbView.setStateMode("thinking")
        tvReply.text = "You: $cmd\n⏳ Processing..."

        thread(start = true) {
            val route = AppCommandRouter.executeCommandSync(this@AssistActivity, cmd, prefs)
            if (route.handled) {
                mainHandler.post {
                    tvHeader.text = "✅ DONE"
                    voiceOrbView.setStateMode("done")
                    pushTurnAndDisplay(cmd, route.message)
                    if (route.speakReply) {
                        tts?.speak(route.message.take(300), TextToSpeech.QUEUE_FLUSH, null, "dost_tool")
                    }
                    if (route.launchedLocally) {
                        mainHandler.postDelayed({ finish() }, 1300L)
                    }
                }
                return@thread
            }

            val aiReply = FleetAndAiClient.askSmartAssistant(applicationContext, cmd, prefs)
            mainHandler.post {
                tvHeader.text = "💬 DOST.AI ASSISTANT"
                voiceOrbView.setStateMode("done")
                pushTurnAndDisplay(cmd, aiReply)
                tts?.speak(aiReply.take(320), TextToSpeech.QUEUE_FLUSH, null, "dost_reply")
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        restoreChime()
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        tts?.stop()
        tts?.shutdown()
        WakeWordService.resumeAfterAssist()
        super.onDestroy()
    }
}
