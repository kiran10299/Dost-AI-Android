package com.kiran.dostai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object SelfLearningMemory {

    private const val SP_NAME = "dost_self_learning"
    private const val KEY_MEMORIES = "memories_json"
    private const val KEY_SHORTCUTS = "shortcuts_json"
    private const val KEY_USAGE = "usage_json"
    private const val KEY_VISION_LOGS = "vision_logs_json"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)

    fun saveFact(ctx: Context, topic: String, content: String) {
        val sp = prefs(ctx)
        val arr = try { JSONArray(sp.getString(KEY_MEMORIES, "[]")) } catch (_: Exception) { JSONArray() }
        val cleanContent = content.trim()
        if (cleanContent.length < 2) return

        // Deduplicate matching content
        val next = JSONArray()
        next.put(
            JSONObject()
                .put("topic", topic.trim().ifEmpty { "Note" })
                .put("content", cleanContent)
                .put("ts", System.currentTimeMillis())
        )
        for (i in 0 until minOf(arr.length(), 40)) {
            val item = arr.optJSONObject(i) ?: continue
            if (!item.optString("content").equals(cleanContent, ignoreCase = true)) {
                next.put(item)
            }
        }
        sp.edit().putString(KEY_MEMORIES, next.toString()).apply()
    }

    fun saveShortcut(ctx: Context, triggerPhrase: String, actionCommand: String) {
        val sp = prefs(ctx)
        val obj = try { JSONObject(sp.getString(KEY_SHORTCUTS, "{}")) } catch (_: Exception) { JSONObject() }
        val key = triggerPhrase.trim().lowercase()
        if (key.length >= 2 && actionCommand.trim().isNotEmpty()) {
            obj.put(key, actionCommand.trim())
            sp.edit().putString(KEY_SHORTCUTS, obj.toString()).apply()
        }
    }

    fun matchLearnedShortcut(ctx: Context, spoken: String): String? {
        val sp = prefs(ctx)
        val obj = try { JSONObject(sp.getString(KEY_SHORTCUTS, "{}")) } catch (_: Exception) { return null }
        val key = spoken.trim().lowercase()
        return if (obj.has(key)) obj.optString(key).ifBlank { null } else null
    }

    fun extractAndLearn(ctx: Context, rawText: String): String? {
        val s = rawText.trim()
        // Explicit custom shortcut: "whenever I say <trigger> do <action>" or "when I say <trigger>, <action>"
        val scM = Regex("^(?:whenever|when)\\s+i\\s+say\\s+[\"']?(.+?)[\"']?\\s+(?:do|then|run|open|call|play)\\s+(.+)$", RegexOption.IGNORE_CASE).find(s)
        if (scM != null) {
            val trig = scM.groupValues[1].trim()
            val act = scM.groupValues[2].trim()
            saveShortcut(ctx, trig, act)
            return "Learned! Whenever you say \"$trig\", I will execute \"$act\"."
        }

        // Explicit memory: "remember that ..." / "remember my ..."
        val remM = Regex("^(?:remember(?:\\s+that)?|keep in mind(?:\\s+that)?|note that|save note)\\s+(.+)$", RegexOption.IGNORE_CASE).find(s)
        if (remM != null) {
            val fact = remM.groupValues[1].trim()
            saveFact(ctx, "Saved Note", fact)
            return "Remembered: $fact"
        }

        // Implicit passive learning during normal conversation ("my brother's number...", "I prefer...", "my home city is...")
        val implicitPatterns = listOf(
            "Personal" to Regex("\\b(?:my name is|call me|i live in|my home city is|i work at|my birthday is|i prefer|my favorite|my favourite)\\s+.+", RegexOption.IGNORE_CASE)
        )
        for ((topic, rx) in implicitPatterns) {
            if (rx.containsMatchIn(s) && s.length in 8..160) {
                saveFact(ctx, topic, s)
            }
        }
        return null
    }

    fun forget(ctx: Context, query: String): Int {
        val sp = prefs(ctx)
        val ql = query.trim().lowercase()
        val arr = try { JSONArray(sp.getString(KEY_MEMORIES, "[]")) } catch (_: Exception) { JSONArray() }
        val kept = JSONArray()
        var removed = 0
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val c = it.optString("content", "")
            val t = it.optString("topic", "")
            if (ql == "everything" || c.lowercase().contains(ql) || t.lowercase().contains(ql)) {
                removed++
            } else {
                kept.put(it)
            }
        }
        sp.edit().putString(KEY_MEMORIES, kept.toString()).apply()
        return removed
    }

    fun getMemoryCount(ctx: Context): Int {
        return try { JSONArray(prefs(ctx).getString(KEY_MEMORIES, "[]")).length() } catch (_: Exception) { 0 }
    }

    fun exportMemoriesJson(ctx: Context): JSONArray {
        return try { JSONArray(prefs(ctx).getString(KEY_MEMORIES, "[]")) } catch (_: Exception) { JSONArray() }
    }

    fun exportShortcutsJson(ctx: Context): JSONObject {
        return try { JSONObject(prefs(ctx).getString(KEY_SHORTCUTS, "{}")) } catch (_: Exception) { JSONObject() }
    }

    fun mergeFromCloudJson(ctx: Context, remoteMemories: JSONArray?, remoteShortcuts: JSONObject?): Pair<Int, Int> {
        val sp = prefs(ctx)
        val localMem = exportMemoriesJson(ctx)
        val byContent = linkedMapOf<String, JSONObject>()

        fun absorb(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val content = obj.optString("content", "").trim()
                if (content.length < 2) continue
                val sig = content.lowercase()
                val ts = obj.optLong("ts", System.currentTimeMillis())
                val prev = byContent[sig]
                if (prev == null || ts >= prev.optLong("ts", 0L)) {
                    val norm = JSONObject()
                        .put("topic", obj.optString("topic", "Note").ifBlank { "Note" })
                        .put("content", content)
                        .put("ts", ts)
                    byContent[sig] = norm
                }
            }
        }
        absorb(localMem)
        absorb(remoteMemories)

        val sorted = byContent.values.sortedByDescending { it.optLong("ts", 0L) }.take(50)
        val mergedMem = JSONArray()
        sorted.forEach { mergedMem.put(it) }

        val mergedSc = exportShortcutsJson(ctx)
        if (remoteShortcuts != null) {
            val keys = remoteShortcuts.keys()
            while (keys.hasNext()) {
                val k = keys.next().trim().lowercase()
                val v = remoteShortcuts.optString(k, "").trim()
                if (k.length >= 2 && v.isNotEmpty()) mergedSc.put(k, v)
            }
        }

        sp.edit()
            .putString(KEY_MEMORIES, mergedMem.toString())
            .putString(KEY_SHORTCUTS, mergedSc.toString())
            .apply()
        return mergedMem.length() to mergedSc.length()
    }

    fun getSummaryList(ctx: Context): String {
        val sp = prefs(ctx)
        val arr = try { JSONArray(sp.getString(KEY_MEMORIES, "[]")) } catch (_: Exception) { JSONArray() }
        val lines = mutableListOf<String>()
        for (i in 0 until minOf(8, arr.length())) {
            val obj = arr.optJSONObject(i) ?: continue
            lines.add("• ${obj.optString("content")}")
        }
        val sc = try { JSONObject(sp.getString(KEY_SHORTCUTS, "{}")) } catch (_: Exception) { JSONObject() }
        val keys = sc.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            lines.add("• Shortcut \"$k\" -> \"${sc.optString(k)}\"")
        }
        return if (lines.isEmpty()) "I haven't saved custom memories yet. Say \"Remember that ...\" or \"Whenever I say ... do ...\"!" else lines.joinToString("\n")
    }

    fun buildMemoryPromptBlock(ctx: Context): String {
        val sp = prefs(ctx)
        val arr = try { JSONArray(sp.getString(KEY_MEMORIES, "[]")) } catch (_: Exception) { JSONArray() }
        if (arr.length() == 0) return ""
        val sb = StringBuilder("Learned user facts & preferences:\n")
        for (i in 0 until minOf(8, arr.length())) {
            val o = arr.optJSONObject(i) ?: continue
            sb.append("- ").append(o.optString("content")).append("\n")
        }
        return sb.toString()
    }

    fun recordUsage(ctx: Context, cmd: String) {
        val key = cmd.trim()
        if (key.length < 3 || key.length > 42) return
        val sp = prefs(ctx)
        val obj = try { JSONObject(sp.getString(KEY_USAGE, "{}")) } catch (_: Exception) { JSONObject() }
        obj.put(key, obj.optInt(key, 0) + 1)
        sp.edit().putString(KEY_USAGE, obj.toString()).apply()
    }

    fun saveVisionLog(ctx: Context, name: String, prompt: String, reply: String, thumbDataUrl: String) {
        val sp = prefs(ctx)
        val arr = getVisionLogsJson(ctx)
        val entry = JSONObject()
            .put("id", "vl-${System.currentTimeMillis()}")
            .put("name", name.ifBlank { "android-cam.jpg" }.take(64))
            .put("prompt", prompt.trim().take(240))
            .put("reply", reply.trim().take(900))
            .put("thumbDataUrl", thumbDataUrl.take(45000))
            .put("source", "Android")
            .put("ts", System.currentTimeMillis())
        val next = JSONArray().put(entry)
        for (i in 0 until minOf(arr.length(), 19)) {
            arr.optJSONObject(i)?.let { next.put(it) }
        }
        sp.edit().putString(KEY_VISION_LOGS, next.toString()).apply()
    }

    fun getVisionLogsJson(ctx: Context): JSONArray {
        return try { JSONArray(prefs(ctx).getString(KEY_VISION_LOGS, "[]")) } catch (_: Exception) { JSONArray() }
    }

    fun getVisionLogCount(ctx: Context): Int = getVisionLogsJson(ctx).length()

    fun clearVisionLogs(ctx: Context) {
        prefs(ctx).edit().putString(KEY_VISION_LOGS, "[]").apply()
    }

    fun mergeVisionLogsFromCloud(ctx: Context, remoteLogs: JSONArray?): Int {
        if (remoteLogs == null) return getVisionLogCount(ctx)
        val byId = linkedMapOf<String, JSONObject>()
        fun absorb(arr: JSONArray) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").ifBlank { "vl-${o.optLong("ts", System.currentTimeMillis())}" }
                val prev = byId[id]
                if (prev == null || o.optLong("ts", 0L) >= prev.optLong("ts", 0L)) {
                    byId[id] = o
                }
            }
        }
        absorb(getVisionLogsJson(ctx))
        absorb(remoteLogs)
        val sorted = byId.values.sortedByDescending { it.optLong("ts", 0L) }.take(20)
        val out = JSONArray()
        sorted.forEach { out.put(it) }
        prefs(ctx).edit().putString(KEY_VISION_LOGS, out.toString()).apply()
        return out.length()
    }

    fun getTopQuickChips(ctx: Context): List<Pair<String, String>> {
        val defaults = listOf(
            "Netflix" to "open netflix",
            "YouTube" to "open youtube",
            "Weather" to "weather in Bengaluru",
            "Timer 5m" to "set timer for 5 minutes",
            "Torch ON" to "turn on flashlight"
        )
        val obj = try { JSONObject(prefs(ctx).getString(KEY_USAGE, "{}")) } catch (_: Exception) { return defaults }
        val ranked = mutableListOf<Pair<String, Int>>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            ranked.add(k to obj.optInt(k, 0))
        }
        if (ranked.isEmpty()) return defaults
        val top = ranked.sortedByDescending { it.second }.take(3).map { (cmd, _) ->
            val lbl = cmd.split(" ").take(2).joinToString(" ").replaceFirstChar { c -> c.uppercase() }
            lbl to cmd
        }
        return (top + defaults).distinctBy { it.second.lowercase() }.take(5)
    }
}
