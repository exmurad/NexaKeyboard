package com.murad.nexakeyboard

/**
 * v2.10.19 (4) — ভয়েস টাইপিংয়ে প্রতিটা শব্দের অক্ষর (script)
 * ঠিক করা: ইংরেজি শব্দ সবসময় ল্যাটিনে, বাংলা শব্দ সবসময়
 * বাংলায়, বাংলিশ কখনো নয়।
 *
 * কেন কোডে লাগল: নিয়মটা এতদিন শুধু Gemini-র prompt-এ লেখা
 * ছিল (Original/Refine প্রম্পট, postAudio নির্দেশনা,
 * GeminiLiveVoice-র INSTRUCTION_GENERIC) — মডেল মাঝে মাঝে
 * মানে, মাঝে মাঝে মানে না। একই শব্দের অক্ষর প্রতিবার বদলায়:
 * "APK" ল্যাটিনে আসে, "এপিক" বাংলায় আসে ("continue" কখনো
 * ল্যাটিনে, কখনো "কন্টিনিউ")। তাই চূড়ান্ত লেখা কমিট করার
 * ঠিক আগে এই deterministic যাচাই চলে — তালিকা মিলিয়ে,
 * মডেলের মর্জির উপর ছেড়ে নয়।
 *
 * নিয়ম:
 * - শুধু পুরো টোকেন মেলানো হয় (শব্দের অংশ নয়)।
 * - মিশ্র টোকেন ("GitHub-এ") আর অচেনা শব্দ (নাম, নতুন শব্দ)
 *   যেমন আছে তেমন থাকে — কখনো নষ্ট করা হয় না।
 * - পরিচিত acronym (APK, OTP, SMS, ...) সবসময় ল্যাটিনেই
 *   থাকে — কখনো বাংলায় বদলায় না।
 * - এক অক্ষরের টোকেন (I, a) কখনো বদলায় না।
 * - হাতে-লেখা তালিকা সবচেয়ে আগে (override); তারপর
 *   শব্দতালিকা থেকে transliteration-এ বানানো অটো-তালিকা।
 * - অটো-তালিকায় আসল বাংলা শব্দ (৫৯৯ তালিকায় আছে) বা
 *   আসল ইংরেজি শব্দ (৩,৩২৯ তালিকায় আছে) কখনো ঢোকে না —
 *   তাই ঠিক লেখা শব্দ ভুলে বদলে যায় না।
 *
 * সীমা (সৎভাবে): তালিকার বাইরের শব্দের অক্ষর ঠিক করা যায়
 * না — সেগুলো মডেলের দেওয়াটাই থাকে। তাই "ভুলেও কখনো
 * বাংলিশ আসবে না" — এই শতভাগ গ্যারান্টি কোনো শব্দের জন্য
 * দেওয়া যায় না; তবে রোজকার পরিচিত শব্দের জন্য নিয়মটা
 * স্ট্রিক্ট (deterministic)।
 *
 * Pure Kotlin — Android-এর কিছু ছোঁয় না; kotlinc-এ
 * সরাসরি টেস্ট করা যায়। ভয়েসের আর কিছু (punctuation,
 * hallucination guard, গতি) এটা ছোঁয় না।
 */
object VoiceScriptFix {

