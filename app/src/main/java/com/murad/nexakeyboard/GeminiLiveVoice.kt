package com.murad.nexakeyboard

import android.content.Context
import android.util.Base64
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * v2.9.0 — Gemini Live লাইভ ট্রান্সক্রিপশন (v2.7.57-এর
 * GeminiLiveVoice-এর উপর ভিত্তি করে, নতুন করে লেখা)।
 *
 * নীতি:
 *  1. মাইক থেকে সরাসরি অডিও (AudioRecord, 16kHz PCM mono) —
 *     ক্যাপচার VoiceFileRecorder-ই করে (ফাইলই সত্যের উৎস);
 *     Live শুধু চাঙ্ক পায় (feedPcm) আর স্ট্রিম করে।
 *  2. Gemini Live-এ WebSocket স্ট্রিম (BidiGenerateContent,
 *     v1beta) — অডিও base64 PCM চাঙ্ক হিসেবে যায়; সার্ভার
 *     বলার সময়ই আংশিক (interim) লেখা দেয়, থামলে চূড়ান্ত
 *     (final) লেখা দেয়। লাইভ লেখা বলার সময়ই স্ট্রিপে দেখায়।
 *  3. মডেল (v2.9.6 — SVW-র ডিসকভারি, hd0.java/jh4.java):
 *     রানটাইমে REST GET /v1beta/models ডেকে
 *     bidiGenerateContent সমর্থন করে এমন মডেল স্কোর করে
 *     সেরা ২টা নেওয়া হয় (৬ ঘণ্টা ক্যাশ); ফেল করলে
 *     বিল্ট-ইন ক্রম gemini-3.1-flash-live-preview →
 *     gemini-3.8-live (৩.১ আগে)। হার্ডকোড প্রাইমারি নেই।
 *     প্রথমে responseModalities TEXT + inputAudio-
 *     Transcription (v2.9.9 — TEXT প্রত্যাখ্যাত হলে AUDIO
 *     দিয়ে রিট্রাই, SVW we1.a); লেখা inputTranscription
 *     (we1.A) থেকে আসে — modelTurn-টেক্সট না থাকলে A-ই
 *     চূড়ান্ত ফল।
 *  4. ফাইল ফলব্যাক — Live মাঝপথে ফেল/ডিসকানেক্ট হলে, বা
 *     থামার পর চূড়ান্ত লেখা না এলে, সার্ভিস আগের
 *     ফাইল-ভিত্তিক পুরো ট্রান্সক্রিপশন (v2.8.9 পথ) দিয়ে
 *     শেষ করে — কোনো শব্দ হারাতে পারে না। Live-এর লেখা
 *     শুধু Live সফল হলেই বসে।
 *  5. VERBATIM মোড — প্রতিটা final শুধু ওই অংশের লেখা,
 *     append করতে হয় (SMART মোড cumulative হতো — সেটা
 *     নেওয়া হয়নি)। interim শুধু দেখানোর জন্য, কমিট নয়।
 *  6. v2.9.1 — অটো VAD (অফিসিয়াল কুইকস্টার্টের মতো): সেটআপে আর
 *     realtimeInputConfig নেই — সার্ভার নিজে কথা শোনে; থামলে
 *     সেন্ডার কিউ খালি করে (সব চাঙ্ক পাঠিয়ে) তারপর
 *     audioStreamEnd পাঠায় (Hybrid VAD — সার্ভার একে immediate
 *     turn finalization বলে গণ্য করে)।
 *  7. v2.9.1 — Live ফেল হলে কারণ কোড হিসেবে যায়: onError(code,
 *     canFallbackToFile) — code ∈ {MODEL, AUTH, NETWORK,
 *     TIMEOUT, SETUP, DROPPED, NO_FINAL}। service কোডটাকে
 *     বাংলায় স্ট্রিপে দেখায় ("Live ফেল — ফাইল পথে চলছে")।
 *
 * v2.9.2 — WebSocket আর হাতে লেখা নয়: OkHttp-র
 * RealWebSocket (SVW-ও এটাই ব্যবহার করে)। হাতে-লেখা
 * SSLSocket+RFC 6455 কোড কখনো Google-এর আসল সার্ভারের
 * বিরুদ্ধে যাচাই হয়নি — সেটাই Live না-চলার প্রধান
 * সন্দেহ ছিল। JSON হাতে লেখা ছোট পার্সার (MiniJson)।
 *
 * v2.9.3 — (ক) সেটআপ ai.google.dev/api/live মিলিয়ে যাচাই:
 *  languageCodes/customVocabulary/mode VERBATIM/
 *  responseModalities TEXT/systemInstruction — সব ডক-বৈধ,
 *  ফিল্ড বদলায়নি; audioStreamEnd ডকমতো boolean true হলো
 *  (আগে {} ছিল)। (খ) সার্ভারের close কারণ আর দেখা যায়:
 *  onClosing/onClosed-এর code+reason আর onFailure-এর
 *  exception ধরে রাখা হয়, failCode-এর সাথে "CODE|detail"
 *  হিসেবে service-এ যায় — "নেট নেই"-এর আড়ালে আসল কারণ
 *  আর হারায় না। (গ) কানেক্ট টাইমআউট 10s → 30s।
 *
 * v2.9.7 — SVW-র কমিট-পথ (we1.java/qe.java case 7):
 *  LiveTranscriptBuilder এখন we1.A (inputTranscription
 *  কাঁচা জোড়া) + we1.z (modelTurn কাঁচা জোড়া) — চূড়ান্ত
 *  ফল z (JSON হলে bangla), নইলে A। সেটআপ-অপেক্ষায় আর
 *  ডেডলাইন নেই — SVW-র মতো setupComplete-র জন্য
 *  অনির্দিষ্টকাল অপেক্ষা; সকেট এরর/close-ই ল্যাডার এগোয়।
 *
 * v2.9.9 — AUDIO মোডালিটি ফলব্যাক (SVW we1.a:173):
 *  সার্ভার TEXT মোডালিটি প্রত্যাখ্যান করলে (1007, ফেল-
 *  কারণে "modal") একই মডেল+key-তে AUDIO দিয়ে রিট্রাই;
 *  লেখা inputTranscription (we1.A) থেকে আসে — modelTurn-
 *  টেক্সট না থাকলে A-ই চূড়ান্ত ফল। TEXT-প্রত্যাখ্যাত মডেল
 *  মনে রাখা হয় (live_text_rejected) — পরের সেশনে সরাসরি
 *  AUDIO। আর onClosing-এ close() ডাকা হয় — OkHttp-তে
 *  সার্ভারের close-এ onClosed আসে না যদি অ্যাপ close না
 *  ডাকে, তাই waitForSetup থামা পর্যন্ত আটকে থাকত।
 */

// ---------------------------------------------------------------------------
// MiniJson — ছোট JSON পার্সার (object/array/string/number/bool/null)।
// সার্ভারের Live মেসেজ পড়ার জন্য যথেষ্ট। কোনো Android নির্ভরতা নেই।
// ---------------------------------------------------------------------------
object MiniJson {
    fun parse(text: String): Any? = Parser(text).value()

    /** path ধরে মান নাও: String কী = map, Int = list index। না থাকলে null। */
    fun getPath(root: Any?, vararg path: Any): Any? {
        var cur: Any? = root
        for (p in path) {
            cur = when {
                cur is Map<*, *> && p is String -> cur[p]
                cur is List<*> && p is Int -> cur.getOrNull(p)
                else -> return null
            }
        }
        return cur
    }

    fun has(root: Any?, vararg path: Any): Boolean = getPath(root, *path) != null

    private class Parser(private val s: String) {
        private var i = 0
        fun value(): Any? {
            skipWs()
            if (i >= s.length) return null
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> num()
            }
        }
        private fun skipWs() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun expect(w: String) { i += w.length }
        private fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++ // {
            skipWs()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (i < s.length) {
                skipWs()
                val k = str()
                skipWs()
                if (i < s.length && s[i] == ':') i++
                m[k] = value()
                skipWs()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == '}') { i++; break }
                break
            }
            return m
        }
        private fun arr(): List<Any?> {
            val list = ArrayList<Any?>()
            i++ // [
            skipWs()
            if (i < s.length && s[i] == ']') { i++; return list }
            while (i < s.length) {
                list.add(value())
                skipWs()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == ']') { i++; break }
                break
            }
            return list
        }
        private fun str(): String {
            // s[i] == '"'
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') break
                if (c == '\\' && i < s.length) {
                    when (val e = s[i++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 <= s.length) {
                                sb.append(s.substring(i, i + 4).toIntOrNull(16)?.toChar() ?: '?')
                                i += 4
                            }
                        }
                        else -> sb.append(e)
                    }
                } else sb.append(c)
            }
            return sb.toString()
        }
        private fun num(): Double {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '-' || s[i] == '+' || s[i] == '.' || s[i] == 'e' || s[i] == 'E')) i++
            return s.substring(start, i).toDoubleOrNull() ?: 0.0
        }
    }

    /** JSON স্ট্রিং মান বানাতে escape (setup মেসেজ তৈরিতে)। */
    fun escape(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }
}

