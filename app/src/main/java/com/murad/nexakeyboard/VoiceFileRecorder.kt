package com.murad.nexakeyboard

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * v2.7.58 — ফাইল-ভিত্তিক ভয়েস রেকর্ডার (Gemini Live-এর বদলে)।
 *
 * মাইক থেকে সরাসরি অডিও ধরে PCM ফাইলে লেখে (AudioRecord, 16kHz
 * mono) — কোনো স্ট্রিমিং নেই, কোনো লাইভ ট্রান্সক্রিপ্ট নেই।
 * মাইক বন্ধ হলে সার্ভিস এই ফাইলটাই Gemini REST-এ পাঠিয়ে
 * (GeminiClient.transcribeAudioWavDetailed) লেখা নেয়। বলার
 * সময় লেখা দেখার দরকার নেই (মুরাদ, ৭ ডিসেম্বর ০১:১০)।
 *
 * ক্যাপচার লুপ v2.7.57-এর GeminiLiveVoice.captureLoop থেকে
 * নেওয়া (একই স্যাম্পল রেট/বাফার/সোর্স) — WebSocket/Live
 * অংশ বাদ দেওয়া হয়েছে। LiveWav-ও ওই ফাইল থেকেই আনা।
 */

// ---------------------------------------------------------------------------
// LiveWav — PCM -> WAV (44 বাইট হেডার + কাঁচা PCM)।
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
// v2.7.60 (1) — নীরবতা-গেট (pure, টেস্টযোগ্য): PCM-এ আসল কথা
// আছে কিনা — স্থায়ী কথা চাই (MAX-উইন্ডো নয়)। পরপর ৩টা 100ms
// (1600 স্যাম্পল) উইন্ডো থ্রেশহোল্ডের উপরে থাকতে হবে — একটা
// ওয়ার্ড ≈ ২০০–৩০০ms, তাই মিনিমাম একটা ওয়ার্ডই এই শর্ত
// পূরণ করে। ৫০ms-এর ভাইব্রেশন বাজ, আঙুলের টোকা, মাইক চালুর
// পপ — এগুলো সর্বোচ্চ ২টা উইন্ডো জোরালো করে (সীমানা ছুঁলেও),
// তাই গেট পার হয় না। নীরবতা/ফ্যানের শব্দে সব উইন্ডোর RMS
// থ্রেশহোল্ডের নিচে থাকে; ফিসফিসও উপরে যায়।
// ---------------------------------------------------------------------------
/** প্রত্যেক 100ms উইন্ডোর শূন্য-গড় RMS একবার করে action-এ দেওয়া হয়।
 *  v2.7.61 (1) — DC বাদ: প্রথমে উইন্ডোর গড় (DC অফসেট) বের করে
 *  তারপর গড় থেকে বিচ্যুতির RMS মাপা হয়। মাইকের স্থির অফসেট
 *  (১২০-র উপরে হলেও) আর RMS-এ ধরা পড়ে না — শুধু আসল
 *  ওঠানামা (কথা/নয়েজ) মাপা হয়। বিশুদ্ধ DC উইন্ডোর RMS ০। */
private fun forEachWindowRms(pcm: ByteArray, action: (Double) -> Unit) {
    val windowSamples = 1600 // 100ms @ 16kHz
    val totalSamples = pcm.size / 2
    var start = 0
    while (start < totalSamples) {
        val end = minOf(start + windowSamples, totalSamples)
        // Pass 1: গড় (DC)। Pass 2: গড় থেকে বিচ্যুতির বর্গের গড়।
        var sum = 0.0
        var n = 0
        var i = start
        while (i < end) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val sample = (hi shl 8) or lo
            sum += sample
            n++
            i++
        }
        val mean = if (n > 0) sum / n else 0.0
        var sumSq = 0.0
        i = start
        while (i < end) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val sample = (hi shl 8) or lo
            val d = sample - mean
            sumSq += d * d
            i++
        }
        action(if (n > 0) kotlin.math.sqrt(sumSq / n) else 0.0)
        start = end
    }
}

fun pcmMaxWindowRms(pcm: ByteArray): Double {
    var maxRms = 0.0
    forEachWindowRms(pcm) { rms -> if (rms > maxRms) maxRms = rms }
    return maxRms
}

