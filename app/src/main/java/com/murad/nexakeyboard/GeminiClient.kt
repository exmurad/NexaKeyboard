package com.murad.nexakeyboard

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.Collections
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal Gemini client. No new Gradle dependencies: HttpURLConnection
 * for the network call and org.json (built into Android) for parsing.
 *
 * Endpoint: POST https://generativelanguage.googleapis.com/v1beta/models/
 *           gemini-3.5-flash-lite:generateContent
 * Auth: header "x-goog-api-key: <key>" — the key is only ever read from
 * SharedPreferences, never hardcoded and never logged.
 *
 * All calls run on a background thread. Callbacks are posted to the main
 * thread, so callers can safely insert text / show a Toast in them.
 *
 * v2.3 — errors are no longer swallowed: every call returns a
 * GeminiResult (Ok with the text, or Fail with a plain-language
 * reason: "Invalid API key", "No internet", "Quota exceeded", ...).
 * The old (String?) callbacks are kept for existing callers and
 * simply receive null on failure.
 */
object GeminiClient {

    private const val URL_STRING =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"

    private val mainHandler = Handler(Looper.getMainLooper())

    /** v2.7.51 (8) — Gemini কী অটো-সুইচ: ৪২৯ (কোটা শেষ) এলে
     *  পরের সংরক্ষিত কী দিয়ে আবার চেষ্টা করা হয়। provider
     *  কীগুলো active-প্রথম ক্রমে দেয়; onKeySwitched যেই কী
     *  চললো সেটাকে active হিসেবে persist করে। সার্ভিস
     *  (NexaKeyboardService.onCreate) এগুলো বসায়; সেট না
     *  থাকলে failover হয় না — শুধু আগের মতো একটাই কী
     *  চেষ্টা হয়। */
    @Volatile var keyFailoverProvider: (() -> List<String>)? = null
    @Volatile var onKeySwitched: ((String) -> Unit)? = null

    /** Result of a Gemini call: the text, or a plain-language reason. */
    sealed class GeminiResult {
        data class Ok(val text: String) : GeminiResult()
        data class Fail(val reason: String) : GeminiResult()
    }

    /** Real connectivity test: asks Gemini to "Say OK". */
    fun testKey(apiKey: String, callback: (GeminiResult) -> Unit) {
        // v2.7.51 (8) — TEST-এ failover নয়: যে কী পরীক্ষা
        // হচ্ছে সেটাই যাচাই হবে (অন্য কী দিয়ে OK বলা যাবে না)।
        generateDetailed("Say OK", apiKey, callback, failover = false)
    }