// ---------------------------------------------------------------------------
// LiveTranscriptBuilder — SVW we1.java/qe.java case 7-এর ধাঁচ:
//  - liveParts (we1.A): প্রতিটা inputTranscription.text কাঁচা
//    জোড়া হয় (raw append — স্পেস-জোড়া/ডিডাপ নয়; টুকরো
//    আধা-শব্দও হতে পারে, জোড়া দিলেই ঠিক হয়)। বলার সময়ের
//    লাইভ লেখা আর ফলব্যাক-ফাইনাল এটাই।
//  - cleanParts (we1.z): modelTurn.parts[].text (আর
//    outputTranscription.text) জমে — সিস্টেম নির্দেশনার
//    পরিষ্কার ট্রান্সক্রিপ্ট। turnComplete-এ এটাই চূড়ান্ত
//    ফল (JSON {bangla, english} হলে bangla — we1.i())।
//  - interim শুধু দেখানোর জন্য — কমিট কখনো interim দিয়ে হয় না।
// ---------------------------------------------------------------------------
class LiveTranscriptBuilder {
    private val liveParts = StringBuilder()
    private val cleanParts = StringBuilder()
    var interim: String = ""
        private set

    /** লাইভ ট্রান্সক্রিপ্ট (we1.A) — কাঁচা জোড়া। */
    val liveText: String get() = liveParts.toString().trim()

    /** পরিষ্কার ট্রান্সক্রিপ্ট (we1.z) — কাঁচা জোড়া। */
    val cleanText: String get() = cleanParts.toString().trim()

    /** চূড়ান্ত লেখা (v2.9.11 — SVW-র নিয়ম: যেটা লম্বা সেটাই;
     *  v2.9.13 — তার আগে হ্যালুসিনেশন গার্ড): AUDIO মোডে মডেল
     *  কথায় উত্তর দেয় (modelTurn inlineData audio),
     *  outputTranscription প্রায়ই আসে না — তাই z-তে ~২ শব্দ
     *  জমলেও A-তে পুরো লেখা থাকে; আগের "z থাকলেই z" নিয়মে
     *  ওই ২ শব্দই ফাইনাল হতো (২০:১৫:১৮ সেশনে ৫৩ শব্দ
     *  হারিয়েছে)। কিন্তু উল্টো বিপদও আছে: মডেল কথোপকথনের
     *  উত্তর দিলে (হ্যালুসিনেশন) z লম্বা হয়ে A-কে হারায়
     *  (২০:৪৩:০৩ সেশন: A ১২ শব্দ, z ২৪ শব্দের বানানো লেখা)।
     *  তাই A কমপক্ষে ৪ শব্দের হলে overlap মাপা হয় — z-তে
     *  A-র ৫০%-এর কম শব্দ থাকলে z বাতিল, ফাইনাল A। প্রতিধ্বনি
     *  (echo) ~১০০% মেলে, তাই সেটা longest-নিয়মে যতিচিহ্নসহ
     *  জিততে পারে। cleanFinal-এর ভেতরের ```json বেড়া-ছাঁটা
     *  আর {"bangla": ...} পার্স আগের মতোই। */
    var guardNote: String = ""
        private set

    val finalText: String
        get() {
            val clean = cleanFinal()
            val live = liveText
            guardNote = ""
            val liveWords = countLiveWords(live)
            if (liveWords >= 4 && clean.isNotBlank()) {
                val overlap = wordOverlapPercent(live, clean)
                if (overlap < 50) {
                    guardNote = "GUARD overlap low $overlap% — using transcript"
                    return live
                }
            }
            return if (countLiveWords(clean) >= liveWords) clean else live
        }

    /** শব্দ-সেট: যতিচিহ্ন ছেঁটে, ইংরেজিতে ছোট হাতের। */
    private fun wordSet(text: String): Set<String> =
        text.split("[^\\p{L}\\p{N}]+".toRegex())
            .map { it.lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

    /** A-র কত শতাংশ শব্দ z-তে আছে (০–১০০)। */
    private fun wordOverlapPercent(a: String, z: String): Int {
        val aWords = wordSet(a)
        if (aWords.isEmpty()) return 100
        val zWords = wordSet(z)
        return aWords.count { it in zWords } * 100 / aWords.size
    }

    /** দেখানোর লেখা: লাইভ ট্রান্সক্রিপ্ট; খালি থাকলে interim। */
    val displayText: String
        get() = liveText.ifBlank { interim }

    fun addFinal(text: String) {
        if (text.isEmpty()) return
        liveParts.append(text)
    }

    fun addClean(text: String) {
        if (text.isEmpty()) return
        cleanParts.append(text)
    }

    /** v2.9.14 — outputTranscription এসেছে কিনা (AUDIO মোডে
     *  যতিচিহ্নের উৎস)। ENDING-এর অপেক্ষা কমানোর শর্তে লাগে। */
    var outputTranscriptionSeen = false
        private set

    fun addOutputTranscription(text: String) {
        if (text.isEmpty()) return
        outputTranscriptionSeen = true
        addClean(text)
    }

    fun updateInterim(text: String) {
        interim = text.trim()
    }

    fun reset() {
        liveParts.setLength(0)
        cleanParts.setLength(0)
        interim = ""
    }

    /** we1.i(): z থেকে ```json বেড়া ছেঁটে JSON {bangla,
     *  english} হলে bangla; নইলে কাঁচা z। */
    private fun cleanFinal(): String {
        val z = cleanParts.toString().trim()
        if (z.isEmpty()) return ""
        var s = z
        if (s.startsWith("```json")) s = s.removePrefix("```json")
        if (s.startsWith("```")) s = s.removePrefix("```")
        if (s.endsWith("```")) s = s.removeSuffix("```")
        s = s.trim()
        if (s.startsWith("{")) {
            val root = try { MiniJson.parse(s) } catch (e: Exception) { null }
            if (root is Map<*, *>) {
                val bangla = root["bangla"] as? String
                if (!bangla.isNullOrBlank()) return bangla.trim()
            }
        }
        return s
    }
}

// ---------------------------------------------------------------------------
// LiveWebSocket — OkHttp RealWebSocket (v2.9.2)।
// হাতে-লেখা SSLSocket+RFC 6455 কোড (v2.9.0/v2.9.1) তোলা —
// ওটা কখনো Google-এর আসল সার্ভারের বিরুদ্ধে যাচাই হয়নি;
// SVW-র APK-তে এই OkHttp RealWebSocket-ই পাওয়া গেছে, তাই
// এখানেও সেটাই। বাইরের চুক্তি আগের মতোই: connect → HTTP
// স্ট্যাটাস (101 = সফল; 401/403/429 = কী/কোটা; 0 =
// ট্রান্সপোর্ট ব্যর্থতা), readTextMessage → একটা সম্পূর্ণ
// টেক্সট মেসেজ (টাইমআউটে SocketTimeoutException, close/
// EOF-এ null)। OkHttp ping-এ নিজে pong দেয়, fragment
// নিজে জোড়া দেয় — হাতে কিছু করতে হয় না।
// ---------------------------------------------------------------------------
class LiveWebSocket {
    private var ws: WebSocket? = null
    private var client: OkHttpClient? = null
    private val inbound = LinkedBlockingQueue<Any>()
    // v2.9.8-diag - প্রতিটা ইনবাউন্ড ফ্রেমের লগ (opcode +
    // বাইট-সংখ্যা + প্রথম ২০০ অক্ষর): GeminiLiveVoice-র
    // runSession-এ বসানো হয়।
    var frameDiag: ((binary: Boolean, byteCount: Int, text: String) -> Unit)? = null
    private val openLatch = CountDownLatch(1)

    @Volatile private var openResult = 0
    @Volatile var closedByServer = false
        private set
    @Volatile var failureMessage: String? = null
        private set
    // v2.9.3 — সার্ভারের close কারণ (onClosing/onClosed-এর
    // code+reason) আর ব্যর্থতার ধরণ — closeDetail() দিয়ে
    // এক লাইনে পাওয়া যায়, failCode-এর detail হিসেবে।
    @Volatile var closeCode: Int = -1
        private set
    // v2.9.4 — কানেক্ট ল্যাচ টাইমআউট হয়েছিল কিনা (খোলা
    // হয়নি, onFailure-ও আসেনি) — TIMEOUT_CONNECT চেনার জন্য।
    @Volatile var connectTimedOut: Boolean = false
        private set
    @Volatile var closeReason: String? = null
        private set
    @Volatile var failureClass: String? = null
        private set
    @Volatile var httpFailureCode: Int = 0
        private set

    private object Eof

    /** WebSocket কানেক্ট (OkHttp)। ফেরত: HTTP স্ট্যাটাস —
     *  101 = সফল; 401/403/429 = কী/কোটা; অন্য স্ট্যাটাস বা
     *  0 = ট্রান্সপোর্ট ব্যর্থতা। */
    fun connect(url: String, connectTimeoutMs: Int = 10000): Int {
        val httpClient = OkHttpClient.Builder()
            .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // স্ট্রিমিং — রিড টাইমআউট নেই
            .build()
        client = httpClient
        val request = Request.Builder().url(url).build()
        ws = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                openResult = 101
                openLatch.countDown()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                frameDiag?.invoke(false, text.toByteArray(Charsets.UTF_8).size, text)
                inbound.offer(text)
            }

