package com.murad.nexakeyboard

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * v2.9.6 — SVW-র "DraftRecognizer" (es0.java), হুবহু ধাঁচে:
 * লাইভ মাইকের একই PCM অডিও ParcelFileDescriptor পাইপ দিয়ে
 * ফোনের SpeechRecognizer-কে খাওয়ানো হয় (EXTRA_AUDIO_SOURCE,
 * 16000Hz, mono, PCM_16BIT) — সার্ভারে না গিয়ে ফোনেই
 * partial লেখা আসে, সেটাই লাইভ প্রিভিউ।
 *
 * - partial results-ই প্রিভিউ: committed (g) + চলমান partial (h)।
 * - onError হলে partial committed-এ ঢুকিয়ে backoff-সহ
 *   (120ms → দ্বিগুণ → সর্বোচ্চ 1200ms) সেশন আবার চালু হয়।
 * - ৬ সেকেন্ড watchdog: কথা শোনা গেলেও কোনো ফল না এলে
 *   সেশন বদলে ফেলা হয়।
 * - ৩ বার খালি চেষ্টা (কোনো লেখা ছাড়া এরর) হলে ড্রাফট বাদ
 *   দেওয়া হয় ("dropping the live draft") — তখন Live/
 *   ফাইল পথই চলে।
 * - শুধু SDK 31+ (EXTRA_AUDIO_SOURCE পাইপ ওই API থেকে)।
 * - start()/stop() main থ্রেড থেকে ডাকতে হবে (recognizer
 *   main-থ্রেডের); stop() ভেতরে recognizer ভাঙা main-এ পোস্ট করে।
 */