    // ---------- হাতে-লেখা: বাংলা লেখা ইংরেজি শব্দ → ল্যাটিন ----------
    // মুরাদের রোজকার loanword (টেক + দৈনন্দিন)।
    // "কি" → "key" তোলা হয়েছে (১০ ডিসেম্বর ২০২৬ — বিল্ডের
    // পর ধরা পড়ে): "কি" বাংলা প্রশ্ন-শব্দ হিসেবে অনেক আসে
    // ("তুমি কি করো" → "তুমি key করো" হয়ে যেত); "API key"-এর
    // জন্য আলাদা করে "এপিআই কি" মেলানো লাগবে, একক "কি" নয়।
    private val handBanglaToLatin: Map<String, String> = mapOf(
        "কন্টিনিউ" to "continue",
        "ভয়েস" to "voice",
        "টাইপিং" to "typing",
        "ফিক্স" to "fix",
        "স্মার্ট" to "smart",
        "ইংলিশ" to "English",
        "ফোন" to "phone",
        "মোড" to "mode",
        "এপিক" to "epic",
        "কিবোর্ড" to "keyboard",
        "লেআউট" to "layout",
        "সেটিং" to "setting",
        "সেটিংস" to "settings",
        "সাজেশন" to "suggestion",
        "সাজেশান" to "suggestion",
        "ডিকশনারি" to "dictionary",
        "ক্লিপবোর্ড" to "clipboard",
        "গ্লাইড" to "glide",
        "ইমোজি" to "emoji",
        "অ্যাপ" to "app",
        "আপডেট" to "update",
        "ডাউনলোড" to "download",
        "আপলোড" to "upload",
        "লগইন" to "login",
        "পাসওয়ার্ড" to "password",
        "অ্যাকাউন্ট" to "account",
        "গুগল" to "Google",
        "জিমেইল" to "Gmail",
        "হোয়াটসঅ্যাপ" to "WhatsApp",
        "হোয়াটসআপ" to "WhatsApp",
        "ওয়াটসঅ্যাপ" to "WhatsApp",
        "ফেসবুক" to "Facebook",
        "মেসেঞ্জার" to "Messenger",
        "ইনস্টাগ্রাম" to "Instagram",
        "ইউটিউব" to "YouTube",
        "টিকটক" to "TikTok",
        "টুইটার" to "Twitter",
        "ক্রোম" to "Chrome",
        "ভিডিও" to "video",
        "অডিও" to "audio",
        "মাইক" to "mic",
        "মাইক্রোফোন" to "microphone",
        "স্পেস" to "space",
        "স্পেসবার" to "spacebar",
        "শিফট" to "shift",
        "ব্যাকস্পেস" to "backspace",
        "এন্টার" to "enter",
        "ডিলিট" to "delete",
        "সেভ" to "save",
        "ক্যানসেল" to "cancel",
        "টেস্ট" to "test",
        "বাগ" to "bug",
        "ভার্সন" to "version",
        "আপগ্রেড" to "upgrade",
        "ট্রায়াল" to "trial",
        "প্যাকেজ" to "package",
        "পেমেন্ট" to "payment",
        "বিকাশ" to "bKash",
        "নগদ" to "Nagad",
        "সার্ভার" to "server",
        "কোড" to "code",
        "গিটহাব" to "GitHub",
        "জিবোর্ড" to "Gboard",
        "স্ক্রিনশট" to "screenshot",
        "নোটিফিকেশন" to "notification",
        "ভাইব্রেশন" to "vibration",
        "সাউন্ড" to "sound",
        "থিম" to "theme",
        "ডার্ক" to "dark",
        "লাইট" to "light",
        "অনলাইন" to "online",
        "অফলাইন" to "offline",
        "ইন্টারনেট" to "internet",
        "ওয়াইফাই" to "WiFi",
        "ব্লুটুথ" to "Bluetooth",
        "চার্জার" to "charger",
        "ব্যাটারি" to "battery",
        "স্ক্রিন" to "screen",
        "ক্যামেরা" to "camera",
        "গ্যালারি" to "gallery",
        "মেসেজ" to "message",
        "কল" to "call",
        "কন্টাক্ট" to "contact",
        "নাম্বার" to "number",
        "ইমেইল" to "email",
        "ওয়েবসাইট" to "website",
        "লিংক" to "link",
        "ফাইল" to "file",
        "ফোল্ডার" to "folder",
        "পাসপোর্ট" to "passport",
        "ক্রিকেট" to "cricket",
        "ম্যাচ" to "match",
        "স্কোর" to "score",
        "গেম" to "game",
        "মুভি" to "movie",
        "ওয়ার্ড" to "word",
        "লাইন" to "line",
        "পেজ" to "page",
        "ট্যাব" to "tab",
        "বাটন" to "button",
        "আইকন" to "icon",
        "মেনু" to "menu",
        "টুলবার" to "toolbar",
        "স্ট্রিপ" to "strip",
        "হোম" to "home",
        "হেল্প" to "help",
        "প্রোফাইল" to "profile",
        "ইউজার" to "user",
        "ডিভাইস" to "device",
        "সিস্টেম" to "system",
        "টাইপ" to "type",
        "রাইট" to "write",
        "রিড" to "read",
        "ওপেন" to "open",
        "ক্লোজ" to "close",
        "স্টার্ট" to "start",
        "স্টপ" to "stop",
        "প্লে" to "play",
        "পজ" to "pause",
        "নেক্সট" to "next",
        "ব্যাক" to "back",
        "ফ্রি" to "free",
        "প্রিমিয়াম" to "premium",
        "লাইফটাইম" to "lifetime",
        "মান্থলি" to "monthly",
        "ইয়ারলি" to "yearly",
        "ইনসাইডার" to "insider",
        "ব্যাংক" to "bank",
        "কার্ড" to "card",
        "এটিএম" to "ATM",
        "ওটিপি" to "OTP",
        "এসএমএস" to "SMS",
        "ইউআরএল" to "URL",
        "পিডিএফ" to "PDF",
        "স্যামসাং" to "Samsung",
        "শাওমি" to "Xiaomi",
        "অপো" to "Oppo",
        "ভিভো" to "Vivo",
        "অ্যান্ড্রয়েড" to "Android",
        "আইফোন" to "iPhone",
        "ল্যাপটপ" to "laptop",
        "কম্পিউটার" to "computer",
        "মাউস" to "mouse",
        "প্রিন্টার" to "printer",
        "সিম" to "SIM",
        "ডাটা" to "data",
        "সিগন্যাল" to "signal",
        "নেটওয়ার্ক" to "network",
        "ব্রাউজার" to "browser",
        "সার্চ" to "search",
        "হিস্টরি" to "history",
        "ক্যাশ" to "cache",
        "মেমোরি" to "memory",
        "স্টোরেজ" to "storage",
        "চার্জ" to "charge",
        "নেট" to "net",
        "ওয়েব" to "web",
        "বাস" to "bus",
        "কার" to "car",
        "টপ" to "top",
        "প্রো" to "pro",
        "জিম" to "gym",
        "কাপ" to "cup",
        "প্লেট" to "plate",
        "গ্লাস" to "glass",
        "বোতল" to "bottle",
        "টেবিল" to "table",
        "চেয়ার" to "chair",
        "জুস" to "juice",
        "কফি" to "coffee",
        "লাইভ" to "live",
        "রেকর্ডিং" to "recording",
        "রেকর্ড" to "record",
        "প্ল্যান" to "plan",
        "অফার" to "offer",
        "ডিসকাউন্ট" to "discount",
        "অর্ডার" to "order",
        "ডেলিভারি" to "delivery",
        "সাবস্ক্রিপশন" to "subscription",
        "নোট" to "note",
        "রিমাইন্ডার" to "reminder",
        "অ্যালার্ম" to "alarm",
        "ক্যালেন্ডার" to "calendar",
        "ক্লক" to "clock",
        "টাইম" to "time",
        "ডেট" to "date",
        "চ্যাট" to "chat",
        "গ্রুপ" to "group",
        "স্ট্যাটাস" to "status",
        "সিকিউরিটি" to "security",
        "প্রাইভেসি" to "privacy",
        "পলিসি" to "policy",
        "সাপোর্ট" to "support",
        "হেল্পলাইন" to "helpline",
        "ব্যাড" to "bad",
        "হ্যালো" to "hello",
        "হাই" to "hi",
        "বাই" to "bye",
        "ওকে" to "ok",
        "ইয়েস" to "yes",
        "নো" to "no",
        "বেবি" to "baby",
        "বয়" to "boy",
        "গার্ল" to "girl",
        "গুড" to "good",
        "নাইস" to "nice",
        "গ্রেট" to "great",
        "থ্যাংকস" to "thanks",
        "ওয়েলকাম" to "welcome",
        "সরি" to "sorry",
        "প্লিজ" to "please",
        // v2.10.20 — tion/x/ch-sh শব্দ: আসল বাংলা বানান
        // transliterator-এর ধারণার সাথে মেলে না (probe-এ যাচাই করা)।
        "সিচুয়েশন" to "situation",
        "টেক্সট" to "text",
        "কোয়েশ্চেন" to "question",
        "অ্যাক্শন" to "action",
        "ফাংশন" to "function",
        "স্টেশন" to "station",
        "এডুকেশন" to "education",
        "ইনফরমেশন" to "information",
        "কমিউনিকেশন" to "communication",
        "কন্ডিশন" to "condition",
        "পজিশন" to "position",
        "সলিউশন" to "solution",
        "অ্যাটেনশন" to "attention",
        "অপশন" to "option",
        "মেনশন" to "mention",
        "সেকশন" to "section",
        "ফিকশন" to "fiction",
        "রিলেশন" to "relation",
        "ডিরেকশন" to "direction",
        "কালেকশন" to "collection",
        "সিলেকশন" to "selection",
        "রেজিস্ট্রেশন" to "registration",
        "অ্যাপ্লিকেশন" to "application",
        "ভেরিফিকেশন" to "verification",
        "কানেকশন" to "connection",
        "প্রোডাকশন" to "production",
        "বক্স" to "box",
        "ট্যাক্স" to "tax",
        "চয়েস" to "choice",
        "অফিস" to "office",
        "সার্ভিস" to "service",
        "শেয়ার" to "share",
        "লাইফ" to "life",
        "ফটো" to "photo",
        "চেন্জ" to "change",
    )

