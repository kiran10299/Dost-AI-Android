package com.kiran.dostai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.URLEncoder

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
    val message: String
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
        raw = raw.replace(Regex("^(?:hey|hi|ok|okay|hello)\\s+(?:dost|dosth|dust|dose)[,\\s:.-]*", RegexOption.IGNORE_CASE), "").trim()
        val ql = raw.lowercase()

        var browser = "auto"
        if (Regex("\\b(?:in|using|via|with)\\s+(?:microsoft\\s+)?edge\\b", RegexOption.IGNORE_CASE).containsMatchIn(ql)) browser = "edge"
        else if (Regex("\\b(?:in|using|via|with)\\s+(?:google\\s+)?chrome\\b", RegexOption.IGNORE_CASE).containsMatchIn(ql)) browser = "chrome"

        var target = "phone"
        val tgtM = Regex("\\bon\\s+(all|every\\s*device|phone|mobile|android|pc|laptop|desktop|windows|mac|linux|[a-z0-9._-]{2,20})\\s*$", RegexOption.IGNORE_CASE).find(ql)
        if (tgtM != null) {
            target = tgtM.groupValues[1].lowercase().replace(Regex("^every\\s*device$"), "all")
        }

        // Reverse phrasing: "play india got latent on netflix"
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

        // Generic installed app opener: e.g. "open camera", "open settings", "open instagram"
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

        // Browser fallback (Chrome / Edge / Default)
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

    fun executeCommandSync(context: Context, rawText: String, prefs: Prefs): RouteOutcome {
        val cleaned = rawText.trim()
        val spM = Regex("^(?:play\\s+(.+?)\\s+on\\s+spotify(?:\\s+on\\s+(.+))?|pause\\s+spotify|next\\s+track)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (spM != null) {
            val act = if (cleaned.startsWith("pause", true)) "pause" else if (cleaned.startsWith("next", true)) "next" else "play"
            val q = spM.groupValues[1].trim()
            val dev = spM.groupValues[2].trim()
            val spRes = FleetAndAiClient.callSpotifyWorker(prefs, act, q, dev)
            if (spRes != null) return RouteOutcome(true, false, spRes)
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
            localNote = "${parsed.label}: launched locally"
        }
        val summary = listOfNotNull(
            if (didLocal) localNote else null,
            if (remoteDispatched) "dispatched to ${parsed.target}" else null
        ).joinToString(" · ").ifEmpty { "Prepared ${parsed.label}" }

        return RouteOutcome(true, didLocal, summary)
    }
}
