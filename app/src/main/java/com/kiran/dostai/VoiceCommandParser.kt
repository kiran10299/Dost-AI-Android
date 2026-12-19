package com.kiran.dostai

import java.util.Calendar

data class ParsedAlarm(
    val hour24: Int,
    val minute: Int,
    val label: String,
    val daysOfWeek: List<Int>,
    val isRelative: Boolean
)

data class ParsedTimer(
    val seconds: Int,
    val displayText: String
)

data class ParsedCalendarEvent(
    val title: String,
    val year: Int,
    val monthZeroBased: Int,
    val dayOfMonth: Int,
    val hour24: Int,
    val minute: Int,
    val durationMinutes: Int
)

object VoiceCommandParser {

    val PAYMENT_APP_SPECS: List<Triple<Regex, String, List<String>>> = listOf(
        Triple(Regex("\\b(?:gpay|google\\s*pay)\\b", RegexOption.IGNORE_CASE), "Google Pay", listOf("com.google.android.apps.nbu.paisa.user")),
        Triple(Regex("\\bphone\\s*pe\\b", RegexOption.IGNORE_CASE), "PhonePe", listOf("com.phonepe.app")),
        Triple(Regex("\\bpaytm\\b", RegexOption.IGNORE_CASE), "Paytm", listOf("net.one97.paytm")),
        Triple(Regex("\\bbhim\\b", RegexOption.IGNORE_CASE), "BHIM", listOf("in.org.npci.upiapp")),
        Triple(Regex("\\bcred\\b", RegexOption.IGNORE_CASE), "CRED", listOf("com.dreamplug.androidapp"))
    )

