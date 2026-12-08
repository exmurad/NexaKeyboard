package com.murad.nexakeyboard

import android.util.Base64
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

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
 *  3. মডেল: ডেডিকেটেড ট্রান্সক্রিপশন মডেল
 *     gemini-3.5-transcribe-live (responseModalities TEXT —
 *     মডেল কোনো উত্তর দেয় না, শুধু ট্রান্সক্রাইব করে)।
 *     ফলব্যাক: gemini-4-live। v2.7.57-এর
 *     gemini-3.1-flash-live-preview ১৭ নভেম্বর ২০২৬-এ বন্ধ
 *     হয়ে গেছে — আর ব্যবহার করা যাবে না।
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
 * কোনো OkHttp নির্ভরতা নেই (প্রজেক্টে OkHttp নেই) — WebSocket
 * RFC 6455 হাতে লেখা (SSLSocket + HTTP upgrade + ফ্রেম
 * এনকোড/ডিকোড)। JSON-ও হাতে লেখা ছোট পার্সার (MiniJson)।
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
// LiveTranscriptBuilder — VERBATIM append: প্রতিটা final শুধু ওই
// অংশের লেখা (জোড়া দিতে হয়); interim শুধু দেখানোর জন্য — কমিট
// কখনো interim দিয়ে হয় না। একই final দুইবার এলে (re-delivery)
// দ্বিতীয়বার জোড়া হয় না।
// ---------------------------------------------------------------------------
class LiveTranscriptBuilder {
    private val finalParts = mutableListOf<String>()
    var interim: String = ""
        private set

    val finalText: String get() = finalParts.joinToString(" ").trim()

    /** দেখানোর লেখা: জমা final + চলতি interim। */
    val displayText: String
        get() = (finalParts + listOf(interim)).filter { it.isNotBlank() }.joinToString(" ").trim()

    fun addFinal(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (finalParts.lastOrNull() == t) return
        finalParts.add(t)
        interim = ""
    }

    fun updateInterim(text: String) {
        interim = text.trim()
    }

    fun reset() {
        finalParts.clear()
        interim = ""
    }
}

// ---------------------------------------------------------------------------
// WebSocket ফ্রেম (RFC 6455) — ক্লায়েন্ট-মাস্কড পাঠানো, সার্ভারের
// আনমাস্কড ফ্রেম পড়া। কোনো Android নির্ভরতা নেই — standalone টেস্টযোগ্য।
// ---------------------------------------------------------------------------
object LiveWsFrames {
    data class WsFrame(val opcode: Int, val fin: Boolean, val payload: ByteArray)

    fun encodeText(payload: ByteArray): ByteArray = encode(0x1, payload)
    fun encodeClose(): ByteArray = encode(0x8, ByteArray(0))
    fun encodePong(payload: ByteArray): ByteArray = encode(0xA, payload)

    fun encode(opcode: Int, payload: ByteArray): ByteArray {
        val mask = ByteArray(4).also { SecureRandom().nextBytes(it) }
        val out = ByteArrayOutputStream()
        out.write(0x80 or opcode)
        val len = payload.size
        when {
            len < 126 -> out.write(0x80 or len)
            len < 65536 -> {
                out.write(0x80 or 126)
                out.write(len shr 8 and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x80 or 127)
                for (shift in 56 downTo 0 step 8) out.write((len shr shift) and 0xFF)
            }
        }
        out.write(mask)
        for (i in payload.indices) out.write(payload[i].toInt() xor mask[i % 4].toInt())
        return out.toByteArray()
    }

