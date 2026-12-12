package com.murad.nexakeyboard

/**
 * v2.10.10 — টুলবার সমান-দূরত্ব, প্রান্ত অ্যাঙ্কর করা (pure, টেস্টযোগ্য)।
 *
 * v2.10.9-এর ভুল: সমান-দূরত্ব পেতে মেনু/মাইক আইকন বাটনের
 * ভেতরে সরে গিয়েছিল (~১৮dp মেনু, ~১৩dp মাইক, ৩৬০dp
 * স্ক্রিনে) — মুরাদের ফোন-যাচাই করা v2.10.8-এর অবস্থান
 * (মেনু আইকন ১/Q-র উপরে, মাইক আইকন ০-র উপরে) ভেঙে
 * গিয়েছিল। v2.10.10-এ প্রান্ত দুটো অ্যাঙ্কর করা:
 * মেনু আইকনের বাম কিনারা ৮dp-তে, মাইক আইকনের ডান কিনারা
 * W−৮dp-তে; মাঝের ৭টা টুলের কেন্দ্র ওই দুই কেন্দ্রের মাঝে
 * সমান ভাগে বসে — ৯টা কেন্দ্রই সমান দূরত্বে, প্রান্ত নড়ে না।
 *
 * জ্যামিতি (W = স্ক্রিন চওড়া dp-তে; মেনু আইকন m dp,
 * মাইক আইকন ৩০dp): মেনু-কেন্দ্র = ৮ + m/২, মাইক-কেন্দ্র =
 * W−৮−১৫ = W−২৩; ফাঁক S = (মাইক-কেন্দ্র − মেনু-কেন্দ্র) / ৮;
 * k-তম মাঝের টুলের কেন্দ্র = মেনু-কেন্দ্র + k·S (k = ১..৭)।
 * মাঝের টুলের সারি শুরু হয় মেনু-কেন্দ্র + S/২-এ, চওড়া
 * ৭·S — ৪৮dp সাইড বাটনের ভেতরে ঢুকে যায় বলে (প্রথম
 * টুলের সেল মেনু বাটনের ডান কিনারা ছাড়িয়ে যায়) সারিটা
 * LinearLayout-এ বসানো যায় না — ওভারলে FrameLayout-এ
 * বসে, সাইড বাটনের উপরে (NexaKeyboardService দেখো)।
 *
 * (৩৬০dp স্ক্রিনে, ৭ টুল, মেনু আইকন ২০dp হলে: মেনু-কেন্দ্র
 * ১৮dp, S = ৩৯.৮৭৫dp, মাইক-কেন্দ্র ৩৩৭dp; মেনু আইকনের বাম
 * প্যাডিং ২dp, মাইক আইকনের বাম প্যাডিং ১৬dp — দুটোই ফিক্সড।)
 */
object ToolbarSymmetry {
    /** অ্যাঙ্কর করা সমান-দূরত্বের হিসেবের ফল (সব dp-তে,
     *  স্ক্রিন-কোঅর্ডিনেটে — বাম কিনারা ০)। */
    data class AnchoredSpacing(
        /** সব আইকনের কেন্দ্র-থেকে-কেন্দ্র দূরত্ব। */
        val spacingDp: Float,
        /** মেনু আইকনের কেন্দ্রের বাম কিনারা থেকে দূরত্ব। */
        val menuCenterDp: Float,
        /** মাইক আইকনের কেন্দ্রের বাম কিনারা থেকে দূরত্ব। */
        val micCenterDp: Float,
        /** মাঝের টুলের সারির বাম কিনারা (স্ক্রিন-কোঅর্ডিনেটে)। */
        val toolsRowLeftDp: Float,
        /** মাঝের টুলের সারির চওড়া (= spacing × টুল-সংখ্যা)। */
        val toolsRowWidthDp: Float,
        /** মেনু বাটনের ভেতরে আইকনের বাম প্যাডিং (২dp ফিক্সড)। */
        val menuPadLeftDp: Float,
        /** মাইক বাটনের ভেতরে আইকনের বাম প্যাডিং (১৬dp ফিক্সড)। */
        val micPadLeftDp: Float
    ) {
        /** k-তম (০-ভিত্তিক) মাঝের টুলের কেন্দ্র (বাম কিনারা থেকে)। */
        fun toolCenterDp(index: Int): Float = menuCenterDp + (index + 1) * spacingDp
    }

