package com.kiran.dostai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var tvWakeStatus: TextView
    private lateinit var tvAppVersion: TextView
    private lateinit var btnToggleWake: Button
    private lateinit var tvTopicInfo: TextView
    private lateinit var tvMemoryVaultList: TextView

    private lateinit var layoutUpdateBanner: LinearLayout
    private lateinit var tvUpdateTitle: TextView
    private lateinit var tvUpdateBody: TextView
    private lateinit var pbUpdateDownload: ProgressBar
    private lateinit var btnInstallUpdate: Button
    private lateinit var btnBrowserDownload: Button

    private var pendingPermAction: Int = 0
    private var readyApkFile: File? = null
    private var pendingInstallFile: File? = null
    private var autoPromptedInstallThisSession = false
    private var playUpdateAvailable = false
    private var playUpdateManager: AppUpdateManager? = null
    private val playUpdateLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { _ ->
        checkPlayInAppUpdate()
    }

    companion object {
        private const val PERM_ACTION_START_WAKE = 1
        private const val PERM_ACTION_TEST_POPUP = 2
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = Prefs(this)
        tvWakeStatus = findViewById(R.id.tvWakeStatus)
        tvAppVersion = findViewById(R.id.tvAppVersion)
        btnToggleWake = findViewById(R.id.btnToggleWake)
        tvTopicInfo = findViewById(R.id.tvTopicInfo)
        tvMemoryVaultList = findViewById<TextView>(R.id.tvMemoryVaultList).apply {
            movementMethod = android.text.method.ScrollingMovementMethod()
        }

        layoutUpdateBanner = findViewById(R.id.layoutUpdateBanner)
        tvUpdateTitle = findViewById(R.id.tvUpdateTitle)
        tvUpdateBody = findViewById(R.id.tvUpdateBody)
        pbUpdateDownload = findViewById(R.id.pbUpdateDownload)
        btnInstallUpdate = findViewById(R.id.btnInstallUpdate)
        btnBrowserDownload = findViewById(R.id.btnBrowserDownload)

        tvAppVersion.text = "v${UpdateManager.getInstalledVersionName(this)} · SIGNED"

        val etEmail = findViewById<EditText>(R.id.etEmail).apply { setText(prefs.email) }
        val etPass = findViewById<EditText>(R.id.etPassphrase).apply { setText(prefs.passphrase) }
        val etKey = findViewById<EditText>(R.id.etApiKey).apply { setText(prefs.apiKey) }
        val etWorker = findViewById<EditText>(R.id.etWorkerUrl).apply { setText(prefs.workerUrl) }
        val etSpeaker = findViewById<EditText>(R.id.etSpeakerName).apply { setText(prefs.defaultSpeakerName) }
        val etHaUrl = findViewById<EditText>(R.id.etHaUrl).apply { setText(prefs.homeAssistantUrl) }
        val etHaToken = findViewById<EditText>(R.id.etHaToken).apply { setText(prefs.homeAssistantToken) }
        val swAutoUpdate = findViewById<SwitchCompat>(R.id.swAutoUpdate).apply {
            isChecked = prefs.autoUpdateEnabled
            setOnCheckedChangeListener { _, checked -> prefs.autoUpdateEnabled = checked }
        }

        findViewById<Button>(R.id.btnRestrictedSettings).setOnClickListener {
            Toast.makeText(this, "Tap ⋮ (top-right) -> 'Allow restricted settings', then enable #1–#6!", Toast.LENGTH_LONG).show()
            safeStartSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        findViewById<Button>(R.id.btnVolUpTrigger).setOnClickListener {
            Toast.makeText(this, "If grayed out on Android 13–15, tap '0. Allow Restricted Settings' first!", Toast.LENGTH_LONG).show()
            safeStartSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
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

        findViewById<Button>(R.id.btnVisionCamera).setOnClickListener {
            startActivity(Intent(this, AssistActivity::class.java).putExtra("launch_camera", true))
        }

        findViewById<Button>(R.id.btnOpenDostWeb).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://kiran10299.github.io/dost-ai.html")))
        }

        findViewById<Button>(R.id.btnPaymentSafeMode).setOnClickListener {
            VolumeKeyAccessibilityService.disableSelfSafe()
            prefs.wakeEnabled = false
            try {
                startService(Intent(this, WakeWordService::class.java).setAction(WakeWordService.ACTION_STOP))
            } catch (_: Exception) {}
            refreshStatus()
            if (Settings.canDrawOverlays(this)) {
                Toast.makeText(
                    this,
                    "Accessibility & mic paused. Toggle OFF 'Display over other apps' if UPI still blocks!",
                    Toast.LENGTH_LONG
                ).show()
                safeStartSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                Toast.makeText(
                    this,
                    "Payment-Safe Mode active: Accessibility, overlay & wake mic are all OFF for GPay/PhonePe.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        findViewById<Button>(R.id.btnSetDefaultAssist).setOnClickListener {
            if (!safeStartSettings(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), fallbackToAppInfo = false)) {
                safeStartSettings(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }

        findViewById<Button>(R.id.btnGrantOverlay).setOnClickListener {
            safeStartSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        findViewById<Button>(R.id.btnIgnoreBattery).setOnClickListener {
            safeStartSettings(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }

        findViewById<Button>(R.id.btnGrantWriteSettings).setOnClickListener {
            safeStartSettings(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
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
            prefs.autoUpdateEnabled = swAutoUpdate.isChecked
            refreshStatus()
            Toast.makeText(this, "Saved Fleet, Cloud AI & OTA settings!", Toast.LENGTH_SHORT).show()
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

        findViewById<Button>(R.id.btnCheckUpdate).setOnClickListener {
            runUpdateCheck(manual = true)
        }

        val etQuickMem = findViewById<EditText>(R.id.etQuickMemory)
        findViewById<Button>(R.id.btnAddMemory).setOnClickListener {
            val txt = etQuickMem.text.toString().trim()
            if (txt.length < 2) return@setOnClickListener
            val learned = SelfLearningMemory.extractAndLearn(this, txt)
            if (learned == null) SelfLearningMemory.saveFact(this, "Saved Note", txt)
            etQuickMem.setText("")
            refreshStatus()
            FleetAndAiClient.syncMemoryVaultAsync(this, prefs)
            Toast.makeText(this, learned ?: "Memory saved & syncing to Cloud KV!", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnClearMemories).setOnClickListener {
            val removed = SelfLearningMemory.forget(this, "everything")
            refreshStatus()
            FleetAndAiClient.syncMemoryVaultAsync(this, prefs)
            Toast.makeText(this, "Cleared $removed memory item(s).", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnVisionLogPdf).setOnClickListener {
            showVisionLogDialog()
        }

        btnInstallUpdate.setOnClickListener {
            if (playUpdateAvailable || UpdateManager.isInstalledFromPlayStore(this)) {
                launchPlayInAppOrStore()
                return@setOnClickListener
            }
            val file = readyApkFile ?: return@setOnClickListener
            triggerInstallFlow(file)
        }
        btnBrowserDownload.setOnClickListener {
            UpdateManager.openBrowserDownload(this)
        }

        refreshStatus()

        // Auto-sync memories silently on open when passphrase is configured
        FleetAndAiClient.syncMemoryVaultAsync(this, prefs)

        // Automatically check & download newer GitHub Releases APK or Google Play In-App Update
        if (prefs.autoUpdateEnabled) {
            checkPlayInAppUpdate()
            runUpdateCheck(manual = false)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        if (!BuildConfig.ALLOW_SIDELOAD_OTA || UpdateManager.isInstalledFromPlayStore(this)) {
            checkPlayInAppUpdate(resumeOnly = true)
        }
        val pending = pendingInstallFile
        if (BuildConfig.ALLOW_SIDELOAD_OTA && pending != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && packageManager.canRequestPackageInstalls()) {
            pendingInstallFile = null
            UpdateManager.installDownloadedApk(this, pending)
        }
    }

    private fun safeStartSettings(intent: Intent, fallbackToAppInfo: Boolean = true): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (_: Exception) {
            if (fallbackToAppInfo) {
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    Toast.makeText(this, "Open Android Settings -> Apps -> Dost.ai to enable.", Toast.LENGTH_LONG).show()
                }
            }
            false
        }
    }

    private fun runUpdateCheck(manual: Boolean) {
        UpdateManager.checkForUpdate(this, manual, prefs) { state, info, progress, apkFile, errMsg ->
            runOnUiThread {
                when (state) {
                    "checking" -> {
                        layoutUpdateBanner.visibility = View.VISIBLE
                        tvUpdateTitle.text = "🔎 Checking for Dost.ai Updates..."
                        tvUpdateBody.text = "Contacting GitHub Releases..."
                        pbUpdateDownload.visibility = View.VISIBLE
                        pbUpdateDownload.isIndeterminate = true
                        btnInstallUpdate.visibility = View.GONE
                        btnBrowserDownload.visibility = View.GONE
                    }
                    "up_to_date" -> {
                        if (manual) {
                            layoutUpdateBanner.visibility = View.GONE
                            Toast.makeText(this, "You are already on the latest Dost.ai v${info?.versionName ?: "1.8"}!", Toast.LENGTH_SHORT).show()
                        }
                    }
                    "downloading" -> {
                        layoutUpdateBanner.visibility = View.VISIBLE
                        tvUpdateTitle.text = "🚀 Updating Dost.ai OS to v${info?.versionName ?: "Latest"}"
                        tvUpdateBody.text = if (progress > 0) "Auto-downloading update: $progress% — ${info?.changelog ?: ""}" else "Starting background download..."
                        pbUpdateDownload.visibility = View.VISIBLE
                        pbUpdateDownload.isIndeterminate = (progress == 0)
                        pbUpdateDownload.progress = progress
                        btnInstallUpdate.visibility = View.GONE
                        btnBrowserDownload.visibility = View.GONE
                    }
                    "ready" -> {
                        readyApkFile = apkFile
                        playUpdateAvailable = false
                        layoutUpdateBanner.visibility = View.VISIBLE
                        tvUpdateTitle.text = "✅ Update v${info?.versionName ?: "Latest"} Downloaded & Ready"
                        tvUpdateBody.text = info?.changelog ?: "Tap Install Update Now to upgrade cleanly."
                        pbUpdateDownload.visibility = View.GONE
                        btnInstallUpdate.text = "⬇ Install Update Now"
                        btnInstallUpdate.visibility = View.VISIBLE
                        btnBrowserDownload.visibility = View.VISIBLE
                        if (BuildConfig.ALLOW_SIDELOAD_OTA && !autoPromptedInstallThisSession && apkFile != null &&
                            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls())
                        ) {
                            autoPromptedInstallThisSession = true
                            triggerInstallFlow(apkFile)
                        }
                    }
                    "play_update" -> {
                        playUpdateAvailable = true
                        layoutUpdateBanner.visibility = View.VISIBLE
                        tvUpdateTitle.text = "🚀 Dost.ai v${info?.versionName ?: "Latest"} Available on Play Store"
                        tvUpdateBody.text = info?.changelog ?: "Tap below to update seamlessly through Google Play."
                        pbUpdateDownload.visibility = View.GONE
                        btnInstallUpdate.text = "▶ Update on Google Play"
                        btnInstallUpdate.visibility = View.VISIBLE
                        btnBrowserDownload.visibility = View.GONE
                        launchPlayInAppOrStore(autoSilent = true)
                    }
                    "error" -> {
                        if (manual) {
                            layoutUpdateBanner.visibility = View.VISIBLE
                            tvUpdateTitle.text = "⚠️ Auto-Download Needs Attention"
                            tvUpdateBody.text = "${errMsg ?: "Could not auto-download APK."} Tap below to download cleanly via browser."
                            pbUpdateDownload.visibility = View.GONE
                            btnInstallUpdate.visibility = View.GONE
                            btnBrowserDownload.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }
    }

    private fun triggerInstallFlow(file: File) {
        val launched = UpdateManager.installDownloadedApk(this, file)
        if (!launched) {
            pendingInstallFile = file
            Toast.makeText(this, "Toggle 'Allow from this source' ON once so Dost.ai can auto-install updates!", Toast.LENGTH_LONG).show()
        }
    }

    private fun checkPlayInAppUpdate(resumeOnly: Boolean = false) {
        if (!UpdateManager.isInstalledFromPlayStore(this)) return
        try {
            val mgr = playUpdateManager ?: AppUpdateManagerFactory.create(this).also { playUpdateManager = it }
            mgr.appUpdateInfo.addOnSuccessListener { info ->
                val avail = info.updateAvailability()
                if (avail == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS ||
                    (!resumeOnly && avail == UpdateAvailability.UPDATE_AVAILABLE && info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE))
                ) {
                    playUpdateAvailable = true
                    runCatching {
                        mgr.startUpdateFlowForResult(
                            info,
                            playUpdateLauncher,
                            AppUpdateOptions.newBuilder(AppUpdateType.IMMEDIATE).build()
                        )
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun launchPlayInAppOrStore(autoSilent: Boolean = false) {
        try {
            val mgr = playUpdateManager ?: AppUpdateManagerFactory.create(this).also { playUpdateManager = it }
            mgr.appUpdateInfo.addOnSuccessListener { info ->
                if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                    info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE)
                ) {
                    runCatching {
                        mgr.startUpdateFlowForResult(
                            info,
                            playUpdateLauncher,
                            AppUpdateOptions.newBuilder(AppUpdateType.IMMEDIATE).build()
                        )
                    }
                } else if (!autoSilent) {
                    UpdateManager.openPlayStoreListing(this)
                }
            }.addOnFailureListener {
                if (!autoSilent) UpdateManager.openPlayStoreListing(this)
            }
        } catch (_: Exception) {
            if (!autoSilent) UpdateManager.openPlayStoreListing(this)
        }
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
        val vCnt = SelfLearningMemory.getVisionLogCount(this)
        val isPlay = UpdateManager.isInstalledFromPlayStore(this)
        val otaLabel = if (isPlay) "Play Store Verified ✅" else "Sideload (use Play link to skip blocker)"
        tvWakeStatus.text = buildString {
            append(if (volOk) "✅ Vol-Up Trigger: ACTIVE  " else "⚠️ Vol-Up Trigger: Tap #1  ")
            append(if (active) "· 🎙️ Listener: ACTIVE\n" else "· 🎙️ Listener: STANDBY\n")
            append("Overlay: ${if (overlayOk) "OK" else "#3"} · Bright: ${if (writeOk) "OK" else "#5"} · Contacts: ${if (contactsOk) "OK" else "#6"} · Batt: ${if (battOk) "OK" else "#4"}\n")
            append("🧠 Memories: $memCnt · 📷 Vision Logs: $vCnt\n")
            append("Updates: $otaLabel")
        }
        btnToggleWake.text = if (active) "⏹ Stop Background Listener" else "▶ Start Call-Safe \"Hey Dost\" Listener"
        tvTopicInfo.text = if (prefs.passphrase.isNotBlank()) {
            "Linked Fleet Channel: ${FleetAndAiClient.deriveFleetTopic(prefs.email, prefs.passphrase)}\nCloud Worker: ${prefs.workerUrl}"
        } else {
            "Enter your DOST_SYNC_PIN passphrase above to sync ${prefs.email} with PC & Web."
        }
        tvMemoryVaultList.text = SelfLearningMemory.getSummaryList(this)
    }

    private fun escHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun showVisionLogDialog() {
        val arr = SelfLearningMemory.getVisionLogsJson(this)
        if (arr.length() == 0) {
            Toast.makeText(this, "No camera inspections saved yet. Snap a photo in Vision Camera first!", Toast.LENGTH_LONG).show()
            return
        }
        val sb = StringBuilder()
        val sdf = java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.getDefault())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val ts = sdf.format(java.util.Date(o.optLong("ts", System.currentTimeMillis())))
            sb.append("${i + 1}. [${o.optString("source", "App")} · $ts]\n")
            sb.append("Q: ${o.optString("prompt", "")}\n")
            sb.append("AI: ${o.optString("reply", "").take(260)}\n\n")
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("📷 Vision Inspection Log (${arr.length()})")
            .setMessage(sb.toString().trim())
            .setPositiveButton("Export PDF") { _, _ -> exportVisionLogsPdf(arr) }
            .setNeutralButton("Clear") { _, _ ->
                SelfLearningMemory.clearVisionLogs(this)
                refreshStatus()
                Toast.makeText(this, "Cleared local Vision Log.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun exportVisionLogsPdf(arr: org.json.JSONArray) {
        try {
            val sdf = java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.getDefault())
            val cards = StringBuilder()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ts = sdf.format(java.util.Date(o.optLong("ts", System.currentTimeMillis())))
                val thumb = o.optString("thumbDataUrl", "")
                val imgTag = if (thumb.startsWith("data:image/")) {
                    "<img src=\"$thumb\" style=\"width:120px;height:auto;border-radius:6px;border:1px solid #cbd5e1;margin-right:12px;\"/>"
                } else ""
                cards.append(
                    "<div style=\"display:flex;border:1px solid #cbd5e1;border-radius:10px;padding:12px;margin:10px 0;page-break-inside:avoid;\">" +
                        imgTag +
                        "<div style=\"flex:1;\"><div style=\"font-size:11px;color:#0284c7;font-weight:700;\">${escHtml(o.optString("source", "Android"))} · ${escHtml(ts)} · ${escHtml(o.optString("name", "frame.jpg"))}</div>" +
                        "<div style=\"font-weight:700;margin:4px 0;\">${escHtml(o.optString("prompt", ""))}</div>" +
                        "<div style=\"font-size:12px;color:#334155;white-space:pre-wrap;\">${escHtml(o.optString("reply", ""))}</div></div></div>"
                )
            }
            val html = "<html><body style=\"font-family:sans-serif;padding:24px;color:#0f172a;\">" +
                "<h1 style=\"margin:0;\">Dost.ai Vision Inspection Report</h1>" +
                "<p style=\"color:#475569;font-size:12px;margin:4px 0 14px;\">Synced Cloud Vision Log · ${arr.length()} record(s)</p>" +
                cards.toString() + "</body></html>"
            val wv = android.webkit.WebView(this)
            wv.webViewClient = object : android.webkit.WebViewClient() {
                override fun onPageFinished(view: android.webkit.WebView, url: String) {
                    val pm = getSystemService(android.print.PrintManager::class.java)
                    val adapter = view.createPrintDocumentAdapter("DostAI_Vision_Report")
                    pm?.print("DostAI_Vision_Report", adapter, android.print.PrintAttributes.Builder().build())
                }
            }
            wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        } catch (e: Exception) {
            Toast.makeText(this, "PDF export failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