            // v2.9.8-diag - বাইনারি ফ্রেমও ধরো (SVW
            // RealWebSocket.d): সার্ভার setupComplete
            // বাইনারিতে পাঠালে টেক্সট-ওভাররাইড সেটা
            // দেখতেই পায় না - নীরবে হারায়। বাইট UTF-8-এ
            // বদলে একই inbound কিউয়ে দাও।
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val text = bytes.utf8()
                frameDiag?.invoke(true, bytes.size, text)
                inbound.offer(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // v2.9.3 — সার্ভারের close কারণ ধরে রাখো
                // (আগে ফেলে দেওয়া হতো — তাই সব ব্যর্থতাই
                // "নেট নেই" দেখাত)।
                if (closeCode < 0) { closeCode = code; closeReason = reason }
                closedByServer = true
                // v2.9.9 — OkHttp 4.12-তে সার্ভারের close-এ
                // onClosed আসে শুধু অ্যাপ নিজে close() ডাকলে
                // (writer-পথে); না ডাকলে Eof আসে না, waitForSetup
                // থামা পর্যন্ত আটকে থাকে (v2.9.8-এর লগে প্রতি
                // সেশনে একটাই চেষ্টা)। তাই হ্যান্ডশেক সম্পূর্ণ করো।
                try { webSocket.close(1000, "ok") } catch (e: Exception) { }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (closeCode < 0) { closeCode = code; closeReason = reason }
                closedByServer = true
                inbound.offer(Eof)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // কানেক্টের সময় হলে HTTP স্ট্যাটাস ধরে রাখো
                // (ল্যাডারের AUTH চেনার জন্য); মাঝপথে ছিন্ন
                // হলে শুধু EOF সংকেত — openResult আর ছোঁয়া
                // হয় না (101-ই থাকে)।
                failureMessage = t.message
                failureClass = t.javaClass.simpleName
                if (response != null) httpFailureCode = response.code
                if (openLatch.count > 0 && response != null) {
                    openResult = response.code
                }
                closedByServer = true
                openLatch.countDown()
                inbound.offer(Eof)
            }
        })
        var opened = false
        var interrupted = false
        try {
            opened = openLatch.await(connectTimeoutMs.toLong() + 2000L, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            interrupted = true
        }
        // v2.9.4 — ল্যাচ টাইমআউট (খোলাও হয়নি, ব্যর্থতাও
        // আসেনি) — কানেক্ট-ফেজের টাইমআউট।
        if (!opened && !interrupted) connectTimedOut = true
        return if (opened) openResult else 0
    }

    fun sendText(text: String) {
        val socket = ws ?: throw IllegalStateException("ws not connected")
        if (!socket.send(text)) throw IllegalStateException("ws send failed")
    }

    fun sendClose() {
        try { ws?.close(1000, "done") } catch (e: Exception) { }
    }

    /** একটা সম্পূর্ণ টেক্সট মেসেজ পড়ো। ১ সেকেন্ডে না এলে
     *  SocketTimeoutException (কলার লুপ চালিয়ে যাবে);
     *  close/EOF-এ null। */
    @Throws(SocketTimeoutException::class)
    fun readTextMessage(): String? {
        val item = try {
            // SVW-TIMING: ২০০ms poll — generationComplete-এর
            // ৬০০ms ফাইনাল (qe.java pe1) যাতে মোটা না হয়।
            inbound.poll(200, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            throw SocketTimeoutException("ws read interrupted")
        } ?: throw SocketTimeoutException("ws read timeout")
        if (item === Eof) return null
        return item as String
    }

    /** v2.9.3 — সার্ভার বন্ধ/ব্যর্থতার আসল কারণ, এক লাইনে:
     *  "1007: API key not valid" / "SSLException: …" /
     *  "HTTP 400" — স্ট্রিপে দেখানোর মতো। closeCode >= 0
     *  মানে সার্ভার নিজে close ফ্রেম পাঠিয়েছে; না হলে
     *  ট্রান্সপোর্ট ব্যর্থতা (exception/HTTP স্ট্যাটাস)। */
    fun closeDetail(): String? {
        val cr = closeReason?.trim().orEmpty()
        if (closeCode >= 0) {
            return if (cr.isNotEmpty()) "$closeCode: $cr" else "close $closeCode"
        }
        val fm = failureMessage?.trim().orEmpty()
        if (fm.isNotEmpty()) {
            val cls = failureClass?.takeIf { it.isNotEmpty() }.orEmpty()
            return if (cls.isNotEmpty()) "$cls: $fm" else fm
        }
        if (httpFailureCode != 0) return "HTTP $httpFailureCode"
        return null
    }

    fun close() {
        try { ws?.cancel() } catch (e: Exception) { }
        ws = null
        try { client?.dispatcher?.executorService?.shutdown() } catch (e: Exception) { }
        try { client?.connectionPool?.evictAll() } catch (e: Exception) { }
        client = null
    }
}

// ---------------------------------------------------------------------------
// Live setup মেসেজ বানানো (JSON স্ট্রিং)।
// ---------------------------------------------------------------------------
object LiveSetupBuilder {
    // v2.9.6 — মডেলের ক্রম আর হার্ডকোড নয়: রানটাইম ডিসকভারি
    // (LiveModelDiscovery দেখো) সেরা ২টা মডেল দেয়; ফেল করলে
    // বিল্ট-ইন ক্রম gemini-3.1-flash-live-preview →
    // gemini-3.8-live (SVW jh4.java — ৩.১ আগে)।

    // সব মডেলের জন্য একই নির্দেশনা (SVW se1.java — প্রাইমারি
    // সহ সবসময় systemInstruction; temperature 0.3 সবসময়)।
    private const val INSTRUCTION_GENERIC =
        "You are a strict and precise speech-to-text transcriber and editor. The user speaks Bangla or English. Bangla output MUST be in Bangla script, in the Bangla language. Never translate to any other language. NEVER write Hindi or Urdu words, not even in Bangla script — if speech sounds Hindi-like, write its Bangla equivalent instead. Transcribe the spoken audio exactly, word for word. SCRIPT RULE (most important): write EVERY word in the script of the language it was spoken in. Bengali words MUST always stay in Bengali script, even when English words appear in the same sentence. NEVER write a Bengali word in Latin letters (never Banglish). English words MUST always stay in English (Latin) script. A mixed sentence keeps each word in its own script. Example: 'Phone OTP pathate ki abar taka poisa lage?' must be written as 'Phone OTP পাঠাতে কি আবার টাকা পয়সা লাগে?', never in Latin letters. Never translate. Output only the transcript, nothing else."

    /** setup JSON — হুবহু SVW-র আকৃতি (se1.java):
     *  temperature 0.3 সবসময়; systemInstruction সবসময়;
     *  realtimeInputConfig automaticActivityDetection
     *  disabled=true (অটো VAD নয় — activityStart/
     *  activityEnd-এ টার্ন চলে); inputAudioTranscription দুটো ভাষাই
     *  (bn-BD + en-US, v2.10.1) — liveTranscript চাইলে আর
     *  languageHint থাকলে languageCodes, নইলে খালি {}।
     *  mode/customVocabulary নেই। responseModalities
     *  প্যারামিটার (v2.9.9 — TEXT/AUDIO, SVW se1.java:45)।
     *  AUDIO মোডে outputAudioTranscription:{} (v2.9.12 —
     *  SVW se1.java) — মডেলের কথায়-উত্তরের লেখা আসে। */
    fun buildSetupJson(
        model: String,
        languageTag: String,
        liveTranscript: Boolean = true,
        languageHint: Boolean = true,
        // v2.9.9 — SVW se1.java:45: মোডালিটি প্যারামিটার
        // (TEXT/AUDIO) — TEXT প্রত্যাখ্যাত হলে AUDIO।
        modality: String = "TEXT"
    ): String {
        val sb = StringBuilder()
        sb.append("{\"setup\":{\"model\":\"models/")
        sb.append(model)
        sb.append("\",\"generationConfig\":{\"responseModalities\":[\"$modality\"],\"temperature\":0.3},")
        // v2.9.12 — SVW se1.java: AUDIO মোডে
        // outputAudioTranscription:{} চাও — মডেলের কথায়-
        // উত্তরের লেখা (outputTranscription.text) আসে,
        // হ্যান্ডলারে clean text-এ জমে (আগেই আছে)।
        if (modality == "AUDIO") sb.append("\"outputAudioTranscription\":{},")
        sb.append("\"systemInstruction\":{\"parts\":[{\"text\":\"")
        sb.append(MiniJson.escape(INSTRUCTION_GENERIC))
        sb.append("\"}]},")
        sb.append("\"realtimeInputConfig\":{\"automaticActivityDetection\":{\"disabled\":true}},")
        if (liveTranscript && languageHint) {
            // v2.10.1 — দুটো ভাষাই (৭ ডিসেম্বরের নিয়ম: ট্রান্সক্রিপশন
            // কমান্ডে শুধু bn + en): শুধু মনে-রাখা একটা কোড পাঠালে
            // en-US-এ আটকে গেলে বাংলা কথাও লাতিনে (বাংলিশ) আসে
            // (voice-diag-ee59b90a.log — en-US হিন্ট + বাক্যে ইংরেজি
            // শব্দ ঢুকলে পুরো বাক্য লাতিন হয়)। দুটো কোড থাকলে মডেল
            // দুই script-ই খোলা রাখে; languageTag এখন শুধু সিগনেচারের
            // জন্য রাখা (কোডে আর ব্যবহৃত হয় না)।
            sb.append("\"inputAudioTranscription\":{\"languageCodes\":[\"bn-BD\",\"en-US\"]}")
        } else {
            sb.append("\"inputAudioTranscription\":{}")
        }
        sb.append("}}")
        return sb.toString()
    }