    fun normalizeSpokenTime(raw: String): String {
        return raw.trim()
            .replace(Regex("^(?:hey|hi|ok|okay|hello)\\s+(?:dost|dosth|dust|dose|toast|boss)[,\\s:.-]*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("p\\.?\\s*m\\.?", RegexOption.IGNORE_CASE), "pm")
            .replace(Regex("a\\.?\\s*m\\.?", RegexOption.IGNORE_CASE), "am")
            .trim()
    }

    fun isPaymentSafeTrigger(raw: String): Boolean {
        val q = normalizeSpokenTime(raw).lowercase()
        return Regex("\\b(?:payment\\s*(?:safe|mode)|banking\\s*mode|pause\\s+accessibility|unblock\\s+(?:gpay|phonepe|paytm|upi|payment))\\b").containsMatchIn(q)
    }

    fun matchPaymentApp(raw: String): Pair<String, List<String>>? {
        val q = normalizeSpokenTime(raw).lowercase()
        val spec = PAYMENT_APP_SPECS.firstOrNull { it.first.containsMatchIn(q) } ?: return null
        val trigger = Regex("^(?:open|launch|start|pay|use)\\b|\\b(?:gpay|google\\s*pay|phone\\s*pe|paytm|bhim|cred)$").containsMatchIn(q)
        return if (trigger) spec.second to spec.third else null
    }

    fun parseAlarmControl(raw: String): String? {
        val q = normalizeSpokenTime(raw).lowercase()
        if (Regex("\\b(?:dismiss|stop|turn\\s+off|cancel|delete|clear)\\s+(?:the\\s+|my\\s+)?alarms?\\b").containsMatchIn(q)) {
            return "dismiss"
        }
        if (Regex("\\b(?:snooze)\\s*(?:the\\s+|my\\s+)?(?:alarms?)?\\b").containsMatchIn(q)) {
            return "snooze"
        }
        if (Regex("\\b(?:show|open|view|list|check)\\s+(?:my\\s+)?alarms?\\b").containsMatchIn(q)) {
            return "show"
        }
        return null
    }

    fun parseDaysOfWeek(q: String): List<Int> {
        val days = linkedSetOf<Int>()
        if (Regex("\\b(?:every\\s*day|everyday|daily)\\b").containsMatchIn(q)) {
            return listOf(
                Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY,
                Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY
            )
        }
        if (Regex("\\b(?:every\\s+weekday|weekdays?)\\b").containsMatchIn(q)) {
            days.addAll(listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY))
        }
        if (Regex("\\b(?:every\\s+weekend|weekends?)\\b").containsMatchIn(q)) {
            days.addAll(listOf(Calendar.SATURDAY, Calendar.SUNDAY))
        }
        val dayMap = listOf(
            Regex("\\b(?:mon|monday)s?\\b") to Calendar.MONDAY,
            Regex("\\b(?:tue|tues|tuesday)s?\\b") to Calendar.TUESDAY,
            Regex("\\b(?:wed|wednesday)s?\\b") to Calendar.WEDNESDAY,
            Regex("\\b(?:thu|thur|thurs|thursday)s?\\b") to Calendar.THURSDAY,
            Regex("\\b(?:fri|friday)s?\\b") to Calendar.FRIDAY,
            Regex("\\b(?:sat|saturday)s?\\b") to Calendar.SATURDAY,
            Regex("\\b(?:sun|sunday)s?\\b") to Calendar.SUNDAY
        )
        for ((rx, dayConst) in dayMap) {
            if (rx.containsMatchIn(q)) days.add(dayConst)
        }
        return days.toList()
    }

    fun parseTimer(raw: String): ParsedTimer? {
        val q = normalizeSpokenTime(raw).lowercase()
        val m = Regex("(?:(?:(?:set|start)\\s+)?(?:a\\s+)?(?:timer|countdown)\\s+(?:(?:for|of)\\s+)?(\\d+)\\s*(second|seconds|sec|secs|s|minute|minutes|min|mins|m|hour|hours|hr|hrs|h)|\\b(\\d+)\\s*(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)\\s+(?:timer|countdown)\\b)").find(q)
            ?: return null
        val num = (m.groupValues[1].ifEmpty { m.groupValues[3] }).toIntOrNull() ?: return null
        val unit = (m.groupValues[2].ifEmpty { m.groupValues[4] }).lowercase()
        val secs = when {
            unit.startsWith("h") -> num * 3600
            unit.startsWith("m") -> num * 60
            else -> num
        }
        if (secs <= 0) return null
        return ParsedTimer(secs, "$num $unit")
    }

    fun parseAlarm(raw: String, nowHour24: Int = 9, nowMinute: Int = 0): ParsedAlarm? {
        val norm = normalizeSpokenTime(raw)
        val q = norm.lowercase()
        if (parseAlarmControl(raw) != null) return null

        val days = parseDaysOfWeek(q)
        val hasAlarmWord = Regex("\\b(?:alarm|wake\\s+me(?:\\s+up)?)\\b").containsMatchIn(q)
        if (!hasAlarmWord) return null

        val relM = Regex("\\b(?:in|after)\\s+(?:(\\d+)\\s*(?:hour|hours|hr|hrs)\\s*(?:and\\s*)?)?(\\d+)\\s*(minute|minutes|min|mins|hour|hours|hr|hrs)\\b").find(q)
        var targetHr = -1
        var targetMin = -1
        var isRelative = false

        if (relM != null) {
            val h1 = relM.groupValues[1].toIntOrNull() ?: 0
            val n2 = relM.groupValues[2].toIntOrNull() ?: 0
            val u2 = relM.groupValues[3].lowercase()
            val addMins = (if (u2.startsWith("h")) (h1 + n2) * 60 else h1 * 60 + n2).coerceAtLeast(1)
            val total = (nowHour24 * 60 + nowMinute + addMins) % (24 * 60)
            targetHr = total / 60
            targetMin = total % 60
            isRelative = true
        } else {
            val absA = Regex("\\b(?:alarm|wake\\s+me(?:\\s+up)?)\\b[^\\d]{0,36}?(\\d{1,2})(?:[:.](\\d{2})|\\s+(\\d{2}))?\\s*(?:o'?clock)?\\s*(am|pm|morning|afternoon|evening|night)?\\b").find(q)
            val absB = Regex("\\b(\\d{1,2})(?:[:.](\\d{2})|\\s+(\\d{2}))?\\s*(?:o'?clock)?\\s*(am|pm|morning|afternoon|evening|night)?\\s+alarm\\b").find(q)
            val m = absB ?: absA ?: return null

            var hr = m.groupValues[1].toIntOrNull() ?: return null
            val minStr = m.groupValues[2].ifEmpty { m.groupValues[3] }
            val min = if (minStr.isNotEmpty()) minStr.toIntOrNull() ?: 0 else 0
            val period = m.groupValues[4].lowercase()
            if (hr > 23 || min > 59) return null

            val isPm = period == "pm" || period == "afternoon" || period == "evening" || period == "night"
            val isAm = period == "am" || period == "morning"
            if (isPm && hr in 1..11) hr += 12
            else if (isAm && hr == 12) hr = 0
            else if (!isPm && !isAm && hr in 1..12) {
                val nowMins = nowHour24 * 60 + nowMinute
                val amCand = (if (hr == 12) 0 else hr) * 60 + min
                val pmCand = (if (hr == 12) 12 else hr + 12) * 60 + min
                hr = when {
                    amCand > nowMins -> if (hr == 12) 0 else hr
                    pmCand > nowMins -> if (hr == 12) 12 else hr + 12
                    else -> if (hr == 12) 0 else hr
                }
            }
            targetHr = hr.coerceIn(0, 23)
            targetMin = min.coerceIn(0, 59)
        }

        val labelClean = norm
            .replace(Regex("\\s*(?:am|pm)$", RegexOption.IGNORE_CASE), "")
            .trim()
        val labelM = Regex("\\b(?:called|labeled|label|for)\\s+([a-zA-Z][a-zA-Z0-9 ]{1,28})$", RegexOption.IGNORE_CASE).find(labelClean)
        val rawLabel = labelM?.groupValues?.get(1)?.trim().orEmpty()
        val skipWords = setOf("tomorrow", "today", "tonight", "daily", "weekday", "weekdays", "weekend", "weekends", "morning", "evening", "night", "afternoon")
        val label = if (rawLabel.isNotEmpty() &&
            !rawLabel.matches(Regex("^\\d+.*")) &&
            rawLabel.lowercase() !in skipWords &&
            !Regex("^(?:mon|tue|wed|thu|fri|sat|sun)").containsMatchIn(rawLabel.lowercase())
        ) {
            rawLabel
        } else {
            "Dost.ai Alarm"
        }

        return ParsedAlarm(targetHr, targetMin, label, days, isRelative)
    }

    fun parseCalendarEvent(
        raw: String,
        nowYear: Int = 2026,
        nowMonthZeroBased: Int = 11,
        nowDay: Int = 19,
        nowHour24: Int = 10,
        nowMinute: Int = 0
    ): ParsedCalendarEvent? {
        val norm = normalizeSpokenTime(raw)
        val q = norm.lowercase()
        val headRx = Regex("^(?:add|create|schedule|put|set)\\s+(?:a\\s+)?(?:calendar\\s+event|event|meeting|reminder(?:\\s+on\\s+calendar)?|appointment)\\s+(?:to\\s+|for\\s+)?(.+)$|^remind\\s+me\\s+on\\s+(?:my\\s+)?calendar\\s+(?:to\\s+)?(.+)$", RegexOption.IGNORE_CASE)
        val headM = headRx.find(norm) ?: return null
        var rest = headM.groupValues[1].ifEmpty { headM.groupValues[2] }.trim()
        if (rest.isEmpty()) return null

        val cal = Calendar.getInstance().apply {
            set(nowYear, nowMonthZeroBased, nowDay, nowHour24, nowMinute, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (Regex("\\btomorrow\\b", RegexOption.IGNORE_CASE).containsMatchIn(rest)) {
            cal.add(Calendar.DAY_OF_MONTH, 1)
            rest = rest.replace(Regex("\\s*\\btomorrow\\b\\s*", RegexOption.IGNORE_CASE), " ").trim()
        } else {
            rest = rest.replace(Regex("\\s*\\btoday\\b\\s*", RegexOption.IGNORE_CASE), " ").trim()
        }

        var durMins = 60
        val durM = Regex("\\bfor\\s+(\\d+)\\s*(minute|minutes|min|mins|hour|hours|hr|hrs)\\b", RegexOption.IGNORE_CASE).find(rest)
        if (durM != null) {
            val n = durM.groupValues[1].toIntOrNull() ?: 60
            val u = durM.groupValues[2].lowercase()
            durMins = if (u.startsWith("h")) n * 60 else n
            rest = rest.removeRange(durM.range).trim()
        }

        var hr = (nowHour24 + 1).coerceAtMost(23)
        var min = 0
        val timeM = Regex("\\bat\\s+(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm)?\\b", RegexOption.IGNORE_CASE).find(rest)
        if (timeM != null) {
            var parsedHr = timeM.groupValues[1].toIntOrNull() ?: hr
            val parsedMin = timeM.groupValues[2].toIntOrNull() ?: 0
            val per = timeM.groupValues[3].lowercase()
            if (per == "pm" && parsedHr in 1..11) parsedHr += 12
            if (per == "am" && parsedHr == 12) parsedHr = 0
            hr = parsedHr.coerceIn(0, 23)
            min = parsedMin.coerceIn(0, 59)
            rest = rest.removeRange(timeM.range).trim()
        }

        val title = rest.replace(Regex("\\s+"), " ").trim().trimEnd(',', '.').ifEmpty { "Dost.ai Reminder" }
        return ParsedCalendarEvent(
            title = title,
            year = cal.get(Calendar.YEAR),
            monthZeroBased = cal.get(Calendar.MONTH),
            dayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
            hour24 = hr,
            minute = min,
            durationMinutes = durMins.coerceIn(5, 720)
        )
    }

    fun formatDaysSummary(days: List<Int>): String {
        if (days.isEmpty()) return ""
        if (days.size == 7) return "daily"
        val wk = setOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY)
        val we = setOf(Calendar.SATURDAY, Calendar.SUNDAY)
        val dSet = days.toSet()
        if (dSet == wk) return "weekdays"
        if (dSet == we) return "weekends"
        val names = mapOf(
            Calendar.SUNDAY to "Sun", Calendar.MONDAY to "Mon", Calendar.TUESDAY to "Tue",
            Calendar.WEDNESDAY to "Wed", Calendar.THURSDAY to "Thu", Calendar.FRIDAY to "Fri",
            Calendar.SATURDAY to "Sat"
        )
        return days.mapNotNull { names[it] }.joinToString(", ")
    }
}
