package com.kiran.dostai

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val changelog: String
)

object UpdateManager {

    private const val VERSION_JSON_URL = "https://github.com/kiran10299/Dost-AI-Android/releases/latest/download/version.json"
    private const val APK_FALLBACK_URL = "https://github.com/kiran10299/Dost-AI-Android/releases/latest/download/DostAI-Assistant.apk"
    private const val NOTIF_CHANNEL_ID = "dost_updates"
    private const val NOTIF_ID = 2042
    private const val AUTO_CHECK_INTERVAL_MS = 15 * 60 * 1000L

    fun isInstalledFromPlayStore(ctx: Context): Boolean {
        return try {
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                ctx.packageManager.getInstallerPackageName(ctx.packageName)
            }
            installer == "com.android.vending"
        } catch (_: Exception) {
            false
        }
    }

    fun openPlayStoreListing(activity: Activity) {
        val pkg = activity.packageName
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        }
    }

    fun getInstalledVersionCode(ctx: Context): Long {
        return try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            PackageInfoCompat.getLongVersionCode(pi)
        } catch (_: Exception) {
            1L
        }
    }

    fun getInstalledVersionName(ctx: Context): String {
        return try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.8"
        } catch (_: Exception) {
            "1.8"
        }
    }

    private fun getUpdatesDir(ctx: Context): File {
        val ext = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        val dir = ext ?: File(ctx.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun openFollowingRedirects(startUrl: String, acceptHeader: String, maxHops: Int = 7): HttpURLConnection? {
        var currentUrl = startUrl
        repeat(maxHops) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", "DostAI-Android-Updater/1.14")
                setRequestProperty("Accept", acceptHeader)
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) return null
                currentUrl = URL(URL(currentUrl), loc).toString()
            } else {
                return conn
            }
        }
        return null
    }

    private fun postUpdateNotification(ctx: Context, title: String, text: String, progress: Int = -1) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(NOTIF_CHANNEL_ID, "Dost.ai App Updates", NotificationManager.IMPORTANCE_HIGH)
            nm.createNotificationChannel(ch)
        }
        val tapIntent = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(
            ctx,
            0,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(ctx, NOTIF_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dost_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(progress < 0)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (progress in 0..99) {
            builder.setProgress(100, progress, progress == 0)
            builder.setOngoing(true)
        } else {
            builder.setProgress(0, 0, false)
            builder.setOngoing(false)
        }
        nm.notify(NOTIF_ID, builder.build())
    }

    fun checkForUpdate(
        ctx: Context,
        manual: Boolean,
        prefs: Prefs,
        onStatus: (state: String, info: UpdateInfo?, progress: Int, apkFile: File?, errMsg: String?) -> Unit
    ) {
        val now = System.currentTimeMillis()
        if (!manual && !prefs.autoUpdateEnabled) return
        if (!manual && (now - prefs.lastUpdateCheckMs) < AUTO_CHECK_INTERVAL_MS) {
            val updatesDir = getUpdatesDir(ctx)
            val localVer = getInstalledVersionCode(ctx)
            val cachedApk = updatesDir.listFiles()?.firstOrNull { f ->
                val m = Regex("DostAI-v(\\d+)\\.apk").find(f.name)
                val vc = m?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                vc > localVer && f.length() > 1_000_000L
            }
            if (cachedApk != null) {
                val vc = Regex("DostAI-v(\\d+)\\.apk").find(cachedApk.name)?.groupValues?.get(1)?.toIntOrNull() ?: (localVer.toInt() + 1)
                onStatus("ready", UpdateInfo(vc, "1.$vc", APK_FALLBACK_URL, "Update ready to install cleanly in-place"), 100, cachedApk, null)
            }
            return
        }

        Thread {
            try {
                if (manual) onStatus("checking", null, 0, null, null)
                val conn = openFollowingRedirects(VERSION_JSON_URL, "application/json, */*") ?: run {
                    onStatus("error", null, 0, null, "Could not connect to GitHub Releases.")
                    return@Thread
                }
                val code = conn.responseCode
                val raw = if (code in 200..299) conn.inputStream.bufferedReader().readText() else ""
                conn.disconnect()
                if (code !in 200..299 || raw.isBlank()) {
                    onStatus("error", null, 0, null, "GitHub version check HTTP $code.")
                    return@Thread
                }

                prefs.lastUpdateCheckMs = System.currentTimeMillis()
                val json = JSONObject(raw)
                val remoteCode = json.optInt("versionCode", 0)
                val remoteName = json.optString("versionName", "$remoteCode")
                val apkUrl = json.optString("apkUrl", APK_FALLBACK_URL)
                val changelog = json.optString("changelog", "New Dost.ai OS release available.")
                val info = UpdateInfo(remoteCode, remoteName, apkUrl, changelog)
                val localCode = getInstalledVersionCode(ctx)

                if (remoteCode <= localCode) {
                    onStatus("up_to_date", info, 0, null, null)
                    return@Thread
                }

                if (!BuildConfig.ALLOW_SIDELOAD_OTA || isInstalledFromPlayStore(ctx)) {
                    postUpdateNotification(ctx, "🚀 Dost.ai v$remoteName on Google Play", "$changelog — Tap to update via Play Store!")
                    onStatus("play_update", info, 100, null, null)
                    return@Thread
                }

                val updatesDir = getUpdatesDir(ctx)
                updatesDir.listFiles()?.forEach { old ->
                    if (!old.name.contains("v$remoteCode")) old.delete()
                }
                val targetApk = File(updatesDir, "DostAI-v$remoteCode.apk")
                if (targetApk.exists() && targetApk.length() > 1_000_000L) {
                    postUpdateNotification(ctx, "✅ Dost.ai OS v$remoteName Ready", "$changelog — Tap to install")
                    onStatus("ready", info, 100, targetApk, null)
                    return@Thread
                }

                postUpdateNotification(ctx, "🚀 Updating Dost.ai OS to v$remoteName", "Downloading signed release...", 0)
                onStatus("downloading", info, 0, null, null)

                val dlConn = openFollowingRedirects(apkUrl, "application/octet-stream, */*") ?: run {
                    onStatus("error", info, 0, null, "Download redirect limit or network failure.")
                    return@Thread
                }
                val dlCode = dlConn.responseCode
                if (dlCode !in 200..299) {
                    dlConn.disconnect()
                    onStatus("error", info, 0, null, "APK download failed (HTTP $dlCode).")
                    return@Thread
                }

                val totalBytes = dlConn.contentLengthLong
                val tempFile = File(updatesDir, "DostAI-v$remoteCode.tmp")
                var downloaded = 0L
                var lastPct = -1
                dlConn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { out ->
                        val buf = ByteArray(16384)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            downloaded += read
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(1, 99)
                                if (pct != lastPct && (pct - lastPct >= 8 || pct >= 95)) {
                                    lastPct = pct
                                    onStatus("downloading", info, pct, null, null)
                                    postUpdateNotification(ctx, "⏬ Downloading Dost.ai v$remoteName", "$pct% downloaded", pct)
                                }
                            }
                        }
                    }
                }
                dlConn.disconnect()

                if (tempFile.length() < 1_000_000L) {
                    tempFile.delete()
                    onStatus("error", info, 0, null, "Downloaded file was incomplete (${tempFile.length()} B).")
                    return@Thread
                }
                if (targetApk.exists()) targetApk.delete()
                tempFile.renameTo(targetApk)

                postUpdateNotification(ctx, "✅ Dost.ai OS v$remoteName Ready", "$changelog — Tap to install!")
                onStatus("ready", info, 100, targetApk, null)
            } catch (e: Exception) {
                onStatus("error", null, 0, null, e.message ?: "Network error during update")
            }
        }.start()
    }

    fun installDownloadedApk(activity: Activity, apkFile: File): Boolean {
        if (!BuildConfig.ALLOW_SIDELOAD_OTA) {
            openPlayStoreListing(activity)
            return false
        }
        if (!apkFile.exists() || apkFile.length() < 1_000_000L) return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(permIntent)
                return false
            }
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(installIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openBrowserDownload(activity: Activity) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(APK_FALLBACK_URL)))
        } catch (_: Exception) {}
    }
}
