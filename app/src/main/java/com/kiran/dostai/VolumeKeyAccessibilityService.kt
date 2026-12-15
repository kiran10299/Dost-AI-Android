package com.kiran.dostai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

class VolumeKeyAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isServiceConnected: Boolean = false
        private const val LONG_PRESS_MS = 520L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var volUpPressedAt = 0L
    private var handledLongPress = false

    private val longPressRunnable = Runnable {
        handledLongPress = true
        vibratePulse()
        val intent = Intent(this, AssistActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isServiceConnected = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP) {
            return super.onKeyEvent(event)
        }
        // Never intercept hardware keys while on a phone or WhatsApp/VoIP call
        val am = getSystemService(AudioManager::class.java)
        if (am != null && am.mode != AudioManager.MODE_NORMAL) {
            return super.onKeyEvent(event)
        }

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    handledLongPress = false
                    volUpPressedAt = System.currentTimeMillis()
                    handler.removeCallbacks(longPressRunnable)
                    handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                }
                return true
            }
            KeyEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                if (!handledLongPress && System.currentTimeMillis() - volUpPressedAt < LONG_PRESS_MS) {
                    am?.adjustVolume(AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                }
                handledLongPress = false
                return true
            }
        }
        return super.onKeyEvent(event)
    }

    private fun vibratePulse() {
        try {
            val vib = getSystemService(Vibrator::class.java)
            vib?.vibrate(VibrationEffect.createOneShot(34L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        isServiceConnected = false
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