    /** v2.7.39 (3) — Murad's OWN voice prompts (4 Dec 2026, his
     *  words, VERBATIM — do NOT edit, do NOT add safeguards.
     *  The old three voice prompts (Original/Refine/Professional)
     *  were deleted completely (old guidance constant included).
     *  v2.7.40 (1) — the Professional prompt above was REPLACED
     *  (4 Dec 2026): Murad's new "executive communication assistant"
     *  prompt, verbatim — the v2.7.39 Professional prompt ("executive
     *  Bengali communication editor") is fully deleted. Original and
     *  Refine are unchanged.
     *  v2.7.41 (4) — the Professional prompt was REPLACED AGAIN
     *  (5 Dec 2026): Murad asked Sakin to draft it in her own words,
     *  then corrected the draft (5 Dec 04:00) — the AI must NOT
     *  compose a message in its own way; the user's OWN words are
     *  kept and only professionalized (no new content, no Subject /
     *  salutation / sign-off unless dictated). The v2.7.40
     *  "executive communication assistant" prompt is fully deleted.
     *  Original and Refine are unchanged.
     *  If a problem appears, Murad himself will decide about editing.
     *  v2.7.54 (P4-10) — Refine prompt rule 1 tightened (Murad-authorized
     *  permanent voice fix, 6 Dec 22:50): content words must never be
     *  removed; a word changes only when confident it was misheard.
     *  Audio path: the prompt is sent as-is with the audio (the audio
     *  IS the input — no transcript appended). Recognizer path: the raw
     *  transcript is appended after the prompt ("Transcript:\n" + raw)
     *  — that is input delivery, not an edit to his prompt. */
    private const val MURAD_VOICE_PROMPT_ORIGINAL =
        "You are a verbatim transcription formatter. Your job is to reproduce the speaker's EXACT words, adding only punctuation and fixing only clear errors. RULES: 1. WORDS: Keep every word exactly as spoken. Do not add, remove, rephrase, or translate any word. 2. LANGUAGE: Write each word in the script of the language it was spoken in. Bengali words stay in Bengali script — NEVER convert a Bengali word to English, even if it is a loanword. For example, 'ইংরেজি লেআউটে' must stay 'ইংরেজি লেআউটে', NEVER 'English layout-এ'. English words stay in English script. The output language is ONLY Bengali or English: NEVER write Hindi or Urdu words, not even in Bengali script — write the Bengali equivalent instead. 3. PUNCTUATION: Insert accurate punctuation (।, commas, question marks, and periods) based on natural speech pauses. 4. MISHEARD WORDS: If a word does not fit the surrounding context, it was misheard — replace it with the word that fits. For example, in a sentence about a keyboard layout, 'লেখা উঠে' does not fit and must be corrected to 'লেআউটে'. In a sentence about punctuation, 'দাড়ি' must be corrected to 'দাঁড়ি' (with chandrabindu). 5. TYPOS: Fix only obvious spelling typos. Output ONLY the final text. No explanations, no labels, no preamble."
    // v2.7.55 (SVW নীতি) — Refine-এর rule 1-এ সম্পূর্ণতার বাক্য যোগ
    // ("Transcribe ALL ... Cleaning removes fillers, not content.").
    // v2.7.55-SVW-COMPLETE
    private const val MURAD_VOICE_PROMPT_REFINE =
        "You are a bilingual (Bengali and English) speech-to-text editor. Your job is to turn raw dictated speech into fluent, natural written language. RULES: 1. FLUENCY: Remove fillers (এ, অ, মানে, ইয়ে, um, uh, like), false starts, and repeated words. Fix broken sentences, grammar, and awkward phrasing so the text reads smoothly. Do NOT remove any content word. Only remove the listed fillers (এ, অ, মানে, ইয়ে, um, uh, like) and exact repeated words. If you are unsure whether a word is a filler, KEEP it. Do NOT change a word to a different word unless you are confident it was misheard AND the replacement fits the context exactly. Transcribe ALL of the input from the first word to the last. Never summarise, never skip a sentence, never stop early. Cleaning removes fillers, not content. 2. LANGUAGE: Write the output in the SAME language the speaker used. Bengali speech becomes fluent Bengali; English speech becomes fluent English. NEVER translate: Bengali words stay in Bengali script, even loanwords. For example, 'ইংরেজি লেআউটে' must stay 'ইংরেজি লেআউটে', NEVER 'English layout-এ'. English words stay in English script. Do NOT transliterate English words into Bengali or Bengali words into English. The output language is ONLY Bengali or English: NEVER write Hindi or Urdu words, not even in Bengali script — if speech sounds Hindi-like, write its Bengali equivalent instead. 3. PUNCTUATION: Add correct punctuation (।, commas, question marks, and periods). 4. MISHEARD WORDS: Correct words the recognizer clearly misheard, using the surrounding context. For example, a familiar English word transcribed as a Bengali word (like 'Mode' heard as 'মোট') must be corrected to the English word. A technical word like 'লেআউটে' misheard as 'লেখা উঠে' must be corrected to 'লেআউটে'. In a sentence about punctuation, 'দাড়ি' must be corrected to 'দাঁড়ি'. 5. TONE: Keep the speaker's natural tone and intent. Do not make it formal. Output ONLY the final refined text. No explanations, no labels, no preamble."
    private const val MURAD_VOICE_PROMPT_PROFESSIONAL =
        """You are an expert bilingual (Bengali and English) professional editor. The user will dictate text in Bengali or English. Your job is to write the user's OWN words in a professional, formal style.

Keep the user's words, meaning, and content exactly as spoken. Do NOT add new content, do NOT invent details, and do NOT write a new message from the user's points. Do NOT add a Subject line, salutation, or sign-off unless the user dictated those words themselves. If the user gives a meta-instruction (for example, "আমাকে একটা চিঠি লিখে দাও"), leave it out and professionalize only the actual content they spoke. Only polish the language: use formal, polite, professional vocabulary and sentence structure, and fix grammar, spelling, and punctuation. The content stays the user's; only the style becomes professional. Write fluent, natural written language. Correct words the recognizer clearly misheard using the surrounding context (for example a familiar English word transcribed as a Bengali word, like 'Mode' heard as 'মোট', or a Bengali word heard as a different word) In a sentence about punctuation, 'দাড়ি' must be corrected to 'দাঁড়ি' (with chandrabindu)..

Language rule (the most important rule): Write the ENTIRE output in the SAME language the user spoke. If the user spoke Bengali, write the whole text in formal Bengali. If the user spoke English, write the whole text in formal English. Never translate the user's words into the other language, and never mix Bengali and English in the output. NEVER write Hindi or Urdu words, not even in Bengali script — write the Bengali equivalent instead. If the user spoke mainly one language with a few words of the other, use the main language they spoke. The only exception is when the user explicitly asks for a different language in their dictation (for example, speaking in Bengali and saying "ইংরেজিতে লিখে দাও") — then write the entire output in the language they asked for.

Output ONLY the final professional text. Do not add any introductory remarks, explanations, or extra text before or after it.
"""

