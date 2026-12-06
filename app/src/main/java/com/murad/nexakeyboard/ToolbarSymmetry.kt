package com.murad.nexakeyboard

/**
 * v2.7.59 (3) — টুলবার প্রতিসাম্য (pure, টেস্টযোগ্য)।
 *
 * মেনু আইকনের কেন্দ্র বাম কিনারা থেকে L দূরে, মাইক আইকনের কেন্দ্র
 * ডান কিনারা থেকে R দূরে। দুই আইকনের মাপ আলাদা (মেনু ১৮/২০/২৩dp,
 * মাইক ৩০dp) আর দুই কিনারাই আয়তক্ষেত্রের বর্ডারে বাঁধা (মেনু
 * আইকনের বাম কিনারা ৬dp, মাইক আইকনের ডান কিনারা W-৬dp) বলে
 * L != R — তাই টুলের সারিটা (R-L)/2 বামে সরাতে হয়, নইলে
 * মেনু→প্রথম টুল আর শেষ টুল→মাইক দূরত্ব সমান হয় না
 * (মুরাদের স্ক্রিনশটে মাপা: ১৫২ বনাম ১৩৭ — বামে ১৫ বেশি)।
 *
 * R - L = (৬ + মাইক/২) - (৬ + মেনু/২) = (মাইক - মেনু)/২, তাই
 * সরানো = (R-L)/২ = (মাইক - মেনু)/৪। মেনু ১৮dp হলে ৩dp,
 * ২০dp হলে ২.৫dp, ২৩dp হলে ১.৭৫dp।
 */
object ToolbarSymmetry {
    /** টুল-সারির বাম-সরানো (dp): (মাইক আইকন - মেনু আইকন) / ৪। */
    fun shiftDp(menuIconDp: Float, micIconDp: Float = 30f): Float {
        return ((micIconDp - menuIconDp) / 4f).coerceAtLeast(0f)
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
