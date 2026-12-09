package com.murad.nexakeyboard

/**
 * v2.10.0 — লগইন প্যানেল + প্যাকেজের সার্ভার সেটিংস।
 *
 * ম্যানুয়াল বিল্ডে কোনো ভারী SDK (Firebase/Gradle AAR) বসে না,
 * তাই সার্ভার হিসেবে Supabase-এর REST API ব্যবহার করা হয়
 * (Auth + PostgREST) — আগের OkHttp দিয়েই, নতুন ডিপেন্ডেন্সি ছাড়া।
 *
 * নিচের তিনটাই আপাতত খালি placeholder — মুরাদ Supabase
 * প্রজেক্ট খুলে এখানে URL + anon key আর নিজের বিকাশ নম্বর
 * বসাবেন। কোনো নম্বর/কী বানিয়ে বসানো হয়নি।
 * সার্ভার কনফিগার না থাকলে লাইসেন্স গেট খোলা থাকে — তখন
 * কীবোর্ডের এখনকার আচরণ হুবহু এক থাকে (বেসিক ফাংশনে
 * কোনো বদল নেই)।
 */
object ServerConfig {

    // TODO(v2.10.0): Supabase প্রজেক্টের URL বসাতে হবে, যেমন
    // "https://xxxxxxxxxxxx.supabase.co" — খালি থাকলে সার্ভার
    // বন্ধ ধরা হবে (লগইন/প্যাকেজ UI "not set up yet" দেখাবে)।
    const val SUPABASE_URL = ""

    // TODO(v2.10.0): Supabase প্রজেক্টের anon public key বসাতে
    // হবে (Dashboard › Settings › API › anon public)। এটা
    // পাবলিক কী — অ্যাপে রাখা নিরাপদ; service_role কী কখনো
    // অ্যাপে বসাবে না।
    const val SUPABASE_ANON_KEY = ""

    // TODO(v2.10.0): মুরাদের বিকাশ নম্বর বসাতে হবে, যেমন
    // "01XXXXXXXXX"। খালি থাকলে পেমেন্ট সেকশনে নম্বরের
    // জায়গায় "bKash number will be added soon" দেখাবে।
    const val BKASH_NUMBER = ""

    /** Google লগইনের পর Supabase যেই deep-link-এ ফেরত পাঠাবে
     *  (AndroidManifest-এ MainActivity-র intent-filter-ও এই
     *  scheme/host-ই শোনে)। */
    const val OAUTH_REDIRECT = "com.murad.nexakeyboard://oauth2"

    /** সার্ভার সেটআপ হয়েছে কি না — খালি placeholder থাকলে false। */
    val isConfigured: Boolean
        get() = SUPABASE_URL.isNotBlank() && SUPABASE_ANON_KEY.isNotBlank()
}