    private fun refineVoicePrompt(raw: String): String =
        MURAD_VOICE_PROMPT_REFINE + "\n\nTranscript:\n$raw"

    fun refineVoiceText(raw: String, apiKey: String, callback: (String?) -> Unit) {
        val prompt = refineVoicePrompt(raw)
        generate(prompt, apiKey, callback)
    }

    /** Same as refineVoiceText, but the callback also gets the failure reason. */
    fun refineVoiceTextDetailed(
        raw: String,
        apiKey: String,
        callback: (GeminiResult) -> Unit
    ) {
        val prompt = refineVoicePrompt(raw)
        generateDetailed(prompt, apiKey, callback)
    }

    /** v2.7.44 (3) — Original ভয়েস: হুবহু + যতিচিহ্ন/বানান —
     *  Gemini দিয়ে (recognizer-এর কাঁচা লেখায় যতিচিহ্ন
     *  থাকে না বলে v2.7.43-এ Original Gemini ছাড়াই বসত)। */
    fun formatVoiceTextOriginalDetailed(raw: String, apiKey: String, callback: (GeminiResult) -> Unit) {
        val prompt = MURAD_VOICE_PROMPT_ORIGINAL + "\n\nTranscript:\n$raw"
        generateDetailed(prompt, apiKey, callback)
    }

    /** v2.7.4 — Professional ভয়েস: refine + প্রফেশনাল ঢঙ —
     *  একটাই কল (refine-এর পর changeTone করলে দুটো কল হতো —
     *  দেরি আর খরচ দুটোই বাড়ত)। ব্যাকরণ/দাঁড়ি-কমা ঠিক করে,
     *  তারপর প্রফেশনাল/ফরমাল ঢঙে নতুন করে লেখে — অর্থ আর
     *  ভাষা একই থাকে। */
    fun refineVoiceTextProfessionalDetailed(
        raw: String,
        apiKey: String,
        callback: (GeminiResult) -> Unit
    ) {
        // v2.7.39 (3) — Murad's own Professional prompt (verbatim).
        val prompt = MURAD_VOICE_PROMPT_PROFESSIONAL + "\n\nTranscript:\n$raw"
        generateDetailed(prompt, apiKey, callback)
    }