    class Reader(private val input: InputStream) {
        /** একটা ফ্রেম পড়ো; clean EOF-এ null। read timeout-এ
         *  SocketTimeoutException ওঠে (কলার লুপ চালিয়ে যাবে)। */
        @Throws(SocketTimeoutException::class)
        fun readFrame(): WsFrame? {
            val b0 = input.read()
            if (b0 < 0) return null
            val b1 = readExact(1)?.get(0)?.toInt() ?: throw EOFException("ws header truncated")
            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                val ext = readExact(2) ?: throw EOFException("ws len truncated")
                len = ((ext[0].toInt() and 0xFF) shl 8 or (ext[1].toInt() and 0xFF)).toLong()
            } else if (len == 127L) {
                val ext = readExact(8) ?: throw EOFException("ws len truncated")
                len = 0
                for (b in ext) len = (len shl 8) or (b.toInt() and 0xFF).toLong()
            }
            val mask = if (masked) readExact(4) ?: throw EOFException("ws mask truncated") else null
            val payload = readExact(len.toInt()) ?: throw EOFException("ws payload truncated")
            if (mask != null) {
                for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
            return WsFrame(opcode, fin, payload)
        }

        private fun readExact(n: Int): ByteArray? {
            if (n == 0) return ByteArray(0)
            val buf = ByteArray(n)
            var off = 0
            while (off < n) {
                val r = input.read(buf, off, n - off)
                if (r < 0) return null
                off += r
            }
            return buf
        }
    }
}

// ---------------------------------------------------------------------------
// LiveWebSocket — SSLSocket + HTTP upgrade + টেক্সট মেসেজ (fragment
// জোড়া দেওয়া, ping-এ pong, close ধরা)।
// ---------------------------------------------------------------------------
class LiveWebSocket {
    private var socket: Socket? = null
    private var output: OutputStream? = null
    private var reader: LiveWsFrames.Reader? = null
    private val sendLock = Any()

    @Volatile var closedByServer = false
        private set
    var lastErrorBody: String? = null
        private set

    /** HTTP upgrade। ফেরত: HTTP স্ট্যাটাস (101 = সফল; 401/403/429 =
     *  কী/কোটা; 0 = ট্রান্সপোর্ট ব্যর্থতা)। */
    fun connect(host: String, path: String, connectTimeoutMs: Int = 10000): Int {
        val ssl = SSLSocketFactory.getDefault().createSocket(host, 443) as SSLSocket
        ssl.soTimeout = 1000 // রিড লুপ ১ সেকেন্ডে একবার জেগে ফ্ল্যাগ দেখবে
        ssl.tcpNoDelay = true
        val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
        val req = "GET $path HTTP/1.1\r\n" +
            "Host: $host\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\n" +
            "Sec-WebSocket-Version: 13\r\n\r\n"
        try {
            ssl.soTimeout = connectTimeoutMs
            ssl.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
            ssl.getOutputStream().flush()
            val buffered = BufferedInputStream(ssl.getInputStream())
            val headers = readHeaders(buffered, connectTimeoutMs)
            val statusLine = headers.firstOrNull() ?: return 0
            val status = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: 0
            if (status == 101) {
                // Sec-WebSocket-Accept যাচাই (proxy/ভুল হাতে ধরা)।
                val accept = headers.firstOrNull {
                    it.startsWith("Sec-WebSocket-Accept:", ignoreCase = true)
                }?.substringAfter(":", "")?.trim()
                val expected = Base64.encodeToString(
                    MessageDigest.getInstance("SHA-1")
                        .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII)),
                    Base64.NO_WRAP
                )
                if (accept != expected) return 0
                ssl.soTimeout = 1000
                socket = ssl
                output = ssl.getOutputStream()
                reader = LiveWsFrames.Reader(buffered)
                return 101
            }
            // 101 নয় — error body (থাকলে) পড়ে রাখো (মডেল-ভুল চেনার জন্য)।
            if (status == 400) {
                try {
                    ssl.soTimeout = 2000
                    val body = ByteArray(4096)
                    val n = buffered.read(body)
                    if (n > 0) lastErrorBody = String(body, 0, n, Charsets.UTF_8)
                } catch (e: Exception) {
                }
            }
            try { ssl.close() } catch (e: Exception) { }
            return status
        } catch (e: Exception) {
            try { ssl.close() } catch (ignored: Exception) { }
            return 0
        }
    }

    private fun readHeaders(input: InputStream, timeoutMs: Int): List<String> {
        val deadline = System.currentTimeMillis() + timeoutMs
        val buf = ByteArrayOutputStream()
        val one = ByteArray(1)
        while (System.currentTimeMillis() < deadline) {
            val n = try { input.read(one) } catch (e: SocketTimeoutException) { -2 } catch (e: Exception) { -1 }
            if (n == -1) break
            if (n == -2) continue
            if (n > 0) {
                buf.write(one[0].toInt())
                val bytes = buf.toByteArray()
                if (bytes.size >= 4 &&
                    bytes[bytes.size - 4] == '\r'.code.toByte() &&
                    bytes[bytes.size - 3] == '\n'.code.toByte() &&
                    bytes[bytes.size - 2] == '\r'.code.toByte() &&
                    bytes[bytes.size - 1] == '\n'.code.toByte()
                ) break
                if (bytes.size > 8192) break
            }
        }
        return String(buf.toByteArray(), Charsets.US_ASCII).split("\r\n").filter { it.isNotEmpty() }
    }

    fun sendText(text: String) {
        synchronized(sendLock) {
            val out = output ?: throw IllegalStateException("ws not connected")
            out.write(LiveWsFrames.encodeText(text.toByteArray(Charsets.UTF_8)))
            out.flush()
        }
    }

    fun sendPong(payload: ByteArray) {
        synchronized(sendLock) {
            val out = output ?: return
            try {
                out.write(LiveWsFrames.encodePong(payload))
                out.flush()
            } catch (e: Exception) {
            }
        }
    }

    fun sendClose() {
        synchronized(sendLock) {
            try {
                output?.write(LiveWsFrames.encodeClose())
                output?.flush()
            } catch (e: Exception) {
            }
        }
    }

    /** একটা সম্পূর্ণ টেক্সট মেসেজ পড়ো (fragment জোড়া দেওয়া, ping-এ
     *  pong)। close/EOF-এ null। read timeout-এ SocketTimeoutException। */
    @Throws(SocketTimeoutException::class)
    fun readTextMessage(): String? {
        val r = reader ?: return null
        val sb = StringBuilder()
        while (true) {
            val frame = r.readFrame() ?: return null
            when (frame.opcode) {
                0x9 -> sendPong(frame.payload)
                0x8 -> {
                    closedByServer = true
                    return null
                }
                0x1, 0x0 -> {
                    sb.append(String(frame.payload, Charsets.UTF_8))
                    if (frame.fin) return sb.toString()
                }
                // 0xA pong, অন্যান্য — উপেক্ষা।
            }
        }
    }

    fun close() {
        try { socket?.close() } catch (e: Exception) { }
        socket = null
        output = null
        reader = null
    }
}