    // ---------- হাতে-লেখা: ল্যাটিন লেখা বাংলা শব্দ → বাংলা ----------
    // বাংলিশে লেখা রোজকার বাংলা শব্দ। আসল ইংরেজি শব্দের সাথে
    // মিললে fix() নিজেই বাদ দেয় (যেমন "ma" → "মা" নয় — ma
    // ইংরেজি শব্দ)।
    private val handLatinToBangla: Map<String, String> = mapOf(
        "ami" to "আমি",
        "tumi" to "তুমি",
        "tomar" to "তোমার",
        "amar" to "আমার",
        "koro" to "করো",
        "korbo" to "করবো",
        "kore" to "করে",
        "korechi" to "করেছি",
        "korchi" to "করছি",
        "kemon" to "কেমন",
        "achen" to "আছেন",
        "acho" to "আছো",
        "achi" to "আছি",
        "ache" to "আছে",
        "valo" to "ভালো",
        "dhonnobad" to "ধন্যবাদ",
        "aschi" to "আসছি",
        "jabo" to "যাবো",
        "hobe" to "হবে",
        "eta" to "এটা",
        "ota" to "ওটা",
        "kothay" to "কোথায়",
        "kokhon" to "কখন",
        "kivabe" to "কীভাবে",
        "bari" to "বাড়ি",
        "dokan" to "দোকান",
        "khabar" to "খাবার",
        "pani" to "পানি",
        "bhai" to "ভাই",
        "ki" to "কি",
        "bolo" to "বলো",
        "bolchi" to "বলছি",
        "dao" to "দাও",
        "na" to "না",
        "ha" to "হ্যাঁ",
        "thik" to "ঠিক",
        "onek" to "অনেক",
        "ektu" to "একটু",
        "notun" to "নতুন",
        "sokal" to "সকাল",
        "raat" to "রাত",
        "dupur" to "দুপুর",
        "taka" to "টাকা",
        "kaaj" to "কাজ",
        "khobor" to "খবর"
    )