    /** v2.10.31 — হিন্দি শব্দ ধরা পড়লে বাংলায় রূপান্তর
     *  (মুরাদের অনুমোদন): অর্থ/তথ্য হুবহু, শুধু ভাষা
     *  বাংলা হবে; ইংরেজি শব্দ/ইমেইল/নম্বর যেমন আছে। */
    fun convertHindiToBanglaDetailed(
        text: String,
        apiKey: String,
        callback: (GeminiResult) -> Unit
    ) {
        val prompt = "The following text was dictated in Bengali but was " +
            "written with Hindi words in Bengali script. Rewrite it in " +
            "natural Bengali language, keeping the exact meaning and all " +
            "content. Keep English words, email addresses, links and " +
            "phone numbers exactly as they are. Output ONLY the Bengali " +
            "text. No explanations.\n\nText:\n" + text
        generateDetailed(prompt, apiKey, callback)
    }

    fun fixGrammar(text: String, apiKey: String, callback: (String?) -> Unit) {
        val prompt = "Fix grammar, spelling and punctuation only, do not rewrite " +
            "meaning, return only corrected text.\n\nText:\n$text"
        generate(prompt, apiKey, callback)
    }

    fun changeTone(text: String, tone: String, apiKey: String, callback: (String?) -> Unit) {
        val prompt = "Rewrite the following text in a $tone tone, keeping the " +
            "meaning the same. Return only the rewritten text.\n\nText:\n$text"
        generate(prompt, apiKey, callback)
    }

    /** v2.5.16 — Refine (Tone = "Refine"): ব্যাকরণ ও যতিচিহ্ন
     *  ঠিক করে লেখাটা পরিষ্কার ও স্বাভাবিক করো — অর্থ ও ভাষা
     *  একই রাখো, শুধু ঠিক করা লেখাটাই ফেরত দাও। */
    fun refineText(text: String, apiKey: String, callback: (String?) -> Unit) {
        val prompt = "Refine the following text: fix grammar, spelling " +
            "and punctuation, make it clear and natural, keeping the " +
            "meaning and language the same. Return only the refined " +
            "text, with no explanation.\n\nText:\n$text"
        generate(prompt, apiKey, callback)
    }

    /** v2.5 — Rewrite / Paraphrase (CleverType-style, via Gemini):
     *  restate the text in different words, same meaning, same
     *  language. Returns only the rewritten text. */
    fun rewriteText(text: String, apiKey: String, callback: (String?) -> Unit) {
        val prompt = "Paraphrase the following text: rewrite it in different " +
            "words, keeping the meaning, language and tone the same. " +
            "Return only the rewritten text, with no explanation.\n\nText:\n$text"
        generate(prompt, apiKey, callback)
    }

    /** v2.5 — Ask AI (Gemini), short Q&A only in this step — not a
     *  full Ask AI panel. The question is the text the user has
     *  typed; the answer is short (1–3 sentences) in the same
     *  language as the question. Returns only the answer. */
    fun askAi(question: String, apiKey: String, callback: (String?) -> Unit) {
        val prompt = "Answer the following question briefly, in 1 to 3 " +
            "sentences, in the same language as the question. " +
            "Return only the answer, with no explanation.\n\nQuestion:\n$question"
        generate(prompt, apiKey, callback)
    }

    /** v2.7.10 (5) — Translate (toolbar button): detect the
     *  language and translate into the other one (Bengali <->
     *  English) — return only the translation, no explanation. */
    fun translateText(text: String, apiKey: String, callback: (GeminiResult) -> Unit) {
        val prompt = "Detect the language of the following text and translate " +
            "it into the other language: if it is Bengali, translate it into " +
            "English; if it is English, translate it into Bengali. Keep names " +
            "and numbers as they are. Return ONLY the translation, with no " +
            "explanation and no quotes around it.\n\nText:\n$text"
        generateDetailed(prompt, apiKey, callback)
    }

