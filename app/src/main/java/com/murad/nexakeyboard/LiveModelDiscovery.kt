package com.murad.nexakeyboard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * v2.9.6 — SVW-র মডেল ডিসকভারি (hd0.java / jh4.java):
 * রানটাইমে REST GET /v1beta/models ডেকে bidiGenerateContent
 * সমর্থন করে এমন Live মডেল খুঁজে স্কোর করে সেরা ২টা নেয়,
 * ৬ ঘণ্টা ক্যাশ করে। ডিসকভারি ফেল করলে বিল্ট-ইন ক্রম
 * (৩.১ আগে): gemini-3.1-flash-live-preview →
 * gemini-3.8-live।
 *
 * discover() ব্লকিং — Live worker থ্রেড থেকে ডাকতে হবে,
 * main থ্রেড থেকে নয়।
 */
object LiveModelDiscovery {
    const val MODELS_URL =
        "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000"
    val BUILTIN_MODELS = listOf("gemini-3.1-flash-live-preview", "gemini-3.8-live")
    private const val CACHE_TTL_MS = 21_600_000L // ৬ ঘণ্টা (SVW ye1.f/g)
    private const val PREFS_NAME = "nexa_live_models"
    private const val KEY_MODELS = "models_json"
    private const val KEY_CACHED_AT = "cached_at"
    private const val MAX_MODELS = 2
    // v2.9.9 — SVW ye1.h/live_text_rejected: TEXT মোডালিটি
    // প্রত্যাখ্যান করা মডেলের নাম (পরের সেশনে সরাসরি AUDIO)।
    private const val KEY_TEXT_REJECTED = "live_text_rejected"
    // v2.9.12 — ক্যাশ কোন কী দিয়ে লেখা, তার হ্যাশ (কী-র
    // মান কখনো prefs-এ লেখা হয় না)।
    private const val KEY_CACHE_KEY = "cache_key_hash"

    // v2.9.8-diag — diag দিলে ডিসকভারির উৎস লগে যায়
    // (ক্যাশ/তাজা/বিল্ট-ইন + কোন key দিয়ে — মাস্ক করা;
    // key-র মান কখনো লগ হয় না)।
    fun discover(apiKey: String, context: Context?, diag: ((String) -> Unit)? = null): List<String> {
        if (context != null) {
            readCache(context, apiKey)?.let {
                diag?.invoke("LIVE discovery cache models=$it key=${SettingsStore.maskApiKey(apiKey)}")
                return it
            }
        }
        val found = try {
            fetchModels(apiKey)
        } catch (e: Exception) {
            diag?.invoke("LIVE discovery fetch fail: ${e.message}")
            emptyList()
        }
        val ranked = filterAndRank(found)
        if (ranked.isEmpty()) {
            diag?.invoke("LIVE discovery builtin models=$BUILTIN_MODELS key=${SettingsStore.maskApiKey(apiKey)}")
            return BUILTIN_MODELS
        }
        if (context != null) saveCache(context, ranked, apiKey)
        diag?.invoke("LIVE discovery fresh models=$ranked key=${SettingsStore.maskApiKey(apiKey)}")
        return ranked
    }