    /** প্রান্ত অ্যাঙ্কর করে সমান-দূরত্ব বের করো।
     *  screenWidthDp = স্ক্রিন চওড়া; menuIconDp = মেনু
     *  আইকনের চওড়া (toolbarIconSizeDp — ১৮/২০/২৩);
     *  micIconDp = মাইক আইকনের চওড়া (৩০dp ফিক্সড);
     *  sideInsetDp = টুলবারের বাইরের ইনসেট (৬dp — মেনু
     *  বাটনের বাম / মাইক বাটনের ডান কিনারা); sideButtonDp =
     *  মেনু/মাইক বাটনের চওড়া (৪৮dp); toolCount = মাঝের
     *  টুলের সংখ্যা (০..৭)। আইকন-কিনারা অ্যাঙ্কর: মেনু
     *  আইকনের বাম কিনারা sideInset+২dp-তে (৮dp), মাইক
     *  আইকনের ডান কিনারা W−(sideInset+২)dp-তে (W−৮dp) —
     *  v2.10.8-এর ফোন-যাচাই করা অবস্থান; টুল-সংখ্যা
     *  বদলালেও প্রান্ত একটুও নড়ে না। */
    fun anchoredSpacingDp(
        screenWidthDp: Float,
        menuIconDp: Float,
        micIconDp: Float = 30f,
        sideInsetDp: Float = 6f,
        sideButtonDp: Float = 48f,
        toolCount: Int
    ): AnchoredSpacing {
        require(toolCount >= 0)
        // v2.10.31 — ৮টা টুল থাকলে মোট ১০টা আইকন: প্রতিটা
        // আইকনের কেন্দ্র ঠিক একটা নাম্বার কি-র কেন্দ্রের উপরে
        // (মেনু ১, টুল ২–৯, মাইক ০)। নাম্বার রো ৬dp ইনসেটে
        // শুরু, চওড়া W−১২dp, সেল (W−১২)/১০।
        if (toolCount == 8) {
            val cell = (screenWidthDp - 2f * sideInsetDp) / 10f
            val menuC = sideInsetDp + cell / 2f
            val micC = screenWidthDp - sideInsetDp - cell / 2f
            return AnchoredSpacing(
                spacingDp = cell,
                menuCenterDp = menuC,
                micCenterDp = micC,
                toolsRowLeftDp = menuC + cell / 2f,
                toolsRowWidthDp = cell * 8f,
                menuPadLeftDp = menuC - menuIconDp / 2f - sideInsetDp,
                micPadLeftDp = sideButtonDp - micIconDp -
                    (screenWidthDp - sideInsetDp - (micC + micIconDp / 2f))
            )
        }
        val iconInsetDp = sideInsetDp + 2f
        val menuCenter = iconInsetDp + menuIconDp / 2f
        val micCenter = screenWidthDp - iconInsetDp - micIconDp / 2f
        val spacing = (micCenter - menuCenter) / (toolCount + 1)
        return AnchoredSpacing(
            spacingDp = spacing,
            menuCenterDp = menuCenter,
            micCenterDp = micCenter,
            toolsRowLeftDp = menuCenter + spacing / 2f,
            toolsRowWidthDp = spacing * toolCount,
            menuPadLeftDp = iconInsetDp - sideInsetDp,
            micPadLeftDp = sideButtonDp - micIconDp - (iconInsetDp - sideInsetDp)
        )
    }

    /** বাইরের দুই ফাঁক (dp): মেনু-কেন্দ্র→প্রথম টুল-কেন্দ্র আর
     *  শেষ টুল-কেন্দ্র→মাইক-কেন্দ্র। screenWidthDp = স্ক্রিন চওড়া;
     *  rowLeftDp/rowRightDp = টুল-সারির কিনারা (টুল সেলগুলো
     *  সমান ওজনে ভাগ হয়, আইকন সেলের মাঝখানে থাকে);
     *  menuCenterFromLeftDp / micCenterFromRightDp = আইকন
     *  কেন্দ্রের স্ক্রিন-কিনারা থেকে দূরত্ব। */
    fun outerGapsDp(
        screenWidthDp: Float,
        rowLeftDp: Float,
        rowRightDp: Float,
        menuCenterFromLeftDp: Float,
        micCenterFromRightDp: Float,
        toolCount: Int
    ): Pair<Float, Float> {
        require(toolCount >= 1)
        val cell = (rowRightDp - rowLeftDp) / toolCount
        val firstCenter = rowLeftDp + cell / 2f
        val lastCenter = rowRightDp - cell / 2f
        val leftGap = firstCenter - menuCenterFromLeftDp
        val rightGap = (screenWidthDp - micCenterFromRightDp) - lastCenter
        return Pair(leftGap, rightGap)
    }
}
