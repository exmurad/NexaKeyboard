package com.murad.nexakeyboard

/**
 * v2.10.0 — লগইন প্যানেল + প্যাকেজের সার্ভার সেটিংস।
 *
 * ম্যানুয়াল বিল্ডে কোনো ভারী SDK (Firebase/Gradle AAR) বসে না,
 * তাই সার্ভার হিসেবে Supabase-এর REST API ব্যবহার করা হয়
 * (Auth + PostgREST) — আগের OkHttp দিয়েই, নতুন ডিপেন্ডেন্সি ছাড়া।
 *
 * v2.10.2: মুরাদের Supabase প্রজেক্টের আসল মান বসানো হয়েছে
 * (URL + publishable key লাইভ যাচাই করা; বিকাশ/নগদ নম্বর
 * তাঁর দেওয়া)। সার্ভার কনফিগার থাকায় লাইসেন্স গেট এখন
 * চালু — AI ফিচারে লগইন/ট্রায়াল লাগবে।
 */
object ServerConfig {

    // v2.10.2: মুরাদের Supabase প্রজেক্ট (Mumbai) — লাইভ যাচাই করা।
    const val SUPABASE_URL = "https://kasvmdjarxtiursnulax.supabase.co"

    // v2.10.2: publishable key (Dashboard › Settings › API)।
    // এটা পাবলিক কী — অ্যাপে রাখা নিরাপদ; service_role কী কখনো
    // অ্যাপে বসাবে না।
    const val SUPABASE_ANON_KEY = "sb_publishable_DMRrafa65_PUgcLMt0Z3gw_WkW3BVmp"

    // v2.10.2: মুরাদের পেমেন্ট নম্বর — বিকাশ পার্সোনাল।
    const val BKASH_NUMBER = "01711753575"

    // v2.10.2: একই নম্বরে নগদ পার্সোনালও আছে — পেমেন্টে
    // বিকাশ + নগদ দুটো অপশনই দেখানো হয়।
    const val NAGAD_NUMBER = "01711753575"

    /** Google লগইনের পর Supabase যেই deep-link-এ ফেরত পাঠাবে
     *  (AndroidManifest-এ MainActivity-র intent-filter-ও এই
     *  scheme/host-ই শোনে)। */
    const val OAUTH_REDIRECT = "com.murad.nexakeyboard://oauth2"

    /** সার্ভার সেটআপ হয়েছে কি না — খালি placeholder থাকলে false। */
    val isConfigured: Boolean
        get() = SUPABASE_URL.isNotBlank() && SUPABASE_ANON_KEY.isNotBlank()
}
