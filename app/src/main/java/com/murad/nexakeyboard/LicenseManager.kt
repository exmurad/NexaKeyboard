package com.murad.nexakeyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * v2.10.0 — প্যাকেজ + লাইসেন্স + ফ্রি ট্রায়াল + বিকাশ পেমেন্টের
 * স্ট্রাকচার (মুরাদের সিদ্ধান্ত, ৯ ডিসেম্বর ২০২৬)।
 *
 * প্যাকেজ (ডিফল্ট দাম — পরে কারেকশন হবে):
 *  Monthly ৳৯৯ · Yearly ৳৪৯৯ · Lifetime ৳৯৯৯
 * ফ্রি ট্রায়াল ৭ দিন, এক ডিভাইসে একবারই।
 * পেমেন্ট বিকাশে — আপাতত ম্যানুয়াল: ইউজার বিকাশে টাকা পাঠিয়ে
 * TrxID দেবে, মুরাদ যাচাই করে প্যাকেজ চালু করবেন; পরে বিকাশ
 * API বসানোর জায়গা রাখা আছে (submitBkashPayment-এর TODO)।
 *
 * লাইসেন্সের সত্যের উৎস আপাতত ফোনের ক্যাশ (SharedPreferences
 * "nexa_license"); Supabase কনফিগার হলে profiles/payments
 * টেবিলেও লেখা হয় (supabase-schema.sql দেখো)। সার্ভার
 * কনফিগার না থাকলে isPremium() সবসময় true — গেট খোলা,
 * কীবোর্ডের এখনকার আচরণ হুবহু এক থাকে।
 *
 * বেসিক ফাংশন (টাইপিং/সাজেশন/টুলবার/ডিকশনারি/ক্লিপবোর্ড/
 * লেআউট/ভয়েসের ভেতরের লজিক) এই ফাইল ছোঁয় না — শুধু AI
 * ফিচারের এন্ট্রি পয়েন্টে isPremium() boolean চেক বসে।
 */
object LicenseManager {

    private const val PREFS = "nexa_license"
    const val TRIAL_DAYS = 7L
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    data class PackageDef(
        val id: String,
        val name: String,
        val priceBdt: Int,
        /** মেয়াদ (মাসে); null = আজীবন। */
        val months: Int?,
        val blurb: String
    )

    /** ডিফল্ট দাম — মুরাদ পরে কারেকশন করবেন। */
    val PACKAGES = listOf(
        PackageDef("monthly", "Monthly", 99, 1, "AI features for 1 month"),
        PackageDef("yearly", "Yearly", 499, 12, "AI features for 1 year"),
        PackageDef("lifetime", "Lifetime", 999, null, "AI features forever — pay once")
    )