    // v2.9.6 — টার্নের সীমানা (SVW we1.java): setupComplete-র
    // পর activityStart, থামার সময় activityEnd (audioStreamEnd
    // নয় — আগের v2.9.1-এর Hybrid VAD ধারণা ভুল ছিল)।
    fun buildActivityStartJson(): String = "{\"realtimeInput\":{\"activityStart\":{}}}"
    fun buildActivityEndJson(): String = "{\"realtimeInput\":{\"activityEnd\":{}}}"
    // v2.9.6 — নাজ (SVW ye1.a): activityEnd-এর পরেও টার্ন শেষ
    // না হলে সার্ভারকে এখনই ট্রান্সক্রিপশন দিতে বলা।
    fun buildNudgeJson(): String =
        "{\"clientContent\":{\"turns\":[{\"role\":\"user\",\"parts\":[{\"text\":\"The audio has ended. Output the transcription now.\"}]}],\"turnComplete\":true}}"

    fun buildAudioJson(base64Pcm: String): String =
        "{\"realtimeInput\":{\"audio\":{\"data\":\"$base64Pcm\",\"mimeType\":\"audio/pcm;rate=16000\"}}}"
}

// ---------------------------------------------------------------------------
// সেটআপ/কানেক্ট ল্যাডার — কোন ফলাফলে পরের চেষ্টা কী হবে (pure, টেস্টযোগ্য)।
// v2.7.57-এর ভ্যারিয়েন্ট ল্যাডার (FULL/NO_HINT/NO_TRANSCRIPTION)
// তোলা — ট্রান্সক্রিপশন মডেলে inputAudioTranscription-ই আসল কাজ,
// সেটা বাদ দিয়ে চেষ্টা করার মানে নেই।
// ---------------------------------------------------------------------------
enum class LiveAttemptOutcome { READY, AUTH_ERROR, SETUP_ERROR, MODEL_ERROR, TRANSPORT_ERROR, TIMEOUT, MODALITY_ERROR }

data class LiveAttempt(
    val keyIndex: Int,
    val modelIndex: Int,
    val transportTry: Int,
    // v2.9.9 — SVW ke1-র মোডালিটি (le1.a = TEXT, le1.b = AUDIO)।
    val modality: String = "TEXT",
    // v2.9.6 — SVW-র সহজ-সেটআপ ল্যাডার (se1/we1): প্রথমে পুরো
    // সেটআপ, ফেল করলে language hint বাদ, তারপর live
    // transcript বাদ, তারপর পরের মডেল।
    val setupLangHint: Boolean = true,
    val setupLiveTranscript: Boolean = true
)

class LiveSessionPlanner(
    val keyCount: Int,
    val modelCount: Int,
    // v2.9.9 — TEXT-প্রত্যাখ্যাত মডেল জানতে (সরাসরি AUDIO
    // দিয়ে শুরু): মডেল-তালিকা আর রিজেক্ট-চেক।
    val models: List<String> = emptyList(),
    val isTextRejected: (String) -> Boolean = { false }
) {
    /** মডেলের জন্য সঠিক মোডালিটি: TEXT-প্রত্যাখ্যাত হলে AUDIO। */
    private fun norm(a: LiveAttempt): LiveAttempt {
        val model = models.getOrNull(a.modelIndex) ?: return a
        return if (a.modality == "TEXT" && isTextRejected(model)) a.copy(modality = "AUDIO") else a
    }

    // v2.9.13 — প্রথম মডেল (3.1) TEXT-প্রত্যাখ্যাত হলে,
    // AUDIO-তে নামার আগে TEXT চেষ্টা করো প্রথম সেই মডেলে
    // যেটা rejected-সেটে নেই (3.8): TEXT(3.8) সফল হলে TEXT
    // মোডে চলবে; MODALITY_ERROR হলে 3.8-ও rejected-সেটে
    // লেখা হবে (runSession) আর ল্যাডার AUDIO(3.1)-এ যাবে।
    // 3.1-কে rejected-সেট থেকে মোছা হয় না — তার TEXT
    // প্রতিবার প্রত্যাখ্যাত হবে জেনে আবার চেষ্টা করা অপচয়।
    // norm() TEXT-প্রত্যাখ্যাত মডেলকে AUDIO-তে বদলায় —
    // নতুন TEXT অ্যাটেম্পটের মডেল rejected-সেটে নেই বলে
    // norm() তাকে বদলাবে না; তবু first() সরাসরি TEXT
    // অ্যাটেম্পট ফেরায় (norm-এর ভেতর দিয়ে নয়)।
    // প্রথম সেশনে একটা ব্যর্থ TEXT চেষ্টা (~০.৫ সেকেন্ড)
    // যোগ হতে পারে — স্বাভাবিক, লগে দেখা যাবে।
    fun first(): LiveAttempt {
        val firstModel = models.getOrNull(0)
        if (firstModel == null || !isTextRejected(firstModel)) return norm(LiveAttempt(0, 0, 1))
        val idx = models.indexOfFirst { !isTextRejected(it) }
        return if (idx >= 0) LiveAttempt(0, idx, 1, "TEXT", true, true)
        else norm(LiveAttempt(0, 0, 1))
    }

    fun next(current: LiveAttempt, outcome: LiveAttemptOutcome): LiveAttempt? {
        // v2.9.12 — TEXT মোডালিটি প্রত্যাখ্যাত হলে একই
        // মডেলে AUDIO-তে নামার আগে দ্বিতীয় মডেলে TEXT
        // চেষ্টা করো (SVW-র ল্যাডার থেকে ইচ্ছাকৃত বিচ্যুতি):
        // TEXT(m1) → TEXT(m2) → AUDIO(m1) → AUDIO(m2)।
        // শেষ মডেলের TEXT-ও প্রত্যাখ্যাত হলে প্রথম মডেলে
        // AUDIO দিয়ে শুরু (সেটআপের ভ্যারিয়েন্ট নতুন করে)।
        // norm() TEXT-প্রত্যাখ্যাত মডেলকে AUDIO-তে বদলায় —
        // তাই দ্বিতীয় মডেল তার TEXT চেষ্টা পায় শুধু যদি
        // সে আগে প্রত্যাখ্যাত না হয়ে থাকে।
        if (outcome == LiveAttemptOutcome.MODALITY_ERROR && current.modality == "TEXT") {
            return if (current.modelIndex + 1 < modelCount)
                norm(LiveAttempt(current.keyIndex, current.modelIndex + 1, 1, "TEXT", true, true))
            else
                norm(LiveAttempt(current.keyIndex, 0, 1, "AUDIO", true, true))
        }
        val result: LiveAttempt? = when (outcome) {
            LiveAttemptOutcome.READY -> null
            LiveAttemptOutcome.AUTH_ERROR -> {
                // 401/403/429 — এই কী বাদ, পরের কী (প্রথম মডেল)।
                if (current.keyIndex + 1 < keyCount)
                    LiveAttempt(current.keyIndex + 1, 0, 1)
                else null
            }
            LiveAttemptOutcome.MODEL_ERROR, LiveAttemptOutcome.SETUP_ERROR, LiveAttemptOutcome.TIMEOUT, LiveAttemptOutcome.MODALITY_ERROR -> {
                // সেটআপ-পর্যায়ের ব্যর্থতা (প্রত্যাখ্যান বা
                // উত্তর না আসা): একই মডেলে সহজ সেটআপে
                // আবার — language hint বাদ, তারপর live
                // transcript বাদ; তারপর পরের মডেল/কী।
                if (current.setupLangHint)
                    current.copy(setupLangHint = false)
                else if (current.setupLiveTranscript)
                    current.copy(setupLiveTranscript = false)
                else if (current.modelIndex + 1 < modelCount)
                    LiveAttempt(current.keyIndex, current.modelIndex + 1, 1, "TEXT", true, true)
                else if (current.keyIndex + 1 < keyCount)
                    LiveAttempt(current.keyIndex + 1, 0, 1, "TEXT", true, true)
                else null
            }
            LiveAttemptOutcome.TRANSPORT_ERROR -> {
                // নেটওয়ার্ক/সকেট — একই চেষ্টা আরেকবার (সর্বোচ্চ ২),
                // তারপর পরের কী।
                if (current.transportTry < 2) current.copy(transportTry = current.transportTry + 1)
                else if (current.keyIndex + 1 < keyCount)
                    LiveAttempt(current.keyIndex + 1, 0, 1)
                else null
            }
        }
        return result?.let { norm(it) }
    }
}

/** সার্ভারের সেটআপ-এররকে ল্যাডারের ফলাফলে ভাগ করো (pure, টেস্টযোগ্য)। */
fun classifySetupError(code: Int, message: String): LiveAttemptOutcome {
    return when (code) {
        401, 403, 429 -> LiveAttemptOutcome.AUTH_ERROR
        // v2.9.9 — "modal" আগে: "modalities" শব্দে "modal"
        // আছে ("model" নয়) — TEXT-প্রত্যাখ্যান ধরতে।
        else -> if (message.contains("modal", ignoreCase = true)) LiveAttemptOutcome.MODALITY_ERROR
        else if (message.contains("model", ignoreCase = true)) LiveAttemptOutcome.MODEL_ERROR
        else LiveAttemptOutcome.SETUP_ERROR
    }
}

fun countLiveWords(text: String): Int =
    text.trim().split("\\s+".toRegex()).count { it.isNotEmpty() }