class DraftRecognizer(
    private val context: Context,
    private val languageTag: String,
    private val onDraft: (String) -> Unit
) {
    companion object {
        private const val SAMPLE_RATE = 16000
        private const val RESTART_BASE_MS = 120L
        private const val RESTART_MAX_MS = 1200L
        private const val WATCHDOG_MS = 6000L
        private const val MAX_EMPTY_ATTEMPTS = 3
        // কথা শনাক্তকরণ: 16-bit স্যাম্পল এই মানের উপরে গেলে
        // কথা ধরা হয় (SVW es0.a — ±1200)।
        private const val SPEECH_AMPLITUDE = 1200
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val queue = ArrayBlockingQueue<ByteArray>(64)
    private val lock = Any()

    @Volatile private var running = false
    @Volatile private var dropped = false
    @Volatile private var speechSeen = false
    @Volatile private var lastCallbackMs = 0L
    private var restartDelayMs = RESTART_BASE_MS
    private var emptyAttempts = 0

    private var recognizer: SpeechRecognizer? = null
    private var readFd: ParcelFileDescriptor? = null
    private var writeFd: ParcelFileDescriptor? = null
    private var pipeOut: ParcelFileDescriptor.AutoCloseOutputStream? = null
    private var writerThread: Thread? = null

    // g — চূড়ান্ত ফল; h — চলমান partial (lock-এ সুরক্ষিত)।
    private val committed = StringBuilder()
    private var currentPartial = ""

    /** প্রিভিউ লেখা: committed + চলমান partial। */
    fun draftText(): String {
        synchronized(lock) {
            val c = committed.toString().trim()
            val p = currentPartial.trim()
            return when {
                c.isEmpty() -> p
                p.isEmpty() -> c
                else -> "$c $p"
            }
        }
    }

    fun hasSpeech(): Boolean = speechSeen
    fun isDropped(): Boolean = dropped

    /** রেকর্ডারের চাঙ্ক-কলব্যাক থেকে (ক্যাপচার থ্রেড): পাইপের
     *  কিউতে দাও; কিউ ভরে গেলে সবচেয়ে পুরনো ফেলে দাও। */
    fun feedPcm(chunk: ByteArray) {
        if (!running || dropped) return
        // কথা শনাক্তকরণ (amplitude) — watchdog-এর জন্য।
        var i = 0
        while (i + 1 < chunk.size) {
            val lo = chunk[i].toInt() and 0xFF
            val hi = chunk[i + 1].toInt()
            val sample = (hi shl 8) or lo
            if (sample > SPEECH_AMPLITUDE || sample < -SPEECH_AMPLITUDE) {
                speechSeen = true
                break
            }
            i += 2
        }
        if (!queue.offer(chunk.copyOf())) {
            queue.poll()
            queue.offer(chunk.copyOf())
        }
    }

    /** প্রিভিউ শুরু (main থ্রেড থেকে)। false হলে প্রিভিউ
     *  চলবে না — Live/ফাইল পথই ভরসা। */
    fun start(): Boolean {
        if (running) return true
        if (Build.VERSION.SDK_INT < 31) return false
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return false
        running = true
        dropped = false
        speechSeen = false
        restartDelayMs = RESTART_BASE_MS
        emptyAttempts = 0
        synchronized(lock) {
            committed.setLength(0)
            currentPartial = ""
        }
        lastCallbackMs = System.currentTimeMillis()
        writerThread = Thread({ writerLoop() }, "DraftPcmWriter").also { it.start() }
        return createSession()
    }

    /** প্রিভিউ থামাও: writer থামে, recognizer ধ্বংস হয়,
     *  পাইপ বন্ধ হয়। draftText() আগেই পড়ে রাখতে হবে। */
    fun stop() {
        if (!running) return
        running = false
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.post { destroySession() }
        writerThread?.interrupt()
        writerThread = null
    }

    // ------------------------------------------------------------------
    // সেশন: পাইপ + recognizer বানানো / ভাঙা (main থ্রেডে)।
    // ------------------------------------------------------------------
    private fun createSession(): Boolean {
        if (!running || dropped) return false
        val pipe = try {
            ParcelFileDescriptor.createPipe()
        } catch (e: Exception) {
            return false
        }
        readFd = pipe[0]
        writeFd = pipe[1]
        pipeOut = try {
            ParcelFileDescriptor.AutoCloseOutputStream(writeFd)
        } catch (e: Exception) {
            closePipe()
            return false
        }
        val rec = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: Exception) {
            null
        } ?: run {
            closePipe()
            return false
        }
        recognizer = rec
        rec.setRecognitionListener(recognitionListener)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, 2) // PCM_16BIT
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 30000)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 20000)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 30000)
        }
        lastCallbackMs = System.currentTimeMillis()
        return try {
            rec.startListening(intent)
            true
        } catch (e: Exception) {
            destroySession()
            false
        }
    }

    private fun destroySession() {
        try { recognizer?.cancel() } catch (e: Exception) { }
        try { recognizer?.destroy() } catch (e: Exception) { }
        recognizer = null
        closePipe()
    }

    private fun closePipe() {
        try { pipeOut?.close() } catch (e: Exception) { }
        pipeOut = null
        try { writeFd?.close() } catch (e: Exception) { }
        writeFd = null
        try { readFd?.close() } catch (e: Exception) { }
        readFd = null
    }

    /** এরর/ওয়াচডগে সেশন আবার চালু (backoff-সহ, main থ্রেডে)। */
    private fun scheduleRestart() {
        if (!running || dropped) return
        val delay = restartDelayMs
        restartDelayMs = minOf(restartDelayMs * 2, RESTART_MAX_MS)
        mainHandler.postDelayed({
            if (!running || dropped) return@postDelayed
            destroySession()
            if (!createSession()) {
                // বানানো গেল না — আবার চেষ্টা (backoff চলবে)।
                scheduleRestart()
            }
        }, delay)
    }

    // ------------------------------------------------------------------
    // Writer থ্রেড — কিউয়ের PCM পাইপে লেখা (২০০ms করে poll);
    // ৬ সেকেন্ড watchdog: কথা শোনা গেলেও ফল না এলে সেশন বদলাও।
    // ------------------------------------------------------------------
    private fun writerLoop() {
        while (running) {
            val bytes = try {
                queue.poll(200, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                break
            }
            if (bytes != null) {
                try {
                    pipeOut?.write(bytes)
                    pipeOut?.flush()
                } catch (e: Exception) {
                    // পাইপ বন্ধ (সেশন বদল হচ্ছে) — নতুন পাইপ
                    // এলে লেখা আবার চলবে; এখানে কিছু নয়।
                }
            }
            if (running && !dropped && speechSeen && draftText().isEmpty() &&
                System.currentTimeMillis() - lastCallbackMs > WATCHDOG_MS
            ) {
                lastCallbackMs = System.currentTimeMillis()
                mainHandler.post { scheduleRestart() }
            }
        }
    }

    // ------------------------------------------------------------------
    // RecognitionListener — partial/final/error (main থ্রেডে)।
    // ------------------------------------------------------------------
    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: android.os.Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        // onEndOfSpeech: কিছু নয় — onResults/onError-ই সেশন
        // সামলায়; আটকে গেলে ৬ সেকেন্ড watchdog আছে।
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) {
            lastCallbackMs = System.currentTimeMillis()
            if (!running) return
            // চলমান partial committed-এ ঢুকিয়ে নাও (হারাবে না)।
            val hadText = commitPartialLocked()
            if (!hadText && draftText().isEmpty()) {
                emptyAttempts++
                if (emptyAttempts >= MAX_EMPTY_ATTEMPTS) {
                    // ৩ বার খালি — recognizer এই অডিও থেকে
                    // কিছুই বের করতে পারছে না; ড্রাফট বাদ দাও।
                    dropped = true
                    destroySession()
                    return
                }
            } else {
                emptyAttempts = 0
            }
            scheduleRestart()
        }
        override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        override fun onPartialResults(partialResults: android.os.Bundle?) {
            lastCallbackMs = System.currentTimeMillis()
            restartDelayMs = RESTART_BASE_MS
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty()
            if (text.isNotBlank()) {
                synchronized(lock) { currentPartial = text.trim() }
                onDraft(draftText())
            }
        }
        override fun onResults(results: android.os.Bundle?) {
            lastCallbackMs = System.currentTimeMillis()
            restartDelayMs = RESTART_BASE_MS
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty()
            synchronized(lock) {
                if (text.isNotBlank()) {
                    if (committed.isNotEmpty()) committed.append(" ")
                    committed.append(text.trim())
                }
                currentPartial = ""
            }
            onDraft(draftText())
            // চূড়ান্ত ফল এলেও শোনা চলবে — পরের সেগমেন্টের
            // জন্য সেশন আবার চালু করো।
            if (running && !dropped) scheduleRestart()
        }
    }

    /** চলমান partial committed-এ ঢোকাও; কিছু ছিল কিনা ফেরত দাও। */
    private fun commitPartialLocked(): Boolean {
        synchronized(lock) {
            val p = currentPartial.trim()
            currentPartial = ""
            if (p.isEmpty()) return false
            if (committed.isNotEmpty()) committed.append(" ")
            committed.append(p)
            return true
        }
    }
}
