package com.kiran.dostai

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.pow

data class ParsedCommand(
    val app: String,
    val label: String,
    val action: String,
    val query: String,
    val url: String,
    val browser: String,
    val target: String,
    val preferApp: Boolean,
    val packages: List<String>
)

data class RouteOutcome(
    val handled: Boolean,
    val launchedLocally: Boolean,
    val message: String,
    val speakReply: Boolean = false
)

object AppCommandRouter {

    private val APP_SPECS = listOf(
        Triple("netflix", "Netflix", listOf("com.netflix.mediaclient")),
        Triple("youtube", "YouTube", listOf("com.google.android.youtube")),
        Triple("prime", "Prime Video", listOf("com.amazon.avod.thirdpartyclient")),
        Triple("hotstar", "JioHotstar", listOf("in.startv.hotstar", "com.jio.media.ondemand")),
        Triple("disney", "Disney+", listOf("com.disney.disneyplus")),
        Triple("sonyliv", "SonyLIV", listOf("com.sonyliv")),
        Triple("zee5", "ZEE5", listOf("com.graymatrix.did")),
        Triple("appletv", "Apple TV", listOf("com.apple.atve.androidtv.appletv")),
        Triple("spotify", "Spotify", listOf("com.spotify.music")),
        Triple("googlehome", "Google Home", listOf("com.google.android.apps.chromecast.app")),
        Triple("gmail", "Gmail", listOf("com.google.android.gm")),
        Triple("whatsapp", "WhatsApp", listOf("com.whatsapp", "com.whatsapp.w4b")),
        Triple("telegram", "Telegram", listOf("org.telegram.messenger")),
        Triple("discord", "Discord", listOf("com.discord")),
        Triple("vlc", "VLC", listOf("org.videolan.vlc"))
    )

    private fun stripConnector(s: String): String =
        s.trim()
            .replace(Regex("^(?:app\\s+)?(?:(?:and|then)\\s+)*(?:play|watch|stream|search(?:\\s+for)?|find|look\\s+up|open)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^for\\s+", RegexOption.IGNORE_CASE), "")
            .trim()

