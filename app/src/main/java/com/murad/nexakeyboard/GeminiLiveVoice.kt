package com.murad.nexakeyboard

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Base64
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * v2.7.57 — Gemini Live ভয়েস (SpeechRecognizer-এর বদলে)।
 *
 * নীতি (Smart Voice Writer-এর গভীর বিশ্লেষণ থেকে নেওয়া — কোড বা
 * প্রম্পট হুবহু কপি করা হয়নি, শুধু মেকানিজমের নীতি):
 *  1. মাইক থেকে সরাসরি অডিও ধরা (AudioRecord, 16kHz PCM mono) —
 *     SpeechRecognizer ব্যবহার হয় না।
 *  2. Gemini Live-এ WebSocket স্ট্রিম (BidiGenerateContent) — অডিও
 *     base64 PCM চাঙ্ক হিসেবে যায়; Gemini-ই শুনে লাইভ ট্রান্সক্রিপ্ট
 *     দেয়। লাইভ ট্রান্সক্রিপ্ট বলার সময়েই তৈরি হয়।
 *  3. সেগমেন্ট নেই — একটানা স্ট্রিম। লম্বা ডিক্টেশনে সেগমেন্টের
 *     সীমানায় শব্দ হারানোর সুযোগ নেই (v2.7.56-এ লম্বা ডিক্টেশনের
 *     ~৯০% হারিয়েছিল — এটাই মূল লক্ষ্য)।
 *  4. লাইভ ট্রান্সক্রিপ্ট "সেরাটা রাখা" — লম্বা সংস্করণ কখনো ছোট
 *     দিয়ে বদলানো হয় না।
 *  5. activityEnd-এর পর শব্দ না এলে মডেলের কাছে সরাসরি
 *     ট্রান্সক্রিপশন চাওয়া হয় (no-word watchdog)।
 *  6. temperature 0.3; automaticActivityDetection বন্ধ — ম্যানুয়াল
 *     activityStart/End।
 *  7. কী ফেইলওভার (401/403/429) — প্রত্যাখ্যাত কী বাদ দিয়ে পরের
 *     সেভ করা কী দিয়ে আবার চেষ্টা (Live-এ 401/403/429 তিনটিতেই —
 *     REST পথে শুধু 429-এ সুইচ হয়)।
 *  8. ফাইল ফলব্যাক — Live পুরো ব্যর্থ হলে জমানো অডিও (PCM ফাইল)
 *     REST generateContent-এ WAV হিসেবে পাঠিয়ে শোনানো হয়
 *     (GeminiClient.transcribeAudioWavDetailed) — শোনা অডিও
 *     কখনো ফেলা হয় না।
 *
 * কোনো OkHttp নির্ভরতা নেই (প্রজেক্টে OkHttp নেই) — WebSocket
 * RFC 6455 হাতে লেখা (SSLSocket + HTTP upgrade + ফ্রেম
 * এনকোড/ডিকোড)। JSON-ও হাতে লেখা ছোট পার্সার (MiniJson) —
 * org.json এখানে ব্যবহার হয়নি, যাতে pure লজিক standalone
 * টেস্ট করা যায়।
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
// LiveTranscriptAccumulator — "সেরাটা রাখা": লম্বা ট্রান্সক্রিপ্ট কখনো
// ছোট দিয়ে বদলানো হয় না (SVW-র নীতি; v2.7.54-এর P2-ও একই নীতি)।
// ---------------------------------------------------------------------------
class LiveTranscriptAccumulator {
    var best: String = ""
        private set

    fun update(text: String): String {
        val t = text.trim()
        if (t.length > best.length) best = t
        return best
    }

    fun reset() { best = "" }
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
enum class LiveSetupVariant { FULL, NO_HINT, NO_TRANSCRIPTION }

object LiveSetupBuilder {
    const val MODEL_PRIMARY = "gemini-3.1-flash-live-preview"
    const val MODEL_FALLBACK = "gemini-2.5-flash-live-preview"
    val MODELS = listOf(MODEL_PRIMARY, MODEL_FALLBACK)

