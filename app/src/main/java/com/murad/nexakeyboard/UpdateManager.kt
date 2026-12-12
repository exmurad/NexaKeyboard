package com.murad.nexakeyboard

import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.Calendar
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

/**
 * v2.10.29 — নিজস্ব আপডেট ব্যবস্থা (মুরাদ, 11 Dec 2026):
 * অ্যাপ প্লে স্টোরে নেই, তাই Supabase-এর `app_updates`
 * টেবিল থেকে সর্বশেষ ভার্সনের তথ্য পড়ে কাস্টমারকে
 * জানানো হয়। তিন পথে চেক:
 *  1. Settings-এর "Check for updates" রো (ম্যানুয়াল),
 *  2. অ্যাপ খুললে দিনে একবার পপআপ,
 *  3. ব্যাকগ্রাউন্ডে দিনে একবার (AlarmManager) +
 *     সিস্টেম নোটিফিকেশন।
 * "Update now" চাপলে OkHttp দিয়ে APK ডাউনলোড হয়ে
 * FileProvider দিয়ে ইনস্টল ইনটেন্ট খোলে।
 *
 * টেবিলটা মুরাদ পরে বানাবেন — টেবিল না থাকলে বা নেট
 * না থাকলে সব চেক নীরবে ব্যর্থ হয় (ম্যানুয়াল চেকে
 * শুধু ভদ্র বার্তা); ক্র্যাশ/এরর পপআপ কখনো নয়।
 * কীবোর্ডের টাইপিং পথে এর কোনো প্রভাব নেই।
 *
 * WorkManager ডিপেন্ডেন্সি ম্যানুয়াল বিল্ডে নেই বলে
 * AlarmManager + BroadcastReceiver ব্যবহার করা হয়েছে।
 */
