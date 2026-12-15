package com.kiran.dostai

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("dost_ai_prefs", Context.MODE_PRIVATE)

    var email: String
        get() = sp.getString("email", "kiran10299@gmail.com") ?: "kiran10299@gmail.com"
        set(v) = sp.edit().putString("email", v.trim().ifEmpty { "kiran10299@gmail.com" }).apply()

    var passphrase: String
        get() = sp.getString("passphrase", "") ?: ""
        set(v) = sp.edit().putString("passphrase", v.trim()).apply()

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = sp.edit().putString("api_key", v.trim()).apply()

    var workerUrl: String
        get() = sp.getString("worker_url", "") ?: ""
        set(v) = sp.edit().putString("worker_url", v.trim().trimEnd('/')).apply()

    var wakeEnabled: Boolean
        get() = sp.getBoolean("wake_enabled", false)
        set(v) = sp.edit().putBoolean("wake_enabled", v).apply()

    var customWakeWord: String
        get() = sp.getString("custom_wake_word", "dost") ?: "dost"
        set(v) = sp.edit().putString("custom_wake_word", v.trim().lowercase().ifEmpty { "dost" }).apply()

    var homeAssistantUrl: String
        get() = sp.getString("ha_url", "") ?: ""
        set(v) = sp.edit().putString("ha_url", v.trim().trimEnd('/')).apply()

    var homeAssistantToken: String
        get() = sp.getString("ha_token", "") ?: ""
        set(v) = sp.edit().putString("ha_token", v.trim()).apply()

    var defaultSpeakerName: String
        get() = sp.getString("default_speaker", "Google Home") ?: "Google Home"
        set(v) = sp.edit().putString("default_speaker", v.trim().ifEmpty { "Google Home" }).apply()

    var lowBatteryGuard: Boolean
        get() = sp.getBoolean("low_battery_guard", true)
        set(v) = sp.edit().putBoolean("low_battery_guard", v).apply()
}
