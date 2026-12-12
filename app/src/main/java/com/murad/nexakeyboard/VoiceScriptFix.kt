package com.murad.nexakeyboard

/**
 * v2.10.21 — ভয়েস টাইপিংয়ে বাক্য-স্তরের অক্ষর-নিয়ম
 * (মুরাদের সিদ্ধান্ত, ১০ ডিসেম্বর ২০২৬, ২৩:০১)।
 *
 * নিয়ম: বাংলায় কথা বললে (মাঝে ১-২টা ইংরেজি শব্দ
 * থাকলেও) পুরো লেখা বাংলা অক্ষরে; ইংরেজিতে কথা বললে
 * (পুরো লাইন) পুরো লেখা ইংরেজি অক্ষরে; মেশানো লেখা
 * (বাংলিশ) থাকবে না। আগের প্রতি-শব্দের নিয়ম (v2.10.19/
 * v2.10.20 — বাংলা শব্দ বাংলায়, ইংরেজি শব্দ ল্যাটিনে)
 * বাতিল — মুরাদ বলেছেন আগের কমান্ড মুছে নতুন করে করতে।
 *
 * কেন বাক্য-স্তরে: প্রতি-শব্দের নিয়মে এক বাক্যে দুই অক্ষর
 * মিশে যেত ("আমি voice typing করি") — সেটাই বাংলিশ।
 * বাক্যের ভাষা একবার ঠিক হলে পুরো বাক্য এক অক্ষরে আসে।
 *
 * শনাক্তকরণ (শুধু অক্ষর গুনে নয়): প্রতিটা শব্দকে শ্রেণি
 * করা হয় — বাংলা অক্ষর = বাংলা; ল্যাটিনে লেখা বাংলা শব্দ
 * (৫৯৯-শব্দের বাংলা তালিকার ল্যাটিন রূপ, যেমন ami/kemon/
 * acho) = বাংলা; ইংরেজি তালিকার (৩,৩২৯) শব্দ = ইংরেজি;
 * অচেনা ল্যাটিন শব্দ/এক্রোনিম/সংখ্যা = নিরপেক্ষ। বাংলা-
 * শ্রেণি বেশি হলে বাংলা বাক্য, ইংরেজি বেশি হলে ইংরেজি
 * বাক্য; সমান/শূন্য হলে বাংলা অক্ষর থাকলে বাংলা, নইলে
 * ইংরেজি। বাক্য ভাগ হয় । . ! ? আর নতুন লাইনে — এক
 * অনুচ্ছেদে বাংলা আর ইংরেজি বাক্য পাশাপাশি থাকলেও প্রতিটা
 * নিজের ভাষায় থাকে।
 *
 * রূপান্তর: বাংলা বাক্যে সব ল্যাটিন টোকেন বাংলায় (উল্টানো
 * হাতে-লেখা তালিকা → অটো তালিকা → transliterator; এক্রোনিম
 * অক্ষরে অক্ষরে, APK → এপিকে); ইংরেজি বাক্যে সব বাংলা
 * টোকেন ল্যাটিনে (হাতে-লেখা তালিকা → transliterator)।
 * কখনো বদলায় না: ইমেইল, URL/ডোমেইন/ফাইলনাম, ফোন নম্বর,
 * সংখ্যা/সংখ্যাযুক্ত টোকেন, এক-অক্ষরের টোকেন। মেশানো টোকেন
 * ("GitHub-এ") হাইফেনে ভাগ হয়ে stem-টা রূপান্তর হয়
 * (গিটহাব-এ); হাইফেন ছাড়া মেশানো টোকেন অপরিবর্তিত থাকে।
 *
 * সীমা (সৎভাবে): অচেনা শব্দ transliterator-এর ধাঁচে
 * বদলায় — বানান মাঝে মাঝে এদিক-ওদিক হতে পারে; তবে
 * অক্ষর আর মেশে না। তালিকার বাইরের সংক্ষিপ্ত রূপ/নাম
 * transliteration-এই ভরসা।
 *
 * v2.10.22 (5+6) — দেবনাগরী + আরবি গার্ড (মুরাদের
 * সিদ্ধান্ত, ১০ ডিসেম্বর ২০২৬, ২৩:২০/২৩:২৪): মাইকে কথা
 * বললে শুধু বাংলা আর ইংরেজি আসবে — দেবনাগরী বা আরবি
 * অক্ষর কখনোই নয়। fix()-এর আগে একবার দেবনাগরী/আরবি
 * টোকেন বাংলা অক্ষরে রূপান্তর হয় (আরবি পরিচিত বাক্যাংশ
 * হাতে-লেখা ম্যাপে, বাকিটা অক্ষরে অক্ষরে)। এটা
 * অক্ষর-রূপান্তর, অনুবাদ নয় — হিন্দি/আরবি শব্দ হিন্দি/
 * আরবিই থাকবে, শুধু বাংলা অক্ষরে লেখা হবে (যেমন मुझे →
 * মুঝে, السلام عليكم → আসসালামু আলাইকুম)।
 *
 * Pure Kotlin — Android-এর কিছু ছোঁয় না; kotlinc-এ
 * সরাসরি টেস্ট করা যায়। ভয়েসের আর কিছু (punctuation,
 * hallucination guard, গতি) এটা ছোঁয় না।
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
        "khobor" to "খবর",
        // v2.10.23 (3a) — বাংলিশের লেজ (২৩:৫৭ লগ): রোজকার
        // চলতি রূপ (সেগুলোতে/যাতে/চোখে/দেখতে/গেছে/সব-সহ)
        // ৫৯৯-শব্দের তালিকায় নেই বলে নিরপেক্ষ ধরা হতো, আর
        // ইংরেজি ধার-শব্দ (page/open/animation) জিতে বাক্যটা
        // ইংরেজি হয়ে যেত। এগুলো আসল ইংরেজি শব্দ নয়
        // (age/hat/hate/hole বাদ — ওগুলো ইংরেজি)।
        "aage" to "আগে",
        "aj" to "আজ",
        "ajke" to "আজকে",
        "amader" to "আমাদের",
        "amra" to "আমরা",
        "ar" to "আর",
        "aro" to "আরও",
        "asbe" to "আসবে",
        "asche" to "আসছে",
        "asha" to "আসা",
        "ashol" to "আসল",
        "ashole" to "আসলে",
        "ashte" to "আসতে",
        "baire" to "বাইরে",
        "beshi" to "বেশি",
        "bhalo" to "ভালো",
        "bhitore" to "ভিতরে",
        "bhul" to "ভুল",
        "bikel" to "বিকেল",
        "bikele" to "বিকেলে",
        "bochor" to "বছর",
        "bochore" to "বছরে",
        "bolbe" to "বলবে",
        "bolche" to "বলছে",
        "bolle" to "বললে",
        "bollo" to "বললো",
        "bolte" to "বলতে",
        "boro" to "বড়",
        "boshbo" to "বসবো",
        "boshe" to "বসে",
        "brihospotibar" to "বৃহস্পতিবার",
        "budhbar" to "বুধবার",
        "chai" to "চাই",
        "chaile" to "চাইলে",
        "chao" to "চাও",
        "chay" to "চায়",
        "chokh" to "চোখ",
        "chokhe" to "চোখে",
        "cholbe" to "চলবে",
        "cholche" to "চলছে",
        "chole" to "চলে",
        "cholo" to "চলো",
        "choto" to "ছোট",
        "debe" to "দেবে",
        "dekha" to "দেখা",
        "dekhbe" to "দেখবে",
        "dekhchi" to "দেখছি",
        "dekhe" to "দেখে",
        "dekhlam" to "দেখলাম",
        "dekhle" to "দেখলে",
        "dekhte" to "দেখতে",
        "dey" to "দেয়",
        "dibo" to "দিবো",
        "dichi" to "দিচ্ছি",
        "dik" to "দিক",
        "dike" to "দিকে",
        "din" to "দিন",
        "dine" to "দিনে",
        "dite" to "দিতে",
        "diye" to "দিয়ে",
        "dupure" to "দুপুরে",
        "dure" to "দূরে",
        "eder" to "এদের",
        "egulo" to "এগুলো",
        "egulote" to "এগুলোতে",
        "ekdom" to "একদম",
        "ekhane" to "এখানে",
        "ekhon" to "এখন",
        "ekhono" to "এখনো",
        "er" to "এর",
        "eseche" to "এসেছে",
        "eshche" to "এসেছে",
        "eshe" to "এসে",
        "eto" to "এত",
        "gaye" to "গায়ে",
        "geche" to "গেছে",
        "gelo" to "গেলো",
        "ghum" to "ঘুম",
        "ghumabo" to "ঘুমাবো",
        "ghumache" to "ঘুমাচ্ছে",
        "guli" to "গুলি",
        "gulo" to "গুলো",
        "gulor" to "গুলোর",
        "gulote" to "গুলোতে",
        "haate" to "হাতে",
        "holo" to "হলো",
        "hoy" to "হয়",
        "hoye" to "হয়ে",
        "hoyto" to "হয়তো",
        "hoytoba" to "হয়তোবা",
        "jache" to "যাচ্ছে",
        "jachhi" to "যাচ্ছি",
        "jader" to "যাদের",
        "jake" to "যাকে",
        "jar" to "যার",
        "jara" to "যারা",
        "jate" to "যাতে",
        "jawa" to "যাওয়া",
        "jawar" to "যাওয়ার",
        "jay" to "যায়",
        "je" to "যে",
        "jeno" to "যেন",
        "jeta" to "যেটা",
        "jete" to "যেতে",
        "jodi" to "যদি",
        "jonno" to "জন্য",
        "jonye" to "জন্যে",
        "kache" to "কাছে",
        "kachhe" to "কাছে",
        "kader" to "কাদের",
        "kake" to "কাকে",
        "kal" to "কাল",
        "kalke" to "কালকে",
        "kane" to "কানে",
        "kar" to "কার",
        "ke" to "কে",
        "keno" to "কেন",
        "keu" to "কেউ",
        "khabo" to "খাবো",
        "khache" to "খাচ্ছে",
        "kharap" to "খারাপ",
        "khawa" to "খাওয়া",
        "khete" to "খেতে",
        "khub" to "খুব",
        "kichu" to "কিছু",
        "kichui" to "কিছুই",
        "kisher" to "কিসের",
        "kobe" to "কবে",
        "kokhono" to "কখনো",
        "kom" to "কম",
        "kon" to "কোন",
        "kono" to "কোনো",
        "konodin" to "কোনোদিন",
        "konta" to "কোনটা",
        "kora" to "করা",
        "korar" to "করার",
        "korbe" to "করবে",
        "korlam" to "করলাম",
        "korle" to "করলে",
        "korte" to "করতে",
        "kothin" to "কঠিন",
        "koto" to "কত",
        "kotokkhon" to "কতক্ষণ",
        "kotota" to "কতটা",
        "lagbe" to "লাগবে",
        "lagche" to "লাগছে",
        "lage" to "লাগে",
        "likhbe" to "লিখবে",
        "likhchi" to "লিখছি",
        "likhe" to "লিখে",
        "likhlam" to "লিখলাম",
        "likhte" to "লিখতে",
        "majhe" to "মাঝে",
        "majhkhane" to "মাঝখানে",
        "mash" to "মাস",
        "matha" to "মাথা",
        "mathay" to "মাথায়",
        "matro" to "মাত্র",
        "mone" to "মনে",
        "moner" to "মনের",
        "mongolbar" to "মঙ্গলবার",
        "moto" to "মতো",
        "moton" to "মতন",
        "mukh" to "মুখ",
        "mukhe" to "মুখে",
        "nai" to "নাই",
        "nebe" to "নেবে",
        "nei" to "নেই",
        "niche" to "নিচে",
        "nilam" to "নিলাম",
        "nilo" to "নিলো",
        "nishchoi" to "নিশ্চয়ই",
        "nite" to "নিতে",
        "niye" to "নিয়ে",
        "niyeche" to "নিয়েছে",
        "obosshoi" to "অবশ্যই",
        "oder" to "ওদের",
        "ogulo" to "ওগুলো",
        "ogulote" to "ওগুলোতে",
        "okhane" to "ওখানে",
        "ora" to "ওরা",
        "oto" to "ওতো",
        "pa" to "পা",
        "parbe" to "পারবে",
        "parchi" to "পারছি",
        "pari" to "পারি",
        "parlam" to "পারলাম",
        "pashe" to "পাশে",
        "paye" to "পায়ে",
        "pechone" to "পেছনে",
        "phirbe" to "ফিরবে",
        "phire" to "ফিরে",
        "phirlam" to "ফিরলাম",
        "pichone" to "পিছনে",
        "pore" to "পরে",
        "porshu" to "পরশু",
        "purono" to "পুরনো",
        "raate" to "রাতে",
        "re" to "রে",
        "robibar" to "রবিবার",
        "sathe" to "সাথে",
        "se" to "সে",
        "segulo" to "সেগুলো",
        "segulote" to "সেগুলোতে",
        "shamne" to "সামনে",
        "shathe" to "সাথে",
        "shegulo" to "সেগুলো",
        "shekhane" to "সেখানে",
        "shes" to "শেষ",
        "sheta" to "সেটা",
        "shob" to "সব",
        "shobai" to "সবাই",
        "shobkhane" to "সবখানে",
        "shobkichu" to "সবকিছু",
        "shobshomoy" to "সবসময়",
        "shohoj" to "সহজ",
        "shombar" to "সোমবার",
        "shondha" to "সন্ধ্যা",
        "shondhay" to "সন্ধ্যায়",
        "shonibar" to "শনিবার",
        "shopta" to "সপ্তাহ",
        "shoptahe" to "সপ্তাহে",
        "shotti" to "সত্যি",
        "shudhu" to "শুধু",
        "shukrobar" to "শুক্রবার",
        "shunche" to "শুনছে",
        "shunchi" to "শুনছি",
        "shunlam" to "শুনলাম",
        "shunte" to "শুনতে",
        "shuru" to "শুরু",
        "sob" to "সব",
        "sokale" to "সকালে",
        "sotti" to "সত্যি",
        "sudhu" to "শুধু",
        "sundor" to "সুন্দর",
        "sunte" to "শুনতে",
        "ta" to "তা",
        "tader" to "তাদের",
        "tahole" to "তাহলে",
        "tar" to "তার",
        "tare" to "তারে",
        "tarpor" to "তারপর",
        "tarporo" to "তারপরও",
        "thakbe" to "থাকবে",
        "thake" to "থাকে",
        "thaki" to "থাকি",
        "thako" to "থাকো",
        "thakte" to "থাকতে",
        "theke" to "থেকে",
        "tokhon" to "তখন",
        "tomader" to "তোমাদের",
        "tomra" to "তোমরা",
        "upore" to "উপরে",
        "uthbo" to "উঠবো",
        "uthche" to "উঠছে",
        "vitore" to "ভিতরে"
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

    // ---------- বাক্য-স্তরের অক্ষর-নিয়ম (v2.10.21) ----------
    // মুরাদের সিদ্ধান্ত (১০ ডিসেম্বর ২০২৬, ২৩:০১): আগের
    // প্রতি-শব্দের নিয়ম বাতিল — এখন পুরো বাক্যের ভাষা একটাই
    // হবে। বাংলায় কথা বললে (মাঝে ১-২টা ইংরেজি শব্দ থাকলেও)
    // পুরো লেখা বাংলা অক্ষরে; ইংরেজিতে কথা বললে (পুরো লাইন)
    // পুরো লেখা ইংরেজি অক্ষরে; মেশানো লেখা (বাংলিশ) থাকবে না।
    //
    // শনাক্তকরণ (শুধু অক্ষর গুনে নয় — "ami kemon acho" সব
    // ল্যাটিন হলেও বাংলা): প্রতিটা শব্দকে শ্রেণি করা হয় —
    // বাংলা অক্ষর = বাংলা; ল্যাটিনে লেখা বাংলা শব্দ (৫৯৯-শব্দের
    // বাংলা তালিকার ল্যাটিন রূপ, যেমন ami/kemon/acho) = বাংলা;
    // ইংরেজি তালিকার (৩,৩২৯) শব্দ = ইংরেজি; অচেনা ল্যাটিন
    // শব্দ/এক্রোনিম/সংখ্যা = নিরপেক্ষ (ভাষা ঠিক করে না)।
    // বাংলা-শ্রেণি বেশি হলে বাংলা বাক্য, ইংরেজি বেশি হলে
    // ইংরেজি বাক্য; সমান/শূন্য হলে পাশের বাক্য দেখা হয়
    // (v2.10.23 — পাশে বাংলা থাকলে বাংলা), তারপরও না
    // ঠিক হলে বাংলা অক্ষর থাকলে বাংলা, নইলে ইংরেজি।
    // বাক্য ভাগ হয় । . ! ? আর নতুন লাইনে।
    //
    // রূপান্তর: বাংলা বাক্যে সব ল্যাটিন টোকেন বাংলায়
    // (উল্টানো হাতে-লেখা তালিকা → অটো তালিকা → transliterator;
    // এক্রোনিম অক্ষরে অক্ষরে, যেমন APK → এপিকে); ইংরেজি বাক্যে
    // সব বাংলা টোকেন ল্যাটিনে (হাতে-লেখা তালিকা → transliterator)।
    // কখনো বদলায় না: ইমেইল, URL/ডোমেইন, ফোন নম্বর, সংখ্যা/
    // সংখ্যাযুক্ত টোকেন, এক-অক্ষরের টোকেন। মেশানো টোকেন
    // ("GitHub-এ") হাইফেনে ভাগ হয়ে stem-টা রূপান্তর হয়
    // (গিটহাব-এ), হাইফেন ছাড়া মেশানো টোকেন অপরিবর্তিত থাকে।

    private enum class TokenKind { BANGLA, BANGLA_LATIN, ENGLISH, NEUTRAL }

    /** ডোমেইন/ফাইলনামের শেষাংশ — এগুলো থাকলে খণ্ডটা সুরক্ষিত। */
    private val protectedSuffixes: Set<String> = setOf(
        "com", "net", "org", "edu", "gov", "io", "me", "co", "bd",
        "info", "xyz", "app", "dev", "ai", "tv", "cc", "us", "uk", "in",
        "txt", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "jpg", "jpeg", "png", "gif", "mp3", "mp4", "apk", "zip", "rar"
    )

    /** এক্রোনিম অক্ষরে অক্ষরে (APK → এপিকে, OTP → ওটিপি)। */
    private val acronymLetterBangla: Map<Char, String> = mapOf(
        'A' to "এ", 'B' to "বি", 'C' to "সি", 'D' to "ডি", 'E' to "ই",
        'F' to "এফ", 'G' to "জি", 'H' to "এইচ", 'I' to "আই", 'J' to "জে",
        'K' to "কে", 'L' to "এল", 'M' to "এম", 'N' to "এন", 'O' to "ও",
        'P' to "পি", 'Q' to "কিউ", 'R' to "আর", 'S' to "এস", 'T' to "টি",
        'U' to "ইউ", 'V' to "ভি", 'W' to "ডাবলিউ", 'X' to "এক্স",
        'Y' to "ওয়াই", 'Z' to "জেড"
    )

    /** হাতে-লেখা তালিকা উল্টোদিকে: ল্যাটিন loanword → বাংলা
     *  লেখা। একই ল্যাটিনে দুই বাংলা বানান থাকলে প্রথমটাই
     *  (মান্য বানান) থাকে — যেমন suggestion → সাজেশন। */
    private val handLatinToBanglaLoan: Map<String, String> by lazy {
        val map = HashMap<String, String>()
        for ((bangla, latin) in handBanglaToLatin) {
            map.putIfAbsent(latin.lowercase(), normalizeRra(bangla))
        }
        map
    }

    // ---------- দেবনাগরী + আরবি গার্ড (v2.10.22) ----------
    // মুরাদের নিয়ম (১০ ডিসেম্বর ২০২৬): মাইকে কথা বললে শুধু
    // বাংলা আর ইংরেজি আসবে — দেবনাগরী (U+0900–U+097F) বা
    // আরবি (U+0600–U+06FF) অক্ষর কখনোই নয়। fix()-এর আগে
    // একবার convertForeignScripts() চলে: আরবি পরিচিত
    // বাক্যাংশ হাতে-লেখা ম্যাপে, বাকি সব অক্ষরে অক্ষরে।
    // দাঁড়ি (। U+0964) ম্যাপে নেই বলে হুবহু থাকে — বাক্য
    // ভাগ অটুট থাকে। অক্ষর-রূপান্তর, অনুবাদ নয়।

    /** দেবনাগরী অক্ষর → বাংলা অক্ষর (চাবি \u escape-এ —
     *  দেখতে একরকম অক্ষর গুলিয়ে যাওয়া ঠেকাতে)। */
    private val devanagariToBangla: Map<Char, String> = mapOf(
        '\u0904' to "অ", '\u0905' to "অ", '\u0906' to "আ",
        '\u0907' to "ই", '\u0908' to "ঈ", '\u0909' to "উ",
        '\u090A' to "ঊ", '\u090B' to "ঋ", '\u090C' to "ঌ",
        '\u090D' to "অ্যা", '\u090E' to "এ", '\u090F' to "এ",
        '\u0910' to "ঐ", '\u0911' to "ও", '\u0912' to "অ",
        '\u0913' to "ও", '\u0914' to "ঔ",
        '\u0915' to "ক", '\u0916' to "খ", '\u0917' to "গ",
        '\u0918' to "ঘ", '\u0919' to "ঙ", '\u091A' to "চ",
        '\u091B' to "ছ", '\u091C' to "জ", '\u091D' to "ঝ",
        '\u091E' to "ঞ", '\u091F' to "ট", '\u0920' to "ঠ",
        '\u0921' to "ড", '\u0922' to "ঢ", '\u0923' to "ণ",
        '\u0924' to "ত", '\u0925' to "থ", '\u0926' to "দ",
        '\u0927' to "ধ", '\u0928' to "ন", '\u092A' to "প",
        '\u092B' to "ফ", '\u092C' to "ব", '\u092D' to "ভ",
        '\u092E' to "ম", '\u092F' to "য", '\u0930' to "র",
        '\u0931' to "ল", '\u0932' to "ল", '\u0933' to "ড়", '\u0934' to "ঢ়",
        '\u0935' to "ব", '\u0936' to "শ", '\u0937' to "ষ",
        '\u0938' to "স", '\u0939' to "হ",
        '\u0958' to "ক", '\u0959' to "খ", '\u095A' to "গ",
        '\u095B' to "জ", '\u095C' to "ড়", '\u095D' to "ঢ়",
        '\u095E' to "ফ", '\u095F' to "য়",
        '\u093E' to "া", '\u093F' to "ি", '\u0940' to "ী",
        '\u0941' to "ু", '\u0942' to "ূ", '\u0943' to "ৃ",
        '\u0944' to "ৄ", '\u0945' to "্যা", '\u0946' to "ে",
        '\u0947' to "ে", '\u0948' to "ৈ", '\u0949' to "ো",
        '\u094A' to "ো", '\u094B' to "ো", '\u094C' to "ৌ",
        '\u094E' to "ে", '\u094F' to "ো",
        '\u0901' to "ঁ", '\u0902' to "ং", '\u0903' to "ঃ",
        '\u093C' to "়", '\u094D' to "্",
        '\u0950' to "ওঁ",
        '\u0960' to "ৠ", '\u0961' to "ৡ",
        '\u0962' to "ৢ", '\u0963' to "ৣ"
    )

    /** আরবি অক্ষর → বাংলা অক্ষর (fallback — হাতে-লেখা
     *  বাক্যাংশে না থাকলে)। হরকত/হামজা একা বাদ যায়। */
    private val arabicToBangla: Map<Char, String> = mapOf(
        '\u0627' to "আ", '\u0623' to "আ", '\u0625' to "ই",
        '\u0622' to "আ", '\u0624' to "ও", '\u0626' to "ই",
        '\u0621' to "",
        '\u0628' to "ব", '\u0629' to "া", '\u062A' to "ত",
        '\u062B' to "স", '\u062C' to "জ", '\u062D' to "হ",
        '\u062E' to "খ", '\u062F' to "দ", '\u0630' to "জ",
        '\u0631' to "র", '\u0632' to "জ", '\u0633' to "স",
        '\u0634' to "শ", '\u0635' to "স", '\u0636' to "দ",
        '\u0637' to "ত", '\u0638' to "জ", '\u0639' to "আ",
        '\u063A' to "গ", '\u0641' to "ফ", '\u0642' to "ক",
        '\u0643' to "ক", '\u0644' to "ল", '\u0645' to "ম",
        '\u0646' to "ন", '\u0647' to "হ", '\u0648' to "ও",
        '\u0649' to "ই", '\u064A' to "ই",
        '\u064B' to "", '\u064C' to "", '\u064D' to "",
        '\u064E' to "", '\u064F' to "", '\u0650' to "",
        '\u0651' to "", '\u0652' to "",
        '\u0670' to "া", '\u0671' to "আ",
        '\u067E' to "প", '\u0686' to "চ", '\u0698' to "জ",
        '\u06AF' to "গ", '\u06D2' to "এ", '\u06BA' to "ং",
        '\u06BE' to "হ",
        // আরবি যতিচিহ্ন → সমার্থক চিহ্ন (؟ → ? হলে বাক্য ভাগও চলে)।
        '\u061F' to "?", '\u06D4' to "।",
        '\u060C' to ",", '\u061B' to ";"
    )

    /** পরিচিত আরবি শব্দ/বাক্যাংশ → বাংলা লেখা (অক্ষরে
     *  অক্ষরে ভাঙলে ভুল বানান আসে বলেই হাতে-লেখা — যেমন
     *  السلام عليكم অক্ষরে ভাঙলে "আলসলাম আলইকম" হতো)।
     *  মেলানোর সময় সবচেয়ে লম্বা বাক্যাংশ আগে। */
    private val arabicPhrases: Map<String, String> = mapOf(
        "بسم الله الرحمن الرحيم" to "বিসমিল্লাহির রাহমানির রাহিম",
        "السلام عليكم ورحمة الله" to "আসসালামু আলাইকুম ওয়া রাহমাতুল্লাহ",
        "الحمد لله رب العالمين" to "আলহামদুলিল্লাহি রাব্বিল আলামিন",
        "أعوذ بالله من الشيطان الرجيم" to "আউযু বিল্লাহি মিনাশ শাইতানির রাজিম",
        "لا حول ولا قوة إلا بالله" to "লা হাওলা ওয়ালা কুওয়াতা ইল্লা বিল্লাহ",
        "صلى الله عليه وسلم" to "সাল্লাল্লাহু আলাইহি ওয়া সাল্লাম",
        "لا إله إلا الله" to "লা ইলাহা ইল্লাল্লাহ",
        "السلام عليكم" to "আসসালামু আলাইকুম",
        "وعليكم السلام" to "ওয়া আলাইকুমুস সালাম",
        "إن شاء الله" to "ইনশাআল্লাহ",
        "ما شاء الله" to "মাশাআল্লাহ",
        "الحمد لله" to "আলহামদুলিল্লাহ",
        "سبحان الله" to "সুবহানাল্লাহ",
        "بسم الله" to "বিসমিল্লাহ",
        "الله أكبر" to "আল্লাহু আকবার",
        "رسول الله" to "রাসুলুল্লাহ",
        "عبد الله" to "আব্দুল্লাহ",
        "جزاك الله خيرا" to "জাযাকাল্লাহু খাইরান",
        "استغفر الله" to "আস্তাগফিরুল্লাহ",
        "أستغفر الله" to "আস্তাগফিরুল্লাহ",
        "أعوذ بالله" to "আউযু বিল্লাহ",
        "عيد مبارك" to "ঈদ মুবারক",
        "الرحمن" to "আর রহমান",
        "الرحيم" to "আর রহিম",
        "الصلاة" to "সালাত",
        "الزكاة" to "যাকাত",
        "الصيام" to "সিয়াম",
        "الحج" to "হজ্জ",
        "الإيمان" to "ঈমান",
        "الإسلام" to "ইসলাম",
        "السنة" to "সুন্নাহ",
        "الحديث" to "হাদিস",
        "الشيطان" to "শয়তান",
        "الجنة" to "জান্নাত",
        "الدنيا" to "দুনিয়া",
        "الآخرة" to "আখিরাত",
        "رمضان" to "রমজান",
        "القرآن" to "কুরআন",
        "قرآن" to "কুরআন",
        "مسجد" to "মসজিদ",
        "رسول" to "রাসুল",
        "محمد" to "মুহাম্মদ",
        "السلام" to "আসসালামু",
        "عليكم" to "আলাইকুম",
        "شكرا" to "শুকরান",
        "يا الله" to "ইয়া আল্লাহ",
        "الله" to "আল্লাহ",
        "آمين" to "আমিন",
        "عيد" to "ঈদ",
        "مبارك" to "মুবারক",
        "جمعة" to "জুম্মা",
        "نبي" to "নবী",
        "صحابة" to "সাহাবা",
        "كتاب" to "কিতাব",
        "مدرسة" to "মাদ্রাসা",
        "حبيب" to "হাবিব",
        "نور" to "নূর",
        "رحمة" to "রহমত",
        "بركة" to "বরকত",
        "دعاء" to "দোয়া",
        "شكر" to "শুকর",
        "حمد" to "হামদ",
        "سلام" to "সালাম",
        "كلام" to "কালাম",
        "حرام" to "হারাম",
        "حلال" to "হালাল"
    )

    private val arabicPhrasesSorted: List<Pair<String, String>> by lazy {
        arabicPhrases.entries.sortedByDescending { it.key.length }
            .map { it.toPair() }
    }

    /** আরবি presentation form (U+FB50–U+FDFF, U+FE70–
     *  U+FEFF) → standard অক্ষর। রেঞ্জগুলো Unicode ডেটা
     *  দিয়ে যাচাই করা (১০ ডিসেম্বর ২০২৬)। FB50–FBFF-এর
     *  dotless/legacy রূপগুলো (খুব কম আসে) এখানে নেই —
     *  সেগুলো অপরিবর্তিত থাকে (সীমা হিসেবে রিপোর্টে লেখা)। */
    private fun normalizeArabicPresentationChar(ch: Char): String? {
        val c = ch.code
        return when {
            c == 0xFE80 -> "\u0621"
            c in 0xFE81..0xFE82 -> "\u0622"
            c in 0xFE83..0xFE84 -> "\u0623"
            c in 0xFE85..0xFE86 -> "\u0624"
            c in 0xFE87..0xFE88 -> "\u0625"
            c in 0xFE89..0xFE8C -> "\u0626"
            c in 0xFE8D..0xFE8E -> "\u0627"
            c in 0xFE8F..0xFE92 -> "\u0628"
            c in 0xFE93..0xFE94 -> "\u0629"
            c in 0xFE95..0xFE98 -> "\u062A"
            c in 0xFE99..0xFE9C -> "\u062B"
            c in 0xFE9D..0xFEA0 -> "\u062C"
            c in 0xFEA1..0xFEA4 -> "\u062D"
            c in 0xFEA5..0xFEA8 -> "\u062E"
            c in 0xFEA9..0xFEAA -> "\u062F"
            c in 0xFEAB..0xFEAC -> "\u0630"
            c in 0xFEAD..0xFEAE -> "\u0631"
            c in 0xFEAF..0xFEB0 -> "\u0632"
            c in 0xFEB1..0xFEB4 -> "\u0633"
            c in 0xFEB5..0xFEB8 -> "\u0634"
            c in 0xFEB9..0xFEBC -> "\u0635"
            c in 0xFEBD..0xFEC0 -> "\u0636"
            c in 0xFEC1..0xFEC4 -> "\u0637"
            c in 0xFEC5..0xFEC8 -> "\u0638"
            c in 0xFEC9..0xFECC -> "\u0639"
            c in 0xFECD..0xFED0 -> "\u063A"
            c in 0xFED1..0xFED4 -> "\u0641"
            c in 0xFED5..0xFED8 -> "\u0642"
            c in 0xFED9..0xFEDC -> "\u0643"
            c in 0xFEDD..0xFEE0 -> "\u0644"
            c in 0xFEE1..0xFEE4 -> "\u0645"
            c in 0xFEE5..0xFEE8 -> "\u0646"
            c in 0xFEE9..0xFEEC -> "\u0647"
            c in 0xFEED..0xFEEE -> "\u0648"
            c in 0xFEEF..0xFEF0 -> "\u0649"
            c in 0xFEF1..0xFEF4 -> "\u064A"
            c in 0xFEF5..0xFEF6 -> "\u0644\u0622"
            c in 0xFEF7..0xFEF8 -> "\u0644\u0623"
            c in 0xFEF9..0xFEFA -> "\u0644\u0625"
            c in 0xFEFB..0xFEFC -> "\u0644\u0627"
            c == 0xFDF0 -> "\u0635\u0644\u0649"
            c == 0xFDF1 -> "\u0642\u0627\u0644"
            c == 0xFDF2 -> "\u0627\u0644\u0644\u0647"
            c == 0xFDF3 -> "\u0623\u0643\u0628\u0631"
            c == 0xFDF4 -> "\u0645\u062D\u0645\u062F"
            c == 0xFDF5 -> "\u0633\u0644\u0627\u0645"
            c == 0xFDF6 -> "\u0631\u0633\u0648\u0644"
            c == 0xFDF7 -> "\u0639\u0644\u064A\u0647"
            c == 0xFDF8 -> "\u0648\u0633\u0644\u0645"
            c == 0xFDF9 -> "\u0635\u0644\u0649"
            c == 0xFDFA -> "\u0635\u0644\u0649 \u0627\u0644\u0644\u0647 \u0639\u0644\u064A\u0647 \u0648\u0633\u0644\u0645"
            c == 0xFDFB -> "\u062C\u0644 \u062C\u0644\u0627\u0644\u0647"
            c == 0xFDFD -> "\u0628\u0633\u0645 \u0627\u0644\u0644\u0647 \u0627\u0644\u0631\u062D\u0645\u0646 \u0627\u0644\u0631\u062D\u064A\u0645"
            c == 0xFDFE -> "\u0633\u0628\u062D\u0627\u0646\u0647 \u0648\u062A\u0639\u0627\u0644\u0649"
            c == 0xFDFF -> "\u0639\u0632 \u0648\u062C\u0644"
            c in 0xFB50..0xFB51 -> "\u0627"
            else -> null
        }
    }

    /** আরবি presentation form আগে standard অক্ষরে আনো;
     *  হরকত (U+064B–U+0652, U+0670) বাদ দাও — নইলে
     *  হাতে-লেখা বাক্যাংশ মিলবে না ("السَّلَامُ" → "السلام")। */
    private fun normalizeArabicForms(text: String): String {
        var changed = false
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val code = ch.code
            if (code in 0x064B..0x0652 || code == 0x0670) {
                changed = true
                continue
            }
            val std = normalizeArabicPresentationChar(ch)
            if (std != null) {
                changed = true
                sb.append(std)
            } else {
                sb.append(ch)
            }
        }
        return if (changed) sb.toString() else text
    }

    /** আরবি অক্ষর কি না (বাক্যাংশের সীমানা যাচাইয়ের জন্য)। */
    private fun isArabicScriptChar(ch: Char): Boolean {
        val c = ch.code
        return c in 0x0600..0x06FF || c in 0x0750..0x077F ||
            c in 0xFB50..0xFDFF || c in 0xFE70..0xFEFF
    }

    /** আরবি শব্দের অংশ কি না (বাক্যাংশের সীমানায়): অক্ষর/
     *  সংখ্যা — যতিচিহ্ন (؟ ، ؛ ۔) নয়, নইলে "السلام؟"-এ
     *  বাক্যাংশ মিলত না। */
    private fun isArabicWordChar(ch: Char): Boolean {
        val c = ch.code
        return (c in 0x0600..0x06FF && ch.isLetterOrDigit()) ||
            c in 0xFB50..0xFDFF || c in 0xFE70..0xFEFF
    }

    /** দেবনাগরী + আরবি → বাংলা অক্ষর (fix()-এর আগে
     *  একবার): আরবি হাতে-লেখা বাক্যাংশ (সবচেয়ে লম্বাটা
     *  আগে, শব্দের সীমানা মেনে) → বাংলা; নইলে অক্ষরে
     *  অক্ষরে (দেবনাগরী ম্যাপ / আরবি ম্যাপ / সংখ্যা)। */
    private fun convertForeignScripts(text: String): String {
        val normalized = normalizeArabicForms(text)
        var hasForeign = false
        for (ch in normalized) {
            if (ch in devanagariToBangla || ch in arabicToBangla ||
                isArabicScriptChar(ch)
            ) {
                hasForeign = true
                break
            }
        }
        if (!hasForeign) return normalized
        val sb = StringBuilder(normalized.length)
        var i = 0
        while (i < normalized.length) {
            val ch = normalized[i]
            // আরবি বাক্যাংশ (সবচেয়ে লম্বা আগে)।
            if (isArabicScriptChar(ch)) {
                var matched: Pair<String, String>? = null
                for ((phrase, bengali) in arabicPhrasesSorted) {
                    if (normalized.startsWith(phrase, i)) {
                        val beforeOk = i == 0 ||
                            !isArabicWordChar(normalized[i - 1])
                        val after = i + phrase.length
                        val afterOk = after >= normalized.length ||
                            !isArabicWordChar(normalized[after])
                        if (beforeOk && afterOk) {
                            matched = phrase to bengali
                            break
                        }
                    }
                }
                if (matched != null) {
                    sb.append(matched.second)
                    i += matched.first.length
                    continue
                }
            }
            // य (ya) — স্বর-চিহ্নের পরে ব্যঞ্জন না থাকলে য়
            // (रुपये → রুপয়ে, ये → য়ে, किया → কিয়া); নইলে
            // য (यात्रा → যাত্রা, योग → যোগ)। টেস্টে ধরা পড়ে
            // (১০ ডিসেম্বর ২০২৬): সবসময় য দিলে "রুপযে" হতো।
            if (ch == '\u092F') {
                val next = normalized.getOrNull(i + 1)
                val nextIsVowelSign = next != null &&
                    next.code in 0x093E..0x094C && next.code != 0x094D
                if (nextIsVowelSign) {
                    val after = normalized.getOrNull(i + 2)
                    val afterIsConsonant = after != null &&
                        ((after.code in 0x0915..0x0939) ||
                            (after.code in 0x0958..0x095F) ||
                            after.code == 0x094D)
                    sb.append(if (afterIsConsonant) "য" else "য়")
                } else {
                    sb.append("য")
                }
                i++
                continue
            }
            val deva = devanagariToBangla[ch]
            if (deva != null) {
                sb.append(deva)
                i++
                continue
            }
            val arab = arabicToBangla[ch]
            if (arab != null) {
                sb.append(arab)
                i++
                continue
            }
            // দেবনাগরী/আরবি সংখ্যা → বাংলা সংখ্যা।
            val code = ch.code
            if (code in 0x0966..0x096F) {
                sb.append((0x09E6 + (code - 0x0966)).toChar())
                i++
                continue
            }
            if (code in 0x0660..0x0669 || code in 0x06F0..0x06F9) {
                val base = if (code < 0x06F0) 0x0660 else 0x06F0
                sb.append((0x09E6 + (code - base)).toChar())
                i++
                continue
            }
            sb.append(ch)
            i++
        }
        // টাইপ করা "য়"/"ড়"-এর decomposed রূপ (য+়) থাকলে
        // precomposed করো — নইলে "রুপয়ে"/"ওয়া" তুলনায় ফেল।
        return normalizeRra(sb.toString())
    }

    private data class Seg(val text: String, val isWord: Boolean)

    /** ইমেইল / URL / ডোমেইন / ফাইলনাম — i থেকে শুরু হলে তার
     *  শেষ index (exclusive), নইলে -1। এগুলো কখনো বদলায় না। */
    private fun matchProtected(text: String, i: Int): Int {
        if (text.startsWith("http://", i) || text.startsWith("https://", i) ||
            text.startsWith("www.", i)
        ) {
            var j = i
            while (j < text.length && !text[j].isWhitespace()) j++
            return j
        }
        var j = i
        while (j < text.length &&
            (text[j].isLetterOrDigit() || text[j] in "._%+-@")
        ) j++
        if (j == i) return -1
        val run = text.substring(i, j)
        val atIdx = run.indexOf('@')
        if (atIdx > 0) {
            val domain = run.substring(atIdx + 1)
            val lastDot = domain.lastIndexOf('.')
            if (lastDot > 0 && lastDot < domain.length - 1) {
                val after = domain.substring(lastDot + 1)
                if (after.length >= 2 && after.all { it.isLetter() }) return j
            }
            return -1
        }
        val lastDot = run.lastIndexOf('.')
        if (lastDot > 0) {
            val suffix = run.substring(lastDot + 1).lowercase()
            if (suffix in protectedSuffixes) return j
        }
        return -1
    }

    /** লেখাকে ভাগ করো: শব্দ (অক্ষর/বাংলা চিহ্ন/সংখ্যা/
     *  ভেতরের ') আর বাকি সব এক-এক অক্ষরের separator;
     *  ইমেইল/URL/ডোমেইন একটাই সুরক্ষিত খণ্ড। */
    private fun tokenize(text: String): List<Seg> {
        val out = ArrayList<Seg>()
        var i = 0
        while (i < text.length) {
            val protEnd = matchProtected(text, i)
            if (protEnd > i) {
                out.add(Seg(text.substring(i, protEnd), false))
                i = protEnd
                continue
            }
            val ch = text[i]
            if (isWordChar(ch) || ch.isDigit()) {
                var j = i
                while (j < text.length) {
                    val c = text[j]
                    if (isWordChar(c) || c.isDigit()) {
                        j++
                        continue
                    }
                    if (c == '\'' && j > i && j + 1 < text.length &&
                        text[j - 1].isLetter() && text[j + 1].isLetter()
                    ) {
                        j++
                        continue
                    }
                    break
                }
                out.add(Seg(text.substring(i, j), true))
                i = j
            } else {
                out.add(Seg(text.substring(i, i + 1), false))
                i++
            }
        }
        return out
    }

    /** একটা শব্দ-টোকেনকে শ্রেণি করো। */
    private fun classifyToken(core: String): TokenKind {
        if (core.any { it.isDigit() }) return TokenKind.NEUTRAL
        if (core.all { it.code in 0x0980..0x09FF }) return TokenKind.BANGLA
        if (!core.all { it in 'a'..'z' || it in 'A'..'Z' }) return TokenKind.NEUTRAL
        if (core.length == 1) return TokenKind.NEUTRAL
        val lower = core.lowercase()
        if (lower in handLatinToBangla) return TokenKind.BANGLA_LATIN
        if (lower in autoLatinToBangla) return TokenKind.BANGLA_LATIN
        if (lower in englishLowerSet) return TokenKind.ENGLISH
        return TokenKind.NEUTRAL
    }

    // v2.10.31 — শব্দের ভাষা যাচাই (মুরাদের অনুমোদন,
    // ১২ ডিসেম্বর ২০২৬): বাংলা কথা মডেল হিন্দি ধরে বাংলা
    // অক্ষরেই হিন্দি শব্দ লিখে দিয়েছিল ("অলগ এক আকর্ষক
    // রংগ দেকর যহ কীব মেং রখো") — অক্ষর-গার্ড আটকায়নি।
    // পরিচিত হিন্দি ফাংশন-শব্দের তালিকা (বাংলা-হিন্দি
    // সাধারণ শব্দ যেমন আচ্ছা/ঠিক/কাম বাদে, যাতে ঠিক
    // বাংলা লেখায় কখনো ছোঁয়া না লাগে)।
    private val HINDI_WORDS = setOf(
        "অলগ", "মেং", "যহ", "হ্যায়", "নেহি", "নেহী", "কেয়া",
        "ক্যায়া", "আপকা", "মেরা", "তুমহারা", "হামারা", "কুছ",
        "ভি", "অউর", "লেকিন", "কিউকি", "চাহিয়ে", "করনা",
        "হোগা", "রাহা", "রাহি", "গয়া", "গয়ি", "আয়া", "দিয়া",
        "লিয়া", "বহুত", "জ্যাদা", "দেকর", "রখো", "করো-না",
        "হোতা", "হোতি", "থা", "থি", "ক্যায়সে", "কাহা",
        "ইসিলিয়ে", "ফির", "অভি", "কাভি", "সাব", "সবকো",
        // v2.10.36 — "অচ্ছা, সব কুছ করকে এপীকে দো অপলোড
        // করনে কে লিএ" ফাঁকি দিয়েছিল: করকে/করনে/লিএ তালিকায়
        // ছিল না, শুধু কুছ মিলেছিল (দুটো লাগে)।
        "করকে", "করনে", "লিএ", "লিয়ে", "সবকুছ", "চাহতা",
        "চাহতি", "করতা", "করতি", "হোতে", "জায়েগা", "জায়েগি",
        "মিলেগা", "করেঙ্গে", "হোগি", "রাহে", "গয়ে", "আয়ে",
        "দিয়ে", "লিয়ে", "কিয়া", "কিয়ে", "হুয়া", "হুয়ি"
    )
    // একটা থাকলেই নিশ্চিত হিন্দি (বাংলায় এই শব্দ নেই)।
    private val HINDI_STRONG = setOf("মেং", "যহ", "হ্যায়", "অলগ", "নেহি", "কেয়া")

    /** লেখায় হিন্দি শব্দ আছে কিনা: শক্তিশালী শব্দ একটা,
     *  নইলে তালিকার অন্তত দুটো আলাদা শব্দ লাগবে। */
    fun containsHindiWords(text: String): Boolean {
        val words = text.split(Regex("[^\u0980-\u09FF]+"))
            .filter { it.isNotEmpty() }
            .map { normalizeRra(it) }
        if (words.any { it in HINDI_STRONG }) return true
        return words.filter { it in HINDI_WORDS }.distinct().size >= 2
    }

    /** পুরো লেখার প্রতিটা বাক্যের অক্ষর ঠিক করো — বাক্য ভাগ
     *  হয় । . ! ? আর নতুন লাইনে। যতিচিহ্ন, স্পেস, সুরক্ষিত
     *  খণ্ড (ইমেইল/URL/সংখ্যা) হুবহু থাকে। */
    fun fix(text: String): String {
        if (text.isEmpty()) return text
        // v2.10.22 (5+6) — দেবনাগরী/আরবি আগে বাংলা অক্ষরে
        // আনো; তারপর স্বাভাবিক বাক্য-স্তরের নিয়ম চলে।
        val normalized = convertForeignScripts(text)
        val segs = tokenize(normalized)
        // v2.10.23 (3b) — বাক্যগুলো আগে ভাগ করে প্রতিটার
        // ভাষা ঠিক করো; দ্ব্যর্থক (সমান/শূন্য) বাক্য পাশের
        // বাক্যের ভাষা দেখে ঠিক হবে — তাই একবারে নয়, দুই
        // ধাপে (আগে সব বাক্যের শ্রেণি, তারপর রূপান্তর)।
        val sentences = mutableListOf<List<Seg>>()
        var start = 0
        var i = 0
        while (i < segs.size) {
            val s = segs[i]
            if (!s.isWord && s.text.length == 1 && s.text[0] in "।.!?\n") {
                sentences.add(segs.subList(start, i + 1))
                start = i + 1
            }
            i++
        }
        if (start < segs.size) sentences.add(segs.subList(start, segs.size))
        val langs = sentences.map { decideSentence(it) }
        val out = StringBuilder(text.length)
        for (idx in sentences.indices) {
            out.append(fixSentence(sentences[idx], resolveSentenceLang(idx, langs)))
        }
        return out.toString()
    }

    /** একটা বাক্যের নিজের ভাষা: (ঠিক-হওয়া ভাষা, বাংলা-অক্ষর
     *  আছে কিনা)। ঠিক-হওয়া ভাষা null মানে দ্ব্যর্থক (সমান
     *  বা শূন্য) — পাশের বাক্য দেখে ঠিক হবে। */
    private fun decideSentence(segs: List<Seg>): Pair<Boolean?, Boolean> {
        var banglaCount = 0
        var englishCount = 0
        var hasBanglaScript = false
        for (s in segs) {
            if (!s.isWord) continue
            when (classifyToken(s.text)) {
                TokenKind.BANGLA -> {
                    banglaCount++
                    hasBanglaScript = true
                }
                TokenKind.BANGLA_LATIN -> banglaCount++
                TokenKind.ENGLISH -> englishCount++
                TokenKind.NEUTRAL -> {}
            }
        }
        val decided = when {
            banglaCount > englishCount -> true
            englishCount > banglaCount -> false
            else -> null
        }
        return decided to hasBanglaScript
    }

    /** দ্ব্যর্থক বাক্যের ভাষা: পাশের (আগে/পরে) ঠিক-হওয়া
     *  বাক্য বাংলায় হলে বাংলাই — বাংলিশের লেজ (শেষের
     *  বাক্যে ইংরেজি ধার-শব্দ বেশি) যাতে ইংরেজি না হয়ে
     *  যায় (মুরাদ, ১১ ডিসেম্বর ২০২৬ — ২৩:৫৭ লগ)। পাশে
     *  ঠিক-হওয়া বাক্য না থাকলে আগের নিয়ম (বাংলা অক্ষর
     *  থাকলে বাংলা, নইলে ইংরেজি)। */
    private fun resolveSentenceLang(
        idx: Int, langs: List<Pair<Boolean?, Boolean>>
    ): Boolean {
        val (decided, hasBanglaScript) = langs[idx]
        if (decided != null) return decided
        var neighbor: Boolean? = null
        for (j in idx - 1 downTo 0) {
            val d = langs[j].first
            if (d != null) { neighbor = d; break }
        }
        if (neighbor == true) return true
        for (j in idx + 1 until langs.size) {
            val d = langs[j].first
            if (d != null) { neighbor = d; break }
        }
        if (neighbor == true) return true
        if (neighbor == false) return false
        return hasBanglaScript
    }

    /** একটা বাক্যের সব টোকেন তার ভাষার এক অক্ষরে আনো। */
    private fun fixSentence(segs: List<Seg>, bengali: Boolean): String {
        val sb = StringBuilder()
        for (s in segs) {
            if (!s.isWord) {
                sb.append(s.text)
                continue
            }
            sb.append(if (bengali) toBangla(s.text) else toLatin(s.text))
        }
        return sb.toString()
    }

    /** ল্যাটিন টোকেন → বাংলা লেখা (বাংলা বাক্যে)। */
    private fun toBangla(core: String): String {
        if (core.length == 1) return core
        if (core.any { it.isDigit() }) return core
        if (!core.all { it in 'a'..'z' || it in 'A'..'Z' }) return core
        val lower = core.lowercase()
        handLatinToBangla[lower]?.let { return normalizeRra(it) }
        handLatinToBanglaLoan[lower]?.let { return it }
        autoLatinToBangla[lower]?.let { return normalizeRra(it) }
        // এক্রোনিম (APK, OTP, ...) — অক্ষরে অক্ষরে।
        if (core.length >= 2 && core.all { it.isUpperCase() }) {
            return core.map { acronymLetterBangla[it] ?: it.toString() }.joinToString("")
        }
        return normalizeRra(transliterateLatinToBangla(lower))
    }

    /** বাংলা টোকেন → ল্যাটিন লেখা (ইংরেজি বাক্যে)। */
    private fun toLatin(core: String): String {
        if (!core.all { it.code in 0x0980..0x09FF }) return core
        val norm = normalizeRra(core)
        handBanglaToLatinNorm[norm]?.let { return it }
        autoBanglaToLatinNorm[norm]?.let { return it }
        return transliterateBanglaToLatin(norm)
    }

    /** একটা টোকেনের অক্ষর ঠিক করো — বাক্য-নিয়মেই চলবে
     *  (যেমন "ami" → "আমি"; একা "কন্টিনিউ" অপরিবর্তিত,
     *  কারণ একা শব্দে বাক্যের ভাষা বাংলা ধরা হয়)। টোকেনে
     *  যতিচিহ্ন জড়ানো থাকলে শুধু মূল অংশটা মেলাও। */
    fun fixToken(token: String): String {
        var start = 0
        var end = token.length
        while (start < end && !isWordChar(token[start]) && !token[start].isDigit()) start++
        while (end > start && !isWordChar(token[end - 1]) && !token[end - 1].isDigit()) end--
        if (start >= end) return token
        val pre = token.substring(0, start)
        val core = token.substring(start, end)
        val post = token.substring(end)
        return pre + fix(core) + post
    }

    /** শব্দের অংশ কি না: অক্ষর, বা বাংলা ব্লকের যেকোনো
     *  চিহ্ন (কার-চিহ্ন/হসন্ত/চন্দ্রবিন্দু — isLetter()
     *  এগুলোকে অক্ষর ধরে না, তাই আলাদা করে ধরতে হয়)।
     *  v2.10.22 — দেবনাগরী/আরবি চিহ্নও (কার-চিহ্ন/হরকত —
     *  isLetter() এগুলোকে অক্ষর ধরে না): নইলে fixToken()
     *  "मुझे"-র ে ছাঁটত, আর সেটা দেবনাগরীই থেকে যেত। */
    private fun isWordChar(ch: Char): Boolean {
        if (ch.isLetter()) return true
        val code = ch.code
        // দেবনাগরী 0x0900..0x0963 (দাঁড়ি 0964/0965 বাদ —
        // নইলে "আছি।" এক টোকেন হয়ে বাক্য ভাগ হতো না);
        // আরবি যতিচিহ্ন (؟ ، ؛ ۔) শব্দের অংশই থাকে, যাতে
        // fixToken() সেগুলো ছাঁটার বদলে fix()-এ রূপান্তর হয়।
        return code in 0x0980..0x09FF || code in 0x0900..0x0963 ||
            code in 0x0600..0x06FF || code in 0xFB50..0xFDFF ||
            code in 0xFE70..0xFEFF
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