    // Live ট্রান্সক্রিপশনের সিস্টেম নির্দেশনা — নিজের ভাষায় লেখা
    // (নীতি SVW-র মতো: কঠোর ট্রান্সক্রাইবার, স্ক্রিপ্ট ধরে রাখা,
    // অনুবাদ নয়; হুবহু প্রম্পট কপি করা হয়নি)।
    private const val INSTRUCTION_BN =
        "You are a strict transcription engine. Transcribe the spoken audio exactly, word for word, in Bengali. Write every word in Bengali script. Never translate into English. Output only the transcript, nothing else."
    private const val INSTRUCTION_EN =
        "You are a strict transcription engine. Transcribe the spoken audio exactly, word for word, in English. Write every word in English script. Never translate into Bengali. Output only the transcript, nothing else."
    private const val INSTRUCTION_GENERIC =
        "You are a strict transcription engine. Transcribe the spoken audio exactly, word for word, in the language spoken. Bengali words in Bengali script, English words in English script. Never translate. Output only the transcript, nothing else."

    fun buildSetupJson(model: String, variant: LiveSetupVariant, languageTag: String): String {
        val sysText = when (variant) {
            LiveSetupVariant.FULL -> if (languageTag == "bn-BD") INSTRUCTION_BN else INSTRUCTION_EN
            else -> INSTRUCTION_GENERIC
        }
        val sb = StringBuilder()
        sb.append("{\"setup\":{\"model\":\"models/")
        sb.append(model)
        sb.append("\",\"generationConfig\":{\"responseModalities\":[\"TEXT\"],\"temperature\":0.3},")
        sb.append("\"systemInstruction\":{\"parts\":[{\"text\":\"")
        sb.append(MiniJson.escape(sysText))
        sb.append("\"}]}")
        if (variant != LiveSetupVariant.NO_TRANSCRIPTION) {
            sb.append(",\"inputAudioTranscription\":{}")
        }
        sb.append(",\"realtimeInputConfig\":{\"automaticActivityDetection\":{\"disabled\":true}}}}")
        return sb.toString()
    }

    fun buildActivityStartJson(): String = "{\"realtimeInput\":{\"activityStart\":{}}}"
    fun buildActivityEndJson(): String = "{\"realtimeInput\":{\"activityEnd\":{}}}"

    fun buildAudioJson(base64Pcm: String): String =
        "{\"realtimeInput\":{\"audio\":{\"data\":\"$base64Pcm\",\"mimeType\":\"audio/pcm;rate=16000\"}}}"