/** ফাইলের বেসলাইন — সবচেয়ে শান্ত 100ms উইন্ডোর শূন্য-গড় RMS।
 *  নীরব রেকর্ডিংয়ে এটাই ফোনের নয়েজ ফ্লোর (AGC-তে ওঠা বা
 *  রুমের শব্দ); কথাসহ ফাইলে এটা বিরতির নীরবতা (~০)। */
fun pcmBaselineRms(pcm: ByteArray): Double {
    var baseline = Double.MAX_VALUE
    var any = false
    forEachWindowRms(pcm) { rms ->
        any = true
        if (rms < baseline) baseline = rms
    }
    return if (any) baseline else 0.0
}

/** অভিযোজিত থ্রেশহোল্ড (v2.7.61 (2)) — বেসলাইন ১৫০-র নিচে হলে
 *  স্থির ১২০: শান্ত ঘরে ফিসফিসও (RMS ~২১২) পাস করে, আর
 *  v2.7.60-এর RMS ১২৩-এর টেস্টও ভাঙে না। বেসলাইন ১৫০+
 *  হলে (AGC-তে ওঠা নয়েজ ফ্লোর — পুরো ফাইলটাই জোরালো)
 *  থ্রেশহোল্ড ২০০: নয়েজ আর গেট পার হয় না, আসল কথা
 *  (ফিসফিস ~২১২, কথা ~১৪০০) পাস করে। */
fun pcmSpeechThreshold(pcm: ByteArray): Double {
    val baseline = pcmBaselineRms(pcm)
    return if (baseline < VoiceFileRecorder.SPEECH_NOISE_FLOOR_RMS)
        VoiceFileRecorder.SPEECH_MIN_WINDOW_RMS.toDouble()
    else
        VoiceFileRecorder.SPEECH_RAISED_THRESHOLD
}

/** সবচেয়ে লম্বা টানা "কথা" রান — পরপর কয়টা 100ms উইন্ডো
 *  অভিযোজিত থ্রেশহোল্ডের উপরে আছে। ৫০ms-এর বাজ/টোকা সর্বোচ্চ ২। */
fun pcmSpeechRun(pcm: ByteArray): Int {
    val threshold = pcmSpeechThreshold(pcm)
    var best = 0
    var run = 0
    forEachWindowRms(pcm) { rms ->
        if (rms >= threshold) {
            run++
            if (run > best) best = run
        } else {
            run = 0
        }
    }
    return best
}

fun pcmHasSpeech(pcm: ByteArray): Boolean {
    return pcmSpeechRun(pcm) >= VoiceFileRecorder.SPEECH_MIN_CONSEC_WINDOWS
}

/** v2.8.9 (6c) — চাঙ্ক-কাটার জন্য শেষ বিরতির শেষ: PCM-এ পরপর
 *  minQuietWindows (ডিফল্ট ৩ = ৩০০ms) থ্রেশহোল্ডের নিচের
 *  উইন্ডোর শেষ রান যেখানে শেষ হয়েছে, সেই বাইট অফসেট; এমন
 *  রান না থাকলে -1। চাঙ্কের সীমানা বিরতিতে পড়লে মাঝ-শব্দে
 *  কাটা পড়ে না। */
fun pcmLastPauseEnd(pcm: ByteArray, minQuietWindows: Int = 3): Int {
    val threshold = pcmSpeechThreshold(pcm)
    var run = 0
    var lastEnd = -1
    var w = 0
    forEachWindowRms(pcm) { rms ->
        if (rms < threshold) {
            run++
            if (run >= minQuietWindows) {
                lastEnd = minOf((w + 1) * 1600, pcm.size / 2) * 2
            }
        } else {
            run = 0
        }
        w++
    }
    return lastEnd
}

// ---------------------------------------------------------------------------
// FileVoiceToggle — মাইক টগলের অবস্থা (pure, টেস্টযোগ্য)।
// সার্ভিসের আসল টগল (toggleVoiceTyping + voiceFileProcessing)
// এই নিয়মেই চলে — এখানে নিয়মটা এক জায়গায় লেখা, যাতে
// টেস্টে যাচাই করা যায়: ২য় চাপ = প্রসেসিং (ক্যানসেল নয়),
// প্রসেসিং চলছে — চাপ উপেক্ষা; ক্যানসেল/শেষ হলে IDLE।
// ---------------------------------------------------------------------------
enum class FileVoiceUiState { IDLE, RECORDING, PROCESSING }