    /** v2.7.57 — ফাইল ফলব্যাক (Gemini Live ব্যর্থ হলে): জমানো অডিও
     *  (WAV, base64) REST generateContent-এ পাঠিয়ে শোনানো হয় —
     *  শুধু ট্রান্সক্রিপশন (মোডের রিফাইন এর পরের ধাপে, আগের
     *  মতোই commitVoiceBuffer-এ হয়)। 429-এ failover আগের মতোই। */
    fun transcribeAudioWavDetailed(wavBase64: String, apiKey: String, callback: (GeminiResult) -> Unit) {
        Thread {
            val result = postAudioWithFailover(wavBase64, apiKey)
            mainHandler.post { callback(result) }
        }.start()
    }

    // SVW-HEDGED-FALLBACK — ফাইল fallback hedged প্যারালাল
    // (SVW je1.java a()): প্রথম মডেল সাথে সাথে, উত্তর
    // hedge-সময় (80ms×সেকেন্ড + ৬সে, je1.java i()) পেরোলে
    // বা ফেল করলে পরের মডেলও ছোড়া হয়; যেটা আগে সফল
    // হয় সেটাই নেওয়া হয়, বাকিগুলো cancel (সংযোগ
    // disconnect)। মডেল তালিকা SVW jh4.java:14। ভুল কী
    // (401/403) এলে সাথে সাথে থামা (je1.a)। সব মডেল
    // কোটায় ফেল করলেই পরের কী (আগের failover অপরিবর্তিত)।
    private val AUDIO_MODELS = listOf(
        "gemini-3.1-flash-lite", "gemini-2.5-flash", "gemini-2.5-flash-lite"
    )
    private val hedgePool = Executors.newCachedThreadPool { r ->
        Thread(r, "gemini-hedge").apply { isDaemon = true }
    }

    /** hedge অপেক্ষা (SVW je1.java i(): 80ms×সেকেন্ড + 6000)। */
    fun hedgeDelayMs(audioSeconds: Double): Long =
        6000L + (80.0 * audioSeconds).toLong()

    private fun postAudioWithFailover(wavBase64: String, apiKey: String): GeminiResult {
        val first = postAudioHedged(wavBase64, apiKey)
        if (first !is GeminiResult.Fail || !first.reason.startsWith("Quota exceeded")) return first
        val provider = keyFailoverProvider ?: return first
        val keys = try { provider() } catch (e: Exception) { return first }
        for (key in keys) {
            if (key == apiKey || key.isBlank()) continue
            val r = postAudioHedged(wavBase64, key)
            if (r is GeminiResult.Ok) {
                onKeySwitched?.invoke(key)
                return r
            }
            if (r !is GeminiResult.Fail || !r.reason.startsWith("Quota exceeded")) return r
        }
        return GeminiResult.Fail("Quota exceeded on all keys")
    }

