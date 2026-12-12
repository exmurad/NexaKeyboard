package com.murad.nexakeyboard

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * v2.10.0 — Supabase Auth (REST API, OkHttp — নতুন ডিপেন্ডেন্সি নেই)।
 *
 * লগইন দুইভাবেই চলে (মুরাদের সিদ্ধান্ত, ৯ ডিসেম্বর ২০২৬):
 *  ১. ইউজার আইডি (ইমেইল) + পাসওয়ার্ড — signup / signin।
 *  ২. Google ওয়ান-ট্যাপ — Supabase-এর authorize URL ব্রাউজারে
 *     খুলে, deep-link (com.murad.nexakeyboard://oauth2) দিয়ে
 *     অ্যাপে ফেরা; টোকেন URL fragment-এ আসে।
 * Google দিয়ে সাইন-আপ করা অ্যাকাউন্টেও পরে ওই ইমেইলে
 * পাসওয়ার্ড রিসেট/সেট করা যায় (resetPassword — Supabase-র
 * recover এন্ডপয়েন্ট; Google-যাচাই করা ইমেইল বলেই এটা চলে) —
 * দুটো পথ একই অ্যাকাউন্টে মিলবে।
 *
 * সেশন SharedPreferences "nexa_auth"-এ থাকে (access + refresh
 * টোকেন, user id, email)। টোকেনের মান কখনো লগে লেখা হয় না।
 * সার্ভার কনফিগার না থাকলে (ServerConfig খালি) প্রতিটা কল
 * Fail("not configured") ফেরত দেয় — অ্যাপ তখন আগের মতোই
 * চলবে, লগইন UI "not set up yet" দেখাবে।
 *
 * সব কল ব্যাকগ্রাউন্ড থ্রেডে; callback মূল থ্রেডে আসে।
 */
object AuthRepository {

    private const val PREFS = "nexa_auth"
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    data class Session(
        val accessToken: String,
        val refreshToken: String,
        val userId: String,
        val email: String,
        val expiresAtMs: Long,
        val name: String = "",
        val phone: String = ""
    )

    sealed class AuthResult {
        data class Ok(val session: Session) : AuthResult()
        /** Supabase ইমেইল কনফার্মেশন চায় — সেশন এখনো আসেনি;
         *  ইউজারকে ইমেইলের লিংকে ক্লিক করতে হবে। */
        object NeedsEmailConfirmation : AuthResult()
        /** v2.10.3 — ওই ইমেইলে অ্যাকাউন্ট আগেই খোলা আছে
         *  (signup উত্তরে user.identities খালি)। */
        object AlreadyExists : AuthResult()
        data class Fail(val reason: String) : AuthResult()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun currentSession(context: Context): Session? {
        val p = prefs(context)
        val token = p.getString("access_token", null) ?: return null
        val refresh = p.getString("refresh_token", "") ?: ""
        val userId = p.getString("user_id", "") ?: ""
        val email = p.getString("email", "") ?: ""
        if (userId.isBlank()) return null
        return Session(
            token, refresh, userId, email,
            p.getLong("expires_at_ms", 0L),
            p.getString("name", "") ?: "",
            p.getString("phone", "") ?: ""
        )
    }

    fun currentEmail(context: Context): String? =
        currentSession(context)?.email?.takeIf { it.isNotBlank() }

    fun isLoggedIn(context: Context): Boolean = currentSession(context) != null

    private fun saveSession(context: Context, session: Session) {
        prefs(context).edit()
            .putString("access_token", session.accessToken)
            .putString("refresh_token", session.refreshToken)
            .putString("user_id", session.userId)
            .putString("email", session.email)
            .putLong("expires_at_ms", session.expiresAtMs)
            .putString("name", session.name)
            .putString("phone", session.phone)
            .apply()
    }

    private fun clearSession(context: Context) {
        prefs(context).edit().clear().apply()
    }

    private fun post(path: String, body: JSONObject, token: String? = null): Pair<Int, String?> {
        val url = ServerConfig.SUPABASE_URL.trimEnd('/') + path
        val reqBuilder = Request.Builder()
            .url(url)
            .addHeader("apikey", ServerConfig.SUPABASE_ANON_KEY)
            .addHeader("Content-Type", "application/json")
        if (token != null) reqBuilder.addHeader("Authorization", "Bearer $token")
        else reqBuilder.addHeader("Authorization", "Bearer " + ServerConfig.SUPABASE_ANON_KEY)
        val req = reqBuilder
            .post(body.toString().toRequestBody(JSON))
            .build()
        client.newCall(req).execute().use { resp ->
            return resp.code to resp.body?.string()
        }
    }

    private fun put(path: String, body: JSONObject, token: String): Pair<Int, String?> {
        val url = ServerConfig.SUPABASE_URL.trimEnd('/') + path
        val req = Request.Builder()
            .url(url)
            .addHeader("apikey", ServerConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Content-Type", "application/json")
            .put(body.toString().toRequestBody(JSON))
            .build()
        client.newCall(req).execute().use { resp ->
            return resp.code to resp.body?.string()
        }
    }

    private fun get(path: String, token: String): Pair<Int, String?> {
        val url = ServerConfig.SUPABASE_URL.trimEnd('/') + path
        val req = Request.Builder()
            .url(url)
            .addHeader("apikey", ServerConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            return resp.code to resp.body?.string()
        }
    }

    /** Supabase-র ভুল-জবাব থেকে মানুষের পড়ার মতো কারণ। */
    private fun errorReason(code: Int, body: String?): String {
        val msg = try {
            JSONObject(body ?: "").optString("msg").takeIf { it.isNotBlank() }
                ?: JSONObject(body ?: "").optString("message")
        } catch (e: Exception) {
            ""
        }
        // v2.10.3 — কনফার্মেশন বন্ধ থাকলে আগে থেকে থাকা ইমেইলে
        // GoTrue 400 "User already registered" দেয়।
        if (msg?.contains("already registered", ignoreCase = true) == true) {
            return "Account already exists — log in with your password"
        }
        val detail = if (!msg.isNullOrBlank()) " — ${msg.take(120)}" else ""
        return when (code) {
            400 -> "Invalid email or password$detail"
            401 -> "Not authorized$detail"
            422 -> "Check the email and password$detail"
            429 -> "Too many tries — try again later"
            else -> "Login failed ($code)$detail"
        }
    }

    private fun sessionFromJson(root: JSONObject): Session? {
        val access = root.optString("access_token")
        val refresh = root.optString("refresh_token")
        val user = root.optJSONObject("user") ?: return null
        val userId = user.optString("id")
        val email = user.optString("email")
        if (access.isBlank() || userId.isBlank()) return null
        val expiresIn = root.optLong("expires_in", 3600L)
        val meta = user.optJSONObject("user_metadata")
        val name = meta?.optString("name")?.takeIf { it.isNotBlank() }
            ?: meta?.optString("full_name") ?: ""
        val phone = meta?.optString("phone") ?: ""
        return Session(
            access, refresh, userId, email,
            System.currentTimeMillis() + expiresIn * 1000L,
            name, phone
        )
    }

    /** সাইন-আপ/লগইনের পর profiles টেবিলে নিজের রো আছে কি না
     *  নিশ্চিত করো (PostgREST upsert — ব্যর্থ হলেও লগইন আটকাবে
     *  না)। v2.10.2: body-তে `package` পাঠানো হয় না — আগে
     *  "free" পাঠানোয় প্রতিবার লগইনে মুরাদের দেওয়া প্যাকেজ
     *  (Insider/প্রিমিয়াম) মুছে যেত। নতুন রো ট্রিগার
     *  (handle_new_user) এমনিতেই package 'free' দিয়ে বানায়। */
    private fun ensureProfile(
        context: Context,
        session: Session,
        onSynced: ((Boolean) -> Unit)? = null
    ) {
        if (!ServerConfig.isConfigured) {
            onSynced?.invoke(false)
            return
        }
        try {
            val body = JSONObject()
                .put("id", session.userId)
                .put("email", session.email)
                .put("device_ids", org.json.JSONArray().put(LicenseManager.deviceId(context)))
            // v2.10.20 — trial_used শুধু true হলে পাঠাও: false
            // পাঠালে অন্য ডিভাইসে নেওয়া ট্রায়ালের সার্ভার-চিহ্ন
            // মুছে যেত (merge-duplicates upsert)।
            if (LicenseManager.isTrialUsed(context)) body.put("trial_used", true)
            val url = ServerConfig.SUPABASE_URL.trimEnd('/') + "/rest/v1/profiles"
            val req = Request.Builder()
                .url(url)
                .addHeader("apikey", ServerConfig.SUPABASE_ANON_KEY)
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Prefer", "resolution=merge-duplicates")
                .post(body.toString().toRequestBody(JSON))
                .build()
            client.newCall(req).execute().close()
        } catch (e: Exception) {
            // best-effort — লগইন চলবে, প্রোফাইল পরে সিঙ্ক হবে।
        }
        // লগইনের পরপরই সার্ভারের প্যাকেজটা ফোনে নামাও (দিনে
        // একবারের নিয়ম না মেনে) — মুরাদের দেওয়া Insider/
        // প্রিমিয়াম সাথে সাথে চালু হবে। v2.10.26 — onSynced
        // সিঙ্ক শেষে মূল থ্রেডে ডাকা হয় (অটো-ট্রায়ালের হুক)।
        LicenseManager.syncLicenseNow(context, onSynced)
    }

    /** access token-এর মেয়াদ (১ ঘণ্টা) পার হলে refresh_token
     *  দিয়ে নতুন সেশন আনো — দিনে একবারের লাইসেন্স sync-এর
     *  জন্য (v2.10.2)। ব্যর্থ হলে null (লাইসেন্স অপরিবর্তিত)। */
    fun refreshSession(context: Context): Session? {
        val cur = currentSession(context) ?: return null
        if (cur.refreshToken.isBlank()) return null
        return try {
            val (code, body) = post(
                "/auth/v1/token?grant_type=refresh_token",
                JSONObject().put("refresh_token", cur.refreshToken)
            )
            if (code !in 200..299) return null
            val s = sessionFromJson(JSONObject(body ?: "{}")) ?: return null
            saveSession(context, s)
            s
        } catch (e: Exception) {
            null
        }
    }

    /** নিজের profile রো — লাইসেন্স sync-এর GET। RLS "Users can
     *  read own profile" পলিসি এই কলকে অনুমতি দেয় (নিজের access
     *  token দিয়ে)। v2.10.20: package_expiry-র সাথে updated_at
     *  (activation), trial_started_at (trial-এর activation) আর
     *  trial_used (অ্যাকাউন্ট-ভিত্তিক ট্রায়াল-চেক) —ও আসে। */
    fun fetchOwnProfile(session: Session): Pair<Int, String?> =
        get(
            "/rest/v1/profiles?select=package,package_expiry,updated_at,trial_started_at,trial_used&id=eq.${session.userId}",
            session.accessToken
        )

    /** v2.10.20 — এই ডিভাইসে আগে কোনো অ্যাকাউন্টে ট্রায়াল হয়েছে
     *  কিনা (Supabase RPC has_device_trialed — SECURITY DEFINER;
     *  profiles.device_ids-এ খোঁজে)। true/false; null = জানা
     *  যায়নি (ফাংশন নেই/নেট নেই) — তখন আটকানো যাবে না। */
    fun hasDeviceTrialed(session: Session, deviceId: String): Boolean? {
        if (!ServerConfig.isConfigured) return null
        return try {
            val (code, body) = post(
                "/rest/v1/rpc/has_device_trialed",
                JSONObject().put("p_device_id", deviceId),
                session.accessToken
            )
            if (code !in 200..299) null
            else if (body?.trim() == "true") true
            else if (body?.trim() == "false") false
            else null
        } catch (e: Exception) {
            null
        }
    }

    /** signup উত্তরে user.identities খালি = ওই ইমেইলে অ্যাকাউন্ট
     *  আগেই খোলা আছে (GoTrue নতুন ইউজারে একটা identity দেয়)। */
    private fun isAlreadyRegistered(root: JSONObject): Boolean {
        val user = root.optJSONObject("user") ?: return false
        val ids = user.optJSONArray("identities") ?: return false
        return ids.length() == 0
    }

    fun signUp(context: Context, email: String, password: String, name: String, phone: String, callback: (AuthResult) -> Unit) {
        if (!ServerConfig.isConfigured) {
            mainHandler.post { callback(AuthResult.Fail("Server not set up yet")) }
            return
        }
        Thread {
            val result: AuthResult = try {
                val (code, body) = post(
                    "/auth/v1/signup",
                    JSONObject().put("email", email).put("password", password)
                        .put("data", JSONObject().put("name", name).put("phone", phone))
                )
                if (code !in 200..299) {
                    AuthResult.Fail(errorReason(code, body))
                } else {
                    val root = JSONObject(body ?: "{}")
                    val session = sessionFromJson(root)
                    if (session != null) {
                        saveSession(context, session)
                        ensureProfile(context, session)
                        AuthResult.Ok(session)
                    } else if (isAlreadyRegistered(root)) {
                        // v2.10.3 — আগে থেকে থাকা ইমেইল: Supabase
                        // নতুন অ্যাকাউন্টের মতোই সেশন ছাড়া ২০০
                        // ফেরত দেয় (ইমেইল আছে কিনা জানায় না)।
                        AuthResult.AlreadyExists
                    } else {
                        // সেশন আসেনি = ইমেইল কনফার্মেশন চালু আছে।
                        AuthResult.NeedsEmailConfirmation
                    }
                }
            } catch (e: java.net.UnknownHostException) {
                AuthResult.Fail("No internet — check connection")
            } catch (e: Exception) {
                AuthResult.Fail("Sign up failed — ${e.message ?: "network error"}")
            }
            mainHandler.post { callback(result) }
        }.start()
    }

    fun signIn(
        context: Context,
        email: String,
        password: String,
        onSynced: ((Boolean) -> Unit)? = null,
        callback: (AuthResult) -> Unit
    ) {
        if (!ServerConfig.isConfigured) {
            mainHandler.post { callback(AuthResult.Fail("Server not set up yet")) }
            return
        }
        Thread {
            val result: AuthResult = try {
                val (code, body) = post(
                    "/auth/v1/token?grant_type=password",
                    JSONObject().put("email", email).put("password", password)
                )
                if (code !in 200..299) {
                    AuthResult.Fail(errorReason(code, body))
                } else {
                    val session = sessionFromJson(JSONObject(body ?: "{}"))
                    if (session != null) {
                        saveSession(context, session)
                        ensureProfile(context, session, onSynced)
                        AuthResult.Ok(session)
                    } else {
                        AuthResult.Fail("Sign in failed — empty reply")
                    }
                }
            } catch (e: java.net.UnknownHostException) {
                AuthResult.Fail("No internet — check connection")
            } catch (e: Exception) {
                AuthResult.Fail("Sign in failed — ${e.message ?: "network error"}")
            }
            mainHandler.post { callback(result) }
        }.start()
    }

    /** পাসওয়ার্ড রিসেট: Supabase ওই ইমেইলে রিসেট-লিংক পাঠায়।
     *  Google দিয়ে সাইন-আপ করা অ্যাকাউন্টেও চলে (ইমেইল
     *  Google-যাচাই করা বলেই); লিংকে ক্লিক করে নতুন পাসওয়ার্ড
     *  সেট করলে পরে আইডি+পাসওয়ার্ড দিয়েও লগইন করা যাবে। */
    fun resetPassword(email: String, callback: (Boolean, String) -> Unit) {
        if (!ServerConfig.isConfigured) {
            mainHandler.post { callback(false, "Server not set up yet") }
            return
        }
        Thread {
            val result: Pair<Boolean, String> = try {
                val (code, body) = post(
                    "/auth/v1/recover",
                    JSONObject().put("email", email)
                )
                if (code in 200..299) {
                    true to "Reset link sent to $email — check your inbox"
                } else {
                    false to errorReason(code, body)
                }
            } catch (e: java.net.UnknownHostException) {
                false to "No internet — check connection"
            } catch (e: Exception) {
                false to "Reset failed — ${e.message ?: "network error"}"
            }
            mainHandler.post { callback(result.first, result.second) }
        }.start()
    }

    /** v2.10.22 (2) — রিসেট-লিংকের deep-link চেনো:
     *  fragment-এ type=recovery থাকলে access_token ফেরত দাও
     *  (লগইন নয় — নতুন পাসওয়ার্ডের ফরম খুলবে); অন্য type
     *  (বা type নেই — Google লগইন) হলে null। টোকেনটা কোথাও
     *  সেভ করা হয় না — শুধু updatePassword-এর একবারের কাজে। */
    fun recoveryToken(uri: Uri): String? {
        val fragment = uri.fragment ?: uri.encodedFragment ?: ""
        val params = fragment.split("&").mapNotNull {
            val kv = it.split("=", limit = 2)
            if (kv.size == 2) kv[0] to Uri.decode(kv[1]) else null
        }.toMap()
        if (params["type"] != "recovery") return null
        return params["access_token"]?.takeIf { it.isNotBlank() }
    }

    /** v2.10.22 (2+3) — নতুন পাসওয়ার্ড বসাও (PUT /auth/v1/user):
     *  recovery টোকেনে (রিসেট-ফরম) বা বর্তমান সেশনের টোকেনে
     *  (Change password)। সফল হলে 200 + ইউজার JSON আসে। */
    fun updatePassword(accessToken: String, newPassword: String, callback: (Boolean, String) -> Unit) {
        if (!ServerConfig.isConfigured) {
            mainHandler.post { callback(false, "Server not set up yet") }
            return
        }
        Thread {
            val result: Pair<Boolean, String> = try {
                val (code, body) = put(
                    "/auth/v1/user",
                    JSONObject().put("password", newPassword),
                    accessToken
                )
                if (code in 200..299) {
                    true to "Password changed"
                } else {
                    false to errorReason(code, body)
                }
            } catch (e: java.net.UnknownHostException) {
                false to "No internet — check connection"
            } catch (e: Exception) {
                false to "Password change failed — ${e.message ?: "network error"}"
            }
            mainHandler.post { callback(result.first, result.second) }
        }.start()
    }

    /** v2.10.22 (3) — /auth/v1/user থেকে app_metadata.providers:
     *  শুধু ["google"] হলে অ্যাকাউন্টের পাসওয়ার্ড নেই (Google
     *  দিয়ে সাইন-আপ) — Change password তখন "Set password"
     *  হিসেবে দেখাবে। null = জানা যায়নি (তখন পুরোনো
     *  পাসওয়ার্ডসহ ফরমই — নিরাপদ ডিফল্ট)। */
    fun fetchUserProviders(accessToken: String, callback: (List<String>?) -> Unit) {
        if (!ServerConfig.isConfigured || accessToken.isBlank()) {
            mainHandler.post { callback(null) }
            return
        }
        Thread {
            val providers: List<String>? = try {
                val (code, body) = get("/auth/v1/user", accessToken)
                if (code !in 200..299) null
                else {
                    val meta = JSONObject(body ?: "{}").optJSONObject("app_metadata")
                    val arr = meta?.optJSONArray("providers")
                    if (arr == null) null
                    else (0 until arr.length()).map { arr.optString(it) }
                }
            } catch (e: Exception) {
                null
            }
            mainHandler.post { callback(providers) }
        }.start()
    }

    /** v2.10.34 — Account পেজের নাম/ফোন: user_metadata থেকে
     *  এনে ক্যাশে রাখে (আগের লগইনে ক্যাশ হয়নি এমন ইউজারের
     *  জন্য)। ব্যর্থ হলে ফাঁকা — রো লুকানোই থাকবে। */
    fun fetchUserNamePhone(
        context: Context,
        session: Session,
        callback: (String, String) -> Unit
    ) {
        if (!ServerConfig.isConfigured || session.accessToken.isBlank()) {
            mainHandler.post { callback("", "") }
            return
        }
        Thread {
            var name = ""
            var phone = ""
            try {
                val (code, body) = get("/auth/v1/user", session.accessToken)
                if (code in 200..299) {
                    val meta = JSONObject(body ?: "{}")
                        .optJSONObject("user_metadata")
                    name = meta?.optString("name")?.takeIf { it.isNotBlank() }
                        ?: meta?.optString("full_name") ?: ""
                    phone = meta?.optString("phone") ?: ""
                    if (name.isNotBlank() || phone.isNotBlank()) {
                        prefs(context).edit()
                            .putString("name", name)
                            .putString("phone", phone)
                            .apply()
                    }
                }
            } catch (e: Exception) {
                // নেট নেই — রো লুকানো থাকবে, পরে আবার চেষ্টা হবে।
            }
            mainHandler.post { callback(name, phone) }
        }.start()
    }

    /** v2.10.35 — মোবাইল নম্বর একবার যোগ (মুরাদ): Google
     *  লগইনে ফোন থাকে না; Account পেজ থেকে একবার যোগ করা
     *  যাবে, তারপর অ্যাপ থেকে বদলানো যাবে না (সাপোর্টে
     *  যোগাযোগ)। সার্ভারে আগে থেকেই নম্বর থাকলে যোগ হবে
     *  না — GET দিয়ে যাচাই করে তবেই PUT, যাতে পুরনো
     *  নম্বর কোনোভাবেই ওভাররাইট না হয়। user_metadata-র
     *  বাকি ফিল্ড (নাম ইত্যাদি) হুবহু রেখে শুধু phone
     *  যোগ হয়; profiles টেবিলেও best-effort বসে। */
    fun addPhoneNumber(
        context: Context,
        session: Session,
        phone: String,
        callback: (Boolean, String) -> Unit
    ) {
        if (!ServerConfig.isConfigured) {
            mainHandler.post { callback(false, "Server not set up yet") }
            return
        }
        Thread {
            val result: Pair<Boolean, String> = try {
                val (gCode, gBody) = get("/auth/v1/user", session.accessToken)
                if (gCode !in 200..299) {
                    false to errorReason(gCode, gBody)
                } else {
                    val meta = JSONObject(gBody ?: "{}")
                        .optJSONObject("user_metadata") ?: JSONObject()
                    val existing = meta.optString("phone")
                    if (existing.isNotBlank()) {
                        prefs(context).edit().putString("phone", existing).apply()
                        false to "A phone number is already saved on this account"
                    } else {
                        meta.put("phone", phone)
                        val (code, body) = put(
                            "/auth/v1/user",
                            JSONObject().put("data", meta),
                            session.accessToken
                        )
                        if (code in 200..299) {
                            prefs(context).edit().putString("phone", phone).apply()
                            try {
                                val url = ServerConfig.SUPABASE_URL.trimEnd('/') +
                                    "/rest/v1/profiles?id=eq." + session.userId
                                val req = Request.Builder()
                                    .url(url)
                                    .addHeader("apikey", ServerConfig.SUPABASE_ANON_KEY)
                                    .addHeader(
                                        "Authorization",
                                        "Bearer ${session.accessToken}"
                                    )
                                    .patch(
                                        JSONObject().put("phone", phone)
                                            .toString().toRequestBody(JSON)
                                    )
                                    .build()
                                client.newCall(req).execute().close()
                            } catch (e: Exception) {
                                // profiles-এ phone কলাম না থাকলে
                                // metadata-রটাই যথেষ্ট।
                            }
                            true to "Phone number saved"
                        } else {
                            false to errorReason(code, body)
                        }
                    }
                }
            } catch (e: java.net.UnknownHostException) {
                false to "No internet — check connection"
            } catch (e: Exception) {
                false to "Could not save — ${e.message ?: "network error"}"
            }
            mainHandler.post { callback(result.first, result.second) }
        }.start()
    }

    /** Google ওয়ান-ট্যাপ: এই URL ব্রাউজারে খুলতে হবে; Supabase
     *  Google লগইনের পর OAUTH_REDIRECT deep-link-এ ফেরত পাঠাবে। */
    fun googleAuthUrl(): String? {
        if (!ServerConfig.isConfigured) return null
        val redirect = URLEncoder.encode(ServerConfig.OAUTH_REDIRECT, "UTF-8")
        return ServerConfig.SUPABASE_URL.trimEnd('/') +
            "/auth/v1/authorize?provider=google&redirect_to=$redirect"
    }

    /** Deep-link থেকে ফেরা: fragment-এ access_token থাকে
     *  (#access_token=...&refresh_token=...&expires_in=...);
     *  তারপর /auth/v1/user দিয়ে id/email নিয়ে সেশন সেভ করো। */
    fun handleOAuthRedirect(
        context: Context,
        uri: Uri,
        onSynced: ((Boolean) -> Unit)? = null,
        callback: (AuthResult) -> Unit
    ) {
        val fragment = uri.fragment ?: uri.encodedFragment ?: ""
        val params = fragment.split("&").mapNotNull {
            val kv = it.split("=", limit = 2)
            if (kv.size == 2) kv[0] to Uri.decode(kv[1]) else null
        }.toMap()
        val access = params["access_token"] ?: ""
        val refresh = params["refresh_token"] ?: ""
        if (access.isBlank()) {
            val err = params["error_description"] ?: params["error"] ?: "Google sign-in failed"
            mainHandler.post { callback(AuthResult.Fail(err.take(120))) }
            return
        }
        Thread {
            val result: AuthResult = try {
                val (code, body) = get("/auth/v1/user", access)
                if (code !in 200..299) {
                    AuthResult.Fail(errorReason(code, body))
                } else {
                    val user = JSONObject(body ?: "{}")
                    val userId = user.optString("id")
                    val email = user.optString("email")
                    if (userId.isBlank()) {
                        AuthResult.Fail("Google sign-in failed — empty reply")
                    } else {
                        val expiresIn = params["expires_in"]?.toLongOrNull() ?: 3600L
                        val meta = user.optJSONObject("user_metadata")
                        val gName = meta?.optString("name")?.takeIf { it.isNotBlank() }
                            ?: meta?.optString("full_name") ?: ""
                        val session = Session(
                            access, refresh, userId, email,
                            System.currentTimeMillis() + expiresIn * 1000L,
                            gName, meta?.optString("phone") ?: ""
                        )
                        saveSession(context, session)
                        ensureProfile(context, session, onSynced)
                        AuthResult.Ok(session)
                    }
                }
            } catch (e: java.net.UnknownHostException) {
                AuthResult.Fail("No internet — check connection")
            } catch (e: Exception) {
                AuthResult.Fail("Google sign-in failed — ${e.message ?: "network error"}")
            }
            mainHandler.post { callback(result) }
        }.start()
    }

    fun signOut(context: Context) {
        val session = currentSession(context)
        clearSession(context)
        LicenseManager.clearLocalLicense(context)
        if (!ServerConfig.isConfigured || session == null) return
        Thread {
            try {
                post("/auth/v1/logout", JSONObject(), token = session.accessToken)
            } catch (e: Exception) {
                // best-effort — লোকাল সেশন আগেই মুছে গেছে।
            }
        }.start()
    }
}