    fun packageById(id: String): PackageDef? = PACKAGES.firstOrNull { it.id == id }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** এই ডিভাইসের স্থায়ী আইডি (ট্রায়াল একবারই — এই
     *  আইডিতেই বাঁধা)। ANDROID_ID না পাওয়া গেলে একবারের
     *  UUID বানিয়ে সেভ করা হয়। */
    fun deviceId(context: Context): String {
        val p = prefs(context)
        p.getString("device_id", null)?.takeIf { it.isNotBlank() }?.let { return it }
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (e: Exception) {
            null
        }
        val id = if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") {
            "android-$androidId"
        } else {
            "uuid-" + UUID.randomUUID().toString()
        }
        p.edit().putString("device_id", id).apply()
        return id
    }

    private fun storedPackage(context: Context): String =
        prefs(context).getString("package", "free") ?: "free"

    private fun storedExpiryMs(context: Context): Long =
        prefs(context).getLong("expiry_ms", 0L)

    fun isTrialUsed(context: Context): Boolean =
        prefs(context).getBoolean("trial_used", false)

    fun isTrialAvailable(context: Context): Boolean = !isTrialUsed(context)

    fun trialDaysLeft(context: Context): Long {
        if (storedPackage(context) != "trial") return 0
        val left = storedExpiryMs(context) - System.currentTimeMillis()
        return if (left <= 0) 0 else (left + 86_400_000L - 1) / 86_400_000L
    }

    /** AI ফিচার খোলা কি না — গেটের একমাত্র চেক।
     *  সার্ভার কনফিগার না থাকলে সবসময় true (খোলা)। */
    fun isPremium(context: Context): Boolean {
        if (!ServerConfig.isConfigured) return true
        val pkg = storedPackage(context)
        if (pkg == "lifetime") return true
        val expiry = storedExpiryMs(context)
        if (expiry > 0 && expiry > System.currentTimeMillis()) return true
        return false
    }

    /** ৭ দিনের ফ্রি ট্রায়াল শুরু (এক ডিভাইসে একবারই)।
     *  false = এই ডিভাইসে ট্রায়াল আগেই নেওয়া হয়েছে। */
    fun startTrial(context: Context): Boolean {
        if (isTrialUsed(context)) return false
        val now = System.currentTimeMillis()
        prefs(context).edit()
            .putBoolean("trial_used", true)
            .putString("package", "trial")
            .putLong("expiry_ms", now + TRIAL_DAYS * 86_400_000L)
            .apply()
        return true
    }

    /** মুরাদ পেমেন্ট যাচাই করে প্যাকেজ চালু করলে (বা পরে
     *  বিকাশ API থেকে কনফার্ম এলে) লোকাল লাইসেন্স বসাও। */
    fun activatePackage(context: Context, packageId: String) {
        val def = packageById(packageId) ?: return
        val now = System.currentTimeMillis()
        val expiry = if (def.months == null) 0L
        else now + def.months * 30L * 86_400_000L
        prefs(context).edit()
            .putString("package", def.id)
            .putLong("expiry_ms", expiry)
            .apply()
    }

    fun clearLocalLicense(context: Context) {
        // লগআউটে প্যাকেজ/মেয়াদ মুছে যায়; trial_used থাকে —
        // এক ডিভাইসে একবারই ট্রায়াল, অ্যাকাউন্ট বদলালেও নয়।
        prefs(context).edit()
            .putString("package", "free")
            .putLong("expiry_ms", 0L)
            .apply()
    }

    private fun formatDate(ms: Long): String =
        SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(ms))

    /** Account পেজ + Settings সারিতে দেখানোর স্ট্যাটাস। */
    fun statusText(context: Context): String {
        if (!ServerConfig.isConfigured) return "Free for now — server not set up yet"
        val pkg = storedPackage(context)
        return when (pkg) {
            "lifetime" -> "Lifetime Premium ✓"
            "trial" -> {
                val left = trialDaysLeft(context)
                if (left > 0) "Free trial — $left day${if (left == 1L) "" else "s"} left"
                else "Trial expired"
            }
            "monthly", "yearly" -> {
                val def = packageById(pkg)
                val expiry = storedExpiryMs(context)
                if (expiry > System.currentTimeMillis()) {
                    "${def?.name ?: pkg} Premium — until ${formatDate(expiry)}"
                } else "Premium expired"
            }
            else -> "Free — AI features locked"
        }
    }

    data class PendingPayment(val trxId: String, val packageId: String, val timeMs: Long)

    fun pendingPayments(context: Context): List<PendingPayment> {
        val raw = prefs(context).getString("pending_payments", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<PendingPayment>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    PendingPayment(
                        o.optString("trx_id"),
                        o.optString("package"),
                        o.optLong("time_ms", 0L)
                    )
                )
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * বিকাশ পেমেন্ট জমা (ম্যানুয়াল পথ): TrxID ফোনে সেভ হয়
     * (মুরাদ অ্যাপে দেখে যাচাই করবেন) আর Supabase কনফিগার
     * থাকলে payments টেবিলেও pending রো হিসেবে যায়।
     * TODO(v2.10.0-পরে): বিকাশ মার্চেন্ট API (tokenized
     * checkout) বসলে এখানেই অটো-ভেরিফাই হবে — তখন এই
     * ম্যানুয়াল জমার জায়গায় API কল বসবে।
     */
    fun submitBkashPayment(
        context: Context,
        trxId: String,
        packageId: String,
        callback: (Boolean, String) -> Unit
    ) {
        val cleanTrx = trxId.trim()
        if (cleanTrx.isEmpty()) {
            callback(false, "Enter the bKash transaction ID first")
            return
        }
        val def = packageById(packageId)
            ?: run { callback(false, "Choose a package first"); return }
        val session = AuthRepository.currentSession(context)
        if (session == null) {
            callback(false, "Log in first, then submit the payment")
            return
        }
        // ফোনে সেভ — মুরাদ পরে যাচাই করবেন।
        val existing = pendingPayments(context).toMutableList()
        existing.add(0, PendingPayment(cleanTrx, packageId, System.currentTimeMillis()))
        val arr = JSONArray()
        existing.take(20).forEach { p ->
            arr.put(
                JSONObject()
                    .put("trx_id", p.trxId)
                    .put("package", p.packageId)
                    .put("time_ms", p.timeMs)
            )
        }
        prefs(context).edit().putString("pending_payments", arr.toString()).apply()

        if (!ServerConfig.isConfigured) {
            callback(
                true,
                "Saved — send the TrxID to Murad on WhatsApp and he will activate ${def.name} (৳${def.priceBdt})"
            )
            return
        }
        Thread {
            val result: Pair<Boolean, String> = try {
                val body = JSONObject()
                    .put("user_id", session.userId)
                    .put("package", packageId)
                    .put("amount_bdt", def.priceBdt)
                    .put("trx_id", cleanTrx)
                    .put("status", "pending")
                val url = ServerConfig.SUPABASE_URL.trimEnd('/') + "/rest/v1/payments"
                val req = Request.Builder()
                    .url(url)
                    .addHeader("apikey", ServerConfig.SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer ${session.accessToken}")
                    .addHeader("Prefer", "return=minimal")
                    .post(body.toString().toRequestBody(JSON))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code in 200..299) {
                        true to "Payment submitted — Murad will verify the TrxID and activate ${def.name}"
                    } else {
                        // সার্ভারে না গেলেও ফোনের কপিটা আছে — জমা ধরা হলো।
                        true to "Saved on this phone — send the TrxID to Murad on WhatsApp and he will activate ${def.name} (৳${def.priceBdt})"
                    }
                }
            } catch (e: Exception) {
                true to "Saved on this phone — send the TrxID to Murad on WhatsApp and he will activate ${def.name} (৳${def.priceBdt})"
            }
            mainHandler.post { callback(result.first, result.second) }
        }.start()
    }
}
