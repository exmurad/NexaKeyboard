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
 * v2.10.0 — প্যাকেজ + লাইসেন্স + ফ্রি ট্রায়াল + বিকাশ/নগদ পেমেন্টের
 * স্ট্রাকচার (মুরাদের সিদ্ধান্ত, ৯ ডিসেম্বর ২০২৬)।
 *
 * প্যাকেজ (ডিফল্ট দাম — পরে কারেকশন হবে):
 *  Monthly ৳৯৯ · Yearly ৳৪৯৯ · Lifetime ৳৯৯৯
 * ফ্রি ট্রায়াল ৭ দিন, এক ডিভাইসে একবারই।
 * পেমেন্ট বিকাশ/নগদে — আপাতত ম্যানুয়াল: ইউজার বিকাশ বা নগদে টাকা পাঠিয়ে
 * TrxID দেবে, মুরাদ যাচাই করে প্যাকেজ চালু করবেন; পরে বিকাশ
 * API বসানোর জায়গা রাখা আছে (submitPayment-এর TODO)।
 *
 * লাইসেন্সের সত্যের উৎস সার্ভার (v2.10.2 — দিনে একবার sync:
 * syncLicenseIfDue); ফোনের ক্যাশ (SharedPreferences
 * "nexa_license") শুধু শেষ-জানা কপি। Supabase কনফিগার হলে
 * profiles/payments টেবিলেও লেখা হয় (supabase-schema.sql
 * দেখো)। সার্ভার কনফিগার না থাকলে isPremium() সবসময় true —
 * গেট খোলা, কীবোর্ডের এখনকার আচরণ হুবহু এক থাকে।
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

    /** v2.10.26 — লগইনের পর অটো-ট্রায়ালের গার্ড: প্যাকেজ
     *  ঠিক 'free' হলেই চলবে; premium/trial/insider-এ কখনো নয়। */
    fun isFreePackage(context: Context): Boolean =
        storedPackage(context) == "free"

    fun trialDaysLeft(context: Context): Long {
        if (storedPackage(context) != "trial") return 0
        return trialDaysLeftFromExpiry(
            storedExpiryMs(context), System.currentTimeMillis()
        )
    }

    /** v2.10.22 (1) — ট্রায়াল গার্ডের খাঁটি যুক্তি
     *  (kotlinc-এ টেস্ট করা যায়, Context লাগে না):
     *  (ক) বাকি দিন কখনো ৭-এর বেশি নয় — Supabase-এ বাসি
     *  মেয়াদ (যেমন Yearly-র) থেকে গেলেও Status-এ "৩৬৪ দিন"
     *  দেখাবে না।
     *  (খ) ট্রায়ালের কার্যকর মেয়াদ = min(সার্ভার মেয়াদ,
     *  trial_started_at + ৭ দিন); সার্ভার মেয়াদ না থাকলে
     *  trial_started_at + ৭ দিনই মেয়াদ।
     *  (গ) activation = trial_started_at থাকলে সেটাই; না
     *  থাকলে মেয়াদ − ৭ দিন — শুধু মেয়াদ ভবিষ্যতে এবং এখন
     *  থেকে ৭ দিনের মধ্যে হলে; নইলে 0 (Activated on-এর রো
     *  লুকাবে — আন্দাজে তারিখ নয়)। */
    fun trialDaysLeftFromExpiry(expiryMs: Long, nowMs: Long): Long {
        val left = expiryMs - nowMs
        if (left <= 0) return 0
        return minOf(TRIAL_DAYS, (left + 86_400_000L - 1) / 86_400_000L)
    }

    fun effectiveTrialExpiry(serverExpiryMs: Long, trialStartedMs: Long): Long {
        val cap = trialStartedMs + TRIAL_DAYS * 86_400_000L
        return if (serverExpiryMs > 0) minOf(serverExpiryMs, cap) else cap
    }

    fun trialActivationMs(expiryMs: Long, trialStartedMs: Long, nowMs: Long): Long {
        if (trialStartedMs > 0) return trialStartedMs
        if (expiryMs > nowMs && expiryMs - nowMs <= TRIAL_DAYS * 86_400_000L) {
            return expiryMs - TRIAL_DAYS * 86_400_000L
        }
        return 0L
    }

    /** AI ফিচার খোলা কি না — গেটের একমাত্র চেক।
     *  সার্ভার কনফিগার না থাকলে সবসময় true (খোলা)। */
    fun isPremium(context: Context): Boolean {
        if (!ServerConfig.isConfigured) return true
        val pkg = storedPackage(context)
        // Insider: মুরাদের দেওয়া টেস্টার ক্যাটাগরি — কোনো মেয়াদ
        // নেই, যতদিন না সরাবেন ততদিন প্রিমিয়াম (lifetime-এর মতো,
        // কিন্তু "Lifetime" লেখা নয়)।
        if (pkg == "lifetime" || pkg == "insider") return true
        val expiry = storedExpiryMs(context)
        if (expiry > 0 && expiry > System.currentTimeMillis()) return true
        return false
    }

    /** v2.10.16 (8) — স্থায়ী প্রিমিয়াম (lifetime / insider):
     *  শুধু এদের ক্ষেত্রেই Home-এর Upgrade বাটন লুকিয়ে থাকে;
     *  monthly / yearly / trial / free সবাই Upgrade দেখে। */
    fun isPermanentPremium(context: Context): Boolean {
        val pkg = storedPackage(context)
        return pkg == "lifetime" || pkg == "insider"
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
            .putLong("activation_ms", now)
            .apply()
        return true
    }

    /** v2.10.20 (খ+গ) — ট্রায়াল শুরু, সার্ভার-চেকসহ।
     *  ফোনের trial_used, সার্ভারের নিজের প্রোফাইলের trial_used,
     *  আর RPC has_device_trialed — যেকোনো একটা "হয়েছে" বললে
     *  false। নেট/ফাংশন না থাকলে শুধু ফোনের চেকই চলে — ট্রায়াল
     *  আটকে থাকে না। callback মূল থ্রেডে আসে। */
    fun startTrialChecked(context: Context, callback: (Boolean) -> Unit) {
        if (isTrialUsed(context)) {
            callback(false)
            return
        }
        if (!ServerConfig.isConfigured) {
            callback(startTrial(context))
            return
        }
        Thread {
            var allowed = true
            try {
                var session = AuthRepository.currentSession(context)
                if (session != null) {
                    if (session.expiresAtMs > 0 &&
                        session.expiresAtMs <= System.currentTimeMillis()
                    ) {
                        session = AuthRepository.refreshSession(context) ?: session
                    }
                    // (খ) অ্যাকাউন্ট-চেক: সার্ভারের trial_used।
                    val (code, body) = AuthRepository.fetchOwnProfile(session)
                    if (code in 200..299) {
                        val arr = try {
                            JSONArray(body ?: "[]")
                        } catch (e: Exception) {
                            null
                        }
                        val row = arr?.optJSONObject(0)
                        if (row != null && row.optBoolean("trial_used", false)) {
                            allowed = false
                        }
                    }
                    // (গ) ডিভাইস-চেক: RPC (ফাংশন না থাকলে null → বাদ)।
                    if (allowed) {
                        val trialed =
                            AuthRepository.hasDeviceTrialed(session, deviceId(context))
                        if (trialed == true) allowed = false
                    }
                }
            } catch (e: Exception) {
                // নেট/পার্স এরর: ফোনের চেকই ভরসা (ওটা আগেই পাস)।
            }
            val ok = allowed && startTrial(context)
            if (ok) pushTrialUsedToServer(context)
            mainHandler.post { callback(ok) }
        }.start()
    }

    /** v2.10.20 — ট্রায়াল শুরু হলে সার্ভারকেও জানাও
     *  (trial_used + trial_started_at), যাতে অন্য ডিভাইসে একই
     *  অ্যাকাউন্টে আবার ট্রায়াল না নেওয়া যায়। best-effort,
     *  ব্যাকগ্রাউন্ডে; ব্যর্থ হলে কিছু আটকায় না। */
    private fun pushTrialUsedToServer(context: Context) {
        if (!ServerConfig.isConfigured) return
        val session = AuthRepository.currentSession(context) ?: return
        Thread {
            try {
                val nowIso = SimpleDateFormat(
                    "yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US
                ).format(Date(System.currentTimeMillis()))
                val body = JSONObject()
                    .put("id", session.userId)
                    .put("trial_used", true)
                    .put("trial_started_at", nowIso)
                val req = Request.Builder()
                    .url(ServerConfig.SUPABASE_URL.trimEnd('/') + "/rest/v1/profiles")
                    .addHeader("apikey", ServerConfig.SUPABASE_ANON_KEY)
                    .addHeader("Authorization", "Bearer ${session.accessToken}")
                    .addHeader("Prefer", "resolution=merge-duplicates")
                    .post(body.toString().toRequestBody(JSON))
                    .build()
                client.newCall(req).execute().close()
            } catch (e: Exception) {
                // best-effort — পরের লগইনে ensureProfile জানাবে।
            }
        }.start()
    }

    /** মুরাদ পেমেন্ট যাচাই করে প্যাকেজ চালু করলে (বা পরে
     *  বিকাশ API থেকে কনফার্ম এলে) লোকাল লাইসেন্স বসাও।
     *  v2.10.20 (ক) — ট্রায়াল চলাকালীন চালু হলে বাকি ট্রায়াল
     *  দিন মুছবে না: নতুন মেয়াদ = ট্রায়াল মেয়াদ +
     *  সাবস্ক্রিপশন (monthly ৩০ দিন, yearly ১২×৩০ দিন;
     *  lifetime-এ মেয়াদ লাগে না)। */
    fun activatePackage(context: Context, packageId: String) {
        val def = packageById(packageId) ?: return
        val now = System.currentTimeMillis()
        val base = if (storedPackage(context) == "trial" &&
            storedExpiryMs(context) > now
        ) storedExpiryMs(context) else now
        // v2.10.31 — মেয়াদ শেষ তারিখের রাত ১২টায় (মুরাদ):
        // কেনার ঘণ্টা মিলবে না, শুধু তারিখ — রাত ১১টায়
        // কিনলেও এক মাস পরে ওই তারিখের রাত ১২টা পর্যন্ত।
        val expiry = if (def.months == null) 0L
        else normalizeExpiryEndOfDay(addMonthsMs(base, def.months))
        prefs(context).edit()
            .putString("package", def.id)
            .putLong("expiry_ms", expiry)
            .putLong("activation_ms", now)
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

    /** v2.10.31 — মেয়াদকে ওই তারিখের শেষ মুহূর্তে
     *  (রাত ১২টার ঠিক আগে) normalize করো — ফোনের
     *  টাইমজোনে। 0/ঋণাত্মক হলে 0-ই থাকে। */
    fun normalizeExpiryEndOfDay(ms: Long): Long {
        if (ms <= 0) return 0L
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = ms - 1
        cal.set(java.util.Calendar.HOUR_OF_DAY, 23)
        cal.set(java.util.Calendar.MINUTE, 59)
        cal.set(java.util.Calendar.SECOND, 59)
        cal.set(java.util.Calendar.MILLISECOND, 999)
        return cal.timeInMillis
    }

    private fun addMonthsMs(baseMs: Long, months: Int): Long {
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = baseMs
        cal.add(java.util.Calendar.MONTH, months)
        return cal.timeInMillis
    }

    /** v2.10.31 — সার্ভার চেক ক্যালেন্ডার-দিনভিত্তিক
     *  (মুরাদ): প্রতিদিন রাত ১২টার পর প্রথম ব্যবহারে চেক;
     *  ২৪ ঘণ্টা-ভিত্তিক নয়। শেষ চেক আজকের তারিখে হলে
     *  আর নয়, আগের দিনের হলে (বা কখনো না হলে) চেক। */
    fun isLicenseSyncDue(lastSyncMs: Long, nowMs: Long): Boolean {
        if (lastSyncMs <= 0) return true
        val a = java.util.Calendar.getInstance().apply { timeInMillis = lastSyncMs }
        val b = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
        return a.get(java.util.Calendar.YEAR) != b.get(java.util.Calendar.YEAR) ||
            a.get(java.util.Calendar.DAY_OF_YEAR) != b.get(java.util.Calendar.DAY_OF_YEAR)
    }

    /**
     * v2.10.2 — দিনে একবারের লাইসেন্স sync (মুরাদের নির্দেশ):
     * অ্যাপ/কীবোর্ড চালুর সময় দেখে শেষ চেকের ২৪ ঘণ্টা পার
     * হয়েছে কিনা — পার হলে সার্ভার থেকে নিজের profile
     * (package, package_expiry) নামিয়ে ফোনের একই prefs-এ
     * বসায়। মুরাদ কাউকে সরালে (package 'free' / রো মুছে
     * দিলে) ২৪ ঘণ্টার মধ্যে তার ফোন থেকেও প্রিমিয়াম যায়।
     * চেক ব্যর্থ হলে (নেট নেই, টাইমআউট, সার্ভার এরর) লাইসেন্স
     * কাটে না — আগেরটাই থাকে, পরের চেকে আবার দেখে।
     */
    fun syncLicenseIfDue(context: Context) {
        if (!ServerConfig.isConfigured) return
        val last = prefs(context).getLong("last_license_sync_ms", 0L)
        if (!isLicenseSyncDue(last, System.currentTimeMillis())) return
        doSyncLicense(context.applicationContext)
    }

    /** লগইনের পরপরই একবার sync (২৪ ঘণ্টার নিয়ম না মেনে) —
     *  ensureProfile-এর শেষে চলে, তিন লগইন পথেই।
     *  v2.10.26 — onDone মূল থ্রেডে ডাকা হয় সিঙ্ক শেষ হলে;
     *  true = সার্ভারের প্যাকেজ ফোনে বসেছে (ফ্রেশ), false =
     *  সিঙ্ক ব্যর্থ (প্যাকেজ বাসি হতে পারে)। লগইনের পর
     *  অটো-ট্রায়াল শুধু true হলেই চলে, নইলে প্রিমিয়াম
     *  ইউজারের ট্রায়াল ভুল করে চালু হয়ে যেতে পারে। */
    fun syncLicenseNow(
        context: Context,
        onDone: ((Boolean) -> Unit)? = null
    ) {
        if (!ServerConfig.isConfigured) {
            onDone?.invoke(false)
            return
        }
        doSyncLicense(context.applicationContext, onDone)
    }

    private fun doSyncLicense(
        context: Context,
        onDone: ((Boolean) -> Unit)? = null
    ) {
        val session0 = AuthRepository.currentSession(context)
        if (session0 == null) {
            onDone?.invoke(false)
            return
        }
        Thread {
            var success = false
            try {
                var session = session0
                // access token-এর মেয়াদ (১ ঘণ্টা) পার হলে refresh।
                if (session.expiresAtMs > 0 &&
                    session.expiresAtMs <= System.currentTimeMillis()
                ) {
                    session = AuthRepository.refreshSession(context)
                        ?: return@Thread
                }
                val (code, body) = AuthRepository.fetchOwnProfile(session)
                if (code !in 200..299) return@Thread // ব্যর্থ: লাইসেন্স অপরিবর্তিত।
                val arr = try {
                    JSONArray(body ?: "[]")
                } catch (e: Exception) {
                    return@Thread
                }
                if (arr.length() == 0) {
                    // রো নেই = সিস্টেম থেকে সরানো হয়েছে → প্রিমিয়াম নেই।
                    applyServerLicense(context, "free", 0L)
                } else {
                    val row = arr.optJSONObject(0) ?: return@Thread
                    val pkg = row.optString("package", "free")
                    val expiryMs = parseExpiryMs(row.optString("package_expiry", null))
                    applyServerLicense(
                        context, pkg, expiryMs,
                        parseExpiryMs(row.optString("updated_at", null)),
                        parseExpiryMs(row.optString("trial_started_at", null))
                    )
                    // v2.10.20 — সার্ভারের trial_used একমুখীভাবে
                    // ফোনেও বসাও (true হলে true; false দিয়ে ফোনের
                    // true কখনো মোছা যাবে না)।
                    if (row.optBoolean("trial_used", false)) {
                        prefs(context).edit().putBoolean("trial_used", true).apply()
                    }
                }
                prefs(context).edit()
                    .putLong("last_license_sync_ms", System.currentTimeMillis())
                    .apply()
                success = true
            } catch (e: Exception) {
                // নেট/পার্স এরর: লাইসেন্স কাটবে না, পরের চেকে আবার।
            } finally {
                if (onDone != null) {
                    val ok = success
                    mainHandler.post { onDone(ok) }
                }
            }
        }.start()
    }

    /** সার্ভারের প্যাকেজ ফোনের prefs-এ বসাও। চালু ট্রায়ালকে
     *  সার্ভারের 'free' দিয়ে মুছবে না — ট্রায়াল ফোনের জিনিস,
     *  সার্ভার ওটা জানে না (ট্রায়াল নিজের মেয়াদে শেষ হবে)।
     *  v2.10.20 — Account-এর Activated on-ও এখানে বসে:
     *  trial হলে trial_started_at (না পেলে মেয়াদ − ৭ দিন),
     *  paid হলে updated_at (না পেলে 0 = রো লুকাবে)। */
    private fun applyServerLicense(
        context: Context,
        pkg: String,
        expiryMs: Long,
        updatedMs: Long = 0L,
        trialStartedMs: Long = 0L
    ) {
        val p = prefs(context)
        val localPkg = p.getString("package", "free") ?: "free"
        val localExpiry = p.getLong("expiry_ms", 0L)
        if (pkg == "free" && localPkg == "trial" &&
            localExpiry > System.currentTimeMillis()
        ) return
        // v2.10.22 (1) — trial: বাসি সার্ভার মেয়াদ (যেমন
        // Yearly-র ৯ Dec 2027) যাতে ফোনে "৩৬৪ দিন" না দেখায় —
        // মেয়াদ trial_started_at + ৭ দিনে বেঁধে দাও, আর
        // activation-ও নতুন নিয়মে (trial_started_at থাকলে
        // সেটাই, নইলে মেয়াদ − ৭ দিন শুধু মেয়াদ ৭ দিনের মধ্যে
        // হলে)। Status / Expires / Activated তিনটাই মিলবে।
        if (pkg == "trial") {
            val effectiveExpiry = if (trialStartedMs > 0) {
                effectiveTrialExpiry(expiryMs, trialStartedMs)
            } else expiryMs
            p.edit().putString("package", pkg)
                .putLong("expiry_ms", effectiveExpiry).apply()
            p.edit().putLong(
                "activation_ms",
                trialActivationMs(
                    effectiveExpiry, trialStartedMs, System.currentTimeMillis()
                )
            ).apply()
            return
        }
        // v2.10.31 — সার্ভারের মেয়াদও শেষ তারিখের রাত
        // ১২টায় normalize (monthly/yearly)।
        val normalizedExpiry = if (pkg == "monthly" || pkg == "yearly") {
            normalizeExpiryEndOfDay(expiryMs)
        } else expiryMs
        p.edit().putString("package", pkg).putLong("expiry_ms", normalizedExpiry).apply()
        val activation = when (pkg) {
            "monthly", "yearly", "lifetime", "insider" -> updatedMs
            else -> 0L
        }
        p.edit().putLong("activation_ms", activation).apply()
    }

    /** Supabase timestamptz ("2026-12-09T10:00:00+00:00", ভগ্নাংশ
     *  সেকেন্ডসহও হতে পারে) → মিলিসেকেন্ড; খালি/অচেনা হলে 0
     *  (মেয়াদ নেই)। */
    private fun parseExpiryMs(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        var s = iso.trim()
        if (s.endsWith("Z")) s = s.dropLast(1) + "+00:00"
        // ভগ্নাংশ সেকেন্ড (".123456") থাকলে বাদ দাও।
        val dot = s.indexOf('.')
        if (dot >= 0) {
            var tz = s.indexOf('+', dot)
            if (tz < 0) tz = s.indexOf('-', dot + 1)
            s = if (tz >= 0) s.substring(0, dot) + s.substring(tz)
                else s.substring(0, dot)
        }
        return try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).parse(s)?.time ?: 0L
        } catch (e: Exception) {
            try {
                val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                f.timeZone = java.util.TimeZone.getTimeZone("UTC")
                f.parse(s.take(19))?.time ?: 0L
            } catch (e2: Exception) {
                0L
            }
        }
    }

    private fun formatDate(ms: Long): String =
        SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(ms))

    /** Account পেজ + Settings সারিতে দেখানোর স্ট্যাটাস। */
    fun statusText(context: Context): String {
        if (!ServerConfig.isConfigured) return "Free for now — server not set up yet"
        val pkg = storedPackage(context)
        return when (pkg) {
            "lifetime" -> "Lifetime Premium"
            "insider" -> "Insider"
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

    /** v2.10.28 — একীভূত স্ট্যাটাস লেবেল (মুরাদের নির্দেশ
     *  ১১ ডিসেম্বর ২০২৬): হোমের Package রো আর Account-এর
     *  Status রো — দুই জায়গাতেই হুবহু একই ফরম্যাট
     *  ("Trial · 7 days left" / "Yearly · 9 Dec 2027")।
     *  main = প্যাকেজের নাম (স্বাভাবিক রং), suffix = "· …"
     *  অংশটা আলাদা রঙে (চলমান মেয়াদ সবুজ, শেষ হলে
     *  অ্যাম্বার)। suffix না থাকলে শুধু main। */
    data class StatusLabel(
        val main: String,
        val suffix: String?,
        val suffixColor: String
    ) {
        val fullText: String get() = if (suffix == null) main else "$main $suffix"
    }

    fun statusLabel(context: Context): StatusLabel {
        val green = "#81C784"
        val amber = "#FFB74D"
        return when (val pkg = storedPackage(context)) {
            "lifetime" -> StatusLabel("Lifetime", null, green)
            "insider" -> StatusLabel("Insider", null, green)
            "trial" -> {
                val left = trialDaysLeft(context)
                if (left > 0) {
                    StatusLabel(
                        "Trial",
                        "· $left day${if (left == 1L) "" else "s"} left",
                        green
                    )
                } else StatusLabel("Trial", "· expired", amber)
            }
            "monthly", "yearly" -> {
                val name = packageById(pkg)?.name ?: pkg
                val expiry = storedExpiryMs(context)
                if (expiry > System.currentTimeMillis()) {
                    StatusLabel(name, "· ${formatDate(expiry)}", green)
                } else StatusLabel(name, "· expired", amber)
            }
            else -> StatusLabel("Free", null, "#FFFFFF")
        }
    }

    /** v2.10.5 — Home Account card: short package label (trial
     *  shows days left, monthly/yearly show the expiry date).
     *  v2.10.28 — statusLabel() থেকেই আসে, যাতে হোম আর
     *  Account-এর লেখা কখনো আলাদা না হয়। */
    fun packageLabel(context: Context): String =
        statusLabel(context).fullText

    /** v2.10.20 — Account বিবরণ কার্ডের জন্য (মকআপ)।
     *  তথ্য Supabase থেকে (expiry + activation), ফোনে ক্যাশ। */
    fun packageDisplayName(context: Context): String = when (storedPackage(context)) {
        "lifetime" -> "Lifetime"
        "insider" -> "Insider"
        "trial" -> "Trial"
        "monthly" -> "Monthly"
        "yearly" -> "Yearly"
        else -> "Free"
    }

    /** Status লেবেল + রং। v2.10.28 — statusLabel() থেকেই
     *  আসে (হোমের Package রো-র সাথে হুবহু একই লেখা)। */
    fun accountStatus(context: Context): Pair<String, String> {
        val label = statusLabel(context)
        return label.fullText to label.suffixColor
    }

    /** Activated on — ফরম্যাট করা তারিখ, না জানা থাকলে null
     *  (রো লুকাবে — আন্দাজে তারিখ বসানো যাবে না)। Free-তে null। */
    fun activatedOnText(context: Context): String? {
        if (storedPackage(context) == "free") return null
        val ms = prefs(context).getLong("activation_ms", 0L)
        return if (ms > 0) formatDate(ms) else null
    }

    /** Expires on — Lifetime/Insider-এ "Never expires";
     *  Free-তে null (রো লুকাবে)। */
    fun expiresOnText(context: Context): String? {
        return when (storedPackage(context)) {
            "lifetime", "insider" -> "Never expires"
            "trial", "monthly", "yearly" -> {
                val e = storedExpiryMs(context)
                if (e > 0) formatDate(e) else null
            }
            else -> null
        }
    }

    data class PendingPayment(
        val trxId: String,
        val packageId: String,
        val timeMs: Long,
        /** "bkash" বা "nagad" — কোন মাধ্যমে পেমেন্ট করা হয়েছে। */
        val method: String = "bkash"
    )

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
                        o.optLong("time_ms", 0L),
                        o.optString("method", "bkash")
                    )
                )
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** পেমেন্ট মাধ্যমের দেখানোর নাম ("bkash"→bKash, "nagad"→Nagad)। */
    fun methodName(method: String): String =
        if (method == "nagad") "Nagad" else "bKash"

    /**
     * বিকাশ/নগদ পেমেন্ট জমা (ম্যানুয়াল পথ): TrxID ফোনে সেভ হয়
     * (মুরাদ অ্যাপে দেখে যাচাই করবেন) আর Supabase কনফিগার
     * থাকলে payments টেবিলেও pending রো হিসেবে যায়।
     * TODO(v2.10.0-পরে): বিকাশ মার্চেন্ট API (tokenized
     * checkout) বসলে এখানেই অটো-ভেরিফাই হবে — তখন এই
     * ম্যানুয়াল জমার জায়গায় API কল বসবে।
     */
    fun submitPayment(
        context: Context,
        trxId: String,
        packageId: String,
        method: String,
        callback: (Boolean, String) -> Unit
    ) {
        val cleanTrx = trxId.trim()
        if (cleanTrx.isEmpty()) {
            callback(false, "Enter the ${methodName(method)} transaction ID first")
            return
        }
        val def = packageById(packageId)
            ?: run { callback(false, "Choose a package first"); return }
        val session = AuthRepository.currentSession(context)
        if (session == null) {
            callback(false, "Log in first, then submit the payment")
            return
        }
        // ফোনে সেভ — মুরাদ পরে যাচাই করবেন (মাধ্যমসহ)।
        val existing = pendingPayments(context).toMutableList()
        existing.add(0, PendingPayment(cleanTrx, packageId, System.currentTimeMillis(), method))
        val arr = JSONArray()
        existing.take(20).forEach { p ->
            arr.put(
                JSONObject()
                    .put("trx_id", p.trxId)
                    .put("package", p.packageId)
                    .put("time_ms", p.timeMs)
                    .put("method", p.method)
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
