package com.kiran.dostai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var tvWakeStatus: TextView
    private lateinit var btnToggleWake: Button
    private lateinit var tvTopicInfo: TextView
    private var pendingPermAction: Int = 0

    companion object {
        private const val PERM_ACTION_START_WAKE = 1
        private const val PERM_ACTION_TEST_POPUP = 2
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = Prefs(this)
        tvWakeStatus = findViewById(R.id.tvWakeStatus)
        btnToggleWake = findViewById(R.id.btnToggleWake)
        tvTopicInfo = findViewById(R.id.tvTopicInfo)

        val etEmail = findViewById<EditText>(R.id.etEmail).apply { setText(prefs.email) }
        val etPass = findViewById<EditText>(R.id.etPassphrase).apply { setText(prefs.passphrase) }
        val etKey = findViewById<EditText>(R.id.etApiKey).apply { setText(prefs.apiKey) }
        val etWorker = findViewById<EditText>(R.id.etWorkerUrl).apply { setText(prefs.workerUrl) }
        val etSpeaker = findViewById<EditText>(R.id.etSpeakerName).apply { setText(prefs.defaultSpeakerName) }
        val etHaUrl = findViewById<EditText>(R.id.etHaUrl).apply { setText(prefs.homeAssistantUrl) }
        val etHaToken = findViewById<EditText>(R.id.etHaToken).apply { setText(prefs.homeAssistantToken) }

        findViewById<Button>(R.id.btnVolUpTrigger).setOnClickListener {
            Toast.makeText(this, "Open 'Installed apps' -> enable 'Dost.ai Volume-Up Trigger'", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnToggleWake.setOnClickListener {
            if (prefs.wakeEnabled || WakeWordService.isRunning) {
                prefs.wakeEnabled = false
                startService(Intent(this, WakeWordService::class.java).setAction(WakeWordService.ACTION_STOP))
                refreshStatus()
            } else {
                if (ensureMicAndNotifPermissions(PERM_ACTION_START_WAKE)) {
                    startWakeServiceNow()
                }
            }
        }

        findViewById<Button>(R.id.btnLaunchPopup).setOnClickListener {
            if (ensureMicAndNotifPermissions(PERM_ACTION_TEST_POPUP)) {
                startActivity(Intent(this, AssistActivity::class.java))
            }
        }

        findViewById<Button>(R.id.btnSetDefaultAssist).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }

        findViewById<Button>(R.id.btnGrantOverlay).setOnClickListener {
            val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            startActivity(i)
        }

        findViewById<Button>(R.id.btnIgnoreBattery).setOnClickListener {
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            startActivity(i)
        }

        findViewById<Button>(R.id.btnGrantWriteSettings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        }

        findViewById<Button>(R.id.btnGrantContactsCall).setOnClickListener {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE), 102)
        }

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            prefs.email = etEmail.text.toString()
            prefs.passphrase = etPass.text.toString()
            prefs.apiKey = etKey.text.toString()
            prefs.workerUrl = etWorker.text.toString()
            prefs.defaultSpeakerName = etSpeaker.text.toString()
            prefs.homeAssistantUrl = etHaUrl.text.toString()
            prefs.homeAssistantToken = etHaToken.text.toString()
            refreshStatus()
            Toast.makeText(this, "Saved Fleet, Google Home & AI settings!", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnSyncCloud).setOnClickListener {
            prefs.email = etEmail.text.toString()
            prefs.passphrase = etPass.text.toString()
            prefs.workerUrl = etWorker.text.toString()
            Toast.makeText(this, "Syncing memories with Cloudflare Edge...", Toast.LENGTH_SHORT).show()
            Thread {
                val msg = FleetAndAiClient.syncMemoryVault(this, prefs)
                runOnUiThread {
                    refreshStatus()
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }.start()
        }

        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun startWakeServiceNow() {
        prefs.wakeEnabled = true
        ContextCompat.startForegroundService(this, Intent(this, WakeWordService::class.java))
        refreshStatus()
        Toast.makeText(this, "Always-On \"Hey Dost\" started! Say \"Hey Dost\" anytime.", Toast.LENGTH_SHORT).show()
    }

    private fun ensureMicAndNotifPermissions(actionCode: Int): Boolean {
        val need = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) {
            pendingPermAction = actionCode
            ActivityCompat.requestPermissions(this, need.toTypedArray(), 101)
            return false
        }
        return true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101) {
            val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (!micOk) {
                Toast.makeText(this, "Microphone permission is required for \"Hey Dost\".", Toast.LENGTH_LONG).show()
                return
            }
            when (pendingPermAction) {
                PERM_ACTION_START_WAKE -> startWakeServiceNow()
                PERM_ACTION_TEST_POPUP -> startActivity(Intent(this, AssistActivity::class.java))
            }
            pendingPermAction = 0
        } else if (requestCode == 102) {
            refreshStatus()
            Toast.makeText(this, "Updated Contacts & Calling permissions.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        val writeOk = Settings.System.canWrite(this)
        val contactsOk = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val pm = getSystemService(PowerManager::class.java)
        val battOk = pm.isIgnoringBatteryOptimizations(packageName)
        val volOk = VolumeKeyAccessibilityService.isServiceConnected
        val active = WakeWordService.isRunning || prefs.wakeEnabled
        val memCnt = SelfLearningMemory.getMemoryCount(this)
        tvWakeStatus.text = buildString {
            append("🔊 Vol-Up Hold & Lock Screen: ${if (volOk) "ENABLED ✅" else "Tap #1 below"}\n")
            append(if (active) "🎙️ Call-Safe & Battery-Saver Listener: ACTIVE\n" else "🎙️ Background Listener: OFF\n")
            append("Overlay: ${if (overlayOk) "OK" else "#3"} · Brightness: ${if (writeOk) "OK" else "#5"} · Contacts: ${if (contactsOk) "OK" else "#6"} · Battery: ${if (battOk) "OK" else "#4"}\n")
            append("🧠 Self-Learning Memories Saved: $memCnt")
        }
        btnToggleWake.text = if (active) "⏹ Stop Background Listener" else "▶ Start Call-Safe \"Hey Dost\" Listener"
        tvTopicInfo.text = if (prefs.passphrase.isNotBlank()) {
            "Linked Fleet Channel: ${FleetAndAiClient.deriveFleetTopic(prefs.email, prefs.passphrase)}"
        } else {
            "Enter your Fleet Sync Passphrase above to sync ${prefs.email} with your PC."
        }
    }
}