// ---------------------------------------------------------------------------
// SVW-TIMING-OBJECT — টাইমার এক হিসাবে, অডিওর দৈর্ঘ্য-ভিত্তিক
// (SVW we1.java b() + jh4.java b() + ih4.java ডিফল্ট
// firstTokenBaseMs=5000, firstTokenPerSecMs=30,
// firstTokenMaxMs=20000)। আগের নির্দিষ্ট ৩সে/১.৫সে + নাজের
// পর ৫সে আর সার্ভিসের আলাদা ৫সে latch — পরস্পরবিরোধী ছিল:
// Live-এর হিসাব ৮সে, সার্ভিস কাটত ৫-এ। এখন সার্ভিসের latch-ও
// এই একই হিসাব (serviceWaitMs) ব্যবহার করে।
// ---------------------------------------------------------------------------
object LiveTiming {
    /** activityEnd-এর পর নাজ পাঠানোর অপেক্ষা (SVW we1.b:
     *  min(3000 + 25ms×সেকেন্ড, 15000))। */
    fun nudgeDelayMs(audioSeconds: Double): Long =
        minOf(3000L + (25.0 * audioSeconds).toLong(), 15000L)

    /** প্রথম লেখা আসার মোট বাজেট (SVW jh4.b + ih4 ডিফল্ট:
     *  clamp(5000 + 30ms×সেকেন্ড, 5000, 20000))। */
    fun firstTokenBudgetMs(audioSeconds: Double): Long =
        (5000L + (30.0 * audioSeconds).toLong()).coerceIn(5000L, 20000L)

    /** নাজের পর ছেড়ে দেওয়ার অপেক্ষা (SVW we1.b-র me1:
     *  max(3000 + 20ms×সেকেন্ড, বাজেট − নাজ-অপেক্ষা))। */
    fun postNudgeWaitMs(audioSeconds: Double): Long =
        maxOf(3000L + (20.0 * audioSeconds).toLong(),
            firstTokenBudgetMs(audioSeconds) - nudgeDelayMs(audioSeconds))

    /** সার্ভিসের latch অপেক্ষা — Live-এর পুরো হিসাব + ২সে
     *  বাফার, যাতে latch Live-এর আগে কখনো না কাটে। */
    fun serviceWaitMs(audioSeconds: Double): Long =
        nudgeDelayMs(audioSeconds) + postNudgeWaitMs(audioSeconds) + 2000L

    /** generationComplete-এর পর ফাইনাল (SVW qe.java pe1: 600ms)। */
    const val GENERATION_COMPLETE_FINAL_MS = 600L

    /** পরিষ্কার লেখা বাড়তে থাকলে ছেড়ে-দেওয়ার টাইমার
     *  নতুন করে শুরু (SVW qe.java oe1: 5000ms)। */
    const val CLEAN_GROWTH_RESET_MS = 5000L
}