// ---------------------------------------------------------------------------
// Live setup মেসেজ বানানো (JSON স্ট্রিং)।
// ---------------------------------------------------------------------------
object LiveSetupBuilder {
    const val MODEL_TRANSCRIBE = "gemini-3.5-transcribe-live"
    const val MODEL_CONVERSATIONAL = "gemini-4-live"
    val MODELS = listOf(MODEL_TRANSCRIBE, MODEL_CONVERSATIONAL)

    // কনভারসেশনাল ফলব্যাক মডেলের জন্য নির্দেশনা (ট্রান্সক্রিপশন
    // মডেলে systemInstruction নেই — সেখানে ভাষার নিয়ম শুধু
    // languageCodes + customVocabulary দিয়ে)।
    private const val INSTRUCTION_GENERIC =
        "You are a strict transcription engine. Transcribe the spoken audio exactly, word for word, in the language spoken. Bengali words in Bengali script, English words in English script. Never translate. Output only the transcript, nothing else."

    /** setup JSON — মডেল অনুযায়ী: ট্রান্সক্রিপশন মডেলে
     *  temperature/systemInstruction নেই; কনভারসেশনাল
     *  মডেলে দুটোই আছে। ভাষা: শুধু বাংলা+ইংরেজি
     *  (languageCodes bias — হার্ড ফিল্টার নয়)।
     *  v2.9.1 — অটো VAD: realtimeInputConfig আর নেই (সার্ভার
     *  ডিফল্টে নিজে কথা শোনে) — অফিসিয়াল কুইকস্টার্টের মতো। */
    fun buildSetupJson(model: String, languageTag: String): String {
        val langs = if (languageTag == "en-US") "\"en-US\",\"bn-BD\"" else "\"bn-BD\",\"en-US\""
        val sb = StringBuilder()
        sb.append("{\"setup\":{\"model\":\"models/")
        sb.append(model)
        if (model == MODEL_TRANSCRIBE) {
            sb.append("\",\"generationConfig\":{\"responseModalities\":[\"TEXT\"]},")
        } else {
            sb.append("\",\"generationConfig\":{\"responseModalities\":[\"TEXT\"],\"temperature\":0.3},")
            sb.append("\"systemInstruction\":{\"parts\":[{\"text\":\"")
            sb.append(MiniJson.escape(INSTRUCTION_GENERIC))
            sb.append("\"}]},")
        }
        sb.append("\"inputAudioTranscription\":{\"languageCodes\":[")
        sb.append(langs)
        sb.append("],\"mode\":\"VERBATIM\",\"customVocabulary\":[\"NexaKeyboard\",\"Gboard\"]}")
        sb.append("}}")
        return sb.toString()
    }