    private fun postAudioHedged(wavBase64: String, apiKey: String): GeminiResult {
        // অডিওর দৈর্ঘ্য base64 থেকে (SVW je1.java i()-এর হিসাব:
        // বাইট = দৈর্ঘ্য×৩/৪, WAV 16kHz mono = 32000 বাইট/সে)।
        val audioSeconds = (wavBase64.length * 3.0 / 4.0) / 32000.0
        val hedgeMs = hedgeDelayMs(audioSeconds)
        val completion = ExecutorCompletionService<GeminiResult>(hedgePool)
        val connections = Collections.synchronizedSet(HashSet<HttpURLConnection>())
        var launched = 0
        var finished = 0
        var lastFail: GeminiResult.Fail? = null
        var allQuota = true
        fun launchNext() {
            val model = AUDIO_MODELS[launched]
            launched++
            Log.d("GeminiClient", "hedge launch $model (${audioSeconds.toInt()}s audio, hedge ${hedgeMs}ms)")
            completion.submit { tryPostAudioModel(wavBase64, apiKey, model, connections) }
        }
        fun cancelOthers() {
            synchronized(connections) {
                for (c in connections) try { c.disconnect() } catch (e: Exception) { }
            }
        }
        launchNext()
        var lastLaunchAt = System.currentTimeMillis()
        while (finished < launched || launched < AUDIO_MODELS.size) {
            val future = try {
                completion.poll(250, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                cancelOthers()
                return GeminiResult.Fail("Gemini error: interrupted")
            }
            if (future == null) {
                if (launched < AUDIO_MODELS.size &&
                    System.currentTimeMillis() - lastLaunchAt >= hedgeMs
                ) {
                    launchNext()
                    lastLaunchAt = System.currentTimeMillis()
                }
                continue
            }
            finished++
            val result = try { future.get() } catch (e: Exception) {
                GeminiResult.Fail("Gemini error: ${e.cause?.message ?: e.message ?: "unknown"}")
            }
            when (result) {
                is GeminiResult.Ok -> {
                    cancelOthers()
                    return result
                }
                is GeminiResult.Fail -> {
                    Log.w("GeminiClient", "hedge fail: ${result.reason}")
                    // ভুল কী — অন্য মডেলেও চলবে না (SVW je1.a:
                    // 401/403 এলে সাথে সাথে throw)।
                    if (result.reason.startsWith("Invalid API key")) {
                        cancelOthers()
                        return result
                    }
                    if (!result.reason.startsWith("Quota exceeded")) allQuota = false
                    lastFail = result
                    if (launched < AUDIO_MODELS.size) {
                        launchNext()
                        lastLaunchAt = System.currentTimeMillis()
                    }
                }
            }
        }
        return if (allQuota && lastFail != null)
            GeminiResult.Fail("Quota exceeded — try again later")
        else lastFail ?: GeminiResult.Fail("Gemini error: chain spent")
    }

    private fun tryPostAudioModel(
        wavBase64: String, apiKey: String, model: String,
        connections: MutableSet<HttpURLConnection>
    ): GeminiResult {
        val first = try {
            postAudio(wavBase64, apiKey, model, connections, thinkingBudgetZero = true)
        } catch (e: java.net.UnknownHostException) {
            GeminiResult.Fail("No internet — check connection")
        } catch (e: java.net.SocketTimeoutException) {
            GeminiResult.Fail("No internet — connection timed out")
        } catch (e: java.io.IOException) {
            GeminiResult.Fail("No internet — ${e.message ?: "network error"}")
        } catch (e: Exception) {
            GeminiResult.Fail("Gemini error: ${e.message ?: "unknown error"}")
        }
        // SVW je1.java-র no_thinking_budget তালিকার ধাঁচ:
        // মডেল thinkingConfig প্রত্যাখ্যান করলে বাজেট ছাড়া
        // একবার আবার।
        if (first is GeminiResult.Fail && first.reason.contains("thinking", ignoreCase = true)) {
            return try {
                postAudio(wavBase64, apiKey, model, connections, thinkingBudgetZero = false)
            } catch (e: Exception) {
                GeminiResult.Fail("Gemini error: ${e.message ?: "unknown error"}")
            }
        }
        return first
    }

    // SVW-POST-AUDIO-MODEL — মডেল প্যারামিটার (jh4.java:14
    // তালিকা) + thinkingBudget 0 (SVW je1.java c():171)।
    private fun postAudio(
        wavBase64: String, apiKey: String, model: String,
        connections: MutableSet<HttpURLConnection>,
        thinkingBudgetZero: Boolean
    ): GeminiResult {
        val body = JSONObject()
            .put("contents", org.json.JSONArray().put(
                JSONObject().put("parts", org.json.JSONArray()
                    .put(JSONObject().put("inlineData", JSONObject()
                        .put("mimeType", "audio/wav")
                        .put("data", wavBase64)))
                    // v2.7.59 (2) — ট্রান্সক্রিপশনে শুধু দুই ভাষা:
                    // বাংলা + ইংরেজি (মুরাদের নির্দেশ, ৭ ডিসেম্বর ০১:৩৯)।
                    // বাংলা শব্দ বাংলা অক্ষরে (বাংলিশ নয়), ইংরেজি শব্দ
                    // ইংরেজি অক্ষরে; আরবি/দেবনাগরী কখনো নয়। মোডের
                    // রিফাইন প্রম্পট বদলানো হয়নি — শুধু এই নির্দেশনা।
                    .put(JSONObject().put("text",
                        "Transcribe this audio exactly as spoken, word for word. " +
                        "Only two languages are allowed: Bengali and English. No other language or word may appear. " +
                        "Write each word in the script of the language it was spoken in: " +
                        "Bengali words in Bengali script — never write a Bengali word in Latin letters (never Banglish; never write 'Kemom asen vai?' — write 'কেমন আছেন ভাই?'). " +
                        "English words in English (Latin) script (for example GitHub, Gboard, NexaKeyboard). " +
                        "Mixed sentences: even when English words appear in the same sentence, each Bengali word must still be written in Bengali script — English words never change the script of Bengali words. Example: 'Phone OTP pathate ki abar taka poisa lage?' must be written as 'Phone OTP পাঠাতে কি আবার টাকা পয়সা লাগে?', never in Latin letters. " +
                        "Never use Arabic script. Never use Devanagari script. NEVER write Hindi or Urdu words, not even in Bengali script — the speaker speaks Bengali or English only; if speech sounds Hindi-like, write its Bengali equivalent instead. " +
                        "Examples: 'আমি GitHub-এ কোড রাখি' stays 'আমি GitHub-এ কোড রাখি'. " +
                        "'কেমন আছেন ভাই?' stays 'কেমন আছেন ভাই?'. " +
                        "'আসসালামু আলাইকুম' is written in Bengali script as 'আসসালামু আলাইকুম'. " +
                        "Never translate. Output only the transcript."))
                )
            ))
            .put("generationConfig", JSONObject().put("temperature", 0.3).apply {
                // SVW-THINKING-BUDGET — thinkingBudget 0
                // (SVW je1.java c()): ভাবনার সময় ছাড়াই উত্তর।
                if (thinkingBudgetZero) {
                    put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                }
            })
            .toString()
        // SVW je1.java-র ক্লায়েন্ট টাইমআউট: connect ১৫সে,
        // read ৬০সে (hedge-ই ধীর কলকে পেছনে ফেলে)।
        return postBody(
            body, apiKey, 15000, 60000,
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            connections
        )
    }

    fun generate(prompt: String, apiKey: String, callback: (String?) -> Unit, failover: Boolean = true) {
        generateDetailed(prompt, apiKey, { result ->
            callback(if (result is GeminiResult.Ok) result.text else null)
        }, failover = failover)
    }

    /** Full-result version: the callback always gets Ok or Fail. */
    fun generateDetailed(prompt: String, apiKey: String, callback: (GeminiResult) -> Unit, failover: Boolean = true) {
        Thread {
            val result = postWithFailover(prompt, apiKey, failover)
            mainHandler.post { callback(result) }
        }.start()
    }

    /** v2.7.51 (8) — একটা কী দিয়ে চেষ্টা; ৪২৯ (কোটা শেষ)
     *  হলে provider-এর পরের কীগুলো দিয়ে একই অনুরোধ আবার
     *  চেষ্টা করো (প্রতিটা কী একবারই)। যেই কী চলবে সেটা
     *  onKeySwitched-এ জানানো হয় (active persist হয়)।
     *  সব কী ৪২৯ হলে "Quota exceeded on all keys"। ৪২৯
     *  ছাড়া অন্য ভুলে (নেটওয়ার্ক/ভুল কী) সুইচ হয় না —
     *  অন্য কী দিয়ে সেটা ঠিক হবে না। */
    private fun postWithFailover(prompt: String, apiKey: String, failover: Boolean): GeminiResult {
        val first = tryPost(prompt, apiKey)
        if (!failover) return first
        if (first !is GeminiResult.Fail || !first.reason.startsWith("Quota exceeded")) return first
        val provider = keyFailoverProvider ?: return first
        val keys = try { provider() } catch (e: Exception) { return first }
        for (key in keys) {
            if (key == apiKey || key.isBlank()) continue
            val r = tryPost(prompt, key)
            if (r is GeminiResult.Ok) {
                onKeySwitched?.invoke(key)
                return r
            }
            if (r !is GeminiResult.Fail || !r.reason.startsWith("Quota exceeded")) return r
        }
        return GeminiResult.Fail("Quota exceeded on all keys")
    }

    private fun tryPost(prompt: String, apiKey: String): GeminiResult {
        return try {
            post(prompt, apiKey)
        } catch (e: java.net.UnknownHostException) {
            GeminiResult.Fail("No internet — check connection")
        } catch (e: java.net.SocketTimeoutException) {
            GeminiResult.Fail("No internet — connection timed out")
        } catch (e: java.io.IOException) {
            GeminiResult.Fail("No internet — ${e.message ?: "network error"}")
        } catch (e: Exception) {
            GeminiResult.Fail("Gemini error: ${e.message ?: "unknown error"}")
        }
    }

    /** Turn an HTTP error into a plain-language reason. */
    private fun httpError(code: Int, body: String): String {
        val msg = try {
            JSONObject(body).optJSONObject("error")?.optString("message") ?: ""
        } catch (e: Exception) {
            ""
        }
        val detail = if (msg.isNotEmpty()) " — ${msg.take(100)}" else ""
        return when (code) {
            400, 401, 403 -> "Invalid API key$detail"
            429 -> "Quota exceeded — try again later"
            else -> "Gemini error ($code)$detail"
        }
    }

    private fun post(prompt: String, apiKey: String): GeminiResult {
        // v2.7.55 (SVW নীতি) — temperature 0.3: Smart Voice Writer
        // Live সেশনে 0.3 ব্যবহার করে — কম তাপমাত্রায় মডেলের
        // আউটপুট নির্ধারিত থাকে, মনগড়া/শব্দ-বদল কমে। আগে
        // generationConfig ছিল না (API ডিফল্ট ~1.0)। সব Gemini
        // কল (ভয়েস refine, Tone, Grammar, Rewrite, Translate,
        // Ask AI) একই post() দিয়ে যায়, তাই সবাই 0.3 পাবে।
        // v2.7.55-TEMP-03
        val body = JSONObject()
            .put("contents", org.json.JSONArray().put(
                JSONObject().put("parts", org.json.JSONArray().put(
                    JSONObject().put("text", prompt)
                ))
            ))
            .put("generationConfig", JSONObject().put("temperature", 0.3))
            .toString()
        return postBody(body, apiKey, 20000, 30000)
    }

    /** generateContent POST-এর শেয়ার করা HTTP অংশ: পাঠানো,
     *  কোড দেখা, ভুল হলে plain-language reason, ঠিক হলে
     *  candidates[0] থেকে লেখা। */
    // SVW-POSTBODY-URL — URL প্যারামিটার (hedged মডেল
    // তালিকার জন্য) + চলমান সংযোগের হিসাব (জেতা কল এলে
    // বাকিগুলো disconnect করে cancel, SVW je1.java a())।
    private fun postBody(
        body: String, apiKey: String, connectTimeoutMs: Int, readTimeoutMs: Int,
        urlString: String = URL_STRING,
        connections: MutableSet<HttpURLConnection>? = null
    ): GeminiResult {
        val url = URL(urlString)
        val conn = url.openConnection() as HttpURLConnection
        connections?.add(conn)
        try {
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.doOutput = true
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: return GeminiResult.Fail("Gemini error ($code): empty response")
            if (code !in 200..299) return GeminiResult.Fail(httpError(code, response))

            val root = JSONObject(response)
            val text = root
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
            val clean = text?.trim()?.takeIf { it.isNotEmpty() }
            return if (clean != null) GeminiResult.Ok(clean)
            else GeminiResult.Fail("Gemini error: empty reply")
        } finally {
            connections?.remove(conn)
            conn.disconnect()
        }
    }
}