// ---------------------------------------------------------------------------
// GeminiLiveVoice — Live সেশন অর্কেস্ট্রেটর (সেন্ডার + ওয়ার্কার থ্রেড)।
// ক্যাপচার এই ক্লাস করে না — VoiceFileRecorder করে (ফাইলই সত্যের
// উৎস); সার্ভিস রেকর্ডারের চাঙ্ক-কলব্যাক থেকে feedPcm ডাকে। UI,
// মোড-রিফাইন, কমিট, ফাইল ফলব্যাক — সব সার্ভিসের পথেই হয়।
// ---------------------------------------------------------------------------
class GeminiLiveVoice(
    private val postToMain: (Runnable) -> Unit,
    private val diag: (String) -> Unit
) {
    interface Listener {
        fun onReady()
        fun onTranscript(displayText: String)
        fun onFinal(text: String)
        // v2.9.1 — reason এখন fail কোড: MODEL/AUTH/NETWORK/
        // TIMEOUT/SETUP/DROPPED/NO_FINAL (service স্ট্রিপে বাংলা
        // কারণ দেখায়)।
        fun onError(reason: String, canFallbackToFile: Boolean)
        // v2.9.4 — প্রথম ব্যর্থতার কারণ সাথে সাথে (পুরো
        // ল্যাডার শেষ হওয়ার অপেক্ষা নয়) — service শুধু
        // স্ট্রিপে দেখায়, ল্যাডার চলতে থাকে।
        fun onFirstFailure(reason: String)
        fun onKeyWorked(key: String)
    }

    enum class LiveState { IDLE, CONNECTING, READY, STREAMING, ENDING, DONE, FAILED }

    companion object {
        const val HOST = "generativelanguage.googleapis.com"
        const val WS_PATH = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val SAMPLE_RATE = 16000
        const val CHUNK_BYTES = 3200 // 100ms @ 16kHz 16-bit mono
        // v2.9.7 — সেটআপ-অপেক্ষায় আর কোনো ডেডলাইন নেই
        // (SETUP_WAIT_MS/REDUCED_SETUP_WAIT_MS তোলা): SVW-র
        // মতো (we1/qe/ve1) setupComplete-র জন্য অনির্দিষ্টকাল
        // অপেক্ষা — সকেট এরর/close এলে তবেই ল্যাডার এগোবে।
        // SVW-TURN-WAIT-REMOVED — নির্দিষ্ট TURN_WAIT_MS (৩সে)
        // তোলা: টাইমার এখন LiveTiming-এ, অডিওর দৈর্ঘ্য-ভিত্তিক
        // (SVW we1.b/jh4.b)। শুধু v2.9.14-এর ট্রান্সক্রিপ্ট-
        // আছে-কিন্তু-outputTranscription-নেই ছোট অপেক্ষাটা
        // রয়ে গেছে (ফোনে প্রমাণিত গতি)।
        const val TURN_WAIT_WITH_TRANSCRIPT_MS = 1500L
        // SVW we1.m(): একবারে সর্বোচ্চ ১২৮০০ বাইট অডিও,
        // বাকি থাকলে ৫০ms পর আবার।
        const val SEND_BATCH_BYTES = 12800
    }

    @Volatile private var state = LiveState.IDLE
    @Volatile private var running = false
    @Volatile private var stopping = false
    @Volatile private var streamError: String? = null
    @Volatile private var setupOutcome: LiveAttemptOutcome? = null
    // v2.9.1 — শেষ Live ব্যর্থতার কোড (onError-এ যায়, service
    // স্ট্রিপে বাংলা কারণ দেখায়): MODEL/AUTH/NETWORK/TIMEOUT/
    // SETUP/DROPPED/NO_FINAL।
    @Volatile private var failCode: String = "FAILED"
    // v2.9.3 — শেষ ব্যর্থতার detail (সার্ভারের close কারণ /
    // exception মেসেজ) — failSession-এ failCode-এর সাথে
    // "CODE|detail" হিসেবে onError-এ যায়।
    @Volatile private var failDetail: String? = null
    // v2.9.4 — প্রথম ব্যর্থতা স্ট্রিপে দেখানো হয়েছে কিনা
    // (এক সেশনে একবারই)।
    @Volatile private var firstFailureShown = false

    private fun outcomeToFailCode(outcome: LiveAttemptOutcome): String = when (outcome) {
        LiveAttemptOutcome.MODEL_ERROR -> "MODEL"
        LiveAttemptOutcome.AUTH_ERROR -> "AUTH"
        LiveAttemptOutcome.SETUP_ERROR -> "SETUP"
        LiveAttemptOutcome.MODALITY_ERROR -> "SETUP"
        // v2.9.4 — waitForSetup-এর টাইমআউট: সেটআপ পাঠানোর
        // পর setupComplete-এর উত্তরে আটকেছে।
        LiveAttemptOutcome.TIMEOUT -> "TIMEOUT_SETUP"
        LiveAttemptOutcome.TRANSPORT_ERROR -> "NETWORK"
        LiveAttemptOutcome.READY -> "FAILED"
    }

    /** v2.9.3 — ব্যর্থতার detail রাখো। v2.9.12 — ৮০ থেকে
     *  ৫০০ অক্ষরে বাড়ানো: 1007-র পুরো কারণ (closeReason)
     *  লগে যাতে মাঝ-শব্দে কাটা না যায়। detail-এ কী থাকে না। */
    private fun setFailDetail(detail: String?) {
        failDetail = detail?.trim()?.take(500)?.takeIf { it.isNotEmpty() }
    }

    // v2.9.8-diag — প্রতিটা ইনবাউন্ড ফ্রেম লগে: opcode
    // (TXT/BIN) + বাইট-সংখ্যা + প্রথম ২০০ অক্ষর (এক লাইনে;
    // পুরো মেসেজ বা অডিও লগ করা হয় না)।
    private fun logLiveFrame(binary: Boolean, byteCount: Int, text: String) {
        val head = text.replace('\n', ' ').replace('\r', ' ').take(200)
        diag("LIVE frame ${if (binary) "BIN" else "TXT"} bytes=$byteCount head=$head")
    }

    /** v2.9.3 — ট্রান্সপোর্ট ব্যর্থতার কোড: সার্ভার নিজে
     *  close ফ্রেম পাঠালে DROPPED ("সংযোগ ছিন্ন"), না হলে
     *  NETWORK। detail দুই ক্ষেত্রেই রাখা হয়। */
    private fun transportFail(socket: LiveWebSocket, fallbackDetail: String? = null): String {
        val d = socket.closeDetail() ?: fallbackDetail?.trim()?.take(500)
        setFailDetail(d)
        return if (socket.closeCode >= 0) "DROPPED" else "NETWORK"
    }

    /** v2.9.4 — প্রথম ব্যর্থতার কারণ সাথে সাথে স্ট্রিপে
     *  পাঠাও (পুরো ল্যাডার শেষ হওয়ার অপেক্ষা নয়)।
     *  failCode/failDetail ওই চেষ্টারটাই হতে হবে — কলার
     *  সেট করে তারপর ডাকে। */
    private fun reportFirstFailure() {
        if (firstFailureShown) return
        firstFailureShown = true
        val code = failCode
        val detail = failDetail
        val reason = if (detail != null) "$code|$detail" else code
        diag("LIVE first failure: $reason")
        postToMain { listener?.onFirstFailure(reason) }
    }
    @Volatile private var turnCompleteSeen = false
    @Volatile private var goAwaySeen = false

    private var listener: Listener? = null
    // v2.9.6 — মডেল ডিসকভারির ক্যাশের জন্য (SharedPreferences)।
    private var appContext: Context? = null
    private var workerThread: Thread? = null
    private var ws: LiveWebSocket? = null
    private val transcript = LiveTranscriptBuilder()
    // SVW-AUDIO-LIST-FIELDS — সীমাহীন তালিকা + index
    // (SVW we1.java:65 g, we1.i, we1.h): কিউ ভরলে পুরনো
    // টুকরো ফেলা বন্ধ; সংযোগ দেরি হলেও শুরুর অডিও থাকে।
    private val audioChunks = ArrayList<ByteArray>()
    private var sentChunkIndex = 0 // শুধু pump থ্রেডে বদলায় (we1.i)
    @Volatile private var totalAudioBytes = 0L // we1.h
    // SVW-SEND-EXECUTOR — অডিও-জমানো/থামা/পাঠানো এক
    // executor-এ সারিবদ্ধ (SVW we1.java:58 f, k()/qe1.java):
    // activityEnd হারানোর race-এর পথ নেই।
    private var sendExecutor: ScheduledExecutorService? = null
    @Volatile private var socketReady = false // activityStart পাঠানো হয়েছে
    private var activityEndSent = false // শুধু pump থ্রেডে (we1.n)
    @Volatile private var activityEndSentAtMs = 0L
    @Volatile private var generationCompleteAtMs = 0L
    @Volatile private var lastCleanGrowthAtMs = 0L
    private var currentKey = ""

    fun start(keys: List<String>, languageTag: String, listener: Listener, appContext: Context? = null) {
        if (running) return
        this.listener = listener
        this.appContext = appContext
        running = true
        stopping = false
        streamError = null
        failDetail = null
        firstFailureShown = false
        setupOutcome = null
        turnCompleteSeen = false
        goAwaySeen = false
        state = LiveState.CONNECTING
        transcript.reset()
        // SVW-START-RESET — তালিকা/index/পতাকা নতুন করে।
        synchronized(audioChunks) { audioChunks.clear() }
        sentChunkIndex = 0
        totalAudioBytes = 0L
        socketReady = false
        activityEndSent = false
        activityEndSentAtMs = 0L
        generationCompleteAtMs = 0L
        lastCleanGrowthAtMs = 0L
        sendExecutor?.shutdownNow()
        sendExecutor = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "live-sender").apply { isDaemon = true }
        }
        currentKey = ""
        workerThread = Thread({ runSession(keys, languageTag) }, "live-worker").also { it.start() }
        diag("LIVE start keys=${keys.size} lang=$languageTag")
    }

    /** SVW-FEED-PCM — রেকর্ডারের চাঙ্ক-কলব্যাক (ক্যাপচার
     *  থ্রেড): সীমাহীন তালিকায় জমাও, কিছুই ফেলো না
     *  (SVW we1.java g/h), তারপর এক executor-এ pump
     *  সারিবদ্ধ করো (we1.k/qe1.java) — রেকর্ডিং আটকায় না। */
    fun feedPcm(chunk: ByteArray) {
        if (!running || stopping) return
        synchronized(audioChunks) {
            audioChunks.add(chunk)
            totalAudioBytes += chunk.size
        }
        enqueuePump()
    }

    /** থামা (graceful): stopping পতাকা + একই executor-এ
     *  pump (SVW we1.m: পতাকা m=true থেকে যায়; setup তখনো
     *  না হলে setupComplete এলেই pump অডিও+activityEnd
     *  পাঠাবে)। ওয়ার্কার ENDING-এ চূড়ান্ত লেখা নেবে। */
    fun stop() {
        if (!running) return
        stopping = true
        enqueuePump()
    }

    private fun enqueuePump(delayMs: Long = 0L) {
        val exec = sendExecutor ?: return
        try {
            exec.schedule({ pumpAudio() }, delayMs, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            // executor বন্ধ (cancel/finish) — আর পাঠানোর নেই।
        }
    }

    /** ক্যান্সেল: সাথে সাথে সব থামাও, কোনো কলব্যাক নয়। */
    fun cancel() {
        listener = null // এর পর কোনো কলব্যাক আসবে না
        running = false
        stopping = true
        state = LiveState.FAILED
        try { ws?.close() } catch (e: Exception) { }
        ws = null
        workerThread?.interrupt()
        // SVW-CANCEL-EXECUTOR — পাঠানোর executor-ও বন্ধ।
        sendExecutor?.shutdownNow()
        sendExecutor = null
        workerThread = null
        diag("LIVE cancel")
    }

    // ------------------------------------------------------------------
    // SVW-PUMP-AUDIO — অডিও পাঠানো এক executor-এ সারিবদ্ধ
    // (SVW we1.java m() + k()/qe1.java): তালিকা থেকে index
    // ধরে পরপর পাঠাও, একবারে সর্বোচ্চ ১২৮০০ বাইট, বাকি
    // থাকলে ৫০ms পর আবার। কিউ খালি হলেই একই কলে
    // activityEnd — state-শর্ত নেই, তাই ENDING-এ জাগলেও
    // হারায় না; অডিও পাঠাতে ব্যর্থ হলেও থামা থাকলে
    // activityEnd পাঠানোর চেষ্টা হয়। setup তখনো না হলে
    // (socketReady=false) কিছুই পাঠায় না — setupComplete-
    // এর পর ready-হুক আবার pump ডাকে (qe.java:188,196)।
    // ------------------------------------------------------------------
    private fun pumpAudio() {
        val socket = ws ?: return
        if (!socketReady) return
        var batchBytes = 0
        var sendFailed = false
        while (true) {
            val chunk = synchronized(audioChunks) { audioChunks.getOrNull(sentChunkIndex) }
                ?: break
            if (batchBytes > 0 && batchBytes + chunk.size > SEND_BATCH_BYTES) {
                enqueuePump(50L)
                return
            }
            try {
                socket.sendText(
                    LiveSetupBuilder.buildAudioJson(
                        Base64.encodeToString(chunk, Base64.NO_WRAP)
                    )
                )
            } catch (e: Exception) {
                diag("LIVE send audio fail: ${e.message}")
                sendFailed = true
                break
            }
            sentChunkIndex++
            batchBytes += chunk.size
        }
        val drained = synchronized(audioChunks) { sentChunkIndex >= audioChunks.size }
        if (stopping && !activityEndSent && (drained || sendFailed)) {
            try {
                socket.sendText(LiveSetupBuilder.buildActivityEndJson())
                diag("LIVE activityEnd sent after drain")
            } catch (e: Exception) {
                diag("LIVE activityEnd send fail: ${e.message}")
            }
            activityEndSent = true
            activityEndSentAtMs = System.currentTimeMillis()
        }
    }

    // ------------------------------------------------------------------
    // ওয়ার্কার থ্রেড — কানেক্ট + সেটআপ ল্যাডার, তারপর স্ট্রিম লুপ,
    // থামলে ENDING (চূড়ান্ত ট্রান্সক্রিপ্ট)।
    // ------------------------------------------------------------------
    private fun runSession(keys: List<String>, languageTag: String) {
        // v2.9.6 — মডেল ডিসকভারি (SVW hd0.java): রানটাইমে
        // সেরা ২টা Live মডেল; ফেল করলে বিল্ট-ইন ক্রম
        // (৩.১ আগে)। হার্ডকোড প্রাইমারি বাদ।
        val models = LiveModelDiscovery.discover(keys.firstOrNull() ?: "", appContext, diag)
        val planner = LiveSessionPlanner(keys.size, models.size, models) { m -> LiveModelDiscovery.isTextRejected(appContext, m) }
        var attempt: LiveAttempt? = planner.first()
        var ready = false
        while (attempt != null && running && !stopping) {
            val key = keys[attempt.keyIndex]
            val model = models[attempt.modelIndex]
            currentKey = key
            diag("LIVE attempt key#${attempt.keyIndex} model=$model try=${attempt.transportTry} langHint=${attempt.setupLangHint} liveTx=${attempt.setupLiveTranscript} modality=${attempt.modality}")
            state = LiveState.CONNECTING
            failDetail = null
            val socket = LiveWebSocket()
            socket.frameDiag = { binary, byteCount, text -> logLiveFrame(binary, byteCount, text) }
            val url = "wss://$HOST$WS_PATH?key=$key"
            val connectStartMs = System.currentTimeMillis()
            val status = try {
                socket.connect(url)
            } catch (e: Exception) {
                diag("LIVE connect fail: ${e.message}")
                0
            }
            if (status == 101) {
                ws = socket
                // v2.9.6 — হুবহু SVW-র সেটআপ (se1.java): পুরো
                // সেটআপ, বা ল্যাডার অনুযায়ী সহজ সেটআপ।
                val setupJson = LiveSetupBuilder.buildSetupJson(model, languageTag, attempt.setupLiveTranscript, attempt.setupLangHint, attempt.modality)
                try {
                    socket.sendText(setupJson)
                    // v2.9.8-diag — setup পাঠানো: মডেল +
                    // বাইট-সংখ্যা + কানেক্ট-শুরু থেকে setup
                    // পর্যন্ত মিলিসেকেন্ড (১০-সেকেন্ড জানালা
                    // যাচাইয়ের জন্য)।
                    val setupMs = System.currentTimeMillis() - connectStartMs
                    diag("LIVE setup sent model=$model modality=${attempt.modality} bytes=${setupJson.toByteArray(Charsets.UTF_8).size} connectMs=$setupMs")
                } catch (e: Exception) {
                    diag("LIVE setup send fail: ${e.message}")
                    failCode = transportFail(socket, e.message)
                    reportFirstFailure()
                    attempt = planner.next(attempt, LiveAttemptOutcome.TRANSPORT_ERROR)
                    closeSocket(socket)
                    continue
                }
                // v2.9.7 — সেটআপ-অপেক্ষায় ডেডলাইন নেই (SVW-র মতো):
                // উত্তর না এলে সকেট এরর/close-ই ল্যাডার এগোবে।
                val outcome = waitForSetup(socket)
                when (outcome) {
                    LiveAttemptOutcome.READY -> { ready = true; break }
                    else -> {
                        failCode = if (outcome == LiveAttemptOutcome.TRANSPORT_ERROR) transportFail(socket) else outcomeToFailCode(outcome)
                        reportFirstFailure()
                        // v2.9.12 — ফেল-কারণে "modal" থাকলে
                        // আর চেষ্টাটা TEXT-এ হলে, TEXT মোডালিটি
                        // প্রত্যাখ্যাত — ল্যাডার
                        // (LiveSessionPlanner.next): পরের মডেলে
                        // TEXT, তারপর AUDIO। মডেলটা মনে রাখো —
                        // পরের সেশনে সরাসরি AUDIO।
                        val detailText = failDetail ?: socket.closeDetail()
                        val isModalityRejection = attempt.modality == "TEXT" &&
                            detailText?.contains("modal", ignoreCase = true) == true
                        if (isModalityRejection) {
                            LiveModelDiscovery.rememberTextRejected(appContext, model)
                            diag("LIVE modality TEXT rejected — switching to AUDIO model=$model")
                        }
                        // v2.9.6 — সেটআপ পাঠানোর পর সার্ভার
                        // কানেকশন বন্ধ করলে (close ফ্রেম) বা
                        // সেটআপের উত্তর না আসলে (TIMEOUT) সেটা
                        // সেটআপ-প্রত্যাখ্যান হিসেবে ধরো — একই
                        // মডেলে সহজ সেটআপে আবার চেষ্টা হবে
                        // (SVW-র ল্যাডার)। নেটওয়ার্কে ছিঁড়লে
                        // (close ফ্রেম নেই) আগের মতো ট্রান্সপোর্ট
                        // রিট্রাই।
                        val ladderOutcome = when {
                            isModalityRejection -> LiveAttemptOutcome.MODALITY_ERROR
                            outcome == LiveAttemptOutcome.TRANSPORT_ERROR && socket.closeCode >= 0 -> LiveAttemptOutcome.SETUP_ERROR
                            outcome == LiveAttemptOutcome.TIMEOUT -> LiveAttemptOutcome.SETUP_ERROR
                            else -> outcome
                        }
                        attempt = planner.next(attempt, ladderOutcome)
                        closeSocket(socket)
                    }
                }
            } else if (status == 401 || status == 403 || status == 429) {
                diag("LIVE connect HTTP $status key#${attempt.keyIndex}")
                failCode = "AUTH"
                setFailDetail("HTTP $status")
                reportFirstFailure()
                attempt = planner.next(attempt, LiveAttemptOutcome.AUTH_ERROR)
                closeSocket(socket)
            } else {
                diag("LIVE connect status=$status detail=${socket.closeDetail()} timedOut=${socket.connectTimedOut}")
                // v2.9.4 — কানেক্ট ল্যাচ টাইমআউট: "কানেক্টে
                // সময় শেষ" — onFailure/HTTP এরর নয়।
                failCode = if (status == 0 && socket.connectTimedOut) "TIMEOUT_CONNECT"
                    else transportFail(socket, if (status != 0) "HTTP $status" else "connect timeout")
                reportFirstFailure()
                if (attempt.transportTry < 2) {
                    try { Thread.sleep(500L * attempt.transportTry) } catch (e: InterruptedException) { break }
                    attempt = attempt.copy(transportTry = attempt.transportTry + 1)
                } else {
                    attempt = planner.next(attempt, LiveAttemptOutcome.TRANSPORT_ERROR)
                }
                closeSocket(socket)
            }
        }
        if (!ready) {
            failSession(canFallback = true)
            return
        }
        // READY — v2.9.6 (SVW we1.java): setupComplete-র পর
        // activityStart পাঠাও (automaticActivityDetection
        // disabled — সার্ভার নিজে টার্ন ধরবে না), তারপর
        // STREAMING — সেন্ডার activityStart-এর পরেই অডিও
        // পাঠাবে (STREAMING হওয়ার আগে চাঙ্ক আটকে থাকে)।
        state = LiveState.READY
        val workedKey = currentKey
        postToMain { listener?.onReady() }
        postToMain { listener?.onKeyWorked(workedKey) }
        diag("LIVE ready key worked")
        try {
            ws?.sendText(LiveSetupBuilder.buildActivityStartJson())
            diag("LIVE activityStart sent")
        } catch (e: Exception) {
            diag("LIVE activityStart send fail: ${e.message}")
        }
        state = LiveState.STREAMING
        // SVW-READY-HOOK — setupComplete-এর পর activityStart,
        // সাথে সাথে pump (SVW qe.java:188,196): থামা আগেই
        // হয়ে থাকলেও জমানো অডিও + activityEnd এখনই যাবে।
        socketReady = true
        enqueuePump()
        streamLoop()
        if (stopping) {
            endSessionGracefully()
        } else {
            // v2.9.1 — সার্ভার-এরর এলে handleMessage failCode
            // বসিয়েছে; না বসালে DROPPED (সংযোগ ছিন্ন)।
            if (failCode == "FAILED") failCode = "DROPPED"
            // v2.9.3 — ছিন্ন সংযোগের আসল কারণ (close ফ্রেম /
            // exception) থাকলে detail-ও যাবে।
            ws?.closeDetail()?.let { setFailDetail(it) }
            failSession(canFallback = true)
        }
    }

    private fun closeSocket(socket: LiveWebSocket) {
        try { socket.close() } catch (e: Exception) { }
        if (ws === socket) ws = null
    }

    /** সেটআপের উত্তরের জন্য অপেক্ষা (setupComplete / সার্ভার-এরর /
     *  close)। v2.9.7 — SVW-র মতো (we1/qe/ve1) ডেডলাইন নেই:
     *  সার্ভার ধীর/কোল্ড স্টার্ট হলেও উত্তর আসতে পারে; সকেট
     *  এরর/close এলে তবেই ল্যাডার এগোবে। থামলে (stopping)
     *  বেরিয়ে ফাইল পথই লেখা দেবে। */
    private fun waitForSetup(socket: LiveWebSocket): LiveAttemptOutcome {
        setupOutcome = null
        // SVW-WAIT-SETUP-STOPPING — থামলেও চলতি চেষ্টার
        // setupComplete পর্যন্ত অপেক্ষা (SVW we1.m-এর পতাকা):
        // ready হলে জমানো অডিও+activityEnd যাবে; ফেল হলে
        // ল্যাডার আর এগোবে না (runSession-এর loop-শর্ত)।
        // cancel হলে running=false — তখনই বেরিয়ে আসে।
        while (running) {
            try {
                val msg = socket.readTextMessage() ?: return LiveAttemptOutcome.TRANSPORT_ERROR
                handleMessage(msg)
            } catch (e: SocketTimeoutException) {
                continue
            } catch (e: Exception) {
                diag("LIVE setup read fail: ${e.message}")
                return LiveAttemptOutcome.TRANSPORT_ERROR
            }
            val o = setupOutcome
            if (o != null) return o
        }
        return LiveAttemptOutcome.TRANSPORT_ERROR
    }

    /** একটানা স্ট্রিমের রিড লুপ — ট্রান্সক্রিপ্ট জমে; থামা/এরর/
     *  সকেট-মৃত্যুতে বেরিয়ে আসে। */
    private fun streamLoop() {
        while (running && !stopping) {
            try {
                val msg = ws?.readTextMessage() ?: break
                handleMessage(msg)
            } catch (e: SocketTimeoutException) {
                continue
            } catch (e: Exception) {
                diag("LIVE stream read fail: ${e.message}")
                break
            }
            if (streamError != null) break
        }
    }

    /** থামার পরের ENDING পর্যায়: turnComplete/generationComplete-
     *  এর জন্য অপেক্ষা; চূড়ান্ত লেখা না এলে ফাইল ফলব্যাক
     *  (interim দিয়ে কমিট নয় — interim অনুমান, চূড়ান্ত নয়)।
     *  v2.9.6 — activityEnd-এর পরেও টার্ন শেষ না হলে একবার
     *  নাজ পাঠাও (SVW ye1.a) — সার্ভারকে এখনই ট্রান্সক্রিপশন
     *  দিতে বলা। */
    private fun endSessionGracefully() {
        state = LiveState.ENDING
        turnCompleteSeen = false
        val socket = ws
        var finalText = transcript.finalText
        if (socket != null) {
            // SVW-ENDING-TIMERS — একটাই হিসাব, অডিওর
            // দৈর্ঘ্য-ভিত্তিক (SVW we1.java b() + jh4.java b()
            // + qe.java pe1/oe1): চূড়ান্ত লেখা খালি থাকলে
            // activityEnd-এর পর nudgeDelayMs-এ নাজ, তারপর
            // postNudgeWaitMs-এ ছেড়ে দেওয়া। turnComplete
            // এলে সাথে সাথে ফাইনাল; generationComplete এলে
            // ৬০০ms-এ ফাইনাল; পরিষ্কার লেখা বাড়তে থাকলে
            // ৫সে টাইমার নতুন করে শুরু। ট্রান্সক্রিপ্ট আছে
            // কিন্তু outputTranscription নেই — v2.9.14-এর
            // ১.৫সে ছোট অপেক্ষা রয়ে গেছে।
            val audioSeconds = totalAudioBytes / 32000.0
            val waitStart = System.currentTimeMillis()
            var giveUpAt = waitStart + LiveTiming.serviceWaitMs(audioSeconds)
            var nudged = false
            while (running && System.currentTimeMillis() < giveUpAt && !turnCompleteSeen) {
                try {
                    val msg = socket.readTextMessage() ?: break
                    handleMessage(msg)
                    if (turnCompleteSeen) break
                } catch (e: SocketTimeoutException) {
                    // নিচের টাইমার-যাচাই চলবে
                } catch (e: Exception) {
                    break
                }
                val now = System.currentTimeMillis()
                // generationComplete (থামার পরেরটা) + ৬০০ms
                if (generationCompleteAtMs >= waitStart &&
                    now >= generationCompleteAtMs + LiveTiming.GENERATION_COMPLETE_FINAL_MS
                ) break
                if (transcript.finalText.isBlank()) {
                    if (!nudged) {
                        val base = if (activityEndSentAtMs > 0L) activityEndSentAtMs else waitStart
                        if (now >= base + LiveTiming.nudgeDelayMs(audioSeconds)) {
                            try {
                                socket.sendText(LiveSetupBuilder.buildNudgeJson())
                                diag("LIVE nudge sent")
                            } catch (e: Exception) {
                                diag("LIVE nudge send fail: ${e.message}")
                            }
                            nudged = true
                            giveUpAt = minOf(giveUpAt, now + LiveTiming.postNudgeWaitMs(audioSeconds))
                        }
                    }
                } else if (!nudged) {
                    if (transcript.cleanText.isNotBlank()) {
                        // পরিষ্কার লেখা আছে: শেষ বাড়া থেকে ৫সে
                        // (বাড়া থামার আগের হলে থামা থেকে ৫সে)।
                        val cleanDeadline = maxOf(lastCleanGrowthAtMs, waitStart) +
                            LiveTiming.CLEAN_GROWTH_RESET_MS
                        if (now >= cleanDeadline) break
                    } else if (!transcript.outputTranscriptionSeen &&
                        now >= waitStart + TURN_WAIT_WITH_TRANSCRIPT_MS
                    ) break
                }
            }
            finalText = transcript.finalText
        }
        if (finalText.isBlank()) {
            diag("LIVE no final text after activityEnd — file fallback")
            failCode = "NO_FINAL"
            failSession(canFallback = true)
            return
        }
        if (transcript.guardNote.isNotBlank()) diag(transcript.guardNote)
        diag("LIVE final words=${countLiveWords(finalText)}")
        finishSession(finalText)
    }

    private fun finishSession(finalText: String) {
        if (state == LiveState.DONE || state == LiveState.FAILED) return
        state = LiveState.DONE
        running = false
        workerThread = null
        sendExecutor?.shutdownNow()
        sendExecutor = null
        try { ws?.sendClose() } catch (e: Exception) { }
        try { ws?.close() } catch (e: Exception) { }
        ws = null
        postToMain { listener?.onFinal(finalText) }
    }

    // v2.9.1 — ব্যর্থতার কারণ failCode-ই (onError-এ কোড যায়,
    // service স্ট্রিপে বাংলা কারণ দেখায়)।
    private fun failSession(canFallback: Boolean) {
        if (state == LiveState.DONE || state == LiveState.FAILED) return
        state = LiveState.FAILED
        running = false
        workerThread = null
        sendExecutor?.shutdownNow()
        sendExecutor = null
        try { ws?.close() } catch (e: Exception) { }
        ws = null
        val code = failCode
        val detail = failDetail
        diag("LIVE fail: $code detail=$detail fallback=$canFallback")
        val reason = if (detail != null) "$code|$detail" else code
        postToMain { listener?.onError(reason, canFallback) }
    }

    /** সার্ভারের একটা মেসেজ হ্যান্ডল করা (setup / error /
     *  inputTranscription / modelTurn / turnComplete / goAway)।
     *  v2.9.7 — SVW qe case 7: inputTranscription কাঁচা জমে
     *  (we1.A — লাইভ লেখা), modelTurn.parts[].text আলাদা
     *  জমে (we1.z — পরিষ্কার ট্রান্সক্রিপ্ট, turnComplete-এ
     *  চূড়ান্ত ফল)। */
    private fun handleMessage(text: String) {
        val root = try {
            MiniJson.parse(text)
        } catch (e: Exception) {
            diag("LIVE bad json")
            return
        }
        if (MiniJson.has(root, "setupComplete")) {
            setupOutcome = LiveAttemptOutcome.READY
            return
        }
        val errObj = MiniJson.getPath(root, "error")
        if (errObj is Map<*, *>) {
            val code = (MiniJson.getPath(errObj, "code") as? Double)?.toInt() ?: 0
            val msg = MiniJson.getPath(errObj, "message") as? String ?: ""
            diag("LIVE server error code=$code msg=${msg.take(120)}")
            // v2.9.4 — সার্ভারের এরর-লেখাটা detail-এ রাখো —
            // প্রথম ব্যর্থতার স্ট্রিপে আসল কারণ দেখাবে।
            if (msg.isNotBlank()) setFailDetail(msg)
            val outcome = classifySetupError(code, msg)
            setupOutcome = outcome
            if (state == LiveState.STREAMING) {
                streamError = "Live error ($code)"
                failCode = outcomeToFailCode(outcome)
            }
            return
        }
        val goAway = MiniJson.getPath(root, "goAway")
        if (goAway is Map<*, *>) {
            val timeLeft = MiniJson.getPath(goAway, "timeLeft") as? String ?: ""
            diag("LIVE goAway timeLeft=$timeLeft")
            goAwaySeen = true
        }
        val sc = MiniJson.getPath(root, "serverContent") ?: return
        val interimText = MiniJson.getPath(sc, "interimInputTranscription", "text") as? String
        if (!interimText.isNullOrBlank()) {
            transcript.updateInterim(interimText)
            val display = transcript.displayText
            diag("LIVE interim words=${countLiveWords(display)}")
            postToMain { listener?.onTranscript(display) }
        }
        val inText = MiniJson.getPath(sc, "inputTranscription", "text") as? String
        if (!inText.isNullOrBlank()) {
            transcript.addFinal(inText)
            val display = transcript.displayText
            diag("LIVE transcript words=${countLiveWords(display)}")
            postToMain { listener?.onTranscript(display) }
        }
        // v2.9.7 — SVW qe case 7: modelTurn-এর লেখা (সিস্টেম
        // নির্দেশনার পরিষ্কার ট্রান্সক্রিপ্ট) z-তে জমে;
        // turnComplete-এ এটাই চূড়ান্ত ফল। outputTranscription
        // (AUDIO মোড) থাকলেও একইভাবে জমে।
        val modelTurn = MiniJson.getPath(sc, "modelTurn")
        if (modelTurn is Map<*, *>) {
            val parts = MiniJson.getPath(modelTurn, "parts") as? List<*>
            parts?.forEach { part ->
                val t = (part as? Map<*, *>)?.get("text") as? String
                if (!t.isNullOrEmpty()) {
                    transcript.addClean(t)
                    // SVW-CLEAN-GROWTH-TS — পরিষ্কার লেখা বাড়ল
                    // (qe.java z3): ENDING-এর ৫সে টাইমার
                    // নতুন করে শুরু হবে।
                    lastCleanGrowthAtMs = System.currentTimeMillis()
                }
            }
        }
        val outTx = MiniJson.getPath(sc, "outputTranscription", "text") as? String
        if (!outTx.isNullOrEmpty()) {
            transcript.addOutputTranscription(outTx)
            lastCleanGrowthAtMs = System.currentTimeMillis()
        }
        if (MiniJson.getPath(sc, "turnComplete") == true) {
            turnCompleteSeen = true
            diag("LIVE turnComplete")
        }
        // v2.9.1 — অফিসিয়াল উদাহরণে generationComplete-ও
        // টার্ন শেষের সংকেত (turnComplete-এর পাশাপাশি)।
        if (MiniJson.getPath(sc, "generationComplete") == true) {
            // SVW-GEN-COMPLETE-TS — turnComplete নয়:
            // generationComplete এলে ৬০০ms-এ ফাইনাল
            // (SVW qe.java pe1); সময়টা ধরে রাখো।
            generationCompleteAtMs = System.currentTimeMillis()
            diag("LIVE generationComplete")
        }
    }
}
