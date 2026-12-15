package com.kiran.dostai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.concurrent.thread

class AssistActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var tvHeader: TextView
    private lateinit var etCommand: EditText
    private lateinit var tvReply: TextView
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
        setContentView(R.layout.activity_assist)

        prefs = Prefs(this)
        tvHeader = findViewById(R.id.tvAssistHeader)
        etCommand = findViewById(R.id.etAssistCommand)
        tvReply = findViewById(R.id.tvAssistReply)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("en", "IN")
            }
        }

        findViewById<FrameLayout>(R.id.assistBackdrop).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnAssistClose).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnAssistMic).setOnClickListener { startVoiceCapture() }
        findViewById<Button>(R.id.btnAssistRun).setOnClickListener {
            runCommand(etCommand.text.toString())
        }
        etCommand.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                runCommand(etCommand.text.toString())
                true
            } else false
        }

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(inIntent: Intent?) {
        val spoken = inIntent?.getStringExtra("spoken_cmd")?.trim().orEmpty()
        if (spoken.isNotEmpty()) {
            etCommand.setText(spoken)
            runCommand(spoken)
        } else {
            startVoiceCapture()
        }
    }

    private fun startVoiceCapture() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            tvHeader.text = "⚠️ GRANT MIC PERMISSION IN DOST.AI APP"
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    tvHeader.text = "⚡ HEY DOST — LISTENING..."
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    tvHeader.text = "⚙️ PROCESSING..."
                }
                override fun onError(error: Int) {
                    tvHeader.text = "⚡ TAP LISTEN OR TYPE COMMAND"
                }
                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val text = matches?.firstOrNull()?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        etCommand.setText(text)
                        runCommand(text)
                    } else {
                        tvHeader.text = "⚡ DIDN'T CATCH THAT — TRY AGAIN"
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
        }
        speechRecognizer?.startListening(recIntent)
    }

    private fun runCommand(rawCmd: String) {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return
        tvHeader.text = "⚙️ EXECUTING..."
        tvReply.text = "Working on: $cmd"

        thread(start = true) {
            val route = AppCommandRouter.executeCommandSync(applicationContext, cmd, prefs)
            if (route.handled) {
                mainHandler.post {
                    tvHeader.text = "✅ DONE"
                    tvReply.text = route.message
                    if (route.launchedLocally) {
                        mainHandler.postDelayed({ finish() }, 900)
                    }
                }
                return@thread
            }

            val aiReply = FleetAndAiClient.askAi(cmd, prefs)
            mainHandler.post {
                tvHeader.text = "💬 DOST.AI RESPONSE"
                tvReply.text = aiReply
                tts?.speak(aiReply.take(280), TextToSpeech.QUEUE_FLUSH, null, "dost_reply")
            }
        }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