    /** v2.9.9 — এই মডেলে TEXT মোডালিটি প্রত্যাখ্যাত হয়েছিল
     *  কিনা (SVW live_text_rejected ধাঁচে)। */
    fun isTextRejected(context: Context?, model: String): Boolean {
        if (context == null) return false
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getStringSet(KEY_TEXT_REJECTED, emptySet())?.contains(model) == true
        } catch (e: Exception) {
            false
        }
    }

    /** v2.9.9 — মডেলটা TEXT-প্রত্যাখ্যাত হিসেবে মনে রাখো
     *  (মডেলের নাম শুধু — key-র মান কখনো লেখা হয় না)। */
    fun rememberTextRejected(context: Context?, model: String) {
        if (context == null) return
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val set = prefs.getStringSet(KEY_TEXT_REJECTED, emptySet())?.toMutableSet() ?: mutableSetOf()
            if (set.add(model)) {
                prefs.edit().putStringSet(KEY_TEXT_REJECTED, set).apply()
            }
        } catch (e: Exception) {
        }
    }

    /** স্কোর (SVW jh4.java): flash +1000, live +400,
     *  native-audio −3000, ভার্সন major×100 + minor×10। */
    fun scoreModel(name: String): Int {
        val lower = name.lowercase()
        var score = 0
        if ("flash" in lower) score += 1000
        if ("live" in lower) score += 400
        if ("native-audio" in lower) score -= 3000
        val m = Regex("(\\d+)\\.(\\d+)").find(name)
        if (m != null) {
            val major = m.groupValues[1].toIntOrNull() ?: 0
            val minor = m.groupValues[2].toIntOrNull() ?: 0
            score += major * 100 + minor * 10
        }
        return score
    }

    /** bidiGenerateContent সমর্থন করে এমন নাম থেকে বাদ
     *  দেওয়ার মতো (transcribe/translate/tts/thinking/image)
     *  সরিয়ে স্কোরে সাজিয়ে সেরা ২টা নাও। */
    fun filterAndRank(names: List<String>): List<String> {
        val excluded = listOf("transcribe", "translate", "tts", "thinking", "image")
        return names
            .map { it.removePrefix("models/") }
            .filter { name ->
                val lower = name.lowercase()
                excluded.none { it in lower }
            }
            .sortedByDescending { scoreModel(it) }
            .take(MAX_MODELS)
    }

    private fun fetchModels(apiKey: String): List<String> {
        val conn = (URL(MODELS_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("x-goog-api-key", apiKey)
            connectTimeout = 5000
            readTimeout = 5000
        }
        try {
            if (conn.responseCode != 200) return emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val models = JSONObject(body).optJSONArray("models") ?: return emptyList()
            val out = mutableListOf<String>()
            for (i in 0 until models.length()) {
                val obj = models.optJSONObject(i) ?: continue
                val name = obj.optString("name")
                if (name.isBlank()) continue
                val methods = obj.optJSONArray("supportedGenerationMethods")
                var supportsBidi = false
                if (methods != null) {
                    for (j in 0 until methods.length()) {
                        if (methods.optString(j) == "bidiGenerateContent") {
                            supportsBidi = true
                            break
                        }
                    }
                }
                if (supportsBidi) out.add(name)
            }
            return out
        } finally {
            try { conn.disconnect() } catch (e: Exception) { }
        }
    }

    /** API কী-র SHA-256 হ্যাশের প্রথম ১৬ অক্ষর — ক্যাশ
     *  কোন কী-র, সেটা চেনার জন্য (কী-র মান নয়)। */
    private fun keyHash(apiKey: String): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256").digest(apiKey.toByteArray(Charsets.UTF_8))
            digest.joinToString("") { "%02x".format(it) }.take(16)
        } catch (e: Exception) {
            apiKey.hashCode().toString()
        }
    }

    private fun readCache(context: Context, apiKey: String): List<String>? {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            // v2.9.12 — অন্য কী-র ক্যাশ নয়: হ্যাশ না মিললে
            // তাজা ডিসকভারি (পুরনো ক্যাশে আটকে থাকা মডেল
            // তালিকা নতুন কী-র জন্য ভুল হতে পারে)।
            if (prefs.getString(KEY_CACHE_KEY, null) != keyHash(apiKey)) return null
            val cachedAt = prefs.getLong(KEY_CACHED_AT, 0L)
            if (cachedAt == 0L || System.currentTimeMillis() - cachedAt > CACHE_TTL_MS) return null
            val raw = prefs.getString(KEY_MODELS, null) ?: return null
            val arr = JSONArray(raw)
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val name = arr.optString(i)
                if (name.isNotBlank()) out.add(name)
            }
            out.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }

    private fun saveCache(context: Context, models: List<String>, apiKey: String) {
        try {
            val arr = JSONArray()
            models.forEach { arr.put(it) }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_MODELS, arr.toString())
                .putLong(KEY_CACHED_AT, System.currentTimeMillis())
                .putString(KEY_CACHE_KEY, keyHash(apiKey))
                .apply()
        } catch (e: Exception) {
        }
    }
}