    // ---------- শব্দতালিকা (অটো-তালিকার গার্ড) ----------
    private val englishLowerSet: Set<String> by lazy {
        SuggestionEngine.allEnglishWords().map { it.lowercase() }.toSet()
    }
    private val banglaSet: Set<String> by lazy {
        SuggestionEngine.allBanglaWords().map { normalizeRra(it) }.toSet()
    }

    /** ড়/ঢ়/য়-র দুই বানান (ড+় / ড়) এক করে নাও —
     *  কোডবেসে decomposed লেখা থাকলেও মিলবে; recognizer
     *  precomposed দিলেও মিলবে। */
    private fun normalizeRra(s: String): String =
        s.replace("\u09A1\u09BC", "\u09DC")
            .replace("\u09A2\u09BC", "\u09DD")
            .replace("\u09AF\u09BC", "\u09DF")

    // ---------- অটো-তালিকা (transliteration থেকে, lazy) ----------
    // ইংরেজি শব্দ (৪+ অক্ষর) → বাংলা লেখা → উল্টো ম্যাপ।
    // আসল বাংলা শব্দ বা দ্ব্যর্থক (দুই ইংরেজি শব্দ একই
    // বাংলা লেখা) হলে বাদ — ভুল বদল নয়।
    private val autoBanglaToLatin: Map<String, String> by lazy {
        val map = HashMap<String, String>()
        for (w in SuggestionEngine.allEnglishWords()) {
            val lower = w.lowercase()
            if (lower.length < 4) continue
            val bangla = transliterateLatinToBangla(lower)
            if (bangla.length < 3) continue
            if (bangla in banglaSet) continue
            if (bangla in handBanglaToLatin) continue
            val prev = map.putIfAbsent(bangla, lower)
            if (prev != null && prev != lower) map.remove(bangla)
        }
        map
    }