    // v2.9.1 — থামার সময় audioStreamEnd (Hybrid VAD): সার্ভার
    // একে immediate turn finalization বলে গণ্য করে — ডিফল্ট
    // সাইলেন্স অপেক্ষা বাদ যায়। activityStart/activityEnd আর
    // নেই (অটো VAD)।
    fun buildAudioStreamEndJson(): String = "{\"realtimeInput\":{\"audioStreamEnd\":{}}}" 

    fun buildAudioJson(base64Pcm: String): String =
        "{\"realtimeInput\":{\"audio\":{\"data\":\"$base64Pcm\",\"mimeType\":\"audio/pcm;rate=16000\"}}}"
}

// ---------------------------------------------------------------------------
// সেটআপ/কানেক্ট ল্যাডার — কোন ফলাফলে পরের চেষ্টা কী হবে (pure, টেস্টযোগ্য)।
// v2.7.57-এর ভ্যারিয়েন্ট ল্যাডার (FULL/NO_HINT/NO_TRANSCRIPTION)
// তোলা — ট্রান্সক্রিপশন মডেলে inputAudioTranscription-ই আসল কাজ,
// সেটা বাদ দিয়ে চেষ্টা করার মানে নেই।
// ---------------------------------------------------------------------------
enum class LiveAttemptOutcome { READY, AUTH_ERROR, SETUP_ERROR, MODEL_ERROR, TRANSPORT_ERROR, TIMEOUT }

data class LiveAttempt(
    val keyIndex: Int,
    val modelIndex: Int,
    val transportTry: Int
)

class LiveSessionPlanner(val keyCount: Int, val modelCount: Int = LiveSetupBuilder.MODELS.size) {
    fun first(): LiveAttempt = LiveAttempt(0, 0, 1)

    fun next(current: LiveAttempt, outcome: LiveAttemptOutcome): LiveAttempt? {
        return when (outcome) {
            LiveAttemptOutcome.READY -> null
            LiveAttemptOutcome.AUTH_ERROR -> {
                // 401/403/429 — এই কী বাদ, পরের কী (প্রথম মডেল)।
                if (current.keyIndex + 1 < keyCount)
                    LiveAttempt(current.keyIndex + 1, 0, 1)
                else null
            }
            LiveAttemptOutcome.MODEL_ERROR, LiveAttemptOutcome.SETUP_ERROR -> {
                // মডেলের নাম/সেটআপ ভুল — পরের মডেল; মডেল শেষে পরের কী।
                if (current.modelIndex + 1 < modelCount)
                    LiveAttempt(current.keyIndex, current.modelIndex + 1, 1)
                else if (current.keyIndex + 1 < keyCount)
                    LiveAttempt(current.keyIndex + 1, 0, 1)
                else null
            }
            LiveAttemptOutcome.TIMEOUT, LiveAttemptOutcome.TRANSPORT_ERROR -> {
                // নেটওয়ার্ক/সকেট — একই চেষ্টা আরেকবার (সর্বোচ্চ ২),
                // তারপর পরের কী।
                if (current.transportTry < 2) current.copy(transportTry = current.transportTry + 1)
                else if (current.keyIndex + 1 < keyCount)
                    LiveAttempt(current.keyIndex + 1, 0, 1)
                else null
            }
        }
    }
}