class FileVoiceToggle {
    var state: FileVoiceUiState = FileVoiceUiState.IDLE
        private set

    /** মাইক চাপের ফল — কোন অবস্থায় যেতে হবে। */
    fun onMicPress(): FileVoiceUiState {
        state = when (state) {
            FileVoiceUiState.IDLE -> FileVoiceUiState.RECORDING
            FileVoiceUiState.RECORDING -> FileVoiceUiState.PROCESSING
            FileVoiceUiState.PROCESSING -> FileVoiceUiState.PROCESSING
        }
        return state
    }

    /** ক্যানসেল (Back / ☰→✕ / লক) — সব অবস্থা থেকে IDLE। */
    fun onCancel() {
        state = FileVoiceUiState.IDLE
    }

    /** কমিট / নো-ইনপুট / ব্যর্থতা — শেষে IDLE। */
    fun onDone() {
        state = FileVoiceUiState.IDLE
    }
}

// ---------------------------------------------------------------------------
// VoiceFileRecorder — AudioRecord থেকে PCM ফাইলে রেকর্ড।
// ---------------------------------------------------------------------------
class VoiceFileRecorder(
    private val filesDir: File,
    private val diag: (String) -> Unit
) {
    companion object {
        const val SAMPLE_RATE = 16000
        const val CHUNK_BYTES = 3200 // 100ms @ 16kHz 16-bit mono
        const val MIN_RECORD_BYTES = 32000 // 1.0 সেকেন্ডের অডিও (v2.7.60: মুরাদের নিয়ম — ১ সেকেন্ডের কম কোনো ভয়েস হয় না)
        // v2.7.59 (1) — নীরবতা-গেট: 100ms উইন্ডোতে RMS এর নিচে
        // হলে কথা নেই (নীরবতা/ফ্যানের শব্দ)। ফিসফিস/আস্তে বলাও
        // এই মানের উপরে যায়, তাই 120 রাখা হলো (16-bit স্কেল)।
        const val SPEECH_MIN_WINDOW_RMS = 120
        // v2.7.60 (1) — স্থায়ী কথা: পরপর কয়টা 100ms উইন্ডো
        // থ্রেশহোল্ডের উপরে থাকতে হবে। একটা ওয়ার্ড ≈ ২০০–৩০০ms
        // বলে ৩ রাখা হলো — ৫০ms-এর বাজ/টোকা/পপ সর্বোচ্চ ২টা
        // উইন্ডো ছুঁতে পারে, তাই গেট পার হয় না।
        const val SPEECH_MIN_CONSEC_WINDOWS = 3
        // v2.7.61 (2) — অভিযোজিত থ্রেশহোল্ডের সীমা: বেসলাইন
        // (সবচেয়ে শান্ত উইন্ডো) এই মানের উপরে গেলে ফাইলের
        // নয়েজ ফ্লোর AGC-তে উঠে গেছে ধরা হয় — তখন থ্রেশহোল্ড
        // SPEECH_RAISED_THRESHOLD-এ যায়। ১৫০-র নিচে স্থির ১২০।
        const val SPEECH_NOISE_FLOOR_RMS = 150.0
        const val SPEECH_RAISED_THRESHOLD = 200.0
    }

    /** এই সেশনের রেকর্ডিং ফাইল (সেশন শুরুতেই নতুন হয়)। */
    val audioFile: File get() = File(filesDir, "voice-record.pcm")

    @Volatile private var running = false
    @Volatile private var stopping = false
    @Volatile private var captureFailed = false
    private var captureThread: Thread? = null
    // @Volatile — ক্যাপচার থ্রেড সেট করে, start() পড়ে (তৈরি
    // হয়েছে কিনা দেখতে); ভিজিবিলিটি না থাকলে start() ১
    // সেকেন্ড অযথা অপেক্ষা করত।
    @Volatile private var recorder: AudioRecord? = null
    private var pcmOut: FileOutputStream? = null
    private var pcmBytes = 0L
    /** v2.9.0 — Live স্ট্রিমের জন্য চাঙ্ক-কলব্যাক: ক্যাপচার
     *  থ্রেড থেকে প্রতি 100ms চাঙ্কের কপি পাঠায়। */
    var onChunk: ((ByteArray) -> Unit)? = null

    /** রেকর্ড শুরু — মাইক না পেলে false (সার্ভিস তখন
     *  "Microphone not found" দেখাবে)। */
    fun start(): Boolean {
        if (running) return true
        running = true
        stopping = false
        captureFailed = false
        pcmBytes = 0
        try { audioFile.delete() } catch (e: Exception) { }
        pcmOut = try { FileOutputStream(audioFile) } catch (e: Exception) { null }
        captureThread = Thread({ captureLoop() }, "file-voice-capture").also { it.start() }
        // ক্যাপচার থ্রেড AudioRecord বানাতে না পারলে
        // captureFailed সত্যি হয় — একটু অপেক্ষা করে দেখো।
        var waited = 0
        while (waited < 1000 && !captureFailed && recorder == null) {
            try { Thread.sleep(50) } catch (e: InterruptedException) { break }
            waited += 50
        }
        if (captureFailed) {
            running = false
            return false
        }
        diag("FILE record start")
        return true
    }

    /** রেকর্ড থামাও — ক্যাপচার থ্রেড শেষ হওয়া পর্যন্ত অপেক্ষা
     *  (সর্বোচ্চ ~৩ সেকেন্ড), ফাইল বন্ধ করে মোট বাইট ফেরত দাও। */
    fun stop(): Long {
        if (!running) return pcmBytes
        stopping = true
        try { captureThread?.join(3000) } catch (e: Exception) { }
        captureThread = null
        try { pcmOut?.flush(); pcmOut?.close() } catch (e: Exception) { }
        pcmOut = null
        try { recorder?.stop(); recorder?.release() } catch (e: Exception) { }
        recorder = null
        running = false
        return pcmBytes
    }

    /** ক্যান্সেল: সাথে সাথে সব থামাও, ফাইল মুছে ফেলো। */
    fun cancel() {
        stopping = true
        running = false
        try { captureThread?.interrupt() } catch (e: Exception) { }
        try { captureThread?.join(500) } catch (e: Exception) { }
        captureThread = null
        try { pcmOut?.close() } catch (e: Exception) { }
        pcmOut = null
        try { recorder?.stop(); recorder?.release() } catch (e: Exception) { }
        recorder = null
        try { audioFile.delete() } catch (e: Exception) { }
        diag("FILE record cancel")
    }

    /** ফাইলে যথেষ্ট অডিও আছে কিনা (খালি/অতি ছোট রেকর্ডিং
     *  "কোনো ভয়েস পাওয়া যায়নি" হবে)। */
    fun hasEnough(): Boolean {
        return try {
            audioFile.exists() && audioFile.length() > MIN_RECORD_BYTES
        } catch (e: Exception) {
            false
        }
    }

    /** ফাইলের PCM বাইট পড়ো (WAV বানানোর জন্য)। */
    fun readPcm(): ByteArray? {
        return try { audioFile.readBytes() } catch (e: Exception) { null }
    }

    // ------------------------------------------------------------------
    // ক্যাপচার থ্রেড — AudioRecord থেকে PCM পড়ে ফাইলে লেখা।
    // (v2.7.57 GeminiLiveVoice.captureLoop-এর মতোই, কিউ ছাড়া —
    // Live-এ পাঠানোর কিছু নেই, ফাইলই সব।)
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
            diag("FILE capture: bad min buffer $minBuf")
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
            diag("FILE capture create fail: ${e.message}")
            captureFailed = true
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            diag("FILE capture not initialized")
            try { rec.release() } catch (e: Exception) { }
            captureFailed = true
            return
        }
        recorder = rec
        try {
            rec.startRecording()
        } catch (e: Exception) {
            diag("FILE capture start fail: ${e.message}")
            try { rec.release() } catch (ignored: Exception) { }
            recorder = null
            captureFailed = true
            return
        }
        val chunk = ByteArray(CHUNK_BYTES)
        try {
            while (running && !stopping) {
                val n = try { rec.read(chunk, 0, CHUNK_BYTES) } catch (e: Exception) { -1 }
                if (n < 0) {
                    diag("FILE capture read error $n")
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
                // v2.9.0 — Live-এর জন্য চাঙ্কের কপি (ফাইলে
                // লেখার পর; কলব্যাক ভারী কিছু করবে না)।
                onChunk?.invoke(bytes)
            }
        } catch (e: Exception) {
            diag("FILE capture loop fail: ${e.message}")
            captureFailed = true
        } finally {
            try { pcmOut?.flush() } catch (e: Exception) { }
        }
    }
}