    fun parse(rawInput: String): ParsedCommand? {
        var raw = rawInput.trim()
        raw = raw.replace(Regex("^(?:hey|hi|ok|okay|hello)\\s+(?:dost|dosth|dust|dose|toast|boss)[,\\s:.-]*", RegexOption.IGNORE_CASE), "").trim()
        val ql = raw.lowercase()

        var browser = "auto"
        if (Regex("\\b(?:in|using|via|with)\\s+(?:microsoft\\s+)?edge\\b", RegexOption.IGNORE_CASE).containsMatchIn(ql)) browser = "edge"
        else if (Regex("\\b(?:in|using|via|with)\\s+(?:google\\s+)?chrome\\b", RegexOption.IGNORE_CASE).containsMatchIn(ql)) browser = "chrome"

        var target = "phone"
        val tgtM = Regex("\\bon\\s+(all|every\\s*device|phone|mobile|android|pc|laptop|desktop|windows|mac|linux|[a-z0-9._-]{2,20})\\s*$", RegexOption.IGNORE_CASE).find(ql)
        if (tgtM != null) {
            target = tgtM.groupValues[1].lowercase().replace(Regex("^every\\s*device$"), "all")
        }

        val strippedMods = raw
            .replace(Regex("\\s+\\b(?:in|using|via|with)\\s+(?:(?:google\\s+)?chrome|(?:microsoft\\s+)?edge)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+\\bon\\s+(?:all|every\\s*device|phone|mobile|android|pc|laptop|desktop|windows|mac|linux)\\s*$", RegexOption.IGNORE_CASE), "")
            .trim()
        val revM = Regex("^(?:please\\s+)?(?:play|watch|stream|search(?:\\s+for)?|find)\\s+(.+?)\\s+(?:on|in)\\s+(netflix|youtube|yt|amazon\\s+prime(?:\\s*video)?|prime(?:\\s*video)?|amazon|jio\\s*hotstar|hotstar|jiocinema|disney(?:\\s*\\+|\\s*plus)?|sonyliv|zee5|apple\\s*tv|spotify)\\s*$", RegexOption.IGNORE_CASE).find(strippedMods)
        if (revM != null) {
            raw = "open ${revM.groupValues[2]} and play ${revM.groupValues[1]}" +
                (if (browser != "auto") " in $browser" else "") +
                (if (target != "phone") " on $target" else "")
        }

        if (!Regex("^(?:open|launch|watch|stream|play)\\s+", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
            return null
        }

        val cleaned = raw
            .replace(Regex("^(?:open|launch|watch|stream)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+\\b(?:in|using|via|with)\\s+(?:(?:google\\s+)?chrome|(?:microsoft\\s+)?edge)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+\\bon\\s+(?:all|every\\s*device|phone|mobile|android|pc|laptop|desktop|windows|mac|linux|[a-z0-9._-]{2,20})\\s*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+\\bapp\\b\\s*$", RegexOption.IGNORE_CASE), "")
            .trim()

        val preferApp = (browser == "auto")
        fun enc(q: String) = URLEncoder.encode(q, "UTF-8")

        val rules: List<Triple<Regex, String, (String) -> String>> = listOf(
            Triple(Regex("^netflix\\b", RegexOption.IGNORE_CASE), "netflix") { q -> if (q.isNotEmpty()) "https://www.netflix.com/search?q=${enc(q)}" else "https://www.netflix.com/browse" },
            Triple(Regex("^(?:youtube|yt)\\b", RegexOption.IGNORE_CASE), "youtube") { q -> if (q.isNotEmpty()) "https://www.youtube.com/results?search_query=${enc(q)}" else "https://www.youtube.com" },
            Triple(Regex("^(?:amazon\\s+prime(?:\\s*video)?|prime(?:\\s*video)?|amazon)\\b", RegexOption.IGNORE_CASE), "prime") { q -> if (q.isNotEmpty()) "https://www.primevideo.com/search/ref=atv_nb_sr?phrase=${enc(q)}" else "https://www.primevideo.com" },
            Triple(Regex("^(?:(?:jio\\s*)?hotstar|jiocinema)\\b", RegexOption.IGNORE_CASE), "hotstar") { q -> if (q.isNotEmpty()) "https://www.hotstar.com/in/explore?search_query=${enc(q)}" else "https://www.hotstar.com" },
            Triple(Regex("^disney(?:\\s*\\+|\\s*plus)?\\b", RegexOption.IGNORE_CASE), "disney") { q -> if (q.isNotEmpty()) "https://www.disneyplus.com/search/${enc(q)}" else "https://www.disneyplus.com" },
            Triple(Regex("^sonyliv\\b", RegexOption.IGNORE_CASE), "sonyliv") { q -> if (q.isNotEmpty()) "https://www.sonyliv.com/search?q=${enc(q)}" else "https://www.sonyliv.com" },
            Triple(Regex("^zee5\\b", RegexOption.IGNORE_CASE), "zee5") { q -> if (q.isNotEmpty()) "https://www.zee5.com/search?q=${enc(q)}" else "https://www.zee5.com" },
            Triple(Regex("^(?:apple\\s*tv|appletv)\\b", RegexOption.IGNORE_CASE), "appletv") { _ -> "https://tv.apple.com" },
            Triple(Regex("^spotify\\b", RegexOption.IGNORE_CASE), "spotify") { q -> if (q.isNotEmpty()) "https://open.spotify.com/search/${enc(q)}" else "https://open.spotify.com" },
            Triple(Regex("^google\\s*(?:home|dot|mini|nest)\\b", RegexOption.IGNORE_CASE), "googlehome") { _ -> "https://home.google.com" },
            Triple(Regex("^gmail\\b", RegexOption.IGNORE_CASE), "gmail") { _ -> "https://mail.google.com" },
            Triple(Regex("^whatsapp\\b", RegexOption.IGNORE_CASE), "whatsapp") { _ -> "https://web.whatsapp.com" },
            Triple(Regex("^telegram\\b", RegexOption.IGNORE_CASE), "telegram") { _ -> "https://web.telegram.org" },
            Triple(Regex("^discord\\b", RegexOption.IGNORE_CASE), "discord") { _ -> "https://discord.com/app" },
            Triple(Regex("^vlc\\b", RegexOption.IGNORE_CASE), "vlc") { _ -> "https://www.videolan.org/vlc/" }
        )

        for ((rx, key, urlFn) in rules) {
            if (rx.containsMatchIn(cleaned)) {
                val spec = APP_SPECS.first { it.first == key }
                val q = stripConnector(rx.replace(cleaned, ""))
                val act = if (q.isNotEmpty()) "play" else "open"
                return ParsedCommand(key, spec.second, act, q, urlFn(q), browser, target, preferApp, spec.third)
            }
        }

        if (Regex("^(?:chrome|google\\s+chrome)\\b", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)) {
            return ParsedCommand("chrome", "Chrome", "open", "", "https://www.google.com", "chrome", target, false, listOf("com.android.chrome"))
        }
        if (Regex("^(?:edge|microsoft\\s+edge)\\b", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)) {
            return ParsedCommand("edge", "Edge", "open", "", "https://www.bing.com", "edge", target, false, listOf("com.microsoft.emmx"))
        }
        if (Regex("^(?:dost(?:\\.ai)?\\s*(?:web|os|site|page)|my\\s*dost)\\b", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)) {
            return ParsedCommand("dost_web", "Dost.ai Web OS", "open", "", "https://kiran10299.github.io/dost-ai.html", browser, target, false, emptyList())
        }
        if (Regex("^(?:my\\s+)?portfolio\\b", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)) {
            return ParsedCommand("portfolio", "Kiran's Portfolio", "open", "", "https://kiran10299.github.io/", browser, target, false, emptyList())
        }
        if (Regex("^(?:my\\s+|14\\s+)?labs\\b", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)) {
            return ParsedCommand("labs", "14 Interactive Labs", "open", "", "https://kiran10299.github.io/labs.html", browser, target, false, emptyList())
        }

        if (Regex("^(?:open|launch)\\s+", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
            val genericName = cleaned.trim()
            if (genericName.isNotEmpty()) {
                val webFallback = "https://www.google.com/search?q=${enc(genericName)}"
                return ParsedCommand(genericName.lowercase(), genericName, "open", "", webFallback, browser, target, preferApp, emptyList())
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun findInstalledPackageByName(context: Context, name: String): String? {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val q = name.trim().lowercase()
        return apps.firstOrNull { ri ->
            ri.loadLabel(pm).toString().lowercase().contains(q)
        }?.activityInfo?.packageName
    }

    fun launchOnAndroid(context: Context, appKey: String, url: String, browser: String, preferApp: Boolean, explicitPkgs: List<String> = emptyList()): String {
        val pm = context.packageManager
        val pkgs = explicitPkgs.ifEmpty {
            APP_SPECS.firstOrNull { it.first == appKey }?.third ?: emptyList()
        }

        if (preferApp && browser == "auto") {
            val candidates = pkgs.ifEmpty {
                listOfNotNull(findInstalledPackageByName(context, appKey))
            }
            for (pkg in candidates) {
                if (url.startsWith("http")) {
                    val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (viewIntent.resolveActivity(pm) != null) {
                        context.startActivity(viewIntent)
                        return "Opened native app ($pkg)"
                    }
                }
                val launchIntent = pm.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (launchIntent != null) {
                    context.startActivity(launchIntent)
                    return "Opened native app ($pkg)"
                }
            }
        }

        val browserPkg = when (browser) {
            "chrome" -> "com.android.chrome"
            "edge" -> "com.microsoft.emmx"
            else -> null
        }
        val webUrl = url.ifBlank { "https://www.google.com" }
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (browserPkg != null) setPackage(browserPkg)
        }
        return try {
            context.startActivity(webIntent)
            "Opened in browser (${browserPkg ?: "default"})"
        } catch (_: Exception) {
            val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(fallback)
            "Opened in browser fallback"
        }
    }

    private fun lookupContactPhone(context: Context, nameQuery: String): Pair<String, String>? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val cr = context.contentResolver
        val cursor = cr.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%${nameQuery.trim()}%"),
            null
        )
        cursor?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0) ?: nameQuery
                val num = c.getString(1) ?: ""
                if (num.isNotBlank()) return n to num
            }
        }
        return null
    }

    private fun lookupContactEmail(context: Context, nameQuery: String): Pair<String, String>? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val cr = context.contentResolver
        val cursor = cr.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.DISPLAY_NAME, ContactsContract.CommonDataKinds.Email.ADDRESS),
            "${ContactsContract.CommonDataKinds.Email.DISPLAY_NAME} LIKE ?",
            arrayOf("%${nameQuery.trim()}%"),
            null
        )
        cursor?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0) ?: nameQuery
                val addr = c.getString(1) ?: ""
                if (addr.contains("@")) return n to addr
            }
        }
        return null
    }

    private fun setScreenBrightness(context: Context, deltaOrPercent: Int, isAbsolutePercent: Boolean, setAuto: Boolean = false): RouteOutcome {
        if (!Settings.System.canWrite(context)) {
            Handler(Looper.getMainLooper()).post {
                val i = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
            }
            return RouteOutcome(true, false, "Please allow 'Modify system settings' on the opened screen, then try brightness again!", speakReply = true)
        }
        val cr = context.contentResolver
        if (setAuto) {
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            return RouteOutcome(true, false, "Enabled auto-brightness.", speakReply = true)
        }
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        val cur = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
        val nextVal = if (isAbsolutePercent) {
            ((deltaOrPercent.coerceIn(5, 100) / 100.0) * 255).toInt().coerceIn(10, 255)
        } else {
            (cur + deltaOrPercent).coerceIn(12, 255)
        }
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, nextVal)
        val pct = ((nextVal / 255.0) * 100).toInt()
        return RouteOutcome(true, false, "Screen brightness set to $pct%.", speakReply = true)
    }

    private fun openSettingsPanelOrScreen(context: Context, action: String, label: String): RouteOutcome {
        Handler(Looper.getMainLooper()).post {
            try {
                context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        return RouteOutcome(true, true, "Opening $label.", speakReply = true)
    }

    private fun handleDeviceUtilities(context: Context, raw: String, prefs: Prefs): RouteOutcome? {
        // Normalize "9 p.m." / "9 p m" -> "9 pm" so alarm & time regexes match Google STT output accurately
        val norm = raw.trim()
            .replace(Regex("p\\.?\\s*m\\.?", RegexOption.IGNORE_CASE), "pm")
            .replace(Regex("a\\.?\\s*m\\.?", RegexOption.IGNORE_CASE), "am")
        val q = norm.lowercase()

        // 0. Lock / Unlock / Navigation / Screenshot
        if (Regex("\\b(?:lock(?:\\s+my)?\\s+(?:phone|screen|device)|turn off screen)\\b").containsMatchIn(q)) {
            val ok = VolumeKeyAccessibilityService.lockScreen()
            if (ok) return RouteOutcome(true, true, "Locking your phone.", speakReply = false)
            Handler(Looper.getMainLooper()).post {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return RouteOutcome(true, false, "Enable 'Dost.ai Volume-Up Trigger' in Accessibility first so Dost can lock your screen.", speakReply = true)
        }
        if (Regex("\\bunlock(?:\\s+my)?\\s+(?:phone|screen|device)\\b").containsMatchIn(q)) {
            return RouteOutcome(true, false, "Screen woken! For hardware security, Android requires your fingerprint, face, or PIN to finish unlocking.", speakReply = true)
        }
        if (Regex("\\b(?:take\\s+(?:a\\s+)?screenshot|screenshot)\\b").containsMatchIn(q)) {
            val ok = VolumeKeyAccessibilityService.takeScreenshot()
            if (ok) return RouteOutcome(true, true, "Captured screenshot.", speakReply = false)
            return RouteOutcome(true, false, "Enable 'Dost.ai Volume-Up Trigger' in Accessibility to take screenshots by voice.", speakReply = true)
        }
        if (Regex("^(?:go\\s+)?home$").matches(q)) {
            VolumeKeyAccessibilityService.goHome()
            return RouteOutcome(true, true, "Going Home.", speakReply = false)
        }
        if (Regex("^(?:go\\s+)?back$").matches(q)) {
            VolumeKeyAccessibilityService.goBack()
            return RouteOutcome(true, true, "Going back.", speakReply = false)
        }
        if (Regex("\\b(?:open\\s+notifications|pull down notifications|show notifications)\\b").containsMatchIn(q)) {
            VolumeKeyAccessibilityService.openNotifications()
            return RouteOutcome(true, true, "Opening notifications.", speakReply = false)
        }

        // 0B. Payment-Safe Mode & UPI App Safe-Launch (disables Accessibility/WakeWord before UPI/banking)
        if (Regex("\\b(?:payment\\s*(?:safe|mode)|banking\\s*mode|pause\\s+accessibility|unblock\\s+(?:gpay|phonepe|paytm|upi|payment))\\b").containsMatchIn(q)) {
            VolumeKeyAccessibilityService.disableSelfSafe()
            prefs.wakeEnabled = false
            try {
                context.stopService(Intent(context, WakeWordService::class.java))
            } catch (_: Exception) {}
            return RouteOutcome(
                true,
                true,
                "Payment-Safe Mode enabled: paused Accessibility & background mic so GPay, PhonePe, Paytm, and banking apps run without permission blocks.",
                speakReply = true
            )
        }

        val payApp = when {
            Regex("\\b(?:gpay|google\\s*pay)\\b").containsMatchIn(q) -> "Google Pay" to listOf("com.google.android.apps.nbu.paisa.user")
            Regex("\\bphone\\s*pe\\b").containsMatchIn(q) -> "PhonePe" to listOf("com.phonepe.app")
            Regex("\\bpaytm\\b").containsMatchIn(q) -> "Paytm" to listOf("net.one97.paytm")
            Regex("\\bbhim\\b").containsMatchIn(q) -> "BHIM" to listOf("in.org.npci.upiapp")
            Regex("\\bcred\\b").containsMatchIn(q) -> "CRED" to listOf("com.dreamplug.androidapp")
            else -> null
        }
        if (payApp != null && Regex("^(?:open|launch|start|pay|use)\\b|\\b(?:gpay|google\\s*pay|phone\\s*pe|paytm|bhim|cred)$").containsMatchIn(q)) {
            VolumeKeyAccessibilityService.disableSelfSafe()
            prefs.wakeEnabled = false
            try {
                context.stopService(Intent(context, WakeWordService::class.java))
            } catch (_: Exception) {}
            val pm = context.packageManager
            val launchIntent = payApp.second.firstNotNullOfOrNull { pkg -> pm.getLaunchIntentForPackage(pkg) }
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                Handler(Looper.getMainLooper()).post {
                    try { context.startActivity(launchIntent) } catch (_: Exception) {}
                }
                return RouteOutcome(true, true, "Paused Accessibility & opening ${payApp.first}.", speakReply = false)
            }
            return RouteOutcome(true, false, "Payment-Safe Mode active, but ${payApp.first} is not installed on this device.", speakReply = true)
        }

        // 1. Self-Learning Commands ("sync memory", "good morning", "lock my pc", "what do you remember", "forget ...")
        if (Regex("^(?:good\\s+morning|morning\\s+briefing|daily\\s+briefing|status\\s+briefing|brief\\s+me)$").matches(q)) {
            return RouteOutcome(true, false, FleetAndAiClient.buildMorningBriefing(context), speakReply = true)
        }
        if (Regex("\\b(?:lock(?:\\s+my)?\\s+(?:pc|laptop|computer|desktop))\\b").containsMatchIn(q)) {
            if (prefs.passphrase.isBlank()) return RouteOutcome(true, false, "Enter your DOST_SYNC_PIN passphrase in settings to lock your PC remotely.", speakReply = true)
            val ok = FleetAndAiClient.publishFleetCommand(prefs.email, prefs.passphrase, JSONObject().put("type", "lock_pc").put("target", "pc"))
            return RouteOutcome(true, false, if (ok) "Sent Lock command to your Windows PC." else "Could not reach fleet channel to lock PC.", speakReply = true)
        }
        if (Regex("^(?:pause|play|resume)\\s+(?:my\\s+)?(?:pc|laptop|computer)$").matches(q)) {
            if (prefs.passphrase.isBlank()) return RouteOutcome(true, false, "Set your DOST_SYNC_PIN passphrase first.", speakReply = true)
            val ok = FleetAndAiClient.publishFleetCommand(prefs.email, prefs.passphrase, JSONObject().put("type", "media_key").put("key", "play_pause").put("target", "pc"))
            return RouteOutcome(true, false, if (ok) "Toggled playback on your PC." else "Failed to reach PC.", speakReply = true)
        }
        if (Regex("^mute\\s+(?:my\\s+)?(?:pc|laptop|computer)$").matches(q)) {
            if (prefs.passphrase.isBlank()) return RouteOutcome(true, false, "Set your DOST_SYNC_PIN passphrase first.", speakReply = true)
            val ok = FleetAndAiClient.publishFleetCommand(prefs.email, prefs.passphrase, JSONObject().put("type", "media_key").put("key", "mute").put("target", "pc"))
            return RouteOutcome(true, false, if (ok) "Muted audio on your PC." else "Failed to reach PC.", speakReply = true)
        }
        if (Regex("^(?:increase|raise|turn up)\\s+(?:my\\s+)?(?:pc|laptop)\\s+volume$").matches(q)) {
            if (prefs.passphrase.isBlank()) return RouteOutcome(true, false, "Set your DOST_SYNC_PIN passphrase first.", speakReply = true)
            val ok = FleetAndAiClient.publishFleetCommand(prefs.email, prefs.passphrase, JSONObject().put("type", "media_key").put("key", "vol_up").put("target", "pc"))
            return RouteOutcome(true, false, if (ok) "Turned up PC volume." else "Failed to reach PC.", speakReply = true)
        }
        if (Regex("^(?:decrease|lower|turn down)\\s+(?:my\\s+)?(?:pc|laptop)\\s+volume$").matches(q)) {
            if (prefs.passphrase.isBlank()) return RouteOutcome(true, false, "Set your DOST_SYNC_PIN passphrase first.", speakReply = true)
            val ok = FleetAndAiClient.publishFleetCommand(prefs.email, prefs.passphrase, JSONObject().put("type", "media_key").put("key", "vol_down").put("target", "pc"))
            return RouteOutcome(true, false, if (ok) "Turned down PC volume." else "Failed to reach PC.", speakReply = true)
        }
        if (Regex("^(?:send|copy|push)\\s+clipboard\\s+to\\s+(?:my\\s+)?(?:pc|laptop|computer)$").matches(q)) {
            if (prefs.passphrase.isBlank()) return RouteOutcome(true, false, "Set your DOST_SYNC_PIN passphrase first.", speakReply = true)
            var clipText = ""
            val latch = java.util.concurrent.CountDownLatch(1)
            Handler(Looper.getMainLooper()).post {
                try {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                } catch (_: Exception) {}
                latch.countDown()
            }
            try { latch.await(800, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) {}
            if (clipText.isBlank()) return RouteOutcome(true, false, "Your phone clipboard is currently empty.", speakReply = true)
            val ok = FleetAndAiClient.publishFleetCommand(prefs.email, prefs.passphrase, JSONObject().put("type", "clipboard_set").put("text", clipText.take(2000)).put("target", "pc"))
            return RouteOutcome(true, false, if (ok) "Pushed your clipboard to Windows PC!" else "Failed to push clipboard.", speakReply = true)
        }
        if (Regex("^(?:get|copy|pull)\\s+(?:my\\s+)?(?:pc|laptop)\\s+clipboard$").matches(q)) {
            if (prefs.passphrase.isBlank()) return RouteOutcome(true, false, "Set your DOST_SYNC_PIN passphrase first.", speakReply = true)
            val ok = FleetAndAiClient.publishFleetCommand(prefs.email, prefs.passphrase, JSONObject().put("type", "clipboard_get").put("target", "pc"))
            return RouteOutcome(true, false, if (ok) "Requested Windows PC clipboard — it will sync to your phone automatically!" else "Failed to request PC clipboard.", speakReply = true)
        }
        if (Regex("^(?:sync|cloud\\s*sync)\\s+(?:memory|memories|tasks|vault|cloud|devices?)$").matches(q)) {
            val res = FleetAndAiClient.syncMemoryVault(context, prefs)
            return RouteOutcome(true, false, res, speakReply = true)
        }
        if (Regex("^(?:what do you remember|show memories|my memories|learned shortcuts)$").matches(q)) {
            return RouteOutcome(true, false, SelfLearningMemory.getSummaryList(context), speakReply = true)
        }
        val forgetM = Regex("^forget\\s+(.+)$").find(q)
        if (forgetM != null) {
            val cnt = SelfLearningMemory.forget(context, forgetM.groupValues[1])
            FleetAndAiClient.syncMemoryVaultAsync(context, prefs)
            return RouteOutcome(true, false, "Removed $cnt learned memory item(s).", speakReply = true)
        }
        SelfLearningMemory.extractAndLearn(context, raw)?.let { msg ->
            FleetAndAiClient.syncMemoryVaultAsync(context, prefs)
            return RouteOutcome(true, false, msg, speakReply = true)
        }

        // 2. Time & Date
        if (Regex("\\b(?:what(?:'s| is)?(?: the)? time|current time|time now)\\b").containsMatchIn(q)) {
            val t = SimpleDateFormat("hh:mm a, EEEE MMM d", Locale.getDefault()).format(Date())
            return RouteOutcome(true, false, "It is $t.", speakReply = true)
        }
        if (Regex("\\b(?:what(?:'s| is)?(?: the)?(?: today's)? date|today's date|what day is)\\b").containsMatchIn(q)) {
            val d = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date())
            return RouteOutcome(true, false, "Today is $d.", speakReply = true)
        }

        // 3. Battery status
        if (Regex("\\b(?:battery|charge level|how much battery)\\b").containsMatchIn(q)) {
            val bm = context.getSystemService(BatteryManager::class.java)
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (pct >= 0) return RouteOutcome(true, false, "Phone battery is at $pct%.", speakReply = true)
        }

        // 4. Flashlight ON / OFF
        val torchM = Regex("\\b(?:turn\\s+)?(on|off)\\s+(?:the\\s+)?(?:flashlight|torch)|(?:flashlight|torch)\\s+(on|off)\\b").find(q)
        if (torchM != null) {
            val on = (torchM.groupValues[1].ifEmpty { torchM.groupValues[2] }).equals("on", true)
            return try {
                val cm = context.getSystemService(CameraManager::class.java)
                val camId = cm.cameraIdList.firstOrNull { id ->
                    cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
                if (camId != null) {
                    cm.setTorchMode(camId, on)
                    RouteOutcome(true, false, "Flashlight turned ${if (on) "ON" else "OFF"}.", speakReply = true)
                } else null
            } catch (_: Exception) {
                RouteOutcome(true, false, "Unable to toggle flashlight on this device.", speakReply = true)
            }
        }

        // 5. Brightness Control
        val brightPctM = Regex("\\b(?:set\\s+)?brightness\\s+(?:to\\s+|at\\s+)?(\\d{1,3})\\s*%?\\b").find(q)
        if (brightPctM != null) {
            val pct = brightPctM.groupValues[1].toIntOrNull() ?: 50
            return setScreenBrightness(context, pct, isAbsolutePercent = true)
        }
        if (Regex("\\b(?:auto|automatic)\\s+brightness\\b").containsMatchIn(q)) {
            return setScreenBrightness(context, 0, isAbsolutePercent = false, setAuto = true)
        }
        if (Regex("\\b(?:increase|raise|turn up|max|full|higher)\\s+(?:the\\s+)?brightness\\b|\\bbrightness\\s+up\\b").containsMatchIn(q)) {
            val isFull = q.contains("max") || q.contains("full")
            return setScreenBrightness(context, if (isFull) 100 else 55, isAbsolutePercent = isFull)
        }
        if (Regex("\\b(?:reduce|decrease|lower|turn down|dim|minimum)\\s+(?:the\\s+)?brightness\\b|\\bbrightness\\s+down\\b|\\bdim\\s+(?:the\\s+)?screen\\b").containsMatchIn(q)) {
            val isMin = q.contains("minimum") || q.contains("dim")
            return setScreenBrightness(context, if (isMin) 15 else -55, isAbsolutePercent = isMin)
        }

        // 6. Volume & Ringer Controls
        val volPctM = Regex("\\b(?:set\\s+)?volume\\s+(?:to\\s+|at\\s+)?(\\d{1,3})\\s*%?\\b").find(q)
        if (volPctM != null) {
            val pct = (volPctM.groupValues[1].toIntOrNull() ?: 50).coerceIn(0, 100)
            val am = context.getSystemService(AudioManager::class.java)
            if (am != null) {
                val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, ((pct / 100.0) * maxV).toInt(), AudioManager.FLAG_SHOW_UI)
                return RouteOutcome(true, false, "Media volume set to $pct%.", speakReply = true)
            }
        }
        if (Regex("\\b(?:increase|raise|turn up|boost|max)\\s+(?:the\\s+)?(?:volume|sound)\\b|\\bvolume\\s+up\\b").containsMatchIn(q)) {
            val am = context.getSystemService(AudioManager::class.java)
            if (q.contains("max") && am != null) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI)
            } else {
                am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            }
            return RouteOutcome(true, false, "Increased volume.", speakReply = false)
        }
        if (Regex("\\b(?:decrease|reduce|lower|turn down)\\s+(?:the\\s+)?(?:volume|sound)\\b|\\bvolume\\s+down\\b").containsMatchIn(q)) {
            context.getSystemService(AudioManager::class.java)?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            return RouteOutcome(true, false, "Decreased volume.", speakReply = false)
        }
        if (Regex("\\b(?:mute|silent mode|put phone on silent)\\b").containsMatchIn(q)) {
            val am = context.getSystemService(AudioManager::class.java)
            try { am?.ringerMode = AudioManager.RINGER_MODE_SILENT } catch (_: Exception) {}
            am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            return RouteOutcome(true, false, "Muted volume.", speakReply = false)
        }
        if (Regex("\\b(?:vibrate mode|put phone on vibrate)\\b").containsMatchIn(q)) {
            try { context.getSystemService(AudioManager::class.java)?.ringerMode = AudioManager.RINGER_MODE_VIBRATE } catch (_: Exception) {}
            return RouteOutcome(true, false, "Switched to vibrate mode.", speakReply = false)
        }
        if (Regex("\\b(?:unmute|ring mode|normal mode)\\b").containsMatchIn(q)) {
            val am = context.getSystemService(AudioManager::class.java)
            try { am?.ringerMode = AudioManager.RINGER_MODE_NORMAL } catch (_: Exception) {}
            am?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
            return RouteOutcome(true, false, "Unmuted volume.", speakReply = true)
        }

        // 7. Alarms & Timers ("set alarm at 9 pm", "set an alarm for 9:30 pm", "7 am alarm", "set alarm in 15 mins")
        fun launchClockIntent(intent: Intent): Boolean {
            return try {
                if (context !is Activity) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        if (Regex("\\b(?:show|open|view|list|check)\\s+(?:my\\s+)?alarms?\\b").containsMatchIn(q)) {
            Handler(Looper.getMainLooper()).post {
                val ok = launchClockIntent(Intent(AlarmClock.ACTION_SHOW_ALARMS))
                if (!ok) {
                    val pm = context.packageManager
                    val clockPkg = listOf(
                        "com.google.android.deskclock", "com.sec.android.app.clockpackage",
                        "com.oneplus.deskclock", "com.coloros.alarmclock",
                        "com.oplus.alarmclock", "com.miui.clock", "com.android.deskclock"
                    ).firstNotNullOfOrNull { pkg -> pm.getLaunchIntentForPackage(pkg) }
                    if (clockPkg != null) launchClockIntent(clockPkg)
                }
            }
            return RouteOutcome(true, true, "Opening your alarms.", speakReply = false)
        }

        val timerM = Regex("(?:(?:set|start)\\s+(?:a\\s+)?(?:timer|countdown)\\s+(?:for|of)?\\s*(\\d+)\\s*(second|seconds|sec|secs|s|minute|minutes|min|mins|m|hour|hours|hr|hrs|h)|\\b(\\d+)\\s*(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)\\s+(?:timer|countdown)\\b)").find(q)
        if (timerM != null) {
            val num = (timerM.groupValues[1].ifEmpty { timerM.groupValues[3] }).toIntOrNull() ?: 60
            val unit = (timerM.groupValues[2].ifEmpty { timerM.groupValues[4] }).lowercase()
            val secs = when {
                unit.startsWith("h") -> num * 3600
                unit.startsWith("m") -> num * 60
                else -> num
            }
            Handler(Looper.getMainLooper()).post {
                val iSkip = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, secs)
                    putExtra(AlarmClock.EXTRA_MESSAGE, "Dost.ai Timer")
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                if (!launchClockIntent(iSkip)) {
                    iSkip.putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    launchClockIntent(iSkip)
                }
            }
            return RouteOutcome(true, true, "Setting timer for $num $unit.", speakReply = true)
        }

        val relAlarmM = Regex("\\b(?:set|put|keep|add|create|schedule|wake\\s+me(?:\\s+up)?)?\\s*(?:an?\\s+)?(?:alarm|wake\\s+me(?:\\s+up)?)\\s+(?:in|after)\\s+(?:(\\d+)\\s*(?:hour|hours|hr|hrs)\\s*(?:and\\s*)?)?(\\d+)\\s*(minute|minutes|min|mins|hour|hours|hr|hrs)\\b").find(q)
        val absAlarmA = Regex("\\b(?:set|put|keep|add|create|schedule)?\\s*(?:an?\\s+)?(?:alarm|wake\\s+me(?:\\s+up)?)\\s+(?:for|at|on|of|to|by)?\\s*(\\d{1,2})(?:[:.]|\\s+)?(\\d{2})?\\s*(?:o'?clock)?\\s*(am|pm|morning|afternoon|evening|night)?\\b").find(q)
        val absAlarmB = Regex("\\b(\\d{1,2})(?:[:.]|\\s+)?(\\d{2})?\\s*(?:o'?clock)?\\s*(am|pm|morning|afternoon|evening|night)?\\s+alarm\\b").find(q)

        var targetHr = -1
        var targetMin = -1
        if (relAlarmM != null) {
            val h1 = relAlarmM.groupValues[1].toIntOrNull() ?: 0
            val n2 = relAlarmM.groupValues[2].toIntOrNull() ?: 0
            val u2 = relAlarmM.groupValues[3].lowercase()
            val addMins = if (u2.startsWith("h")) (h1 + n2) * 60 else h1 * 60 + n2
            val cal = Calendar.getInstance().apply { add(Calendar.MINUTE, addMins.coerceAtLeast(1)) }
            targetHr = cal.get(Calendar.HOUR_OF_DAY)
            targetMin = cal.get(Calendar.MINUTE)
        } else if (absAlarmA != null || absAlarmB != null) {
            val m = absAlarmA ?: absAlarmB!!
            var hr = m.groupValues[1].toIntOrNull() ?: 7
            val minStr = m.groupValues[2]
            val min = if (minStr.isNotEmpty()) minStr.toIntOrNull() ?: 0 else 0
            val period = m.groupValues[3].lowercase()
            val isPm = period == "pm" || period == "afternoon" || period == "evening" || period == "night"
            val isAm = period == "am" || period == "morning"
            if (isPm && hr in 1..11) hr += 12
            else if (isAm && hr == 12) hr = 0
            else if (!isPm && !isAm && hr in 1..12) {
                val now = Calendar.getInstance()
                val nowMins = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
                val amCand = (if (hr == 12) 0 else hr) * 60 + min
                val pmCand = (if (hr == 12) 12 else hr + 12) * 60 + min
                hr = if (amCand > nowMins) (if (hr == 12) 0 else hr)
                else if (pmCand > nowMins) (if (hr == 12) 12 else hr + 12)
                else (if (hr == 12) 0 else hr)
            }
            targetHr = hr.coerceIn(0, 23)
            targetMin = min.coerceIn(0, 59)
        }

        if (targetHr >= 0) {
            val labelM = Regex("\\b(?:for|called|labeled|label)\\s+([a-zA-Z][a-zA-Z0-9 ]{1,28})$").find(norm.replace(Regex("(am|pm)$", RegexOption.IGNORE_CASE), "").trim())
            val msgLabel = labelM?.groupValues?.get(1)?.trim()?.takeIf { !it.matches(Regex("\\d+.*")) } ?: "Dost.ai Alarm"
            Handler(Looper.getMainLooper()).post {
                val skipIntent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, targetHr)
                    putExtra(AlarmClock.EXTRA_MINUTES, targetMin)
                    putExtra(AlarmClock.EXTRA_MESSAGE, msgLabel)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                if (!launchClockIntent(skipIntent)) {
                    val uiIntent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, targetHr)
                        putExtra(AlarmClock.EXTRA_MINUTES, targetMin)
                        putExtra(AlarmClock.EXTRA_MESSAGE, msgLabel)
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    }
                    if (!launchClockIntent(uiIntent)) {
                        if (!launchClockIntent(Intent(AlarmClock.ACTION_SHOW_ALARMS))) {
                            val pm = context.packageManager
                            val clockPkg = listOf(
                                "com.google.android.deskclock", "com.sec.android.app.clockpackage",
                                "com.oneplus.deskclock", "com.coloros.alarmclock",
                                "com.oplus.alarmclock", "com.miui.clock", "com.android.deskclock"
                            ).firstNotNullOfOrNull { pkg -> pm.getLaunchIntentForPackage(pkg) }
                            if (clockPkg != null) launchClockIntent(clockPkg)
                        }
                    }
                }
            }
            return RouteOutcome(true, true, "Setting alarm for %02d:%02d (%s).".format(targetHr, targetMin, msgLabel), speakReply = true)
        }

        // 8. All System Settings Panels & Shortcuts
        if (Regex("\\b(?:wi-?fi|mobile data|internet)\\b").containsMatchIn(q) && Regex("\\b(?:open|turn|enable|disable|toggle|settings|panel|on|off)\\b").containsMatchIn(q)) {
            val act = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
            return openSettingsPanelOrScreen(context, act, "Internet & Wi-Fi panel")
        }
        if (Regex("\\bbluetooth\\b").containsMatchIn(q)) {
            return openSettingsPanelOrScreen(context, Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth settings")
        }
        if (Regex("\\bhotspot|tethering\\b").containsMatchIn(q)) {
            return openSettingsPanelOrScreen(context, Settings.ACTION_WIRELESS_SETTINGS, "Hotspot & Network settings")
        }
        if (Regex("\\bairplane\\s+mode|flight\\s+mode\\b").containsMatchIn(q)) {
            return openSettingsPanelOrScreen(context, Settings.ACTION_AIRPLANE_MODE_SETTINGS, "Airplane Mode settings")
        }
        if (Regex("\\blocation\\s+settings|turn\\s+(?:on|off)\\s+(?:location|gps)\\b").containsMatchIn(q)) {
            return openSettingsPanelOrScreen(context, Settings.ACTION_LOCATION_SOURCE_SETTINGS, "Location / GPS settings")
        }
        if (Regex("\\bdisplay\\s+settings\\b").containsMatchIn(q)) {
            return openSettingsPanelOrScreen(context, Settings.ACTION_DISPLAY_SETTINGS, "Display settings")
        }
        if (Regex("\\bsound\\s+settings\\b").containsMatchIn(q)) {
            return openSettingsPanelOrScreen(context, Settings.ACTION_SOUND_SETTINGS, "Sound & Vibration settings")
        }
        if (Regex("\\bbattery\\s+settings|battery\\s+saver\\b").containsMatchIn(q)) {
            return openSettingsPanelOrScreen(context, Settings.ACTION_BATTERY_SAVER_SETTINGS, "Battery Saver settings")
        }
        if (Regex("\\bstorage\\s+settings\\b").containsMatchIn(q)) {
            return openSettingsPanelOrScreen(context, Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "Storage settings")
        }
        if (Regex("^(?:open\\s+)?(?:phone\\s+)?settings$").matches(q)) {
            return openSettingsPanelOrScreen(context, Settings.ACTION_SETTINGS, "Phone Settings")
        }

        // 9. Call Contact or Number ("call Mom", "call +919876543210")
        val callM = Regex("^(?:please\\s+)?(?:call|dial|phone)\\s+(.+)$", RegexOption.IGNORE_CASE).find(norm)
        if (callM != null) {
            val targetName = callM.groupValues[1].trim()
            val digitsOnly = targetName.replace(Regex("[\\s()-]"), "")
            val resolved: Pair<String, String>? = if (Regex("^\\+?\\d{6,15}$").matches(digitsOnly)) {
                targetName to digitsOnly
            } else {
                lookupContactPhone(context, targetName)
            }
            if (resolved == null) {
                val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
                val msg = if (!hasPerm) "Grant Contacts permission inside Dost.ai so I can look up '$targetName'." else "No contact phone number found for '$targetName'."
                return RouteOutcome(true, false, msg, speakReply = true)
            }
            val (dispName, number) = resolved
            val canDirectCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val callAct = if (canDirectCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
            Handler(Looper.getMainLooper()).post {
                context.startActivity(Intent(callAct, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return RouteOutcome(true, true, if (canDirectCall) "Calling $dispName..." else "Dialing $dispName...", speakReply = true)
        }

        // 10. WhatsApp Message Contact ("whatsapp Mom hello", "send whatsapp to Mom saying hello")
        val waM = Regex("^(?:send\\s+)?whatsapp\\s+(?:to\\s+)?(.+?)\\s+(?:saying|message|text|:)\\s+(.+)$", RegexOption.IGNORE_CASE).find(norm)
        if (waM != null) {
            val who = waM.groupValues[1].trim()
            val body = waM.groupValues[2].trim()
            val contact = lookupContactPhone(context, who)
            val cleanNum = (contact?.second ?: who).replace(Regex("[^0-9+]"), "")
            if (cleanNum.length < 7) {
                return RouteOutcome(true, false, "Grant Contacts permission or include phone digits for '$who'.", speakReply = true)
            }
            val waUrl = "https://wa.me/${cleanNum.trimStart('+')}?text=${URLEncoder.encode(body, "UTF-8")}"
            Handler(Looper.getMainLooper()).post {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(waUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return RouteOutcome(true, true, "Opening WhatsApp to ${contact?.first ?: who}.", speakReply = true)
        }

        // 11. Send Email ("email john@example.com about project", "send email to Mom subject Hello body How are you")
        val mailM = Regex("^(?:send\\s+(?:an\\s+)?)?(?:e?mail)\\s+(?:to\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(norm)
        if (mailM != null) {
            val rest = mailM.groupValues[1].trim()
            val partsM = Regex("^(\\S+@\\S+|[a-zA-Z0-9 ._-]+?)(?:\\s+(?:subject|about)\\s+(.+?))?(?:\\s+(?:body|saying|message)\\s+(.+))?$", RegexOption.IGNORE_CASE).find(rest)
            val rawRecipient = partsM?.groupValues?.get(1)?.trim() ?: rest
            val subject = partsM?.groupValues?.get(2)?.trim().orEmpty()
            val body = partsM?.groupValues?.get(3)?.trim().orEmpty()

            var toEmail = if (rawRecipient.contains("@")) rawRecipient else ""
            var toLabel = rawRecipient
            if (toEmail.isEmpty()) {
                val c = lookupContactEmail(context, rawRecipient)
                if (c != null) {
                    toLabel = c.first
                    toEmail = c.second
                }
            }
            val mailIntent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:${Uri.encode(toEmail)}")
                if (toEmail.isNotEmpty()) putExtra(Intent.EXTRA_EMAIL, arrayOf(toEmail))
                if (subject.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, subject)
                if (body.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            Handler(Looper.getMainLooper()).post {
                try { context.startActivity(mailIntent) } catch (_: Exception) {}
            }
            val note = if (toEmail.isNotEmpty()) "Drafting email to $toLabel ($toEmail)." else "Opening email composer (grant Contacts permission to auto-fill '$rawRecipient')."
            return RouteOutcome(true, true, note, speakReply = true)
        }

        // 12. Google Home / Nest Mini ("Google Dot") Control
        val ghAnnM = Regex("^(?:announce|broadcast|speak|say)\\s+(.+?)(?:\\s+on\\s+(?:google\\s*(?:home|dot|mini|nest)|speaker))?$", RegexOption.IGNORE_CASE).find(norm)
        if (ghAnnM != null && (q.contains("google") || q.startsWith("announce ") || q.startsWith("broadcast "))) {
            val msg = ghAnnM.groupValues[1].trim()
            if (FleetAndAiClient.announceOnGoogleHomeHa(prefs, msg)) {
                return RouteOutcome(true, false, "Announced \"$msg\" on your Google Home!", speakReply = true)
            }
            Handler(Looper.getMainLooper()).post {
                launchOnAndroid(context, "googlehome", "https://home.google.com", "auto", true, listOf("com.google.android.apps.chromecast.app"))
            }
            return RouteOutcome(true, true, "Opening Google Home. Tip: Add Home Assistant URL + Token inside Dost.ai for hands-free voice announcements to your Google Nest Mini!", speakReply = true)
        }
        val ghPlayM = Regex("^(?:play|stream)\\s+(.+?)\\s+on\\s+(?:google\\s*(?:home|dot|mini|nest)|speaker)$", RegexOption.IGNORE_CASE).find(norm)
        if (ghPlayM != null) {
            val song = ghPlayM.groupValues[1].trim()
            val spRes = FleetAndAiClient.callSpotifyWorker(prefs, "play", song, prefs.defaultSpeakerName)
            if (spRes != null) return RouteOutcome(true, false, spRes, speakReply = true)
            return RouteOutcome(true, false, "Add your Cloudflare Worker Spotify URL + Speaker name ('${prefs.defaultSpeakerName}') in Dost.ai settings to cast music directly to your Google Nest Mini!", speakReply = true)
        }

        // 13. Google Maps Navigation
        val navM = Regex("^(?:navigate|directions|route|take me)\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE).find(norm)
        if (navM != null) {
            val dest = navM.groupValues[1].trim()
            val mapIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + URLEncoder.encode(dest, "UTF-8"))).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            Handler(Looper.getMainLooper()).post {
                try {
                    context.startActivity(mapIntent)
                } catch (_: Exception) {
                    val webMap = Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=" + URLEncoder.encode(dest, "UTF-8"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(webMap)
                }
            }
            return RouteOutcome(true, true, "Starting navigation to $dest.", speakReply = true)
        }

        // 14. Instant Math Calculator
        val pctM = Regex("^(\\d+(?:\\.\\d+)?)\\s*%\\s*of\\s*(\\d+(?:\\.\\d+)?)$").find(q)
        if (pctM != null) {
            val a = pctM.groupValues[1].toDouble()
            val b = pctM.groupValues[2].toDouble()
            val ans = (a / 100.0) * b
            return RouteOutcome(true, false, "$a% of $b = $ans", speakReply = true)
        }
        val mathCandidate = q.replace(Regex("^(?:calculate|compute|what is|what's|=)\\s*"), "").trim()
        if (Regex("^[\\d\\s+\\-*/^().]+$").matches(mathCandidate) && Regex("[+\\-*/^]").containsMatchIn(mathCandidate)) {
            val valRes = evalMathSafe(mathCandidate)
            if (valRes != null) {
                val formatted = if (valRes % 1.0 == 0.0 && kotlin.math.abs(valRes) < 1e12) valRes.toLong().toString() else "%.4f".format(valRes).trimEnd('0').trimEnd('.')
                return RouteOutcome(true, false, "$mathCandidate = $formatted", speakReply = true)
            }
        }

        return null
    }

    private fun evalMathSafe(expr: String): Double? {
        return try {
            var pos = 0
            fun skipWs() { while (pos < expr.length && expr[pos].isWhitespace()) pos++ }
            lateinit var parseExpr: () -> Double
            fun parseFactor(): Double {
                skipWs()
                if (pos < expr.length && expr[pos] == '(') {
                    pos++
                    val v = parseExpr()
                    skipWs()
                    if (pos < expr.length && expr[pos] == ')') pos++
                    return v
                }
                if (pos < expr.length && expr[pos] == '-') { pos++; return -parseFactor() }
                if (pos < expr.length && expr[pos] == '+') { pos++; return parseFactor() }
                val start = pos
                while (pos < expr.length && (expr[pos].isDigit() || expr[pos] == '.')) pos++
                if (start == pos) throw IllegalArgumentException("bad num")
                var v = expr.substring(start, pos).toDouble()
                skipWs()
                if (pos < expr.length && expr[pos] == '^') { pos++; v = v.pow(parseFactor()) }
                return v
            }
            fun parseTerm(): Double {
                var v = parseFactor()
                while (true) {
                    skipWs()
                    if (pos < expr.length && expr[pos] == '*') { pos++; v *= parseFactor() }
                    else if (pos < expr.length && expr[pos] == '/') { pos++; v /= parseFactor() }
                    else break
                }
                return v
            }
            parseExpr = {
                var v = parseTerm()
                while (true) {
                    skipWs()
                    if (pos < expr.length && expr[pos] == '+') { pos++; v += parseTerm() }
                    else if (pos < expr.length && expr[pos] == '-') { pos++; v -= parseTerm() }
                    else break
                }
                v
            }
            val res = parseExpr()
            skipWs()
            if (pos == expr.length && res.isFinite()) res else null
        } catch (_: Exception) {
            null
        }
    }

    fun executeCommandSync(context: Context, rawText: String, prefs: Prefs): RouteOutcome {
        var cleaned = rawText
            .trim()
            .replace(Regex("^(?:hey|hi|ok|okay|hello)\\s+(?:dost|dosth|dust|dose|toast|boss)[,\\s:.-]*", RegexOption.IGNORE_CASE), "")
            .trim()
        if (cleaned.isEmpty()) return RouteOutcome(false, false, "")

        // Check self-learned custom spoken shortcut first!
        SelfLearningMemory.matchLearnedShortcut(context, cleaned)?.let { mapped ->
            cleaned = mapped
        }
        SelfLearningMemory.recordUsage(context, cleaned)

        handleDeviceUtilities(context, cleaned, prefs)?.let { return it }

        val spM = Regex("^(?:play\\s+(.+?)\\s+on\\s+spotify(?:\\s+on\\s+(.+))?|pause\\s+spotify|next\\s+track)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (spM != null) {
            val act = if (cleaned.startsWith("pause", true)) "pause" else if (cleaned.startsWith("next", true)) "next" else "play"
            val q = spM.groupValues[1].trim()
            val dev = spM.groupValues[2].trim()
            val spRes = FleetAndAiClient.callSpotifyWorker(prefs, act, q, dev)
            if (spRes != null) return RouteOutcome(true, false, spRes, speakReply = true)
        }

        val parsed = parse(cleaned) ?: return RouteOutcome(false, false, "")
        val resolvedUrl = if (parsed.app == "youtube" && parsed.action == "play" && parsed.query.isNotEmpty()) {
            FleetAndAiClient.resolveYoutubeWatchUrl(parsed.query, parsed.url)
        } else parsed.url

        var remoteDispatched = false
        if (parsed.target != "phone" && prefs.passphrase.isNotBlank()) {
            val payload = JSONObject().apply {
                put("type", "open_url")
                put("app", parsed.app)
                put("action", parsed.action)
                put("query", parsed.query)
                put("url", resolvedUrl)
                put("browser", parsed.browser)
                put("prefer_app", parsed.preferApp)
                put("target", parsed.target)
            }
            remoteDispatched = FleetAndAiClient.publishFleetCommand(prefs.email, prefs.passphrase, payload)
        }

        var localNote = ""
        var didLocal = false
        if (parsed.target in listOf("phone", "mobile", "android", "all")) {
            Handler(Looper.getMainLooper()).post {
                launchOnAndroid(context, parsed.app, resolvedUrl, parsed.browser, parsed.preferApp, parsed.packages)
            }
            didLocal = true
            localNote = "${parsed.label}: opening"
        }
        val summary = listOfNotNull(
            if (didLocal) localNote else null,
            if (remoteDispatched) "sent to ${parsed.target}" else null
        ).joinToString(" · ").ifEmpty { "Prepared ${parsed.label}" }

        return RouteOutcome(true, didLocal, summary, speakReply = true)
    }
}