    // বাংলা শব্দ → ল্যাটিন লেখা → উল্টো ম্যাপ। ল্যাটিন রূপটা
    // আসল ইংরেজি শব্দ হলে বাদ (যেমন "আম" → "am" নয়)।
    private val autoLatinToBangla: Map<String, String> by lazy {
        val map = HashMap<String, String>()
        for (w in SuggestionEngine.allBanglaWords()) {
            val latin = transliterateBanglaToLatin(w)
            if (latin.length < 2) continue
            if (latin in englishLowerSet) continue
            if (latin in handLatinToBangla) continue
            val prev = map.putIfAbsent(latin, normalizeRra(w))
            if (prev != null && prev != normalizeRra(w)) map.remove(latin)
        }
        map
    }

    // ---------- normalizeRra-করা চাবি (১০ ডিসেম্বর ২০২৬ — বিল্ডের
    // পর ধরা পড়ে) ----------
    // fixToken core-কে normalizeRra করে খোঁজে, কিন্তু হাতে-লেখা
    // ম্যাপের চাবিতে decomposed য়/ড়/ঢ় (য+়) লেখা থাকায়
    // "ভয়েস" মিলত না (টেস্টে ধরা পড়ে: টাইপিং/কন্টিনিউ মিলত,
    // ভয়েস মিলত না)। auto ম্যাপের চাবিও একই ঝুঁকিতে — তাই
    // দুই ম্যাপেরই normalizeRra-করা রূপ দিয়ে খোঁজা হয়।
    private val handBanglaToLatinNorm: Map<String, String> by lazy {
        handBanglaToLatin.entries.associate { (k, v) -> normalizeRra(k) to v }
    }
    private val autoBanglaToLatinNorm: Map<String, String> by lazy {
        autoBanglaToLatin.entries.associate { (k, v) -> normalizeRra(k) to v }
    }

    // ---------- মূল ফাংশন ----------

