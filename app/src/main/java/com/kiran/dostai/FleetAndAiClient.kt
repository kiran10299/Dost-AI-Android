package com.kiran.dostai

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

object FleetAndAiClient {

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

    fun resolveYoutubeWatchUrl(query: String, fallbackSearchUrl: String): String {
        if (query.isBlank()) return fallbackSearchUrl
        return try {
            val qUrl = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8")
            val conn = (URL(qUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 4500
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            val html = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use {
                val buf = CharArray(200000)
                val n = it.read(buf)
                if (n > 0) String(buf, 0, n) else ""
            }
            conn.disconnect()
            val m = Regex("\"videoId\"\\s*:\\s*\"([a-zA-Z0-9_-]{11})\"").find(html)
            if (m != null) "https://www.youtube.com/watch?v=${m.groupValues[1]}" else fallbackSearchUrl
        } catch (_: Exception) {
            fallbackSearchUrl
        }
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

    fun askAi(prompt: String, prefs: Prefs): String {
        val key = prefs.apiKey.trim()
        val worker = prefs.workerUrl.trim().trimEnd('/')
        val sys = "You are Dost.ai OS, Kiran Shivakumar's concise, capable Android personal assistant. Reply in 1-3 short spoken sentences unless code or steps are asked."

        if (key.startsWith("gsk_") || key.startsWith("sk-")) {
            return try {
                val isOr = key.startsWith("sk-or-")
                val ep = if (isOr) "https://openrouter.ai/api/v1/chat/completions"
                else if (key.startsWith("gsk_")) "https://api.groq.com/openai/v1/chat/completions"
                else "https://api.openai.com/v1/chat/completions"
                val mdl = if (isOr) "meta-llama/llama-3.3-70b-instruct:free"
                else if (key.startsWith("gsk_")) "openai/gpt-oss-120b"
                else "gpt-4o-mini"

                val msgs = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", sys))
                    .put(JSONObject().put("role", "user").put("content", prompt))
                val body = JSONObject().put("model", mdl).put("messages", msgs).put("max_completion_tokens", 1024)
                if (key.startsWith("gsk_")) body.put("reasoning_effort", "low")

                val conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $key")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
                conn.disconnect()
                val msg = JSONObject(text).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                val ans = msg?.optString("content", "")?.ifBlank { msg.optString("reasoning", "") } ?: ""
                ans.ifBlank { "No answer returned." }
            } catch (e: Exception) {
                "AI request failed: ${e.message}"
            }
        }

        if (key.startsWith("AIza")) {
            return try {
                val ep = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=${URLEncoder.encode(key, "UTF-8")}"
                val body = JSONObject().apply {
                    put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
                    put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                }
                val conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                    setRequestProperty("Content-Type", "application/json")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
                val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
                conn.disconnect()
                val parts = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                parts?.optJSONObject(0)?.optString("text", "")?.ifBlank { "No Gemini response." } ?: "No Gemini response."
            } catch (e: Exception) {
                "Gemini failed: ${e.message}"
            }
        }

        if (worker.startsWith("http")) {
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
                val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
                conn.disconnect()
                JSONObject(text).optString("reply_markdown", text).ifBlank { "No response." }
            } catch (e: Exception) {
                "Worker error: ${e.message}"
            }
        }

        return "Add your Groq, Gemini, or Cloudflare Worker URL inside the Dost.ai app settings for full AI answers — app & device commands work right now!"
    }
}
