package com.kiran.dostai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Collections

object FleetAndAiClient {

    private val history: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())

    fun deriveFleetTopic(email: String, passphrase: String): String {
        val normEmail = email.trim().lowercase().ifEmpty { "kiran10299@gmail.com" }
        val normPass = passphrase.trim()
        val raw = "dost-fleet-v1:$normEmail:$normPass".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "dost_fleet_" + hex.take(24)
    }

    fun publishFleetCommand(email: String, passphrase: String, payload: JSONObject): Boolean {
        if (passphrase.isBlank()) return false
        return try {
            val topic = deriveFleetTopic(email, passphrase)
            val conn = (URL("https://ntfy.sh/$topic").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Title", "Dost.ai Fleet")
            }
            payload.put("ts", System.currentTimeMillis())
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (_: Exception) {
            false
        }
    }

    private fun httpGetText(urlStr: String, timeoutMs: Int = 5000): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "DostAI-Android/1.15")
            }
            val code = conn.responseCode
            val txt = if (code in 200..299) {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } else null
            conn.disconnect()
            txt
        } catch (_: Exception) {
            null
        }
    }

    fun resolveYoutubeWatchUrl(query: String, fallbackSearchUrl: String): String {
        if (query.isBlank()) return fallbackSearchUrl
        val html = httpGetText("https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8"), 4500)
            ?: return fallbackSearchUrl
        val m = Regex("\"videoId\"\\s*:\\s*\"([a-zA-Z0-9_-]{11})\"").find(html)
        return if (m != null) "https://www.youtube.com/watch?v=${m.groupValues[1]}" else fallbackSearchUrl
    }

    fun callSpotifyWorker(prefs: Prefs, action: String, query: String, deviceName: String): String? {
        val base = prefs.workerUrl.trim().trimEnd('/')
        if (!base.startsWith("http")) return null
        return try {
            val conn = (URL("$base/api/spotify").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 9000
                readTimeout = 9000
                setRequestProperty("Content-Type", "application/json")
            }
            val body = JSONObject().apply {
                put("spotify_action", action)
                put("query", query)
                put("device_name", deviceName)
                put("pin", prefs.passphrase)
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText() ?: ""
            conn.disconnect()
            if (code in 200..299) {
                val res = JSONObject(text)
                if (res.optBoolean("ok", false)) {
                    val title = res.optString("title", query.ifEmpty { action })
                    val dev = res.optString("device", "Spotify Device")
                    return "Spotify $action: $title on $dev"
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    fun announceOnGoogleHomeHa(prefs: Prefs, message: String): Boolean {
        val base = prefs.homeAssistantUrl.trim().trimEnd('/')
        val tok = prefs.homeAssistantToken.trim()
        if (!base.startsWith("http") || tok.isBlank()) return false
        return try {
            val conn = (URL("$base/api/services/tts/google_translate_say").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $tok")
            }
            val payload = JSONObject()
                .put("entity_id", "media_player.all")
                .put("message", message)
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (_: Exception) {
            false
        }
    }

    private fun tryZeroKeyLiveTools(prompt: String): String? {
        val q = prompt.trim()
        val ql = q.lowercase()

        if (Regex("\\b(weather|temperature|forecast|rain|humidity)\\b").containsMatchIn(ql)) {
            val cityM = Regex("(?:in|at|for)\\s+([a-zA-Z\\s.-]{2,30})").find(q)
            val city = cityM?.groupValues?.get(1)?.trim() ?: "Bengaluru"
            val geoRaw = httpGetText("https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(city, "UTF-8")}&count=1&language=en&format=json")
            if (geoRaw != null) {
                val loc = JSONObject(geoRaw).optJSONArray("results")?.optJSONObject(0)
                if (loc != null) {
                    val lat = loc.optDouble("latitude")
                    val lon = loc.optDouble("longitude")
                    val name = loc.optString("name", city)
                    val fcRaw = httpGetText("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,apparent_temperature,wind_speed_10m&timezone=auto")
                    val cur = if (fcRaw != null) JSONObject(fcRaw).optJSONObject("current") else null
                    if (cur != null) {
                        return "Weather in $name: ${cur.optDouble("temperature_2m")}°C (feels like ${cur.optDouble("apparent_temperature")}°C), humidity ${cur.optInt("relative_humidity_2m")}%, wind ${cur.optDouble("wind_speed_10m")} km/h."
                    }
                }
            }
        }

        val fxM = Regex("(?:convert\\s+)?(\\d+(?:\\.\\d+)?)?\\s*([a-zA-Z]{3})\\s+(?:to|in)\\s+([a-zA-Z]{3})", RegexOption.IGNORE_CASE).find(q)
        if (fxM != null && Regex("\\b(convert|usd|inr|eur|gbp|jpy|rate)\\b").containsMatchIn(ql)) {
            val amt = fxM.groupValues[1].ifBlank { "1" }
            val from = fxM.groupValues[2].uppercase()
            val to = fxM.groupValues[3].uppercase()
            val fxRaw = httpGetText("https://api.frankfurter.app/latest?amount=$amt&from=$from&to=$to")
            val valOut = if (fxRaw != null) JSONObject(fxRaw).optJSONObject("rates")?.optDouble(to, Double.NaN) else null
            if (valOut != null && !valOut.isNaN()) {
                return "$amt $from = %.2f $to".format(valOut)
            }
        }

        if (Regex("\\b(bitcoin|btc|ethereum|eth|crypto)\\b").containsMatchIn(ql)) {
            val cg = httpGetText("https://api.coingecko.com/api/v3/simple/price?ids=bitcoin,ethereum&vs_currencies=usd,inr")
            val btc = if (cg != null) JSONObject(cg).optJSONObject("bitcoin") else null
            if (btc != null) {
                return "Bitcoin: $${btc.optLong("usd")} / ₹${btc.optLong("inr")}."
            }
        }

        val defM = Regex("^define\\s+([a-zA-Z-]+)$", RegexOption.IGNORE_CASE).find(q)
        if (defM != null) {
            val word = defM.groupValues[1]
            val dRaw = httpGetText("https://api.dictionaryapi.dev/api/v2/entries/en/${URLEncoder.encode(word, "UTF-8")}")
            if (dRaw != null) {
                val meaning = JSONArray(dRaw).optJSONObject(0)
                    ?.optJSONArray("meanings")?.optJSONObject(0)
                    ?.optJSONArray("definitions")?.optJSONObject(0)
                    ?.optString("definition", "")
                if (!meaning.isNullOrBlank()) return "$word: $meaning"
            }
        }

        if (Regex("\\b(tech news|headlines|hacker news)\\b").containsMatchIn(ql)) {
            val idsRaw = httpGetText("https://hacker-news.firebaseio.com/v0/topstories.json")
            if (idsRaw != null) {
                val arr = JSONArray(idsRaw)
                val titles = mutableListOf<String>()
                for (idx in 0 until minOf(3, arr.length())) {
                    val itemRaw = httpGetText("https://hacker-news.firebaseio.com/v0/item/${arr.getInt(idx)}.json", 3000)
                    val title = if (itemRaw != null) JSONObject(itemRaw).optString("title", "") else ""
                    if (title.isNotBlank()) titles.add("${idx + 1}. $title")
                }
                if (titles.isNotEmpty()) return "Top Tech Headlines:\n" + titles.joinToString("\n")
            }
        }

        return null
    }

    private fun tryKnowledgeFallback(prompt: String): String? {
        val cleaned = prompt
            .replace(Regex("^(?:who is|who was|what is|what are|what was|explain|tell me about|where is)\\s+", RegexOption.IGNORE_CASE), "")
            .trim('?', '.', '!', ' ')
        if (cleaned.length < 2) return null

        val ddgRaw = httpGetText("https://api.duckduckgo.com/?q=${URLEncoder.encode(cleaned, "UTF-8")}&format=json&no_html=1&skip_disambig=1")
        if (ddgRaw != null) {
            val obj = JSONObject(ddgRaw)
            val ans = obj.optString("AbstractText", "").ifBlank { obj.optString("Answer", "") }
            if (ans.isNotBlank()) return ans.take(420)
        }

        val srRaw = httpGetText("https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=${URLEncoder.encode(cleaned, "UTF-8")}&srlimit=1&format=json")
        if (srRaw != null) {
            val title = JSONObject(srRaw).optJSONObject("query")?.optJSONArray("search")?.optJSONObject(0)?.optString("title", "")
            if (!title.isNullOrBlank()) {
                val sumRaw = httpGetText("https://en.wikipedia.org/api/rest_v1/page/summary/${URLEncoder.encode(title.replace(" ", "_"), "UTF-8")}")
                val extract = if (sumRaw != null) JSONObject(sumRaw).optString("extract", "") else ""
                if (extract.isNotBlank()) return extract.take(420)
            }
        }
        return null
    }

    private fun recordTurn(user: String, reply: String) {
        history.add("user" to user.take(400))
        history.add("assistant" to reply.take(500))
        while (history.size > 12) history.removeAt(0)
    }

    fun askSmartAssistant(context: Context, prompt: String, prefs: Prefs): String {
        SelfLearningMemory.extractAndLearn(context, prompt)

        tryZeroKeyLiveTools(prompt)?.let { ans ->
            recordTurn(prompt, ans)
            return ans
        }

        val key = prefs.apiKey.trim()
        val worker = prefs.workerUrl.trim().trimEnd('/')
        val memBlock = SelfLearningMemory.buildMemoryPromptBlock(context)
        val sys = buildString {
            append("You are Dost.ai OS, Kiran Shivakumar's intelligent, self-learning Android AI assistant. Answer clearly and concisely in 1-4 spoken sentences unless detailed steps are requested.\n")
            if (memBlock.isNotBlank()) append(memBlock)
        }

        if (key.startsWith("gsk_") || key.startsWith("sk-")) {
            val ans = callOpenAiCompat(prompt, key, sys)
            if (ans != null) {
                recordTurn(prompt, ans)
                return ans
            }
        }

        if (key.startsWith("AIza")) {
            val ans = callGemini(prompt, key, sys)
            if (ans != null) {
                recordTurn(prompt, ans)
                return ans
            }
        }

        if (worker.startsWith("http")) {
            val ans = callWorker(prompt, worker)
            if (ans != null) {
                recordTurn(prompt, ans)
                return ans
            }
        }

        val ql = prompt.lowercase().trim()
        if (Regex("^(?:hi|hello|hey|good morning|good afternoon|good evening|how are you|who are you)\\b").containsMatchIn(ql)) {
            return "Hey Kiran! I'm Dost, your self-learning assistant. I can set alarms, adjust brightness or volume, lock your screen, call or email contacts, control your Google Home speaker, and open any app!"
        }

        tryKnowledgeFallback(prompt)?.let { ans ->
            recordTurn(prompt, ans)
            return ans
        }

        return "I couldn't find an instant web summary for that. Add a free Groq (gsk_...) or Gemini (AIza...) key inside the Dost.ai app for full AI conversation!"
    }

    private fun postVisionJson(
        endpoint: String,
        payload: org.json.JSONObject,
        extraHeaders: Map<String, String> = emptyMap()
    ): Pair<Int, String> {
        return try {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 25000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "DostAI-Android/1.15")
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            code to body
        } catch (e: Exception) {
            -1 to (e.message ?: "Network error")
        }
    }

    fun askVisionAssistant(
        context: Context,
        prompt: String,
        imageDataUrl: String,
        prefs: Prefs
    ): String {
        val q = prompt.trim().ifEmpty {
            "Inspect this image concisely. Read any visible text, identify objects or circuit/UI details, and answer clearly."
        }
        val base64Data = imageDataUrl.substringAfter("base64,", "").trim()
        if (base64Data.isEmpty()) {
            return "Could not capture image bytes for vision analysis."
        }
        val mimeType = if (imageDataUrl.startsWith("data:image/png", ignoreCase = true)) {
            "image/png"
        } else {
            "image/jpeg"
        }

        val key = prefs.apiKey.trim()
        if (key.isNotEmpty()) {
            if (key.startsWith("AIza")) {
                val payload = org.json.JSONObject().apply {
                    put("contents", org.json.JSONArray().put(org.json.JSONObject().apply {
                        put("parts", org.json.JSONArray().apply {
                            put(org.json.JSONObject().put("text", q))
                            put(org.json.JSONObject().put("inlineData", org.json.JSONObject().apply {
                                put("mimeType", mimeType)
                                put("data", base64Data)
                            }))
                        })
                    }))
                }
                for (gemModel in listOf("gemini-2.5-flash", "gemini-2.0-flash")) {
                    val url = "https://generativelanguage.googleapis.com/v1beta/models/${gemModel}:generateContent?key=${java.net.URLEncoder.encode(key, "UTF-8")}"
                    val (code, raw) = postVisionJson(url, payload)
                    if (code in 200..299) {
                        val reply = runCatching {
                            org.json.JSONObject(raw)
                                .getJSONArray("candidates")
                                .getJSONObject(0)
                                .getJSONObject("content")
                                .getJSONArray("parts")
                                .getJSONObject(0)
                                .optString("text", "")
                                .trim()
                        }.getOrDefault("")
                        if (reply.isNotEmpty()) return reply
                    }
                }
            } else if (key.startsWith("gsk_") || key.startsWith("sk-")) {
                val (endpoint, candidateModels) = when {
                    key.startsWith("gsk_") -> "https://api.groq.com/openai/v1/chat/completions" to listOf(
                        "meta-llama/llama-4-scout-17b-16e-instruct",
                        "meta-llama/llama-4-maverick-17b-128e-instruct"
                    )
                    key.startsWith("sk-or-") -> "https://openrouter.ai/api/v1/chat/completions" to listOf("google/gemini-2.0-flash-exp:free")
                    else -> "https://api.openai.com/v1/chat/completions" to listOf("gpt-4o-mini")
                }
                val contentArr = org.json.JSONArray().apply {
                    put(org.json.JSONObject().apply {
                        put("type", "text")
                        put("text", q)
                    })
                    put(org.json.JSONObject().apply {
                        put("type", "image_url")
                        put("image_url", org.json.JSONObject().put("url", imageDataUrl))
                    })
                }
                for (model in candidateModels) {
                    val payload = org.json.JSONObject().apply {
                        put("model", model)
                        put("max_tokens", 500)
                        put("messages", org.json.JSONArray().put(org.json.JSONObject().apply {
                            put("role", "user")
                            put("content", contentArr)
                        }))
                    }
                    val (code, raw) = postVisionJson(endpoint, payload, mapOf("Authorization" to "Bearer $key"))
                    if (code in 200..299) {
                        val reply = runCatching {
                            org.json.JSONObject(raw)
                                .getJSONArray("choices")
                                .getJSONObject(0)
                                .getJSONObject("message")
                                .optString("content", "")
                                .trim()
                        }.getOrDefault("")
                        if (reply.isNotEmpty()) return reply
                    }
                }
            }
        }

        val workerEndpoint = prefs.workerUrl.trim().trimEnd('/')
        if (workerEndpoint.startsWith("http")) {
            val payload = org.json.JSONObject().apply {
                put("message", q)
                put("image", org.json.JSONObject().apply {
                    put("name", "android-cam.jpg")
                    put("mimeType", mimeType)
                    put("dataUrl", imageDataUrl)
                })
            }
            val headers = if (prefs.passphrase.isNotBlank()) {
                mapOf("X-Dost-Pin" to prefs.passphrase)
            } else {
                emptyMap()
            }
            val (code, raw) = postVisionJson(workerEndpoint, payload, headers)
            if (code in 200..299) {
                val parsed = runCatching { org.json.JSONObject(raw) }.getOrNull()
                if (parsed != null) {
                    val steps = parsed.optJSONArray("agent_steps")
                    if (steps != null && steps.length() > 0) {
                        var hasVisionStep = false
                        for (i in 0 until steps.length()) {
                            val toolName = steps.optJSONObject(i)?.optString("tool", "") ?: ""
                            if (toolName.contains("vision", ignoreCase = true)) {
                                hasVisionStep = true
                                break
                            }
                        }
                        if (!hasVisionStep) {
                            return "Your Cloudflare Worker is still running v2.0 (text-only), so it cannot see camera photos yet. Paste the latest dost-proxy-worker.js (v2.2) into Cloudflare Dashboard and tap Deploy, or enter a free Gemini/Groq API key inside Dost.ai Setup."
                        }
                    }
                    val reply = parsed.optString("reply_markdown", "")
                        .ifEmpty { parsed.optString("reply", "") }
                        .ifEmpty { parsed.optString("text", "") }
                        .ifEmpty { parsed.optString("answer", "") }
                        .ifEmpty { parsed.optString("response", "") }
                        .ifEmpty {
                            parsed.optJSONArray("candidates")?.optJSONObject(0)
                                ?.optJSONObject("content")?.optJSONArray("parts")
                                ?.optJSONObject(0)?.optString("text", "") ?: ""
                        }
                        .ifEmpty {
                            parsed.optJSONArray("choices")?.optJSONObject(0)
                                ?.optJSONObject("message")?.optString("content", "") ?: ""
                        }
                        .trim()
                    if (reply.isNotEmpty()) return reply
                }
            }
        }

        return "Camera photo captured (${mimeType}), but vision analysis could not reach Gemini, Groq, or your Cloudflare Worker. Check your internet connection or API key inside Dost.ai Setup."
    }

    private fun discoverGroqModel(key: String): String? {
        return try {
            val conn = (URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Authorization", "Bearer $key")
            }
            val raw = if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().readText() else null
            conn.disconnect()
            if (raw == null) return null
            val data = JSONObject(raw).optJSONArray("data") ?: return null
            val ids = (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id") }
                .filter { id -> !Regex("whisper|tts|guard|embed|audio|moderation", RegexOption.IGNORE_CASE).containsMatchIn(id) }
            val pref = listOf("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3", "llama-3.3-70b-versatile", "llama-3.1-8b-instant")
            pref.firstOrNull { p -> ids.any { it == p || it.startsWith(p) } }?.let { p ->
                ids.first { it == p || it.startsWith(p) }
            } ?: ids.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun callOpenAiCompat(prompt: String, key: String, sys: String): String? {
        return try {
            val isOr = key.startsWith("sk-or-")
            val isGroq = key.startsWith("gsk_")
            val ep = if (isOr) "https://openrouter.ai/api/v1/chat/completions"
            else if (isGroq) "https://api.groq.com/openai/v1/chat/completions"
            else "https://api.openai.com/v1/chat/completions"

            var mdl = if (isOr) "meta-llama/llama-3.3-70b-instruct:free"
            else if (isGroq) "openai/gpt-oss-120b"
            else "gpt-4o-mini"

            fun post(modelId: String): Pair<Int, String> {
                val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", sys))
                history.takeLast(8).forEach { (r, c) -> msgs.put(JSONObject().put("role", r).put("content", c)) }
                msgs.put(JSONObject().put("role", "user").put("content", prompt))
                val body = JSONObject().put("model", modelId).put("messages", msgs).put("max_completion_tokens", 1024)
                if (isGroq && Regex("gpt-oss|qwen", RegexOption.IGNORE_CASE).containsMatchIn(modelId)) {
                    body.put("reasoning_effort", "low")
                }
                val conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $key")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val txt = stream?.bufferedReader()?.readText() ?: ""
                conn.disconnect()
                return code to txt
            }

            var (code, text) = post(mdl)
            if (code !in 200..299 && isGroq) {
                discoverGroqModel(key)?.let { live ->
                    mdl = live
                    val retry = post(mdl)
                    code = retry.first
                    text = retry.second
                }
            }
            if (code !in 200..299) return null
            val msg = JSONObject(text).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            msg?.optString("content", "")?.ifBlank { msg.optString("reasoning", "") }?.trim()?.ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    private fun callGemini(prompt: String, key: String, sys: String): String? {
        return try {
            val ep = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${URLEncoder.encode(key, "UTF-8")}"
            val contents = JSONArray()
            history.takeLast(8).forEach { (r, c) ->
                contents.put(JSONObject().put("role", if (r == "assistant") "model" else "user").put("parts", JSONArray().put(JSONObject().put("text", c))))
            }
            contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt))))
            val body = JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
                put("contents", contents)
            }
            val conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Content-Type", "application/json")
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText() ?: ""
            conn.disconnect()
            if (code !in 200..299) return null
            val parts = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            parts?.optJSONObject(0)?.optString("text", "")?.trim()?.ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    private fun callWorker(prompt: String, worker: String): String? {
        return try {
            val conn = (URL(worker).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Content-Type", "application/json")
            }
            val body = JSONObject().put("message", prompt)
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText() ?: ""
            conn.disconnect()
            if (code !in 200..299) return null
            JSONObject(text).optString("reply_markdown", text).trim().ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    fun syncMemoryVault(context: Context, prefs: Prefs): String {
        val base = prefs.workerUrl.trim().trimEnd('/')
        val pass = prefs.passphrase.trim()
        if (!base.startsWith("http")) {
            return "Set your Cloudflare Worker URL in Dost.ai settings first."
        }
        if (pass.isBlank()) {
            return "Set your Fleet Sync Passphrase in Dost.ai settings first."
        }
        return try {
            val topic = deriveFleetTopic(prefs.email, pass)
            val endpoint = if (base.contains("/api/")) base else "$base/api/sync"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 9000
                readTimeout = 9000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "DostAI-Android/1.15")
            }
            val payload = JSONObject().apply {
                put("sync_action", "merge")
                put("topic", topic)
                put("pin", pass)
                put("memories", SelfLearningMemory.exportMemoriesJson(context))
                put("shortcuts", SelfLearningMemory.exportShortcutsJson(context))
                put("vision_logs", SelfLearningMemory.getVisionLogsJson(context))
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.readText() ?: ""
            conn.disconnect()
            val res = JSONObject(text)
            if (code in 200..299 && res.optBoolean("ok", false)) {
                val (mCnt, sCnt) = SelfLearningMemory.mergeFromCloudJson(
                    context,
                    res.optJSONArray("memories"),
                    res.optJSONObject("shortcuts")
                )
                val vCnt = SelfLearningMemory.mergeVisionLogsFromCloud(context, res.optJSONArray("vision_logs"))
                val storage = if (res.optString("storage") == "cloudflare_kv") "Cloudflare KV" else "Edge Cache"
                "Synced $mCnt memories, $sCnt shortcuts & $vCnt vision logs ($storage)."
            } else {
                res.optString("error", "Cloud sync returned HTTP $code")
            }
        } catch (e: Exception) {
            "Cloud sync failed: ${e.message ?: "network error"}"
        }
    }

    fun syncMemoryVaultAsync(context: Context, prefs: Prefs) {
        if (prefs.workerUrl.trim().startsWith("http") && prefs.passphrase.isNotBlank()) {
            Thread { syncMemoryVault(context.applicationContext, prefs) }.start()
        }
    }

    fun buildMorningBriefing(context: Context): String {
        val weather = tryZeroKeyLiveTools("weather in Bengaluru") ?: "Weather unavailable offline."
        val bm = context.getSystemService(android.os.BatteryManager::class.java)
        val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val memCount = SelfLearningMemory.getMemoryCount(context)
        val headlines = tryZeroKeyLiveTools("hacker news")
            ?.lineSequence()?.drop(1)?.take(2)?.joinToString(" | ")
            ?: "Ask me for live AI or PC control."
        val batText = if (pct >= 0) "Battery $pct%." else ""
        return "Good morning Kiran! $weather $batText You have $memCount saved memory items synced with your Web Vault. Top tech headlines: $headlines"
    }
}