    /** activityEnd-এর পর শব্দ না এলে মডেলের কাছে সরাসরি
     *  ট্রান্সক্রিপশন চাওয়া (no-word watchdog — SVW-র নীতি)। */
    fun buildAskTranscriptionJson(): String =
        "{\"clientContent\":{\"turns\":[{\"role\":\"user\",\"parts\":[{\"text\":\"Transcribe the audio from this session exactly as spoken, word for word, in the language spoken. Output only the transcript.\"}]}],\"turnComplete\":true}}"
}

// ---------------------------------------------------------------------------
// LiveWav — PCM (16kHz mono 16-bit) -> WAV (REST ফাইল ফলব্যাকের জন্য)।
// ---------------------------------------------------------------------------
object LiveWav {
    fun pcmToWav(pcm: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun writeStr(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun writeInt(v: Int) {
            out.write(v and 0xFF); out.write(v shr 8 and 0xFF)
            out.write(v shr 16 and 0xFF); out.write(v shr 24 and 0xFF)
        }
        fun writeShort(v: Int) { out.write(v and 0xFF); out.write(v shr 8 and 0xFF) }
        writeStr("RIFF"); writeInt(36 + pcm.size); writeStr("WAVE")
        writeStr("fmt "); writeInt(16); writeShort(1); writeShort(1)
        writeInt(16000); writeInt(32000); writeShort(2); writeShort(16)
        writeStr("data"); writeInt(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}

// ---------------------------------------------------------------------------
// সেটআপ/কানেক্ট ল্যাডার — কোন ফলাফলে পরের চেষ্টা কী হবে (pure, টেস্টযোগ্য)।
// ---------------------------------------------------------------------------
enum class LiveAttemptOutcome { READY, AUTH_ERROR, SETUP_ERROR, MODEL_ERROR, TRANSPORT_ERROR, TIMEOUT }

data class LiveAttempt(
    val keyIndex: Int,
    val variant: LiveSetupVariant,
    val modelIndex: Int,
    val transportTry: Int
)

class LiveSessionPlanner(val keyCount: Int, val modelCount: Int = LiveSetupBuilder.MODELS.size) {
    fun first(): LiveAttempt = LiveAttempt(0, LiveSetupVariant.FULL, 0, 1)

    fun next(current: LiveAttempt, outcome: LiveAttemptOutcome): LiveAttempt? {
        return when (outcome) {
            LiveAttemptOutcome.READY -> null
            LiveAttemptOutcome.AUTH_ERROR -> {
                // 401/403/429 — এই কী বাদ, পরের কী (FULL সেটআপ, প্রথম মডেল)।
                if (current.keyIndex + 1 < keyCount)
                    LiveAttempt(current.keyIndex + 1, LiveSetupVariant.FULL, 0, 1)
                else null
            }
            LiveAttemptOutcome.MODEL_ERROR -> {
                // মডেলের নাম ভুল — কী বদলে লাভ নেই, পরের মডেল।
                if (current.modelIndex + 1 < modelCount)
                    LiveAttempt(current.keyIndex, LiveSetupVariant.FULL, current.modelIndex + 1, 1)
                else null
            }
            LiveAttemptOutcome.SETUP_ERROR, LiveAttemptOutcome.TIMEOUT -> {
                // সেটআপ প্রত্যাখ্যাত — হিন্ট ছাড়া, তারপর
                // ট্রান্সক্রিপশন ছাড়া; সব ভ্যারিয়েন্ট শেষে পরের কী।
                val nextVariant = when (current.variant) {
                    LiveSetupVariant.FULL -> LiveSetupVariant.NO_HINT
                    LiveSetupVariant.NO_HINT -> LiveSetupVariant.NO_TRANSCRIPTION
                    LiveSetupVariant.NO_TRANSCRIPTION -> null
                }
                if (nextVariant != null)
                    LiveAttempt(current.keyIndex, nextVariant, current.modelIndex, 1)
                else if (current.keyIndex + 1 < keyCount)
                    LiveAttempt(current.keyIndex + 1, LiveSetupVariant.FULL, 0, 1)
                else null
            }
            LiveAttemptOutcome.TRANSPORT_ERROR -> {
                // নেটওয়ার্ক/সকেট — একই চেষ্টা আরেকবার (সর্বোচ্চ ২),
                // তারপর পরের কী।
                if (current.transportTry < 2) current.copy(transportTry = current.transportTry + 1)
                else if (current.keyIndex + 1 < keyCount)
                    LiveAttempt(current.keyIndex + 1, LiveSetupVariant.FULL, 0, 1)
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
// GeminiLiveVoice — Live সেশন অর্কেস্ট্রেটর (ক্যাপচার + সেন্ডার +
// ওয়ার্কার থ্রেড)। সার্ভিস এই ক্লাসের মাধ্যমে ভয়েস চালায়; UI,
// মোড-রিফাইন, কমিট — সব সার্ভিসের আগের পথেই হয়।
// ---------------------------------------------------------------------------
class GeminiLiveVoice(
    private val filesDir: File,
    private val postToMain: (Runnable) -> Unit,
    private val diag: (String) -> Unit
) {
    interface Listener {
        fun onReady()
        fun onTranscript(best: String)
        fun onFinal(text: String)
        fun onError(reason: String, canFallbackToFile: Boolean)
        fun onKeyWorked(key: String)
    }

    enum class LiveState { IDLE, CONNECTING, READY, STREAMING, ENDING, DONE, FAILED }

    companion object {
        const val HOST = "generativelanguage.googleapis.com"
        const val WS_PATH = "/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContent"
        const val SAMPLE_RATE = 16000
        const val CHUNK_BYTES = 3200 // 100ms @ 16kHz 16-bit mono
        const val SETUP_WAIT_MS = 8000L
        const val TURN_WAIT_MS = 2000L // activityEnd -> turnComplete
        const val ASK_WAIT_MS = 6000L // ask -> modelTurn
        const val MIN_FALLBACK_BYTES = 16000 // 0.5 সেকেন্ডের অডিও
    }

    @Volatile private var state = LiveState.IDLE
    @Volatile private var running = false
    @Volatile private var stopping = false
    @Volatile private var captureFailed = false
    @Volatile private var streamError: String? = null
    @Volatile private var setupOutcome: LiveAttemptOutcome? = null
    @Volatile private var turnCompleteSeen = false
    @Volatile private var askedForTranscript = false

    private var listener: Listener? = null
    private var workerThread: Thread? = null
    private var captureThread: Thread? = null
    private var senderThread: Thread? = null
    private var ws: LiveWebSocket? = null
    private val accumulator = LiveTranscriptAccumulator()
    private val audioQueue = ArrayBlockingQueue<ByteArray>(100)
    private var pcmOut: FileOutputStream? = null
    private var pcmBytes = 0L
    private var currentKey = ""

    /** ফাইল ফলব্যাকের জন্য জমানো PCM অডিও (সেশন শুরুতেই নতুন হয়)। */
    val audioFile: File get() = File(filesDir, "live-voice.pcm")

    fun audioFileHasEnough(): Boolean {
        return try {
            audioFile.exists() && audioFile.length() >= MIN_FALLBACK_BYTES
        } catch (e: Exception) {
            false
        }
    }

    fun start(keys: List<String>, languageTag: String, listener: Listener) {
        if (running) return
        this.listener = listener
        running = true
        stopping = false
        captureFailed = false
        streamError = null
        setupOutcome = null
        turnCompleteSeen = false
        askedForTranscript = false
        state = LiveState.CONNECTING
        accumulator.reset()
        audioQueue.clear()
        pcmBytes = 0
        currentKey = ""
        try { audioFile.delete() } catch (e: Exception) { }
        pcmOut = try { FileOutputStream(audioFile) } catch (e: Exception) { null }
        // ক্যাপচার সেশন শুরুতেই চলে (Live রেডি হওয়ার আগেও) — বলা
        // কথা ফাইলে জমে, তাই সেটআপ দেরি হলেও শুরুর শব্দ হারায় না;
        // Live ব্যর্থ হলে এই ফাইলই REST ফলব্যাকে শোনানো হয়।
        captureThread = Thread({ captureLoop() }, "live-capture").also { it.start() }
        senderThread = Thread({ senderLoop() }, "live-sender").also { it.start() }
        workerThread = Thread({ runSession(keys, languageTag) }, "live-worker").also { it.start() }
        diag("LIVE start keys=${keys.size} lang=$languageTag")
    }

    /** থামা (graceful): activityEnd পাঠিয়ে চূড়ান্ত ট্রান্সক্রিপ্টের
     *  জন্য অপেক্ষা করা হয়; onFinal দিয়ে শেষ হয়। */
    fun stop() {
        if (!running) return
        stopping = true
        try {
            ws?.sendText(LiveSetupBuilder.buildActivityEndJson())
        } catch (e: Exception) {
            diag("LIVE activityEnd send fail: ${e.message}")
        }
        // ওয়ার্কার থ্রেড ENDING পর্যায়ে চূড়ান্ত লেখা নিয়ে onFinal
        // ডাকবে; সার্ভিসের নিজের ১৫ সেকেন্ডের সেফটি-টাইমআউটও আছে।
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
        captureThread?.interrupt()
        senderThread?.interrupt()
        workerThread = null
        captureThread = null
        senderThread = null
        diag("LIVE cancel")
    }

    // ------------------------------------------------------------------
    // ক্যাপচার থ্রেড — AudioRecord থেকে PCM পড়ে ফাইলে লেখা + কিউতে দেওয়া।
    // ------------------------------------------------------------------
    private fun captureLoop() {
        val minBuf = try {
            AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
        } catch (e: Exception) {
            -1
        }
        if (minBuf <= 0) {
            diag("LIVE capture: bad min buffer $minBuf")
            captureFailed = true
            return
        }
        val bufSize = maxOf(minBuf, CHUNK_BYTES * 8)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize
            )
        } catch (e: Exception) {
            diag("LIVE capture create fail: ${e.message}")
            captureFailed = true
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            diag("LIVE capture not initialized")
            try { rec.release() } catch (e: Exception) { }
            captureFailed = true
            return
        }
        try {
            rec.startRecording()
        } catch (e: Exception) {
            diag("LIVE capture start fail: ${e.message}")
            try { rec.release() } catch (ignored: Exception) { }
            captureFailed = true
            return
        }
        val chunk = ByteArray(CHUNK_BYTES)
        try {
            while (running && !stopping) {
                val n = try { rec.read(chunk, 0, CHUNK_BYTES) } catch (e: Exception) { -1 }
                if (n < 0) {
                    diag("LIVE capture read error $n")
                    captureFailed = true
                    break
                }
                if (n == 0) continue
                val bytes = chunk.copyOf(n)
                try {
                    pcmOut?.write(bytes)
                    pcmOut?.flush()
                    pcmBytes += n
                } catch (e: Exception) {
                }
                // কিউ ভরে গেলে সবচেয়ে পুরনো চাঙ্ক ফেলে দাও (ফাইলে
                // সবই আছে — ফলব্যাকের জন্য কিছুই হারায় না)।
                if (!audioQueue.offer(bytes)) {
                    audioQueue.poll()
                    audioQueue.offer(bytes)
                }
            }
        } catch (e: Exception) {
            diag("LIVE capture loop fail: ${e.message}")
        } finally {
            try { rec.stop() } catch (e: Exception) { }
            try { rec.release() } catch (e: Exception) { }
            try { pcmOut?.close() } catch (e: Exception) { }
            pcmOut = null
        }
    }

    // ------------------------------------------------------------------
    // সেন্ডার থ্রেড — কিউয়ের অডিও চাঙ্ক Live-এ পাঠানো (READY হলেই)।
    // ------------------------------------------------------------------
    private fun senderLoop() {
        while (running) {
            val chunk = try {
                audioQueue.take()
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                break
            }
            // READY/ STREAMING না হওয়া পর্যন্ত অপেক্ষা (সেটআপ
            // দেরি হলেও শুরুর কথা হারাবে না — কিউয়ে জমে থাকে)।
            var waited = 0
            while (running && !stopping && state != LiveState.STREAMING) {
                try { Thread.sleep(50) } catch (e: InterruptedException) { break }
                waited += 50
                if (waited > 20000) break
            }
            if (!running || stopping) break
            if (state != LiveState.STREAMING) continue // সেশন রেডি হয়নি — চাঙ্ক বাদ
            val socket = ws ?: continue
            try {
                socket.sendText(
                    LiveSetupBuilder.buildAudioJson(
                        Base64.encodeToString(chunk, Base64.NO_WRAP)
                    )
                )
            } catch (e: Exception) {
                diag("LIVE send audio fail: ${e.message}")
                break
            }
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
        while (attempt != null && running && !stopping && !captureFailed) {
            val key = keys[attempt.keyIndex]
            val model = LiveSetupBuilder.MODELS[attempt.modelIndex]
            currentKey = key
            diag("LIVE attempt key#${attempt.keyIndex} variant=${attempt.variant} model=$model try=${attempt.transportTry}")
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
                    socket.sendText(LiveSetupBuilder.buildSetupJson(model, attempt.variant, languageTag))
                } catch (e: Exception) {
                    diag("LIVE setup send fail: ${e.message}")
                    attempt = planner.next(attempt, LiveAttemptOutcome.TRANSPORT_ERROR)
                    closeSocket(socket)
                    continue
                }
                val outcome = waitForSetup(socket)
                when (outcome) {
                    LiveAttemptOutcome.READY -> { ready = true; break }
                    else -> {
                        attempt = planner.next(attempt, outcome)
                        closeSocket(socket)
                    }
                }
            } else if (status == 401 || status == 403 || status == 429) {
                diag("LIVE connect HTTP $status key#${attempt.keyIndex}")
                attempt = planner.next(attempt, LiveAttemptOutcome.AUTH_ERROR)
                closeSocket(socket)
            } else {
                diag("LIVE connect status=$status")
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
            if (captureFailed) {
                failSession("Microphone not found — check the mic", canFallback = false)
            } else {
                failSession("Live session failed", canFallback = audioFileHasEnough())
            }
            return
        }
        // READY — activityStart, তারপর একটানা স্ট্রিম।
        state = LiveState.READY
        val workedKey = currentKey
        postToMain { listener?.onReady() }
        postToMain { listener?.onKeyWorked(workedKey) }
        diag("LIVE ready key worked")
        try {
            ws?.sendText(LiveSetupBuilder.buildActivityStartJson())
        } catch (e: Exception) {
            diag("LIVE activityStart send fail: ${e.message}")
            failSession("Live session failed", canFallback = audioFileHasEnough())
            return
        }
        state = LiveState.STREAMING
        streamLoop()
        if (stopping) {
            endSessionGracefully()
        } else {
            failSession(
                streamError ?: "Live connection lost",
                canFallback = audioFileHasEnough()
            )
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
                if (captureFailed) {
                    streamError = "Microphone not found — check the mic"
                    break
                }
                continue
            } catch (e: Exception) {
                diag("LIVE stream read fail: ${e.message}")
                break
            }
            if (streamError != null) break
        }
    }

    /** থামার পরের ENDING পর্যায়: turnComplete-এর জন্য অপেক্ষা;
     *  শব্দ না এলে মডেলের কাছে সরাসরি ট্রান্সক্রিপশন চাওয়া;
     *  তারপর onFinal। */
    private fun endSessionGracefully() {
        state = LiveState.ENDING
        turnCompleteSeen = false
        askedForTranscript = false
        val socket = ws
        var finalText = accumulator.best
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
            finalText = accumulator.best
            if (finalText.isBlank()) {
                // no-word watchdog — মডেলের কাছে সরাসরি চাওয়া।
                askedForTranscript = true
                diag("LIVE no words after activityEnd — asking for transcription")
                try {
                    socket.sendText(LiveSetupBuilder.buildAskTranscriptionJson())
                } catch (e: Exception) {
                    diag("LIVE ask send fail: ${e.message}")
                }
                val deadline2 = System.currentTimeMillis() + ASK_WAIT_MS
                while (running && System.currentTimeMillis() < deadline2) {
                    try {
                        val msg = socket.readTextMessage() ?: break
                        handleMessage(msg)
                        if (accumulator.best.isNotBlank()) break
                        if (turnCompleteSeen) break
                    } catch (e: SocketTimeoutException) {
                        continue
                    } catch (e: Exception) {
                        break
                    }
                }
                finalText = accumulator.best
            }
        }
        diag("LIVE final words=${countLiveWords(finalText)}")
        finishSession(finalText)
    }

    private fun finishSession(finalText: String) {
        if (state == LiveState.DONE || state == LiveState.FAILED) return
        state = LiveState.DONE
        running = false
        workerThread = null
        captureThread = null
        senderThread = null
        try { ws?.sendClose() } catch (e: Exception) { }
        try { ws?.close() } catch (e: Exception) { }
        ws = null
        postToMain { listener?.onFinal(finalText) }
    }

    private fun failSession(reason: String, canFallback: Boolean) {
        if (state == LiveState.DONE || state == LiveState.FAILED) return
        state = LiveState.FAILED
        running = false
        workerThread = null
        captureThread = null
        senderThread = null
        try { ws?.close() } catch (e: Exception) { }
        ws = null
        diag("LIVE fail: $reason fallback=$canFallback")
        postToMain { listener?.onError(reason, canFallback) }
    }

    /** সার্ভারের একটা মেসেজ হ্যান্ডল করা (setup / error /
     *  inputTranscription / modelTurn / turnComplete)। */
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
            if (state == LiveState.STREAMING) streamError = "Live error ($code)"
            return
        }
        val sc = MiniJson.getPath(root, "serverContent") ?: return
        val inText = MiniJson.getPath(sc, "inputTranscription", "text") as? String
        if (!inText.isNullOrBlank()) {
            val best = accumulator.update(inText)
            diag("LIVE transcript words=${countLiveWords(best)}")
            postToMain { listener?.onTranscript(best) }
        }
        // modelTurn — শুধু ENDING পর্যায়ে (ask-এর উত্তর) গণ্য হয়।
        val modelTurn = MiniJson.getPath(sc, "modelTurn")
        if (modelTurn != null && state == LiveState.ENDING) {
            val parts = MiniJson.getPath(modelTurn, "parts") as? List<*>
            val t = parts?.firstOrNull()?.let { MiniJson.getPath(it, "text") as? String }
            if (!t.isNullOrBlank()) {
                val best = accumulator.update(t)
                postToMain { listener?.onTranscript(best) }
            }
        }
        if (MiniJson.getPath(sc, "turnComplete") == true) {
            turnCompleteSeen = true
            diag("LIVE turnComplete")
        }
    }
}
