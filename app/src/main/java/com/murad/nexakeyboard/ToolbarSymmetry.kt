package com.murad.nexakeyboard

/**
 * v2.10.9 (5) — টুলবার সমান-দূরত্ব (pure, টেস্টযোগ্য)।
 *
 * ৯টা আইকন (মেনু + ৭ টুল + মাইক) কেন্দ্র-থেকে-কেন্দ্র সবাই
 * সমান দূরে থাকবে। মাঝের টুলগুলো ওজন-ভাগে সমান সেলে বসে,
 * তাই মাঝের ফাঁক S = মাঝের চওড়া / টুল-সংখ্যা — এটাই
 * সমান-দূরত্বের মান। মেনু/মাইক বাটন (৪৮dp) টুল-সেলের চেয়ে
 * চওড়া বলে আইকন বাটনের মাঝখানে থাকলে শেষের ফাঁক বড় হয়
 * (মুরাদের স্ক্রিনশটে মাপা: মাঝে ~৬৪px, শেষে ~৯২px) —
 * তাই মেনু আইকন বাটনের ভেতরে ডানে, মাইক আইকন বামে সরে:
 * মেনু-কেন্দ্র = প্রথম টুল-কেন্দ্র − S, মাইক-কেন্দ্র = শেষ
 * টুল-কেন্দ্র + S। বাটনের কিনারা নড়ে না (মেনু বাম ৬dp,
 * মাইক ডান W−৬dp, v2.10.8 অপরিবর্তিত); বাটন দুটোই ঠিক
 * ৪৮dp — v2.7.59-এর symmetryShift আর লাগে না, কারণ
 * আইকন-কেন্দ্র এখন টুল-গ্রিড থেকেই বের হয়, দুই পাশে
 * সমান S ফাঁক আপনাআপনি প্রতিসম হয়।
 *
 * (W = স্ক্রিন চওড়া dp-তে; টুল Nটা হলে S = (W−১০৮)/N।
 * ৩৬০dp স্ক্রিনে N=৭ হলে S=৩৬dp, মেনু-কেন্দ্র ৩৬dp-তে,
 * মাইক-কেন্দ্র W−৩৬dp-তে; মেনু আইকন ২০dp হলে বাম প্যাডিং
 * ২০dp, মাইক আইকন ৩০dp হলে বাম প্যাডিং ৩dp।)
 */
object ToolbarSymmetry {
    /** সমান-দূরত্বের হিসেবের ফল (সব dp-তে)। */
    data class UniformSpacing(
        /** সব আইকনের কেন্দ্র-থেকে-কেন্দ্র দূরত্ব। */
        val spacingDp: Float,
        /** মেনু আইকনের কেন্দ্রের বাম কিনারা থেকে দূরত্ব। */
        val menuCenterDp: Float,
        /** মাইক আইকনের কেন্দ্রের ডান কিনারা থেকে দূরত্ব। */
        val micCenterDp: Float,
        /** মেনু বাটনের ভেতরে আইকনের বাম প্যাডিং। */
        val menuPadLeftDp: Float,
        /** মাইক বাটনের ভেতরে আইকনের বাম প্যাডিং। */
        val micPadLeftDp: Float
    )

    /** মেনু/মাইক আইকনের বাম প্যাডিং বের করো, যাতে ৯টা
     *  আইকনের কেন্দ্র-থেকে-কেন্দ্র দূরত্ব সবাই সমান হয়।
     *  screenWidthDp = স্ক্রিন চওড়া; sideInsetDp = টুলবারের
     *  বাইরের ইনসেট (৬dp — মেনু বাটনের বাম / মাইক বাটনের
     *  ডান কিনারা); sideButtonDp = মেনু/মাইক বাটনের চওড়া
     *  (৪৮dp); toolCount = মাঝের টুলের সংখ্যা (১..৭)।
     *  খুব সরু স্ক্রিনে প্যাডিং ০-র নিচে নামবে না (তখন
     *  দূরত্ব পুরো সমান থাকবে না — নিরাপত্তার খাতিরে)। */
    fun uniformSpacingDp(
        screenWidthDp: Float,
        menuIconDp: Float,
        micIconDp: Float = 30f,
        sideInsetDp: Float = 6f,
        sideButtonDp: Float = 48f,
        toolCount: Int
    ): UniformSpacing {
        require(toolCount >= 1)
        val middleDp = screenWidthDp - 2f * sideInsetDp - 2f * sideButtonDp
        val spacing = middleDp / toolCount
        val menuCenter = sideInsetDp + sideButtonDp - spacing / 2f
        val micCenter = screenWidthDp - sideInsetDp - sideButtonDp + spacing / 2f
        val menuPadLeft = (menuCenter - sideInsetDp - menuIconDp / 2f).coerceAtLeast(0f)
        val micPadLeft = (spacing / 2f - micIconDp / 2f).coerceAtLeast(0f)
        return UniformSpacing(
            spacingDp = spacing,
            menuCenterDp = menuCenter,
            micCenterDp = screenWidthDp - micCenter,
            menuPadLeftDp = menuPadLeft,
            micPadLeftDp = micPadLeft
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
