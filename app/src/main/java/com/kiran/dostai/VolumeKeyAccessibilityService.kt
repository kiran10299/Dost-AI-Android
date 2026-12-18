package com.kiran.dostai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

class VolumeKeyAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isServiceConnected: Boolean = false

        @Volatile
        var instance: VolumeKeyAccessibilityService? = null

        private const val LONG_PRESS_MS = 520L

        val PAYMENT_PACKAGES = setOf(
            "com.google.android.apps.nbu.paisa.user",
            "com.phonepe.app",
            "net.one97.paytm",
            "in.org.npci.upiapp",
            "com.dreamplug.androidapp",
            "com.snapwork.hdfc",
            "com.sbi.lotusintouch",
            "com.csam.icici.bank.imobile",
            "com.axis.mobile",
            "com.msf.kbank.mobile",
            "com.mobikwik_new",
            "com.freecharge.android",
            "in.amazon.mShop.android.shopping",
            "com.bajajfinservmarkets.app",
            "com.myairtelapp"
        )

        fun disableSelfSafe(): Boolean {
            val svc = instance ?: return false
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    svc.disableSelf()
                }
                isServiceConnected = false
                instance = null
                true
            } catch (_: Exception) {
                false
            }
        }

        fun lockScreen(): Boolean {
            val svc = instance ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                svc.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            } else false
        }

        fun takeScreenshot(): Boolean {
            val svc = instance ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                svc.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            } else false
        }

        fun goHome(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false
        fun goBack(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false
        fun openNotifications(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) ?: false
        fun openRecents(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_RECENTS) ?: false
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
        instance = this
        isServiceConnected = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg in PAYMENT_PACKAGES) {
            disableSelfSafe()
            try {
                Prefs(applicationContext).wakeEnabled = false
                stopService(Intent(this, WakeWordService::class.java))
            } catch (_: Exception) {}
            handler.post {
                Toast.makeText(
                    applicationContext,
                    "Dost.ai paused Accessibility for secure payment.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP) {
            return super.onKeyEvent(event)
        }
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
            vib?.vibrate(VibrationEffect.createOneShot(32L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        instance = null
        isServiceConnected = false
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