/** সার্ভারের সেটআপ-এররকে ল্যাডারের ফলাফলে ভাগ করো (pure, টেস্টযোগ্য)। */
fun classifySetupError(code: Int, message: String): LiveAttemptOutcome {
    return when (code) {
        401, 403, 429 -> LiveAttemptOutcome.AUTH_ERROR
        else -> if (message.contains("model", ignoreCase = true)) LiveAttemptOutcome.MODEL_ERROR
        else LiveAttemptOutcome.SETUP_ERROR
    }
}

fun countLiveWords(text: String): Int =
    text.trim().split("\\s+".toRegex()).count { it.isNotEmpty() }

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
        fun onKeyWorked(key: String)
    }

    enum class LiveState { IDLE, CONNECTING, READY, STREAMING, ENDING, DONE, FAILED }

    companion object {
        const val HOST = "generativelanguage.googleapis.com"
        const val WS_PATH = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val SAMPLE_RATE = 16000
        const val CHUNK_BYTES = 3200 // 100ms @ 16kHz 16-bit mono
        const val SETUP_WAIT_MS = 8000L
        const val TURN_WAIT_MS = 3000L // audioStreamEnd -> turnComplete/final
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

    private fun outcomeToFailCode(outcome: LiveAttemptOutcome): String = when (outcome) {
        LiveAttemptOutcome.MODEL_ERROR -> "MODEL"
        LiveAttemptOutcome.AUTH_ERROR -> "AUTH"
        LiveAttemptOutcome.SETUP_ERROR -> "SETUP"
        LiveAttemptOutcome.TIMEOUT -> "TIMEOUT"
        LiveAttemptOutcome.TRANSPORT_ERROR -> "NETWORK"
        LiveAttemptOutcome.READY -> "FAILED"
    }
    @Volatile private var turnCompleteSeen = false
    @Volatile private var goAwaySeen = false

    private var listener: Listener? = null
    private var workerThread: Thread? = null
    private var senderThread: Thread? = null
    private var ws: LiveWebSocket? = null
    private val transcript = LiveTranscriptBuilder()
    private val audioQueue = ArrayBlockingQueue<ByteArray>(100)
    private var currentKey = ""

    fun start(keys: List<String>, languageTag: String, listener: Listener) {
        if (running) return
        this.listener = listener
        running = true
        stopping = false
        streamError = null
        setupOutcome = null
        turnCompleteSeen = false
        goAwaySeen = false
        state = LiveState.CONNECTING
        transcript.reset()
        audioQueue.clear()
        currentKey = ""
        senderThread = Thread({ senderLoop() }, "live-sender").also { it.start() }
        workerThread = Thread({ runSession(keys, languageTag) }, "live-worker").also { it.start() }
        diag("LIVE start keys=${keys.size} lang=$languageTag")
    }

    /** রেকর্ডারের চাঙ্ক-কলব্যাক থেকে ডাকা হয় (ক্যাপচার থ্রেড) —
     *  কিউতে দেওয়া ছাড়া কিছু করে না, তাই রেকর্ডিং আটকায় না।
     *  কিউ ভরে গেলে সবচেয়ে পুরনো চাঙ্ক ফেলে দাও (ফাইলে সবই
     *  আছে — ফলব্যাকের জন্য কিছুই হারায় না)। */
    fun feedPcm(chunk: ByteArray) {
        if (!running || stopping) return
        if (!audioQueue.offer(chunk)) {
            audioQueue.poll()
            audioQueue.offer(chunk)
        }
    }

    /** থামা (graceful): শুধু stopping ফ্ল্যাগ — সেন্ডার কিউ
     *  খালি করে audioStreamEnd পাঠাবে, ওয়ার্কার ENDING পর্যায়ে
     *  চূড়ান্ত লেখা নিয়ে onFinal ডাকবে। */
    fun stop() {
        if (!running) return
        stopping = true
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
        senderThread?.interrupt()
        workerThread = null
        senderThread = null
        diag("LIVE cancel")
    }

    // ------------------------------------------------------------------
    // সেন্ডার থ্রেড — কিউয়ের অডিও চাঙ্ক Live-এ পাঠানো (STREAMING
    // হলেই)। থামলে কিউ খালি করে তারপর audioStreamEnd পাঠায় —
    // শেষের শব্দ না পৌঁছে ফাইনাল হওয়ার সুযোগ নেই।
    // ------------------------------------------------------------------
    private fun senderLoop() {
        var streamEndSent = false
        while (running) {
            val chunk = try {
                audioQueue.poll(100, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                break
            }
            if (chunk == null) {
                if (stopping && audioQueue.isEmpty()) {
                    if (!streamEndSent &&
                        (state == LiveState.STREAMING || state == LiveState.READY)
                    ) {
                        try {
                            ws?.sendText(LiveSetupBuilder.buildAudioStreamEndJson())
                            diag("LIVE audioStreamEnd sent after drain")
                        } catch (e: Exception) {
                            diag("LIVE audioStreamEnd send fail: ${e.message}")
                        }
                        streamEndSent = true
                    }
                    break
                }
                continue
            }
            // চাঙ্ক আছে — STREAMING হওয়া পর্যন্ত অপেক্ষা (থামলে
            // অপেক্ষা নয় — ড্রেন চালিয়ে যাও)।
            var waited = 0
            while (running && state != LiveState.STREAMING) {
                if (stopping) break
                try { Thread.sleep(50) } catch (e: InterruptedException) { break }
                waited += 50
                if (waited > 20000) break
            }
            if (!running) break
            if (state == LiveState.STREAMING) {
                try {
                    ws?.sendText(
                        LiveSetupBuilder.buildAudioJson(
                            Base64.encodeToString(chunk, Base64.NO_WRAP)
                        )
                    )
                } catch (e: Exception) {
                    diag("LIVE send audio fail: ${e.message}")
                    break
                }
            }
            // STREAMING নয় — চাঙ্ক বাদ (ফাইলে আছে)।
        }
    }

    // ------------------------------------------------------------------
    // ওয়ার্কার থ্রেড — কানেক্ট + সেটআপ ল্যাডার, তারপর স্ট্রিম লুপ,
    // থামলে ENDING (চূড়ান্ত ট্রান্সক্রিপ্ট)।
    // ------------------------------------------------------------------
    private fun runSession(keys: List<String>, languageTag: String) {
        val planner = LiveSessionPlanner(keys.size)
        var attempt: LiveAttempt? = planner.first()
        var ready = false
        while (attempt != null && running && !stopping) {
            val key = keys[attempt.keyIndex]
            val model = LiveSetupBuilder.MODELS[attempt.modelIndex]
            currentKey = key
            diag("LIVE attempt key#${attempt.keyIndex} model=$model try=${attempt.transportTry}")
            state = LiveState.CONNECTING
            val socket = LiveWebSocket()
            val path = WS_PATH + "?key=" + key
            val status = try {
                socket.connect(HOST, path)
            } catch (e: Exception) {
                diag("LIVE connect fail: ${e.message}")
                0
            }
            if (status == 101) {
                ws = socket
                try {
                    socket.sendText(LiveSetupBuilder.buildSetupJson(model, languageTag))
                } catch (e: Exception) {
                    diag("LIVE setup send fail: ${e.message}")
                    failCode = "NETWORK"
                    attempt = planner.next(attempt, LiveAttemptOutcome.TRANSPORT_ERROR)
                    closeSocket(socket)
                    continue
                }
                val outcome = waitForSetup(socket)
                when (outcome) {
                    LiveAttemptOutcome.READY -> { ready = true; break }
                    else -> {
                        failCode = outcomeToFailCode(outcome)
                        attempt = planner.next(attempt, outcome)
                        closeSocket(socket)
                    }
                }
            } else if (status == 401 || status == 403 || status == 429) {
                diag("LIVE connect HTTP $status key#${attempt.keyIndex}")
                failCode = "AUTH"
                attempt = planner.next(attempt, LiveAttemptOutcome.AUTH_ERROR)
                closeSocket(socket)
            } else {
                diag("LIVE connect status=$status")
                failCode = "NETWORK" 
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
        // READY — v2.9.1 অটো VAD: activityStart আর নেই; সার্ভার
        // নিজে কথা শোনে। সরাসরি STREAMING।
        state = LiveState.READY
        val workedKey = currentKey
        postToMain { listener?.onReady() }
        postToMain { listener?.onKeyWorked(workedKey) }
        diag("LIVE ready key worked")
        state = LiveState.STREAMING
        streamLoop()
        if (stopping) {
            endSessionGracefully()
        } else {
            // v2.9.1 — সার্ভার-এরর এলে handleMessage failCode
            // বসিয়েছে; না বসালে DROPPED (সংযোগ ছিন্ন)।
            if (failCode == "FAILED") failCode = "DROPPED"
            failSession(canFallback = true)
        }
    }

    private fun closeSocket(socket: LiveWebSocket) {
        try { socket.close() } catch (e: Exception) { }
        if (ws === socket) ws = null
    }

    /** সেটআপের উত্তরের জন্য অপেক্ষা (setupComplete / সার্ভার-এরর /
     *  close / টাইমআউট)। */
    private fun waitForSetup(socket: LiveWebSocket): LiveAttemptOutcome {
        setupOutcome = null
        val deadline = System.currentTimeMillis() + SETUP_WAIT_MS
        while (running && !stopping) {
            if (System.currentTimeMillis() >= deadline) return LiveAttemptOutcome.TIMEOUT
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
     *  (interim দিয়ে কমিট নয় — interim অনুমান, চূড়ান্ত নয়)। */
    private fun endSessionGracefully() {
        state = LiveState.ENDING
        turnCompleteSeen = false
        val socket = ws
        var finalText = transcript.finalText
        if (socket != null) {
            val deadline = System.currentTimeMillis() + TURN_WAIT_MS
            while (running && System.currentTimeMillis() < deadline && !turnCompleteSeen) {
                try {
                    val msg = socket.readTextMessage() ?: break
                    handleMessage(msg)
                    if (turnCompleteSeen) break
                } catch (e: SocketTimeoutException) {
                    continue
                } catch (e: Exception) {
                    break
                }
            }
            finalText = transcript.finalText
        }
        if (finalText.isBlank()) {
            diag("LIVE no final text after audioStreamEnd — file fallback")
            failCode = "NO_FINAL"
            failSession(canFallback = true)
            return
        }
        diag("LIVE final words=${countLiveWords(finalText)}")
        finishSession(finalText)
    }

    private fun finishSession(finalText: String) {
        if (state == LiveState.DONE || state == LiveState.FAILED) return
        state = LiveState.DONE
        running = false
        workerThread = null
        senderThread = null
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
        senderThread = null
        try { ws?.close() } catch (e: Exception) { }
        ws = null
        val code = failCode
        diag("LIVE fail: $code fallback=$canFallback")
        postToMain { listener?.onError(code, canFallback) }
    }

    /** সার্ভারের একটা মেসেজ হ্যান্ডল করা (setup / error /
     *  inputTranscription / interim / turnComplete / goAway)।
     *  modelTurn কখনো ট্রান্সক্রিপ্ট হিসেবে নেওয়া হয় না —
     *  ট্রান্সক্রিপশন মডেল ওটা পাঠায়ই না, আর কনভারসেশনাল
     *  ফলব্যাকের উত্তরও আমাদের লেখা নয়। */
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
        if (MiniJson.getPath(sc, "turnComplete") == true) {
            turnCompleteSeen = true
            diag("LIVE turnComplete")
        }
        // v2.9.1 — অফিসিয়াল উদাহরণে generationComplete-ও
        // টার্ন শেষের সংকেত (turnComplete-এর পাশাপাশি)।
        if (MiniJson.getPath(sc, "generationComplete") == true) {
            turnCompleteSeen = true
            diag("LIVE generationComplete")
        }
    }
}