    /** পুরো লেখার প্রতিটা টোকেনের অক্ষর ঠিক করো। যতিচিহ্ন,
     *  স্পেস, মিশ্র টোকেন, অচেনা শব্দ — সব হুবহু থাকে। */
    fun fix(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (isWordChar(ch)) {
                var j = i
                while (j < text.length && isWordChar(text[j])) j++
                sb.append(fixToken(text.substring(i, j)))
                i = j
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    /** একটা টোকেনের অক্ষর ঠিক করো। টোকেনে যতিচিহ্ন জড়ানো
     *  থাকলে (যেমন "কন্টিনিউ।") শুধু মূল অংশটা মেলাও। */
    fun fixToken(token: String): String {
        var start = 0
        var end = token.length
        while (start < end && !isWordChar(token[start])) start++
        while (end > start && !isWordChar(token[end - 1])) end--
        if (start >= end) return token
        val pre = token.substring(0, start)
        val core = normalizeRra(token.substring(start, end))
        val post = token.substring(end)
        if (core.any { !isWordChar(it) }) return token
        val isBangla = core.all { it.code in 0x0980..0x09FF }
        val isLatin = core.all { (it in 'a'..'z') || (it in 'A'..'Z') }
        if (isBangla) {
            val mapped = handBanglaToLatinNorm[core]
                ?: if (core in banglaSet) null else autoBanglaToLatinNorm[core]
            return if (mapped != null) pre + mapped + post else token
        }
        if (isLatin) {
            if (core.length == 1) return token
            // Acronym (APK, OTP, SMS, ...) — সবসময় ল্যাটিনেই
            // থাকে, কখনো বাংলায় বদলায় না।
            if (core.length >= 2 && core.all { it.isUpperCase() }) return token
            val lower = core.lowercase()
            if (lower in englishLowerSet) return token
            val mapped = handLatinToBangla[lower] ?: autoLatinToBangla[lower]
            return if (mapped != null) pre + normalizeRra(mapped) + post else token
        }
        return token
    }

    /** শব্দের অংশ কি না: অক্ষর, বা বাংলা ব্লকের যেকোনো
     *  চিহ্ন (কার-চিহ্ন/হসন্ত/চন্দ্রবিন্দু — isLetter()
     *  এগুলোকে অক্ষর ধরে না, তাই আলাদা করে ধরতে হয়)। */
    private fun isWordChar(ch: Char): Boolean {
        if (ch.isLetter()) return true
        return ch.code in 0x0980..0x09FF
    }

    // ---------- transliteration ----------

    private val banglaConsonants: Map<Char, String> = mapOf(
        'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
        'চ' to "c", 'ছ' to "ch", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
        'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
        'প' to "p", 'ফ' to "ph", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
        'য' to "y", 'র' to "r", 'ল' to "l", 'শ' to "sh", 'ষ' to "sh",
        'স' to "s", 'হ' to "h", 'ড়' to "r", 'ঢ়' to "rh", 'য়' to "y"
    )
    private val banglaVowelSigns: Map<Char, String> = mapOf(
        'া' to "a", 'ি' to "i", 'ী' to "i", 'ু' to "u", 'ূ' to "u",
        'ৃ' to "ri", 'ে' to "e", 'ৈ' to "oi", 'ো' to "o", 'ৌ' to "ou"
    )

    /** বাংলা শব্দ → ল্যাটিন লেখা (যেমন "কেমন" → "kemon",
     *  "আমি" → "ami")। ব্যঞ্জনের অন্তর্নিহিত স্বর মাঝে "o",
     *  শেষে কিছু নয় — মান্য transliteration-এর ধাঁচে। */
    fun transliterateBanglaToLatin(word: String): String {
        val src = normalizeRra(word)
        val sb = StringBuilder()
        var i = 0
        while (i < src.length) {
            val ch = src[i]
            val next = src.getOrNull(i + 1)
            when (ch) {
                'অ' -> sb.append("o")
                'আ' -> sb.append("a")
                'ই', 'ঈ' -> sb.append("i")
                'উ', 'ঊ' -> sb.append("u")
                'এ' -> sb.append("e")
                'ঐ' -> sb.append("oi")
                'ও' -> sb.append("o")
                'ঔ' -> sb.append("ou")
                'ং' -> sb.append("ng")
                'ঃ' -> sb.append("h")
                'ঁ' -> sb.append("n")
                'ৎ' -> sb.append("t")
                '্' -> { /* হসন্ত একা: কিছু নয় */ }
                in banglaConsonants -> {
                    val base = banglaConsonants[ch]!!
                    when {
                        next == '্' -> {
                            sb.append(base)
                            i++
                        }
                        next != null && next in banglaVowelSigns -> {
                            sb.append(base)
                            sb.append(banglaVowelSigns[next]!!)
                            i++
                        }
                        i == src.length - 1 -> sb.append(base)
                        else -> sb.append(base).append("o")
                    }
                }
                in banglaVowelSigns -> sb.append(banglaVowelSigns[ch]!!)
                else -> sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    /** ইংরেজি বানান → বাংলা লেখা (যেমন "phone" → "ফোন",
     *  "smart" → "স্মার্ট", "epic" → "এপিক")। best-effort:
     *  সাধারণ উচ্চারণের ধাঁচে; হাতে-লেখা তালিকা যেগুলো
     *  ঠিক করে দেয় সেগুলোই ভরসার জায়গা। */
    fun transliterateLatinToBangla(word: String): String {
        val w = word.lowercase()
        if (w.isEmpty()) return w
        val out = StringBuilder()
        var pending = false
        var i = 0
        fun consonant(unit: String) {
            if (pending) out.append('্')
            out.append(unit)
            pending = true
        }
        fun vowel(sign: String, standalone: String) {
            if (pending) {
                out.append(sign)
                pending = false
            } else {
                out.append(standalone)
            }
        }
        while (i < w.length) {
            // ডাবল ব্যঞ্জন একবারই (hello → হেলো, bottle → বোতল)।
            if (i > 0 && w[i] == w[i - 1] && w[i] !in "aeiou") {
                i++
                continue
            }
            val rest = w.substring(i)
            when {
                rest.startsWith("tion") || rest.startsWith("sion") -> {
                    if (pending) out.append('্')
                    out.append("শন")
                    pending = true
                    i += 4
                }
                rest.startsWith("ture") -> {
                    if (pending) out.append('্')
                    out.append("চার")
                    pending = true
                    i += 4
                }
                rest.startsWith("ough") -> {
                    vowel("াউ", "আউ")
                    i += 4
                }
                rest.startsWith("eigh") -> {
                    vowel("েই", "এই")
                    i += 4
                }
                rest.startsWith("ght") -> {
                    consonant("ট")
                    i += 3
                }
                rest.startsWith("ph") -> {
                    consonant("ফ")
                    i += 2
                }
                rest.startsWith("sh") -> {
                    consonant("শ")
                    i += 2
                }
                rest.startsWith("ch") -> {
                    consonant("চ")
                    i += 2
                }
                rest.startsWith("th") -> {
                    consonant("থ")
                    i += 2
                }
                rest.startsWith("wh") -> {
                    consonant("হ")
                    i += 2
                }
                rest.startsWith("ng") -> {
                    out.append('ং')
                    pending = false
                    i += 2
                }
                rest.startsWith("ck") -> {
                    consonant("ক")
                    i += 2
                }
                rest.startsWith("qu") -> {
                    if (pending) out.append('্')
                    out.append("কু")
                    pending = false
                    i += 2
                }
                rest.startsWith("oo") -> {
                    vowel("ূ", "ঊ")
                    i += 2
                }
                rest.startsWith("ee") -> {
                    vowel("ী", "ঈ")
                    i += 2
                }
                rest.startsWith("ea") -> {
                    vowel("ী", "ঈ")
                    i += 2
                }
                rest.startsWith("ai") -> {
                    vowel("াই", "আই")
                    i += 2
                }
                rest.startsWith("ay") -> {
                    vowel("ে", "এ")
                    i += 2
                }
                rest.startsWith("au") -> {
                    vowel("াউ", "আউ")
                    i += 2
                }
                rest.startsWith("ou") -> {
                    vowel("াউ", "আউ")
                    i += 2
                }
                rest.startsWith("ow") -> {
                    vowel("াউ", "আউ")
                    i += 2
                }
                rest.startsWith("ar") -> {
                    vowel("ার", "আর")
                    i += 2
                }
                rest.startsWith("er") -> {
                    vowel("ের", "এর")
                    i += 2
                }
                rest.startsWith("or") -> {
                    vowel("োর", "অর")
                    i += 2
                }
                rest.startsWith("ir") -> {
                    vowel("ির", "ইর")
                    i += 2
                }
                rest.startsWith("ur") -> {
                    vowel("ার", "আর")
                    i += 2
                }
                rest.startsWith("ue") -> {
                    vowel("িউ", "ইউ")
                    i += 2
                }
                rest.startsWith("ey") -> {
                    vowel("ে", "এ")
                    i += 2
                }
                rest.startsWith("ie") -> {
                    vowel("াই", "আই")
                    i += 2
                }
                else -> {
                    val c = w[i]
                    when (c) {
                        'a' -> {
                            if (i == 0) {
                                out.append("অ্যা")
                                pending = false
                            } else vowel("া", "আ")
                        }
                        'e' -> {
                            if (i == w.length - 1 && w.length > 2 && w[i - 1] !in "aeiou") {
                                // শেষের silent e বাদ (voice, phone)।
                            } else vowel("ে", "এ")
                        }
                        'i' -> vowel("ি", "ই")
                        'o' -> vowel("ো", "ও")
                        'u' -> vowel("ু", "উ")
                        'y' -> {
                            if (i == 0) {
                                out.append("ই")
                                pending = false
                            } else if (pending) {
                                out.append("াই")
                                pending = false
                            } else {
                                out.append("য়")
                                pending = true
                            }
                        }
                        'c' -> {
                            val next = w.getOrNull(i + 1)
                            consonant(if (next == 'e' || next == 'i' || next == 'y') "স" else "ক")
                        }
                        'b' -> consonant("ব")
                        'd' -> consonant("দ")
                        'f' -> consonant("ফ")
                        'g' -> consonant("গ")
                        'h' -> consonant("হ")
                        'j' -> consonant("জ")
                        'k' -> consonant("ক")
                        'l' -> consonant("ল")
                        'm' -> consonant("ম")
                        'n' -> consonant("ন")
                        'p' -> consonant("প")
                        'q' -> consonant("ক")
                        'r' -> consonant("র")
                        's' -> consonant("স")
                        't' -> consonant("ট")
                        'v' -> consonant("ভ")
                        'w' -> {
                            if (pending) out.append('্')
                            out.append("ওয়")
                            pending = true
                        }
                        'x' -> {
                            if (pending) out.append('্')
                            out.append("ক্স")
                            pending = true
                        }
                        'z' -> consonant("জ")
                        else -> out.append(c)
                    }
                    i++
                }
            }
        }
        return out.toString()
    }
}