object UpdateManager {

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val releaseNotes: String,
        val forceUpdate: Boolean
    )

    sealed class CheckResult {
        object UpToDate : CheckResult()
        data class Available(val info: UpdateInfo) : CheckResult()
        object Failed : CheckResult()
    }

    private const val KEY_LAST_CHECK = "update_last_check_ms"
    private const val KEY_DISMISSED_VERSION = "update_dismissed_version"
    private const val KEY_DISMISSED_DAY = "update_dismissed_day"
    private const val KEY_NOTIFIED_VERSION = "update_notified_version"
    private const val KEY_FORCE_VERSION = "update_force_version"
    private const val KEY_NOTIF_ASKED = "update_notif_perm_asked"

    private const val CHANNEL_ID = "app_updates"
    private const val NOTIF_ID = 2901
    private const val ALARM_REQUEST = 2902
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    const val EXTRA_OPEN_UPDATE = "open_update_dialog"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(SettingsStore.PREFS, Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    fun currentVersionCode(context: Context): Int = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt()
        else info.versionCode
    } catch (e: Exception) {
        0
    }

    fun currentVersionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0)
            .versionName ?: ""
    } catch (e: Exception) {
        ""
    }

    // ---------- সার্ভার চেক ----------

    /**
     * Supabase REST দিয়ে app_updates-এর একমাত্র রো (id=1)
     * পড়ে। কলব্যাক মেইন থ্রেডে আসে। যেকোনো ব্যর্থতা
     * (টেবিল নেই, নেট নেই, খারাপ ডেটা) = Failed।
     */
    fun checkForUpdate(context: Context, callback: (CheckResult) -> Unit) {
        val appContext = context.applicationContext
        Thread {
            val result = fetchUpdate(appContext)
            Handler(Looper.getMainLooper()).post { callback(result) }
        }.start()
    }

    /** ব্যাকগ্রাউন্ড রিসিভারের জন্য সিঙ্ক সংস্করণ। */
    fun fetchUpdateBlocking(context: Context): CheckResult =
        fetchUpdate(context.applicationContext)

    private fun fetchUpdate(context: Context): CheckResult {
        if (!ServerConfig.isConfigured) return CheckResult.Failed
        return try {
            val url = ServerConfig.SUPABASE_URL +
                "/rest/v1/app_updates?id=eq.1&select=*"
            val request = Request.Builder()
                .url(url)
                .addHeader("apikey", ServerConfig.SUPABASE_ANON_KEY)
                .addHeader(
                    "Authorization",
                    "Bearer " + ServerConfig.SUPABASE_ANON_KEY
                )
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return CheckResult.Failed
                val body = response.body?.string() ?: return CheckResult.Failed
                val rows = JSONArray(body)
                if (rows.length() == 0) return CheckResult.UpToDate
                val row = rows.getJSONObject(0)
                val latestCode = row.optInt("latest_version_code", 0)
                if (latestCode <= 0) return CheckResult.Failed
                if (latestCode <= currentVersionCode(context)) {
                    // আপ-টু-ডেট — পুরনো force/notify দাগ মুছে দাও।
                    prefs(context).edit()
                        .remove(KEY_FORCE_VERSION)
                        .apply()
                    return CheckResult.UpToDate
                }
                val info = UpdateInfo(
                    versionCode = latestCode,
                    versionName = row.optString("latest_version_name", ""),
                    apkUrl = row.optString("apk_url", ""),
                    releaseNotes = row.optString("release_notes", ""),
                    forceUpdate = row.optBoolean("force_update", false)
                )
                if (info.apkUrl.isBlank()) return CheckResult.Failed
                if (info.forceUpdate) {
                    prefs(context).edit()
                        .putInt(KEY_FORCE_VERSION, info.versionCode)
                        .apply()
                }
                CheckResult.Available(info)
            }
        } catch (e: Exception) {
            CheckResult.Failed
        }
    }

    // ---------- অ্যাপ খুললে চেক (দিনে একবার) ----------

    fun maybeCheckOnAppOpen(activity: Activity) {
        val p = prefs(activity)
        val forcePending = p.getInt(KEY_FORCE_VERSION, 0) >
            currentVersionCode(activity)
        val lastCheck = p.getLong(KEY_LAST_CHECK, 0L)
        if (!forcePending &&
            System.currentTimeMillis() - lastCheck < DAY_MS
        ) {
            return
        }
        checkForUpdate(activity) { result ->
            when (result) {
                is CheckResult.Available -> {
                    p.edit()
                        .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                        .apply()
                    if (result.info.forceUpdate ||
                        !dismissedToday(activity, result.info.versionCode)
                    ) {
                        if (!activity.isFinishing) {
                            showUpdateDialog(activity, result.info)
                        }
                    }
                }
                CheckResult.UpToDate -> {
                    p.edit()
                        .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                        .apply()
                }
                // নেট না থাকলে last-check বসানো হয় না —
                // পরের বার অ্যাপ খুললেই আবার চেষ্টা হবে।
                CheckResult.Failed -> Unit
            }
        }
    }

    private fun todayKey(): String {
        val c = Calendar.getInstance()
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
    }

    private fun dismissedToday(context: Context, versionCode: Int): Boolean {
        val p = prefs(context)
        return p.getInt(KEY_DISMISSED_VERSION, 0) == versionCode &&
            p.getString(KEY_DISMISSED_DAY, "") == todayKey()
    }

    // ---------- ম্যানুয়াল চেক (Settings রো) ----------

    fun checkManually(
        activity: Activity,
        onChecking: (Boolean) -> Unit
    ) {
        onChecking(true)
        checkForUpdate(activity) { result ->
            onChecking(false)
            if (activity.isFinishing) return@checkForUpdate
            when (result) {
                is CheckResult.Available ->
                    showUpdateDialog(activity, result.info)
                CheckResult.UpToDate -> showInfoDialog(
                    activity,
                    "You're up to date",
                    "You are using the latest version " +
                        "(v${currentVersionName(activity)})."
                )
                CheckResult.Failed -> showInfoDialog(
                    activity,
                    "Couldn't check for updates",
                    "Please check your internet connection and try again."
                )
            }
        }
    }

    /** নোটিফিকেশনে চাপ দিয়ে অ্যাপ খুললে সরাসরি ডায়ালগ। */
    fun checkFromNotification(activity: Activity) {
        checkForUpdate(activity) { result ->
            if (activity.isFinishing) return@checkForUpdate
            if (result is CheckResult.Available) {
                showUpdateDialog(activity, result.info)
            }
        }
    }

    // ---------- ডায়ালগ ----------

    private fun fade(dialog: AlertDialog): AlertDialog {
        val lp = dialog.window?.attributes
        if (lp != null) {
            lp.windowAnimations = R.style.NexaDialogFade
            dialog.window?.attributes = lp
        }
        return dialog
    }

    private fun showInfoDialog(activity: Activity, title: String, message: String) {
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .create()
        fade(dialog).show()
    }

    fun showUpdateDialog(activity: Activity, info: UpdateInfo) {
        val versionLabel = if (info.versionName.isNotBlank()) {
            "Version ${info.versionName} is available."
        } else {
            "A new version is available."
        }
        val message = StringBuilder(versionLabel)
        if (info.releaseNotes.isNotBlank()) {
            message.append("\n\n").append(info.releaseNotes.trim())
        }
        if (info.forceUpdate) {
            message.append(
                "\n\nThis update is required to continue using NexaKeyboard."
            )
        }
        val builder = AlertDialog.Builder(activity)
            .setTitle("Update available")
            .setMessage(message.toString())
            .setPositiveButton("Update now") { _, _ ->
                downloadAndInstall(activity, info)
            }
        if (info.forceUpdate) {
            builder.setCancelable(false)
        } else {
            builder.setNegativeButton("Later") { _, _ ->
                prefs(activity).edit()
                    .putInt(KEY_DISMISSED_VERSION, info.versionCode)
                    .putString(KEY_DISMISSED_DAY, todayKey())
                    .apply()
            }
            builder.setOnCancelListener {
                prefs(activity).edit()
                    .putInt(KEY_DISMISSED_VERSION, info.versionCode)
                    .putString(KEY_DISMISSED_DAY, todayKey())
                    .apply()
            }
        }
        fade(builder.create()).show()
    }

    // ---------- ডাউনলোড + ইনস্টল ----------

    fun downloadAndInstall(activity: Activity, info: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= 26 &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            val dialog = AlertDialog.Builder(activity)
                .setTitle("Allow installs")
                .setMessage(
                    "To install the update, allow NexaKeyboard to " +
                        "install apps in system settings."
                )
                .setPositiveButton("Open settings") { _, _ ->
                    try {
                        activity.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.packageName)
                            )
                        )
                    } catch (e: Exception) {
                        Toast.makeText(
                            activity,
                            "Couldn't open system settings",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .create()
            fade(dialog).show()
            return
        }

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val progressBar = ProgressBar(
            activity, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            isIndeterminate = true
        }
        val statusText = TextView(activity).apply {
            text = "Downloading update…"
            textSize = 14f
        }
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(8))
            addView(statusText)
            addView(progressBar.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            })
        }
        var downloadCall: Call? = null
        val progressDialog = AlertDialog.Builder(activity)
            .setTitle("Downloading update")
            .setView(layout)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> downloadCall?.cancel() }
            .create()
        fade(progressDialog).show()

        Thread {
            var error: String? = null
            var apkFile: File? = null
            try {
                val dir = File(activity.cacheDir, "updates")
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, "nexakeyboard-update.apk")
                if (outFile.exists()) outFile.delete()
                val request = Request.Builder().url(info.apkUrl).get().build()
                val call = client.newCall(request)
                downloadCall = call
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        error = "Download failed. Please try again later."
                        return@use
                    }
                    val body = response.body
                    if (body == null) {
                        error = "Download failed. Please try again later."
                        return@use
                    }
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        outFile.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var downloaded = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (total > 0) {
                                    val percent =
                                        (downloaded * 100 / total).toInt()
                                    Handler(Looper.getMainLooper()).post {
                                        progressBar.isIndeterminate = false
                                        progressBar.progress = percent
                                        statusText.text =
                                            "Downloading update… $percent%"
                                    }
                                }
                            }
                        }
                    }
                    if (outFile.length() > 0) apkFile = outFile
                    else error = "Download failed. Please try again later."
                }
            } catch (e: Exception) {
                error = if (downloadCall?.isCanceled() == true) {
                    null // ব্যবহারকারী নিজে বাতিল করেছেন — বার্তা নয়
                } else {
                    "Download failed. Please check your internet " +
                        "connection and try again."
                }
            }
            Handler(Looper.getMainLooper()).post {
                if (progressDialog.isShowing) progressDialog.dismiss()
                if (activity.isFinishing) return@post
                val file = apkFile
                if (file != null) {
                    installApk(activity, file)
                } else if (error != null) {
                    showInfoDialog(activity, "Update failed", error!!)
                }
            }
        }.start()
    }

    private fun installApk(activity: Activity, file: File) {
        try {
            val uri = FileProvider.getUriForFile(
                activity, activity.packageName + ".fileprovider", file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (e: Exception) {
            showInfoDialog(
                activity,
                "Update failed",
                "Couldn't start the installer. Please try again."
            )
        }
    }

    // ---------- ব্যাকগ্রাউন্ড চেক + নোটিফিকেশন ----------

    fun scheduleBackgroundCheck(context: Context) {
        try {
            val alarmManager = context.getSystemService(
                Context.ALARM_SERVICE
            ) as AlarmManager
            val intent = Intent(context, UpdateCheckReceiver::class.java)
            val pending = PendingIntent.getBroadcast(
                context, ALARM_REQUEST, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + DAY_MS,
                DAY_MS,
                pending
            )
        } catch (e: Exception) {
            // অ্যালার্ম বসানো না গেলে অ্যাপ-খোলা চেকই থাকবে।
        }
    }

    fun onBackgroundCheckResult(context: Context, result: CheckResult) {
        if (result !is CheckResult.Available) return
        val info = result.info
        val p = prefs(context)
        p.edit()
            .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
            .apply()
        if (p.getInt(KEY_NOTIFIED_VERSION, 0) == info.versionCode) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val notificationManager = context.getSystemService(
            Context.NOTIFICATION_SERVICE
        ) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID, "App updates",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            notificationManager.createNotificationChannel(channel)
        }
        val openIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_OPEN_UPDATE, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context, NOTIF_ID, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )
        val versionLabel = if (info.versionName.isNotBlank()) {
            "NexaKeyboard v${info.versionName} is ready — tap to update."
        } else {
            "A new version of NexaKeyboard is ready — tap to update."
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download_box)
            .setContentTitle("New update available")
            .setContentText(versionLabel)
            .setStyle(NotificationCompat.BigTextStyle().bigText(versionLabel))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            notificationManager.notify(NOTIF_ID, notification)
            p.edit()
                .putInt(KEY_NOTIFIED_VERSION, info.versionCode)
                .apply()
        } catch (e: Exception) {
            // নোটিফিকেশন না গেলে পরের চেকে আবার চেষ্টা হবে।
        }
    }

    /**
     * Android 13+ নোটিফিকেশন অনুমতি একবারই ভদ্রভাবে
     * চাওয়া হয়। মাইক অনুমতি বাকি থাকলে এবার নয় —
     * দুটো ডায়ালগ একসাথে এলে সিস্টেম একটা বাদ দেয়।
     */
    fun maybeRequestNotificationPermission(activity: Activity) {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(
                activity, android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (ContextCompat.checkSelfPermission(
                activity, android.Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val p = prefs(activity)
        if (p.getBoolean(KEY_NOTIF_ASKED, false)) return
        p.edit().putBoolean(KEY_NOTIF_ASKED, true).apply()
        activity.requestPermissions(
            arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1004
        )
    }
}

/** দিনে একবারের ব্যাকগ্রাউন্ড আপডেট চেক (AlarmManager)। */
class UpdateCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pending = goAsync()
        Thread {
            try {
                val result = UpdateManager.fetchUpdateBlocking(context)
                UpdateManager.onBackgroundCheckResult(context, result)
            } catch (e: Exception) {
                // নীরব ব্যর্থতা — পরের দিন আবার চেষ্টা।
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/** ফোন চালু / অ্যাপ আপডেটের পর ব্যাকগ্রাউন্ড চেক আবার বসানো। */
class UpdateBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        UpdateManager.scheduleBackgroundCheck(context)
    }
}
