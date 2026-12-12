package com.murad.nexakeyboard

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.RelativeSizeSpan
import android.text.style.SuperscriptSpan
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
// v2.7.35 (2) — android.widget.Switch import তোলা (কাস্টম লাইন+বল ভিউ)।
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.ArrayDeque

sealed class UiKey {
    data class Char(val def: KeyDef, val weight: Float = 1f) : UiKey()
    // v2.7.51 (4) — ফাঁকা ঘর (ইমোজি গ্রিডের অসম্পূর্ণ সারি):
    // ওজনের খালি ঘর — ইমোজি বামদিকের কলামে থাকে,
    // জাস্টিফাইয়ে ছড়ায় না।
    data class Spacer(val weight: Float = 1f) : UiKey()
    // v2.7.14 (৪) — textSizeSp: শুধু চিহ্নের পেজের ABC/123-এর
    // জন্য — null হলে আগের নিয়ম (SPACE ১৩f, DELETE অক্ষরের
    // সমান, বাকি ১৭f)।
    data class Special(val type: SpecialKey, val label: String, val weight: Float = 1f, val textSizeSp: Float? = null) : UiKey()
}

enum class SpecialKey {
    SHIFT, DELETE, LANG, SYMBOLS, SYMBOLS_PAGE, ABC, EMOJI, SPACE, ENTER, DOT,
    MIC, GRAMMAR, TONE, REWRITE, ASKAI, PASTE, COPY, CUT, UNDO, REDO, SELECT_ALL, CLIPBOARD, PHRASES, SETTINGS, TRANSLATE,
    // v2.7.41 (1) — Mode: AI লেখার মোড (Original / Refine /
    // Professional) কীবোর্ড থেকেই বদলানো — একটা মোড বাটন,
    // চাপলে নিচে মেনু খুলবে (buildModePanel দেখো)।
    MODE,
    // v2.10.14 (4) — এক হাতে চালানো: v2.10.12-এ ফিক্সড "◐" বাটন
    // ছিল; এখন টুলবার আইটেম — More Features প্যানেলে থাকে,
    // ড্র্যাগ করে টুলবারে তোলা যায় (toolbarItemType দেখো)।
    ONE_HANDED,
    // v2.7.18 (৫) — কার-রো বাতিল (বাংলা বটম রো-র "✕" বাটন
    // আর কার-রো-র প্রথম সেল — খালি ব্যঞ্জন — একই কাজ)।
    KAR_CANCEL
}

enum class Mode {
    BANGLA, ENGLISH, SYMBOLS, EMOJI, CLIPBOARD, PHRASES
}

/**
 * NexaKeyboard — version 2.4 (mic permission fix, shorter keyboard,
 * clearer Gemini key UX).
 *
 * The keyboard is now FLAT like Gboard: letter keys are a slightly
 * lighter shade than the background (v2.10.12 — no borders at all),
 * just the letter on the dark (#000000, v2.7.28 — real black) or
 * light (#FAFAFA) background. Only the spacebar (pill, same shade as
 * the letter keys) and the Enter key have a background. Each key also shows a
 * small secondary symbol in its top corner, like Gboard's long-press
 * alternates (tap = main letter, long-press = secondary symbol).
 *
 * Bangla is Gboard's DIRECT Bengali layout: the alphabet in order
 * (অ আ ই ঈ উ ঊ এ ঐ ও ঔ / ক খ গ ঘ ঙ চ ছ জ ঝ ঞ / ট ঠ ড ঢ ণ ত থ দ ধ ন /
 * প ফ ব ভ ম য র ল শ ষ / স হ ড় ঢ় য় ৎ ং ঃ). Shift shows vowel signs,
 * hasanta / conjuncts, numerals and punctuation. There is no Bijoy
 * QWERTY layout any more (removed in v2.5.15 — Murad asked for it
 * to be deleted; only the direct layout remains).
 *
 * Keeps v2.2: icon-only slim toolbar (reorderable/hideable),
 * clipboard preview chip, voice typing + Gemini, Grammar Fix,
 * Tone Change, Quick Phrases, per-language autocorrect, theme
 * editor. No glide typing.
 *
 * Pre-base signs: ি / ে / ৈ are stored BEFORE their consonant in
 * Unicode order, so if one is tapped before its consonant the
 * service holds it as composing text and commits it right after the
 * next consonant (কি = ি then ক, কে = ে then ক). In the direct
 * Gboard layout the signs are usually tapped AFTER the consonant
 * (ক then ি = কি), because Unicode order consonant + sign renders
 * the same way. ো forms naturally: ে + consonant + া = ো.
 * Conjuncts: হসন্ত (্) then consonant (ক্ত = ক + ্ + ত).
 *
 * Undo/Redo limit: a stack of the last 20 edits, each a snapshot of
 * the text before the cursor (up to 500 characters). Text after the
 * cursor is not touched by Undo/Redo.
 */
class NexaKeyboardService : InputMethodService() {

    private var mode = Mode.BANGLA
    private var lastLangMode = Mode.BANGLA
    // v2.7.0 — অ্যাপ সুইচ ধরার জন্য শেষ প্যাকেজের নাম (null =
    // এখনো কোনো অ্যাপে কীবোর্ড খোলা হয়নি)।
    private var lastPackageName: String? = null
    private var shift = false
    // v2.7.4 — অটো-ক্যাপিটাল (শুধু ইংরেজি): বাক্যের শুরুতে Shift
    // যেন চালু দেখায়; autoShiftSuppressed = মুরাদ নিজে Shift
    // চেপে অটো-শিফট অফ করেছেন (পরের অক্ষর বসলে রিসেট হয়)।
    private var autoShiftSuppressed = false
    private var shiftKeyView: View? = null
    // v2.7.8 (৫) — অক্ষরের কি-গুলোর লেবেল-ভিউ + KeyDef-এর
    // রেজিস্ট্রি: কেস বদলাতে সারি না বানিয়ে এই ভিউগুলোর
    // text জায়গাতেই বদলানো হয় (refreshLetterLabelsInPlace)।
    private val letterKeyViews = mutableListOf<Pair<TextView, KeyDef>>()
    // v2.7.31-SHIFT-REWRITE — Shift-এর চেহারার একটাই দাগ
    // (তীর + লেবেল একই মুহূর্তের একই হিসাবে দেখানো হয়েছে
    // কিনা)। আলাদা ক্যাশে (তীরেরটা, লেবেলেরটা) ছিল বলেই দুটো
    // আলাদা মুহূর্তের হিসাব দেখাত — v2.7.29/v2.7.30-এর
    // প্যাচেও দুই দিকের গরমিল গেল না, তাই পুরো মেকানিজম
    // নতুন করে লেখা হলো। null = এখনো দেখানো হয়নি / ভিউ বদলেছে।
    private var lastShiftVisual: ShiftVisual? = null

    private data class ShiftVisual(val active: Boolean, val locked: Boolean, val labelShift: Boolean)
    // v2.7.5 — ক্যাপস লক (Gboard-ধাঁচে): Shift ডাবল-ক্লিকে চালু;
    // lastShiftTapTime = শেষ Shift ট্যাপের সময় (ডাবল-ক্লিক ধরতে,
    // ৩৫০ms-এর ভেতরে দ্বিতীয় ট্যাপ)। shiftIconView = Shift কি-র
    // ভেতরের তীর আইকন (ক্যাপস লকে আলাদা আইকন দেখাতে)।
    private var capsLock = false
    private var lastShiftTapTime = 0L
    private var shiftIconView: ImageView? = null
    // v2.7.5 — ভয়েস ক্যান্সেল (v2.7.6-এ সাজেশন বারের বাটন
    // তুলে দেওয়া হয়েছে — মাইক চেপে ধরলে (লং-প্রেস) ক্যান্সেল
    // হয়); voiceCommitSession = ভয়েস কমিটের সেশন নম্বর —
    // ক্যান্সেল করলে বাড়ে, যাতে ইতিমধ্যে চলা Gemini উত্তরের
    // লেখা আর বসে না।
    private var voiceCommitSession = 0
    private var pendingPreBase: String? = null

    private var darkTheme = true
    private var keyColour = "dark"
    // v2.10.30 — থিম প্রিসেট (White/Grey/Dark, মুরাদ): রঙের
    // মূল উৎস এটাই; darkTheme/keyColour প্রিসেট থেকে derived
    // (Grey-তে darkTheme=true, keyColour="grey")।
    private var themePresetName = "Dark"
    private var keyShape = "rounded"
    // v2.10.35 — Key style: "grey" (ডিফল্ট) | "outline"
    private var keyStyle = "grey"
    private var keyHeightDp = 58
    // v2.7.43 (4) — সারির উপর-নিচের ফাঁকা: সব কি-র
    // LayoutParams আর সব উচ্চতার হিসাব এই একটা মানই
    // ব্যবহার করে।
    // v2.10.32 — মুরাদ: ডানে-বামে (২+২=৪dp) আর উপরে-নিচে
    // ফাঁক সমান হবে। তাই ১→২dp (উপর-নিচেও ২+২=৪dp);
    // কীবোর্ডের মোট উচ্চতা ঠিক রাখতে keyHeightDp ২dp
    // কমানো হয়েছে (সারির মোট = কি + ২×মার্জিন অপরিবর্তিত)।
    private val keyVerticalMarginDp = 2
    // v2.10.14 (1) — স্পেসবার পিলের উচ্চতা: কি-র উচ্চতার
    // ১০০% (ডিফল্ট সাইজ — v2.7.42-এর ~৬৫% চিকন পিল তোলা
    // হলো: v2.10.12-এর কি-শেডিংয়ের পরে চিকন স্পেসবার
    // আরও চিকন দেখাত)। নিচের সারির বাটনের bottom-align-ও
    // এই একই মান থেকে হিসাব হয় — দুটো জায়গায় আলাদা
    // সংখ্যা লিখলে আবার গরমিল হবে।
    // v2.10.28 — মানটা আসলে 0.8f রয়ে গিয়েছিল (কমেন্টে
    // ১০০% লেখা থাকলেও); সব কি-তে শেডিং আসার পর মুরাদ
    // ধরলেন স্পেসবার অন্য বাটনের চেয়ে চিকন। এখন সত্যিই
    // 1.0f — শেডিং পুরো উচ্চতা, দুই লেআউটেই। শুধু
    // শেডিংটাই বদলেছে, ওজন/লেখা/অবস্থান আগের মতোই।
    private val spacePillHeightFraction = 1.0f
    private var keyFontSizeSp = 26f
    // v2.7.47 (3) — বাংলা স্বরবর্ণের ভিজ্যুয়াল সাইজ ব্যঞ্জনবর্ণের
    // সমান: একই sp-তেও স্বরবর্ণের গ্লিফ ~২১% লম্বা আর ~৩৮% বেশি
    // v2.7.49 (5) — স্বরবর্ণ = ব্যঞ্জনবর্ণ সেম ফন্ট সাইজ
    // (মুরাদ, ১৪:১৬ — "স্বরবর্ণকে ব্যঞ্জনবর্ণের সেম ফন্ট
    // সাইজ দাও")। ০.৮৫× তোলা হলো — দুটোই keyFontSizeSp
    // (২৬sp)। একই সাইজে স্বরবর্ণের গ্লিফ দেখতে একটু বড়
    // লাগতে পারে (ফন্টের স্বভাব) — মুরাদ ফোনে দেখে বিচার
    // করবেন। ২২f সেন্টিনেলের সাথে সংঘর্ষ নেই।
    private fun banglaVowelTextSizeSp(): Float = keyFontSizeSp
    private var autocorrectBangla = false
    private var autocorrectEnglish = true
    private var toolbarOrder = SettingsStore.DEFAULT_TOOLBAR_ORDER
    // v2.5.17 — টুলবার মেনু প্যানেল (Gboard-এর মতো): বাম কোণের
    // গ্রিড বাটনে ক্লিক করলে খোলে; ড্র্যাগ-ড্রপে ফিচার সাজানো যায়।
    private var toolbarPanelView: View? = null
    // v2.7.1 — ফিচার প্যানেল খোলা আছে কিনা (rebuild-এও থাকে,
    // যাতে প্যানেল খোলা থাকলে অক্ষরের সারি লুকানো থাকে)।
    private var toolbarPanelOpen = false
    // v2.7.41 (1) — Mode মেনু প্যানেল (Original / Refine /
    // Professional — টুলবার প্যানেলের মতোই অক্ষরের সারির
    // জায়গায় খোলে; দুটো প্যানেল একসাথে কখনো খোলে না)।
    private var modePanelView: View? = null
    // v2.7.47 (1) — Mode সিলেক্টেড লেখার টাইপিং অ্যানিমেশন:
    // মোডে ক্লিক করলে "<mode> mode selected" অক্ষরে অক্ষরে টাইপ
    // হয়ে আসে (typewriter, ৪৫ms/অক্ষর)। টার্গেট + কতটা দেখানো
    // হয়েছে + চলছে কিনা — ফিল্ডে থাকে, তাই প্যানেল নতুন করে
    // বানালেও (refreshKeyboard) অ্যানিমেশন ঠিক জায়গা থেকে চলে।
    private var modeSelectedView: TextView? = null
    private var modeTypewriterTarget = ""
    private var modeTypewriterCount = 0
    private var modeTypewriterRunning = false
    private val modeTypewriterHandler = Handler(Looper.getMainLooper())
    private val modeTypewriterRunnable = Runnable { tickModeTypewriter() }
    private var modePanelOpen = false
    // v2.7.1 — অক্ষর/প্যাডের সারিগুলোর কন্টেইনার (প্যানেল খোলা
    // থাকলে লুকিয়ে যায়)।
    private var rowsContainerView: View? = null
    // v2.5.18 — long-press পপআপ (Gboard-এর মতো): কি চেপে ধরলে
    // alt চিহ্ন বড় করে দেখায়; সিলেক্ট করলে টাইপ হয়।
    private var altPopup: PopupWindow? = null
    // v2.7.0 — glide-select state for the alt popup: the item views
    // and their alt strings, plus the currently highlighted index
    // (-1 = the finger is on no item).
    private var altPopupItemViews: List<TextView> = emptyList()
    private var altPopupAlts: List<String> = emptyList()
    private var altPopupHighlighted: Int = -1
    // v2.7.28 (৪) — slide-off-to-cancel: পপআপ খুলে আঙুল
    // কোনো আইটেমের উপরে উঠেছিল কি না — উঠে বাইরে গেলে
    // হাইলাইট মুছে যাবে (ক্যানসেল); না উঠলে শুরুর
    // সিলেকশন (ডটে ",") টিকে থাকে (হোল্ড-ছাড়া = ",")।
    private var altPopupGlideWasInside: Boolean = false
    private var toolbarView: LinearLayout? = null
    // v2.7.30 (১) — কীবোর্ডের উপরের নোটিশ: সাধারণ Toast
    // স্ক্রিনের নিচে আসে আর IME উইন্ডোর নিচে চাপা পড়ে বলে
    // কখনো দেখা যেত না (সেভের নোটিশ, আপডেটের নোটিশ — সব)।
    // তাই toast() এখন IME উইন্ডোর ভেতরে ছোট ভাসমান ব্যানার
    // দেখায় — কীবোর্ডের ঠিক উপরে, ২ সেকেন্ড পর নিজে মিলিয়ে
    // যায়। টাচ/ফোকাস নেয় না, টাইপিং আটকায় না।
    private var noticePopup: PopupWindow? = null
    private var noticeDismissRunnable: Runnable? = null
    private var pendingNoticeMsg: String? = null
    private var noticeRetryCount: Int = 0
    // v2.5.17 — নম্বর মোডের পেজ: 0 = নম্বর প্যাড, 1 = চিহ্নের পেজ।
    private var symbolsPage = 0
    // v2.7.11 (৪) — আগের ফিল্ডটা শুধু-নম্বরের ছিল বলে প্যাড
    // অটো-খুলেছিল কিনা (টেক্সট ফিল্ডে ফিরলে অক্ষরে ফেরাতে)।
    private var numericPadAutoOpened = false
    private var showNumberRow = true
    // v2.7.17 — কি-র উপরে ছোট বিকল্প চিহ্ন দেখাবে কি না (ডিফল্ট: বন্ধ)।
    private var showKeyAlts = false
    // v2.5.20 — লেআউট-বদলানো সেটিংসের fingerprint: onStartInputView-এ
    // সেটিং বদলেছে কি না মিলিয়ে দেখা হয়; বদলে থাকলে ভিউ আবার বানানো হয়।
    private var lastBuiltLayoutFingerprint: String? = null
    // v2.7.20 (4) — chooser subtype changed while the view was
    // hidden (onCurrentInputMethodSubtypeChanged cannot refresh
    // then): force a rebuild on the next onStartInputView.
    private var subtypeChangedWhileHidden = false
    // v2.7.20 (5) — screen-off receiver: stop the mic when the
    // screen turns off / locks (ACTION_SCREEN_OFF never arrives
    // via a manifest receiver — must be registered at runtime).
    private var screenOffReceiver: BroadcastReceiver? = null

    private val suggestionViews = mutableListOf<TextView>()
    /** v2.7.13 (২) — সাজেশন কলামগুলোর মাঝের ডিভাইডার লাইন। */
    private val suggestionDividers = mutableListOf<View>()
    private var clipboardChipView: View? = null
    // v2.7.8 (৬/৭) — চিপ এখন হরাইজন্টাল LinearLayout
    // (ImageView + TextView): আইকন আর লেখা লাগোয়া, একসাথে
    // মাঝখানে; লেখাটা বোল্ড। TextView-টা আলাদা ফিল্ডে।
    private var clipboardChipTextView: TextView? = null
    // v2.7.32 (1) - ক্লিপবোর্ড শুধু বদলালেই আবার পড়ো: updateClipboardChip()
    // প্রতিটা updateSuggestions()-এ primaryClip পড়ত (IPC) — এখন
    // clipboardChipDirty না হলে পড়া হয় না।
    private var clipboardChipDirty = true
    private var clipboardFullText: String? = null
    // v2.7.7 — ইউনিফায়েড স্ট্রিপের ভিউ (৩/৪/৫/৬): টুলবারের
    // মাঝের কন্টেইনার — অবস্থা অনুযায়ী এতে ওয়ার্ড সাজেশন,
    // ভয়েস স্ট্যাটাস ("এখনই বলুন"/"লেখা হচ্ছে"), বা কপি-চিপ
    // দেখায়; মেনু অবস্থায় লুকানো থাকে। সাজেশন স্ট্রিপের
    // আলাদা ভিউ আর নেই (৬ নম্বর) — suggestionStripView তোলা।
    private var toolbarCenterView: LinearLayout? = null
    // v2.10.10 — মাঝের টুলের ওভারলে সারি (টুলবারের উপরে
    // বসে, toolbarFrame-এর সন্তান); updateStripState-এ
    // টুলগুলোর সাথে লুকায়/দেখায়, ড্র্যাগ-হিসেবে x-অফসেট দেয়।
    private var toolbarToolsRowView: View? = null
    private var suggestionsContainerView: LinearLayout? = null
    // v2.7.35 (6) — ভয়েস স্ট্যাটাস লেখার ভিউ (center-এ,
    // "এখনই বলুন"/"লেখা হচ্ছে") — পুরনো Cancel ইউনিট
    // (voiceStatusView, মাইকের বামের বাটন) তোলা হলো।
    private var voiceStatusTextView: TextView? = null
    private var menuButtonView: ImageButton? = null
    // v2.7.21 (4) — ডট অ্যানিমেশন তোলা হয়েছিল; v2.10.13-এ
    // স্ট্যাটাস লেখার ডট ফিরল (voiceDotsRunnable) — handler
    // এখন voiceNoInputRunnable, runPendingRefreshes আর এই
    // ডট-টিকের জন্য থাকে।
    private var voiceDotsHandler = Handler(Looper.getMainLooper())
    // v2.7.8 (৮) — নীরব সেশনে টুলবারের স্ট্রিপে সংক্ষিপ্ত
    // সময় "কোন ভয়েস ইনপুট পাওয়া যায়নি" দেখানো (টোস্ট নয় —
    // মুরাদ ০৯:২৪-এ পরিষ্কার করেছেন)।
    private var voiceNoInputActive = false
    private var voiceNoInputRunnable: Runnable? = null
    // v2.10.13 — ভয়েস স্ট্যাটাসের ডট অ্যানিমেশন (মুরাদ, 10 Dec 2026):
    // "এখনই বলুন"/"লেখা হচ্ছে"-র পরে তিন ডট, ১→২→৩→২→১ চক্রে
    // বাড়ে-কমে (~৪৫০ms প্রতি ধাপে) — ভয়েস সেশন চলাকালীন।
    // মাইকের পালস অ্যানিমেশন যেমন আছে তেমনই থাকে।
    private var voiceDotsRunnable: Runnable? = null
    private var voiceDotsIndex = 0
    // v2.7.9 (৬) — "কোন ভয়েস ইনপুট পাওয়া যায়নি" শুধু
    // মাইক চেপে নীরব থাকলেই আসবে — গেট ফ্ল্যাগ: মাইক চাপলেই
    // সেট হয়, দেখানোর পর/ক্যান্সেলে/ফিল্ড বদলে মুছে যায়।
    // (v2.7.8-এ গেট ছিল না বলে onFinishInputView থেকে থামার
    // ফ্লো (commitVoiceBuffer, খালি বাফার) প্রতিবার ফিল্ড
    // বদলে লেখাটা দেখাত — মাইক না চাপলেও।)
    private var voiceNoInputAllowed = false
    // v2.7.22 (2) — ভয়েস সেশনের শুরু (uptimeMillis) আর চূড়ান্ত
    // ফলাফল-ফ্ল্যাগ: খুব ছোট সেশন (<800ms) চেনা — মাইকে
    // ডাবল-ক্লিক/ট্যাপ-ক্যানসেলে partial-থেকে জমা ভুল লেখা
    // যাতে না বসে।
    // v2.7.9 (৫) — ডিকশনারি: সেভ করা শর্টকাট → শব্দ।
    // v2.7.42 (1c-ii) — isInAnyDictionary-এর O(1) সেট:
    // শব্দ+শর্টকাট ছোট হাতে — অ্যাসাইন হলেই নতুন করে বানানো হয়।
    private var dictWordsSet: Set<String> = emptySet()
    private var dictionaryEntries: List<SettingsStore.DictionaryEntry> = emptyList()
        set(value) {
            field = value
            dictWordsSet = value.flatMap { listOf(it.word.lowercase(), it.shortcut.lowercase()) }.toSet()
        }

    // v2.7.10 (১) — প্রেডিক্টিভ কি-টার্গেট: কি-ভিউ → KeyDef
    // (nearestKeyInRow-এ বুস্ট লাগাতে); চলতি ওয়ার্ডের জন্য
    // হিসাব করা ফ্যাক্টর (অক্ষর → দূরত্ব-গুণক)।
    private val keyViewDefs = mutableMapOf<View, KeyDef>()
    private var predictiveFactors: Map<String, Float> = emptyMap()

    private var dictionaryExpansion: String? = null
    // v2.7.20 (3) — Learned Dictionary (CleverType-style):
    // tapping a "-marked save candidate saves the whole token
    // (email/phone/address); typing a prefix later suggests
    // the whole saved entry. suggestionSlots = the 3 strip
    // slots' real values + kinds (what a tap does).
    // v2.7.42 (1c-ii) — Learned Dictionary-এর O(1) সেট (ছোট হাতে)।
    private var learnedDictWordsSet: Set<String> = emptySet()
    private var learnedDictionaryEntries: List<String> = emptyList()
        set(value) {
            field = value
            learnedDictWordsSet = value.map { it.lowercase() }.toSet()
        }
    // v2.7.50 (7) — ইমোজি ক্যাটাগরি: বর্তমানে বাছা ক্যাটাগরির সূচক।
    private var emojiCategory = 0
    // v2.7.62 (3) — একটানা স্ক্রলে ট্যাব-ট্যাপ/রিবিল্ডে ফিরতে
    // হবে যে ক্যাটাগরিতে: ট্যাপ/স্ক্রলে বর্তমান ক্যাটাগরি এখানে
    // থাকে; addEmojiRows বিল্ডের পর এখানে স্ক্রল করে
    // (post-scroll), তারপর -1 (consume)। পুরনো
    // emojiOpenAtBottom (overscroll ট্যাব-বদল) তোলা হলো —
    // নতুন স্ক্রলে ওটার দরকার নেই।
    // v2.7.62-EMOJI-SCROLL-TARGET
    private var emojiScrollToCategory = -1
    private enum class SuggestionSlotKind { NORMAL, LEARNED, DICT, EMOJI }
    private data class SuggestionSlot(val display: String, val value: String, val kind: SuggestionSlotKind)
    private var suggestionSlots: List<SuggestionSlot> = emptyList()
    // v2.7.42 (1c-i) — সাজেশন গণনা ব্যাকগ্রাউন্ড থ্রেডে
    // (টাইপিং কখনো অপেক্ষা করে না): generation counter —
    // পুরনো গণনার ফল এলে ফেলে দেওয়া হয়।
    private var suggestionGen = 0
    private var suggestionBgThread: HandlerThread? = null
    private var suggestionBgHandler: Handler? = null
    // v2.7.35 (6) — voiceStatusWordView/voiceCrossView তোলা
    // (Cancel ইউনিটের সাথে — স্ট্যাটাস লেখা এখন
    // voiceStatusTextView, center-এ)।
    // v2.7.24 (১) — no-input মেসেজের সেন্টার-ভিউ (center-এ):
    // এক লাইনে, মাঝখানে, 16sp — ভয়েস ইউনিটে নয়।
    private var voiceNoInputView: TextView? = null
    // v2.7.24 (২) — ডিকশনারি এন্ট্রির সেন্টার-ভিউ (center-এ)
    // + এখন যে ডিকশনারি স্লটটা দেখাচ্ছে (না থাকলে null)।
    private var dictCenterView: TextView? = null
    private var dictCenterSlot: SuggestionSlot? = null
    // v2.7.9 (১) — টাচ চলছে কিনা: ডাউন থাকা pointer-দের id
    // (খালি না থাকলে rebuild স্থগিত থাকে); ফাঁকায় পড়া
    // টাচের pointerId → টার্গেট কি।
    private val activeTouchPointers = mutableSetOf<Int>()
    private val gapTouchTargets = mutableMapOf<Int, View>()
    private var pendingRowRefresh = false
    private var pendingKeyboardRefresh = false
    // v2.7.42 (1a) — DOWN-কমিটের স্লাইড-গার্ড: যে pointer-এ
    // DOWN-কমিট হয়ে গেছে, তার id এখানে থাকে — স্লাইডে
    // নতুন কি-তে DOWN এলে আর কমিট হবে না (প্রথম কি-ই বসবে,
    // Gboard-ধাঁচে); UP/CANCEL-এ id সরে যায়।
    private val downCommitBlockedPointers = mutableSetOf<Int>()
    // v2.7.42 (1b) — কার-রো শুধু ১ম সারির রিফ্রেশ স্থগিত
    // থাকলে (আঙুল ডাউন) পরে চালাতে এই ফ্ল্যাগ।
    private var pendingKarRowRefresh = false
    // v2.7.42 (1c-iii) — Undo-র ফিল্ড-মিরর: কার্সরের আগের
    // লেখা (সর্বোচ্চ ৫০০ অক্ষর) স্থানীয়ভাবে ধরা থাকে —
    // pushUndoSnapshot আর প্রতি কি-স্ট্রোকে IPC পড়বে না।
    // null = অজানা (পরের pushUndoSnapshot IPC পড়ে বসাবে)।
    private var fieldTextMirror: String? = null
    // v2.7.14 (২) — পেস্টের দাগ persisted-ও রাখো: শুধু মেমরিতে
    // থাকলে অ্যাপ বন্ধ করে খুললে চিপ আবার আসত। সেটার
    // (setter) দিয়ে প্রতিটা অ্যাসাইনমেন্টই সেভ হয়।
    private var lastPastedClipboardText: String? = null
        set(value) {
            field = value
            SettingsStore.setLastPastedClipboard(this, value)
        }
    // v2.7.0 — Gboard-style clipboard panel state: edit mode (shows
    // Pin/Delete on each card) and the last deleted item, so its
    // "1 item deleted / Undo" bar can put it back.
    private var clipboardEditMode = false
    private var deletedClipboardItem: SettingsStore.ClipboardItem? = null
    private var deletedClipboardIndex = -1
    // v2.7.7 (১১) — প্যানেল থেকে হিস্ট্রি ক্লিয়ার করলে মুছে
    // ফেলা (আনপিন করা) আইটেমগুলো index-সহ থাকে, যাতে Undo
    // বারে ফেরানো যায়। (১৪) — কীবোর্ড সত্যিই লুকিয়ে আবার
    // দেখা দিলে হোম ভিউতে ফেরার ফ্ল্যাগ।
    private var clearedClipboardItems: List<Pair<Int, SettingsStore.ClipboardItem>>? = null
    // v2.7.10 (7) — Clear/ম্যানুয়াল ডিলিটের পর সিস্টেম ক্লিপবোর্ডে
    // থাকা লেখাটা প্যানেল বানানোর সময় আবার হিস্ট্রিতে ফিরে আসত
    // (addClipboardRows-এর pick-up) — তাই মুছে ফেলা লেখাগুলো
    // এখানে রেখে pick-up থেকে বাদ দেওয়া হয়; নতুন করে একই
    // লেখা কপি করলে লিসনার সেটা এখান থেকে সরিয়ে দেয়।
    private val clipboardReAddSuppressed = mutableSetOf<String>()
    private var inputViewWasFinished = false
    // v2.7.18 (৫) — কার-রো: ব্যঞ্জন টাইপের পর উপরের সারি
    // সেই ব্যঞ্জনের কার-রূপ হয় (karRowConsonant-এ সেই
    // ব্যঞ্জন); কার চাপলে/বাতিল করলে সারি আবার স্বরবর্ণে
    // ফেরে। karDismissedOnce = বাতিলের পরের একটা স্বরবর্ণ
    // পূর্ণ বসবে (ক + ই = কই) — one-shot ফ্ল্যাগ।
    private var karRowConsonant: String? = null
    private var karDismissedOnce = false
    // v2.7.18 — স্ট্রিপ নিয়ম: টাইপ শুরু হলে স্ট্রিপ
    // সাজেশন অবস্থায় থাকে; টুলবার ফেরে শুধু স্পেসবার
    // চাপলে ("."-র পরও মেনু নিজে থেকে ফেরে না)।
    private var stripTypingActive = false
    // v2.7.26 (L1) — latch: একবার জোর করে মেনুতে ফিরলে
    // (ট্যাপ/অপঠনযোগ্য ফিল্ড) নতুন অক্ষর না টাইপ করা
    // পর্যন্ত updateSuggestions আর সাজেশন ফিরিয়ে আনতে
    // পারবে না — MENUS↔SUGGESTIONS দোলা (ব্লিংক) অসম্ভব হবে।
    private var stripLatchedToMenus = false
    // ---------- v2.10.12 (5–14) state ----------
    // (5/6) ডাবল-স্পেস (10): শেষ স্পেসের সময় + সেটা একা ছিল কিনা।
    private var lastSpaceCommitMs = 0L
    private var lastSpaceWasSingle = false
    // (8) এক হাতে চালানো: 0 = ফুল-উইডথ, -1 = কীবোর্ড বামে,
    // +1 = কীবোর্ড ডানে (ফাঁকা স্ট্রিপ উল্টো পাশে)।
    private var oneHandedSide = 0
    // (9) স্পেসবার-স্লাইড কার্সর: makeKeyView-র স্পেসবার-শাখার
    // স্থানীয় ভেরিয়েবলে থাকে (এখানে নয়) — সার্ভিস-স্তরের
    // হেলপার moveCursorBy() নিচে (গ্লাইড হেলপারের পাশে)।
    // (11) ইমোজি সার্চ: চালু কিনা + চলতি কোয়েরি (খালি = সব)।
    private var emojiSearchActive = false
    private var emojiSearchQuery = ""
    // (14) গ্লাইড টাইপিং (শুধু ইংরেজি): চলতি স্ট্রোকের pointer,
    // পেরোনো অক্ষর (পরপর ডুপ্লিকেট ছাড়া), DOWN-এ কমিট হয়েছিল
    // কিনা, আর স্ট্রোকের শুরুতে শিফট ছিল কিনা।
    private var glidePointerId = -1
    private val glidePath = mutableListOf<String>()
    private var glideFirstCommitted = false
    private var glideStartShifted = false
    // v2.10.18 (4) — জ্যামিতিক ডিকোডার: স্ট্রোকের কাঁচা পয়েন্ট
    // (স্ক্রিন কোঅর্ডিনেট) + ইংরেজি অক্ষরের কি-কেন্দ্র + এক
    // কি-প্রস্থ (দূরত্বের একক)। কি-লেবেলের পথে মাঝের অক্ষর
    // ছুটে গেলেও (যেমন "should"-এ 'l') শব্দ মিলবে।
    private val glidePoints = mutableListOf<Pair<Float, Float>>()
    private var glideKeyCenters: Map<Char, Pair<Float, Float>> = emptyMap()
    private var glideKeyWidthPx: Float = 0f
    // v2.10.18 (4) — গ্লাইড ট্রেইল: আঙুলের পথে লেজের মতো
    // দাগ (Gboard-ধাঁচে) — পপআপে আঁকা হয়, টাচ নেয় না।
    private var glideTrailPopup: PopupWindow? = null
    private var glideTrailView: GlideTrailView? = null
    // v2.10.18 (4) — plain লিসনারে DOWN-কমিট বাদ দেওয়া
    // গ্লাইড (প্রথম অক্ষর ফিল্ডে বসে থাকবে না)।
    private var plainGlideDeferred = false
    // v2.10.23 (4) — এই ট্যাপের DOWN-এ অক্ষর বসেছে কিনা:
    // DOWN-কমিট বাদ পড়লে (pointer id ব্লকড) UP-এ বসবে।
    private var plainDownCommitted = false
    // v2.5.15 — নতুন কপি সাথে সাথে সাজেশন বারে: ক্লিপবোর্ডের বদল
    // নিজে থেকে শুনে চিপ refresh করা হয়।
    // v2.10.30 — মুরাদের নতুন নিয়ম (১১ ডিসেম্বর ২০২৬):
    // নতুন কপি হলেই পেস্টের দাগ মুছবে — হুবহু একই লেখা
    // আবার কপি করলেও চিপ আবার দেখাবে। (v2.10.18-এর উল্টো
    // নিয়ম বাতিল।) নিজের পেস্ট ক্লিপবোর্ড বদলায় না, তাই
    // পেস্টের পর চিপ ঝলক দেয় না; নিজের Copy/Cut-এ কপি
    // হলে চিপ আসে — সেটাই চাওয়া (অন্য জায়গায় পেস্টের জন্য)।
    private val clipboardListener =
        ClipboardManager.OnPrimaryClipChangedListener {
            val newClipText = try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
            } catch (e: Exception) {
                null
            }
            // v2.10.30 — যেকোনো নতুন কপিতেই দাগ মোছো
            // (persisted দাগও setter দিয়ে মুছে যায়)।
            lastPastedClipboardText = null
            clipboardChipDirty = true
            // v2.7.0 — THE FIX for "copies don't stay": the old
            // listener never SAVED the new clip — history was only
            // written when the clipboard panel opened or a paste
            // happened, so a copy made while the panel was closed
            // (or a panel-open read that failed) was lost for good.
            // Save it here, the moment it is copied, into the
            // persistent history (SharedPreferences).
            if (SettingsStore.isClipboardEnabled(this)) {
                val text = newClipText
                if (!text.isNullOrBlank()) {
                    // v2.7.10 (7) — নতুন করে কপি করা লেখা আবার
                    // হিস্ট্রিতে আসবে (Clear/ডিলিটের suppression তুলে নাও)।
                    clipboardReAddSuppressed.remove(text)
                    SettingsStore.addClipboardItem(this, text)
                }
            }
            // If the clipboard panel is open right now, rebuild it so
            // the new copy shows at once; otherwise just refresh the
            // suggestion-bar chip (updateSuggestions does nothing
            // when there is no input view / chip is null).
            if (mode == Mode.CLIPBOARD) refreshKeyboard() else updateSuggestions()
        }
    /** v2.5.11 — বলা কথা আর কোথাও দেখানো হয় না; মাইক শুধু
     *  শোনে, থামলে ঠিক করা লেখা একবারে বসে। v2.7.3 — শোনা/
     *  লেখার অবস্থা আর সাজেশন বারে লেখা ("Listening…",
     *  "Writing…", "AI is fixing…") দিয়ে দেখানো হয় না —
     *  center-এ "এখনই বলুন"/"লেখা হচ্ছে" লেখা দেখায়
     *  (micAnimState দেখো, v2.7.35 (6))। */
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    // v2.7.58 — ফাইল-ভিত্তিক ভয়েস: মাইক টগল; শোনা = পুরো
    // ভয়েস ফাইলে রেকর্ড করে Gemini REST-এ পাঠানো (Live
    // স্ট্রিম নেই)। isVoiceListening সত্যি থাকলে রেকর্ড
    // চলছে বা প্রসেসিং চলছে।
    private var isVoiceListening = false
    // v2.7.58 — ফাইল ট্রান্সক্রিপশনের কমিট বাফার: ফাইলের
    // কাঁচা লেখা (একটাই এন্ট্রি) এখানে বসে, তারপর
    // commitVoiceBuffer আগের মতোই মোডের প্রম্পটে refine
    // করে ফিল্ডে বসায়।
    private val voiceSegments = mutableListOf<String>()
    // v2.7.58 — ফাইল-ভিত্তিক ভয়েস রেকর্ডার
    // (VoiceFileRecorder দেখো)।
    private var voiceFileRecorder: VoiceFileRecorder? = null
    // v2.8.9 (6c) — বলার সময় চাঙ্কে ট্রান্সক্রাইব: রেকর্ড
    // চলাকালীন ~১০ সেকেন্ডের অডিও জমলেই (বিরতিতে কেটে)
    // Gemini-তে পাঠানো হয় — থামার পর শুধু শেষটুকু + রিফাইন
    // বাকি থাকে। ফাইলই সত্যের উৎস; কোনো চাঙ্ক ফেল করলে
    // থামার সময় পুরো ফাইল দিয়ে ট্রান্সক্রাইব হয় (ফলব্যাক)।
    private val voiceChunkTexts = mutableListOf<String?>()
    private var voiceChunkSentBytes = 0L
    @Volatile private var voiceChunkFailed = false
    private val voiceChunkPollRunnable = Runnable { pollVoiceChunk() }
    // v2.7.58 — ফাইল প্রসেসিং চলছে (২য় মাইক চাপের পর থেকে
    // কমিট/নো-ইনপুট পর্যন্ত): এই সময় স্ট্রিপ VOICE-এ
    // থাকে ("লেখা হচ্ছে"), মাইক চাপ উপেক্ষা হয়, ☰→✕
    // ক্যানসেল করে। v2.7.57-এর টগল বাগ (২য় চাপে
    // টুলবার ফেরা) এই ফ্ল্যাগেই ঠেকে — প্রসেসিং অবস্থা
    // এখন সার্ভিসের নিজের, Live-এর async কলব্যাকের
    // উপর নির্ভর করে না।
    private var voiceFileProcessing = false
    // v2.9.0 — Gemini Live লাইভ ট্রান্সক্রিপশন: বলার সময়ই
    // লেখা আসে (interim/final), থামার পর আর অপেক্ষা নেই।
    // Live ফেল করলে ফাইল-পথ (v2.8.9) ফলব্যাক — ফাইলই
    // সত্যের উৎস, তাই কোনো শব্দ হারাতে পারে না।
    private var liveVoice: GeminiLiveVoice? = null
    private var liveVoiceActive = false
    private var liveVoiceFailed = false
    // v2.9.3 — Live কখনো READY হয়েছে কিনা (onReady এসেছে):
    // না হলে থামার সময় waitForLiveFinal বাদ — Live কানেক্টে
    // আটকে থাকলে ৫ সেকেন্ড অপেক্ষা শুধু দেরি বাড়ায়।
    @Volatile private var liveReadySeen = false
    private var voiceLiveText: String? = null
    // v2.9.6 — SVW-র on-device প্রিভিউ (DraftRecognizer): লাইভ
    // মাইকের একই PCM পাইপ দিয়ে ফোনের SpeechRecognizer-কে
    // খাওয়ানো হয় — বলার সময়ই স্ট্রিপে লেখা ওঠে (সার্ভারের
    // অপেক্ষা নেই)। Live partial থাকলে সেটা, না থাকলে প্রিভিউ
    // — যেটা লম্বা সেটা দেখাবে (SVW-র নিয়ম)।
    // v2.9.7 — প্রিভিউ শুধু দেখানোর জন্য (SVW es0) — কমিটের
    // উৎস নয় (v2.9.6-এ প্রিভিউ কমিট করায় বাক্য হারিয়েছে)।
    private var draftRecognizer: DraftRecognizer? = null
    private var voicePreviewText: String? = null
    // v2.9.1 — Live ফেলের বাংলা কারণ (স্ট্রিপে দেখায়):
    // liveFailReasonBn(code) থেকে আসে; null = ফেল হয়নি।
    private var liveFailReason: String? = null
    private var liveStopLatch: java.util.concurrent.CountDownLatch? = null
    private var liveStopResult: String? = null
    private var liveStopFailed = false
    private var liveStopCompleted = false
    // v2.7.58 — main-থ্রেড হ্যান্ডলার (রেকর্ড-স্টপের পরের
    // UI আপডেট পোস্ট করতে)।
    private val voiceFileHandler = Handler(Looper.getMainLooper())
    private var micButtonView: ImageButton? = null
    // v2.7.3 — মাইক বাটনের অ্যানিমেশন (স্ট্যাটাস লেখার বদলে):
    // micAnimState 0 = বন্ধ, 1 = শুনছে (লাল মাইক, ধীর পালস),
    // 2 = লিখছে/প্রসেসিং (v2.10.26 — সাদা/ধূসর পালসের বদলে
    // মাইকের জায়গায় মোটা স্পিনার, মুরাদের নির্দেশ)। থামলে
    // বন্ধ হয়ে বাটন আগের মতো স্থির থাকে।
    // v2.7.23 (৩) — v2.7.21-এ তোলা পালস/দোলা ফিরছে (মুরাদের
    // কথায়); ডট অ্যানিমেশন ফিরছে না (তোলাই থাকবে)।
    private var micAnimator: ObjectAnimator? = null
    private var micAnimState = 0
    // v2.10.26 — প্রসেসিং স্পিনার (micAnimState 2-তে মাইক
    // আইকনের বদলে বসে; updateMicIcon দেখো)।
    private var micSpinner: ThickSpinnerDrawable? = null
    // v2.7.37 (7) — প্যানেল ড্র্যাগের ইনসারশন গাইড (দাঁড়ির মতো
    // খাড়া দাগ) আর ভাসমান টুল: ইন্ডিকেটর ভিউ + শেষ দেখানো
    // টার্গেট (একই জায়গায় বারবার লেআউট না করতে)।
    private var panelDragIndicatorView: View? = null
    private var panelDragLastTarget: Int? = null
    // v2.10.9 (6) — টুলবার ড্র্যাগের ইনসারশন গাইড: প্যানেলের
    // মতোই (panelDragIndicatorView দেখো) — টুলবারের ওপরে
    // ভাসমান খাড়া দাগ + শেষ দেখানো টার্গেট।
    private var toolbarDragIndicatorView: View? = null
    private var toolbarDragLastTarget: Int? = null
    // v2.7.37 (7) — প্যানেল গ্রিডের কলাম সংখ্যা (featureGrid-এও
    // এই মানই — ৫ কলাম, v2.7.36 (3))।
    private val PANEL_GRID_COLUMNS = 5
    // v2.7.4 — AI বাটনের busy ইন্ডিকেটর (Rewrite/Ask AI/Grammar/
    // Tone): চাপার পর Gemini উত্তর দেওয়া পর্যন্ত বাটনটাই পালস
    // করে; aiBusyKey rebuild-এও অ্যানিমেশন চালু রাখে।
    private var aiBusyAnimator: ObjectAnimator? = null
    private var aiBusyKey: SpecialKey? = null
    private val toolbarButtonViews = mutableMapOf<String, View>()
    // v2.7.58 — ফাইল ভয়েস: ২য় মাইক চাপে voiceStopping সত্যি
    // হয় (রেকর্ড থামছে + প্রসেসিং চলছে); ট্রান্সক্রিপশন
    // এলে বা ব্যর্থ হলে মিথ্যা হয়। ২য় চাপের পর আবার মাইক
    // চাপলে (প্রসেসিং চলছে) কিছু হয় না — এই গার্ডই
    // সেটা ঠেকায়।
    private var voiceStopping = false
    // v2.7.10 (7) — "History cleared / Undo" বার ৫ সেকেন্ডে নিজে
    // নিজে যাওয়ার টাইমার (আগে dismiss ছিল না বলে বার থেকে যেত)।
    private val clipboardUndoHandler = Handler(Looper.getMainLooper())
    private var clipboardUndoDismissRunnable: Runnable? = null

    override fun onCreate() {
        // v2.5.4-diag — সার্ভিসের ক্র্যাশও যাতে CrashActivity
        // দেখাতে পারে, সেজন্য সার্ভিস চালুর শুরুতেই হ্যান্ডলার।
        CrashHandler.install(this)
        super.onCreate()
        // v2.7.42 (1c-i) — সাজেশন গণনার ব্যাকগ্রাউন্ড থ্রেড।
        suggestionBgThread = HandlerThread("suggestion-bg").also { it.start() }
        suggestionBgHandler = Handler(suggestionBgThread!!.looper)
        // v2.5.15 — ক্লিপবোর্ডের বদল শোনা: নতুন কিছু কপি করলেই
        // সাজেশন বারের চিপ সাথে সাথে নতুনটা দেখাবে (আগেরটা পেস্ট
        // করুক বা না করুক)।
        (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?.addPrimaryClipChangedListener(clipboardListener)
        // v2.7.20 (5) — screen off / lock cancels voice: the mic
        // only listens while the keyboard floats on screen.
        // ACTION_SCREEN_OFF never arrives via a manifest receiver,
        // so register at runtime; unregister in onDestroy.
        screenOffReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) cancelVoiceTyping()
            }
        }
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        // v2.7.23 (৪) — ফোনের রিসিভার তোলা হলো: READ_PHONE_STATE
        // পারমিশন আর নেই (মুরাদের সিদ্ধান্ত) — পপআপ কলে নিজে
        // ম্যানুয়ালি বন্ধ করবেন, ফুল-স্ক্রিন কলে কীবোর্ড লুকালে
        // v2.7.20-এর onFinishInputView গার্ডেই অটো ক্যানসেল হয়।
        // v2.7.51 (8) — Gemini কী অটো-সুইচ (মুরাদ, ১৫:৫৯):
        // active কী-তে ৪২৯ (কোটা শেষ) এলে GeminiClient পরের
        // সংরক্ষিত কী দিয়ে আবার চেষ্টা করে। provider active
        // কী আগে, বাকিগুলো পরে দেয়; যেই কী চলবে সেটাই active
        // হয় (saveApiKeys-এ persist হয়) — পরের বার আর মরা
        // কী-তে কল যায় না।
        GeminiClient.keyFailoverProvider = {
            val keys = SettingsStore.apiKeys(applicationContext)
            (keys.filter { it.active } + keys.filter { !it.active }).map { it.key }
        }
        GeminiClient.onKeySwitched = { key ->
            val keys = SettingsStore.apiKeys(applicationContext)
            val idx = keys.indexOfFirst { it.key == key }
            if (idx >= 0 && !keys[idx].active) {
                SettingsStore.saveApiKeys(
                    applicationContext,
                    keys.mapIndexed { i, e -> e.copy(active = i == idx) }
                )
            }
        }
        // v2.10.2 — দিনে একবারের লাইসেন্স sync (২৪ ঘণ্টা পার
        // হলে সার্ভার থেকে প্যাকেজ নামাবে; ব্যর্থ হলে কিছুই
        // বদলাবে না)। কীবোর্ড চালু হলেই চেক হয় — অ্যাপ না
        // খুললেও মুরাদের দেওয়া/তোলা প্যাকেজ ২৪ ঘণ্টায় পৌঁছাবে।
        LicenseManager.syncLicenseIfDue(this)
    }

    override fun onCreateInputView(): View {
        loadSettings()
        lastBuiltLayoutFingerprint = currentLayoutFingerprint()
        return buildView()
    }

    /** v2.7.11 (৪) — ফিল্ডটা কি শুধু-নম্বরের? TYPE_CLASS_NUMBER
     *  (দশমিক/সইন ফ্ল্যাগসহ) বা TYPE_CLASS_PHONE। */
    private fun isNumericInputType(info: EditorInfo?): Boolean {
        if (info == null) return false
        return when (info.inputType and EditorInfo.TYPE_MASK_CLASS) {
            EditorInfo.TYPE_CLASS_NUMBER, EditorInfo.TYPE_CLASS_PHONE -> true
            else -> false
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        loadSettings()
        // v2.7.26 (N2) — ভার্সন বদলে থাকলে একবার নোটিশ দেখাও।
        maybeShowUpdateNotice()
        // v2.7.18 (৫) — নতুন ফিল্ডে কার-রো/বাতিল-ফ্ল্যাগ আর
        // স্ট্রিপ-টাইপিং অবস্থা সাফ।
        karRowConsonant = null
        karDismissedOnce = false
        stripTypingActive = false
        // v2.7.20 (4) — subtype sync moved below the resets
        // (see the sync block after numeric handling): no reset
        // may overturn the language picked in the chooser.
        // v2.7.0 — অ্যাপ সুইচে মূল ইংরেজি (ABCD) লেআউটে ফেরা:
        // IME একটাই ইনস্ট্যান্সে সব অ্যাপে চলে, আর mode /
        // lastLangMode এখানে রিসেট হতো না — তাই WhatsApp-এ বাংলা
        // বা নম্বর প্যাড ব্যবহার করে অন্য অ্যাপে গেলেও সেই মোডই
        // থেকে যেত। প্যাকেজ বদলালে (আর restarting না হলে) mode
        // আর lastLangMode — দুটোই ENGLISH-এ ফেরাও, symbolsPage 0
        // করো, আর ভিউ আবার বানাও। একই অ্যাপের ভেতরে ফিল্ড বদলে
        // (packageName একই) মোড আগের মতোই থাকে; restarting-এও
        // রিসেট হয় না। inputType-ভিত্তিক কোনো আচরণ কোডে নেই —
        // এটা শুধু মোড/ভাষার স্টেট রিসেট করে। আগে থেকেই
        // ইংরেজিতে থাকলে অযথা rebuild হয় না।
        val pkg = info?.packageName?.toString()
        var appSwitched = false
        if (!restarting && pkg != null && pkg != lastPackageName) {
            if (mode != Mode.ENGLISH || lastLangMode != Mode.ENGLISH || symbolsPage != 0) {
                mode = Mode.ENGLISH
                lastLangMode = Mode.ENGLISH
                symbolsPage = 0
                clipboardEditMode = false
                toolbarPanelOpen = false
                modePanelOpen = false
                appSwitched = true
            }
        }
        lastPackageName = pkg ?: lastPackageName
        // v2.7.7 (১৪) — হাইড→শো: প্যানেল বন্ধ + মোড হোমে
        // (অক্ষর) — ক্লিপবোর্ড/ইমোজি/সিম্বল/ফ্রেজ ভিউ খোলা
        // থাকবে না। একই অ্যাপের ভেতরে ফিল্ড বদলে
        // onFinishInputView চলে না, তাই সেখানে রিসেট হয় না —
        // শুধু কীবোর্ড সত্যিই লুকিয়ে আবার দেখা দিলেই হয়।
        // v2.7.0-এর অ্যাপ-সুইচ রিসেট (প্যাকেজ বদলে ENGLISH)
        // অক্ষত — এটা তার বাড়তি।
        var homeReset = false
        if (inputViewWasFinished) {
            inputViewWasFinished = false
            if (toolbarPanelOpen || modePanelOpen || mode == Mode.CLIPBOARD || mode == Mode.EMOJI ||
                mode == Mode.SYMBOLS || mode == Mode.PHRASES || symbolsPage != 0
            ) {
                toolbarPanelOpen = false
                modePanelOpen = false
                clipboardEditMode = false
                symbolsPage = 0
                if (mode == Mode.CLIPBOARD || mode == Mode.EMOJI ||
                    mode == Mode.SYMBOLS || mode == Mode.PHRASES
                ) {
                    mode = lastLangMode
                }
                homeReset = true
            }
        }
        // v2.7.11 (৪) — শুধু-নম্বরের ফিল্ডে সরাসরি নম্বর প্যাড:
        // inputType NUMBER/PHONE হলে মোড SYMBOLS + প্যাড
        // (symbolsPage 0)। টেক্সট ফিল্ডে ফিরলে (আগে অটো-প্যাড
        // খুলে থাকলে) অক্ষরে ফেরাও; হাতে খোলা সিম্বল/প্যাডে
        // হাত দিই না — একই অ্যাপের ভেতরে ফিল্ড বদলে মোড
        // আগের মতোই থাকে।
        var numericModeChanged = false
        val numericField = isNumericInputType(info)
        if (numericField) {
            if (mode != Mode.SYMBOLS || symbolsPage != 0) {
                mode = Mode.SYMBOLS
                symbolsPage = 0
                numericModeChanged = true
            }
            numericPadAutoOpened = true
        } else if (numericPadAutoOpened) {
            numericPadAutoOpened = false
            if (mode == Mode.SYMBOLS) {
                mode = lastLangMode
                symbolsPage = 0
                numericModeChanged = true
            }
        }
        // v2.7.20 (4) — subtype sync AFTER all resets: the language
        // picked in the chooser / long-press (bn -> Bangla,
        // en -> English) must not be overturned by any reset
        // (app-switch, home, numeric). In clipboard/emoji/
        // dictionary/symbols mode only lastLangMode is updated
        // (old rule). (getCurrentInputMethodSubtype() is not on
        // the service — it lives on InputMethodManager.)
        // NOTE: the v2.7.0 app-switch-to-ENGLISH rule now loses
        // to the subtype — with subtype bn, switching apps still
        // shows Bangla (the chooser's language wins, per Murad's
        // 2 Dec report).
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        // v2.7.21 (1) — the CURRENT subtype decides the mode at
        // show time (tag, else locale) — after every reset.
        val subMode = subtypeMode(imm?.currentInputMethodSubtype)
        if (subMode != null) {
            lastLangMode = subMode
            if (mode == Mode.BANGLA || mode == Mode.ENGLISH) mode = subMode
        }
        // v2.5.20 — নম্বর-সারির সুইচের বাগ: সেটিং পড়া হতো ঠিকই,
        // কিন্তু ভিউ বানানো হতো শুধু onCreateInputView-এ একবারই;
        // সেটিং বদলালেও বানানো ভিউতে পুরনো সারিই থেকে যেত, কীবোর্ড
        // বন্ধ করে আবার খুললেও না (ভিউ ক্যাশে থাকে)। fingerprint
        // বদলে থাকলে ভিউ আবার বানাও; না বদলালে rebuild নয় — ভয়েস
        // বা টুলবার প্যানেলের অবস্থা যাতে না নড়ে।
        // v2.7.20 (4) — subtype changed while hidden
        // (onCurrentInputMethodSubtypeChanged flag): force a
        // rebuild, or the old language's view would stay.
        val subtypeRebuild = subtypeChangedWhileHidden
        subtypeChangedWhileHidden = false
        if (appSwitched || homeReset || numericModeChanged || subtypeRebuild || currentLayoutFingerprint() != lastBuiltLayoutFingerprint) {
            setInputView(buildView())
            lastBuiltLayoutFingerprint = currentLayoutFingerprint()
        }
        shift = false
        capsLock = false
        autoShiftSuppressed = false
        pendingPreBase = null
        // v2.7.9 (১) — ফিল্ড বদলে পুরনো টাচ-দাগ মুছে স্থগিত
        // রিফ্রেশ চালাও (কীবোর্ড লুকানোর সময় টাচ শেষ হয়)।
        // v2.10.30 — স্লাইড-সিলেকশন চলাকালীন কীবোর্ড লুকালে
        // ডিলিট নয়, কার্সর আগের জায়গায় ফেরত।
        finishSwipeSelect(delete = false)
        activeTouchPointers.clear()
        gapTouchTargets.clear()
        downCommitBlockedPointers.clear()
        fieldTextMirror = null
        runPendingRefreshes()
        // v2.7.27 (S1) — সেশন-সীমানায় স্ট্রিপ রিসেট: নতুন
        // কীবোর্ড-সেশন সবসময় টুলবার (MENUS) দিয়ে শুরু হবে —
        // আগের সেশনের stale "m"/"w" যেন Gboard থেকে ফিরলে আর
        // না আসে। latch আর্ম করো, স্লট/ভিউ পরিষ্কার করো;
        // তারপর updateSuggestions()-এর L4 early-return MENUS
        // রাখবে। সাজেশন শুধু এই সেশনে নতুন টাইপ করা অক্ষরে
        // আসবে (onCharKey latch খুলে দেয়)।
        stripLatchedToMenus = true
        stripTypingActive = false
        suggestionSlots = emptyList()
        for (v in suggestionViews) v.text = ""
        dictCenterSlot = null
        dictCenterView?.text = ""
        updateSuggestions()
        // v2.7.30 (১) — view বানানোর পর আটকে থাকা নোটিশ
        // (যেমন আপডেট-নোটিশ) কীবোর্ডের উপরে দেখাও।
        pendingNoticeMsg?.let { showNoticeBanner(it) }
    }

    /** v2.7.31 — ফিল্ড/কার্সর বদলালেই শিফটের চেহারা
     *  (তীর + কি-র লেবেল) একটাই ফাংশন থেকে আবার হিসাব করো
     *  (refreshShiftVisual)। সিলেকশন বদল (কার্সর নাড়ানো,
     *  লেখা বদল) এতদিন তীর আবার হিসাব করতই না — v2.7.30-এ
     *  onUpdateSelection যোগ হয়েছে। শুধু শিফটের চেহারা +
     *  লেবেল — স্ট্রিপ/latch/সাজেশনে হাত নেই,
     *  updateSuggestions() ডাকা হয় না। */
    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int,
        newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // v2.7.42 (1c-iii) — মিরর যাচাই: মিরর = কার্সরের
        // আগের লেখা (সর্বোচ্চ ৫০০ অক্ষর), তাই তার দৈর্ঘ্য
        // নতুন কার্সর অবস্থানের (newSelStart, ৫০০-এ ক্যাপড)
        // সমান হতেই হবে; না মিললে (বাইরের এডিট/পেস্ট/AI/
        // Undo) মিরর বাতিল — পরের pushUndoSnapshot আবার IPC পড়বে।
        val m = fieldTextMirror
        val mirrorInvalid = m != null && m.length != minOf(newSelStart, 500)
        if (mirrorInvalid) fieldTextMirror = null
        // v2.10.18 (2) — অ্যাপের নিজের পেস্ট (লং-প্রেস → Paste):
        // কীবোর্ড জানত না বলে পেস্টের দাগ বসত না, চিপ ফিরে
        // আসত। মিরর ভেঙেছে (বাইরের এডিট) আর কার্সরের আগের
        // লেখা ক্লিপবোর্ডের উপরের লেখা দিয়ে শেষ হলে — সেটাই
        // অ্যাপ-পেস্ট; দাগ বসাও।
        if (mirrorInvalid && newSelStart == newSelEnd) {
            try {
                val before = currentInputConnection?.getTextBeforeCursor(500, 0)?.toString()
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipTop = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
                if (!before.isNullOrEmpty() && !clipTop.isNullOrEmpty() &&
                    before.endsWith(clipTop) && !(m?.endsWith(clipTop) == true)
                ) {
                    lastPastedClipboardText = clipTop
                    clipboardChipDirty = true
                }
            } catch (_: Exception) { }
        }
        // v2.10.18 (1) — ভুল শব্দে ট্যাপ: কার্সর শব্দের ভেতরে
        // গেলে (কার্সরের পরেও শব্দ চলছে) সাজেশন গণনা করো —
        // ট্যাপ করা শব্দের সংশোধন স্ট্রিপে দেখাবে (Gboard-ধাঁচে)।
        if (newSelStart == newSelEnd && newSelStart != oldSelStart) {
            try {
                val after = currentInputConnection?.getTextAfterCursor(40, 0)?.toString()
                if (!after.isNullOrEmpty() && after[0].isLetter()) updateSuggestions()
            } catch (_: Exception) { }
        }
        refreshShiftVisual()
    }

    /** v2.7.31-SHIFT-REWRITE — Shift-এর তীর + কি-র লেবেল —
     *  একটাই ফাংশন, একটাই হিসাব, একটাই দাগ (lastShiftVisual)।
     *  মুরাদ ৩ ডিসেম্বর ১৮:৩৭-এ পুরো নতুন করে লিখতে বললেন:
     *  v2.7.29 (খোলার সময় শুধু তীর) আর v2.7.30 (আলাদা
     *  ক্যাশে) — প্যাচের পর প্যাচেও দুই দিকের গরমিল গেল না
     *  (একবার তীর ভরাট + লেবেল ছোট, আরেকবার লেবেল বড় +
     *  তীর খালি) — কারণ তীর আর লেবেল আলাদা ফাংশনে, আলাদা
     *  ক্যাশে, আলাদা মুহূর্তে হিসাব হতো। এখন effectiveShift()
     *  আর labelShiftActive() একবার পড়ে একই মান থেকে তীর
     *  আর লেবেল দুটোই বদলায় — একই সিঙ্ক্রোনাস কলে, ফিল্ডের
     *  উত্তর মাঝখানে বদলানোর সুযোগ নেই। সস্তা আর idempotent:
     *  তিনটে মান (active/locked/labelShift) না বদলালে কিছুই
     *  করে না। স্ট্রিপ/latch/সাজেশনে হাত নেই,
     *  updateSuggestions() ডাকে না। fromRowRebuild = সারি
     *  এইমাত্র নতুন করে বানানো হয়েছে — লেবেল বিল্ডেই ঠিক
     *  আছে, শুধু নতুন ভিউয়ে তীর বসাও (নইলে বাংলায়
     *  rebuild-এর লুপ হতো)। */
    private fun refreshShiftVisual(fromRowRebuild: Boolean = false) {
        val active = effectiveShift()
        val locked = capsLock
        val labelShift = labelShiftActive()
        val shown = lastShiftVisual
        if (!fromRowRebuild && shown != null &&
            shown.active == active && shown.locked == locked && shown.labelShift == labelShift) return
        lastShiftVisual = ShiftVisual(active, locked, labelShift)
        // তীর — v2.7.19-এর ডিজাইন অপরিবর্তিত: একটাই তীর,
        // চিকন আউটলাইন, ফাঁকা মাঝখান; চালু থাকলে শুধু ফাঁকাটা
        // ধূসর ভরে (ic_shift_filled — একই পাথের ফিল + আউটলাইন
        // একসাথে; লাইটে ic_shift_filled_light), বন্ধ থাকলে শুধু
        // আউটলাইন; ক্যাপস লকে লক-আইকন। ফিলের রঙ বেক করা বলে
        // চালু অবস্থায় আইকনের tint সরাতে হয় (নইলে ধূসর ফিলও
        // textColor হয়ে যেত); বন্ধ/লক অবস্থায় textColor tint।
        // v2.7.28 (৭) — Shift চেপে ধরে থাকলে ব্যাকগ্রাউন্ড
        // রিসেট করো না — চাপের shade মুছে যেত।
        if (!shiftKeyPressedVisual) {
            // v2.10.30 — ইংরেজিতে শিফটের বাক্সও ইনসেটে (exactAlign
            // সারির গ্রিডে); বাংলায় আগের মতোই সরাসরি।
            shiftKeyView?.background = if (mode == Mode.ENGLISH) {
                insetBoxDrawable(shiftKeyBackground(active), 2)
            } else {
                shiftKeyBackground(active)
            }
        }
        shiftIconView?.setImageResource(
            if (locked) R.drawable.ic_shift_lock
            else if (active) (if (darkTheme) R.drawable.ic_shift_filled else R.drawable.ic_shift_filled_light)
            else R.drawable.ic_shift_outline
        )
        if (active && !locked) shiftIconView?.clearColorFilter()
        else shiftIconView?.setColorFilter(textColor())
        // লেবেল — একই labelShift মান থেকে। fromRowRebuild-এ
        // লেবেল বিল্ডেই ঠিক মান দিয়ে বানানো হয়েছে — এখানে
        // আবার বদলাতে গেলে বাংলায় rebuild-এর লুপ হতো।
        if (fromRowRebuild) return
        if (mode == Mode.BANGLA) requestRowsRefresh() else refreshLetterLabelsInPlace(labelShift)
    }

    // v2.7.0 — alt পপআপ এখন non-focusable, তাই ব্যাক চাপলে
    // সেটা আর নিজে বন্ধ হয় না — সার্ভিসেই ধরতে হয়: পপআপ খোলা
    // থাকলে ব্যাক চাপলে পপআপ বন্ধ হবে, কীবোর্ড লুকাবে না; পপআপ
    // না থাকলে আগের মতোই ব্যাক কীবোর্ড লুকাবে।
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && altPopup != null) {
            dismissAltPopup()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** v2.7.21 (1) — subtype language, the REAL fix: method.xml
     *  had no android:languageTag on either subtype, so
     *  getLanguageTag() returned "" for BOTH — the v2.7.18 /
     *  v2.7.20 code read languageTag and always fell through
     *  (else -> return / subMode null), so picking Bangla in the
     *  chooser never changed the layout. The locale string
     *  (getLocale, deprecated but functional: "bn" / "en_US")
     *  carries the language — use it when the tag is empty.
     *  With languageTag added in method.xml the tag wins. */
    @Suppress("DEPRECATION")
    private fun subtypeMode(subtype: InputMethodSubtype?): Mode? {
        if (subtype == null) return null
        val tag = subtype.languageTag.ifEmpty { subtype.locale }
        return when {
            tag.startsWith("bn") -> Mode.BANGLA
            tag.startsWith("en") -> Mode.ENGLISH
            else -> null
        }
    }

    // v2.7.18 (৪) — সিস্টেমের "Choose input method" থেকে
    // ভাষা বাছলে সাথে সাথে সেই লেআউট: bn → বাংলা, en →
    // ইংরেজি। কীবোর্ড দেখা অবস্থায় থাকলে ভিউ রিবিল্ড হয়;
    // লুকানো থাকলে পরের onStartInputView-এ sync হয়।
    // ক্লিপবোর্ড/ইমোজি/সিম্বল মোডে থাকলে mode
    // বদলায় না — শুধু lastLangMode আপডেট হয় (সেখান থেকে
    // ফিরলে নতুন ভাষাই আসে)।
    override fun onCurrentInputMethodSubtypeChanged(subtype: InputMethodSubtype) {
        super.onCurrentInputMethodSubtypeChanged(subtype)
        // v2.7.21 (1) — subtypeMode reads the CURRENT subtype
        // (tag, else locale) — "" never again.
        val subMode = subtypeMode(subtype) ?: return
        val prevLang = lastLangMode
        lastLangMode = subMode
        karRowConsonant = null
        karDismissedOnce = false
        if (subMode == prevLang) return
        when (mode) {
            Mode.BANGLA, Mode.ENGLISH -> {
                mode = subMode
                // v2.7.20 (4) — view hidden: no refresh possible,
                // so flag it — the next onStartInputView forces a
                // rebuild (without this the old language's view
                // stayed — one reason the v2.7.18 fix did not work
                // on the phone).
                if (isInputViewShown) refreshKeyboard() else subtypeChangedWhileHidden = true
            }
            Mode.SYMBOLS -> if (isInputViewShown) refreshKeyboard() else subtypeChangedWhileHidden = true
            else -> { /* ক্লিপবোর্ড/ইমোজি: শুধু lastLangMode বদলেছে */ }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        hideGlideTrail()
        // v2.7.7 (১৪) — কীবোর্ড সত্যিই লুকালো: পরেরবার দেখা
        // দিলে হোম ভিউতে ফিরবে (onStartInputView দেখো)।
        inputViewWasFinished = true
        // v2.7.30 (১) — কীবোর্ড লুকালে/ফিল্ড বদলালে নোটিশ-ব্যানারও সরাও।
        dismissNoticeBanner()
        // v2.7.27 (S2) — কীবোর্ড লুকানোর সময় স্ট্রিপ পরিষ্কার
        // করো — stale "m"/"w" নিয়ে যেন না লুকায়; Gboard
        // থেকে ফিরলে onStartInputView-এও latch আর্ম হয়।
        stripTypingActive = false
        suggestionSlots = emptyList()
        for (v in suggestionViews) v.text = ""
        dictCenterSlot = null
        dictCenterView?.text = ""
        // v2.7.9 (৬) — কীবোর্ড লুকানো/ফিল্ড বদল: "কোন ভয়েস
        // ইনপুট পাওয়া যায়নি" কখনো আসবে না — গেট বন্ধ +
        // চলমান মেসেজ সরাও, তারপর মাইক থামাও।
        voiceNoInputAllowed = false
        clearVoiceNoInput()
        activeTouchPointers.clear()
        gapTouchTargets.clear()
        downCommitBlockedPointers.clear()
        fieldTextMirror = null
        // v2.7.42 (1d) — কীবোর্ড বন্ধে শেখা ডেটা সেভ করো।
        flushLearnedSave()
        // v2.7.20 (1/5) — keyboard closed / field changed /
        // app switched: voice is CANCELLED, nothing is committed
        // (stopVoiceTyping used to commit — on Back-hide
        // onFinishInputView ran before onWindowHidden, so the
        // commit happened before cancelVoiceTyping ever ran;
        // that was the v2.7.19 half-done leak). The mic-tap
        // stop+commit path (toggleVoiceTyping) is untouched —
        // onFinishInputView does not run there.
        cancelVoiceTyping()
        super.onFinishInputView(finishingInput)
    }

    /** v2.7.19 (৮) — Back দিয়ে কীবোর্ড লুকালে ভয়েস রেকর্ডিং
     *  Cancel-এর মতো শেষ হবে (থামা + সব মুছে ফেলা, কিছুই
     *  বসবে না)। কেন আগে চলতেই থাকত: Back-এ লুকালে
     *  onFinishInputView চলে না (ইনপুট সেশন শেষ হয় না —
     *  একই ফিল্ডেই থাকে), শুধু onWindowHidden চলে; তাই
     *  onFinishInputView-এর stopVoiceTyping-হুক Back-লুকানো
     *  ধরত না। এখানে cancelVoiceTyping(): recognizer পথ
     *  থামে (v2.7.49 (4) — Gemini-অডিও পথ তোলা হলো);
     *  "লেখা হচ্ছে" পর্যায়ে থাকলে
     *  সেশন নম্বর বাড়িয়ে দেওয়ায় দেরিতে আসা উত্তরের লেখাও
     *  আর বসে না; অ্যানিমেশন থামে, ফ্ল্যাগ সাফ হয়; আবার
     *  দেখা দিলে রেকর্ডিং আবার শুরু হয় না। ফিল্ড বদল/
     *  অ্যাপ সুইচে onFinishInputView আগেই চলে
     *  (inputViewWasFinished) — সেখানে মাইক-ট্যাপের
     *  কমিট-পথ (transcribe → বসানো) অক্ষত রাখতে এখানে
     *  ক্যান্সেল নয়: শুধু ইনপুট সেশন চলমান থাকলেই
     *  (Back-লুকানো) ক্যান্সেল। v2.7.9 (৬)-এর গেট
     *  (voiceNoInputAllowed) অক্ষত — cancelVoiceTyping
     *  নিজেই গেট বন্ধ করে। */
    override fun onWindowHidden() {
        // v2.7.20 (1) — cancel unconditionally: if
        // onFinishInputView already cancelled, this is a no-op
        // (cancelVoiceTyping returns early when idle); if
        // onFinishInputView did not run on Back-hide, the cancel
        // happens here — either way nothing is committed.
        cancelVoiceTyping()
        super.onWindowHidden()
    }

    override fun onDestroy() {
        (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?.removePrimaryClipChangedListener(clipboardListener)
        // v2.7.20 (5) — unregister the screen-off receiver.
        screenOffReceiver?.let { unregisterReceiver(it) }
        screenOffReceiver = null
        stopHoldRepeat()
        dismissAltPopup()
        dismissNoticeBanner()
        // v2.7.20 (1/5) — service destroyed: cancel, not commit.
        cancelVoiceTyping()
        // v2.7.42 (1c-i) — সাজেশন ব্যাকগ্রাউন্ড থ্রেড বন্ধ করো।
        suggestionBgHandler?.removeCallbacksAndMessages(null)
        suggestionBgThread?.quitSafely()
        suggestionBgHandler = null
        suggestionBgThread = null
        // v2.7.42 (1d) — শেখা ডেটা বাকি থাকলে এখনই সেভ করো।
        flushLearnedSave()
        // v2.10.15 — কি-চাপের শব্দের SoundPool ছাড়ো।
        keySoundPool?.release()
        keySoundPool = null
        keySoundId = 0
        keySoundLoaded = false
        keySoundLoadedStyle = null
        super.onDestroy()
    }

    private fun loadSettings() {
        // v2.10.30 — প্রিসেটই রঙের উৎস (আলাদা Dark টগল/Key
        // color তোলা হয়েছে); পুরনো সেভ migration
        // SettingsStore.themePreset()-এ।
        themePresetName = SettingsStore.themePreset(this)
        darkTheme = themePresetName != "White"
        keyColour = when (themePresetName) {
            "White" -> "white"
            "Grey" -> "grey"
            else -> "dark"
        }
        keyShape = SettingsStore.keyShape(this)
        keyStyle = SettingsStore.keyStyle(this)
        // v2.10.32 — ফাঁক সমান করতে উপর-নিচের মার্জিন ২dp
        // হওয়ায় কি-উচ্চতা ২dp কম (আগে 44/50/56): সারির মোট
        // উচ্চতা (কি + ২×মার্জিন) আগের হুবহু সমান থাকে।
        keyHeightDp = when (SettingsStore.keyboardHeight(this)) {
            "medium" -> 48
            "tall" -> 54
            else -> 42
        }
        // v2.10.16 (7) — এক হাতের মোডে উচ্চতাও ৮০% (উপর থেকে
        // খাটো): চওড়া ৮০% + উচ্চতা ৮০% — অনুপাত ঠিক থাকে,
        // কীবোর্ড চ্যাপ্টা লাগে না।
        if (oneHandedSide != 0) keyHeightDp = (keyHeightDp * 0.8f).toInt()
        autocorrectBangla = SettingsStore.autocorrectBangla(this)
        autocorrectEnglish = SettingsStore.autocorrectEnglish(this)
        toolbarOrder = SettingsStore.toolbarOrder(this)
        // v2.7.9 (5) — ডিকশনারি: সেভ করা শর্টকাট → শব্দ।
        dictionaryEntries = SettingsStore.dictionaryEntries(this)
        // v2.7.20 (3) — Learned Dictionary-র সেভ করা এন্ট্রি।
        learnedDictionaryEntries = SettingsStore.learnedDictionaryEntries(this)
        // v2.7.13 (১) — শেখা ডেটা সেটিংস থেকে মুছলে/টগল
        // বদলালে ক্যাশ বাতিল — পরেরবার পড়ার সময় নতুন করে লোড হবে।
        learnedWordsCache = null
        learnedBigramsCache = null
        showNumberRow = SettingsStore.showNumberRow(this)
        showKeyAlts = SettingsStore.showKeyAlts(this)
        // v2.5 — key font size from Settings (Small/Medium/Large).
        // v2.5.18 — অক্ষর বড় বড়, চোখে বাজবে এমন (Gboard-এর মতো
        // নিট অ্যান্ড ক্লিন): Small 24 / Medium 26 / Large 28।
        keyFontSizeSp = when (SettingsStore.keyFontSize(this)) {
            "small" -> 24f
            "large" -> 28f
            else -> 26f
        }
    }

    // v2.5.20 — ভিউ বানানোর সময়ের লেআউট-সেটিংসের fingerprint
    // (নম্বর সারি, থিম, কি-র রং/আকার/উচ্চতা/ফন্ট)।
    // v2.7.20 (4) — ভাষা/mode-ও ফিঙ্গারপ্রিন্টে: চুজার থেকে
    // সাবটাইপ বদলে mode বদলালে onStartInputView rebuild করবে —
    // আগে mode ফিঙ্গারপ্রিন্টে ছিল না বলে mode=BANGLA হলেও
    // পুরনো ইংরেজি ভিউই থেকে যেত (v2.7.18-এর ফিক্স ফোনে
    // কাজ না করার মূল কারণ)।
    private fun currentLayoutFingerprint(): String =
        "$mode|$showNumberRow|$themePresetName|$keyHeightDp|$keyFontSizeSp|$keyShape|$keyStyle|$showKeyAlts"

    private fun toast(msg: String) {
        // v2.7.30 (১) — Toast নয়, কীবোর্ডের উপরের ব্যানার:
        // plain Toast স্ক্রিনের নিচে আসে আর IME উইন্ডোর নিচে
        // চাপা পড়ে (TYPE_TOAST < TYPE_INPUT_METHOD), তাই
        // কীবোর্ড খোলা থাকলে কোনো নোটিশই দেখা যেত না।
        showNoticeBanner(msg)
    }

    /** v2.7.30 (১) — কীবোর্ডের ঠিক উপরে ছোট ভাসমান
     *  নোটিশ-ব্যানার (IME উইন্ডোর ভেতরে, alt পপআপের মতো
     *  showAsDropDown-এ): টাচ/ফোকাস নেয় না, টাইপিং
     *  আটকায় না, ২ সেকেন্ড (লম্বা লেখায় ৩.৫ সেকেন্ড) পর
     *  নিজে মিলিয়ে যায়। নতুন মেসেজ এলে পুরনোটা বদলে
     *  টাইমার আবার শুরু হয় — পপআপ জমে না। */
    private fun showNoticeBanner(msg: String) {
        val anchor = toolbarView
        if (anchor == null) {
            // ভিউ এখনো বানানো হয়নি (যেমন onStartInputView-এর
            // শুরুতে আপডেট-নোটিশ) — হারিয়ে যাবে না, পরে
            // চেষ্টা করো (নিচে retry + onStartInputView-এর শেষে)।
            pendingNoticeMsg = msg
            scheduleNoticeRetry()
            return
        }
        try {
            val content = (noticePopup?.contentView as? TextView) ?: TextView(this).apply {
                // v2.10.31 — নোটিশ ফন্ট কীবোর্ডের সাথে
                // মানানসই বড় (মুরাদ): 14sp → 16sp।
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                maxWidth = resources.displayMetrics.widthPixels - dp(32)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(16).toFloat()
                    setColor(Color.parseColor("#202124"))
                }
                setTextColor(Color.parseColor("#FFFFFF"))
            }
            content.text = msg
            val popup = noticePopup ?: run {
                val p = PopupWindow(
                    content,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    false
                )
                p.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                p.elevation = dp(8).toFloat()
                p.isTouchable = false
                p.setOnDismissListener { if (noticePopup === p) noticePopup = null }
                noticePopup = p
                p
            }
            content.measure(
                View.MeasureSpec.makeMeasureSpec(resources.displayMetrics.widthPixels - dp(32), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val w = content.measuredWidth
            val h = content.measuredHeight
            val anchorLoc = IntArray(2)
            anchor.getLocationOnScreen(anchorLoc)
            val screenW = resources.displayMetrics.widthPixels
            val desiredLeft = (screenW / 2 - w / 2).coerceIn(dp(4), (screenW - w - dp(4)).coerceAtLeast(dp(4)))
            val xOff = desiredLeft - anchorLoc[0]
            val yOff = -(anchor.height + h + dp(8))
            if (popup.isShowing) popup.update(anchor, xOff, yOff, w, h)
            else popup.showAsDropDown(anchor, xOff, yOff)
            pendingNoticeMsg = null
            noticeRetryCount = 0
            noticeDismissRunnable?.let { voiceDotsHandler.removeCallbacks(it) }
            val r = Runnable { dismissNoticeBanner() }
            noticeDismissRunnable = r
            voiceDotsHandler.postDelayed(r, if (msg.length > 60) 3500 else 2000)
        } catch (e: Exception) {
            // anchor এখনো window-এ attach হয়নি (BadToken) —
            // নোটিশ হারাবে না, একটু পরে আবার চেষ্টা করো।
            pendingNoticeMsg = msg
            scheduleNoticeRetry()
        }
    }

    private fun scheduleNoticeRetry() {
        if (noticeRetryCount >= 3) {
            pendingNoticeMsg = null
            noticeRetryCount = 0
            return
        }
        noticeRetryCount++
        voiceDotsHandler.postDelayed(Runnable {
            val msg = pendingNoticeMsg ?: return@Runnable
            showNoticeBanner(msg)
        }, 300)
    }

    private fun dismissNoticeBanner() {
        noticeDismissRunnable?.let { voiceDotsHandler.removeCallbacks(it) }
        noticeDismissRunnable = null
        try { noticePopup?.dismiss() } catch (e: Exception) { }
        noticePopup = null
        pendingNoticeMsg = null
    }

    // ---------- colours / theme (Gboard-like, v2.1) ----------

    // v2.7.28 (৩) — রিয়েল ব্ল্যাক: ডার্কে পিওর ব্ল্যাক
    // #000000 (আগে #202124 ধূসর — পিক্সেল জ্বলত); লাইটে
    // ব্রাইট সাদা #FFFFFF (আগে #F1F3F4)। কি-গুলো
    // (#3C4043/#5F6368) কালো ব্যাকগ্রাউন্ড থেকে আলাদা
    // বোঝা যায় — কি-র রং বদলানো হয়নি।
    // v2.10.12 (13) — লাইটে #FFFFFF → #F1F3F4: কি ব্যাকগ্রাউন্ডের
    // চেয়ে হালকা হতে হলে ব্যাকগ্রাউন্ডটাই একটু গাঢ় হতে হয়
    // (Gboard-ধাঁচে — লাইটে ধূসর ব্যাকগ্রাউন্ড, সাদা কি);
    // #F1F3F4-ই v2.7.28-এর আগের লাইট ব্যাকগ্রাউন্ড।
    // v2.10.14 (2) — লাইট ব্যাকগ্রাউন্ড #F1F3F4 → #FAFAFA:
    // সাদা কি (#FFFFFF) থেকে সবে চোখে পড়ে — v2.10.12-এর
    // শেডিং চোখে পড়ত বলে মুরাদ হালকা করতে বলেছেন। ডার্ক
    // ব্যাকগ্রাউন্ড #000000 অপরিবর্তিত।
    // v2.10.30 — প্রিসেট অনুযায়ী ব্যাকগ্রাউন্ড: White #FAFAFA,
    // Grey #303134 (মাঝারি ধূসর), Dark #000000।
    private fun bgColor() = when (themePresetName) {
        "White" -> Color.parseColor("#FAFAFA")
        "Grey" -> Color.parseColor("#1E1F21") // v2.10.31 — Gboard-এর ধূসরের সাথে হুবহু (মুরাদ)
        else -> Color.parseColor("#000000")
    }

    // v2.5.16 — শুধু ২টা রং: "white" (সাদা কি, দুই থিমেই)
    // আর "dark" (ডার্ক ধূসর কি)। আগের রং থাকলে dark ধরা হয়।
    private fun keyBg(): Int {
        // v2.10.16 (9) — শেডিং বন্ধ থাকলে প্লেইন কীবোর্ড: কি-র
        // রং ব্যাকগ্রাউন্ডের সমান (বাক্স দেখা যাবে না)।
        if (!SettingsStore.isKeyShadingEnabled(this)) return bgColor()
        return when (keyColour) {
            "white" -> Color.parseColor("#FFFFFF")
            // v2.10.30 — Grey প্রিসেটের কি ব্যাকগ্রাউন্ডের
            // (#303134) চেয়ে হালকা ধূসর।
            "grey" -> Color.parseColor("#4A4D51")
            else -> if (darkTheme) Color.parseColor("#3C4043") else Color.parseColor("#D0D0D0")
        }
    }

    private fun specialBg() =
        // v2.10.30 — Grey/Dark দুটোতেই #5F6368 (ব্যাকগ্রাউন্ড
        // থেকে আলাদা বোঝা যায়), White-এ #DADCE0।
        if (darkTheme) Color.parseColor("#5F6368") else Color.parseColor("#DADCE0")

    private fun textColor() =
        if (darkTheme) Color.parseColor("#E8EAED") else Color.parseColor("#202124")

    /** কি-র লেখার রং: সাদা কি-তে গাঢ় লেখা, নাহলে নরমাল
     *  textColor()। (কীবোর্ডের কি-গুলো flat/transparent, তাই
     *  textColor() নিজে বদলালে ডার্ক ব্যাকগ্রাউন্ডে লেখা
     *  অদৃশ্য হয়ে যেত — শুধু কি-র লেখায় এই নিয়ম।) */
    private fun keyTextColor() =
        if (keyColour == "white") Color.parseColor("#202124") else textColor()

    /** সাদা কি-তে ছোট চিহ্ন গাঢ় ধূসর, নাহলে আগের মতো। */
    private fun altTextColor() =
        if (keyColour == "white") Color.parseColor("#5F6368")
        else if (darkTheme) Color.parseColor("#9AA0A6") else Color.parseColor("#5F6368")

    /** v2.7.13 (২) — সাজেশন লেখা এখন ব্রাইট (Gboard-ধাঁচে):
     *  কি-র লেখার মতোই উজ্জ্বল — আগের ধূসর (#9AA0A6/#5F6368)
     *  ফ্যাকাশে দেখাত বলে মুরাদ বলেছেন। */
    private fun suggestionColor() = textColor()

    /** v2.5.16 — Enter বাটন নীল নয়, নরমাল ধূসর (specialBg)। */
    private fun enterBg() = specialBg()

    private fun enterTextColor() = textColor()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------- hold-to-delete (v2.3) ----------

    private val repeatHandler = Handler(Looper.getMainLooper())
    private var repeatRunnable: Runnable? = null
    // v2.5.14 — true থাকলে চলমান action-টা hold-repeat-এর tick
    // (প্রথম প্রেস নয়)। DELETE শাখা এটা দেখে tick-গুলোতে undo
    // snapshot নেয় না — একবার চেপে ধরে মোছা পুরোটা একটাই undo
    // ধাপ হয়, প্রতিটা tick-এ IPC-ভারী snapshot নয়।

    private var holdRepeatTick = false

    // v2.10.30 — ব্যাকস্পেস স্লাইড Gboard-ধাঁচে (মুরাদ,
    // ১১ ডিসেম্বর ২০২৬): বামে টানলে কার্সরের আগের শব্দগুলো
    // শুধু সিলেক্ট (হাইলাইট) হয়, তখনই মোছে না; আঙুল তুললেই
    // সিলেক্ট অংশ ডিলিট; ডানে স্লাইড করলে সিলেকশন কমে।
    // আগের সরাসরি শব্দ-মোছা + ধরে থাকলে অটো-ডিলিট বাতিল।
    // swipeSelectLengths[n-1] = কার্সর থেকে nটা শব্দের মোট
    // দৈর্ঘ্য (স্পেসসহ); swipeSelectCursorEnd = স্লাইড শুরুর
    // কার্সরের absolute অবস্থান (-1 = অজানা, তখন সিলেকশন
    // দেখানো যায় না কিন্তু UP-এ দৈর্ঘ্য দিয়ে ডিলিট হয়)।
    private var swipeSelectActive = false
    private var swipeSelectCursorEnd = -1
    private var swipeSelectLengths: List<Int> = emptyList()
    private var swipeSelectCount = 0

    /**
     * Hold-to-delete: run the action once now, then repeat it with
     * an ACCELERATING interval until stopHoldRepeat() is called
     * (finger lifted). First 800ms of holding: every 120ms;
     * 800–1600ms: every 60ms; after 1600ms: every 30ms. A quick
     * tap therefore deletes exactly one character, a short hold
     * deletes slowly, and a long hold speeds up.
     */
    private fun startHoldRepeat(action: () -> Unit) {
        stopHoldRepeat()
        holdRepeatTick = false
        action()
        val startTime = SystemClock.uptimeMillis()
        val r = object : Runnable {
            override fun run() {
                holdRepeatTick = true
                action()
                holdRepeatTick = false
                val elapsed = SystemClock.uptimeMillis() - startTime
                val delay = when {
                    elapsed < 800 -> 120L
                    elapsed < 1600 -> 60L
                    else -> 30L
                }
                repeatHandler.postDelayed(this, delay)
            }
        }
        repeatRunnable = r
        repeatHandler.postDelayed(r, 400)
    }

    private fun stopHoldRepeat() {
        repeatRunnable?.let { repeatHandler.removeCallbacks(it) }
        repeatRunnable = null
        holdRepeatTick = false
    }

    // ---------- view building ----------

    private fun buildView(): View {
        suggestionViews.clear()
        toolbarButtonViews.clear()
        clipboardChipView = null
        clipboardChipTextView = null
        clipboardFullText = null
        clipboardChipDirty = true
        clipboardEntityTexts = emptyList()
        clipboardEntityIsEmail = emptyList()
        clipboardEntityChipViews = emptyList()
        clipboardEntityChipTextViews = emptyList()
        clipboardEntityChipIconViews = emptyList()
        letterKeyViews.clear()
        keyViewDefs.clear()
        toolbarCenterView = null
        toolbarToolsRowView = null
        suggestionsContainerView = null
        voiceStatusTextView = null
        voiceNoInputView = null
        dictCenterView = null
        menuButtonView = null
        toolbarPanelView = null
        rowsContainerView = null
        hideGlideTrail()
        toolbarView = null
        shiftKeyView = null
        lastShiftVisual = null
        shiftIconView = null
        // v2.7.9 (৬) — রিবিল্ডে পুরনো "কোন ভয়েস ইনপুট পাওয়া
        // যায়নি" লেখার দাগ থাকবে না (শুধু দেখানোর অবস্থা —
        // গেট নয়); পুরো রিবিল্ড হলে স্থগিত রিফ্রেশও বাতিল।
        voiceNoInputActive = false
        voiceNoInputRunnable?.let { voiceDotsHandler.removeCallbacks(it) }
        voiceNoInputRunnable = null
        // v2.10.13 — রিবিল্ডে পুরনো ডট-টিকও বাতিল (নইলে
        // মরা ভিউতে পোস্ট চলতে থাকত)।
        voiceDotsRunnable?.let { voiceDotsHandler.removeCallbacks(it) }
        voiceDotsRunnable = null
        voiceDotsIndex = 0
        // v2.7.30 (১) — রিবিল্ডে পুরনো anchor-এর ব্যানার
        // সরাও (পপআপ উইন্ডোটা শুধু); মেসেজটা হারাবে না —
        // নতুন anchor-এ আবার দেখাবে (নিচে retry)।
        if (noticePopup?.isShowing == true) {
            pendingNoticeMsg = (noticePopup?.contentView as? TextView)?.text?.toString()
            scheduleNoticeRetry()
        }
        try { noticePopup?.dismiss() } catch (e: Exception) { }
        noticePopup = null
        noticeDismissRunnable?.let { voiceDotsHandler.removeCallbacks(it) }
        noticeDismissRunnable = null
        pendingRowRefresh = false
        pendingKeyboardRefresh = false
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor())
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }

        // One slim Gboard-like toolbar row (32dp, flat, no grey key boxes),
        // icon-only so 5-6 items fit in one row. Only the visible items,
        // in the saved order from Settings, are rendered here.
        // v2.5.14 — ক্রম বদল: সাজেশন বার (স্ট্রিপ) উপরে, টুলবার তার
        // নিচে। তাই টুলবার আগে বানানো হলেও root-এ যোগ করা হয়
        // স্ট্রিপের পরে।
        // v2.5.19 — SYMBOLS মোডেও (নম্বর প্যাড + চিহ্নের দ্বিতীয়
        // পেজ) একই টুলবার/স্ট্রিপ থাকে — আগে শুধু অক্ষরের মোডে হতো।
        // v2.7.48 (2a) — টুলবার/স্ট্রিপ CLIPBOARD মোডেও
        // বানাও: নইলে স্ট্রিপ থাকে না বলে কিবোর্ড ৩২dp ছোট
        // হয়ে যায় (মুরাদ, 6 Dec 11:45) — অপশন কিবোর্ডের
        // ভেতরেই খুলবে, সাইজ অপরিবর্তিত থাকবে (Mode প্যানেলের মতো)।
        // v2.10.9 (7) — EMOJI মোডেও টুলবার/স্ট্রিপ বানাও
        // (Clipboard-এর মতোই): ইমোজি প্যানেল টুলবারের নিচে
        // খুলবে, টুলবার লুকাবে না।
        if (mode == Mode.BANGLA || mode == Mode.ENGLISH || mode == Mode.SYMBOLS ||
            mode == Mode.CLIPBOARD || mode == Mode.EMOJI) {
            val toolbar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                // v2.7.23 (৯) — স্ট্রিপ দুই লাইনে বাড়লে মেনু/
                // মাইক/ইউনিট মাঝখানে থাকে (সবাই ৩২dp হলে
                // gravity-র কোনো প্রভাব নেই)।
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(bgColor())
            }
            // v2.5.16 — রঙিন emoji নয়, সব ধূসর monochrome
            // আইকন: গ্লিফগুলো (✎ ✦ ↻ ↩ ↪) আগেই monochrome
            // টেক্সট, আর 🎭 📋 💬 📥 ⚙️-এর জায়গায় vector
            // drawable — tint textColor() (ধূসর)।
            // v2.5.17 — বাম কোণে মেনু বাটন (Gboard-এর মতো গ্রিড
            // আইকন): ক্লিক করলে ফিচার প্যানেল খোলে। এটা সবসময়
            // থাকে, ড্র্যাগ করা যায় না, টুলবার অর্ডারে ঢোকে না।
            // v2.7.7 (১৩) — প্যানেল খোলা থাকলে গ্রিডের
            // জায়গায় ক্রস (✕) দেখায়; ক্রসে ক্লিক করলে
            // প্যানেল বন্ধ হয়ে মেইন স্ক্রিনে ফেরে
            // (toggleToolbarPanel আগের মতোই টগল করে)।
            // v2.7.12 (৩) — গ্রিড আইকনের জায়গায় তিন
            // লাইনের (☰) আইকন (মুরাদ বেছে নিয়েছেন)।
            // v2.7.12 (৩) — মেনু বাটন: তিন লাইনের (☰) আইকন
            // + স্পেশাল লুক — একটু বড় (মাইকের মতো), যাতে বোঝা
            // যায় এটা বাকি সব টুলবার মেনুর "মা"। (v2.7.40 (3) —
            // "একটু বড়" এখন ফিক্সড ৪৮dp চওড়া (v2.7.43 (6)), ওজন নয়।)
            // v2.7.13 (৩) — গোল ব্যাকগ্রাউন্ড তোলা (মুরাদ
            // ১৭:৪০): আইকন এমনিতেই বড় বলে স্পষ্ট দেখা যায় —
            // পেছনের হালকা স্লেট-ধূসর গোল রঙ আর নেই, বাটন
            // অন্য টুলবার আইকনের মতো ট্রান্সপারেন্ট। প্যানেল
            // খোলা থাকলে আগের মতোই ✕ দেখায়।
            // v2.7.35 (6) — মেনু বাটনের ক্লিক ভয়েস-সচেতন:
            // ভয়েস চালু থাকলে বাটনটা ✕ হয়ে যায় (refreshMenuButton)
            // আর চাপলে ভয়েস ক্যানসেল হয়; নইলে প্যানেল খোলে/বন্ধ হয়।
            // v2.7.40 (3) — মেনু/মাইক স্ট্যাটিক: দুটোই সবসময়
            // ফিক্সড চওড়া (px, ওজন নয়) — টুল কমালে/বাড়ালে
            // ওদের মাপ/অবস্থান একটুও নড়ে না। আগে ওজন ১.২৫
            // ছিল বলে টুল কমলে মোট ওজন কমে মেনু/মাইক চওড়া
            // হয়ে ভেতরের দিকে আসত। v2.7.43 (6) — চওড়া
            // ১/৬ থেকে ৪৮dp (stripSideWidthPx): আইকন
            // কিনারার কাছে, মাঝের জায়গা (টুল + সেন্টার)
            // বাকিটা — টুলগুলো ওজন ১f করে সমান ভাগে ভাগ করে
            // নেয়, তাই যেকোনো সংখ্যায় (২/৪/৬) সমান দূরত্বে
            // থাকে; সেন্টারও সবসময় মাঝের পুরোটা (সাজেশনের
            // ফিট-হিসেব অপরিবর্তিত)।
            val stripSideW = stripSideWidthPx()
            // v2.10.33 — স্ট্রিপের উচ্চতা অনুপাতে (stripHeightDp)।
            val stripH = stripHeightDp()
            // v2.10.10 — টুলবার সমান-দূরত্ব, প্রান্ত অ্যাঙ্কর
            // করা: ৯টা আইকনের কেন্দ্র-থেকে-কেন্দ্র দূরত্ব
            // সবাই সমান, কিন্তু মেনু/মাইক আইকন আর বাটনের
            // ভেতরে সরে না (v2.10.9-এর ভুল — ফোন-যাচাই করা
            // v2.10.8-এর অবস্থান ভেঙেছিল)। মেনু আইকনের বাম
            // কিনারা ৮dp-তে (১/Q-র উপরে), মাইক আইকনের ডান
            // কিনারা W−৮dp-তে (০-র উপরে); মাঝের টুলের
            // কেন্দ্র ওই দুই কেন্দ্রের মাঝে সমান ভাগে
            // (ToolbarSymmetry.anchoredSpacingDp দেখো)।
            // প্রথম টুলের সেল মেনু বাটনের (৪৮dp) ভেতরে ঢুকে
            // যায় বলে টুলগুলো আর টুলবার LinearLayout-এ বসে
            // না — ওভারলে সারিতে (নিচে toolsRow) বসে, ফ্রেমে
            // টুলবারের পরে (উপরে) যোগ হয়।
            val density = resources.displayMetrics.density
            // v2.10.12 (8) — এক হাতে চালানো: সরু মোডে টুলবারের
            // চওড়া ৮০% — সমান-দূরত্বের হিসাব সেই চওড়াতেই
            // (মেনু/মাইক সরু ভিউয়ের কিনারায় অ্যাঙ্কর থাকে)।
            // v2.10.14 (4) — ফিক্সড "◐" সেল তোলা হলো, তাই
            // toolCount = toolbarOrder.size (আগের +1 আর নেই);
            // ডিফল্ট ৭টা টুল (মুরাদের সর্বোচ্চ-৭ নিয়ম)।
            val effectiveWidthDp = resources.displayMetrics.widthPixels / density *
                (if (oneHandedSide == 0) 1f else 0.8f)
            val anchoredSpacing = ToolbarSymmetry.anchoredSpacingDp(
                screenWidthDp = effectiveWidthDp,
                menuIconDp = toolbarIconSizeDp().toFloat(),
                micIconDp = micIconSizeDp().toFloat(),
                toolCount = toolbarOrder.size
            )
            // টুলবার-কোঅর্ডিনেটে: টুলবারের বাম কিনারা
            // স্ক্রিনে ৬dp-তে (root প্যাডিং ৪dp + ফ্রেম
            // মার্জিন ২dp), তাই সারির বাম থেকে ৬dp বাদ।
            val toolsRowLeftPx = Math.round((anchoredSpacing.toolsRowLeftDp - 6f) * density)
            val toolsRowWidthPx = Math.round(anchoredSpacing.toolsRowWidthDp * density)
            val menuPadLeftPx = Math.round(anchoredSpacing.menuPadLeftDp * density)
            val micPadLeftPx = Math.round(anchoredSpacing.micPadLeftDp * density)
            val menuButton = makeToolbarIconButton(
                // v2.7.48 (2a) — CLIPBOARD মোডেও প্যানেল
                // খোলা থাকে, তাই মেনু ✕ দেখায়।
                if (toolbarPanelOpen || modePanelOpen || mode == Mode.CLIPBOARD) R.drawable.ic_close else R.drawable.ic_menu_hamburger, 4
            ) {
                if (isVoiceListening || micAnimState != 0 || voiceFileProcessing) cancelVoiceTyping()
                else if (modePanelOpen) closeModePanel()
                // v2.7.48 (2a) — ✕ চাপলে Clipboard প্যানেল
                // বন্ধ হয়ে অক্ষরের কীবোর্ডে ফেরে।
                else if (mode == Mode.CLIPBOARD) closePanelMode()
                else toggleToolbarPanel()
            }
            // v2.10.8 — বাটনের কিনারাই মার্জিন (মুরাদ, 10 Dec
            // 2026): মেনু বাটনের বাম কিনারা ৬dp = "১"/"Q"-এর
            // বাম কিনারা; মাইক বাটনের ডান কিনারা W-৬dp = "০"-র
            // ডান কিনারা (নিচে root.addView-এ টুলবারের ২dp
            // সাইড ইনসেট দেখো — root প্যাডিং ৪dp + ২dp = ৬dp,
            // কি-রো-র মতোই)। v2.10.3-এর আইকন-কিনারা মেলানোটা
            // ভুল প্রমাণিত হয়েছে, বাটনের কিনারাই আসল মার্জিন।
            // v2.10.10 — মেনু আইকন অ্যাঙ্কর করা: বাম কিনারা
            // ৮dp-তে (১/Q-র উপরে) — বাম প্যাডিং ২dp ফিক্সড
            // (উপরে anchoredSpacing দেখো)।
            // v2.7.52 (1) — মেনু আইকন toolbarIconSizeDp() আকারে;
            // বাটনের বাম কিনারা ৬dp-ই থাকে, আইকনের বাম প্যাডিং
            // এখন anchoredSpacing থেকে (v2.10.10 — ২dp ফিক্সড)।
            // v2.7.52-MENU-ICON-SCALE
            val menuIconDp = toolbarIconSizeDp()
            val menuPadV = (stripH - menuIconDp) / 2
            // v2.10.33 — মেনু বাটন এক কি-সেল প্রশস্ত; আইকন
            // সেলের মাঝখানে (anchoredSpacing-এর কেন্দ্রেই)।
            val menuCellW = menuCellWidthPx()
            menuButton.setPadding(menuPadLeftPx, dp(menuPadV), menuCellW - menuPadLeftPx - dp(menuIconDp), dp(stripH - menuIconDp - menuPadV))
            menuButtonView = menuButton
            toolbar.addView(
                menuButton,
                LinearLayout.LayoutParams(menuCellW, dp(stripH))
            )
            // v2.10.10 — মাঝের টুলের ওভারলে সারি (টুলবারের
            // সন্তান নয় — নিচে toolbarFrame-এ টুলবারের পরে
            // যোগ হবে): S-চওড়া সেল, আইকন সেলের মাঝখানে।
            // মেনু/মাইক আইকন অ্যাঙ্কর করা থাকায় প্রথম/শেষ
            // সেল সাইড বাটনের ভেতরে ঢুকে যায় (৩৬০dp-এ
            // প্রথম সেল ৩৭.৯–৭৭.৮dp, মেনু বাটন ৬–৫৪dp)।
            // ব্যাকগ্রাউন্ড নেই — নিচের টুলবারের রংই দেখায়
            // (ড্র্যাগের হাইলাইটও), উচ্চতা টুলবারের মতোই ৩২dp।
            val toolsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            toolbarToolsRowView = toolsRow
            for (item in toolbarOrder) {
                val type = toolbarItemType(item) ?: continue
                val iconRes = toolbarItemIconRes(item)
                val label = toolbarItemGlyph(item)
                val view = if (iconRes != null) {
                    // v2.7.52 (1) — টুলবার টুল আইকন
                    // toolbarIconSizeDp() আকারে রেন্ডার হবে
                    // (৩২dp বাটনে প্যাডিং কমিয়ে)।
                    // v2.7.52-TOOLBAR-TOOL-ICON
                    makeToolbarIconButton(
                        iconRes,
                        (stripH - toolbarIconSizeDp()) / 2,
                        iconPaddingHDp = maxOf(2, ((anchoredSpacing.spacingDp - toolbarIconSizeDp()) / 2).toInt())
                    ) { onSpecialKey(type) }
                } else {
                    makeToolbarButton(label ?: "") { onSpecialKey(type) }
                }
                // v2.7.48 (3) — উইন্ডো খোলা থাকলে আইকন ধূসর
                // থাকে (চাপের ripple-এর বদলে স্থায়ী ধূসর)।
                if (isToolbarToolActive(item)) view.background = toolbarActiveBg()
                // v2.5.17 — টুলবার আইকন long-press করে ধরে প্যানেলের
                // দিকে টানলে সেটা টুলবার থেকে সরে (লুকানো) যাবে।
                // v2.10.3 — Emoji ফিক্সড (মেনু বাটনের পরের প্রথম
                // বাটন): long-press ড্র্যাগ নেই — সরানো/সরিয়ে
                // ফেলা যাবে না।
                if (item != "emoji") {
                    view.setOnLongClickListener {
                        startToolbarDrag(view, item)
                        true
                    }
                }
                toolsRow.addView(
                    view,
                    LinearLayout.LayoutParams(0, dp(stripH), 1f)
                )
                toolbarButtonViews[item] = view
            }
            // v2.10.14 (4) — ফিক্সড "◐" বাটন তোলা হলো (মুরাদ:
            // এক হাতের মোড তাঁর টুলবারে ফিক্সড থাকবে না — যার
            // দরকার সে More Features প্যানেল থেকে ড্র্যাগ করে
            // তুলবে)। "onehanded" এখন টুলবার আইটেম
            // (toolbarItemType / TOOLBAR_ITEMS দেখো); ফাংশন
            // (toggleOneHanded, ৮০% চওড়া) অপরিবর্তিত।
            // v2.7.7 — ইউনিফায়েড স্ট্রিপের মাঝের কন্টেইনার
            // (৩/৪/৫/৬): টুলবারের আইটেমগুলোর জায়গায়, অবস্থা
            // অনুযায়ী এতে ওয়ার্ড সাজেশন, ভয়েস স্ট্যাটাস
            // ("এখনই বলুন"/"লেখা হচ্ছে"), বা কপি-চিপ দেখায়;
            // মেনু অবস্থায় লুকানো থাকে আর টুলবারের আইটেমগুলোই
            // দেখায়। প্রস্থ = মাঝের পুরোটা (মেনু/মাইক
            // ফিক্সড ৪৮dp করে, v2.7.43 (6)), তাই স্ট্রিপের মোট
            // প্রস্থ/উচ্চতা (৩২dp) সব অবস্থায় একই থাকে।
            val center = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                // v2.10.11 (1) — INVISIBLE, GONE নয়: লুকানো
                // অবস্থাতেও ওজন ১f ধরে রাখে, মাইক ডানে থাকে।
                visibility = View.INVISIBLE
            }
            toolbarCenterView = center
            val suggestionsBox = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                visibility = View.GONE
            }
            suggestionsContainerView = suggestionsBox
            // v2.7.13 (২) — Gboard-ধাঁচে ৩ কলাম: কলামগুলোর
            // মাঝে ভার্টিকাল ডিভাইডার লাইন (দাগ)।
            repeat(3) { i ->
                if (i > 0) {
                    val div = View(this).apply {
                        setBackgroundColor(Color.parseColor("#5F6368"))
                    }
                    suggestionDividers.add(div)
                    suggestionsBox.addView(
                        div,
                        LinearLayout.LayoutParams(dp(1), dp(stripH - 14)).apply {
                            setMargins(dp(6), 0, dp(6), 0)
                        }
                    )
                }
                val tv = TextView(this).apply {
                    gravity = Gravity.CENTER
                    // v2.10.33 — সাজেশন স্লট অনুপাতে (suggestionTextSp)।
                    textSize = suggestionTextSp()
                    setTextColor(suggestionColor())
                    setPadding(dp(4), dp(6), dp(4), dp(6))
                    // v2.7.20 (3) — index-based click: a
                    // Learned entry is NOT a normal commit (see
                    // onSuggestionSlotClicked) — and the view text
                    // may hold a newline (two-line display), so
                    // the real value comes from suggestionSlots,
                    // not from the text.
                    setOnClickListener { onSuggestionSlotClicked(i, it) }
                    // v2.7.29 (১) — long-press: ডিকশনারিতে নেই
                    // এমন শব্দ সেভ + কমিট (পপআপসহ); থাকলে শুধু
                    // কমিট। true ফেরে — ট্যাপ চলে না।
                    setOnLongClickListener { onSuggestionSlotLongClicked(i, it) }
                }
                suggestionViews.add(tv)
                suggestionsBox.addView(
                    tv,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
            }
            center.addView(
                suggestionsBox,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            // v2.7.24 (১) — no-input মেসেজের সেন্টার-ভিউ: এক
            // লাইনে, মাঝখানে, 16sp ("এখনই বলুন"/"লেখা হচ্ছে"-র
            // সমান, v2.7.37 (5))। নরমাল (v2.7.36 (7) — বোল্ড
            // শুধু ডিকশনারিতে থাকা সাজেশন শব্দে)। শুধু no-input
            // অবস্থায় দৃশ্যমান (updateStripState)।
            val noInputTextView = TextView(this).apply {
                gravity = Gravity.CENTER
                // v2.10.33 — নো-ইনপুট ফন্ট অনুপাতে (stripStatusTextSp)।
                textSize = stripStatusTextSp()
                setTypeface(null, Typeface.NORMAL)
                setTextColor(textColor())
                // v2.7.36 (6) — এক লাইনেই থাকবে (সাইজ এখন
                // 14sp ফিক্সড — ছোট হয় না)।
                isSingleLine = true
                visibility = View.GONE
            }
            voiceNoInputView = noInputTextView
            center.addView(
                noInputTextView,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            // v2.7.35 (6) — ভয়েস স্ট্যাটাস লেখা ("এখনই বলুন"/
            // "লেখা হচ্ছে"): center-এর মাঝখানে — ✕ (মেনু বাটন)
            // আর মাইকের ঠিক মাঝে। শুধু নির্দেশক — ক্লিক করা
            // যায় না, ✕ নেই। পুরনো Cancel ইউনিটের জায়গায়।
            // v2.7.37 (5) — 16sp ফিক্সড, নরমাল।
            val voiceStatusText = TextView(this).apply {
                gravity = Gravity.CENTER
                // v2.10.33 — ভয়েস স্ট্যাটাস ফন্ট অনুপাতে (stripStatusTextSp)।
                textSize = stripStatusTextSp()
                setTypeface(null, Typeface.NORMAL)
                setTextColor(textColor())
                isSingleLine = true
                visibility = View.GONE
            }
            voiceStatusTextView = voiceStatusText
            center.addView(
                voiceStatusText,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            // v2.7.24 (২) — ডিকশনারি এন্ট্রির সেন্টার-ভিউ:
            // সেন্টারের পুরো চওড়া জুড়ে একা দেখায় (৩-স্লট
            // বক্স তখন লুকানো)। ট্যাপে ওই স্লটের কমিট চলে।
            val dictTextView = TextView(this).apply {
                gravity = Gravity.CENTER
                // v2.10.33 — ডিকশনারি সেন্টার অনুপাতে।
                textSize = suggestionTextSp()
                setTextColor(suggestionColor())
                setPadding(dp(4), dp(6), dp(4), dp(6))
                visibility = View.GONE
                setOnClickListener {
                    val idx = suggestionSlots.indexOfFirst {
                        it.kind == SuggestionSlotKind.DICT || it.kind == SuggestionSlotKind.LEARNED
                    }
                    // v2.7.25 (F5) — ডিকশনারি স্লট না থাকলে
                    // নীরবে ফিরো না — জোর করে মেনুতে ফেরাও।
                    if (idx >= 0) onSuggestionSlotClicked(idx, it) else forceStripToMenus()
                }
                // v2.7.29 (১) — সেন্টার-ভিউ long-press: এন্ট্রি
                // ডিকশনারিতে আছেই, তাই শুধু কমিট (সেভ নয়)।
                setOnLongClickListener {
                    val idx = suggestionSlots.indexOfFirst {
                        it.kind == SuggestionSlotKind.DICT || it.kind == SuggestionSlotKind.LEARNED
                    }
                    if (idx >= 0) onSuggestionSlotLongClicked(idx, it) else { forceStripToMenus(); true }
                }
            }
            dictCenterView = dictTextView
            center.addView(
                dictTextView,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            // v2.7.35 (6) — (এই জায়গার পুরনো Cancel-ইউনিটের নোট তোলা হলো।)
            // Clipboard preview chip (v2.2): কপি করা লেখার ছোট
            // প্রিভিউ; চাপলে পুরো লেখা পেস্ট হয়। v2.7.7 — আর
            // সাজেশন বারের ডানদিকে নয়, স্ট্রিপের মাঝখানে (৫)।
            // চেপে ধরলে (লং-প্রেস) পেস্ট না করে চিপটা সরিয়ে
            // ফেলা যায় — টুলবারের মেনু ফিরে আসবে।
            // v2.7.8 (৬/৭) — চিপ এখন হরাইজন্টাল LinearLayout:
            // আইকন (ImageView) আর লেখা (TextView) লাগোয়া, আর
            // পুরো চিপের gravity CENTER — আইকন+লেখা একসাথে
            // স্ট্রিপের মাঝখানে থাকে (আগে TextView-এর compound
            // drawable ছিল — আইকন বামে আটকে থাকত, লেখা মাঝখানে,
            // মাঝে ফাঁকা জায়গা — মুরাদের ০৯:১৯-এর ছবি)।
            // লেখা বোল্ড (৭) — setTypeface(null, BOLD)।
            val chipText = TextView(this).apply {
                // v2.10.33 — চিপের লেখা অনুপাতে।
                textSize = chipTextSp()
                // v2.7.36 (7) — চিপ নরমাল (বোল্ড শুধু
                // ডিকশনারিতে থাকা সাজেশন শব্দে)।
                setTypeface(null, Typeface.NORMAL)
                setTextColor(suggestionColor())
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
                maxWidth = dp(280)
            }
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(6), dp(6), dp(6))
                // v2.7.5 — চিপ ট্রান্সপারেন্ট (ধূসর ব্যাকগ্রাউন্ড
                // তুলে দেওয়া)।
                background = null
                visibility = View.GONE
                addView(
                    ImageView(this@NexaKeyboardService).apply {
                        setImageResource(R.drawable.ic_paste)
                        imageTintList =
                            android.content.res.ColorStateList.valueOf(suggestionColor())
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    },
                    LinearLayout.LayoutParams(dp(chipIconSizeDp()), dp(chipIconSizeDp()))
                )
                addView(
                    chipText,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
                setOnClickListener { onClipboardChipClicked() }
                setOnLongClickListener {
                    lastPastedClipboardText = clipboardFullText
                    clipboardChipDirty = true
                    clipboardFullText = null
                    updateSuggestions()
                    true
                }
            }
            clipboardChipTextView = chipText
            clipboardChipView = chip
            center.addView(
                chip,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            // v2.10.18 (3) — নম্বর/ইমেইল চিপ (সর্বোচ্চ ২টা):
            // পুরো লেখার চিপের পরে — চাপলে শুধু ওই
            // নম্বর/ইমেইলটাই পেস্ট হয়। WRAP_CONTENT (ওজন
            // নেই): নিজের চওড়া নেবে, বাকিটা পুরো লেখার
            // চিপের; GONE থাকলে জায়গা নেয় না।
            // v2.10.30 — পেস্ট আইকন নয়: ফোন নম্বরে ফোন আইকন,
            // ইমেইলে খাম আইকন (মুরাদ); তিনটা চিপ একসাথে
            // ধরাতে ফন্ট/আইকন/প্যাডিং একটু ছোট।
            val entityViews = mutableListOf<LinearLayout>()
            val entityTextViews = mutableListOf<TextView>()
            val entityIconViews = mutableListOf<ImageView>()
            for (i in 0 until 2) {
                val et = TextView(this).apply {
                    textSize = chipTextSp()
                    setTypeface(null, Typeface.NORMAL)
                    setTextColor(suggestionColor())
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxWidth = dp(104)
                }
                val eicon = ImageView(this).apply {
                    setImageResource(R.drawable.ic_phone_chip)
                    imageTintList =
                        android.content.res.ColorStateList.valueOf(suggestionColor())
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
                entityIconViews.add(eicon)
                val echip = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    background = null
                    visibility = View.GONE
                    addView(
                        eicon,
                        LinearLayout.LayoutParams(dp(chipIconSizeDp()), dp(chipIconSizeDp()))
                    )
                    addView(
                        et,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    )
                }
                val idx = i
                echip.setOnClickListener { onClipboardEntityClicked(idx) }
                echip.setOnLongClickListener {
                    // v2.10.30 — হোল্ড করে বাদ দিলেও তিনটা চিপই
                    // যাবে (মুরাদ, ১১ ডিসেম্বর ২০২৬): দাগ পুরো
                    // কপি করা লেখায়, শুধু এই entity-তে নয়।
                    if (clipboardEntityTexts.getOrNull(idx) != null) {
                        lastPastedClipboardText =
                            clipboardFullText ?: clipboardEntityTexts[idx]
                        clipboardChipDirty = true
                        updateSuggestions()
                    }
                    true
                }
                entityViews.add(echip)
                entityTextViews.add(et)
                center.addView(
                    echip,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            clipboardEntityChipViews = entityViews
            clipboardEntityChipTextViews = entityTextViews
            clipboardEntityChipIconViews = entityIconViews
            toolbar.addView(
                center,
                // v2.7.40 (3) — সেন্টার ওজন ১f: টুল দেখা গেলে
                // সেন্টার INVISIBLE (v2.10.11 (1) — GONE নয়:
                // GONE হলে ওজন মরে মাইক মেনুর পাশে চলে আসে,
                // v2.10.10-এর রিগ্রেশন), আর সেন্টার দেখা গেলে
                // টুলগুলো GONE — তাই দেখা অবস্থায় সেন্টারই
                // একমাত্র ওজন-ভিউ, মাঝের পুরো চওড়া পায়
                // (ওজনের মানের উপর নির্ভর করে না)।
                LinearLayout.LayoutParams(0, dp(stripH), 1f)
            )
            center.setOnDragListener { v, event -> onToolbarDrag(event, v.x) }
            // v2.7.35 (6) — পুরনো ভয়েস Cancel ইউনিট ("শুনছি/
            // লিখছি + ✕", মাইকের বামের বাটন) তোলা হলো — এখন
            // স্ট্যাটাস লেখা center-এ ("এখনই বলুন"/"লেখা হচ্ছে"),
            // আর ক্যানসেল ☰ মেনু বাটনে (✕ হয়ে যায়)।
            // v2.3 — mic at the TOP-RIGHT of the toolbar, like Gboard
            // (it used to sit in the bottom letter row).
            // v2.5.16 — WhatsApp-ধাঁচের মাইক vector আইকন (🎤/🔴
            // emoji নয়); শুনতে থাকলে আইকন লাল tint হয়।
            // v2.7.6 — মাইক স্পেশাল: অন্য টুলবার আইকনের চেয়ে
            // বড় (৩০dp) — ভয়েস টাইপিং এই কীবোর্ডের বিশেষ
            // ফিচার বলে। (v2.7.13 (৩) — গোল ব্যাকগ্রাউন্ড তোলা।)
            // চেপে ধরলে (লং-প্রেস) ভয়েস ক্যান্সেল হয় (সাজেশন
            // বারের Cancel বাটন তুলে দেওয়া হয়েছে)।
            // v2.7.10 (৩) — মাইক ছোট করা হয়নি (padding 0):
            // v2.7.6-এ মুরাদের কথায় ইচ্ছা করে বড় + স্পেশাল করা।
            // v2.7.13 (৩) — গোল ব্যাকগ্রাউন্ড তোলা (মুরাদ
            // ১৭:৪০): মাইক আইকন (৩০dp) এমনিতেই বড় বলে স্পষ্ট
            // দেখা যায় — পেছনের নীল গোল রঙ আর নেই, বাটন
            // ট্রান্সপারেন্ট (makeToolbarIconButton-এর মতোই)।
            // v2.7.35 (5) — মাইকেও ধূসর ট্যাপ-ব্যাকগ্রাউন্ড
            // (মুরাদের নিয়ম: যেকোনো ক্লিকযোগ্য জায়গায় ধূসর
            // আসবে) — পালস অ্যানিমেশন + ভাইব্রেশন আগের মতোই
            // থাকবে, ধূসর তার সাথে যোগ হলো। v2.7.28-এর
            // ripple=false বাদ গেল।
            val micButton = makeToolbarIconButton(R.drawable.ic_mic_big, 0) { toggleVoiceTyping() }
            // v2.10.8 — মাইক বাটনের ডান কিনারা W-৬dp = "০"-র
            // ডান কিনারা (টুলবারের ২dp সাইড ইনসেট)।
            // v2.10.10 — মাইক আইকন অ্যাঙ্কর করা: ডান কিনারা
            // W−৮dp-তে (০-র উপরে) — বাম প্যাডিং ১৬dp ফিক্সড
            // (উপরে anchoredSpacing দেখো)।
            // v2.10.33 — মাইক আইকন অনুপাতে (micIconSizeDp),
            // স্ট্রিপের মাঝখানে খাড়াভাবে সেন্টার।
            val micIconDp = micIconSizeDp()
            val micPadV = (stripH - micIconDp) / 2
            micButton.setPadding(micPadLeftPx, dp(micPadV), dp(48) - micPadLeftPx - dp(micIconDp), dp(stripH - micIconDp - micPadV))
            micButton.setOnLongClickListener {
                cancelVoiceTyping()
                true
            }
            micButtonView = micButton
            updateMicIcon()
            // v2.7.3 — rebuild-এ মাইক বাটন নতুন ভিউ হয়; ভয়েস
            // চলতে থাকলে অ্যানিমেশন আবার চালাও (পুরনো animator
            // পুরনো ভিউকে ধরে থাকে, তাই আগে ছেড়ে দিতে হয়)।
            // v2.7.23 (৩) — v2.7.21-এ তোলা পালস ফিরছে
            // (দোলা v2.7.37 (9)-এ তোলা)।
            val animState = micAnimState
            micAnimator?.cancel()
            micAnimator = null
            micButtonView?.apply { scaleX = 1f; scaleY = 1f; rotation = 0f }
            when (animState) {
                1 -> startMicAnimationListening()
                2 -> startMicAnimationWriting()
            }
            // v2.7.4 — AI বাটনের busy অ্যানিমেশন rebuild-এও চলতে
            // থাকে (মাইক অ্যানিমেশনের ধাঁচে)।
            aiBusyKey?.let { startAiBusy(it) }
            toolbar.addView(
                micButton,
                LinearLayout.LayoutParams(stripSideW, dp(stripH))
            )
            toolbarView = toolbar
            toolbar.setOnDragListener { _, event -> onToolbarDrag(event) }
            // v2.10.9 (6) — টুলবার ড্র্যাগের ইনসারশন গাইড:
            // প্যানেলের panelFrame-এর মতোই — টুলবারকে
            // FrameLayout-এ মুড়ে তার ওপরে ৩dp চওড়া খাড়া দাগ
            // (textColor) ভাসাও; টুলবারের নিজের লেআউট নড়ে
            // না, ২dp সাইড ইনসেট এখন ফ্রেমের (নিচে দেখো)।
            val toolbarDragIndicator = View(this).apply {
                setBackgroundColor(textColor())
                visibility = View.GONE
            }
            toolbarDragIndicatorView = toolbarDragIndicator
            val toolbarFrame = FrameLayout(this).apply {
                addView(
                    toolbar,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    )
                )
                // v2.10.10 — মাঝের টুলের ওভারলে সারি: টুলবারের
                // পরে (উপরে) বসে, তাই প্রথম/শেষ টুলের সেল
                // মেনু/মাইক বাটনের সাথে ওভারল্যাপ করা জায়গায়
                // টুল আইকনের টাচ জেতে (ওই জায়গায় সাইড
                // বাটনের শুধু খালি প্যাডিং থাকে — আইকন
                // (মেনু ৮–২৮dp, মাইক W−৩৮–W−৮dp) সেলের
                // বাইরে, ঢাকা পড়ে না)। ড্র্যাগ লিসনার
                // center-এর ধাঁচে (v.x অফসেট)।
                addView(
                    toolsRow,
                    FrameLayout.LayoutParams(toolsRowWidthPx, dp(stripH)).apply {
                        leftMargin = toolsRowLeftPx
                        gravity = Gravity.TOP or Gravity.START
                    }
                )
                toolsRow.setOnDragListener { v, event -> onToolbarDrag(event, v.x) }
                addView(toolbarDragIndicator)
            }

            // v2.7.5 — ফিচার প্যানেল: টুলবারের নিচে খোলে
            // (অক্ষরের সারির জায়গায়) — মেনু চাপলে টুলবার
            // নড়ে না; শুরুতে লুকানো (GONE)।
            val panel = buildToolbarPanel()
            toolbarPanelView = panel
            // v2.7.41 (1) — Mode মেনু প্যানেল (টুলবার প্যানেলের
            // মতোই অক্ষরের সারির জায়গায় খোলে)।
            val modePanel = buildModePanel()
            modePanelView = modePanel
            // v2.5.14 — সাজেশন বার উপরে, টুলবার তার নিচে।
            // v2.10.8 — টুলবারের কিনারা কি-রো-র কিনারায়
            // (মুরাদ, 10 Dec 2026): মেনু বাটনের বাম কিনারা
            // ৬dp-তে, মাইক বাটনের ডান কিনারা W-৬dp-তে — কি-রো
            // (root প্যাডিং ৪dp + কি-মার্জিন ২dp)-র মতোই।
            // দুই পাশে সমান ইনসেট বলে ভেতরের প্রতিসাম্য
            // অপরিবর্তিত — মেনু/মাইক বাটনের চওড়া (৪৮dp)
            // একটুও বদলায়নি, শুধু মাঝের টুলগুলো মোট ৪dp
            // সরু হলো (ওজন-ভাগে)। v2.10.10 — ভেতরের দূরত্ব
            // এখন সবাই সমান, প্রান্ত অ্যাঙ্কর করা (মেনু
            // আইকন ১/Q-র উপরে, মাইক আইকন ০-র উপরে)।
            root.addView(
                toolbarFrame,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(2)
                    marginEnd = dp(2)
                }
            )
            root.addView(panel)
            root.addView(modePanel)
        }

        // v2.7.1 — অক্ষর/প্যাডের সারিগুলো আলাদা কন্টেইনারে:
        // ফিচার প্যানেল খোলা থাকলে এটা লুকিয়ে যায় (প্যানেল তার
        // জায়গা নেয়), নইলে দেখায় — মোট উচ্চতা একই থাকে।
        val rowsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (toolbarPanelOpen || modePanelOpen) View.GONE else View.VISIBLE
        }
        rowsContainerView = rowsContainer
        when (mode) {
            Mode.BANGLA, Mode.ENGLISH -> addLetterRows(rowsContainer)
            Mode.SYMBOLS -> addSymbolRows(rowsContainer)
            Mode.EMOJI -> addEmojiRows(rowsContainer)
            Mode.CLIPBOARD -> addClipboardRows(rowsContainer)
            Mode.PHRASES -> addPhraseRows(rowsContainer)
        }
        // v2.10.16 (5) — সাজেশন বার (স্ট্রিপ) আর কীবোর্ডের সারির
        // মাঝখানে একটু ফাঁকা (৪dp), যাতে কোনটা কীবোর্ড আর
        // উপরেরটা সাজেশন বার — পরিষ্কার বোঝা যায়।
        root.addView(
            rowsContainer,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )
        // v2.5.14 — rebuild-এর পরেও স্ট্রিপের visibility ঠিক থাকুক
        // (refreshKeyboard-এ onStartInputView চলে না)।
        updateSuggestions()
        // v2.5.17 — নিচের ন্যাভিগেশন বার কীবোর্ডের রঙে (Gboard-এর মতো)।
        applyWindowColors()
        // v2.10.12 (8) — এক হাতে চালানো: সরু মোডে পুরো ভিউ
        // ৮০% চওড়ায় এক পাশে (পাশের স্ট্রিপসহ)।
        return wrapOneHanded(root)
    }

    /** v2.10.35 — Key style প্রয়োগ (এক জায়গায়): Outline
     *  হলে ফিল স্বচ্ছ + চারদিকে ১dp আউটলাইন (থিম অনুযায়ী
     *  রং — ডার্কে হালকা ধূসর, লাইটে মাঝারি ধূসর, যাতে
     *  দুই থিমেই পরিষ্কার দেখা যায়); Grey হলে আগের ফিলই। */
    private fun applyKeyStyle(d: GradientDrawable, fill: Int): GradientDrawable =
        d.apply {
            if (keyStyle == "outline" &&
                SettingsStore.isKeyShadingEnabled(this@NexaKeyboardService)
            ) {
                setColor(Color.TRANSPARENT)
                setStroke(
                    dp(1),
                    if (darkTheme) Color.parseColor("#80868B")
                    else Color.parseColor("#9AA0A6")
                )
            } else {
                setColor(fill)
            }
        }

    private fun keyBackground(isSpecial: Boolean, isEnter: Boolean = false): GradientDrawable =
        applyKeyStyle(
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = if (keyShape == "square") 0f else dp(10).toFloat()
            },
            when {
                isEnter -> enterBg()
                isSpecial -> specialBg()
                else -> keyBg()
            }
        )

    /** Flat toolbar button: same background as the keyboard, no key box.
     *  v2.7.3 — গ্লিফ বাটন (Grammar/Ask AI/Rewrite/Undo/Redo) আগে
     *  15f ছিল — 24dp ভেক্টর আইকনের (যেমন ক্লিপবোর্ড) চেয়ে অনেক
     *  ছোটো দেখাত; এখন 24f — আইকন বাটনগুলোর সমান বড়ো। */
    // v2.7.34 (4) — টুলবার ট্যাপ-ফিডব্যাকের শেপ সেটিংসের keyShape
    // মানে (Rounded → 10dp গোল কোণা, Square → 0 — কিবোর্ডের
    // কি-প্রেসের ব্যাকগ্রাউন্ডের মতোই)। আগের oval মাস্ক চওড়া
    // বাটন সেলে টেনে ডিম্বাকার হতো (মুরাদ, 4 Dec 03:52) — oval
    // পুরো তোলা হলো। মাইক বাদ — মাইক স্পেশাল, ripple=false দিয়ে
    // বানানো হয়।
    private fun toolbarRippleBg(): android.graphics.drawable.RippleDrawable {
        val color = if (darkTheme) Color.argb(0x66, 0x9A, 0xA0, 0xA6)
            else Color.argb(0x55, 0x5F, 0x63, 0x68)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = if (keyShape == "square") 0f else dp(10).toFloat()
            setColor(Color.WHITE)
        }
        return android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(color), null, mask
        )
    }

    // v2.7.48 (3) — খোলা উইন্ডোর টুল আইকনের স্থায়ী ধূসর
    // ব্যাকগ্রাউন্ড: toolbarRippleBg-এর ধূসর রঙেরই সলিড
    // সংস্করণ — চাপের ধূসর আর খোলা-অবস্থার ধূসর একই
    // দেখাবে; keyShape অনুযায়ী গোল/চৌকো। চাপলেও ripple
    // থাকে (RippleDrawable-র content-ই ধূসর)।
    private fun toolbarActiveBg(): android.graphics.drawable.RippleDrawable {
        val grey = if (darkTheme) Color.argb(0x66, 0x9A, 0xA0, 0xA6)
            else Color.argb(0x55, 0x5F, 0x63, 0x68)
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = if (keyShape == "square") 0f else dp(10).toFloat()
            setColor(grey)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = if (keyShape == "square") 0f else dp(10).toFloat()
            setColor(Color.WHITE)
        }
        return android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(grey), content, mask
        )
    }

    // v2.7.50 (4) — হেডার বাটন (Clipboard-এর Clear/Edit/Done):
    // দেখলেই চাপা যায় বোঝাতে দৃশ্যমান বাটন-আকৃতি — keyShape
    // মানা গোলাকার বর্ডার + হালকা ধূসর ভরাট; চাপলে ripple।
    private fun headerButtonBg(): android.graphics.drawable.RippleDrawable {
        // v2.7.52 (6) — ফিল ট্রান্সপারেন্ট (মুরাদ, ২১:০০): হালকা
        // ধূসর ফিল তোলা — শুধু আউটলাইন/বর্ডার + ripple থাকবে।
        // v2.7.52-HEADER-BTN-TRANSPARENT
        val ripple = if (darkTheme) Color.argb(0x66, 0x9A, 0xA0, 0xA6)
            else Color.argb(0x55, 0x5F, 0x63, 0x68)
        val stroke = Color.argb(
            0x99, Color.red(textColor()), Color.green(textColor()), Color.blue(textColor())
        )
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = if (keyShape == "square") 0f else dp(10).toFloat()
            setColor(Color.TRANSPARENT) // v2.7.52 (6) — v2.7.52-HEADER-BTN-FILL
            setStroke(dp(1), stroke)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = if (keyShape == "square") 0f else dp(10).toFloat()
            setColor(Color.WHITE)
        }
        return android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(ripple), content, mask
        )
    }

    // v2.7.48 (3) — এই টুলের উইন্ডো কি খোলা আছে (তাহলে
    // আইকন ধূসর থাকবে)? Mode → প্যানেল খোলা; Clipboard/
    // Dictionary → ওই মোডে আছি। ☰/মাইক এখানে আসে না।
    private fun isToolbarToolActive(item: String): Boolean {
        return when (item) {
            "mode" -> modePanelOpen
            "clipboard" -> mode == Mode.CLIPBOARD
            "emoji" -> mode == Mode.EMOJI
            "onehanded" -> oneHandedSide != 0
            else -> false
        }
    }

    private fun makeToolbarButton(label: String, ripple: Boolean = true, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 24f
            isAllCaps = false
            minimumHeight = 0
            setTextColor(textColor())
            background = if (ripple) toolbarRippleBg() else null
            setPadding(0, 0, 0, 0)
            setOnClickListener { onClick() }
        }

    /** Flat toolbar icon button (v2.5.16): grey monochrome vector
     *  icon, tinted textColor() — no coloured emoji. */
    /** v2.7.10 (৩) — টুলবার আইকন Ask AI-এর সমান সাইজে:
     *  Ask AI-এর "✦" গ্লিফ 24sp-তে ~১৮dp উঁচু দেখায়; vector
     *  আইকনগুলো 32dp সেলে intrinsic 24dp-তে বড় দেখাত।
     *  padding (৭dp চারদিকে) দিয়ে কনটেন্ট ১৮dp করা হলো —
     *  আকৃতি একই, টাচ-এরিয়া একই (32dp সেল অক্ষত; scaleX/
     *  scaleY দিলে হিট-এরিয়া ছোট হয়ে মিসড-ট্যাপ হতো)।
     *  মাইক বাদে — সেটা v2.7.6-এ ইচ্ছা করে বড় + স্পেশাল
     *  করা, তার কলে iconPaddingDp = 0 পাস করা হয়। */
    private fun makeToolbarIconButton(
        iconRes: Int,
        iconPaddingDp: Int = 7,
        ripple: Boolean = true,
        iconPaddingHDp: Int = iconPaddingDp,
        onClick: () -> Unit
    ): ImageButton =
        ImageButton(this).apply {
            setImageResource(iconRes)
            setColorFilter(textColor())
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = if (ripple) toolbarRippleBg() else null
            setPadding(dp(iconPaddingHDp), dp(iconPaddingDp), dp(iconPaddingHDp), dp(iconPaddingDp))
            setOnClickListener { onClick() }
        }

    /**
     * One FLAT Gboard-style key: the big main letter (26sp) centred
     * in the key — v2.5.18-এ কি-তে অক্ষর ছাড়া আর কিছু থাকে না
     * (ছোট alt চিহ্ন হাইড, Gboard-এর মতো নিট অ্যান্ড ক্লিন)।
     * The key itself has a TRANSPARENT background (no box at all);
     * only the spacebar and Enter key get a pill background via [bg].
     *
     * Tap types the main letter. Long-press opens the alt popup
     * ([onLongClick] gets the key view as anchor); picking an item
     * in the popup types the secondary symbol. If [holdRepeat] is
     * set (Delete key), the key uses touch handling instead of a
     * click: press deletes once, holding repeats it (see
     * startHoldRepeat), lifting the finger stops it — so a quick
     * tap still deletes exactly one character.
     */
    // v2.7.28 (৭) — কি-প্রেস preview বাবল: একটাই PopupWindow,
    // বারবার বানানো নয় (দ্রুত টাইপিংয়ে ভারী হতো); টেক্সট/
    // আইকন কন্টেন্ট চাপের কি অনুযায়ী বদলায়।
    // v2.7.29 (৩) — preview বাবল ডিলিট: কি-প্রেসের ধূসর
    // shade-ই ফিডব্যাক (বাবলের পপআপ/ভিউ/ফাংশন সব তোলা)।
    // v2.7.28 (৭) — Shift চেপে ধরে অন্য কি টাইপ করলে
    // refreshShiftVisual() শিফটের ব্যাকগ্রাউন্ড রিসেট করে
    // — চেপে থাকা Shift-এর pressed shade মুছে যেত। এই
    // ফ্ল্যাগ থাকলে রিসেটটা চাপের সময় হয় না।
    private var shiftKeyPressedVisual: Boolean = false

    // v2.7.28 (৭) — চাপা কি-র রং: স্বাভাবিক রং থেকে স্পষ্ট
    // আলাদা হতে হবে — স্পেস পিল (#5F6368) হলে আরও হালকা
    // (#80868B), স্বচ্ছ কি হলে #5F6368 (কালো ব্যাকগ্রাউন্ডে
    // চোখে পড়ে), সাদা কি হলে #E8EAED/#DADCE0।
    private fun keyPressedColor(hasPillBg: Boolean): Int = when {
        keyColour == "white" -> if (darkTheme) Color.parseColor("#E8EAED") else Color.parseColor("#DADCE0")
        hasPillBg -> if (darkTheme) Color.parseColor("#80868B") else Color.parseColor("#BDC1C6")
        darkTheme -> Color.parseColor("#5F6368")
        else -> Color.parseColor("#D0D0D0")
    }

    private fun makeKeyView(
        label: String,
        alt: String?,
        weight: Float,
        textSizeSp: Float,
        onClick: () -> Unit,
        onLongClick: ((View) -> Unit)? = null,
        bg: GradientDrawable? = null,
        textColorOverride: Int? = null,
        holdRepeat: (() -> Unit)? = null,
        // v2.5.16 — iconRes থাকলে লেখার বদলে ধূসর vector
        // আইকন দেখায় (🌐/😀-এর জায়গায়); rowHeightDp দিয়ে
        // সারির উচ্চতা বদলানো যায় (বাংলা কি ছোট করতে)।
        // v2.5.17 — iconSizeDp: Shift/Enter-এর তীর বড় (২৮dp)।
        iconRes: Int? = null,
        rowHeightDp: Int = keyHeightDp,
        iconSizeDp: Int = 24,
        sideMarginDp: Int = 2,
        // v2.7.2 — পিক্সেলে নিখুঁত উচ্চতা (বাংলা/ইংরেজি সমান
        // করতে): দিলে dp(rowHeightDp)-র বদলে এটাই কি-র উচ্চতা হয়।
        rowHeightPx: Int? = null,
        // v2.7.19 (৪) — contentBorder প্যারামিটার তোলা হলো:
        // কোনো কি-তেই আর বর্ডার নেই।
        // v2.7.15 (৪) — প্যাডের ".:?"-এর অক্ষরগুলোর মাঝে
        // ফাঁক (glyphSpacing, em এককে) — চাপানো দেখাত।
        glyphSpacing: Float = 0f,
        // v2.7.36 (2) — bold: লেবেল বোল্ড (↺ কার-বাতিল)।
        bold: Boolean = false,
        // v2.7.39 (2) — সোয়াইপে ওয়ার্ড ডিলিট: শুধু DELETE কি-তে
        // (অক্ষরের কীবোর্ড + চিহ্নের পেজ); প্যাডের ⌫-এ নয়।
        swipeWordDelete: Boolean = false,
        // v2.7.42 (4) — স্পেসবার পিল: ট্যাপ এরিয়া পুরো সারিই
        // থাকে (কি-র FrameLayout পুরো উচ্চতায়)।
        // v2.10.16 (2) — পিল ৮০% উচ্চতায় ছিল
        // (spacePillHeightFraction = 0.8f)।
        // v2.10.28 — মুরাদের নির্দেশে পিল পুরো উচ্চতায়
        // (1.0f): সব কি-তে শেডিংয়ের পর চিকন স্পেসবার
        // অন্য বাটনের পাশে গরমিল দেখাত।
        isSpacePill: Boolean = false,
        // v2.10.27 — bottomAlignContent প্যারামিটার তোলা
        // হলো: নিচের সারির সব কনটেন্ট এখন উল্লম্ব মাঝখানে
        // (স্পেসবারের লেবেল পিলের মাঝখানে, পাশের আইটেম
        // একই সেন্টার লাইনে — মুরাদ ১১ ডিসেম্বর ২০২৬)।
        // v2.7.51 (5) — commitOnDown: ইমোজি গ্রিডে false —
        // স্ক্রল করলে DOWN-কমিটে ইমোজি বসে যেত; false হলে
        // পরিষ্কার ট্যাপে (UP-এ) কমিট হয়। অক্ষরের কি-তে
        // true-ই থাকে (v2.7.42-এর DOWN-কমিট, দ্রুত টাইপিং)।
        commitOnDown: Boolean = true,
        // v2.10.8 — slidePopupOnMove: শুধু ডট (.) কি-তে true —
        // ট্যাপ করে স্লাইড করলেই (স্লপ পেরোলেই) alt পপআপ খুলে
        // স্লাইড-সিলেকশন শুরু হবে, লং-প্রেসের অপেক্ষা ছাড়াই।
        // লং-প্রেস পপআপ আর তার সেটিংস আগের মতোই থাকে — এটা
        // শুধু বাড়তি দ্রুত পথ, বদলি নয়।
        // শেষ প্যারামিটার — আগের positional কলগুলো না ভাঙতে।
        slidePopupOnMove: Boolean = false,
        // v2.10.12 (9) — স্পেসবার-স্লাইড কার্সর: শুধু SPACE কি-তে true।
        spaceSlide: Boolean = false,
        // v2.10.30 — exactAlign: কি-র মার্জিন LayoutParams-এ না
        // দিয়ে শেডিং বাক্সে ইনসেট হিসেবে বসে। মার্জিন ওজনের
        // জায়গা থেকে কাটে বলে সারিতে কি-র সংখ্যা অনুযায়ী একক
        // চওড়া বদলে যেত (Z সারি ৯ কি, নিচের সারি ৫ কি) —
        // বাক্সের প্রান্ত মিলত না (মুরাদের স্ক্রিনশটে ধরা)।
        // ইনসেটে ভিউয়ের চওড়া হুবহু ওজন×একক, বাক্স ভেতরে
        // ২dp/১dp সরে — সব সারির প্রান্ত একই গ্রিডে পড়ে।
        // শুধু ইংরেজি অক্ষর সারি + ইংরেজি নিচের সারিতে।
        exactAlign: Boolean = false,
    ): View {
        // v2.5.17 — Gboard-এর মতো overlap লেআউট: ছোট বিকল্প চিহ্ন
        // (৯sp, আগের সাইজই) কি-র উপরের ডান কোণে, আর মূল অক্ষর
        // (পূর্ণ সাইজ) কি-র মাঝখানে — একটার উপরে আরেকটা বসে,
        // তাই ছোট কি-তেও (বাংলা ০.৮/০.৬ স্কেল) লেখা আঁটে।
        // প্যাডিং/মার্জিন/আইকনের সাইজও আর ছোট করা হয় না।
        // v2.10.30 — exactAlign-এ বাক্সের ইনসেট (মার্জিনের
        // বদলে); উচ্চতায় মার্জিনের ২dp যোগ থাকে যাতে সারির
        // মোট উচ্চতা আগের মতোই থাকে।
        fun insetBox(d: android.graphics.drawable.Drawable?): android.graphics.drawable.Drawable? =
            if (d == null || !exactAlign) d else insetBoxDrawable(d, sideMarginDp)
        val key = FrameLayout(this).apply {
            // v2.7.42 (4) — স্পেসবারে bg কি-তে নয়, ভেতরের পিলে বসে
            // (নিচে spacePillView) — কি-র পটভূমি স্বচ্ছ থাকে।
            if (bg != null && !isSpacePill) background = insetBox(bg)
            else setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                0,
                (rowHeightPx ?: dp(rowHeightDp)) +
                    if (exactAlign) dp(keyVerticalMarginDp) * 2 else 0,
                weight
            ).apply {
                if (!exactAlign) {
                    setMargins(dp(sideMarginDp), dp(keyVerticalMarginDp), dp(sideMarginDp), dp(keyVerticalMarginDp))
                }
            }
            isClickable = true
            isFocusable = false
        }
        // v2.7.28 (৭) — চাপা কি-র shade: DOWN-এ কি-র রং
        // বদলায়; UP/CANCEL-এ সরে যায়। তিনটে টাচ-পথেই
        // (hold-repeat, glide, plain) একই হুক — কোনো কি বাদ
        // যায় না। long-press ফুটলে (alt পপআপ খুললে) shade
        // সরে যায় — পপআপের হাইলাইটই তখন ফিডব্যাক।
        // v2.7.29 (৩) — preview বাবল ডিলিট: shade-ই যথেষ্ট।
        val keyNormalBg: android.graphics.drawable.Drawable? = insetBox(bg)
        val keyHasPillBg = bg != null && keyColour != "white"
        fun makePressedBg() = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = keyCornerRadius()
            setColor(keyPressedColor(keyHasPillBg))
        }
        // স্পেস পিলের নিজের মার্জিন আছে — তার pressed bg-তে
        // ইনসেট নয় (দ্বিগুণ সরে যেত)।
        val keyPressedBg = insetBox(makePressedBg())
        val pillPressedBg = makePressedBg()
        // v2.7.29 (৩) — বাবল নেই: চাপের ফিডব্যাক শুধু shade।
        // v2.7.42 (4) — স্পেসবারের পিল: bg-টা কি-র নয়, ভেতরের
        // পিল ভিউয়ের — চাপের shade-ও পিলেই বদলায়। v2.10.14 (1) —
        // পিল এখন পুরো উচ্চতায় (চিকন নয়)।
        val spacePillView: View? = if (isSpacePill && bg != null) {
            View(this).apply {
                background = bg
                val keyH = rowHeightPx ?: dp(rowHeightDp)
                val pillH = (keyH * spacePillHeightFraction).toInt()
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, pillH
                ).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    // v2.10.30 — exactAlign-এ পিলের দুই পাশে
                    // ২dp মার্জিন ভেতরে (বাক্সের প্রান্ত অন্য
                    // কি-র বাক্সের গ্রিডেই পড়ে)।
                    if (exactAlign) {
                        leftMargin = dp(sideMarginDp)
                        rightMargin = dp(sideMarginDp)
                    }
                }
            }
        } else null
        spacePillView?.let { key.addView(it) }

        fun setKeyPressedVisual(pressed: Boolean) {
            if (pressed) {
                if (spacePillView != null) spacePillView.background = pillPressedBg
                else key.background = keyPressedBg
                if (iconRes == R.drawable.ic_shift_outline) shiftKeyPressedVisual = true
            } else {
                if (spacePillView != null) {
                    if (bg != null) spacePillView.background = bg
                } else {
                    if (keyNormalBg != null) key.background = keyNormalBg
                    else key.setBackgroundColor(Color.TRANSPARENT)
                }
                if (iconRes == R.drawable.ic_shift_outline) shiftKeyPressedVisual = false
            }
        }
        // v2.5.18 — alt চিহ্ন হাইড: কি-তে অক্ষর ছাড়া আর কিছু
        // থাকে না (Gboard-এর মতো নিট অ্যান্ড ক্লিন)। `alt`
        // প্যারামিটার রাখা হয়েছে — long-press পপআপে ওই চিহ্নটাই
        // দেখায়, শুধু কি-র উপরে আর দেখায় না।
        val mainView: View = if (iconRes != null) {
            ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(textColorOverride ?: textColor())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
        } else {
            TextView(this).apply {
                text = label
                textSize = textSizeSp
                // v2.7.36 (2) — bold লেবেল (↺) মোটা দেখায়।
                if (bold) setTypeface(null, Typeface.BOLD)
                if (glyphSpacing != 0f) setLetterSpacing(glyphSpacing)
                setTextColor(textColorOverride ?: textColor())
                gravity = Gravity.CENTER
                // v2.5.19 — লেবেল কখনো দুই লাইনে ভাঙবে না (নম্বর
                // প্যাডের "ABC" এভাবে ভেঙে গিয়েছিল)।
                maxLines = 1
                setPadding(0, 0, 0, 0)
            }
        }
        // v2.10.27 — সব কি-র কনটেন্ট উল্লম্ব মাঝখানে
        // (মুরাদের নির্দেশ ১১ ডিসেম্বর ২০২৬): স্পেসবারের
        // ভাষার নাম পিলের ঠিক মাঝামাঝি থাকবে (আগে পিলের
        // নিচের লাইনে নেমে থাকত — v2.10.17-এর নিচে-এলাইন
        // বাতিল), আর নিচের সারির ?123/গ্লোব/ডট/এন্টারও
        // একই উল্লম্ব সেন্টার লাইনে থাকবে। পিল নিজেও
        // CENTER_VERTICAL-এ (৮০% উচ্চতা), তাই কি-র
        // মাঝখান = পিলের মাঝখান = লেবেলের মাঝখান।
        key.addView(
            mainView,
            if (iconRes != null) {
                FrameLayout.LayoutParams(dp(iconSizeDp), dp(iconSizeDp)).apply {
                    gravity = Gravity.CENTER
                }
            } else {
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ).apply { gravity = Gravity.CENTER }
            }
        )
        // v2.7.17 — ছোট বিকল্প চিহ্ন (long-press-এর অক্ষর/চিহ্ন):
        // সেটিংসে চালু থাকলে কি-র উপরের ডান কোণে ৯sp-তে দেখায়
        // (v2.5.17-এর overlap লেআউট — মূল অক্ষর মাঝখানে, ছোট
        // চিহ্ন কোণে; কি-র সাইজ/ওজন বদলায় না); বন্ধ থাকলে
        // (ডিফল্ট) আগের মতোই কিছু দেখায় না।
        if (showKeyAlts && alt != null && iconRes == null) {
            val altView = TextView(this).apply {
                text = alt
                textSize = 9f
                setTextColor(altTextColor())
                gravity = Gravity.TOP or Gravity.END
                setPadding(dp(3), dp(2), dp(3), 0)
                maxLines = 1
            }
            key.addView(
                altView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }
        if (holdRepeat != null) {
            // v2.7.9 (১) — মাল্টি-টাচ: শুধু এই কি-তে নামা
            // pointer-ই ট্র্যাক করো (actionMasked + pointerId)।
            var holdPointerId = -1
            // v2.10.30 — স্লাইড-সিলেক্টের শুরু/ধাপের x।
            var holdDownX = 0f
            var swipeSelectAnchorX = 0f
            key.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        holdPointerId = event.getPointerId(0)
                        holdDownX = event.getX(0)
                        noteTouchDown(holdPointerId)
                        startHoldRepeat(holdRepeat)
                        setKeyPressedVisual(true)
                        true
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        val idx = event.actionIndex
                        if (holdPointerId == -1 &&
                            event.getX(idx) in 0f..key.width.toFloat() &&
                            event.getY(idx) in 0f..key.height.toFloat()
                        ) {
                            holdPointerId = event.getPointerId(idx)
                            holdDownX = event.getX(idx)
                            noteTouchDown(holdPointerId)
                            startHoldRepeat(holdRepeat)
                            setKeyPressedVisual(true)
                        }
                        true
                    }
                    // v2.10.30 — বামে স্লাইড: ২৪dp টানলে
                    // সিলেক্ট মোড (প্রথম শব্দ হাইলাইট, মোছে না);
                    // প্রতি আরও ২৪dp বামে আরেক শব্দ সিলেক্ট,
                    // ডানে ২৪dp ফিরলে এক শব্দ সিলেকশন থেকে
                    // বাদ। সিলেক্ট চলাকালীন hold-repeat বন্ধ
                    // (beginSwipeSelect থামিয়ে দেয়) — ধরে
                    // থাকলেও নিজে নিজে কিছু মোছে না।
                    MotionEvent.ACTION_MOVE -> {
                        if (swipeWordDelete && holdPointerId != -1) {
                            val idx = event.findPointerIndex(holdPointerId)
                            if (idx >= 0) {
                                val x = event.getX(idx)
                                if (!swipeSelectActive) {
                                    if (x <= holdDownX - dp(24) && beginSwipeSelect()) {
                                        swipeSelectAnchorX = x
                                    }
                                } else {
                                    swipeSelectAnchorX =
                                        moveSwipeSelect(x, swipeSelectAnchorX)
                                }
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (holdPointerId != -1) {
                            noteTouchUp(holdPointerId)
                            holdPointerId = -1
                        }
                        // v2.10.30 — আঙুল তুললেই সিলেক্ট অংশ ডিলিট।
                        finishSwipeSelect(delete = true)
                        stopHoldRepeat()
                        setKeyPressedVisual(false)
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (holdPointerId != -1) {
                            noteTouchUp(holdPointerId)
                            holdPointerId = -1
                        }
                        // v2.10.30 — CANCEL-এ ডিলিট নয়।
                        finishSwipeSelect(delete = false)
                        stopHoldRepeat()
                        setKeyPressedVisual(false)
                        true
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        if (event.getPointerId(event.actionIndex) == holdPointerId) {
                            noteTouchUp(holdPointerId)
                            holdPointerId = -1
                            finishSwipeSelect(delete = true)
                            stopHoldRepeat()
                            setKeyPressedVisual(false)
                        }
                        true
                    }
                    else -> true
                }
            }
        } else if (onLongClick != null) {
            // v2.7.0 — glide-select (Gboard-style): একটাই টাচ
            // স্ট্রিমে ট্যাপ আর long-press দুটোই চলে। DOWN-এ
            // long-press টাইমার শুরু হয়; টাইমার ফোটার আগে আঙুল
            // তুললে = ট্যাপ (মূল কি টাইপ হয়)। টাইমার ফুটলে alt
            // পপআপ খোলে; আঙুল না তুলে উপরে/পাশে সরালে (MOVE)
            // যেই alt-এর উপরে আঙুল থাকে সেটা হাইলাইট হয়; আঙুল
            // তুললে (UP) হাইলাইট করা alt টাইপ হয় — v2.7.15
            // থেকে আঙুল কোনো alt-এর উপরে না থাকলেও নিকটতম
            // alt-ই হাইলাইট থাকে, তাই তুললেই সেটা বসে।
            // v2.7.6 — টাইমার ফোটার আগে আঙুল স্লপের
            // বাইরে সরলে শুধু long-press বাতিল হয়, ট্যাপ নয়
            // (দ্রুত টাইপিংয়ে আঙুল সরে গেলেও অক্ষর বসবে);
            // ট্যাপ বাতিল হয় শুধু আঙুল কি-র এলাকা থেকে অনেক
            // দূরে সরে গেলে (tapFarOutsideKey)।
            // v2.7.9 (১) — মাল্টি-টাচ: এই কি-র টাচটা কোন
            // pointer-এর, সেটা id দিয়ে ট্র্যাক করো (দ্বিতীয়
            // আঙুলের ACTION_POINTER_DOWN/UP আলাদা করে ধরো —
            // আগে সেগুলো else-এ পড়ে ট্যাপটাই হারিয়ে যেত);
            // rawX/rawY pointer-০-এর হয় বলে এই pointer-এর
            // স্থানাঙ্ক ভিউ-লোকাল x/y + স্ক্রিন-অবস্থান থেকে
            // হিসাব করো (glidePointerRaw)।
            val longClick = onLongClick
            var glideLpFired = false
            var glideLpCancelled = false
            var glideDownX = 0f
            var glideDownY = 0f
            var glidePointerId = -1
            val glideLpRunnable = Runnable {
                if (!glideLpCancelled) {
                    glideLpFired = true
                    // v2.10.14 (3) — লং-প্রেস ফুটলে গ্লাইডের পথ
                    // আর মোছা হয় না (v2.10.12-এ glideStrokeCancel
                    // ছিল — ৪০০ms ধরে প্রথম অক্ষরে থেমে তারপর
                    // গ্লাইড করলে শব্দটা মরে যেত): পথ বেঁচে
                    // থাকে, আঙুল অন্য অক্ষরের কি-র উপরে সরলে
                    // MOVE-এ পপআপ বাতিল হয়ে গ্লাইড চলবে; না
                    // নড়ে ছাড়লে আগের মতোই alt বসবে।
                    // v2.7.28 (৭) — long-press ফুটলে shade/preview
                    // সরে যাও — alt পপআপই এখন ফিডব্যাক।
                    setKeyPressedVisual(false)
                    longClick(key)
                }
            }
            fun glidePointerRaw(event: MotionEvent, id: Int): Pair<Float, Float> {
                val idx = event.findPointerIndex(id)
                val loc = IntArray(2)
                key.getLocationOnScreen(loc)
                return if (idx >= 0) {
                    (loc[0] + event.getX(idx)) to (loc[1] + event.getY(idx))
                } else {
                    event.rawX to event.rawY
                }
            }
            fun glideStartDown(event: MotionEvent, id: Int) {
                glideLpFired = false
                glideLpCancelled = false
                glidePointerId = id
                val (rx, ry) = glidePointerRaw(event, id)
                glideDownX = rx
                glideDownY = ry
                noteTouchDown(id)
                setKeyPressedVisual(true)
                // v2.10.12 (11) — ইমোজি সার্চে অক্ষরের কি-তে
                // লং-প্রেস পপআপ নয় (টাইপই উদ্দেশ্য)।
                if (!(mode == Mode.EMOJI && emojiSearchActive)) {
                    key.postDelayed(
                        glideLpRunnable,
                        longPressDelayMs()
                    )
                }
                // v2.10.12 (14) — গ্লাইড স্ট্রোক শুরু (ইংরেজি
                // অক্ষরে; ট্যাপে কিছু বদলায় না)।
                glideStrokeStart(id, label, false, rx, ry)
            }
            fun glideFinishUp(event: MotionEvent, id: Int) {
                key.removeCallbacks(glideLpRunnable)
                setKeyPressedVisual(false)
                // v2.10.12 (14) — গ্লাইড স্ট্রোক শেষ: ডিকোড হলে
                // শব্দ বসে, ট্যাপের অক্ষর নয়; না হলে আগের মতোই।
                if (id == glidePointerId) {
                    val (gWord, gFirst, gShifted) = glideStrokeEnd()
                    if (gWord != null) {
                        commitGlideWord(gWord, gFirst, gShifted)
                        noteTouchUp(id)
                        glideLpFired = false
                        glidePointerId = -1
                        return
                    }
                }
                val (rx, ry) = glidePointerRaw(event, id)
                if (glideLpFired) {
                    // v2.7.6 — পপআপ দেখিয়ে তারপর বসানো:
                    // একটাই alt থাকলে সেটাই বসে, একাধিক
                    // থাকলে হাইলাইট করা alt বসে।
                    if (altPopupAlts.size == 1) {
                        val only = altPopupAlts[0]
                        // v2.7.28 (৪) — একটাই alt হলেও slide-off
                        // ক্যানসেল: হাইলাইট -1 হলে কিছু বসবে না
                        // (highlight পড়ো dismiss-এর আগে — dismiss
                        // সেটা -1 করে দেয়)।
                        val hl = altPopupHighlighted
                        dismissAltPopup()
                        if (hl == 0) commitAlt(only)
                    } else {
                        commitHighlightedAltPopup()
                    }
                } else if (!tapFarOutsideKey(key, rx, ry)) {
                    onClick()
                }
                // v2.7.9 (১) — কমিটের পর তবে টাচ-দাগ মুছো:
                // কমিটের সময় pointer এখনো ডাউন ধরা থাকে বলে
                // rebuild স্থগিত থাকে (onCharKey-র সারি-বদল
                // pointer উঠলে তবে চলে)।
                noteTouchUp(id)
                glideLpFired = false
                glidePointerId = -1
            }
            key.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        glideStartDown(event, event.getPointerId(0))
                        true
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        val idx = event.actionIndex
                        // শুধু এই কি-র উপরে নামা আঙুলই ধরো।
                        if (glidePointerId == -1 &&
                            event.getX(idx) in 0f..key.width.toFloat() &&
                            event.getY(idx) in 0f..key.height.toFloat()
                        ) {
                            glideStartDown(event, event.getPointerId(idx))
                        }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val id = glidePointerId
                        if (id != -1) {
                            val (rx, ry) = glidePointerRaw(event, id)
                            // v2.10.14 (3) — স্লপ একবারই হিসাব করো
                            // (নিচের দুই শাখাতেই লাগে)।
                            val slop = ViewConfiguration.get(this).scaledTouchSlop
                            if (glideLpFired) {
                                highlightAltPopupAt(rx, ry)
                                // v2.10.14 (3) — পপআপ খোলা থাকলেও
                                // গ্লাইড জিতবে: আঙুল অন্য অক্ষরের
                                // কি-র উপরে সরলে পপআপ বাতিল, পথ
                                // চলবে (নিচের glideStrokeMove)।
                                // পপআপের দিকে (উপরে — সংখ্যার সারি/
                                // টুলবার) গেলে glideLetterAt null
                                // দেয়, তাই alt-সিলেকশন অক্ষত; একই
                                // কি-র উপরে নড়লেও (পথের শেষ অক্ষরই)
                                // পপআপ থাকে — ছাড়লে alt-ই বসবে।
                                val overLetter = glideLetterAt(rx, ry)
                                if (glidePath.isNotEmpty() && overLetter != null &&
                                    overLetter != glidePath.lastOrNull() &&
                                    (kotlin.math.abs(rx - glideDownX) > slop ||
                                        kotlin.math.abs(ry - glideDownY) > slop)
                                ) {
                                    dismissAltPopup()
                                    glideLpFired = false
                                    glideLpCancelled = true
                                }
                            } else if (!glideLpCancelled) {
                                if (kotlin.math.abs(rx - glideDownX) > slop ||
                                    kotlin.math.abs(ry - glideDownY) > slop
                                ) {
                                    if (slidePopupOnMove) {
                                        // v2.10.8 — ডট কি: ট্যাপ করে
                                        // স্লাইড করলেই পপআপ খুলে
                                        // স্লাইড-সিলেকশন শুরু (লং-
                                        // প্রেসের অপেক্ষা নয়); UP-এ
                                        // হাইলাইট করা চিহ্নই বসে —
                                        // লং-প্রেসের পথের মতোই।
                                        glideLpFired = true
                                        key.removeCallbacks(glideLpRunnable)
                                        setKeyPressedVisual(false)
                                        longClick(key)
                                        highlightAltPopupAt(rx, ry)
                                    } else {
                                        // v2.7.6 — স্লপের বাইরে সরলে শুধু
                                        // long-press বাতিল হয়; ট্যাপ
                                        // বাতিল হয় না (দ্রুত টাইপিং)।
                                        // v2.10.20 — স্লপ পেরোনো মানেই
                                        // গ্লাইড: প্রথম কি-র ধূসর
                                        // (pressed) মুছে দাও — শুধু
                                        // লেজ যাবে; ট্যাপে ধূসর
                                        // ফ্ল্যাশ আগের মতোই থাকে।
                                        glideLpCancelled = true
                                        key.removeCallbacks(glideLpRunnable)
                                        setKeyPressedVisual(false)
                                    }
                                }
                            }
                            // v2.10.12 (14) — গ্লাইড: আঙুল যে অক্ষরের
                            // উপরে, সেটা পথে যোগ হয় (লং-প্রেস ফুটলে
                            // নয়; স্লপ পেরিয়ে lp বাতিল হলেও চলে)।
                            if (!glideLpFired) glideStrokeMove(rx, ry)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (glidePointerId != -1) glideFinishUp(event, glidePointerId)
                        true
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        val id = event.getPointerId(event.actionIndex)
                        if (id == glidePointerId) glideFinishUp(event, id)
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        key.removeCallbacks(glideLpRunnable)
                        setKeyPressedVisual(false)
                        // v2.10.12 (14) — বাতিলে গ্লাইডের দাগ মুছে।
                        glideStrokeCancel()
                        if (glideLpFired) dismissAltPopup()
                        if (glidePointerId != -1) {
                            noteTouchUp(glidePointerId)
                            glidePointerId = -1
                        }
                        glideLpFired = false
                        true
                    }
                    else -> true
                }
            }
        } else {
            // v2.7.9 (১) — সাদা কি-তেও টাচ-লিসনার (OnClickListener
            // নয়): দ্রুত টাইপিংয়ে আঙুল একটু সরে গেলেও ট্যাপ
            // বসবে (tapFarOutsideKey-এর নিয়ম — অক্ষরের কি-র
            // মতোই), আর মাল্টি-টাচে দ্বিতীয় আঙুলও ধরা হবে।
            var plainPointerId = -1
            // v2.10.22 (4) — গ্লাইডের প্রথম কি-র ধূসর মোছা:
            // DOWN-এর জায়গা (গ্লাইড-শুরুর জায়গা) আর ধূসর
            // একবার মোছা হয়েছে কিনা — DOWN-এ reset হয়।
            var plainGlideDownX = 0f
            var plainGlideDownY = 0f
            var plainGlideGreyCleared = false
            // v2.10.12 (9) — স্পেসবার-স্লাইড কার্সর: DOWN-এর x,
            // স্লাইড শুরু হয়েছে কিনা, জমা dx, আর DOWN-টা আসল
            // (ফাঁকা থেকে স্লাইড করে আসা সিনথেটিক DOWN নয়) কিনা।
            var spaceDownX0 = 0f
            var spaceLastX = 0f
            var spaceAccumDx = 0f
            var spaceSliding = false
            var spaceDownFresh = true
            fun spaceSlideDown(x: Float, fresh: Boolean) {
                spaceDownX0 = x
                spaceLastX = x
                spaceAccumDx = 0f
                spaceSliding = false
                spaceDownFresh = fresh
            }
            // v2.10.12 (9) — স্লাইড: আঙুল slop পেরোলে স্লাইড-মোড;
            // তারপর প্রতি ~১২dp-তে কার্সর এক ঘর (DPAD) — ট্যাপে
            // (স্লাইড না হলে) স্পেসই বসে।
            fun spaceSlideMove(x: Float) {
                if (!spaceSliding) {
                    if (kotlin.math.abs(x - spaceDownX0) <=
                        ViewConfiguration.get(this).scaledTouchSlop
                    ) return
                    spaceSliding = true
                    spaceAccumDx = x - spaceDownX0
                } else {
                    spaceAccumDx += x - spaceLastX
                }
                spaceLastX = x
                val step = dp(12).toFloat()
                while (spaceAccumDx >= step) {
                    moveCursorBy(1)
                    spaceAccumDx -= step
                }
                while (spaceAccumDx <= -step) {
                    moveCursorBy(-1)
                    spaceAccumDx += step
                }
            }
            // v2.7.42 (1a) — DOWN-কমিট: অক্ষর DOWN-এই বসে
            // (Gboard-ধাঁচে), UP-এ আর কমিট নয় — ডাবল-কমিট
            // রোধে UP শুধু পরিষ্কার করে (shade off, pointer
            // ছাড়া, ব্লকড id সরানো)।
            fun plainFinishUp(event: MotionEvent, id: Int) {
                setKeyPressedVisual(false)
                noteTouchUp(id)
                plainPointerId = -1
                plainDownCommitted = false
                downCommitBlockedPointers.remove(id)
            }
            key.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        plainPointerId = event.getPointerId(0)
                        noteTouchDown(plainPointerId)
                        setKeyPressedVisual(true)
                        // v2.7.42 (1a) — DOWN-কমিট: noteTouchDown-এর
                        // পরে কমিট, যাতে requestRowsRefresh আঙুল
                        // ডাউন থাকতে স্থগিত থাকে (আগের মতোই)।
                        // add() true ফিরলেই (নতুন pointer) কমিট —
                        // স্লাইডে নতুন কি-তে DOWN এলে id আগেই
                        // ব্লকড থাকে, তাই কমিট হয় না।
                        // v2.7.51 (5) — commitOnDown false হলে
                        // DOWN-এ কমিট নয় (ইমোজি গ্রিড: স্ক্রলের
                        // শুরুতে আঙুল পড়লেই ইমোজি বসে যেত);
                        // কমিট হবে UP-এ (পরিষ্কার ট্যাপে)।
                        // v2.10.18 (4) — গ্লাইডের প্রথম অক্ষর DOWN-এ
                        // বসবে না (ফিল্ডে দূষণ হয়ে থাকত): ইংরেজি
                        // অক্ষরে গ্লাইড চালু থাকলে কমিট UP-এ হবে
                        // (ট্যাপ হলে অক্ষর, গ্লাইড হলে শব্দ)।
                        val deferGlideDown = mode == Mode.ENGLISH &&
                            SettingsStore.isGlideTypingEnabled(this) &&
                            label.length == 1 && label[0].lowercaseChar() in 'a'..'z'
                        plainGlideDeferred = deferGlideDown
                        var downCommitted = false
                        if (!deferGlideDown && commitOnDown && downCommitBlockedPointers.add(plainPointerId)) {
                            key.performClick()
                            onClick()
                            downCommitted = true
                        }
                        plainDownCommitted = downCommitted
                        if (spaceSlide) {
                            spaceSlideDown(
                                event.getX(0),
                                downCommitBlockedPointers.add(plainPointerId)
                            )
                        }
                        // v2.10.12 (14) — গ্লাইড স্ট্রোক শুরু
                        // (ইংরেজি অক্ষরে; ট্যাপে কিছু বদলায় না)।
                        val (prx, pry) = pointerRawCoords(key, event, plainPointerId)
                        // v2.10.22 (4) — গ্লাইড-শুরুর জায়গা মনে
                        // রাখো; ধূসর-মোছার flag reset।
                        plainGlideDownX = prx
                        plainGlideDownY = pry
                        plainGlideGreyCleared = false
                        glideStrokeStart(plainPointerId, label, downCommitted, prx, pry)
                        true
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        val idx = event.actionIndex
                        if (plainPointerId == -1 &&
                            event.getX(idx) in 0f..key.width.toFloat() &&
                            event.getY(idx) in 0f..key.height.toFloat()
                        ) {
                            plainPointerId = event.getPointerId(idx)
                            noteTouchDown(plainPointerId)
                            setKeyPressedVisual(true)
                            // v2.10.18 (4) — গ্লাইডের প্রথম অক্ষর DOWN-এ
                            // বসবে না (ফিল্ডে দূষণ হয়ে থাকত): ইংরেজি
                            // অক্ষরে গ্লাইড চালু থাকলে কমিট UP-এ হবে
                            // (ট্যাপ হলে অক্ষর, গ্লাইড হলে শব্দ)।
                            val deferGlideDown = mode == Mode.ENGLISH &&
                                SettingsStore.isGlideTypingEnabled(this) &&
                                label.length == 1 && label[0].lowercaseChar() in 'a'..'z'
                            plainGlideDeferred = deferGlideDown
                            var downCommitted = false
                            if (!deferGlideDown && commitOnDown && downCommitBlockedPointers.add(plainPointerId)) {
                                key.performClick()
                                onClick()
                                downCommitted = true
                            }
                            plainDownCommitted = downCommitted
                            if (spaceSlide) {
                                spaceSlideDown(
                                    event.getX(idx),
                                    downCommitBlockedPointers.add(plainPointerId)
                                )
                            }
                            val (prx, pry) = pointerRawCoords(key, event, plainPointerId)
                            // v2.10.22 (4) — গ্লাইড-শুরুর জায়গা মনে
                            // রাখো; ধূসর-মোছার flag reset।
                            plainGlideDownX = prx
                            plainGlideDownY = pry
                            plainGlideGreyCleared = false
                            glideStrokeStart(plainPointerId, label, downCommitted, prx, pry)
                        }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (spaceSlide && plainPointerId != -1) {
                            val idx = event.findPointerIndex(plainPointerId)
                            if (idx >= 0 && spaceDownFresh) spaceSlideMove(event.getX(idx))
                        } else if (plainPointerId != -1 && plainPointerId == glidePointerId) {
                            val (rx, ry) = pointerRawCoords(key, event, plainPointerId)
                            // v2.10.22 (4) — আসল ফিক্স: v2.10.20-এর
                            // মোছা অন্য লিসনারে (alt-ওয়ালা কি) ছিল,
                            // কিন্তু C-সহ বেশিরভাগ ইংরেজি অক্ষরের
                            // alt নেই বলে ওরা এই plain লিসনার
                            // ব্যবহার করে — যার MOVE-এ মোছার কোড
                            // ছিল না। আঙুল glide-শুরুর জায়গা থেকে
                            // touch slop পেরোলেই একবার ধূসর
                            // (pressed) মুছে দাও — শুধু লেজ যাবে;
                            // ট্যাপে ধূসর ফ্ল্যাশ আগের মতোই থাকে
                            // (স্লপের ভেতরে মোছা হয় না)।
                            if (!plainGlideGreyCleared) {
                                val slop = ViewConfiguration.get(this).scaledTouchSlop
                                if (kotlin.math.abs(rx - plainGlideDownX) > slop ||
                                    kotlin.math.abs(ry - plainGlideDownY) > slop
                                ) {
                                    setKeyPressedVisual(false)
                                    plainGlideGreyCleared = true
                                }
                            }
                            glideStrokeMove(rx, ry)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (plainPointerId != -1) {
                            // v2.7.51 (5) — UP-কমিট (ইমোজি গ্রিড):
                            // স্ক্রল হলে ScrollView CANCEL পাঠায়,
                            // তাই UP আসে শুধু পরিষ্কার ট্যাপে।
                            // v2.10.12 (9) — স্পেসবার: স্লাইড হলে
                            // স্পেস বসবে না (কার্সরই সরেছে); ফাঁকা
                            // থেকে স্লাইড করে আসা DOWN-এও নয়।
                            if (!commitOnDown) {
                                val allowCommit =
                                    if (spaceSlide) spaceDownFresh && !spaceSliding else true
                                if (allowCommit) {
                                    key.performClick()
                                    onClick()
                                }
                            }
                            // v2.10.12 (14) — গ্লাইড স্ট্রোক শেষ:
                            // ডিকোড হলে শব্দ বসে (DOWN-কমিট থাকলে
                            // সেটা মুছে), না হলে আগের মতোই ট্যাপ।
                            var gWord: String? = null
                            if (plainPointerId == glidePointerId) {
                                val (w, gFirst, gShifted) = glideStrokeEnd()
                                gWord = w
                                if (w != null) commitGlideWord(w, gFirst, gShifted)
                            }
                            // v2.10.18 (4) — DOWN-কমিট বাদ দেওয়া
                            // গ্লাইড: শব্দ না এলে (ট্যাপ) অক্ষরটা
                            // UP-এ বসবে — নইলে ট্যাপে কিছুই আসত না।
                            if (plainGlideDeferred && gWord == null) {
                                key.performClick()
                                onClick()
                            }
                            // v2.10.23 (4) — DOWN-কমিট বাদ পড়লে
                            // (pointer id ব্লকড ছিল) UP-এ অক্ষর
                            // বসাও — নইলে ট্যাপে কিছুই আসত না।
                            // গ্লাইড শব্দ এলে / defer থাকলে নয়;
                            // স্পেসবারে স্লাইড হলে নয়।
                            if (commitOnDown && !plainDownCommitted &&
                                !plainGlideDeferred && gWord == null
                            ) {
                                val allowCommit =
                                    if (spaceSlide) spaceDownFresh && !spaceSliding else true
                                if (allowCommit) {
                                    key.performClick()
                                    onClick()
                                }
                            }
                            plainGlideDeferred = false
                            plainFinishUp(event, plainPointerId)
                        }
                        true
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        val id = event.getPointerId(event.actionIndex)
                        if (id == plainPointerId) {
                            if (!commitOnDown) {
                                val allowCommit =
                                    if (spaceSlide) spaceDownFresh && !spaceSliding else true
                                if (allowCommit) {
                                    key.performClick()
                                    onClick()
                                }
                            }
                            var gWord2: String? = null
                            if (id == glidePointerId) {
                                val (w, gFirst, gShifted) = glideStrokeEnd()
                                gWord2 = w
                                if (w != null) commitGlideWord(w, gFirst, gShifted)
                            }
                            if (plainGlideDeferred && gWord2 == null) {
                                key.performClick()
                                onClick()
                            }
                            // v2.10.23 (4) — DOWN-কমিট বাদ পড়লে
                            // UP-এ অক্ষর বসাও (ACTION_UP-এর মতোই)।
                            if (commitOnDown && !plainDownCommitted &&
                                !plainGlideDeferred && gWord2 == null
                            ) {
                                val allowCommit =
                                    if (spaceSlide) spaceDownFresh && !spaceSliding else true
                                if (allowCommit) {
                                    key.performClick()
                                    onClick()
                                }
                            }
                            plainGlideDeferred = false
                            plainFinishUp(event, id)
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        setKeyPressedVisual(false)
                        // v2.10.12 (9/14) — বাতিলে স্লাইড/গ্লাইডের
                        // দাগ মুছে (কমিট নয়)।
                        glideStrokeCancel()
                        plainGlideDeferred = false
                        plainDownCommitted = false
                        spaceSliding = false
                        if (plainPointerId != -1) {
                            // v2.7.42 (1a) — স্লাইড-CANCEL (সারি এখনো
                            // এই pointer ট্র্যাক করছে — gapTouchTargets-এ
                            // আছে) হলে id ব্লকডই থাকে, যাতে পরের
                            // স্লাইড-DOWN কমিট না করে; আসল ক্যানসেল
                            // (সারি ট্র্যাক করছে না) হলে ব্লক ছাড়ো।
                            if (gapTouchTargets[plainPointerId] == null) downCommitBlockedPointers.remove(plainPointerId)
                            noteTouchUp(plainPointerId)
                            plainPointerId = -1
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        return key
    }

    /** v2.10.12 (9) — কার্সর এক ঘর সরাও (স্পেসবার-স্লাইড):
     *  DPAD কি-ইভেন্টে — ফিল্ডের ধরন নির্বিশেষে চলে।
     *  v2.10.17 (3) — সীমানায় থামো: কার্সরের অবস্থান পড়ে
     *  দেখো (getTextBeforeCursor / getTextAfterCursor) —
     *  ওইদিকে আর অক্ষর না থাকলে DPAD পাঠিয়ো না। না হলে
     *  টেক্সট ফিল্ড DPAD খায় না, ফোকাস পাশের বাটনে
     *  (পাঠানো/ইমোজি) চলে যায় — কার্সরসহ কীবোর্ড উধাও
     *  হয়ে যায় (মুরাদ, ১০ ডিসেম্বর ২০২৬)। অক্ষর না
     *  থাকলে বা অবস্থান পড়া না গেলে (null) সরবে না। */
    private fun moveCursorBy(delta: Int) {
        val ic = currentInputConnection ?: return
        if (delta > 0) {
            if (ic.getTextAfterCursor(1, 0).isNullOrEmpty()) return
        } else {
            if (ic.getTextBeforeCursor(1, 0).isNullOrEmpty()) return
        }
        val keyCode = if (delta > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    /** v2.10.12 (14) — pointer-এর স্ক্রিন-স্থানাঙ্ক (গ্লাইড
     *  হিট-টেস্টের জন্য; makeKeyView-র glidePointerRaw-এর
     *  সার্ভিস-স্তরের সংস্করণ)। */
    private fun pointerRawCoords(view: View, event: MotionEvent, id: Int): Pair<Float, Float> {
        val idx = event.findPointerIndex(id)
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return if (idx >= 0) {
            (loc[0] + event.getX(idx)) to (loc[1] + event.getY(idx))
        } else {
            event.rawX to event.rawY
        }
    }

    /** v2.10.12 (14) — গ্লাইড স্ট্রোক শুরু: শুধু ইংরেজি
     *  লেআউটে, শুধু এক-অক্ষরের (a–z) কি-তে, শুধু গ্লাইড
     *  সেটিং চালু থাকলে। ট্যাপে কিছু বদলায় না — পথে
     *  একটাই অক্ষর থাকলে glideStrokeEnd() null দেয়। */
    /** v2.10.18 (4) — গ্লাইড ট্রেইলের আঁকার ভিউ: স্ক্রিন
     *  কোঅর্ডিনেটের পয়েন্টগুলোকে নিজের (পপআপের) কোঅর্ডিনেটে
     *  বদলে মসৃণ পথ আঁকে। টাচ নেয় না (পপআপ isTouchable=false)। */
    private inner class GlideTrailView(context: Context) : View(context) {
        var points: List<Pair<Float, Float>> = emptyList()
        private val trailPaint = Paint().apply {
            color = textColor()
            alpha = 160
            strokeWidth = dp(5).toFloat()
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            isAntiAlias = true
        }
        private val trailPath = Path()
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (points.size < 2) return
            val loc = IntArray(2)
            getLocationOnScreen(loc)
            trailPath.reset()
            trailPath.moveTo(points[0].first - loc[0], points[0].second - loc[1])
            for (i in 1 until points.size) {
                trailPath.lineTo(points[i].first - loc[0], points[i].second - loc[1])
            }
            canvas.drawPath(trailPath, trailPaint)
        }
    }

    /** v2.10.18 (4) — ট্রেইল পপআপ দেখাও (কি-সারির উপরে,
     *  টাচ নেয় না — আঙুলের টাচ কীবোর্ডেই যায়)। */
    private fun showGlideTrail() {
        if (glideTrailPopup?.isShowing == true) return
        val container = rowsContainerView as? LinearLayout ?: return
        val w = container.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = container.height.takeIf { it > 0 } ?: dp(280)
        val view = GlideTrailView(this).apply { points = glidePoints.toList() }
        val popup = PopupWindow(view, w, h, false)
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.isTouchable = false
        popup.isFocusable = false
        popup.showAtLocation(container, Gravity.NO_GRAVITY, 0, 0)
        glideTrailPopup = popup
        glideTrailView = view
    }

    /** v2.10.18 (4) — ট্রেইল লুকাও + দাগ মুছো। */
    private fun hideGlideTrail() {
        try { glideTrailPopup?.dismiss() } catch (_: Exception) { }
        glideTrailPopup = null
        glideTrailView = null
        glidePoints.clear()
    }

    /** v2.10.18 (4) — ইংরেজি অক্ষরের কি-কেন্দ্র (স্ক্রিন
     *  কোঅর্ডিনেট): glideLetterAt-এর মতোই সারি ঘুরে। */
    private fun glideKeyCentersFor(): Map<Char, Pair<Float, Float>> {
        val container = rowsContainerView as? LinearLayout ?: return emptyMap()
        val loc = IntArray(2)
        val out = mutableMapOf<Char, Pair<Float, Float>>()
        for (i in 0 until container.childCount) {
            val row = container.getChildAt(i) as? LinearLayout ?: continue
            for (j in 0 until row.childCount) {
                val child = row.getChildAt(j)
                val def = keyViewDefs[child] ?: continue
                val o = def.output
                if (o.length != 1 || o[0] !in 'a'..'z') continue
                child.getLocationOnScreen(loc)
                out[o[0]] = (loc[0] + child.width / 2f) to (loc[1] + child.height / 2f)
            }
        }
        return out
    }

    /** v2.10.18 (4) — এক কি-প্রস্থ (px): q–w কেন্দ্রের দূরত্ব। */
    private fun glideKeyWidthFrom(centers: Map<Char, Pair<Float, Float>>): Float {
        val q = centers['q'] ?: return 0f
        val w = centers['w'] ?: return 0f
        return kotlin.math.abs(w.first - q.first).takeIf { it > 0f } ?: 0f
    }

    private fun glideStrokeStart(pointerId: Int, label: String, downCommitted: Boolean, rawX: Float = 0f, rawY: Float = 0f) {
        if (mode != Mode.ENGLISH) return
        if (!SettingsStore.isGlideTypingEnabled(this)) return
        if (label.length != 1) return
        val letter = label[0].lowercaseChar()
        if (letter !in 'a'..'z') return
        glidePointerId = pointerId
        glidePath.clear()
        glidePath.add(letter.toString())
        glideFirstCommitted = downCommitted
        glideStartShifted = effectiveShift()
        // v2.10.18 (4) — জ্যামিতিক ডিকোডারের কাঁচা পয়েন্ট +
        // কি-কেন্দ্র (স্ট্রোকের শুরুতে একবারই)।
        glidePoints.clear()
        glidePoints.add(rawX to rawY)
        glideKeyCenters = glideKeyCentersFor()
        glideKeyWidthPx = glideKeyWidthFrom(glideKeyCenters)
    }

    /** v2.10.12 (14) — গ্লাইড স্ট্রোকের MOVE: আঙুল এখন যে
     *  অক্ষরের কি-র উপরে, সেটা পথে যোগ হয় (পরপর একই অক্ষর
     *  একবারই — 'hello'-র 'll' একবার ধরা হয়)। */
    private fun glideStrokeMove(rawX: Float, rawY: Float) {
        if (glidePointerId == -1) return
        // v2.10.18 (4) — কাঁচা পয়েন্ট (৬px-এর বেশি সরলেই) +
        // ট্রেইল আপডেট (কি-র মাঝখানে থাকলেও পথ আঁকবে)।
        val lastPt = glidePoints.lastOrNull()
        if (lastPt == null || kotlin.math.abs(rawX - lastPt.first) > 6f ||
            kotlin.math.abs(rawY - lastPt.second) > 6f
        ) {
            glidePoints.add(rawX to rawY)
            if (glidePoints.size == 2) showGlideTrail()
            glideTrailView?.let { it.points = glidePoints.toList(); it.invalidate() }
        }
        val letter = glideLetterAt(rawX, rawY) ?: return
        if (letter != glidePath.lastOrNull()) glidePath.add(letter)
    }

    /** v2.10.12 (14) — (rawX, rawY)-তে যে অক্ষরের কি আছে
     *  (a–z), তার ছোট হাতের রূপ; না থাকলে null। */
    private fun glideLetterAt(rawX: Float, rawY: Float): String? {
        val container = rowsContainerView as? LinearLayout ?: return null
        val loc = IntArray(2)
        for (i in 0 until container.childCount) {
            val row = container.getChildAt(i) as? LinearLayout ?: continue
            for (j in 0 until row.childCount) {
                val child = row.getChildAt(j)
                val def = keyViewDefs[child] ?: continue
                val out = def.output
                if (out.length != 1 || out[0] !in 'a'..'z') continue
                child.getLocationOnScreen(loc)
                if (rawX >= loc[0] && rawX < loc[0] + child.width &&
                    rawY >= loc[1] && rawY < loc[1] + child.height
                ) return out
            }
        }
        return null
    }

    /** v2.10.12 (14) — স্ট্রোক শেষ: ডিকোড করা শব্দ (বা null)
     *  + DOWN-কমিট হয়েছিল কিনা + শিফট ছিল কিনা; দাগ মুছে। */
    private fun glideStrokeEnd(): Triple<String?, Boolean, Boolean> {
        val first = glideFirstCommitted
        val shifted = glideStartShifted
        val word = glideDecodeWord(glidePath)
        glideStrokeCancel()
        return Triple(word, first, shifted)
    }

    private fun glideStrokeCancel() {
        glidePointerId = -1
        glidePath.clear()
        glideFirstCommitted = false
        glideStartShifted = false
        hideGlideTrail()
    }

    /** v2.10.18 (4) — পথ থেকে শব্দ ডিকোড (জ্যামিতিক):
     *  (১) আঁকা শব্দ হুবহু ডিকশনারিতে থাকলে সেটাই (পরিষ্কার
     *  গ্লাইড); (২) নইলে জ্যামিতিক মিল — মেইন ডিকশনারি +
     *  শেখা শব্দ থেকে আঙুলের পথের সবচেয়ে সম্ভাব্য শব্দ
     *  (ডবল-অক্ষরও এতেই মেলে — "hello"-র 'l' পথে দুইবার
     *  আসে); (৩) কিছুই না মিললে null — আবর্জনা অক্ষর আর
     *  বসবে না (v2.10.14-এর ধাপ (৪) তোলা হলো — শুধু
     *  ডিকশনারির শব্দই আসবে)। ট্যাপ (১ অক্ষর) আর ২-অক্ষরের
     *  স্লিপ আগের মতোই null দেয়। */
    private fun glideDecodeWord(path: List<String>): String? {
        if (path.size < 2) return null
        val collapsed = path.joinToString("")
        if (collapsed.length < 2) return null
        val first = path.first()
        val last = path.last()
        // (১) হুবহু।
        if (glideIsKnownWord(collapsed) && collapsed.startsWith(first) && collapsed.endsWith(last)) return collapsed
        // (২) জ্যামিতিক মিল।
        return glideGeometricBest(first, last)
    }

    /** v2.10.18 (4) — ডিকশনারির শব্দ? (বিল্ট-ইন + শেখা)। */
    private fun glideIsKnownWord(word: String): Boolean {
        if (SuggestionEngine.isKnownWord(word)) return true
        val lower = word.lowercase()
        return learnedDictionaryEntries.any { it.lowercase() == lower }
    }

    /** v2.10.18 (4) — গ্লাইডের প্রার্থী শব্দ: পুরো ইংরেজি
     *  ডিকশনারি + মুরাদের শেখানো (Learned) ডিকশনারির
     *  এক-শব্দের এন্ট্রি। শর্টকাট ডিকশনারি নয় (বড় লেখা)। */
    private fun glideCandidateWords(): List<String> {
        val learned = learnedDictionaryEntries
            .map { it.trim().lowercase() }
            .filter { it.length >= 2 && it.all { c -> c in 'a'..'z' } }
            .distinct()
        return SuggestionEngine.allEnglishWords() + learned
    }

    /** v2.10.18 (4) — সবচেয়ে পরিচিত শব্দ (প্রায়-টাইয়ে
     *  জেতে): পথ অস্পষ্ট হলে ("should" বনাম "salad")
     *  পরিচিত শব্দই বসবে। */
    private val glideCommonWords: Set<String> = setOf(
        "the", "be", "to", "of", "and", "a", "in", "that", "have", "it", "for", "not", "on", "with",
        "he", "as", "you", "do", "at", "this", "but", "his", "by", "from", "they", "we", "say", "her",
        "she", "or", "an", "will", "my", "one", "all", "would", "there", "their", "what", "so", "up",
        "out", "if", "about", "who", "get", "which", "go", "me", "when", "make", "can", "like", "time",
        "no", "just", "him", "know", "take", "people", "into", "year", "your", "good", "some", "could",
        "them", "see", "other", "than", "then", "now", "look", "only", "come", "its", "over", "think",
        "also", "back", "after", "use", "two", "how", "our", "work", "first", "well", "way", "even",
        "new", "want", "because", "any", "these", "give", "day", "most", "us", "is", "are", "was", "were",
        "been", "has", "had", "should", "may", "might", "must", "shall", "does", "did", "done", "says",
        "goes", "went", "gone", "gets", "got", "makes", "made", "knows", "knew", "takes", "took", "taken",
        "sees", "saw", "seen", "comes", "came", "thinks", "thought", "gives", "gave", "given", "finds",
        "found", "tells", "told", "works", "worked", "calls", "called", "tries", "tried", "asks", "asked",
        "needs", "needed", "feels", "felt", "becomes", "became", "leaves", "left", "puts", "means", "meant",
        "keeps", "kept", "lets", "begins", "began", "begun", "seems", "seemed", "helps", "helped", "talks",
        "talked", "turns", "turned", "starts", "started", "shows", "showed", "shown", "hears", "heard",
        "plays", "played", "runs", "ran", "moves", "moved", "lives", "lived", "believes", "believed",
        "holds", "held", "brings", "brought", "happens", "happened", "writes", "wrote", "written", "sits",
        "sat", "stands", "stood", "loses", "lost", "pays", "paid", "meets", "met", "includes", "included",
        "continues", "continued", "sets", "learns", "learnt", "learned", "changes", "changed", "leads",
        "led", "understands", "understood", "watches", "watched", "follows", "followed", "stops", "stopped",
        "creates", "created", "speaks", "spoke", "spoken", "reads", "spends", "spent", "grows", "grew",
        "grown", "opens", "opened", "walks", "walked", "wins", "won", "offers", "offered", "remembers",
        "remembered", "loves", "loved", "considers", "considered", "appears", "appeared", "buys", "bought",
        "waits", "waited", "serves", "served", "dies", "died", "sends", "sent", "expects", "expected",
        "builds", "built", "stays", "stayed", "falls", "fell", "fallen", "cuts", "reaches", "reached",
        "kills", "killed", "remains", "remained", "suggests", "suggested", "raises", "raised", "passes",
        "passed", "sells", "sold", "requires", "required", "reports", "reported", "decides", "decided",
        "pulls", "pulled", "returns", "returned", "explains", "explained", "hopes", "hoped", "develops",
        "developed", "carries", "carried", "breaks", "broke", "broken", "receives", "received", "agrees",
        "agreed", "supports", "supported", "hits", "produces", "produced", "eats", "ate", "eaten", "covers",
        "covered", "catches", "caught", "draws", "drew", "drawn", "chooses", "chose", "chosen", "said",
        "leave", "little", "late", "life", "lose", "love", "long", "great", "old", "right", "big", "high",
        "different", "small", "large", "next", "early", "young", "important", "few", "public", "bad",
        "same", "able", "last", "own", "home", "hand", "part", "place", "case", "week", "company", "system",
        "program", "question", "night", "point", "government", "number", "water", "room", "mother", "area",
        "money", "story", "fact", "month", "lot", "business", "study", "game", "power", "country", "book",
        "eye", "job", "word", "issue", "side", "kind", "head", "house", "service", "friend", "father",
        "children", "child", "woman", "women", "man", "men", "girl", "boy", "baby", "family", "school",
        "city", "earth", "light", "thought", "while", "along", "close", "something", "seem", "hard", "open",
        "example", "begin", "always", "those", "both", "paper", "together", "group", "often", "run"
    )

    /** v2.10.18 (4) — জ্যামিতিক সেরা শব্দ: প্রথম/শেষ অক্ষর
     *  পথের প্রথম/শেষের সাথে মিলতেই হবে; বাকিটা স্কোরে। */
    private fun glideGeometricBest(first: String, last: String): String? {
        val centers = glideKeyCenters
        val keyW = glideKeyWidthPx
        if (centers.isEmpty() || keyW <= 0f || glidePoints.size < 2) return null
        var best: String? = null
        var bestScore = Float.MAX_VALUE
        for (word in glideCandidateWords()) {
            if (word.length < 2) continue
            if (!word.startsWith(first) || !word.endsWith(last)) continue
            val rawScore = glideScoreWord(word, centers, keyW) ?: continue
            // পরিচিত শব্দের ছাড় (০.২): অস্পষ্ট পথে পরিচিত
            // শব্দই জিতবে ("should" বনাম "salad")।
            val score = rawScore - if (word in glideCommonWords) 0.2f else 0f
            // কাছাকাছি স্কোরে (০.০২-এর মধ্যে) তালিকায় আগের
            // (বেশি পরিচিত) শব্দই জিতবে — পরে আসা শব্দকে
            // ছাড় দিতে হবে।
            if (score < bestScore - 0.02f) {
                bestScore = score
                best = word
            }
        }
        if (best == null) return null
        // থ্রেশহোল্ড: গড়ে প্রতি অক্ষরে ১.২ কি-প্রস্থের বেশি
        // দূর হলে — পথটা ওই শব্দের নয়।
        return if (bestScore <= 1.2f) best else null
    }

    /** v2.10.18 (4) — একটা শব্দের জ্যামিতিক স্কোর (কম = ভালো):
     *  প্রতিটা অক্ষরের জন্য পথের পরের পয়েন্টগুলোতে কেন্দ্রের
     *  সবচেয়ে কাছের দূরত্ব (কি-প্রস্থে, ১.৫-এ ক্যাপড); ১.৫-এর
     *  বেশি দূরে হলে ওই অক্ষর "ছুটে গেছে" — ১.৫ পেনাল্টি,
     *  ইনডেক্স এগোয় না। তারপর পথের দৈর্ঘ্য বনাম শব্দের
     *  কি-পথের দৈর্ঘ্যের অনুপাতের পেনাল্টি (আঙুল অনেক বেশি
     *  ঘুরলে ছোট শব্দকে পেনাল্টি)। ফল = গড় দূরত্ব + অনুপাত-পেনাল্টি। */
    private fun glideScoreWord(word: String, centers: Map<Char, Pair<Float, Float>>, keyW: Float): Float? {
        val pts = glidePoints
        var idx = 0
        var sum = 0f
        for (ch in word) {
            val c = centers[ch] ?: return null
            var bestD = Float.MAX_VALUE
            var j = idx
            while (j < pts.size) {
                val dx = pts[j].first - c.first
                val dy = pts[j].second - c.second
                val d = kotlin.math.sqrt(dx * dx + dy * dy) / keyW
                if (d < bestD) bestD = d
                j++
            }
            // সবচেয়ে কাছের পয়েন্টের কাছাকাছি (০.৩-এর মধ্যে)
            // সবচেয়ে আগের পয়েন্টটাই নাও — একই অক্ষর পথে
            // পরে আবার এলে (যেমন "leave"-র দুই 'e') ইনডেক্স
            // লাফিয়ে এগিয়ে গিয়ে পরের অক্ষরগুলো ছুটে যেত।
            var bestJ = -1
            j = idx
            while (j < pts.size) {
                val dx = pts[j].first - c.first
                val dy = pts[j].second - c.second
                val d = kotlin.math.sqrt(dx * dx + dy * dy) / keyW
                if (d <= bestD + 0.3f) { bestJ = j; break }
                j++
            }
            if (bestD > 1.5f) {
                sum += 1.5f
            } else {
                sum += bestD
                idx = bestJ + 1
            }
        }
        val pathLen = glidePathLength() / keyW
        var wordLen = 0f
        var prev: Pair<Float, Float>? = null
        for (ch in word) {
            val c = centers[ch] ?: return null
            if (prev != null) {
                val dx = c.first - prev.first
                val dy = c.second - prev.second
                wordLen += kotlin.math.sqrt(dx * dx + dy * dy) / keyW
            }
            prev = c
        }
        val ratio = if (wordLen > 0.5f) pathLen / wordLen else 1f
        val lenPenalty = if (ratio > 1f) kotlin.math.ln(ratio) * 0.5f else 0f
        return sum / word.length + lenPenalty
    }

    /** v2.10.18 (4) — কাঁচা পথের মোট দৈর্ঘ্য (px)। */
    private fun glidePathLength(): Float {
        var len = 0f
        for (i in 1 until glidePoints.size) {
            val dx = glidePoints[i].first - glidePoints[i - 1].first
            val dy = glidePoints[i].second - glidePoints[i - 1].second
            len += kotlin.math.sqrt(dx * dx + dy * dy)
        }
        return len
    }

    /** v2.10.12 (14) — গ্লাইড শব্দ কমিট: DOWN-কমিট থাকলে
     *  (plain-শাখা) সেই একটা অক্ষর মুছে শব্দ বসে — তখন
     *  undo snapshot আর নেওয়া হয় না (DOWN-কমিটের snapshot-ই
     *  পুরো শব্দের আগের অবস্থা ধরে); শিফট থাকলে শব্দের
     *  প্রথম অক্ষর বড় হাতের, তারপর শিফট অফ (ট্যাপের মতোই)। */
    private fun commitGlideWord(word: String, firstCommitted: Boolean, startShifted: Boolean) {
        val ic = currentInputConnection ?: return
        if (!firstCommitted) pushUndoSnapshot()
        if (firstCommitted) {
            ic.deleteSurroundingText(1, 0)
            if (fieldTextMirror != null) fieldTextMirror = fieldTextMirror!!.dropLast(1)
        }
        val out = if (startShifted) word.replaceFirstChar { it.uppercaseChar() } else word
        ic.commitText(out, 1)
        if (fieldTextMirror != null) fieldTextMirror = (fieldTextMirror!! + out).takeLast(500)
        // v2.10.23 (5) — গ্লাইড শব্দের পরেও একটা স্পেস
        // (সাজেশন-ট্যাপের মতোই): পরের শব্দ গ্লাইড করলে
        // স্পেস আর চাপতে হবে না; ডট/দাঁড়ি চাপলে DOT শাখা
        // এই অটো-স্পেসটাই মুছে চিহ্ন শব্দের গায়ে বসায়।
        ic.commitText(" ", 1)
        if (fieldTextMirror != null) fieldTextMirror = (fieldTextMirror!! + " ").takeLast(500)
        suggestionSpacePending = true
        stripTypingActive = true
        stripLatchedToMenus = false
        if (startShifted && !capsLock) {
            shift = false
            refreshShiftVisual()
        }
        if (!firstCommitted) keyFeedback()
        updateSuggestions()
    }

    /** v2.10.12 (11) — ইমোজি সার্চের ফলাফলে / ইমোজি-গ্রিডের
     *  ইমোজিতে ট্যাপ (সার্চ চালু থাকলে): ইমোজিটা ফিল্ডে বসে,
     *  সার্চ বন্ধ হয়ে ইমোজি গ্রিডে ফেরে। */
    private fun commitEmojiFromSearch(emoji: String) {
        val ic = currentInputConnection ?: return
        pushUndoSnapshot()
        pendingPreBase = null
        ic.commitText(emoji, 1)
        if (fieldTextMirror != null) fieldTextMirror = (fieldTextMirror!! + emoji).takeLast(500)
        stripTypingActive = false
        emojiSearchActive = false
        emojiSearchQuery = ""
        keyFeedback()
        refreshKeyboard()
    }

    /** v2.7.9 (১) — টাচ-ট্র্যাকিং: pointer ডাউন হলে id
     *  জমা হয়, উঠলে/বাতিল হলে মুছে যায়। কোনো pointer ডাউন
     *  থাকা অবস্থায় rebuild (removeAllViews) চলবে না —
     *  স্থগিত রিফ্রেশ সব pointer উঠলে তবে চলবে (dispatch-এর
     *  মাঝখানে ভিউ নষ্ট হয় না — handler-এ post করে চালানো হয়)। */
    private fun noteTouchDown(pointerId: Int) {
        activeTouchPointers.add(pointerId)
    }

    private fun noteTouchUp(pointerId: Int) {
        activeTouchPointers.remove(pointerId)
        if (activeTouchPointers.isEmpty()) {
            voiceDotsHandler.post { runPendingRefreshes() }
        }
    }

    private fun runPendingRefreshes() {
        if (activeTouchPointers.isNotEmpty()) return
        if (pendingRowRefresh) {
            pendingRowRefresh = false
            refreshRowsInPlace()
        }
        if (pendingKarRowRefresh) {
            pendingKarRowRefresh = false
            refreshKarRowInPlace()
        }
        if (pendingKeyboardRefresh) {
            pendingKeyboardRefresh = false
            refreshKeyboardNow()
        }
    }

    /** v2.7.9 (১) — সারি নতুন করে বানানো স্থগিত করা যায়:
     *  pointer ডাউন থাকলে পরে করো (নইলে চলমান টাচের ভিউ
     *  নষ্ট হয়ে ট্যাপ হারায়); না থাকলে এখনই। */
    private fun requestRowsRefresh() {
        if (activeTouchPointers.isEmpty()) refreshRowsInPlace()
        else pendingRowRefresh = true
    }

    /** v2.7.42 (1b) — কার-রো বদলে শুধু ১ম সারি জায়গাতেই
     *  বদলাও — পুরো কীবোর্ড (৪০টা কি) নতুন করে বানিও না।
     *  কার-রো শুধু বাংলা non-shift লেআউটের ১ম সারি, তাই
     *  সেটাই একমাত্র সারি যা বদলায়। শর্ত না মিললে
     *  (বাংলা নয় / শিফট / সারি নেই) পুরো রিফ্রেশে ফিরে
     *  যাও (আগের আচরণ)। আঙুল ডাউন থাকলে স্থগিত
     *  (requestRowsRefresh-এর মতোই)। */
    private fun requestKarRowRefresh() {
        if (mode != Mode.BANGLA || shift) { requestRowsRefresh(); return }
        if (activeTouchPointers.isEmpty()) refreshKarRowInPlace()
        else pendingKarRowRefresh = true
    }

    private fun refreshKarRowInPlace() {
        val container = rowsContainerView as? LinearLayout ?: return
        if (container.childCount == 0) { requestRowsRefresh(); return }
        val oldRow = container.getChildAt(0) as? LinearLayout ?: run { requestRowsRefresh(); return }
        // ১ম সারির কি-গুলো রেজিস্ট্রি থেকে সরাও (নষ্ট ভিউয়ের
        // লেবেল বদলাবে না) — Char কি-গুলো letterKeyViews /
        // keyViewDefs-এ থাকে; KAR_CANCEL (Special) থাকে না।
        val oldKeys = (0 until oldRow.childCount).mapNotNull { oldRow.getChildAt(it) }
        for (kv in oldKeys) keyViewDefs.remove(kv)
        val oldLabels = oldKeys.mapNotNull { (it as? android.view.ViewGroup)?.getChildAt(0) as? TextView }.toSet()
        if (oldLabels.isNotEmpty()) letterKeyViews.removeAll { (labelView, _) -> labelView in oldLabels }
        container.removeViewAt(0)
        // ১ম সারি নতুন করে বানাও (addLetterRows-এর মতোই,
        // শুধু ১ম সারি — কার-রো থাকলে কার-রূপ, নইলে স্বরবর্ণ)।
        val row1Keys = if (karRowConsonant != null) karRowDefs(karRowConsonant!!)
            else GboardBanglaLayout.row1.map { UiKey.Char(it) }
        val banglaRowPx = banglaRowHeights().first
        addRow(container, row1Keys, banglaVowelTextSizeSp(), rowHeightPx = banglaRowPx, hideAlts = true)
        // addRow শেষে যোগ করে — ০ নম্বর জায়গায় নিয়ে যাও।
        val newRow = container.getChildAt(container.childCount - 1)
        container.removeViewAt(container.childCount - 1)
        container.addView(newRow, 0)
        refreshShiftVisual()
    }

    /** v2.7.9 (১) — সারির ফাঁকায় (কি-র মার্জিনে) পড়া টাচ
     *  সবচেয়ে কাছের কি-তে পাঠানো (Gboard-ধাঁচে — কোনো dead
     *  zone নেই)। pointerId → টার্গেট কি-র ম্যাপ; আঙুল সরে
     *  গেলে MOVE-এ টার্গেট বদলায় (পুরনোটায় CANCEL, নতুনটায়
     *  DOWN); আঙুল তোলার সময় ম্যাপ করা কি-তেই UP যায়। */
    /** v2.7.10 (১) — প্রেডিক্টিভ কি-টার্গেট (Gboard/
     *  SwiftKey-ধাঁচে, রক্ষণশীল): চলতি ওয়ার্ডের শেষ ১–২ অক্ষর
     *  (prefix) দেখে পরের অক্ষরের সম্ভাবনা — ছোট bigram
     *  টেবিল (ইংরেজি + বাংলা আলাদা)। বুস্ট শুধু স্পষ্ট
     *  প্রেডিকশনে (সেরা প্রার্থী দ্বিতীয়জনের চেয়ে পরিষ্কারভাবে
     *  এগিয়ে — top ≥ 1.5×second আর top ≥ 4); সম্ভাবনা অস্পষ্ট
     *  হলে কোনো বুস্ট নয় — v2.7.9-এর জ্যামিতিক nearest-key
     *  নিয়মই চলে। বুস্ট capped (factor 0.7 — দূরত্ব সর্বোচ্চ
     *  ~১.৪ গুণ কমে), তাই পাশের কি-র মাঝখানে স্পষ্ট টাচ
     *  পড়লে সেই কি-ই জেতে। কি চোখে বদলায় না — শুধু অদৃশ্য
     *  টাচ-এরিয়া বাড়ে; শুধু চলতি ওয়ার্ডের ভেতরে প্রযোজ্য
     *  (স্পেস/শব্দের সীমানায় currentWord() খালি → বুস্ট নেই)।
     *  per-user টাইপিং-অভ্যাস শেখা এই ভার্সনে নেই (পরের ধাপ)। */
    private val predictiveBoostFactor = 0.7f
    private val bigramEn: Map<String, List<Pair<String, Int>>> = mapOf(
        "q" to listOf("u" to 10),
        "w" to listOf("h" to 8, "a" to 2, "e" to 2),
        "t" to listOf("h" to 9, "o" to 3, "a" to 3),
        "th" to listOf("h" to 9, "e" to 3, "a" to 3),
        "st" to listOf("o" to 7, "a" to 3, "e" to 3, "r" to 2),
        "an" to listOf("d" to 7, "t" to 3, "e" to 2),
        "in" to listOf("g" to 8, "t" to 3, "e" to 2),
        "ti" to listOf("o" to 7, "n" to 3, "e" to 3),
        "io" to listOf("n" to 8, "u" to 2),
        "al" to listOf("l" to 7, "s" to 2, "e" to 2),
        "ou" to listOf("t" to 7, "r" to 3, "s" to 2),
        "ow" to listOf("e" to 5, "n" to 2, "s" to 2),
        "ar" to listOf("e" to 8, "t" to 3, "a" to 2),
        "ch" to listOf("e" to 7, "a" to 3, "i" to 2),
        "sh" to listOf("e" to 7, "a" to 3, "i" to 2),
        "qu" to listOf("e" to 6, "i" to 3, "a" to 2),
        "he" to listOf("r" to 7, "n" to 3, "a" to 2),
        "ha" to listOf("v" to 7, "s" to 3, "t" to 2),
        "wa" to listOf("s" to 7, "t" to 3, "n" to 2),
        "wi" to listOf("t" to 7, "l" to 3, "n" to 2),
        "se" to listOf("n" to 7, "e" to 3, "r" to 2),
        "co" to listOf("m" to 7, "n" to 3, "u" to 2),
        "pr" to listOf("o" to 7, "e" to 3, "i" to 2),
        "tr" to listOf("y" to 6, "a" to 3, "e" to 2),
        "cl" to listOf("o" to 6, "e" to 3, "a" to 2),
        "br" to listOf("o" to 6, "e" to 3, "i" to 2),
        "gr" to listOf("o" to 6, "e" to 3, "a" to 2),
        "fr" to listOf("o" to 6, "e" to 3, "i" to 2),
        "sp" to listOf("e" to 6, "a" to 3, "o" to 2),
        "cr" to listOf("e" to 6, "o" to 3, "a" to 2),
        "sm" to listOf("a" to 6, "i" to 3, "o" to 2),
        "sw" to listOf("e" to 6, "i" to 3, "a" to 2),
        "tw" to listOf("o" to 6, "e" to 3, "i" to 2),
        "dr" to listOf("a" to 6, "e" to 3, "o" to 2),
        "gl" to listOf("o" to 6, "a" to 3, "e" to 2),
        "sn" to listOf("o" to 6, "a" to 3, "e" to 2),
        "sk" to listOf("i" to 6, "y" to 2, "e" to 2),
        "ng" to listOf("e" to 6, "s" to 2, "l" to 2),
        "es" to listOf("t" to 7, "s" to 3, "e" to 2),
        "is" to listOf("t" to 6, "h" to 2, "s" to 2),
        "ll" to listOf("y" to 6, "e" to 3, "o" to 2),
        "ss" to listOf("e" to 6, "i" to 2, "o" to 2),
        "oo" to listOf("k" to 6, "d" to 3, "n" to 2),
        "ai" to listOf("n" to 7, "r" to 3, "l" to 2),
        "ie" to listOf("v" to 6, "n" to 3, "s" to 2),
        "gh" to listOf("t" to 6, "e" to 2, "o" to 2),
        "ph" to listOf("o" to 6, "e" to 3, "a" to 2),
        "kn" to listOf("o" to 6, "e" to 3, "i" to 2),
        "wr" to listOf("i" to 6, "o" to 3, "a" to 2),
        "nt" to listOf("e" to 7, "o" to 3, "s" to 2),
        "nd" to listOf("e" to 7, "s" to 3, "o" to 2),
        "ve" to listOf("r" to 7, "d" to 3, "n" to 2),
        "pe" to listOf("r" to 7, "o" to 3, "n" to 2),
        "be" to listOf("t" to 7, "c" to 3, "n" to 2),
        "le" to listOf("t" to 7, "s" to 3, "r" to 2),
        "te" to listOf("r" to 7, "s" to 3, "n" to 2),
        "ne" to listOf("x" to 6, "s" to 3, "w" to 2),
        "we" to listOf("l" to 6, "r" to 3, "n" to 2),
        "ce" to listOf("n" to 6, "r" to 3, "s" to 2),
        "di" to listOf("f" to 6, "s" to 3, "n" to 2),
        "si" to listOf("n" to 6, "d" to 3, "t" to 2),
        "mi" to listOf("n" to 6, "s" to 3, "r" to 2),
        "li" to listOf("n" to 6, "s" to 3, "k" to 2),
        "ri" to listOf("n" to 6, "g" to 3, "s" to 2),
        "fi" to listOf("n" to 6, "r" to 3, "s" to 2),
        "pi" to listOf("n" to 6, "c" to 3, "e" to 2),
        "gi" to listOf("v" to 6, "n" to 3, "r" to 2),
        "ki" to listOf("n" to 6, "d" to 3, "s" to 2),
        "hi" to listOf("s" to 7, "m" to 3, "n" to 2),
        "ni" to listOf("n" to 6, "g" to 3, "t" to 2),
        "vi" to listOf("e" to 6, "s" to 3, "o" to 2),
        "on" to listOf("e" to 8, "t" to 3, "g" to 2),
        "or" to listOf("e" to 7, "d" to 3, "o" to 2),
        "at" to listOf("e" to 8, "t" to 3, "i" to 2),
        "re" to listOf("a" to 7, "s" to 3, "t" to 2),
        "en" to listOf("d" to 7, "t" to 3, "e" to 2)
    )
    private val bigramBn: Map<String, List<Pair<String, Int>>> = run {
        val m = mutableMapOf<String, List<Pair<String, Int>>>()
        // ব্যঞ্জনবর্ণের পর সবচেয়ে সম্ভাব্য আকার — 'া' (কা, বা, মা...)।
        for (c in "কখগঘচছজঝটঠডঢতথদধনপফবভমযরলশষসহড়য়") {
            m[c.toString()] = listOf("া" to 6, "ি" to 3, "ে" to 3, "ো" to 2)
        }
        m["া"] = listOf("ম" to 6, "ন" to 3, "র" to 3, "ল" to 3, "ক" to 2)
        m["ি"] = listOf("ম" to 6, "ন" to 3, "র" to 2, "ল" to 2, "ত" to 2)
        m["ে"] = listOf("ম" to 6, "ন" to 3, "র" to 2, "ল" to 2, "ত" to 2)
        m["ো"] = listOf("ন" to 6, "ম" to 3, "র" to 2, "ল" to 2, "ক" to 2)
        m["্"] = listOf("র" to 7, "ত" to 3, "ক" to 2, "য" to 2, "ল" to 2)
        m["অ"] = listOf("ন" to 6, "ম" to 3, "ক" to 2, "ত" to 2, "ব" to 2)
        m["আ"] = listOf("ম" to 7, "ক" to 3, "ন" to 3, "র" to 2, "ল" to 2, "প" to 2)
        m["এ"] = listOf("ক" to 6, "ম" to 3, "ন" to 2, "ট" to 2, "স" to 2, "ল" to 2)
        m["ও"] = listOf("ন" to 5, "ম" to 2, "র" to 2)
        m
    }

    private fun predictiveFactorFor(key: View): Float {
        val def = keyViewDefs[key] ?: return 1f
        return predictiveFactors[def.output.lowercase()] ?: 1f
    }

    private fun refreshPredictiveFactors() {
        val word = currentWord()
        val lower = word.lowercase()
        if (lower.isEmpty()) {
            predictiveFactors = emptyMap()
            return
        }
        val table = if (mode == Mode.BANGLA) bigramBn else bigramEn
        // শেষ ২ অক্ষর আগে দেখো, না মিললে শেষ ১ অক্ষর।
        val candidates = table[lower.takeLast(2)] ?: table[lower.takeLast(1)] ?: run {
            predictiveFactors = emptyMap()
            return
        }
        val sorted = candidates.sortedByDescending { it.second }
        val top = sorted[0]
        val second = sorted.getOrNull(1)?.second ?: 0
        predictiveFactors =
            if (top.second >= 4 && top.second * 2 >= second * 3) {
                mapOf(top.first to predictiveBoostFactor)
            } else {
                emptyMap()
            }
    }

    private fun nearestKeyInRow(row: LinearLayout, x: Float, y: Float): View? {
        var best: View? = null
        var bestDist = Float.MAX_VALUE
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            val dx = when {
                x < child.left -> (child.left - x).toFloat()
                x > child.right -> (x - child.right).toFloat()
                else -> 0f
            }
            val dy = when {
                y < child.top -> (child.top - y).toFloat()
                y > child.bottom -> (y - child.bottom).toFloat()
                else -> 0f
            }
            val d = dx * dx + dy * dy
            // v2.7.10 (১) — প্রেডিক্টিভ বুস্ট: সম্ভাব্য পরের
            // অক্ষরের কি-র effective দূরত্ব ছোট (factor < 1) —
            // অদৃশ্য টাচ-এরিয়া বড়; কি-র ভেতরে স্পষ্ট টাচে d=0
            // বলে প্রেডিকশন কখনো স্পষ্ট টাচ চুরি করে না।
            val factor = predictiveFactorFor(child)
            val effD = d * factor * factor
            if (effD < bestDist) {
                bestDist = effD
                best = child
            }
        }
        return best
    }

    private fun dispatchGapEventToKey(key: View, event: MotionEvent, pointerId: Int, action: Int) {
        val idx = event.findPointerIndex(pointerId)
        if (idx < 0) return
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = pointerId })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            x = event.getX(idx) - key.left
            y = event.getY(idx) - key.top
            pressure = event.getPressure(idx)
            size = event.getSize(idx)
        })
        val ev = MotionEvent.obtain(
            event.downTime, event.eventTime, action, 1, props, coords,
            event.metaState, event.buttonState, event.xPrecision, event.yPrecision,
            event.deviceId, event.edgeFlags, event.source, event.flags
        )
        key.dispatchTouchEvent(ev)
        ev.recycle()
    }

    private fun onKeyRowTouch(row: LinearLayout, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val id = event.getPointerId(idx)
                // v2.7.10 (১) — নতুন টাচে চলতি ওয়ার্ড দেখে
                // ফ্যাক্টর হিসাব করো (প্রতি কি-স্ট্রোকে একবার);
                // MOVE-এ একই ফ্যাক্টরই ব্যবহার হয়।
                refreshPredictiveFactors()
                val target = nearestKeyInRow(row, event.getX(idx), event.getY(idx)) ?: return true
                gapTouchTargets[id] = target
                noteTouchDown(id)
                dispatchGapEventToKey(target, event, id, MotionEvent.ACTION_DOWN)
            }
            MotionEvent.ACTION_MOVE -> {
                for ((id, oldTarget) in gapTouchTargets.toMap()) {
                    val idx = event.findPointerIndex(id)
                    if (idx < 0) continue
                    // v2.10.14 (3) — গ্লাইড চলমান থাকলে রি-টার্গেট
                    // নয়: পুরনো কি-তে CANCEL পাঠালে গ্লাইডের পথ
                    // মুছে যেত (glideStrokeCancel), নতুন কি-তে
                    // DOWN পাঠালে পথ আবার শুরু হতো — ফলে শুধু
                    // প্রথম অক্ষরই থাকত। একই টার্গেটে MOVE
                    // পাঠাও — কি-র লিসনারই glideStrokeMove-এ
                    // পথ বাড়ায়; আঙুল তুললে UP ওই কি-তেই যায়।
                    if (id == glidePointerId) {
                        dispatchGapEventToKey(oldTarget, event, id, MotionEvent.ACTION_MOVE)
                        continue
                    }
                    val target = nearestKeyInRow(row, event.getX(idx), event.getY(idx)) ?: oldTarget
                    if (target !== oldTarget) {
                        dispatchGapEventToKey(oldTarget, event, id, MotionEvent.ACTION_CANCEL)
                        gapTouchTargets[id] = target
                        dispatchGapEventToKey(target, event, id, MotionEvent.ACTION_DOWN)
                    } else {
                        dispatchGapEventToKey(target, event, id, MotionEvent.ACTION_MOVE)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val idx = event.actionIndex
                val id = event.getPointerId(idx)
                val target = gapTouchTargets.remove(id)
                if (target != null) {
                    dispatchGapEventToKey(
                        target, event, id,
                        if (event.actionMasked == MotionEvent.ACTION_CANCEL) MotionEvent.ACTION_CANCEL
                        else MotionEvent.ACTION_UP
                    )
                    noteTouchUp(id)
                }
            }
        }
        return true
    }

    /** v2.7.6 — ট্যাপ বাতিল হবে শুধু আঙুল কি-র এলাকা থেকে
     *  অনেক দূরে সরে গেলে (এক কি-র চওড়া/উঁচু পর্যন্ত সরে
     *  গেলেও ট্যাপ ধরা হবে, Gboard-ধাঁচে — দ্রুত টাইপিংয়ে
     *  H থেকে I-তে যাওয়ার সময় আঙুল সরে যায় বলে)। */
    private fun tapFarOutsideKey(key: View, rawX: Float, rawY: Float): Boolean {
        val loc = IntArray(2)
        key.getLocationOnScreen(loc)
        val w = key.width
        val h = key.height
        return rawX < loc[0] - w || rawX > loc[0] + 2 * w ||
            rawY < loc[1] - h || rawY > loc[1] + 2 * h
    }

    /** v2.7.19 (১) — অক্ষরের কীবোর্ডের স্পেসবার: subtype-এর
     *  হুবহু নাম — ইংরেজিতে "English (US)", বাংলায়
     *  "বাংলা (বাংলাদেশ)" (strings.xml-এ আগে থেকেই আছে:
     *  subtype_english / subtype_bangla)। v2.7.23 (১০) —
     *  এখন সব স্পেসবারেই পুরো নাম (চিহ্নের পেজ, ইমোজি,
     *  ফ্রেজ-সহ); সাইজ প্রতিটা স্পেসবারের সাথে ফিট করে
     *  (বাংলা হোম ৩f-এ ১২sp মাপা — আঁটে)। */
    private fun spaceLabelFull(): String {
        val langMode = if (mode == Mode.BANGLA || mode == Mode.ENGLISH) mode else lastLangMode
        return if (langMode == Mode.BANGLA) getString(R.string.subtype_bangla)
            else getString(R.string.subtype_english)
    }


    private fun makeButton(
        label: String,
        weight: Float,
        isSpecial: Boolean,
        textSizeSp: Float,
        onClick: () -> Unit,
        isEnter: Boolean = false
    ): Button = Button(this).apply {
        text = label
        textSize = textSizeSp
        isAllCaps = false
        minimumHeight = 0
        setTextColor(if (isEnter) enterTextColor() else keyTextColor())
        background = keyBackground(isSpecial, isEnter)
        setPadding(0, 0, 0, 0)
        layoutParams = LinearLayout.LayoutParams(0, dp(keyHeightDp), weight).apply {
            setMargins(dp(3), dp(5), dp(3), dp(5))
        }
        setOnClickListener { onClick() }
    }

    // v2.5.16 — heightScale: বাংলায় অক্ষরের সারি বেশি বলে
    // কি ছোট করে মোট উচ্চতা ইংরেজির সমান করা হয় (1f = নরমাল)।
    private fun addRow(root: LinearLayout, keys: List<UiKey>, textSizeSp: Float = 22f, heightScale: Float = 1f, tight: Boolean = false, rowHeightPx: Int? = null, hideAlts: Boolean = false, leftSpacerWeight: Float = 0f, rightSpacerWeight: Float = 0f, commitOnDown: Boolean = true, exactAlign: Boolean = false) {
        // v2.5 — letter rows use the default size (26f), which now
        // follows the Settings font-size choice (Small 24 / Medium 26
        // / Large 28). The English number row uses the same default
        // (v2.7.0 — it used to pass a hardcoded 18f, so the digits
        // looked much smaller than the letters). Symbol rows pass
        // their own size.
        // v2.5.17 — লেখার সাইজ ছোট করা যাবে না (v2.5.16-এ এটাই
        // ভুল ছিল — বাংলায় অক্ষর ছোট দেখাত)। কি ছোট হলেও
        // অক্ষর ইংরেজির সমান বড় থাকবে, Gboard-এর মতো।
        val rowTextSize = if (textSizeSp == 22f) keyFontSizeSp else textSizeSp
        val rowKeyHeight = (keyHeightDp * heightScale).toInt()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        // v2.7.43 (2) — stagger (Gboard-ধাঁচে): সারির শুরুতে
        // ফাঁকা spacer — কি-গুলো আধা কি ডানে সরে, নিচের সারি
        // উপরের সারির বরাবর থাকে না (Q-র নিচে A নয়, P-র
        // নিচে L নয়)। স্পেসার নিজে কি নয় — টাচ রাউটিং
        // (onKeyRowTouch) কি-গুলোর হিসেবেই চলে।
        if (leftSpacerWeight > 0f) {
            row.addView(
                View(this),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, leftSpacerWeight)
            )
        }
        for (k in keys) {
            when (k) {
                is UiKey.Char -> {
                    val def = k.def
                    // v2.2 — Bangla mode shows BENGALI letters on the
                    // keys, like Gboard: the label is the Bengali
                    // character the key types (output / shiftOutput).
                    // English mode keeps the English letters.
                    // v2.5.18 — ইংরেজি অক্ষর বড় হাতের দেখায়
                    // (Q W E R T Y, Gboard-এর মতো) — শুধু দেখানো;
                    // টাইপের আউটপুট আগের মতোই ছোট হাতের
                    // (onCharKey def.output ব্যবহার করে)। বাংলা
                    // অক্ষরে কেস নেই, তাই বাংলা আগের মতোই।
                    // v2.7.7 (১) — নম্বর কি-তে Shift প্রযোজ্য
                    // নয় (লেবেলেও নয়): সবসময় 1-0 (বাংলায় ১-০)।
                    // (১৫) — শিফট বন্ধ থাকলে ইংরেজি অক্ষর ছোট
                    // হাতের দেখায়, চালু থাকলে বড় হাতের
                    // (Gboard-ধাঁচে); বাংলা শাখা আগের মতোই।
                    // v2.7.8 (৫) — হিসাবটা labelForKey()-এ (এক
                    // জায়গায়) — নতুন কি বানানো আর জায়গাতেই
                    // লেবেল বদলানো, দুটোতেই একই ফল।
                    val label = labelForKey(def)
                    // v2.3 — small secondary symbol in the key corner.
                    // The layout's own alt (long-press types it).
                    val alt = def.alt
                    // v2.5.18 — long-press-এ Gboard-এর মতো পপআপ:
                    // alt সরাসরি টাইপ হয় না, পপআপে বড় করে দেখায়।
                    // v2.7.5 — একটাই hidden alt থাকলে চেপে ধরলেই
                    // সেটা অটো বসে (পপআপ নয়, সোয়াইপ নয়); একাধিক
                    // alt থাকলে আগের মতো পপআপ + গ্লাইড-সিলেক্ট।
                    val longPress: ((View) -> Unit)? =
                        if (alt != null) {
                            { anchor -> handleAltLongPress(anchor, listOf(alt)) }
                        } else {
                            null
                        }
                    // v2.10.12 (13) — সব অক্ষরের কি-তেই শেডিং
                    // (আগে শুধু সাদা keyColour-এ ব্যাকগ্রাউন্ড
                    // ছিল, ডার্ক কি flat/transparent ছিল)।
                    val letterBg = letterKeyBg()
                    // v2.7.18 (২) — বাংলা কি-তে corner alt লেবেল
                    // কখনোই আঁকবে না (সুইচ ON থাকলেও না) — শুধু
                    // ইংরেজি কি-তে দেখায়। long-press পপআপ/
                    // auto-commit-এর alt ডাটা অপরিবর্তিত।
                    val keyView = makeKeyView(
                        label, if (hideAlts) null else alt, k.weight, rowTextSize, { onCharKey(def) }, longPress,
                        bg = letterBg, textColorOverride = keyTextColor(),
                        rowHeightDp = rowKeyHeight,
                        rowHeightPx = rowHeightPx,
                        sideMarginDp = 2, // v2.10.32 — tight-এও পাশের ফাঁক সমান
                        commitOnDown = commitOnDown,
                        exactAlign = exactAlign
                    )
                    // v2.7.8 (৫) — লেবেল-ভিউটা রেজিস্ট্রিতে রাখো,
                    // যাতে কেস বদলাতে ভিউ না বানিয়ে text বদলানো
                    // যায় (makeKeyView-এর child 0-ই লেবেল TextView)।
                    val labelView = (keyView as? android.view.ViewGroup)?.getChildAt(0) as? TextView
                    if (labelView != null) letterKeyViews.add(labelView to def)
                    keyViewDefs[keyView] = def
                    row.addView(keyView)
                }
                is UiKey.Spacer -> {
                    row.addView(
                        View(this),
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, k.weight)
                    )
                }
                is UiKey.Special -> {
                    // v2.5.17 — ফাংশন কি-র লেখাও ছোট করা যাবে না।
                    // v2.7.3 — ব্যাকস্পেস (⌫) লেটার কি-র সমান:
                    // আগে 17f ছিল, অক্ষর keyFontSizeSp (26f) —
                    // তাই ব্যাকস্পেস ছোট দেখাত।
                    // v2.7.14 (৪) — কি-তে দেওয়া সাইজ থাকলে সেটাই।
                    val size = k.textSizeSp ?: when (k.type) {
                        SpecialKey.SPACE -> 13f
                        SpecialKey.DELETE -> keyFontSizeSp
                        else -> 17f
                    }
                    // v2.10.27 — কি-শেডিং সব বাটনেই (মুরাদের
                    // নির্দেশ ১১ ডিসেম্বর ২০২৬): আগে শেডিং শুধু
                    // অক্ষর/নম্বর কি + স্পেসবারে ছিল, ফাংশন
                    // কি-গুলো (শিফট/ব্যাকস্পেস/এন্টার/?123/
                    // গ্লোব/ডট…) স্বচ্ছ থেকে আলাদা চোখে পড়ত।
                    // এখন সব ফাংশন কি-তেও অক্ষরের কি-র মতোই
                    // একই শেডিং (letterKeyBg — শেডিং সেটিং বন্ধ
                    // থাকলে letterKeyColor ব্যাকগ্রাউন্ডের রংই
                    // দেয়, তাই সবই প্লেইন হয়)। শিফটেও শেডিং
                    // থাকে; তীরের ইনফিল আগের মতোই শুধু শিফট
                    // চালু থাকলে (আইকনেই, refreshShiftVisual)।
                    val pillBg: GradientDrawable? = when (k.type) {
                        // v2.7.5 — Space: সাদা বর্ডার তুলে হালকা ধূসর
                        // ভরাট — বর্ডার ছাড়াই এরিয়াটা বোঝা যায়।
                        SpecialKey.SPACE -> applyKeyStyle(
                            GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = keyCornerRadius()
                            },
                            spaceFillColor()
                        )
                        // v2.10.27 — Shift: অক্ষরের কি-র মতোই
                        // শেডিং ব্যাকগ্রাউন্ড (shiftKeyBackground);
                        // তীরের ইনফিল আইকনেই — চালু থাকলে ভরা
                        // তীর, না থাকলে ফাঁকা আউটলাইন।
                        SpecialKey.SHIFT -> shiftKeyBackground(effectiveShift())
                        // v2.10.27 — বাকি সব ফাংশন কি (ব্যাকস্পেস,
                        // এন্টার, ?123/ABC/বাং, গ্লোব, ইমোজি, ডট…)
                        // অক্ষরের কি-র মতোই শেডিং।
                        else -> letterKeyBg()
                    }
                    val textOverride =
                        if (k.type == SpecialKey.ENTER) enterTextColor() else null
                    // v2.10.30 — DELETE hold-repeat শুধু অক্ষর
                    // মোছে; বামে স্লাইডে সিলেক্ট মোড চালু হলে
                    // repeat থেমে যায় (beginSwipeSelect)।
                    val holdRepeat: (() -> Unit)? =
                        if (k.type == SpecialKey.DELETE) {
                            { onSpecialKey(SpecialKey.DELETE) }
                        } else {
                            null
                        }
                    // v2.5.16 — 🌐/😀 emoji নয়, ধূসর vector আইকন।
                    // v2.5.17 — Shift আর Enter-ও বড় তীর আইকনে।
                    val iconRes = when (k.type) {
                        SpecialKey.LANG -> R.drawable.ic_globe
                        SpecialKey.EMOJI -> R.drawable.ic_smiley
                        SpecialKey.SHIFT -> R.drawable.ic_shift_outline
                        SpecialKey.DELETE -> R.drawable.ic_backspace
                        SpecialKey.ENTER -> R.drawable.ic_enter
                        else -> null
                    }
                    // v2.5.17 — Shift/Enter-এর তীর বড় করে (২৮dp)।
                    // v2.7.6 — Shift-এর তীর আরও বড়/চওড়া (৩২dp):
                    // মুরাদ চান কি-টা চওড়া হোক, তীরের পেটের
                    // দিকটা স্পষ্ট দেখাক; Enter ২৮dp-ই থাকে।
                    // v2.7.46 (1)(3) — নিচের সারির গ্লোব/ইমোজি ২৪dp → ২৮dp
                    // (Enter-এর সমান, অক্ষরের ভার মেলে); ব্যাকস্পেস
                    // ৩২dp (Shift তীরের সমান — ⌫ লেখা নয়, ভেক্টর)।
                    // v2.7.52 (1) — সব আইকন কি-সাইজের সাথে
                    // বাড়ে-কমে (iconScaleDp): গ্লোব/ইমোজি বেস
                    // ২০dp (short/৪৪dp-তে, ?123-এর ২০sp-এর সাথে
                    // মিলিয়ে — মুরাদ, ১৬:৩৯); Shift/Delete ৩২dp,
                    // Enter ২৮dp, বাকি ২৪dp। v2.7.52-ICON-SCALE-BLOCK
                    val iconSizeDp = when (k.type) {
                        SpecialKey.SHIFT -> iconScaleDp(32)
                        SpecialKey.DELETE -> iconScaleDp(32)
                        SpecialKey.ENTER -> iconScaleDp(28)
                        SpecialKey.LANG -> iconScaleDp(20)
                        SpecialKey.EMOJI -> iconScaleDp(20)
                        else -> iconScaleDp(24)
                    }
                    // v2.5.16 — LANG কি হোল্ড করলে ইনপুট মেথড
                    // পিকার খোলে (অন্য কীবোর্ড বেছে নেওয়া যায়)।
                    val longPress: ((View) -> Unit)? =
                        if (k.type == SpecialKey.LANG) {
                            { _ -> showInputMethodPicker() }
                        } else if (k.type == SpecialKey.DOT) {
                            // v2.7.7 (৭) — ডট কি চেপে ধরলে ১৬টা
                            // চিহ্নের পপআপ (glide-select)।
                            { anchor -> showDotPopup(anchor) }
                        } else {
                            null
                        }
                    val keyView = makeKeyView(
                            k.label, null, k.weight, size,
                            { onSpecialKey(k.type) }, longPress,
                            pillBg, textOverride, holdRepeat,
                            iconRes, rowKeyHeight, iconSizeDp,
                            sideMarginDp = 2, // v2.10.32 — tight-এও পাশের ফাঁক সমান
                            rowHeightPx = rowHeightPx,
                            // v2.7.36 (2) — ↺ বোল্ড (অক্ষরের মতো মোটা)।
                            bold = k.type == SpecialKey.KAR_CANCEL,
                            swipeWordDelete = k.type == SpecialKey.DELETE,
                            // v2.7.42 (4) — সব লেআউটের স্পেসবার একই shared SPACE কোডে
                            // চিকন পিল হয় (বাংলা/ইংরেজি/চিহ্ন/ইমোজি/ফ্রেজ)।
                            isSpacePill = k.type == SpecialKey.SPACE,
                            // v2.10.27 — নিচের সারিসহ সব কি-র
                            // কনটেন্ট উল্লম্ব মাঝখানে (স্পেসবারের
                            // লেবেল পিলের মাঝখানে, পাশের আইটেম
                            // একই সেন্টার লাইনে)।
                            // v2.10.12 (9) — স্পেসবার UP-কমিট (স্লাইড
                            // ধরতে DOWN-এ কমিট নয়) + স্লাইড-কার্সর।
                            commitOnDown = commitOnDown && k.type != SpecialKey.SPACE,
                            slidePopupOnMove = k.type == SpecialKey.DOT,
                            spaceSlide = k.type == SpecialKey.SPACE,
                            exactAlign = exactAlign
                        )
                    if (k.type == SpecialKey.SHIFT) {
                        shiftKeyView = keyView
                        shiftIconView =
                            (keyView as? android.view.ViewGroup)?.getChildAt(0) as? ImageView
                    }
                    row.addView(keyView)
                }
            }
        }
        if (rightSpacerWeight > 0f) {
            row.addView(
                View(this),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, rightSpacerWeight)
            )
        }
        // v2.7.9 (১) — ফাঁকায় টাচ সবচেয়ে কাছের কি-তে যায়
        // (dead zone নেই) — onKeyRowTouch দেখো।
        row.setOnTouchListener { _, event -> onKeyRowTouch(row, event) }
        root.addView(row)
    }

    /** v2.10.14 (2) — অক্ষরের কি-র শেডের রং (এক জায়গায়):
     *  ডার্কে #121212 (ব্যাকগ্রাউন্ড #000000 থেকে সবে চোখে
     *  পড়ে), লাইটে #FFFFFF (ব্যাকগ্রাউন্ড #FAFAFA থেকে সবে
     *  চোখে পড়ে)। v2.10.12-এর ডার্ক #202124 অনেক চোখে
     *  পড়ত বলে মুরাদ হালকা করতে বলেছেন। সাদা keyColour-এ
     *  দুই থিমেই #FFFFFF (আগের মতো)। স্পেসবারও এই রংই
     *  মানে (spaceFillColor দেখো) — আলাদা স্পেসবার-শেড নেই। */
    private fun letterKeyColor(): Int {
        // v2.10.16 (9) — শেডিং বন্ধ থাকলে প্লেইন কীবোর্ড: কি-র
        // রং ব্যাকগ্রাউন্ডের সমান (বাক্স দেখা যাবে না)।
        if (!SettingsStore.isKeyShadingEnabled(this)) return bgColor()
        // v2.10.30 — শেডিং প্রিসেট অনুযায়ী: White #FFFFFF,
        // Grey #3C4043 (ব্যাকগ্রাউন্ড #303134 থেকে সবে হালকা),
        // Dark #121212।
        return when (themePresetName) {
            "White" -> Color.parseColor("#FFFFFF")
            "Grey" -> Color.parseColor("#3C4043")
            else -> Color.parseColor("#121212")
        }
    }

    /** v2.10.12 (13) — কি-র শেডিং (বর্ডার ছাড়াই, Gboard-ধাঁচে):
     *  কি ব্যাকগ্রাউন্ডের চেয়ে সবে একটু হালকা (রং letterKeyColor
     *  দেখো)। setStroke কোথাও নেই — কোনো বর্ডার/আউটলাইন নেই। */
    /** v2.10.30 — শেডিং বাক্সের ইনসেট ড্রয়েবল (exactAlign):
     *  InsetDrawable-এর ৪-ইনসেট কনস্ট্রাক্টর API 26+ বলে
     *  minSdk 24-এ LayerDrawable + setLayerInset (API 1)। */
    private fun insetBoxDrawable(
        d: android.graphics.drawable.Drawable, sideDp: Int
    ): android.graphics.drawable.Drawable =
        android.graphics.drawable.LayerDrawable(arrayOf(d)).apply {
            setLayerInset(
                0, dp(sideDp), dp(keyVerticalMarginDp),
                dp(sideDp), dp(keyVerticalMarginDp)
            )
        }

    private fun letterKeyBg(): GradientDrawable =
        applyKeyStyle(
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = if (keyShape == "square") 0f else dp(10).toFloat()
            },
            letterKeyColor()
        )

    /** ভাষা কি হোল্ড করলে Android-এর ইনপুট মেথড পিকার খোলে,
     *  যাতে অন্যান্য অ্যাক্টিভ কীবোর্ড দেখে বেছে নেওয়া যায়। */
    private fun showInputMethodPicker() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showInputMethodPicker()
    }

    // ---------- v2.5.17 — টুলবার মেনু প্যানেল + ড্র্যাগ-ড্রপ ----------

    /** প্যানেলে দেখানোর জন্য প্রতিটি টুলবার ফিচারের বাংলা নাম। */
    private val toolbarItemLabels = mapOf(
        "mode" to "Mode",
        "grammar" to "Grammar",
        "tone" to "Tone",
        "askai" to "Ask AI",
        "rewrite" to "Rewrite",
        "clipboard" to "Clipboard",
        "paste" to "Paste",
        "copy" to "Copy",
        "cut" to "Cut",
        "undo" to "Undo",
        "redo" to "Redo",
        "selectall" to "Select All",
        "translate" to "Translate",
        "settings" to "Settings",
        "onehanded" to "One-handed"
    )

    private fun toolbarItemType(item: String): SpecialKey? = when (item) {
        "emoji" -> SpecialKey.EMOJI
        "mode" -> SpecialKey.MODE
        "grammar" -> SpecialKey.GRAMMAR
        "tone" -> SpecialKey.TONE
        "askai" -> SpecialKey.ASKAI
        "rewrite" -> SpecialKey.REWRITE
        "clipboard" -> SpecialKey.CLIPBOARD
        "paste" -> SpecialKey.PASTE
        "copy" -> SpecialKey.COPY
        "cut" -> SpecialKey.CUT
        "undo" -> SpecialKey.UNDO
        "redo" -> SpecialKey.REDO
        "selectall" -> SpecialKey.SELECT_ALL
        "translate" -> SpecialKey.TRANSLATE
        "settings" -> SpecialKey.SETTINGS
        "onehanded" -> SpecialKey.ONE_HANDED
        else -> null
    }

    private fun toolbarItemIconRes(item: String): Int? = when (item) {
        "emoji" -> R.drawable.ic_smiley
        "mode" -> R.drawable.ic_mode
        "tone" -> R.drawable.ic_tone
        "grammar" -> R.drawable.ic_grammar
        "askai" -> R.drawable.ic_askai
        "clipboard" -> R.drawable.ic_clipboard
        "paste" -> R.drawable.ic_paste
        "copy" -> R.drawable.ic_copy
        "cut" -> R.drawable.ic_cut
        // v2.10.16 (6) — এক হাতে চালানো: আঙুল দিয়ে ফোনের
        // কোনায় ট্যাপ (ic_one_handed); "◐" গ্লিফ আর নেই।
        "onehanded" -> R.drawable.ic_one_handed
        "settings" -> R.drawable.ic_settings
        // v2.7.4 — Rewrite/Undo/Redo আগে টেক্সট গ্লিফ (↻/↩/↪)
        // ছিল — ছোট আর চিকন দেখাত; এখন মোটা vector আইকন।
        "rewrite" -> R.drawable.ic_rewrite
        "undo" -> R.drawable.ic_undo
        "redo" -> R.drawable.ic_redo
        "selectall" -> R.drawable.ic_select_all
        "translate" -> R.drawable.ic_translate
        else -> null
    }

    // v2.7.4 — Rewrite/Undo/Redo আর গ্লিফ নয়, vector আইকন
    // (toolbarItemIconRes দেখো) — তাই এখান থেকে বাদ।
    // v2.7.32 (2) - Grammar/Ask AI-ও এখন vector আইকন (ic_grammar /
    // ic_askai) — গ্লিফ আর নেই, তাই এখানে কিছু থাকে না।
    private fun toolbarItemGlyph(item: String): String? = when (item) {
        // v2.10.16 (6) — এক হাতে চালানো এখন vector আইকন
        // (ic_one_handed, toolbarItemIconRes দেখো) — "◐" গ্লিফ
        // আর নেই, তাই এখানে কিছু থাকে না।
        else -> null
    }

    // v2.7.52 (1) — সব কি-র আইকন কি-সাইজের সাথে বাড়ে-কমে (মুরাদ,
    // ২০:৪২): কি-সাইজ (keyHeightDp ৪৪/৫০/৫৬) বাড়লে আইকনও
    // অনুপাতে বাড়ে — নইলে বড় কি-তে আইকন বেমানান ছোট লাগে।
    // বেস short/৪৪dp-তে। v2.7.52-ICON-SCALE-HELPERS
    private fun iconScaleDp(baseDp: Int): Int =
        Math.round(baseDp * keyHeightDp / 44f)

    // v2.7.53 — টুলবার আইকন: বেস স্মলে ১৮dp (v2.7.52-এর
    // ২৪dp স্মলে বড় দেখাত — মুরাদ, ২১:৩২); কি-সাইজের সাথে
    // বাড়ে (iconScaleDp-এর মতোই), তবে ২৮dp-এ ক্যাপ (৩২dp
    // স্ট্রিপে জায়গা রাখতে)। short-এ ১৮dp, medium-এ ২০dp,
    // tall-এ ২৩dp। v2.7.53-TOOLBAR-ICON-BASE
    // v2.10.33 — সাজেশন বার অনুপাতে স্কেল (মুরাদ, ১২ ডিসেম্বর
    // ২০২৬): কীবোর্ডের উচ্চতা বাড়লে বারের রো উঁচু হয়
    // (short ৩৬ / medium ৪১ / tall ৪৬dp — কি-উচ্চতা ৪২/৪৮/৫৪-এর
    // অনুপাতে; small+small-এও আগের ৩২dp-র চেয়ে উঁচু)।
    private fun stripHeightDp(): Int =
        Math.round(36f * keyHeightDp / 42f).coerceIn(34, 46)

    // v2.10.33 — অক্ষরের সাইজ বাড়লে টুলবার আইকন বড় হয়
    // (small ২০ / medium ২২ / large ২৪dp; আগের short-এ ১৮dp
    // রোগা লাগত)। স্ট্রিপের ভেতরে জায়গা রাখতে ক্যাপ।
    private fun toolbarIconSizeDp(): Int {
        val byFont = when {
            keyFontSizeSp >= 28f -> 24
            keyFontSizeSp >= 26f -> 22
            else -> 20
        }
        return minOf(byFont, stripHeightDp() - 10)
    }

    // v2.10.33 — মাইক স্পেশাল: টুলবার আইকনের চেয়ে ১০dp বড়
    // (small ৩০ / medium ৩২ / large ৩৪dp), স্ট্রিপে ধরে এমন ক্যাপ।
    private fun micIconSizeDp(): Int =
        minOf(toolbarIconSizeDp() + 10, stripHeightDp() - 2)

    // v2.10.33 — সাজেশনের লেখা অক্ষরের সাইজের অনুপাতে
    // (small ১৬ / medium ১৭ / large ১৮sp)।
    private fun suggestionTextSp(): Float = when {
        keyFontSizeSp >= 28f -> 18f
        keyFontSizeSp >= 26f -> 17f
        else -> 16f
    }

    // v2.10.33 — ভয়েস স্ট্যাটাস/নো-ইনপুট লেখা (small ১৮ /
    // medium ১৯ / large ২০sp)।
    private fun stripStatusTextSp(): Float = suggestionTextSp() + 2f

    // v2.10.33 — ক্লিপবোর্ড চিপের লেখা/আইকন অনুপাতে
    // (লেখা ১৫/১৬/১৭sp, আইকন ১৮/২০/২২dp)।
    private fun chipTextSp(): Float = suggestionTextSp() - 1f
    private fun chipIconSizeDp(): Int = toolbarIconSizeDp() - 2

    /** টুলবার আইটেমের আইকন ভিউ (vector বা monochrome গ্লিফ)। */
    private fun toolbarItemIconView(item: String): View {
        val iconRes = toolbarItemIconRes(item)
        return if (iconRes != null) {
            ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(textColor())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                // v2.7.52 (1) — প্যানেল কার্ডের আইকনও কি-সাইজের
                // সাথে বাড়ে-কমে (টুলবারের মতোই, ২৮dp ক্যাপ)।
                // v2.7.52-PANEL-CARD-ICON
                layoutParams = LinearLayout.LayoutParams(dp(toolbarIconSizeDp()), dp(toolbarIconSizeDp()))
            }
        } else {
            TextView(this).apply {
                text = toolbarItemGlyph(item) ?: ""
                textSize = 18f
                setTextColor(textColor())
                gravity = Gravity.CENTER
            }
        }
    }

    /** ফিচার প্যানেল (v2.7.41 (2) — Gboard-ধাঁচে মিনিমাল):
     *  টুলবারে থাকা আইটেম আর নিচে দেখায় না — প্যানেলে শুধু
     *  টুলবারে নেই এমন টুলগুলোই থাকে ("More features")।
     *  একটা টুল যেকোনো এক জায়গাতেই দেখাবে — বারে অথবা
     *  প্যানেলে, দুই জায়গায় কখনো নয়। কার্ডে ট্যাপ করলে
     *  ফিচারটা চলে; long-press করে ড্র্যাগ করলে টুলবারে
     *  তোলা যায় (আর বারের টুল টেনে এনে ছাড়লে প্যানেলে
     *  চলে যায় — onPanelDrag দেখো)। */
    private fun buildToolbarPanel(): ScrollView {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor())
            // v2.7.53 — বাম প্যাডিং ৪dp → ০dp (হেডার-লেখা
            // Dictionary-র মতো ১২dp থেকে শুরু হবে) আর উপরের
            // প্যাডিং ০dp → ২dp: হেডার ৪৮dp-তে সেন্টার হয়ে
            // লেখা ২৬dp লাইনে থাকে। v2.7.53-PANEL-HEADER-ALIGN
            setPadding(dp(0), dp(2), dp(4), dp(4))
        }
        val visible = toolbarOrder
        // v2.7.12 (৪) — লুকানো আইটেমের ক্রমও সেভ করা
        // (hiddenToolbarOrder) — প্যানেলে ড্র্যাগ করে
        // সাজানো যাবে, TOOLBAR_ITEMS-এর ডিফল্ট ক্রম নয়।
        val hidden = SettingsStore.hiddenToolbarOrder(this, visible)
        if (hidden.isNotEmpty()) {
            panel.addView(sectionHeader("More features"))
            panel.addView(featureGrid(hidden, "hidden"))
        }
        panel.setOnDragListener { v, event -> onPanelDrag(v, event) }
        // v2.7.37 (7) — ইনসারশন গাইড: প্যানেলের ওপরে ভাসমান
        // খাড়া দাগ (দাঁড়ির মতো) — FrameLayout-এ প্যানেলের
        // ওপরে বসে, প্যানেলের লেআউট নাড়ে না; শুরুতে লুকানো।
        val indicator = View(this).apply {
            setBackgroundColor(textColor())
            visibility = View.GONE
        }
        panelDragIndicatorView = indicator
        val panelFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(
                panel,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
            addView(indicator)
        }
        // v2.7.1 — প্যানেল কীবোর্ড এরিয়ার ভেতরেই খুলবে: নির্দিষ্ট
        // উচ্চতার ScrollView (অক্ষরের ৫ সারির সমান) — খুললে মোট
        // উচ্চতা বাড়ে না, তাই উইন্ডো উপরে (অ্যাপের কনটেন্টের
        // উপরে) ওঠে না; কনটেন্ট লম্বা হলে ভেতরে স্ক্রল হয়।
        return ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                // v2.7.42 (3) — প্যানেলের উচ্চতা সারি-এলাকার নির্দিষ্ট
                // উচ্চতার সমান (অক্ষরের কীবোর্ডের সমান)।
                rowsAreaHeightPx()
            )
            visibility = if (toolbarPanelOpen) View.VISIBLE else View.GONE
            addView(panelFrame)
        }
    }

    // v2.7.50 (1) — সব প্যানেল হেডার ১৪sp বোল্ড: "More features"-ও
    // ১৩sp (বোল্ড নয়, হালকা রঙ) থেকে ১৪sp বোল্ড + textColor —
    // Mode/Clipboard/Dictionary হেডারের মতো।
    private fun sectionHeader(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTypeface(null, Typeface.BOLD)
        setTextColor(textColor())
        // v2.7.53 — হেডার উচ্চতা ৪৮dp ফিক্সড, লেখা সেন্টারে
        // (২৬dp লাইন); উপর/নিচের প্যাডিং তোলা (উচ্চতা ফিক্সড
        // বলে সেন্টারিং-ই অবস্থান ঠিক করে)।
        // v2.7.53-HEADER-HEIGHT
        setPadding(dp(8), dp(0), dp(8), dp(0))
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(48)
        )
    }

    /** ৫ কলামের কার্ড-গ্রিড (সারি করে LinearLayout দিয়ে)।
     *  v2.7.36 (3) — ৪ → ৫ কলাম: 'More Features' (৮টা) হয়
     *  ৫+৩। v2.7.41 (2) — প্যানেলে এখন একটাই গ্রিড ("hidden")
     *  থাকে — "In toolbar" ভাগ তোলা হলো; section প্যারামিটার
     *  ড্র্যাগ-ড্রপের টার্গেট-হিসেবের জন্য রইল। */
    private fun featureGrid(items: List<String>, section: String): LinearLayout {
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = section
        }
        for (chunk in items.chunked(PANEL_GRID_COLUMNS)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (item in chunk) {
                row.addView(
                    featureCard(item),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    }
                )
            }
            // শেষ সারি ৫-এর কম হলে ফাঁকা জায়গা পূরণ (কার্ড সমান থাকে)।
            repeat(PANEL_GRID_COLUMNS - chunk.size) {
                row.addView(
                    View(this),
                    LinearLayout.LayoutParams(0, 0, 1f)
                )
            }
            grid.addView(row)
        }
        return grid
    }

    private fun featureCard(item: String): LinearLayout {
        val type = toolbarItemType(item)
        // v2.7.32 (5) — কার্ডের ধূসর ব্যাকগ্রাউন্ড নেই — ট্রান্সপারেন্ট;
        // শুধু আইকন + লেবেল থাকে।
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(10), dp(4), dp(10))
            // v2.7.34 (5) — চাপলে ধূসর ট্যাপ-ব্যাকগ্রাউন্ড (keyShape
            // অনুযায়ী রাউন্ড/স্কয়ার), টুলবার আইকনের মতোই।
            background = toolbarRippleBg()
        }
        card.addView(toolbarItemIconView(item))
        card.addView(TextView(this).apply {
            text = toolbarItemLabels[item] ?: item
            textSize = 12f
            setTextColor(textColor())
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        })
        card.setOnClickListener {
            // v2.7.35 (4) — ধূসর ফিডব্যাকটা দেখা যাক: প্যানেল
            // বন্ধ + অ্যাকশন ১২০ms দেরি (সাজেশন-ট্যাপ ফ্ল্যাশের
            // মতো) — নইলে ক্লিকের সাথেই প্যানেল বন্ধ হয়ে
            // ripple কাটা পড়ে, ধূসরটা চোখে পড়ে না। গার্ড:
            // এর মধ্যে প্যানেল বন্ধ হয়ে গেলে (আরেকটা কার্ড/
            // ব্যাক) অ্যাকশন আর চলবে না।
            voiceDotsHandler.postDelayed({
                if (!toolbarPanelOpen) return@postDelayed
                closeToolbarPanel()
                if (type != null) onSpecialKey(type)
            }, 120)
        }
        card.setOnLongClickListener {
            startToolbarDrag(card, item)
            true
        }
        return card
    }

    private fun toggleToolbarPanel() {
        toolbarPanelOpen = !toolbarPanelOpen
        // দুটো প্যানেল একসাথে কখনো খোলে না।
        if (toolbarPanelOpen) modePanelOpen = false
        // v2.7.49 (2) — অটো-ক্লোজ: টুলবার প্যানেল খুললে
        // Clipboard মোড বন্ধ হয় (মোড letter-এ ফেরত)।
        if (toolbarPanelOpen && (mode == Mode.CLIPBOARD)) {
            mode = lastLangMode
            clipboardEditMode = false
        }
        refreshKeyboard()
    }

    private fun closeToolbarPanel() {
        // v2.7.62 (4) — মোড প্যানেল বন্ধ হলে টুলবারের ধূসরও
        // যেতেই হবে: ধূসর শুধু টুলবার বিল্ডেই বসে/ওঠে
        // (isToolbarToolActive → toolbarActiveBg, বিল্ডের
        // সময়), আর এই ফাংশন আগে রিবিল্ড ছাড়াই প্যানেল
        // লুকাত — তাই অ্যাকশন বাটন/মাইক চাপলে প্যানেল বন্ধ
        // হলেও Mode আইকন ধূসর থেকে যেত (মুরাদ, ০৩:১১)।
        // মোড প্যানেল আসলেই খোলা থাকলে refreshKeyboard()
        // ডাকো — টুলবার নতুন করে বানায়, ধূসর ওঠে। প্যানেল
        // খোলা না থাকলে রিবিল্ড নয় (প্রতি কি-প্রেসে এই
        // ফাংশন ডাকা হয়)। CLIPBOARD ট্যাপে
        // modePanelOpen খোলা থাকলে এখানেও একবার + ওই শাখায়
        // আরেকবার রিবিল্ড হয় — বিরল পথ, শুধু CPU খরচ, একই
        // ফ্রেমে দুটো setInputView বলে ফ্লিকার হয় না।
        val wasModePanelOpen = modePanelOpen
        toolbarPanelOpen = false
        toolbarPanelView?.visibility = View.GONE
        // v2.7.41 (1) — Mode মেনু প্যানেলটাও একই সাথে বন্ধ
        // (দুটো প্যানেল একই জায়গায় খোলে; যেকোনো টুল চাপলে
        // দুটোই বন্ধ হয় — onSpecialKey-এর শুরুতে এটা ডাকা হয়)।
        modePanelOpen = false
        modePanelView?.visibility = View.GONE
        rowsContainerView?.visibility = View.VISIBLE
        // v2.7.7 (১৩) — প্যানেল বন্ধ হলে মেনু বাটন আবার গ্রিড
        // (ভয়েস চালু থাকলে ✕ থাকে — আইকনটা refreshMenuButton
        // updateStripState-এর ভেতর থেকে ঠিক করে)।
        updateStripState()
        if (wasModePanelOpen) refreshKeyboard()
    }

    /** v2.7.41 (1) — Mode মেনু প্যানেল: একটা Mode বাটন,
     *  চাপলে টুলবারের নিচে (অক্ষরের সারির জায়গায়, ফিচার
     *  প্যানেলের মতোই) এই মেনু খোলে — Original / Refine /
     *  Professional, তিনটা সারি। বর্তমান মোড বোল্ড + ডানে
     *  "✓" দিয়ে চেনা যায়। সারিতে ট্যাপ করলে সেই মোড
     *  SettingsStore.tone-এ সেভ হয়, প্যানেল বন্ধ হয়ে
     *  কীবোর্ডে ফেরে। মোড একটাই সেটিং — ভয়েস টাইপিং আর
     *  Tone বাটন দুটোই এটা মানে, তাই কীবোর্ড থেকে বদলালে
     *  দুটোরই মোড বদলাবে। */
    /** v2.7.42 (2) — Mode প্যানেল নতুন ডিজাইন: হেডার 'AI Writing
     *  Mode' (১৮sp বোল্ড, Clipboard/Dictionary হেডারের মতো — ১৩sp
     *  ধূসর sectionHeader নয়); নিচে তিন মোড একটাই সারিতে পাশাপাশি —
     *  প্রতিটার আগে রেডিও বাটন (গোল বৃত্ত, সিলেক্টেডটায় ভরা);
     *  ✓ উঠে গেছে (রেডিও-ই চিহ্ন)। মোডের নাম ১৪sp (এক লাইনে
     *  আঁটাতে — ৩২০dp ফোনেও ধরে: সবচেয়ে চওড়া কেস ~৩০৫dp)।
     *  প্যানেলের উচ্চতা v2.7.43 (5)-এ পুরো সারি-এলাকা
     *  (rowsAreaHeightPx — কমপ্যাক্ট dp(96) বাতিল): তিন
     *  মোড উপরে, নিচে ফাঁকা — কীবোর্ড কখনো ছোট হয় না।
     *  ট্যাপে selectMode (সেভ + বন্ধ) — আগের মতোই। */
    /** v2.7.47 (1) — মোডের বর্ণনা, বাংলায় (হুবহু) — Mode প্যানেলে
     *  দেখায়। ইংরেজি বর্ণনা অনেকেই বুঝবে না (মুরাদ, ০৩:২৯) —
     *  তাই তিন মোডের কাজ বাংলায় লেখা। সিলেক্টেড লেখা ("<mode>
     *  mode selected") ইংরেজিতেই থাকে (মুরাদের সংশোধন, ০৩:৩৩)। */
    private fun modeDescription(tone: String): String = when (tone) {
        "Original" -> "অরিজিনাল আপনার কথাগুলো হুবহু রাখে, যেমন বলেছেন তেমনই। শুধু দাঁড়ি-কমা বসানো হয় আর স্পষ্ট বানান ভুল ঠিক করা হয়। কিছুই নতুন করে সাজানো হয় না।"
        "Refine" -> "রিফাইন আপনার কথাকে সাবলীল, স্বাভাবিক লেখায় বদলে দেয়। অপ্রয়োজনীয় শব্দ, ভুল শুরু আর পুনরাবৃত্তি সরিয়ে দেওয়া হয়, আর ব্যাকরণ ও দাঁড়ি-কমা ঠিক করা হয় — আপনার সুর আর অর্থ একই থাকে।"
        "Professional" -> "প্রফেশনাল আপনার কথাগুলোকে ফরমাল, পেশাদার ঢঙে নতুন করে লেখে। আপনার অর্থ আর বিষয়বস্তু হুবহু একই থাকে — শুধু ধরনটা ফরমাল হয়।"
        else -> ""
    }

    private fun buildModePanel(): ScrollView {
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor())
            // v2.7.53 — বাম প্যাডিং ৪dp → ০dp (হেডার-লেখা
            // Dictionary-র মতো ১২dp থেকে শুরু হবে) আর উপরের
            // প্যাডিং ০dp → ২dp: হেডার ৪৮dp-তে সেন্টার হয়ে
            // লেখা ২৬dp লাইনে থাকে। v2.7.53-MODE-HEADER-ALIGN
            setPadding(dp(0), dp(2), dp(4), dp(4))
        }
        list.addView(TextView(this).apply {
            text = "AI Writing Mode"
            // v2.7.49 (3) — হেডার ১৪sp বোল্ড, বামে সারিবদ্ধ
            // (মুরাদ, ১৪:০৬ — ১১:৫৪-এর "ডান" বলাটা ভুল ছিল;
            // আসলে বামে হবে। শুধু রেডিও সারি আর কনফার্মেশন
            // সেন্টারে)।
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor())
            // v2.7.53 — হেডার উচ্চতা ৪৮dp ফিক্সড, লেখা সেন্টারে
            // (২৬dp লাইন); উপর/নিচের প্যাডিং তোলা (উচ্চতা
            // ফিক্সড বলে সেন্টারিং-ই অবস্থান ঠিক করে)।
            // v2.7.53-HEADER-HEIGHT
            setPadding(dp(8), dp(0), dp(8), dp(0))
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            )
        })
        val current = SettingsStore.tone(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        for (tone in SettingsStore.TONES) {
            val isCurrent = tone == current
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(12), dp(6), dp(12))
                background = toolbarRippleBg()
            }
            cell.addView(ImageView(this).apply {
                setImageResource(if (isCurrent) R.drawable.ic_radio_on else R.drawable.ic_radio_off)
                setColorFilter(textColor())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            })
            cell.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(4), 0)
            })
            cell.addView(TextView(this).apply {
                text = tone
                textSize = 14f
                setTypeface(null, if (isCurrent) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(textColor())
            })
            cell.setOnClickListener { selectMode(tone) }
            row.addView(cell)
        }
        list.addView(row)
        // v2.7.46 (5) — সিলেক্ট করা মোডের বর্ণনা (উপরের বড় বক্স)
        // + কোন মোড সিলেক্ট করা আছে (নিচের ছোট বক্স)। মোড বদলালে
        // selectMode-এর refreshKeyboard() প্যানেলটা আবার বানায়,
        // তাই বর্ণনা/সিলেক্টেড লেখা নিজে নিজে হালনাগাদ হয়।
        // v2.7.47 (1) — বর্ণনার জায়গা ফিক্সড (১১৬dp): সবচেয়ে
        // লম্বা বাংলা বর্ণনা (Refine, ৩২০dp ফোনে ৫ লাইন × ১৮.৮dp
        // = ৯৪dp + প্যাডিং ১৪dp = ১০৮dp) ধরে, সাথে ৮dp মার্জিন;
        // ছোট বর্ণনায় নিচে ফাঁকা থাকে, তাই সিলেক্টেড লেখা
        // সবসময় একই জায়গায় থাকে — বর্ণনার দৈর্ঘ্য বদলালেও
        // নড়ে না, বর্ণনায় এর কোনো প্রভাব পড়ে না।
        list.addView(TextView(this).apply {
            text = modeDescription(current)
            textSize = 14f
            setTextColor(textColor())
            setPadding(dp(8), dp(10), dp(8), dp(4))
            gravity = Gravity.TOP
            // v2.7.51 (9) — বর্ণনা জাস্টিফাই (মুরাদ, ১৬:০২):
            // লাইনগুলো ছোট-বড় নয় — তিন লাইন হলে তিন লাইন
            // সমান, চার লাইন হলে চার লাইন সমান। শুধু শেষের
            // লাইন সমান না হলেও চলে (১৬:০৩: শেষের লাইন জোর
            // করে বড় করলে ইমোজির মতো জাস্টিফাইয়ে ছড়িয়ে
            // যায়)। JUSTIFICATION_MODE_INTER_WORD শব্দের
            // মাঝের ফাঁক বাড়িয়ে সব লাইন সমান করে — শেষের
            // লাইন ছাড়া (সেটা বাম-সারিবদ্ধই থাকে)। public
            // API-তে INTER_LINE বলে কিছু নেই (Layout-এ শুধু
            // NONE আর INTER_WORD — API ২৬+; তার নিচে
            // বাম-সারিবদ্ধই থাকে)।
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                justificationMode = android.text.Layout.JUSTIFICATION_MODE_INTER_WORD
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(116)
            )
        })
        // v2.7.47 (1) — সিলেক্টেড লেখা (ইংরেজিতেই থাকে):
        // টাইপিং অ্যানিমেশন চললে আংশিক লেখা দেখায়, নইলে পুরো।
        // ভিউটা ফিল্ডে রাখা হয়, যাতে টিক ফাংশন হালনাগাদ করতে পারে।
        val selectedTarget = "$current mode selected"
        val selectedText = if (modeTypewriterRunning && modeTypewriterTarget == selectedTarget) {
            modeTypewriterTarget.substring(0, modeTypewriterCount)
        } else {
            modeTypewriterTarget = selectedTarget
            modeTypewriterCount = selectedTarget.length
            modeTypewriterRunning = false
            selectedTarget
        }
        val selectedView = TextView(this).apply {
            text = selectedText
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor())
            setPadding(dp(8), dp(4), dp(8), dp(4))
            // v2.7.49 (3) — কনফার্মেশন সেন্টারে (মুরাদ, ১৪:০৬)।
            gravity = Gravity.CENTER
        }
        modeSelectedView = selectedView
        list.addView(selectedView)
        return ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                // v2.7.43 (5) — Mode প্যানেল পুরো সারি-এলাকার
                // উচ্চতায় (কমপ্যাক্ট dp(96) বাতিল): তিনটা
                // মেনু উপরে, নিচে ফাঁকা — কীবোর্ড কখনো ছোট
                // হয় না (সাইজ সব অবস্থায় একই)।
                rowsAreaHeightPx()
            )
            visibility = if (modePanelOpen) View.VISIBLE else View.GONE
            addView(list)
        }
    }

    private fun toggleModePanel() {
        modePanelOpen = !modePanelOpen
        // দুটো প্যানেল একসাথে কখনো খোলে না।
        if (modePanelOpen) toolbarPanelOpen = false
        // v2.7.49 (2) — অটো-ক্লোজ: Mode প্যানেল খুললে নিচের
        // Clipboard মোড বন্ধ হয় (মোড letter-এ ফেরত) —
        // একসাথে একটাই উইন্ডো।
        if (modePanelOpen && (mode == Mode.CLIPBOARD)) {
            mode = lastLangMode
            clipboardEditMode = false
        }
        // v2.7.47 (1) — প্যানেল বন্ধ হলে টাইপিং অ্যানিমেশন থামে।
        if (!modePanelOpen) {
            modeTypewriterHandler.removeCallbacks(modeTypewriterRunnable)
            modeTypewriterRunning = false
        }
        refreshKeyboard()
    }

    private fun closeModePanel() {
        modePanelOpen = false
        // v2.7.47 (1) — প্যানেল বন্ধ হলে টাইপিং অ্যানিমেশন থামে।
        modeTypewriterHandler.removeCallbacks(modeTypewriterRunnable)
        modeTypewriterRunning = false
        // v2.7.50 (2) — refreshKeyboard() ডাকা হলো: টুলবারের ধূসর
        // (isToolbarToolActive → toolbarActiveBg) শুধু রিবিল্ডেই
        // ওঠে — আগে শুধু updateStripState() ডাকায় (প্যানেল লুকিয়ে
        // সারি দেখিয়ে) Mode আইকন বন্ধের পরেও ধূসর থাকত।
        // toggleModePanel()/closePanelMode() দুটোই refreshKeyboard()
        // ডাকে — একই পথে প্যানেল লুকায় + সারি দেখায় + টুলবার
        // নতুন করে বানায় (modePanelOpen false বলে)।
        refreshKeyboard()
    }

    // v2.7.48 (2a) — Clipboard প্যানেল বন্ধ করে অক্ষরের
    // কীবোর্ডে ফেরো (প্যানেলের ✕ বাটনের মতোই)।
    private fun closePanelMode() {
        mode = lastLangMode
        toolbarPanelOpen = false
        clipboardEditMode = false
        refreshKeyboard()
    }

    /** Mode বাছা হলো: সেভ করো — প্যানেল খোলাই থাকে (v2.7.46 (5):
     *  অটো-ক্লোজ বন্ধ; বন্ধ হয় শুধু Mode বাটন/Back-এ)। রেডিও +
     *  বর্ণনা + সিলেক্টেড লেখা refreshKeyboard()-এ হালনাগাদ হয়।
     *  v2.7.47 (1) — সিলেক্টেড লেখা টাইপিং অ্যানিমেশনে আসে:
     *  টার্গেট + কাউন্ট ০ করে refreshKeyboard() (প্যানেল নতুন
     *  করে বানায় — modeSelectedView নতুন ভিউ), তারপর টিক শুরু। */
    private fun selectMode(tone: String) {
        if (tone !in SettingsStore.TONES) return
        SettingsStore.prefs(this).edit().putString("tone", tone).apply()
        modeTypewriterHandler.removeCallbacks(modeTypewriterRunnable)
        modeTypewriterTarget = "$tone mode selected"
        modeTypewriterCount = 0
        modeTypewriterRunning = true
        refreshKeyboard()
        modeTypewriterHandler.postDelayed(modeTypewriterRunnable, 45)
    }

    /** v2.7.47 (1) — টাইপিং অ্যানিমেশনের এক ধাপ: আরো একটা
     *  অক্ষর দেখাও; শেষ না হলে ৪৫ms পরে আবার। প্যানেল বন্ধ
     *  থাকলে, অ্যানিমেশন না চললে বা লেখা শেষ হলে থামে।
     *  মাঝখানে আরেকটা মোড চাপলে selectMode কলব্যাক সরিয়ে
     *  নতুন টার্গেটে আবার শুরু করে — পুরনো টিক আর চলে না। */
    private fun tickModeTypewriter() {
        if (!modePanelOpen || !modeTypewriterRunning) return
        if (modeTypewriterCount >= modeTypewriterTarget.length) {
            modeTypewriterRunning = false
            return
        }
        modeTypewriterCount++
        modeSelectedView?.text = modeTypewriterTarget.substring(0, modeTypewriterCount)
        if (modeTypewriterCount < modeTypewriterTarget.length) {
            modeTypewriterHandler.postDelayed(modeTypewriterRunnable, 45)
        } else {
            modeTypewriterRunning = false
        }
    }

    /** টুলবার আইটেমের ড্র্যাগ শুরু (long-press থেকে)। */
    // v2.7.38 (2) — ভাসমান বাদ: ছায়া কার্ডের ধূসর
    // প্রেস-ব্যাকগ্রাউন্ড সহ মুভ করে (মুরাদ, ৪ ডিসেম্বর
    // ১২:১৭) — লিফট/ছোট করা নয়, টাচ-পয়েন্ট ছায়ার
    // মাঝখানে; ধূসর দেখেই বোঝা যাবে কোন বাটন মুভ হচ্ছে।
    private fun startToolbarDrag(view: View, itemKey: String): Boolean {
        val data = ClipData.newPlainText("toolbar-item", itemKey)
        return view.startDragAndDrop(data, GreyDragShadowBuilder(view), null, 0)
    }

    /** v2.7.38 (2) — ধূসর ড্র্যাগ-ছায়া: ছায়া কার্ডের
     *  আসল মাপে (১.০×), টাচ-পয়েন্ট মাঝখানে — ভাসমান
     *  নয়। প্রথমে toolbarRippleBg-এর ধূসর (রং +
     *  keyShape-এর cornerRadius) আঁকা হয়, তারপর কার্ডটা
     *  তার উপরে — চাপলে বাটনের নিচে যে ধূসর আসে, সেই
     *  ধূসর সহই বাটনটা মুভ করে। ইনসারশন গাইড (দাঁড়ির
     *  দাগ) আগের মতোই onPanelDrag-এ থাকে। */
    private inner class GreyDragShadowBuilder(view: View) : View.DragShadowBuilder(view) {
        override fun onProvideShadowMetrics(size: Point, touch: Point) {
            val v = this.view ?: return
            size.set(v.width, v.height)
            touch.set(v.width / 2, v.height / 2)
        }
        override fun onDrawShadow(canvas: Canvas) {
            val v = this.view ?: return
            val grey = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = if (keyShape == "square") 0f else dp(10).toFloat()
                setColor(if (darkTheme) Color.argb(0x66, 0x9A, 0xA0, 0xA6) else Color.argb(0x55, 0x5F, 0x63, 0x68))
            }
            grey.setBounds(0, 0, v.width, v.height)
            grey.draw(canvas)
            v.draw(canvas)
        }
    }

    /** টুলবারের উপরে ড্রপ: প্যানেল থেকে টানা আইটেম বারে যোগ হয়
     *  (ছাড়ার জায়গা অনুযায়ী ক্রমে), আর বারের আইটেম টেনে
     *  এনে ছাড়লে সেটা ওই জায়গায় সরে যায়। */
    private fun onToolbarDrag(event: android.view.DragEvent, xOffset: Float = 0f): Boolean {
        val toolbar = toolbarView ?: return false
        when (event.action) {
            android.view.DragEvent.ACTION_DRAG_STARTED -> {
                toolbarDragLastTarget = null
                if (event.clipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true) {
                    toolbar.setBackgroundColor(specialBg())
                    return true
                }
                return false
            }
            android.view.DragEvent.ACTION_DRAG_ENTERED -> {
                toolbar.setBackgroundColor(specialBg())
                return true
            }
            android.view.DragEvent.ACTION_DRAG_LOCATION -> {
                // v2.10.9 (6) — প্যানেলের মতো ইনসারশন গাইড:
                // toolbarDropTarget-এর হিসাবেই দাগের জায়গা,
                // তাই দাগ = ড্রপের জায়গা। একই টার্গেটে বারবার
                // লেআউট করো না।
                val target = toolbarDropTarget(event.x + xOffset)
                if (target != toolbarDragLastTarget) {
                    toolbarDragLastTarget = target
                    showToolbarDragIndicator(target)
                }
                return true
            }
            android.view.DragEvent.ACTION_DRAG_EXITED -> {
                toolbar.setBackgroundColor(bgColor())
                hideToolbarDragIndicator()
                return true
            }
            android.view.DragEvent.ACTION_DROP -> {
                toolbar.setBackgroundColor(bgColor())
                hideToolbarDragIndicator()
                val itemKey = event.clipData?.getItemAt(0)?.text?.toString() ?: return true
                if (itemKey !in SettingsStore.TOOLBAR_ITEMS) return true
                // ছাড়ার x থেকে বারের কোন জায়গায় বসবে
                // (toolbarDropTarget দেখো — ড্র্যাগের দাগের
                // হিসাবও একই, তাই দাগ = ড্রপের জায়গা)।
                val dropX = event.x + xOffset
                val insertAt = toolbarDropTarget(dropX)
                // v2.7.13 (৬) — টুলবারে সর্বোচ্চ ৫টা টুল: প্যানেল
                // থেকে নতুন আইটেম (আগে ছিল না) যোগ হবে না —
                // টোস্ট দেখাবে; ভেতরে রিঅর্ডার (আগে থেকে থাকা
                // আইটেম) বাধা পাবে না।
                // v2.7.40 (2) — সর্বোচ্চ এখন ৬টা।
                if (itemKey !in toolbarOrder && toolbarOrder.size >= SettingsStore.MAX_VISIBLE_TOOLBAR_ITEMS) {
                    toast("সর্বোচ্চ ১০টা টুল রাখা যাবে") // v2.10.32 — মেনু+মাইক+ইমোজিসহ মোট ১০ (মুরাদ)
                    return true
                }
                val newOrder = toolbarOrder.toMutableList()
                newOrder.remove(itemKey)
                newOrder.add(insertAt.coerceIn(0, newOrder.size), itemKey)
                toolbarOrder = newOrder
                SettingsStore.saveToolbarOrder(this, newOrder)
                // v2.7.6 — ড্রপের পর প্যানেল খোলাই থাকবে (বন্ধ
                // হবে না) — মুরাদ যত খুশি বাটন অ্যারেঞ্জ করবেন;
                // বন্ধ হবে শুধু মেনু বাটনে দ্বিতীয়বার ক্লিক করলে।
                // toolbarPanelOpen সত্যি থাকে বলে refreshKeyboard()
                // প্যানেল খোলা রেখেই নতুন অর্ডারে ভিউ বানায়।
                refreshKeyboard()
                return true
            }
            android.view.DragEvent.ACTION_DRAG_ENDED -> {
                toolbar.setBackgroundColor(bgColor())
                hideToolbarDragIndicator()
                return true
            }
            else -> return false
        }
    }

    /** v2.7.12 (৪) — প্যানেলের উপরে ড্রপ (v2.7.41 (2) — এখন
     *  একটাই ভাগ, "More features"): টুলবারের আইটেম টেনে এনে
     *  ছাড়লে সেটা টুলবার থেকে সরে প্যানেলে যায়; প্যানেলের
     *  ভেতরে ছাড়লে শুধু প্যানেলের ক্রম বদলায় (সেভ হয়)।
     *  টুলবারে তোলা যায় শুধু বারের উপরে ড্রপ করে
     *  (onToolbarDrag)। ড্রপের জায়গা থেকে কোন অবস্থান
     *  (panelDropTarget) বের করা হয়।
     *  v2.7.37 (7) — টানার সময় ইনসারশন গাইড (দাঁড়ির মতো
     *  খাড়া দাগ) দেখায় — ACTION_DRAG_LOCATION-এ
     *  panelDropTarget-এর হিসাবেই জায়গা বের করে, তাই দাগ
     *  আর আসল ড্রপ একই জায়গায় থাকে। */
    private fun onPanelDrag(panelView: View, event: android.view.DragEvent): Boolean {
        when (event.action) {
            android.view.DragEvent.ACTION_DRAG_STARTED -> {
                panelDragLastTarget = null
                return event.clipDescription?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true
            }
            android.view.DragEvent.ACTION_DRAG_LOCATION -> {
                // v2.7.37 (7) — আঙুলের সাথে সাথে ইনসারশন
                // গাইড সরাও — panelDropTarget-এর হিসাবেই,
                // তাই দাগের জায়গা = ড্রপের জায়গা। একই
                // টার্গেটে বারবার লেআউট করো না।
                val target = panelDropTarget(panelView, event.x, event.y)
                if (target == null) {
                    hidePanelDragIndicator()
                } else if (target != panelDragLastTarget) {
                    panelDragLastTarget = target
                    showPanelDragIndicator(panelView, target)
                }
                return true
            }
            android.view.DragEvent.ACTION_DRAG_EXITED -> {
                hidePanelDragIndicator()
                return true
            }
            android.view.DragEvent.ACTION_DRAG_ENDED -> {
                hidePanelDragIndicator()
                return true
            }
            android.view.DragEvent.ACTION_DROP -> {
                hidePanelDragIndicator()
                val itemKey = event.clipData?.getItemAt(0)?.text?.toString() ?: return true
                if (itemKey !in SettingsStore.TOOLBAR_ITEMS) return true
                // v2.10.3 — Emoji ফিক্সড: প্যানেলে ছাড়লেও সরবে না।
                if (itemKey == "emoji") return true
                val target = panelDropTarget(panelView, event.x, event.y)
                if (target == null) {
                    // জায়গা বের করা না গেলে আগের আচরণ:
                    // টুলবারের আইটেম হলে শুধু সরিয়ে দাও।
                    if (itemKey in toolbarOrder) {
                        val newOrder = toolbarOrder.toMutableList()
                        newOrder.remove(itemKey)
                        toolbarOrder = newOrder
                        SettingsStore.saveToolbarOrder(this, newOrder)
                        refreshKeyboard()
                    }
                    return true
                }
                // v2.7.41 (2) — প্যানেলে এখন একটাই ভাগ
                // ("hidden"): টুলবারের আইটেম টেনে এনে ছাড়লে
                // সেটা টুলবার থেকে সরে প্যানেলে যায়; প্যানেলের
                // ভেতরে ছাড়লে শুধু প্যানেলের ক্রম বদলায়।
                // v2.7.37 (7) — forward-ড্র্যাগের এক-ঘর ভুল ঠিক
                // করো (panelDropFinalIndex দেখো): remove()-এর
                // পর তালিকা এক ঘর ছোট হয়।
                val finalIndex = panelDropFinalIndex(target, itemKey)
                val hidden = SettingsStore.hiddenToolbarOrder(this, toolbarOrder).toMutableList()
                hidden.remove(itemKey)
                hidden.add(finalIndex.coerceIn(0, hidden.size), itemKey)
                SettingsStore.saveHiddenToolbarOrder(this, hidden)
                if (itemKey in toolbarOrder) {
                    val newOrder = toolbarOrder.toMutableList()
                    newOrder.remove(itemKey)
                    toolbarOrder = newOrder
                    SettingsStore.saveToolbarOrder(this, newOrder)
                }
                // v2.7.6 — ড্রপের পর প্যানেল খোলাই থাকবে (১ নম্বর দেখো)।
                refreshKeyboard()
                return true
            }
            else -> return false
        }
    }

    /** v2.7.37 (7) — ড্রপের আসল ইনসারশন ইনডেক্স: rawIndex
     *  হলো পয়েন্টার-জায়গার সীমানা (টানা আইটেমসহ তালিকায়
     *  গণনা); টানা আইটেমটা একই ভাগে থাকলে আর সীমানার আগে
     *  থাকলে remove()-এর পর তালিকা এক ঘর ছোট হয় — তাই
     *  final = raw - 1। ইন্ডিকেটর raw সীমানায় দেখায়,
     *  আইটেম final জায়গায় বসে — দুটো একই সীমানা।
     *  (আগে forward-ড্র্যাগে আইটেম দেখানো জায়গার এক ঘর
     *  পরে বসত।) v2.7.41 (2) — প্যানেলে এখন একটাই ভাগ
     *  ("hidden"), তাই section প্যারামিটার আর নেই। */
    private fun panelDropFinalIndex(rawIndex: Int, itemKey: String): Int {
        val list = SettingsStore.hiddenToolbarOrder(this, toolbarOrder)
        val cur = list.indexOf(itemKey)
        return if (cur >= 0 && cur < rawIndex) rawIndex - 1 else rawIndex
    }

    /** v2.7.37 (7) — ইনসারশন গাইডের জায়গা: (x, y, height)
     *  — প্যানেল-কোঅর্ডিনেটে (FrameLayout-এ প্যানেল 0,0-তে
     *  থাকে বলে একই)। rawIndex-এর সীমানায় খাড়া দাগ:
     *  শুরুতে, দুই কার্ডের মাঝে, বা একদম শেষে। খালি ভাগে
     *  (size 0) বা মাপ না হলে null — দাগ দেখানো যায় না। */
    private fun panelIndicatorPosition(panelView: View, rawIndex: Int): Triple<Int, Int, Int>? {
        val panel = panelView as? ViewGroup ?: return null
        var grid: ViewGroup? = null
        for (i in 0 until panel.childCount) {
            val child = panel.getChildAt(i)
            if ((child.tag as? String) == "hidden") { grid = child as? ViewGroup; break }
        }
        val g = grid ?: return null
        val size = SettingsStore.hiddenToolbarOrder(this, toolbarOrder).size
        if (size == 0 || g.childCount == 0) return null
        val cols = PANEL_GRID_COLUMNS
        var row = rawIndex / cols
        var col = rawIndex % cols
        if (rawIndex >= size && col == 0) { row -= 1; col = cols }
        if (row < 0) { row = 0; col = 0 }
        if (row >= g.childCount) { row = g.childCount - 1; col = cols }
        val rowView = g.getChildAt(row) ?: return null
        if (rowView.width <= 0) return null
        val x = g.left + col * (rowView.width / cols)
        val y = g.top + rowView.top
        return Triple(x, y, rowView.height)
    }

    /** v2.7.37 (7) — ইনসারশন গাইড দেখাও (৩dp চওড়া,
     *  textColor() — কালো/সাদা দুই ব্যাকগ্রাউন্ডেই চোখে
     *  পড়ে); লুকানো = GONE + টার্গেট রিসেট। */
    private fun showPanelDragIndicator(panelView: View, rawIndex: Int) {
        val pos = panelIndicatorPosition(panelView, rawIndex) ?: return
        val (x, y, h) = pos
        val v = panelDragIndicatorView ?: return
        v.layoutParams = FrameLayout.LayoutParams(dp(3), h).apply {
            leftMargin = x - dp(1)
            topMargin = y
        }
        v.visibility = View.VISIBLE
    }
    private fun hidePanelDragIndicator() {
        panelDragIndicatorView?.visibility = View.GONE
        panelDragLastTarget = null
    }

    /** v2.10.9 (6) — ড্রপের x থেকে বারের কোন জায়গায় (raw
     *  insert index) বসবে: DROP-এর হিসাব আর ড্র্যাগের দাগের
     *  হিসাব একই ফাংশন — দাগ যেখানে, ড্রপ সেখানেই।
     *  v2.7.7 — টুলবারের children এখন [মেনু][আইটেম…]
     *  [মাঝের কন্টেইনার][মাইক], তাই পুরনো index-গণনা
     *  (1 until childCount-1) আর চলে না — শুধু আসল
     *  আইটেম ভিউগুলোর x দেখে বসাও (xOffset = ড্র্যাগ
     *  লিসনার যে ভিউতে লাগানো তার x; মাঝের কন্টেইনার
     *  থেকে এলে তার x যোগ হয়)।
     *  v2.10.3 — Emoji ফিক্সড প্রথম: কোনো আইটেম তার আগে
     *  (index 0-তে) বসবে না। */
    private fun toolbarDropTarget(dropX: Float): Int {
        var insertAt = toolbarOrder.size
        // v2.10.10 — টুল ভিউগুলো এখন ওভারলে সারির সন্তান,
        // তাই child.x সারির ভেতরের; টুলবার-কোঅর্ডিনেটে
        // আনতে সারির x যোগ করো (dropX টুলবার-কোঅর্ডিনেটে)।
        val toolsRowX = toolbarToolsRowView?.x ?: 0f
        for ((idx, child) in toolbarButtonViews.values.withIndex()) {
            if (dropX < toolsRowX + child.x + child.width / 2f) {
                insertAt = idx
                break
            }
        }
        if ("emoji" in toolbarOrder && insertAt == 0) insertAt = 1
        return insertAt
    }

    /** v2.10.9 (6) — টুলবারের ইনসারশন গাইডের x (টুলবার-
     *  কোঅর্ডিনেটে, px): insertAt সীমানার বাম কিনারা — প্রথম
     *  টুলের বামে, দুই টুলের মাঝে, বা শেষ টুলের ডানে। টুল না
     *  থাকলে null — দাগ দেখানো যায় না। */
    private fun toolbarIndicatorX(insertAt: Int): Int? {
        val children = toolbarButtonViews.values.toList()
        if (children.isEmpty()) return null
        // v2.10.10 — toolbarDropTarget-এর মতোই: টুলের x
        // সারির ভেতরের, ফ্রেম/টুলবার-কোঅর্ডিনেটে সারির x যোগ করো।
        val toolsRowX = toolbarToolsRowView?.x ?: 0f
        return when {
            insertAt <= 0 -> (toolsRowX + children.first().x).toInt()
            insertAt >= children.size -> {
                val last = children.last()
                (toolsRowX + last.x + last.width).toInt()
            }
            else -> (toolsRowX + children[insertAt].x).toInt()
        }
    }

    /** v2.10.9 (6) — টুলবারের ইনসারশন গাইড দেখাও (প্যানেলের
     *  showPanelDragIndicator-এর মতোই: ৩dp চওড়া, textColor —
     *  কালো/সাদা দুই ব্যাকগ্রাউন্ডেই চোখে পড়ে); লুকানো = GONE
     *  + টার্গেট রিসেট। দাগ টুলবারের পুরো ৩২dp উচ্চতা জুড়ে। */
    private fun showToolbarDragIndicator(insertAt: Int) {
        val x = toolbarIndicatorX(insertAt) ?: return
        val toolbar = toolbarView ?: return
        val v = toolbarDragIndicatorView ?: return
        val h = toolbar.height.takeIf { it > 0 } ?: dp(stripHeightDp())
        v.layoutParams = FrameLayout.LayoutParams(dp(3), h).apply {
            leftMargin = x - dp(1)
            topMargin = 0
        }
        v.visibility = View.VISIBLE
    }
    private fun hideToolbarDragIndicator() {
        toolbarDragIndicatorView?.visibility = View.GONE
        toolbarDragLastTarget = null
    }

    /** v2.7.12 (৪) — প্যানেলের ড্রপ-জায়গা থেকে কোন অবস্থানে
     *  (index) বসবে বের করো। v2.7.41 (2) — প্যানেলে এখন একটাই
     *  ভাগ ("hidden"), তাই section আর ফেরে না — শুধু index।
     *  grid-এর সারি/কলাম থেকে হিসাব (৫ কলামের গ্রিড,
     *  v2.7.37 (7) — v2.7.36-এর ৫ কলামে panelDropTarget
     *  ৪ কলামেই আটকে ছিল — এটাই ঠিক করা হলো) —
     *  হেডার/খালি জায়গায় পড়লে ভাগের শেষে বসে। */
    private fun panelDropTarget(panelView: View, x: Float, y: Float): Int? {
        val panel = panelView as? ViewGroup ?: return null
        var targetGrid: ViewGroup? = null
        for (i in 0 until panel.childCount) {
            val child = panel.getChildAt(i)
            if ((child.tag as? String) != "hidden") continue
            if (y >= child.top && y <= child.bottom) {
                targetGrid = child as ViewGroup
                break
            }
            if (y > child.bottom) {
                targetGrid = child as ViewGroup
            }
        }
        val grid = targetGrid ?: return null
        val size = SettingsStore.hiddenToolbarOrder(this, toolbarOrder).size
        val gy = y - grid.top
        val gx = x - grid.left
        var rowIndex = -1
        for (r in 0 until grid.childCount) {
            val row = grid.getChildAt(r)
            if (gy >= row.top && gy <= row.bottom) {
                rowIndex = r
                break
            }
        }
        if (rowIndex < 0) {
            // grid-এর নিচে পড়লে ভাগের শেষে।
            return size
        }
        val row = grid.getChildAt(rowIndex)
        val col = if (row.width > 0) ((gx / row.width.toFloat()) * PANEL_GRID_COLUMNS).toInt().coerceIn(0, PANEL_GRID_COLUMNS - 1) else 0
        return (rowIndex * PANEL_GRID_COLUMNS + col).coerceIn(0, size)
    }

    // ---------- v2.5.17 — নিচের ন্যাভিগেশন বার কীবোর্ডের রঙে ----------

    /** IME উইন্ডোর ন্যাভিগেশন বার (⌄ চিহ্নের জায়গা) কীবোর্ডের
     *  ব্যাকগ্রাউন্ডের রঙে মেলানো — Gboard-এর মতো। নাহলে সেটা
     *  কালো থেকে যায়, ডার্ক ধূসর কীবোর্ডের নিচে আলাদা দেখায়।
     *  থিম বদলালে buildView() আবার চললে এটাও আবার সেট হয়।
     *  (InputMethodService.getWindow() একটি Dialog দেয়, তাই
     *  আসল Window পেতে window.window পথে যেতে হয়।) */
    private fun applyWindowColors() {
        val w = window?.window ?: return
        w.navigationBarColor = bgColor()
        // লাইট থিমে ন্যাভ বারের আইকন/⌄ যাতে দেখা যায়।
        WindowInsetsControllerCompat(w, w.decorView).isAppearanceLightNavigationBars = !darkTheme
    }

    /** v2.7.42 (1b) — বাংলা সারির উচ্চতা (addLetterRows-এর
     *  হিসাব, এক জায়গায়): ৫ অক্ষরের সারি + নিচের সারি =
     *  ইংরেজির মোট উচ্চতা (পিক্সেলে হুবহু)। ফেরে (১ম সারির
     *  কি-উচ্চতা, নিচের সারির কি-উচ্চতা) — ভাগশেষ নিচের সারিতে। */
    /** v2.7.42 (3) — সারি-এলাকার নির্দিষ্ট উচ্চতা (সব লেআউটের
     *  মান): স্ট্রিপ (৩২dp) বাদে কীবোর্ডের বাকি অংশ — অক্ষরের
     *  মোট সারি-উচ্চতা। নম্বর-সারি ON হলে ৫ সারি, OFF হলে ৪ সারি —
     *  সেটিং বদলালে সব লেআউট একসাথে বদলায়। */
    private fun rowsAreaHeightPx(): Int {
        val rows = if (showNumberRow) 5 else 4
        return rows * (dp(keyHeightDp) + 2 * dp(keyVerticalMarginDp))
    }

    private fun banglaRowHeights(): Pair<Int, Int> {
        val marginPx = dp(keyVerticalMarginDp)
        val englishRowPx = dp(keyHeightDp) + 2 * marginPx
        val englishRows = if (showNumberRow) 5 else 4
        val englishTotalPx = englishRows * englishRowPx
        val banglaKeyPx = englishTotalPx - dp(keyHeightDp) - 12 * marginPx
        return (banglaKeyPx / 5) to (dp(keyHeightDp) + banglaKeyPx % 5)
    }

    private fun addLetterRows(root: LinearLayout) {
        val isBangla = mode == Mode.BANGLA
        if (isBangla) {
            // v2.3 — Gboard direct Bengali layout: the alphabet in
            // order, exactly like Murad's Gboard screenshot. (v2.5.15 —
            // Bijoy layout deleted; this is the only Bangla layout.)
            // v2.5.17 — Gboard-এর মতো বাংলা মূল লেয়ারে নম্বরের
            // সারি নেই: ৫ সারি অক্ষর (row1-4 + row5)। নম্বর
            // পাওয়া যাবে ?১২৩ সিম্বল লেয়ারে আর কি-র উপরের
            // ছোট বিকল্প চিহ্ন long-press করে। showNumberRow
            // এখন শুধু ইংরেজি লেআউটে প্রযোজ্য।
            // v2.7.2 — বাংলা/ইংরেজি মোট উচ্চতা হুবহু সমান
            // (পিক্সেলে হিসাব): আগে banglaScale (৪/৫ বা ৩/৫)
            // শুধু কি-র উচ্চতা স্কেল করত; প্রতি সারির ৩dp+৩dp
            // মার্জিন স্কেল হতো না — বাংলায় ৬ সারি, ইংরেজিতে
            // ৫ সারি বলে এক সারির মার্জিন (+৬dp) বেশি জমত, আর
            // (K×০.৮).toInt()-এর truncation-ও প্রতি সারিতে
            // ~১dp হারাত — তাই বাংলা ২–৬dp লম্বা হতো (নম্বর
            // সারি অফ থাকলে ৬–১২dp)। এখন ইংরেজির মোট উচ্চতা
            // থেকে হিসাব: নিচের সারি পূর্ণ keyHeightDp রাখা হয়,
            // বাকিটা ৫ অক্ষরের সারিতে ভাগ হয়; ভাগশেষ (০–৪px)
            // নিচের সারিতে যোগ হয়, তাই মোট উচ্চতা পিক্সেলে
            // হুবহু মেলে। লেখার সাইজে হাত দেওয়া হয় না।
            val (banglaRowPx, banglaBottomPx) = banglaRowHeights()
            if (shift) {
                // Shift layer: vowel signs, hasanta/conjuncts, numerals.
                addRow(root, GboardBanglaLayout.shiftRow1.map { UiKey.Char(it) }, banglaVowelTextSizeSp(), rowHeightPx = banglaRowPx, hideAlts = true)
                addRow(root, GboardBanglaLayout.shiftRow2.map { UiKey.Char(it) }, 22f, rowHeightPx = banglaRowPx, hideAlts = true)
                addRow(root, GboardBanglaLayout.shiftRow3.map { UiKey.Char(it) }, 22f, rowHeightPx = banglaRowPx, hideAlts = true)
                addRow(root, GboardBanglaLayout.shiftRow4.map { UiKey.Char(it) }, 22f, rowHeightPx = banglaRowPx, hideAlts = true)
                addRow(
                    root,
                    listOf(UiKey.Special(SpecialKey.SHIFT, "⇪", 1.5f)) +
                        GboardBanglaLayout.shiftRow5.map { UiKey.Char(it) } +
                        listOf(UiKey.Special(SpecialKey.DELETE, "⌫", 1.8f)),
                    22f, rowHeightPx = banglaRowPx, hideAlts = true
                )
            } else {
                // v2.7.18 (৫) — কার-রো: ব্যঞ্জন টাইপের পর
                // উপরের সারি সেই ব্যঞ্জনের কার-রূপ হয়
                // ([ব্যঞ্জন, কা, কি, কী, কু, কূ, কে, কৈ, কো, কৌ])।
                val row1Keys = if (karRowConsonant != null) {
                    karRowDefs(karRowConsonant!!)
                } else {
                    GboardBanglaLayout.row1.map { UiKey.Char(it) }
                }
                addRow(root, row1Keys, banglaVowelTextSizeSp(), rowHeightPx = banglaRowPx, hideAlts = true)
                addRow(root, GboardBanglaLayout.row2.map { UiKey.Char(it) }, 22f, rowHeightPx = banglaRowPx, hideAlts = true)
                addRow(root, GboardBanglaLayout.row3.map { UiKey.Char(it) }, 22f, rowHeightPx = banglaRowPx, hideAlts = true)
                addRow(root, GboardBanglaLayout.row4.map { UiKey.Char(it) }, 22f, rowHeightPx = banglaRowPx, hideAlts = true)
                addRow(
                    root,
                    listOf(UiKey.Special(SpecialKey.SHIFT, "⇧", 1.5f)) +
                        GboardBanglaLayout.row5.map { UiKey.Char(it) } +
                        listOf(UiKey.Special(SpecialKey.DELETE, "⌫", 1.8f)),
                    22f, rowHeightPx = banglaRowPx, hideAlts = true
                )
            }
            addBottomRow(root, isBangla = true, bottomRowHeightPx = banglaBottomPx)
            return
        }
        // English — unchanged row structure.
        val numbers = EnglishLayout.numberRow
        val r1 = EnglishLayout.row1
        val r2 = EnglishLayout.row2
        val r3 = EnglishLayout.row3

        // v2.7.0 — নম্বর সারির সংখ্যা (১–০) অক্ষরের কি-র চেয়ে
        // অনেক ছোটো দেখাত: এই সারিটা হার্ডকোড 18f পাঠাত, আর
        // অক্ষরের সারিগুলো ডিফল্ট 22f → keyFontSizeSp (Medium-এ
        // 26sp) পায়। এখন নম্বর সারিও ডিফল্ট সাইজেই বসে — একই
        // ফন্ট (keyFontSizeSp) আর একই উচ্চতা (keyHeightDp,
        // heightScale 1f) — দেখতে অক্ষরের সারির মতোই লাগে।
        // বাংলা লেআউটে নম্বর সারি নেই (হাত দেওয়া হয়নি); নম্বর
        // প্যাডের (?১২৩) ফন্ট নিয়ম (v2.6.2) আলাদা — ওটাও অক্ষত।
        // v2.10.30 — ইংরেজি সব সারি exactAlign (বাক্সের প্রান্ত
        // একই গ্রিডে; নিচের সারির সাথে হুবহু মিলবে)।
        if (showNumberRow) addRow(root, numbers.map { UiKey.Char(it) }, exactAlign = true)
        addRow(root, r1.map { UiKey.Char(it) }, exactAlign = true)
        // v2.7.43 (2) — A সারি আধা কি ভেতরে (Gboard-ধাঁচে)।
        addRow(root, r2.map { UiKey.Char(it) }, leftSpacerWeight = 0.5f, rightSpacerWeight = 0.5f, exactAlign = true)
        // v2.10.28 — Z সারির অ্যালাইনমেন্ট (মুরাদ ১১ ডিসেম্বর
        // ২০২৬): Backspace 1.8f → 1.5f (Shift-এর সমান),
        // সারির মোট ওজন ঠিক 10.0। ফলে Z হুবহু S-এর নিচে,
        // M হুবহু K-এর নিচে, A-র ডান প্রান্ত = Shift-এর ডান
        // প্রান্ত, L-এর বাম প্রান্ত = Backspace-এর বাম প্রান্ত।
        // শুধু ইংরেজি — বাংলার ওজন অপরিবর্তিত।
        addRow(
            root,
            listOf(UiKey.Special(SpecialKey.SHIFT, if (shift) "⇪" else "⇧", 1.5f)) +
                r3.map { UiKey.Char(it) } +
                listOf(UiKey.Special(SpecialKey.DELETE, "⌫", 1.5f)),
            exactAlign = true
        )
        addBottomRow(root, isBangla)
    }

    /**
     * Bottom row, Gboard-style: ?123, globe (language switch),
     * Space pill (language name), '.', blue Enter pill. The mic is NOT
     * here any more — in v2.3 it sits at the top-right of the toolbar.
     * v2.10.3 — Emoji-ও আর এখানে নেই: টুলবারে গেছে (মেনু বাটনের
     * পরের প্রথম ফিক্সড বাটন); বাংলায় ↺ (কার-বাতিল) বামে।
     */
    private fun addBottomRow(root: LinearLayout, isBangla: Boolean, bottomRowHeightPx: Int? = null) {
        // v2.5.19 — স্পেস বার বড়: ?১২৩/গ্লোব/ইমোজি চাপানো,
        // ডট/Enter-ও কাছাকাছি — স্পেস ৩f থেকে ৪f।
        // v2.7.18 (৫) — বাংলা letter লেআউটের বটম রো-তে
        // কার-বাতিল বাটন ("✕", ১.০f): স্পেস ৪f → ৩f, মোট
        // ৯.৪f অপরিবর্তিত। ইংরেজি বটম রো অপরিবর্তিত।
        // v2.10.3 — ইমোজি বটম রো থেকে উঠে টুলবারে গেল
        // (মেনু বাটনের পরের প্রথম ফিক্সড বাটন); বাঁচা ১.০f
        // স্পেসবারে গেল — বাংলা ৩f → ৪f, ইংরেজি ৪f → ৫f;
        // মোট ৯.৪f অপরিবর্তিত। বাংলায় ↺ (কার-বাতিল) বামে
        // এলো (মুরাদের সমাধান): বাম ৩.২f, ডান ২.২f — স্পেসবার
        // মাঝখান থেকে একটু ডানে থাকে (তাঁর মেনে নেওয়া)।
        val bottomKeys = if (isBangla) {
            listOf(
                UiKey.Special(SpecialKey.SYMBOLS, "?১২৩", 1.2f, textSizeSp = keyFontSizeSp - 6f),
                UiKey.Special(SpecialKey.LANG, "", 1.0f),
                // v2.7.36 (2) — ↺ অক্ষরের কি-র সমান সাইজ
                // (keyFontSizeSp, 26sp) + বোল্ড — আগে 17f পেত,
                // চিকন আর ছোট দেখাত (⌫-এর v2.7.3 ফিক্সের মতো)।
                UiKey.Special(SpecialKey.KAR_CANCEL, "↺", 1.0f, textSizeSp = keyFontSizeSp),
                UiKey.Special(SpecialKey.SPACE, spaceLabelFull(), 4f, textSizeSp = 18f),
                UiKey.Special(SpecialKey.DOT, "।", 0.9f, textSizeSp = keyFontSizeSp),
                UiKey.Special(SpecialKey.ENTER, "⏎", 1.3f)
            )
        } else {
            // v2.10.29 — ইংরেজি নিচের সারির অ্যালাইনমেন্ট
            // (মুরাদ): মোট ওজন ৯.৪ → ১০.০। গ্লোব ঠিক
            // Z-এর নিচে সমান মাপে (1.5–2.5), ডট ঠিক
            // M-এর নিচে সমান মাপে (7.5–8.5), স্পেসবারের
            // বাম প্রান্ত X-এর বাম প্রান্তে (2.5), ডান
            // প্রান্ত N-এর ডান প্রান্তে (7.5), ?123
            // Shift-এর মাপে (1.5), এন্টার Backspace-এর
            // মাপে (1.5)। বাংলা সারি অপরিবর্তিত।
            listOf(
                UiKey.Special(SpecialKey.SYMBOLS, "?123", 1.5f, textSizeSp = keyFontSizeSp - 6f),
                UiKey.Special(SpecialKey.LANG, "", 1.0f),
                UiKey.Special(SpecialKey.SPACE, spaceLabelFull(), 5f, textSizeSp = 18f),
                UiKey.Special(SpecialKey.DOT, ".", 1.0f, textSizeSp = keyFontSizeSp),
                UiKey.Special(SpecialKey.ENTER, "⏎", 1.5f)
            )
        }
        // v2.10.30 — ইংরেজি নিচের সারি exactAlign; বাংলা সারি
        // আগের মতোই (মুরাদ: বাংলা লেআউটে হাত নয়)।
        addRow(root, bottomKeys, tight = false, rowHeightPx = bottomRowHeightPx, exactAlign = !isBangla)
    }

    /** v2.5.17 — নম্বর মোড Gboard-এর মতো: পেজ ০ = নম্বর প্যাড
     *  (মাঝে ৩×৩ বড় নম্বর, বামে + − *, ডানে % ⏎ ⌫, নিচে
     *  / ABC , !?# ০ = . Enter), পেজ ১ = বাকি চিহ্ন।
     *  ভাষা অনুযায়ী নম্বর: বাংলায় ১২৩, ইংরেজিতে 123। */
    private fun addSymbolRows(root: LinearLayout) {
        val isBangla = lastLangMode == Mode.BANGLA
        if (symbolsPage == 1) {
            // চিহ্নের পেজ: বাকি চিহ্নগুলো, আগের সারিগুলোই।
            // v2.7.42 (3) — চিহ্নের পেজের ৪ সারি + নিচের সারি =
            // সারি-এলাকার নির্দিষ্ট উচ্চতা (বাংলা-ধাঁচে স্কেল):
            // নম্বর-সারি ON হলে আগের মতোই (প্রতি সারি
            // keyHeightDp), OFF হলে ৪ সারি ছোট হয় — ভাগশেষ
            // নিচের সারিতে।
            val symbolKeyPx = rowsAreaHeightPx() - dp(keyHeightDp) - 10 * dp(keyVerticalMarginDp)
            val symbolRowPx = symbolKeyPx / 4
            val symbolBottomPx = dp(keyHeightDp) + symbolKeyPx % 4
            addRow(root, SymbolsLayout.row1.map { UiKey.Char(it) }, rowHeightPx = symbolRowPx)
            addRow(root, SymbolsLayout.row2.map { UiKey.Char(it) }, rowHeightPx = symbolRowPx)
            addRow(root, SymbolsLayout.row3.map { UiKey.Char(it) }, rowHeightPx = symbolRowPx)
            // v2.7.15 (১) — row ৪-এর শেষ সেলে ⌫ (Layouts.kt-র
            // row4-এ এখন ৯টা চিহ্ন; € তোলা) — UiKey.Special
            // DELETE বলে addRow-ই একে অক্ষরের ব্যাকস্পেসের
            // মতো বানায় (keyFontSizeSp সাইজ, হোল্ডে একটানা
            // ডিলিট, সিলেকশন একবারে মোছে); সেল অন্য চিহ্নের
            // সমান ১/১০ চওড়া।
            addRow(root, SymbolsLayout.row4.map { UiKey.Char(it) } +
                UiKey.Special(SpecialKey.DELETE, "⌫", 1.0f), rowHeightPx = symbolRowPx)
            addRow(
                root,
                listOf(
                    // v2.7.16 (১/৩) — ABC ২২sp (keyFontSizeSp -
                    // ৪f: ২০ ছোট, ২৪ বড় — মাঝামাঝি, ১২৩-এর
                    // হুবহু সমান দেখায়); স্পেস ৫f → ৪f, তার
                    // আর Enter-এর মাঝে ডট ('.') ১.০f — ট্যাপে
                    // '.' বসে, লং-প্রেসে ডট পপআপ (addRow-এর
                    // DOT হ্যান্ডলিং থেকেই আসে); মোট ৮.৫f-ই থাকে।
                    // v2.7.20 (2) — Bangla mode: "বাং", English: "ABC" (label only).
                    UiKey.Special(SpecialKey.ABC, if (isBangla) "বাং" else "ABC", 1.2f, textSizeSp = keyFontSizeSp - 4f),
                    UiKey.Special(SpecialKey.SYMBOLS_PAGE, if (isBangla) "১২৩" else "123", 1.0f, textSizeSp = keyFontSizeSp - 2f),
                    UiKey.Special(SpecialKey.SPACE, spaceLabelFull(), 4f, textSizeSp = 18f),
                    UiKey.Special(SpecialKey.DOT, ".", 1.0f, textSizeSp = keyFontSizeSp - 2f),
                    UiKey.Special(SpecialKey.ENTER, "⏎", 1.3f)
                ),
                tight = true, rowHeightPx = symbolBottomPx
            )
            return
        }
        // নম্বর প্যাড।
        // v2.5.19 — প্যাড টল: ৪ সারি x padH = ৫ সারি x keyHeightDp,
        // যাতে মোট উচ্চতা অক্ষরের কীবোর্ডের সমান হয়।
        // v2.7.42 (3) — প্যাডের উচ্চতা সারি-এলাকার নির্দিষ্ট উচ্চতা
        // থেকে: ৪ সারি × (padH + ৬dp মার্জিন) = rowsArea — ভাগশেষ
        // নিচের সারিতে (আগে padH = keyHeightDp×৫/৪ ছিল — নম্বর-
        // সারি ON-এ ৬dp কম, OFF-এ ৪৪dp বেশি হতো)।
        val rowsAreaDp = (if (showNumberRow) 5 else 4) * (keyHeightDp + 2 * keyVerticalMarginDp)
        val padH = (rowsAreaDp - 4 * 2 * keyVerticalMarginDp) / 4
        val padBottomH = padH + (rowsAreaDp - 4 * 2 * keyVerticalMarginDp) % 4
        // v2.6.2 — প্যাডের ফন্ট দুই সাইজে: এক অক্ষরের কি
        // (নম্বর, +, %, /, ×, –, =, ., ,) একটু বড়
        // (keyFontSizeSp + 2f); একাধিক অক্ষরের কি ("ABC",
        // "?123") একটু ছোটো (keyFontSizeSp - 2f) — বড়
        // সাইজে "?123" কি-তে আঁটে না (ক্লিপ হয়ে "?" দেখাত),
        // ছোটো করলে পুরো দেখায়। উচ্চতা padH আগের মতোই
        // (keyHeightDp × 5/4) — অক্ষরের কীবোর্ডের মোট
        // উচ্চতার সমান থাকে, তাই কমানো হয়নি।
        val padSingleSp = keyFontSizeSp + 2f
        val padMultiSp = keyFontSizeSp - 2f
        val d = if (isBangla) {
            listOf("১", "২", "৩", "৪", "৫", "৬", "৭", "৮", "৯", "০")
        } else {
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        }
        // v2.6.1 — কি-গুলো রেফারেন্স (Gboard-ধাঁচের) স্যাম্পল
        // অনুযায়ী মুভ করা (থিম আমাদেরটাই): উপরের ব্লক: বাম কলাম
        // (+ % /), মাঝে ৩×৩ নম্বর, ডান কলাম (× – ⌫)।
        val pad = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        for (op in listOf("+", "%", "/")) {
            leftCol.addView(makePadKey(op, padSingleSp, rowHeightDp = padH, onClick = { onCharKey(KeyDef(op, op)) }))
        }
        pad.addView(
            leftCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f)
        )
        val midCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        for (r in 0 until 3) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (c in 0 until 3) {
                val ch = d[r * 3 + c]
                row.addView(
                    // v2.10.27 — প্যাডের নম্বর কি-তেও শেডিং
                    // (সব বাটনেই শেডিং — মুরাদ)।
                    makeKeyView(ch, null, 1f, padSingleSp, { onCharKey(KeyDef(ch, ch)) },
                        bg = letterKeyBg(), rowHeightDp = padH)
                )
            }
            midCol.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        pad.addView(
            midCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 3.6f)
        )
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        rightCol.addView(makePadKey("×", padSingleSp, rowHeightDp = padH, onClick = { onCharKey(KeyDef("×", "×")) }))
        rightCol.addView(
            makePadKey("–", padSingleSp, rowHeightDp = padH,
                onClick = { onCharKey(KeyDef("-", "-")) })
        )
        rightCol.addView(
            // v2.7.50 (6) — প্যাডের ⌫-ও নতুন আউটলাইন ভেক্টর
            // (আগে "⌫" লেখা ছিল — ফন্টে X-সহ আসত)।
            makePadKey("⌫", padSingleSp, holdRepeat = { onSpecialKey(SpecialKey.DELETE) }, rowHeightDp = padH,
                iconRes = R.drawable.ic_backspace, iconSizeDp = 32, swipeWordDelete = true,
                onClick = { onSpecialKey(SpecialKey.DELETE) })
        )
        pad.addView(
            rightCol,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
        )
        root.addView(pad)
        // v2.6.2 — নিচের সারি: একটাই পূর্ণ-চওড়া সারি (ABC , ?123 ০ = .
        // ENTER) — আগের "/" কি-টা বাদ, "!?" এখন "?123" (অ্যাকশন একই —
        // SYMBOLS_PAGE টগল)। ওজন মোট 5.7f (প্যাডের মোট প্রস্থের সমান)।
        // "0"-র অ্যালাইনমেন্ট (v2.6.1-এর ভুল শুধরে): উপরের ব্লকে বাম
        // কলাম 0.8f + মাঝের ৩×৩ 3.6f (এক কলাম 1.2f) + ডান কলাম
        // 1.3f — মাঝের নম্বর কলামের (২–৫–৮) স্প্যান [2.0, 3.2],
        // কেন্দ্র 2.6f (৪৫.৬%, ৫০% নয়)। তাই নিচের সারিতে "0"-র
        // বামে (ABC + "," + "?123") = 0.8 + 1.2 = 2.0f, "0" =
        // 1.2f, ডানে ("=" + "." + ENTER) = 1.2 + 1.3 = 2.5f —
        // "0"-র স্প্যান [2.0, 3.2] মাঝের কলামের স্প্যানের হুবহু সমান।
        // ফন্ট: লেবেল ১ অক্ষরের হলে padSingleSp, একাধিক অক্ষরের
        // হলে padMultiSp। থিম আমাদেরটাই: ট্রান্সপারেন্ট Enter, padH উচ্চতা।
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val bottomKeys: List<Triple<String, Float, () -> Unit>> = listOf(
            // v2.7.13 (৫) — ABC/?123 সরু (০.৮৫f → ০.৭f);
            // ছাড়া জায়গা ","-কে (০.৩f → ০.৬f) — বাম গ্রুপ
            // মোট ২.০f-ই থাকে, তাই "0" ২-৫-৮-এর নিচে মাঝখানেই
            // থাকে (v2.6.2-এর ফিক্স অক্ষত)।
            // v2.7.20 (2) — Bangla mode: "বাং", English: "ABC" (label only).
            Triple(if (isBangla) "বাং" else "ABC", 0.7f, { onSpecialKey(SpecialKey.ABC) }),
            Triple(",", 0.6f, { onCharKey(KeyDef(",", ",")) }),
            // v2.7.14 (৫) — প্যাডের "?123" (০.৭f সেলে ক্লিপ হয়ে
            // "?" দেখাত) বদলে ".:?" — দেখলেই বোঝা যাবে চিহ্নের
            // লেআউট খোলে; শুধু প্যাডেই, হোমের ?123 অপরিবর্তিত।
            Triple(".:?", 0.7f, { onSpecialKey(SpecialKey.SYMBOLS_PAGE) }),
            Triple(d[9], 1.2f, { onCharKey(KeyDef(d[9], d[9])) }),
            Triple("=", 0.7f, { onCharKey(KeyDef("=", "=")) }),
            Triple(".", 0.5f, { onCharKey(KeyDef(".", ".")) })
        )
        for ((label, w, action) in bottomKeys) {
            bottom.addView(
                // v2.7.19 (৪) — প্যাডের ".:?"-এর বর্ডার তোলা
                // হলো (v2.7.11-এর টাইট বর্ডার আর নেই)।
                makeKeyView(label, null, 1f, if (label.length > 1) padMultiSp else padSingleSp, action,
                    // v2.10.27 — প্যাডের নিচের সারিতেও শেডিং।
                    bg = letterKeyBg(),
                    // v2.7.19 (৪) — ".:?"-এর টাইট বর্ডার তোলা হলো।
                    // v2.7.15 (৪) — ".:?"-এর অক্ষরগুলোর মাঝে
                    // একটু ফাঁক (0.1em) — চাপানো দেখাত; সেল
                    // ০.৭f, লেবেল আর বর্ডার আগের মতোই।
                    glyphSpacing = if (label == ".:?") 0.1f else 0f),
                LinearLayout.LayoutParams(0, dp(padBottomH), w).apply {
                    setMargins(dp(2), dp(keyVerticalMarginDp), dp(2), dp(keyVerticalMarginDp))
                }
            )
        }
        // v2.7.5 — প্যাডের Enter-ও ধূসর পিল নয়: ট্রান্সপারেন্ট
        // রেক্ট্যাঙ্গুলার বক্স। v2.7.19 (৪) — বর্ডার তোলা হলো
        // (v2.7.11-এর টাইট বর্ডার আর নেই)।
        bottom.addView(
            makeKeyView("⏎", null, 1f, keyFontSizeSp, { onSpecialKey(SpecialKey.ENTER) },
                null, letterKeyBg(), enterTextColor(), null, R.drawable.ic_enter, padBottomH, 28),
            LinearLayout.LayoutParams(0, dp(padBottomH), 1.3f).apply {
                setMargins(dp(2), dp(keyVerticalMarginDp), dp(2), dp(keyVerticalMarginDp))
            }
        )
        root.addView(bottom)
    }

    /** নম্বর প্যাডের সরু কলামের কি: উল্লম্ব কলামে বসে, তাই
     *  প্রস্থ MATCH_PARENT, উচ্চতা কি-র উচ্চতাই। */
    private fun makePadKey(
        label: String,
        textSizeSp: Float,
        onLongClick: ((View) -> Unit)? = null,
        // v2.10.27 — প্যাডের কলামের কি-তেও শেডিং ডিফল্ট
        // (সব বাটনেই শেডিং — মুরাদ)।
        bg: GradientDrawable? = letterKeyBg(),
        textColorOverride: Int? = null,
        holdRepeat: (() -> Unit)? = null,
        iconRes: Int? = null,
        iconSizeDp: Int = 24,
        rowHeightDp: Int = keyHeightDp,
        // v2.10.36-pad-swipe — প্যাডের ⌫-এও সোয়াইপে ওয়ার্ড
        // সিলেক্ট-ডিলিট (মুরাদ; বাংলা/ইংরেজি দুই প্যাডেই)।
        swipeWordDelete: Boolean = false,
        onClick: () -> Unit
    ): View {
        val v = makeKeyView(
            label, null, 1f, textSizeSp, onClick, onLongClick,
            bg, textColorOverride, holdRepeat, iconRes, rowHeightDp, iconSizeDp,
            swipeWordDelete = swipeWordDelete
        )
        v.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(rowHeightDp)
        ).apply {
            setMargins(dp(2), dp(keyVerticalMarginDp), dp(2), dp(keyVerticalMarginDp))
        }
        return v
    }

    private fun addEmojiRows(root: LinearLayout) {
        // v2.7.62 (3) — একটানা স্মুথ ভার্টিকাল স্ক্রল
        // (মুরাদ, ০৩:০৮–০৩:১০): ৯টা ক্যাটাগরি আর আলাদা
        // পেজ নয় — একটাই ScrollView-এ একটার পর একটা স্ট্যাক
        // করা (প্রতিটার উপরে ছোট হেডার), WhatsApp মেসেজ
        // স্ক্রলের মতো একটানা উপরে/নিচে যায় — ক্যাটাগরি
        // বদলে জাম্প কাট নেই। পুরনো overscroll ট্যাব-বদল
        // (v2.7.52, ২৪dp ড্র্যাগে ট্যাব বদল) তোলা হলো।
        // ৮-কলাম ফিক্সড গ্রিড, অসম্পূর্ণ সারিতে Spacer,
        // স্ক্রল-বনাম-ট্যাপ (commitOnDown=false) আগের মতোই;
        // ইমোজি ৩৫১-ই আছে, একটাও বাদ যায়নি।
        val rowPx = dp(keyHeightDp) + 2 * dp(keyVerticalMarginDp)
        val cats = EmojiList.categories
        // v2.10.17 (4) — সার্চ বার আপাতত তোলা হলো (মুরাদ,
        // ১০ ডিসেম্বর ২০২৬): সার্চ-কোড (নিচে emojiSearchActive
        // ব্লক) থাকলো, পরে ফেরানো যাবে।
        // v2.10.12 (11) — সার্চ চালু: ফলাফলের অনুভূমিক
        // স্ট্রিপ (সর্বোচ্চ ৬০) + অক্ষরের কীবোর্ড (নম্বর সারি
        // ছাড়া — জায়গা বাঁচাতে; কীবোর্ড সার্চে সামান্য লম্বা
        // হয়, Dictionary Add-এর মতোই)। টাইপে কোয়েরি বাড়ে,
        // refreshKeyboard()-এ ফিল্টার বদলায়; ফলাফলে ট্যাপে
        // ইমোজি ফিল্ডে বসে সার্চ বন্ধ হয়।
        if (emojiSearchActive) {
            val results = EmojiNames.search(emojiSearchQuery).take(60)
            if (results.isEmpty()) {
                root.addView(TextView(this).apply {
                    text = "No emojis found"
                    textSize = 16f
                    setTextColor(textColor())
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(44)
                    )
                })
            } else {
                val strip = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                for (emoji in results) {
                    strip.addView(TextView(this).apply {
                        text = emoji
                        textSize = 24f
                        gravity = Gravity.CENTER
                        setPadding(dp(8), dp(4), dp(8), dp(4))
                        setOnClickListener { commitEmojiFromSearch(emoji) }
                    })
                }
                root.addView(HorizontalScrollView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(44)
                    )
                    addView(strip)
                })
            }
            // v2.10.30 — ইমোজি সার্চের ইংরেজি সারিও exactAlign।
            addRow(root, EnglishLayout.row1.map { UiKey.Char(it) }, exactAlign = true)
            addRow(
                root, EnglishLayout.row2.map { UiKey.Char(it) },
                leftSpacerWeight = 0.5f, rightSpacerWeight = 0.5f, exactAlign = true
            )
            // v2.10.28 — ইমোজি সার্চের ইংরেজি সারিতেও একই
            // Z-সারি অ্যালাইনমেন্ট (Backspace 1.5f, মোট 10.0)।
            addRow(
                root,
                listOf(UiKey.Special(SpecialKey.SHIFT, if (shift) "⇪" else "⇧", 1.5f)) +
                    EnglishLayout.row3.map { UiKey.Char(it) } +
                    listOf(UiKey.Special(SpecialKey.DELETE, "⌫", 1.5f)),
                exactAlign = true
            )
            addBottomRow(root, isBangla = false)
            return
        }
        // v2.10.17 (4) — উপরের স্টিকি হেডার তোলা হলো
        // (মুরাদ): সেকশন হেডারই (নিচের 'Smileys') উপরে
        // থাকে; স্ক্রলে ক্যাটাগরি বদলে ওই জায়গায় 'Food' আসে।
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // প্রতিটা ক্যাটাগরি একটা সেকশন: ছোট হেডার + ৮-কলাম
        // গ্রিড। সেকশনের top দিয়ে স্ক্রলে বর্তমান ক্যাটাগরি
        // বোঝা যায় (নিচের লিসেনার + ট্যাব-জাম্প)।
        val sectionViews = mutableListOf<View>()
        for (c in cats) {
            val section = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            section.addView(TextView(this).apply {
                text = c.name
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(textColor())
                setPadding(dp(8), dp(0), dp(8), 0)
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(32)
                )
            })
            for (chunk in c.emojis.chunked(8)) {
                // v2.7.51 (4) — শেষ সারি অসম্পূর্ণ হলে ফাঁকা ঘর
                // (Spacer): ৮ কলাম নির্দিষ্ট — ইমোজি বামদিকের
                // কলামে থাকে, জাস্টিফাইয়ে ছড়ায় না (মুরাদ, ১৫:৫০)।
                // v2.7.51 (5) — স্ক্রলে ইমোজি বসে না: গ্রিডের কি
                // DOWN-এ নয়, পরিষ্কার ট্যাপে (UP-এ) কমিট হয়।
                val padded = chunk.map { UiKey.Char(KeyDef(it, it)) } +
                    List(8 - chunk.size) { UiKey.Spacer(1f) }
                addRow(section, padded, commitOnDown = false)
            }
            grid.addView(section)
            sectionViews.add(section)
        }
        val gridScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                // v2.10.9 (7) — টুলবার/স্ট্রিপ (৩২dp) এখন ইমোজি
                // মোডেও আছে, তাই v2.7.46 (4)-এর +৩২dp ক্ষতিপূরণ
                // তোলা হলো: মোট উচ্চতা অক্ষরের কীবোর্ডের সমান —
                // কীবোর্ড আর নিচে নামে না।
                // v2.7.50 (7) — ট্যাব-সারির (এক সারি) জায়গা কমানো।
                rowsAreaHeightPx() - 2 * rowPx
            )
            addView(grid)
        }
        root.addView(gridScroll)
        // ক্যাটাগরি ট্যাব-সারি: বাছা ট্যাবে ধূসর (active) ব্যাকগ্রাউন্ড।
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, rowPx
            )
        }
        val tabViews = mutableListOf<TextView>()
        // হেডার + ট্যাবের সিলেক্টেড অবস্থা বর্তমান ক্যাটাগরির
        // সাথে মেলাও (স্ক্রল-লিসেনার আর ট্যাব-ট্যাপ দুটোই ডাকে)।
        fun refreshEmojiHeaderAndTabs() {
            val cur = emojiCategory.coerceIn(0, cats.size - 1)
            for ((i, tv) in tabViews.withIndex()) {
                tv.background = if (i == cur) toolbarActiveBg() else toolbarRippleBg()
            }
        }
        for ((i, c) in cats.withIndex()) {
            tabRow.addView(TextView(this).apply {
                text = c.icon
                textSize = 20f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
                )
                background = if (i == emojiCategory) toolbarActiveBg() else toolbarRippleBg()
                setOnClickListener {
                    // ট্যাবে ট্যাপ: ওই ক্যাটাগরিতে জাম্প (স্মুথ
                    // স্ক্রল) — প্যানেল নতুন করে বানানো নয়, তাই
                    // ফ্লিকার নেই; হেডার/ট্যাব সাথে সাথে বদলায়।
                    emojiCategory = i
                    emojiScrollToCategory = i
                    refreshEmojiHeaderAndTabs()
                    gridScroll.post {
                        val top = sectionViews.getOrNull(i)?.top ?: 0
                        gridScroll.smoothScrollTo(0, top)
                    }
                }
            }.also { tabViews.add(it) })
        }
        root.addView(tabRow)
        // স্ক্রলে বর্তমান ক্যাটাগরি: ভিউপোর্টের উপরে যে
        // সেকশনের হেডার, সেটাই বর্তমান — হেডার + ট্যাব
        // আপডেট হয়; রিবিল্ডে ফিরতে emojiScrollToCategory-ও
        // আপডেট হয়। setOnScrollChangeListener API 23+,
        // minSdk 24 — নিরাপদ।
        gridScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            var cur = 0
            for ((i, section) in sectionViews.withIndex()) {
                if (section.top <= scrollY + 1) cur = i else break
            }
            if (cur != emojiCategory) {
                emojiCategory = cur
                emojiScrollToCategory = cur
                refreshEmojiHeaderAndTabs()
            }
        }
        // v2.7.62 (3) — ট্যাব-ট্যাপ/আগের স্ক্রল থেকে ফিরলে
        // সেই ক্যাটাগরির শুরু থেকে খোলা (post-scroll)।
        if (emojiScrollToCategory >= 0) {
            val target = emojiScrollToCategory
            emojiScrollToCategory = -1
            gridScroll.post {
                val top = sectionViews.getOrNull(target)?.top ?: 0
                gridScroll.scrollTo(0, top)
            }
        }
        addRow(
            root,
            listOf(
                UiKey.Special(SpecialKey.ABC, "ABC", 1.5f),
                UiKey.Special(SpecialKey.LANG, if (lastLangMode == Mode.BANGLA) "EN" else "BN", 1.2f),
                UiKey.Special(SpecialKey.SPACE, spaceLabelFull(), 2.5f, textSizeSp = 18f),
                UiKey.Special(SpecialKey.ENTER, "⏎", 1.5f),
                // v2.5.18 — নিচের সারির একদম ডানে DELETE বাটন
                // (অক্ষরের সারির ব্যাকস্পেসের মতোই দেখতে ও কাজ
                // করে — ট্যাপে একটা মোছে, চেপে ধরলে একটানা মোছে,
                // সিলেকশন থাকলে একসাথে মোছে)। SPACE-এর weight
                // কমিয়ে জায়গা করা হয়েছে, সারি ভাঙবে না।
                UiKey.Special(SpecialKey.DELETE, "⌫", 1.5f)
            ),
        )
    }

    /**
     * v2.7.0 — Gboard-style clipboard panel: header ("Clipboard"
     * title + on/off switch + edit button), "1 item deleted / Undo"
     * bar after a delete, "Pinned" section, "Recent" section with
     * one rounded card per item (tap = paste into the field).
     * Edit mode (pencil) shows Pin/Unpin + delete on each card.
     * History is persistent (SettingsStore.clipboardItems), so items
     * survive the keyboard/app being closed and reopened.
     * v2.7.1 — প্যানেল ফুল স্ক্রিন হতো: আইটেমের এরিয়া এখন
     * নির্দিষ্ট উচ্চতার ScrollView-এ (কীবোর্ডের এরিয়া ছাড়ায় না),
     * কার্ডগুলো ২–৩ কলামের গ্রিডে, প্রিভিউ ২ লাইনে "..." দিয়ে ছোটো।
     * v2.7.3 — হুবহু Gboard-এর মতো: নিচের ABC/স্পেস/Enter সারি
     * পুরোপুরি বাদ (তিনটা বাটনের একটাও নেই); হেডারের বাম পাশে
     * ব্যাক অ্যারো (←) — চাপলে মেইন কীবোর্ডে ফেরে।
     */
    /**
     * v2.7.0 — Gboard-style clipboard panel: header ("Clipboard"
     * title + on/off switch + edit button), "1 item deleted / Undo"
     * bar after a delete, "Pinned" section, "Recent" section with
     * one rounded card per item (tap = paste into the field).
     * Edit mode (pencil) shows Pin/Unpin + delete on each card.
     * History is persistent (SettingsStore.clipboardItems), so items
     * survive the keyboard/app being closed and reopened.
     * v2.7.1 — প্যানেল ফুল স্ক্রিন হতো: আইটেমের এরিয়া এখন
     * নির্দিষ্ট উচ্চতার ScrollView-এ (কীবোর্ডের এরিয়া ছাড়ায় না),
     * কার্ডগুলো ২–৩ কলামের গ্রিডে, প্রিভিউ ২ লাইনে "..." দিয়ে ছোটো।
     * v2.7.3 — হুবহু Gboard-এর মতো: নিচের ABC/স্পেস/Enter সারি
     * পুরোপুরি বাদ (তিনটা বাটনের একটাও নেই); হেডারের বাম পাশে
     * ব্যাক অ্যারো — চাপলে মেইন কীবোর্ডে ফেরে।
     * v2.7.7 (১০) — প্যানেলের মোট উচ্চতা নরমাল কীবোর্ডের
     * সমান: স্ট্রিপ সারি (৩২dp) + অক্ষরের সারিগুলোর এলাকা
     * (ইংরেজি মোট উচ্চতা — বাংলা v2.7.2-এ হুবহু সমান)।
     * হেডার/Undo বার উপরে, আইটেমের ScrollView বাকি জায়গা
     * ভরে (weight 1) — মোট উচ্চতা এক পিক্সেলও কমে না।
     * (১১) — হেডারে 'Clear' বাটন: পিন করা আইটেম রেখে শুধু
     * আনপিন করা হিস্ট্রি মোছে, Undo বারে ফেরানো যায়।
     * (১২) — ব্যাক বাটন আর '←' টেক্সট নয়, আউটলাইন +
     * ভরা ব্যাক-অ্যারো ভেক্টর আইকন (ic_back_arrow_filled)।
     */
    /** v2.7.10 (২) — ডিকশনারি প্যানেল (টুলবারে — v2.7.9-এ
     *  সেটিংসে বসানো ভুল ছিল, মুরাদের সংশোধন): ক্লিপবোর্ড
     *  প্যানেলের মতো নির্দিষ্ট উচ্চতায় (স্ট্রিপ ৩২dp + সারি)
     *  কীবোর্ডের ভেতরেই খোলে — তালিকা অবস্থায় কীবোর্ডের
     *  সাইজ বদলায় না। Add অবস্থায় উপরে দুটো ঘর (শর্টকাট +
     *  শব্দ) + Save থাকে, নিচে অক্ষরের সারি — Add-এর এক সারি
     *  জায়গা বলে কীবোর্ড সেই সময়টুকু সামান্য লম্বা হয়,
     *  Save/Cancel-এ আগের সাইজে ফেরে। ডেটা আগের মতোই
     *  SharedPreferences `dictionary_entries` (JSON) —
     *  আগে সেভ করা এন্ট্রি হারায় না। */
    private fun addClipboardRows(root: LinearLayout) {
        // Pick up whatever is on the system clipboard right now
        // (belt & braces — the listener already saves every copy,
        // but this catches a clip set before the service started).
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val current = try {
            cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
        } catch (e: Exception) {
            null
        }
        if (!current.isNullOrBlank() && SettingsStore.isClipboardEnabled(this) &&
            current !in clipboardReAddSuppressed
        ) {
            SettingsStore.addClipboardItem(this, current)
        }

        // v2.7.42 (3) — প্যানেলের মোট উচ্চতা সারি-এলাকার
        // নির্দিষ্ট উচ্চতার সমান (অক্ষরের কীবোর্ডের সমান — স্ট্রিপ
        // ৩২dp এর বাইরে, তাই dp(32) যোগ করা ভুল ছিল);
        // হেডারটা তার ভেতরেই, ScrollView বাকিটা নেয়।
        val rowsPx = (if (showNumberRow) 5 else 4) * (dp(keyHeightDp) + 2 * dp(keyVerticalMarginDp))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                rowsPx
            )
        }
        root.addView(panel)

        // ---- Header (v2.7.32 (4)): ব্যাক বাটন নেই — টাইটেল, তারপরই
        // v2.7.50 (4) — হেডার নতুন সাজ: বামে "Clipboard", মাঝখানে
        // Clear + Edit/Done (দৃশ্যমান বাটন আকারে), ডানে পিল-টগল
        // সুইচ (মুরাদের স্ক্রিনশটের মতো — গোল বাটনের ভেতরে পিল
        // টগল, বল ডানে = অন)। আগের চিকন লাইন+বল সুইচ বাদ।
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // v2.7.53 — gravity CENTER_VERTICAL: লেখা, আইকন
            // বাটন, টগল — সবগুলোর সেন্টার একই লাইনে (টগলের
            // লাইন); TOP-এ সিঁড়ির মতো হতো। সব হেডারের লেখা
            // একই লাইনে (২৬dp) থাকে।
            // v2.7.53-CLIP-HEADER-CENTER
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(8), dp(6))
        }
        // v2.7.32 (4) — ব্যাক বাটন (←) তোলা হলো।
        header.addView(TextView(this).apply {
            text = "Clipboard"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })
        // v2.7.54 (ITEM B) — মাঝখানে ফাঁকা (flexible spacer):
        // "Clipboard" বামে থাকে, ডিলিট/এডিট/টগল ডানদিকে যায়।
        header.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        })
        // v2.7.7 (১১) — প্যানেলেই 'Clear clipboard history':
        // এক চাপে আনপিন করা হিস্ট্রি মুছে যাবে (পিন করা
        // আইটেম থাকবে); Undo বারে ফেরানো যাবে।
        // v2.7.54 (ITEM B) — Clear/Edit/Done আইকন ১৬dp
        // (মুরাদ, ২২:৪৬): টগলের সমান — ডিলিট/এডিট/টগল
        // তিনটাই এক সাইজে, পাশাপাশি; ট্যাপ-এরিয়া ৪০dp,
        // ripple আছে, আউটলাইন নেই। v2.7.54-CLIP-HEADER-ICONS
        // v2.7.54 (ITEM B) — ডানদিকের গ্রুপ: ডিলিট + এডিট/Done +
        // টগল — তিনটাই এক সাইজে (~১৬dp) পাশাপাশি, মাঝে ৮dp ফাঁকা।
        val rightGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        header.addView(rightGroup)
        rightGroup.addView(FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            background = toolbarRippleBg()
            isClickable = true
            addView(ImageView(this@NexaKeyboardService).apply {
                setImageResource(R.drawable.ic_delete_trash)
                setColorFilter(textColor())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "Clear"
                layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
            })
            setOnClickListener { clearClipboardHistoryFromPanel() }
        })
        rightGroup.addView(FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(8) }
            background = toolbarRippleBg()
            isClickable = true
            visibility = if (clipboardEditMode) View.GONE else View.VISIBLE
            addView(ImageView(this@NexaKeyboardService).apply {
                setImageResource(R.drawable.ic_edit_pencil)
                setColorFilter(textColor())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "Edit"
                layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
            })
            setOnClickListener {
                clipboardEditMode = !clipboardEditMode
                refreshKeyboard()
            }
        })
        rightGroup.addView(FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(8) }
            background = toolbarRippleBg()
            isClickable = true
            visibility = if (clipboardEditMode) View.VISIBLE else View.GONE
            addView(ImageView(this@NexaKeyboardService).apply {
                setImageResource(R.drawable.ic_done_check)
                setColorFilter(textColor())
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "Done"
                layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
            })
            setOnClickListener {
                clipboardEditMode = !clipboardEditMode
                refreshKeyboard()
            }
        })
        // v2.7.50 (4) — পিল-টগল সুইচ (ডানে): গোল বাটনের
        // ভেতরে পিল ট্র্যাক + বল — মুরাদের স্ক্রিনশটের মতো।
        // বল ডানে = অন, বামে = অফ। মনোক্রোম (textColor)।
        // v2.7.54 (ITEM B) — টগল এখন rightGroup-এ (ডিলিট/
        // এডিটের পাশে, ৮dp ফাঁকা রেখে) — পিল ৩০×১৬dp,
        // উচ্চতা আইকনের সমান ১৬dp।
        val switchOn = SettingsStore.isClipboardEnabled(this)
        rightGroup.addView(FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) }
            // v2.7.52 (6) — গোল বাটন-ব্যাকগ্রাউন্ড তোলা (মুরাদ,
            // ২১:০০): পিলের আউটলাইন আর বল ঠিক থাকবে, নিচে
            // ট্রান্সপারেন্ট (কিবোর্ডের ব্যাকগ্রাউন্ড) দেখা যাবে।
            // টাচ-এরিয়া ৪০dp-ই থাকে (FrameLayout ৪৮×৪৮)।
            // v2.7.52-TOGGLE-BG-REMOVED
            // পিল ট্র্যাক + বল (৩০×১৬dp পিল, ১২dp বল)।
            addView(FrameLayout(this@NexaKeyboardService).apply {
                layoutParams = FrameLayout.LayoutParams(dp(30), dp(16), Gravity.CENTER)
                addView(View(this@NexaKeyboardService).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(8).toFloat()
                        setColor(Color.TRANSPARENT)
                        setStroke(dp(2), textColor())
                    }
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                })
                addView(View(this@NexaKeyboardService).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(textColor())
                    }
                    layoutParams = FrameLayout.LayoutParams(dp(12), dp(12)).apply {
                        gravity = Gravity.CENTER_VERTICAL or if (switchOn) Gravity.END else Gravity.START
                        if (switchOn) marginEnd = dp(2) else marginStart = dp(2)
                    }
                })
            })
            isClickable = true
            setOnClickListener {
                SettingsStore.setClipboardEnabled(this@NexaKeyboardService, !switchOn)
                clipboardEditMode = false
                refreshKeyboard()
            }
        })

        panel.addView(header)

        if (!SettingsStore.isClipboardEnabled(this)) {
            panel.addView(TextView(this).apply {
                text = "Clipboard is off — turn it on to save what you copy"
                textSize = 15f
                setTextColor(textColor())
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(16), dp(8), dp(16))
            })
            return
        }

        // ---- Undo bars: single delete / history cleared ----
        val deleted = deletedClipboardItem
        if (deleted != null) {
            addClipboardUndoBar(panel, "1 item deleted") {
                SettingsStore.insertClipboardItemAt(
                    this@NexaKeyboardService, deletedClipboardIndex, deleted
                )
                deletedClipboardItem = null
                deletedClipboardIndex = -1
                refreshKeyboard()
            }
        }
        val cleared = clearedClipboardItems
        if (cleared != null) {
            addClipboardUndoBar(panel, "History cleared") {
                for ((idx, item) in cleared.sortedBy { it.first }) {
                    SettingsStore.insertClipboardItemAt(this@NexaKeyboardService, idx, item)
                }
                clearedClipboardItems = null
                refreshKeyboard()
            }
        }

        // v2.7.7 (১০) — আইটেমের এরিয়া: বাকি জায়গা ভরা
        // ScrollView (weight 1) — প্যানেলের মোট উচ্চতা
        // নির্দিষ্ট বলে কীবোর্ড ছোট হয় না; ভেতরে ২–৩ কলামের গ্রিড।
        val itemsScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0, 1f
            )
        }
        val itemsInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        itemsScroll.addView(itemsInner)
        panel.addView(itemsScroll)

        val items = SettingsStore.clipboardItems(this)
        val pinned = items.filter { it.pinned }
        val recent = items.filter { !it.pinned }
        if (items.isEmpty()) {
            itemsInner.addView(TextView(this).apply {
                text = "Clipboard is empty — copy something first"
                textSize = 16f
                setTextColor(textColor())
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(16), dp(8), dp(16))
            })
        } else {
            if (pinned.isNotEmpty()) {
                itemsInner.addView(clipboardSectionLabel("Pinned"))
                addClipboardGrid(itemsInner, pinned)
            }
            if (recent.isNotEmpty()) {
                itemsInner.addView(clipboardSectionLabel("Recent"))
                addClipboardGrid(itemsInner, recent)
            }
        }
    }

    /** v2.7.7 — ক্লিপবোর্ড Undo বার ("1 item deleted" /
     *  "History cleared" + Undo) — আগের ধাঁচেই। */
    private fun addClipboardUndoBar(parent: LinearLayout, label: String, onUndo: () -> Unit) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = clipboardCardBackground()
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(8)) }
        }
        bar.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(textColor())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(TextView(this).apply {
            text = "Undo"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor())
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                clipboardUndoDismissRunnable?.let { clipboardUndoHandler.removeCallbacks(it) }
                clipboardUndoDismissRunnable = null
                onUndo()
            }
        })
        parent.addView(bar)
        // v2.7.10 (7) — বার ৫ সেকেন্ড দেখিয়ে নিজে নিজে যাবে
        // (আগে dismiss ছিল না বলে থেকে যেত); Undo চাপলে বা
        // নতুন বার এলে পুরনো টাইমার বাতিল হয়।
        clipboardUndoDismissRunnable?.let { clipboardUndoHandler.removeCallbacks(it) }
        val dismiss = Runnable {
            clipboardUndoDismissRunnable = null
            if (clearedClipboardItems != null || deletedClipboardItem != null) {
                clearedClipboardItems = null
                deletedClipboardItem = null
                refreshKeyboard()
            }
        }
        clipboardUndoDismissRunnable = dismiss
        clipboardUndoHandler.postDelayed(dismiss, 5000)
    }

    /** v2.7.7 (১১) — প্যানেল থেকেই হিস্ট্রি ক্লিয়ার: পিন
     *  করা আইটেম থেকে যায়, শুধু আনপিন করা হিস্ট্রি মোছে;
     *  Undo বারে ফেরানো যায়। */
    private fun clearClipboardHistoryFromPanel() {
        val removed = SettingsStore.clearUnpinnedClipboardHistory(this)
        if (removed.isEmpty()) {
            toast("Clipboard history is already empty")
            return
        }
        clearedClipboardItems = removed
        deletedClipboardItem = null
        deletedClipboardIndex = -1
        // v2.7.10 (7) — মুছে ফেলা লেখাগুলো প্যানেল বানানোর সময়
        // সিস্টেম ক্লিপবোর্ড থেকে আবার হিস্ট্রিতে ফিরে আসবে না।
        clipboardReAddSuppressed.addAll(removed.map { it.second.text })
        refreshKeyboard()
    }

    private fun clipboardSectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#8A9BB0"))
        setPadding(dp(8), dp(10), dp(8), dp(4))
    }

    private fun clipboardCardBackground(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(Color.parseColor("#1E293B"))
        cornerRadius = dp(12).toFloat()
    }

    /** v2.7.1 — ক্লিপবোর্ড গ্রিডের কলাম সংখ্যা: চওড়া স্ক্রিনে
     *  ৩, সরুতে ২ (প্রিভিউ দেখেই বোঝা যাবে কোনটা পেস্ট করছেন)। */
    private fun clipboardColumns(): Int {
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        return if (widthDp >= 340) 3 else 2
    }

    /** এক সেকশনের আইটেমগুলো গ্রিডে সাজানো (প্রতি সারিতে
     *  [clipboardColumns]টা কার্ড)। */
    private fun addClipboardGrid(parent: LinearLayout, items: List<SettingsStore.ClipboardItem>) {
        val cols = clipboardColumns()
        for (chunk in items.chunked(cols)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (item in chunk) {
                row.addView(
                    clipboardCard(item),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    }
                )
            }
            // শেষ সারি কলামের চেয়ে কম হলে ফাঁকা জায়গা পূরণ।
            repeat(cols - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
            }
            parent.addView(row)
        }
    }

    /** One clipboard card: rounded, text preview — first part only
     *  (up to 2 lines, "..." if longer; the FULL text is pasted on
     *  tap). "Pinned" tag under pinned items. In edit mode the card
     *  shows Pin/Unpin + delete below the preview; tap does nothing
     *  in edit mode. Paste goes back to letters (v2.5.14 rule: the
     *  pasted item leaves the suggestion bar but stays in history). */
    private fun clipboardCard(item: SettingsStore.ClipboardItem): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = clipboardCardBackground()
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener {
                if (clipboardEditMode) return@setOnClickListener
                pushUndoSnapshot()
                currentInputConnection?.commitText(item.text, 1)
                SettingsStore.addClipboardItem(this@NexaKeyboardService, item.text)
                lastPastedClipboardText = item.text
                clipboardChipDirty = true
                mode = lastLangMode
                toolbarPanelOpen = false
                clipboardEditMode = false
                refreshKeyboard()
            }
        }
        card.addView(TextView(this).apply {
            text = item.text.replace(Regex("\\s+"), " ").take(80)
            textSize = 14f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(textColor())
        })
        if (item.pinned) {
            card.addView(TextView(this).apply {
                text = "Pinned"
                textSize = 12f
                setTextColor(Color.parseColor("#8A9BB0"))
                setPadding(0, dp(4), 0, 0)
            })
        }
        if (clipboardEditMode) {
            val footer = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            footer.addView(TextView(this).apply {
                text = if (item.pinned) "Unpin" else "Pin"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(textColor())
                setPadding(0, dp(4), dp(12), dp(4))
                setOnClickListener {
                    SettingsStore.setClipboardItemPinned(
                        this@NexaKeyboardService, item.text, !item.pinned
                    )
                    refreshKeyboard()
                }
            })
            footer.addView(TextView(this).apply {
                text = "✕"
                textSize = 16f
                setTextColor(textColor())
                setPadding(dp(4), dp(2), dp(4), dp(4))
                setOnClickListener {
                    val all = SettingsStore.clipboardItems(this@NexaKeyboardService)
                    deletedClipboardIndex = all.indexOfFirst { it.text == item.text }
                    deletedClipboardItem = item
                    clearedClipboardItems = null
                    clipboardReAddSuppressed.add(item.text)
                    SettingsStore.deleteClipboardItem(this@NexaKeyboardService, item.text)
                    refreshKeyboard()
                }
            })
            card.addView(footer)
        }
        return card
    }

    /** The ABC / space / Enter row at the bottom of the clipboard
     *  panel — ABC goes back to letters. */
    private fun addPhraseRows(root: LinearLayout) {
        val phrases = SettingsStore.quickPhrases(this)
        // v2.7.42 (3) — ফ্রেজের তালিকা নির্দিষ্ট উচ্চতার ScrollView-এ
        // (বেশি ফ্রেজে স্ক্রল হয়), নিচের সারি স্থির — মোট উচ্চতা
        // অক্ষরের সমান।
        val rowPx = dp(keyHeightDp) + 2 * dp(keyVerticalMarginDp)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (phrase in phrases) {
            list.addView(makeButton(phrase, 1f, false, 16f, {
                pushUndoSnapshot()
                currentInputConnection?.commitText("$phrase ", 1)
                mode = lastLangMode
                toolbarPanelOpen = false
                refreshKeyboard()
            }))
        }
        val phraseScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                rowsAreaHeightPx() - rowPx
            )
            addView(list)
        }
        root.addView(phraseScroll)
        addRow(
            root,
            listOf(
                UiKey.Special(SpecialKey.ABC, "ABC", 1.5f),
                UiKey.Special(SpecialKey.SPACE, spaceLabelFull(), 4f, textSizeSp = 18f),
                UiKey.Special(SpecialKey.ENTER, "⏎", 1.5f)
            )
        )
    }

    // ---------- Undo / Redo ----------

    private fun textBeforeCursor(): String =
        currentInputConnection?.getTextBeforeCursor(500, 0)?.toString() ?: ""

    // v2.7.42 (1c-iii) — Undo স্ন্যাপশট মিরর থেকে: ফিল্ডের
    // লেখা (কার্সরের আগের ৫০০ অক্ষর) স্থানীয়ভাবে ধরা থাকলে
    // আর IPC পড়তে হয় না। মিরর null হলে (অজানা/বাতিল) একবার
    // IPC পড়ে মিরর বসিয়ে নাও — তারপরের কি-স্ট্রোকগুলো মিররই
    // ব্যবহার করে। মিরর শুধু সহজ কমিটে (অক্ষর/স্পেস/ডট/
    // এক-অক্ষর ডিলিট) আপডেট হয়; জটিল পথে (পেস্ট/AI/Undo/
    // সাজেশন/কম্পোজিং) বাতিল হয়, আর onUpdateSelection-এ
    // দৈর্ঘ্য না মিললে বাতিল হয় — ভুল স্ন্যাপশট বসে না।
    private fun pushUndoSnapshot() {
        val text = fieldTextMirror ?: textBeforeCursor().also { fieldTextMirror = it }
        if (undoStack.lastOrNull() == text) return
        undoStack.addLast(text)
        while (undoStack.size > 20) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun replaceBeforeCursor(text: String) {
        val ic = currentInputConnection ?: return
        val current = textBeforeCursor()
        if (current.isNotEmpty()) ic.deleteSurroundingText(current.length, 0)
        if (text.isNotEmpty()) ic.commitText(text, 1)
    }

    private fun doUndo() {
        if (undoStack.isEmpty()) {
            toast("Nothing more to undo")
            return
        }
        val current = textBeforeCursor()
        redoStack.addLast(current)
        val target = undoStack.removeLast()
        replaceBeforeCursor(target)
        updateSuggestions()
    }

    private fun doRedo() {
        if (redoStack.isEmpty()) {
            toast("Nothing more to redo")
            return
        }
        val current = textBeforeCursor()
        undoStack.addLast(current)
        val target = redoStack.removeLast()
        replaceBeforeCursor(target)
        updateSuggestions()
    }

    // ---------- key handling ----------

    /**
     * Commit one Bengali character, honouring the pre-base rules:
     * ি / ে / ৈ tapped AFTER a Bengali consonant commit straight away
     * (ক then ি = কি); tapped with no consonant before the cursor they
     * are held as pending composing text and committed after the next
     * consonant (ি then ক = কি). Used both by normal key taps and by
     * long-press alternates.
     */
    private fun commitBangla(out: String, isConsonant: Boolean, isPreBase: Boolean) {
        val ic = currentInputConnection ?: return
        if (isPreBase) {
            if (pendingPreBase != null) ic.commitText(pendingPreBase!!, 1)
            pendingPreBase = null
            val before = currentInputConnection
                ?.getTextBeforeCursor(1, 0)?.toString()?.lastOrNull()
            if (before != null && isBengaliConsonant(before)) {
                ic.commitText(out, 1)
            } else {
                pendingPreBase = out
                ic.setComposingText(out, 1)
            }
        } else if (pendingPreBase != null) {
            val pending = pendingPreBase!!
            pendingPreBase = null
            if (isConsonant) {
                ic.commitText(out + pending, 1)
            } else {
                ic.commitText(pending, 1)
                ic.commitText(out, 1)
            }
        } else {
            ic.commitText(out, 1)
        }
    }

    /** v2.7.5 — টুলবারে Select All: বর্তমান ফিল্ডের সব লেখা
     *  সিলেক্ট করো — তারপর ব্যাকস্পেস দিলেই সব মুছে যাবে।
     *  লেখা না থাকলে কিছু করে না (হালকা টোস্ট)। */
    private fun selectAllText() {
        val ic = currentInputConnection ?: return
        // v2.7.50 (3) — মোট দৈর্ঘ্য getExtractedText() দিয়ে মাপা:
        // getTextBeforeCursor/getTextAfterCursor অ্যাপ চাইলে কম
        // ফেরত দেয় (মাঝখানে কার্সার থাকলে "after" ছাঁটা আসে) —
        // তখন total ছোট হয়ে শেষের ১–২ ওয়ার্ড সিলেক্ট হতো না।
        // আংশিক (partial) ফলাফল / null হলে আগের পদ্ধতিতে ফলব্যাক।
        val extracted = ic.getExtractedText(
            android.view.inputmethod.ExtractedTextRequest(), 0
        )
        val total = if (extracted != null && extracted.text != null &&
            extracted.partialStartOffset < 0 && extracted.partialEndOffset < 0
        ) {
            extracted.text.length
        } else {
            val before = ic.getTextBeforeCursor(100000, 0)?.toString() ?: ""
            val after = ic.getTextAfterCursor(100000, 0)?.toString() ?: ""
            before.length + after.length
        }
        if (total == 0) {
            toast("Nothing to select")
            return
        }
        ic.setSelection(0, total)
        updateSuggestions()
    }

    /** Long-press a key: type its small secondary symbol. A Latin
     *  letter is never typed in Bangla mode (safety guard — the
     *  direct layout has no Latin alternates). */
    private fun commitAlt(alt: String) {
        if (mode == Mode.BANGLA && alt.length == 1 && alt[0] in 'a'..'z') return
        pushUndoSnapshot()
        keyFeedback()
        if (mode == Mode.BANGLA) {
            val ch = alt.firstOrNull()
            commitBangla(
                alt,
                isConsonant = ch != null && isBengaliConsonant(ch),
                isPreBase = alt == "ি" || alt == "ে" || alt == "ৈ"
            )
        } else {
            currentInputConnection?.commitText(alt, 1)
        }
        updateSuggestions()
    }

    /** v2.5.18 — long-press পপআপ (Gboard-এর মতো): কি চেপে ধরলে
     *  তার উপরে ছোট একটা পপআপে alt চিহ্নটা বড় করে দেখায়।
     *  একাধিক alt থাকলে সবগুলো পাশাপাশি সারি করে দেখায়।
     *  কোনোটাতে ট্যাপ করলে সেটা টাইপ হয়; বাইরে ট্যাপ করলে বা
     *  ব্যাক চাপলে পপআপ বন্ধ হয়, কিছু টাইপ হয় না।
     *  v2.7.0 — glide-select: পপআপ আর focusable নয়, যাতে কি-র
     *  টাচ স্ট্রিম (MOVE/UP) কি-তেই থাকে — আঙুল না তুলে উপরে
     *  সোয়াইপ করে যেই alt-এর উপরে আঙুল থাকবে সেটা হাইলাইট হয়,
     *  ছাড়লে সেটাই টাইপ হয় (highlightAltPopupAt /
     *  commitHighlightedAltPopup দেখো)। সরাসরি ট্যাপও আগের
     *  মতোই কাজ করে (item-এর OnClickListener)। ব্যাক চাপলে
     *  পপআপ বন্ধ হয় — onKeyDown দেখো। */
    /** v2.7.6 — long-press-এ alt বসানো: পপআপটা কি-র উপরে
     *  দেখিয়ে তারপর বসবে। একটাই alt থাকলে আঙুল তুললেই সেটা
     *  বসে (পপআপ দেখানো ছাড়া নয়); একাধিক alt থাকলে আগের
     *  মতো পপআপ + গ্লাইড-সিলেক্ট (আঙুল তুললে হাইলাইট করা
     *  alt বসে — makeKeyView-র ACTION_UP দেখো)। */
    private fun handleAltLongPress(anchor: View, alts: List<String>) {
        showAltPopup(anchor, alts)
    }

    private fun showAltPopup(anchor: View, alts: List<String>) {
        dismissAltPopup()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(if (keyColour == "white") Color.parseColor("#FFFFFF") else specialBg())
            }
        }
        val itemViews = mutableListOf<TextView>()
        for (alt in alts) {
            val tv = TextView(this).apply {
                text = alt
                textSize = 28f
                setTextColor(keyTextColor())
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(10), dp(16), dp(10))
            }
            tv.setOnClickListener {
                commitAlt(alt)
                dismissAltPopup()
            }
            row.addView(tv)
            itemViews.add(tv)
        }
        // v2.7.15 (৭) — প্রথম আইটেমটাই anchor কি-র উপরে
        // বসবে (centerItemIndex = ০) আর খুললেই সিলেক্ট
        // থাকবে — ডট পপআপের ","-এর মতো; আঙুল নড়লে
        // highlightAltPopupAt নিকটতম আইটেমে নিয়ে যায়।
        showAltPopupWindow(anchor, row, itemViews, alts, centerItemIndex = 0)
        setAltPopupHighlight(0)
    }

    /** v2.7.7 (৭) — ডট (.) কি লং-প্রেস: গোল বাবল পপআপে
     *  ১৬টা চিহ্ন — উপরে `& % + " - : ' @`, নিচে
     *  `; / ( ) # ! , ?` (ঠিক এই ক্রমে)। ইন্ডিকেটর প্রথমে
     *  কমার (,) উপরে থাকে; সোয়াইপে (glide-select) অন্য
     *  চিহ্নে নেওয়া যায়; ছাড়লে সেটা বসে। রং/হাইলাইট
     *  NexaKeyboard-এর নিজের লং-প্রেস পপআপের মতোই
     *  (showAltPopup-এর স্টাইল) — নীল নয়। */
    private val dotPopupSymbols = listOf(
        listOf("&", "%", "+", "\"", "-", ":", "'", "@"),
        listOf(";", "/", "(", ")", "#", "!", ",", "?")
    )

    private fun showDotPopup(anchor: View) {
        dismissAltPopup()
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(if (keyColour == "white") Color.parseColor("#FFFFFF") else specialBg())
            }
        }
        val itemViews = mutableListOf<TextView>()
        val all = dotPopupSymbols.flatten()
        for (rowSymbols in dotPopupSymbols) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (sym in rowSymbols) {
                // v2.7.15 (৫) — চিহ্ন ছোট (২৮sp → ২০sp,
                // প্যাডিং ১৬/১০dp → ৮/৬dp): ৮টা চিহ্নের সারি
                // ≈৪১৬dp হয়ে @ আর ? কাটা যেত; এখন ১৬টা
                // চিহ্নই পপআপের ভেতরে আঁটে।
                val tv = TextView(this).apply {
                    text = sym
                    textSize = 20f
                    setTextColor(keyTextColor())
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                }
                tv.setOnClickListener {
                    commitAlt(sym)
                    dismissAltPopup()
                }
                row.addView(tv)
                itemViews.add(tv)
            }
            grid.addView(row)
        }
        // v2.7.15 (৬) — ","-এর আইটেমটাই anchor (ডট কি)-র
        // ঠিক উপরে বসবে (centerItemIndex) — তাই চাপ ধরলেই
        // কমা সিলেক্ট থাকে, আর আঙুলের নড়াচড়া (row/column
        // ম্যাপিং, highlightAltPopupAt) "," থেকেই শুরু হয়।
        showAltPopupWindow(anchor, grid, itemViews, all, centerItemIndex = all.indexOf(","))
        // ইন্ডিকেটর প্রথমে কমার (,) উপরে।
        setAltPopupHighlight(all.indexOf(","))
    }

    /** লং-প্রেস পপআপের উইন্ডো বসানো (alt পপআপ আর ডট
     *  পপআপ — দুটোতেই একই): কি-র উপরে মাঝখানে, non-focusable
     *  (v2.7.0): পপআপ ফোকাস নেয় না, তাই কি-র টাচ স্ট্রিম
     *  ভাঙে না; বাইরের টাচ কীবোর্ডে যায়। */
    private fun showAltPopupWindow(anchor: View, content: View, itemViews: List<TextView>, alts: List<String>, centerItemIndex: Int = -1) {
        val popup = PopupWindow(
            content,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            false
        )
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.isOutsideTouchable = true
        popup.elevation = dp(8).toFloat()
        popup.setOnDismissListener {
            if (altPopup === popup) {
                altPopup = null
                altPopupItemViews = emptyList()
                altPopupAlts = emptyList()
                altPopupHighlighted = -1
            }
        }
        altPopup = popup
        altPopupItemViews = itemViews
        altPopupAlts = alts
        altPopupHighlighted = -1
        altPopupGlideWasInside = false
        // কি-র উপরে মাঝখানে বসানো: মাপ নিয়ে শো করানো।
        content.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        // v2.7.15 (৫/৬/৭) — পপআপের অবস্থান: centerItemIndex
        // দেওয়া থাকলে ওই আইটেমের কেন্দ্র anchor কি-র কেন্দ্রের
        // ঠিক উপরে বসবে (ডট পপআপে "," — চাপ ধরলেই কমা
        // সিলেক্ট থাকে; একক-alt পপআপে প্রথম আইটেম) — না
        // থাকলে আগের মতো পপআপটা anchor-এর মাঝখানে বসবে।
        // যেভাবেই বসুক, পপআপ স্ক্রিনের ভেতরেই থাকবে (আগে
        // চওড়া পপআপ ডানদিকে কাটা যেত — @ আর ? দেখা যেত না)।
        val anchorLoc = IntArray(2)
        anchor.getLocationOnScreen(anchorLoc)
        val anchorCenterX = anchorLoc[0] + anchor.width / 2
        val margin = dp(4)
        val screenW = resources.displayMetrics.widthPixels
        val desiredLeft = if (centerItemIndex in itemViews.indices) {
            // আইটেমটার পপআপের ভেতরে বাম থেকে দূরত্ব: ওই সারিতে
            // তার আগের ভাইদের measuredWidth-এর যোগফল (measure-র
            // পর left এখনো ০, তাই হাতে হিসাব) + নিজের অর্ধেক।
            val item = itemViews[centerItemIndex]
            val row = item.parent as? android.view.ViewGroup
            var offsetX = 0
            if (row != null) {
                for (i in 0 until row.childCount) {
                    val child = row.getChildAt(i)
                    if (child === item) break
                    offsetX += child.measuredWidth
                }
            }
            anchorCenterX - (offsetX + item.measuredWidth / 2)
        } else {
            anchorCenterX - content.measuredWidth / 2
        }
        val maxLeft = (screenW - content.measuredWidth - margin).coerceAtLeast(margin)
        val popupLeft = desiredLeft.coerceIn(margin, maxLeft)
        val xOff = popupLeft - anchorLoc[0]
        val yOff = -(anchor.height + content.measuredHeight + dp(8))
        popup.showAsDropDown(anchor, xOff, yOff)
    }

    /** v2.7.7 — পপআপে একটাই আইটেম হাইলাইট করো (ইন্ডিকেটর)। */
    private fun setAltPopupHighlight(index: Int) {
        altPopupHighlighted = index
        for ((i, tv) in altPopupItemViews.withIndex()) {
            tv.background = if (i == index) {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(altHighlightBg())
                }
            } else {
                null
            }
        }
    }

    private fun dismissAltPopup() {
        altPopup?.dismiss()
        altPopup = null
        altPopupItemViews = emptyList()
        altPopupAlts = emptyList()
        altPopupHighlighted = -1
        altPopupGlideWasInside = false
    }

    /** v2.7.0 — glide-select: হাইলাইট করা alt-এর ব্যাকগ্রাউন্ড
     *  (পপআপের সারির রং থেকে আলাদা, দুই থিমেই চোখে পড়ে)। */
    private fun altHighlightBg() =
        if (darkTheme) Color.parseColor("#80868B") else Color.parseColor("#BDC1C6")

    /** v2.7.0 — glide-select: আঙুলের স্ক্রিন পজিশন থেকে পপআপের
     *  যেই item-এর উপরে আঙুল আছে সেটা হাইলাইট করো (একটাই)।
     *  v2.7.15 (৬/৭) — আঙুল কোনো item-এর উপরে না থাকলেও
     *  হাইলাইট আর মুছে যায় না: নিকটতম item-ই হাইলাইট হয়
     *  (row/column ম্যাপিং — সারি আঙুলের y অনুযায়ী, কলাম
     *  ওই সারিতে x-এর সবচেয়ে কাছের item)। তাই ডট চেপে
     *  ধরে হাত ডানে/বামে/উপরে নিলে সিলেকশন সেদিকেই যায়,
     *  আর কি-র উপরে থাকা আঙুলেও শুরুর সিলেকশন (ডটে ",",
     *  অন্য কিতে প্রথম item) টিকে থাকে।
     *  v2.7.28 (৪) — slide-off-to-cancel: পপআপে ঢুকে
     *  বেরিয়ে এলে, বা পপআপে না ঢুকেই ৪৮dp-র বাইরে গেলে,
     *  হাইলাইট মুছে যায় (-1) — ছাড়লে কিছু বসে না।
     *  হাইলাইট করা item-এর index ফেরত দেয়; পপআপ না
     *  থাকলে -1। */
    private fun highlightAltPopupAt(rawX: Float, rawY: Float): Int {
        val popup = altPopup ?: return -1
        if (!popup.isShowing) return -1
        if (altPopupItemViews.isEmpty()) return -1
        val loc = IntArray(2)
        val pad = dp(6)
        for ((i, tv) in altPopupItemViews.withIndex()) {
            tv.getLocationOnScreen(loc)
            if (rawX >= loc[0] - pad && rawX <= loc[0] + tv.width + pad &&
                rawY >= loc[1] - pad && rawY <= loc[1] + tv.height + pad
            ) {
                altPopupGlideWasInside = true
                if (i != altPopupHighlighted) setAltPopupHighlight(i)
                return i
            }
        }
        // v2.7.28 (৪) — slide-off-to-cancel: আঙুল পপআপের
        // বাইরে গেলে আর নিকটতম চিহ্নে snap নয় —
        // (ক) পপআপে ঢুকে বেরিয়ে এলে হাইলাইট মুছে যাও
        // (ছাড়লে কিছু বসবে না — commitHighlightedAltPopup
        // -1-এ কিছু টাইপ করে না); (খ) পপআপে না ঢুকেই অনেক
        // দূরে সরে গেলেও (পপআপের চারদিকে ৪৮dp-র বাইরে)
        // মুছে যাও। কি-র উপরে থাকা আঙুল (পপআপের
        // কাছাকাছি) আগের মতোই শুরুর সিলেকশন ধরে রাখে —
        // হোল্ড করে না নড়ে ছাড়লে ডটে "," বসে (আগের
        // আচরণ অক্ষত)।
        if (altPopupGlideWasInside) {
            if (altPopupHighlighted != -1) setAltPopupHighlight(-1)
            return -1
        }
        val positions = altPopupItemViews.mapIndexed { i, tv ->
            tv.getLocationOnScreen(loc)
            Triple(i, loc[0] + tv.width / 2f, loc[1] + tv.height / 2f)
        }
        // পপআপের চারদিকে ৪৮dp-র বাইরে আঙুল গেলে মুছে যাও
        // (পপআপে না ঢুকেই দূরে সরে যাওয়া — ক্যানসেল)।
        var pLeft = Int.MAX_VALUE
        var pRight = Int.MIN_VALUE
        var pTop = Int.MAX_VALUE
        var pBottom = Int.MIN_VALUE
        for (tv in altPopupItemViews) {
            tv.getLocationOnScreen(loc)
            if (loc[0] < pLeft) pLeft = loc[0]
            if (loc[0] + tv.width > pRight) pRight = loc[0] + tv.width
            if (loc[1] < pTop) pTop = loc[1]
            if (loc[1] + tv.height > pBottom) pBottom = loc[1] + tv.height
        }
        val far = dp(48)
        if (rawX < pLeft - far || rawX > pRight + far ||
            rawY < pTop - far || rawY > pBottom + far
        ) {
            if (altPopupHighlighted != -1) setAltPopupHighlight(-1)
            return -1
        }
        // কাছাকাছি থাকলে আগের মতোই নিকটতম item-ই
        // হাইলাইট হয় (সারি আঙুলের y অনুযায়ী, কলাম ওই
        // সারিতে x-এর সবচেয়ে কাছের item-এর কেন্দ্র)।
        val midY = (positions.minOf { it.third } + positions.maxOf { it.third }) / 2f
        val rowItems = positions.filter { if (rawY < midY) it.third < midY else it.third >= midY }
            .ifEmpty { positions }
        val nearest = rowItems.minByOrNull { kotlin.math.abs(it.second - rawX) } ?: return altPopupHighlighted
        if (nearest.first != altPopupHighlighted) setAltPopupHighlight(nearest.first)
        return nearest.first
    }

    /** v2.7.0 — glide-select: আঙুল তুললে হাইলাইট করা alt থাকলে
     *  সেটা টাইপ করো, না থাকলে কিছু টাইপ করো না। পপআপ সবসময়
     *  বন্ধ করো। কিছু টাইপ হলে true ফেরত দেয়। */
    private fun commitHighlightedAltPopup(): Boolean {
        val idx = altPopupHighlighted
        val alts = altPopupAlts
        dismissAltPopup()
        if (idx in alts.indices) {
            commitAlt(alts[idx])
            return true
        }
        return false
    }

    /** v2.7.19 (১০) — ইংরেজিতে বাক্যের শুরু কি না: ফিল্ড খালি,
     *  নতুন লাইন, বা যতিচিহ্ন (. । ? !) + তার পরের স্পেস।
     *  শুধু ফুলস্টপ (স্পেস ছাড়া) বাক্যের শুরু নয় — ইমেইলে
     *  ".com" লিখলে C বড় হাতের হতো (v2.7.19-এ ঠিক হলো)।
     *  trimEnd()-এর পরে '\n' কখনো মেলে না, তাই নতুন লাইন
     *  আলাদা করে দেখা হয় (আগের t.endsWith('\n') মৃত কোড ছিল)। */
    private fun isSentenceStart(): Boolean {
        if (mode != Mode.ENGLISH) return false
        val beforeText = currentInputConnection?.getTextBeforeCursor(30, 0)?.toString()
        if (beforeText == null) {
            // v2.7.23 (৫) — WhatsApp-এর সার্চ ফিল্ড
            // getTextBeforeCursor-এ null দেয় (Telegram/
            // Messenger "" দেয়), তাই এখানে এলে অটো-শিফট
            // বন্ধ হয়ে যেত (ছোট হাতের টাইপ + খালি তীর)।
            // Gboard-ধাঁচে ফিল্ডের caps-নির্দেশনা
            // (initialCapsMode) দেখো: sentence caps চাইলে
            // বাক্যের শুরু ধরে নাও।
            val caps = currentInputEditorInfo?.initialCapsMode ?: 0
            return (caps and TextUtils.CAP_MODE_SENTENCES) != 0
        }
        val before = beforeText
        if (before.isEmpty()) return true
        if (before.endsWith('\n')) return true
        val t = before.trimEnd()
        if (t.isEmpty()) return true
        // যতিচিহ্নের ঠিক পরেই স্পেস (বা ট্যাব) থাকতে হবে।
        if (!before.endsWith(' ') && !before.endsWith('\t')) return false
        return t.endsWith('.') || t.endsWith('।') || t.endsWith('?') || t.endsWith('!')
    }

    /** অটো-শিফট চালু কি না (শুধু ইংরেজি মোড, বাক্যের শুরু,
     *  মুরাদ নিজে অফ না করে থাকলে)। */
    private fun autoShiftActive(): Boolean =
        mode == Mode.ENGLISH && !autoShiftSuppressed && isSentenceStart()

    /** আসল Shift অবস্থা: হাতে চাপা Shift, ক্যাপস লক, বা অটো-শিফট। */
    private fun effectiveShift(): Boolean = shift || capsLock || autoShiftActive()

    /** v2.7.7 (১) — নম্বর কি (এক অক্ষরের 0–9 / ০–৯): Shift
     *  এদের উপর প্রযোজ্য নয় — লেবেলেও নয়, টাইপেও নয়। */
    private fun isDigitKey(def: KeyDef): Boolean =
        def.output.length == 1 && (def.output[0] in '0'..'9' || def.output[0] in '০'..'৯')

    /** অটো-ক্যাপিটাল শুধু ইংরেজি অক্ষরের কি-তে (a–z) — নম্বর/
     *  চিহ্নের কি-তে Shift-এর নিজের আউটপুটই থাকবে। */
    private fun isAutoCapitalLetter(def: KeyDef): Boolean =
        mode == Mode.ENGLISH && def.output.length == 1 && def.output[0] in 'a'..'z'

    /** v2.7.6 — Shift কি-র ব্যাকগ্রাউন্ড: বর্ডার নেই (v2.7.5-এর
     *  ২dp বর্ডার ভুল ছিল — মুরাদ বর্ডার চাননি); চালু থাকলে
     *  (হাতে Shift / অটো-শিফট / ক্যাপস লক) ভেতরটা ভরা
     *  (ইনফিল), বন্ধ থাকলে ট্রান্সপারেন্ট। */
    /** v2.7.8 (১) — Shift বাটন সবসময় স্বচ্ছ (অন্য অক্ষরের
     *  কি-র মতো): কোনো বর্ডার নেই, চালু থাকলেও ধূসর ভরাট
     *  নেই। শুধু তীরের আইকন বদলায় (refreshShiftVisual) —
     *  চালু থাকলে ভরা তীর, না থাকলে আউটলাইন তীর। `active`
     *  প্যারামিটারটা কল-সাইট অপরিবর্তিত রাখতে রাখা হয়েছে।
     *  (v2.7.5-এর বর্ডার আর v2.7.6-এর "চালু থাকলে ভেতরটা
     *  ভরা" — দুটোই মুরাদের কথার ভুল বোঝা ছিল।) */
    private fun shiftKeyBackground(active: Boolean): GradientDrawable =
        applyKeyStyle(GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = keyCornerRadius()
            // v2.10.27 — শিফটেও অক্ষরের কি-র মতোই শেডিং
            // (মুরাদের নির্দেশ ১১ ডিসেম্বর ২০২৬; আগে স্বচ্ছ
            // ছিল)। শেডিং সেটিং বন্ধ থাকলে letterKeyColor
            // ব্যাকগ্রাউন্ডের রং দেয় — তখন প্লেইন। তীরের
            // ইনফিল আইকনেই থাকে (চালু থাকলে ভরা, না থাকলে
            // ফাঁকা) — `active` এখানে রং বদলায় না।
        }, letterKeyColor())

    /** কি-র কোণার গোল: কি-শেপ সেটিং মানে (Rounded → ১০dp,
     *  Square → ০)। স্পেস/Shift/Enter-এর ব্যাকগ্রাউন্ডে ব্যবহার
     *  হয় (v2.7.6 — স্পেসে 0f হার্ডকোড করা ছিল বলে Rounded-এও
     *  স্কয়ার থাকত)। */
    private fun keyCornerRadius(): Float =
        if (keyShape == "square") 0f else dp(10).toFloat()

    /** v2.7.5 — Space বারের ভরাট: হালকা ধূসর (বর্ডার নেই)।
     *  v2.10.14 (1)(2) — আলাদা স্পেসবার-শেড আর নেই: অক্ষরের
     *  কি-র শেডই (letterKeyColor) — ডার্কে #121212, লাইটে
     *  #FFFFFF। v2.7.42-এর ~৪০% অস্বচ্ছ (alpha 0x66)
     *  specialBg-ভরাট তোলা হলো। */
    private fun spaceFillColor(): Int = letterKeyColor()

    // v2.7.19 (৪) — কি-র বর্ডার-ড্রয়েবলগুলো মোছা হলো
    // (enterBorderBackground / padKeyBorderBackground /
    // enterBorderWidthPx): কোনো কি-তেই আর বর্ডার নেই।

    // v2.7.31 — এখানে শুধু-তীরের ফাংশনটা ছিল (নিজের আলাদা
    // ক্যাশে ছিল) — তোলা হলো। তীর+লেবেলের একটাই ফাংশন এখন
    // refreshShiftVisual() (onUpdateSelection-এর ঠিক নিচে)।

    /** v2.7.8 (৫) — কি-র লেবেলের হিসাব এক জায়গায়: addRow-এ
     *  নতুন কি বানানোর সময় আর refreshLetterLabelsInPlace()-এ
     *  জায়গাতেই লেবেল বদলানোর সময় — দুটোতেই হুবহু একই
     *  লেবেল আসবে (নম্বর কি-তে Shift নয়, বাংলায় Shift-সারি,
     *  ইংরেজিতে শিফট থাকলে বড় হাতের, না থাকলে ছোট হাতের)। */
    // v2.8.9 — Dictionary কীবোর্ড থেকে বাদ: লেবেল শিফট
    // সব মোডে effectiveShift()-ই।
    private fun labelShiftActive(): Boolean = effectiveShift()

    // v2.7.31 — লেবেলের মানটা কলার থেকে আসে (refreshShiftVisual
    // একই মুহূর্তের একই হিসাব পাঠায়); সারি বানানোর সময়
    // (addRow) ওই মুহূর্তের হিসাবে লেবেল — নিচের wrapper।
    private fun labelForKey(def: KeyDef, labelShift: Boolean): String =
        if (isDigitKey(def)) {
            def.output
        } else if (mode == Mode.BANGLA) {
            // v2.7.18 (৫) — কার-রো-র সেলের লেবেল পুরো রূপ
            // ("কি", "কা") — output শুধু কার-চিহ্ন ("ি", "া")।
            // সাধারণ বাংলা কি-তে label == output, তাই ফল একই।
            if (labelShift) def.shiftLabel ?: def.label else def.label
        } else if (labelShift && def.shiftLabel != null) {
            def.shiftLabel
        } else if (def.output.length == 1 && def.output[0] in 'a'..'z') {
            def.label
        } else {
            def.label.uppercase()
        }

    private fun labelForKey(def: KeyDef): String = labelForKey(def, labelShiftActive())

    /** v2.7.8 (৫) — অক্ষরের লেবেল জায়গাতেই বদলাও, সারি নতুন
     *  করে না বানিয়ে: removeAllViews() করলে ঠিক সেই মুহূর্তে
     *  আসা দ্রুত দ্বিতীয় ট্যাপের ভিউটা নষ্ট হয়ে ট্যাপটা হারিয়ে
     *  যায় (v2.7.7-এর ১৫ নম্বর কাজের বাগ — 'HI'-তে I ওঠে না)।
     *  শুধু ইংরেজি/চিহ্নের সারিতে চলে — বাংলায় Shift-সারি
     *  আলাদা KeyDef দিয়ে বানানো বলে rebuild-ই লাগে। */
    // v2.7.31 — লেবেলের মানটা refreshShiftVisual() থেকে আসে
    // (একই মুহূর্তের একই হিসাব); এখানে আর নিজে হিসাব হয় না,
    // ক্যাশেও লেখা হয় না — ক্যাশে শুধু refreshShiftVisual()-এ।
    private fun refreshLetterLabelsInPlace(labelShift: Boolean) {
        for ((labelView, def) in letterKeyViews) {
            labelView.text = labelForKey(def, labelShift)
        }
    }

    /** v2.7.6 — শুধু অক্ষরের সারিগুলো জায়গাতেই নতুন করে
     *  বানাও (টুলবার/স্ট্রিপ/প্যানেল অক্ষত থাকে) — বাংলায়
     *  Shift সারি বদলায় বলে অক্ষর বসার পর এটা লাগে; পুরো
     *  কীবোর্ড rebuild (refreshKeyboard) করলে দ্রুত
     *  টাইপিংয়ে পরের ট্যাপ হারিয়ে যেত। */
    private fun refreshRowsInPlace() {
        val container = rowsContainerView as? LinearLayout ?: return
        // v2.7.8 (৫) — পুরনো সারি মুছলে লেবেল-রেজিস্ট্রিও
        // মুছবে — নইলে নষ্ট ভিউয়ের text বদলাতে গিয়ে ভুল হবে।
        letterKeyViews.clear()
        keyViewDefs.clear()
        // v2.7.31 — সারি আবার বানালে Shift কি-ও নতুন ভিউ হয়;
        // লেজের refreshShiftVisual(fromRowRebuild = true) নতুন
        // ভিউয়ে তীর বসিয়ে দেবে (লেবেল বিল্ডেই ঠিক আছে)।
        container.removeAllViews()
        when (mode) {
            Mode.BANGLA, Mode.ENGLISH -> addLetterRows(container)
            Mode.SYMBOLS -> addSymbolRows(container)
            Mode.EMOJI -> addEmojiRows(container)
            Mode.CLIPBOARD -> addClipboardRows(container)
            Mode.PHRASES -> addPhraseRows(container)
        }
        // v2.7.31 — নতুন ভিউয়ে তীর বসাও (লেবেল বিল্ডের সময়েই
        // ঠিক মান দিয়ে বানানো হয়েছে — এখানে আবার বদলাতে গেলে
        // বাংলায় rebuild-এর লুপ হতো)।
        refreshShiftVisual(fromRowRebuild = true)
    }

    /** v2.10.23 (4) — কানেকশন মরে গেলে সিস্টেমকে ইনপুট
     *  আবার চালু করতে বলা (InputMethodManager.restartInput):
     *  এডিটর ফোকাস ফিরে পেলে onStartInput-এ নতুন কানেকশন
     *  আসে। ব্যর্থ হলে (যেমন কোনো উইন্ডো নেই) চুপচাপ
     *  ছেড়ে দাও — পরের ট্যাপে আবার চেষ্টা হবে। */
    private fun tryRestartInput() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return
            val decor = window?.window?.decorView ?: return
            imm.restartInput(decor)
        } catch (_: Exception) { }
    }

    private fun onCharKey(def: KeyDef) {
        // v2.10.19 (3) — যেকোনো অক্ষর কি অটো-স্পেসের ফ্ল্যাগ
        // মুছে দেয় (তারপর ডট চাপলেও স্পেস আর মুছবে না)।
        suggestionSpacePending = false
        // v2.10.12 (11) — ইমোজি সার্চ চালু থাকলে (ইমোজি মোডে)
        // অক্ষর ফিল্ডে নয়, সার্চ-কোয়েরিতে যায়; ইমোজি কি
        // চাপলে সেটা ফিল্ডে বসে সার্চ বন্ধ হয়।
        if (mode == Mode.EMOJI && emojiSearchActive) {
            val out = if (effectiveShift()) def.shiftOutput ?: def.output else def.output
            if (out in EmojiNames.allEmojis) {
                commitEmojiFromSearch(out)
                return
            }
            if (out.length == 1 && out[0].isLetter()) {
                emojiSearchQuery += out.lowercase()
                keyFeedback()
                refreshKeyboard()
            }
            return
        }
        closeToolbarPanel()
        dismissAltPopup()
        // v2.10.23 (4) — কানেকশন নেই (যেমন WebView ফিল্ড
        // নতুন করে বানিয়েছে): চুপচাপ ফিরো না — সিস্টেমকে
        // ইনপুট আবার চালু করতে বলো, যাতে পরের ট্যাপে
        // কানেকশন থাকে। এই ট্যাপটা তবু হারিয়ে যাবে
        // (কানেকশন ছাড়া কমিটের উপায় নেই)।
        val ic = currentInputConnection ?: run {
            tryRestartInput()
            return
        }
        // v2.10.12 (10) — অক্ষর বসলে ডাবল-স্পেসের ধারাবাহিকতা ভাঙে।
        lastSpaceWasSingle = false
        keyFeedback()
        // v2.7.18 — স্ট্রিপ নিয়ম: অক্ষর টাইপ শুরু হলেই
        // স্ট্রিপ সাজেশন অবস্থায় যায় (টুলবার ফেরে শুধু স্পেসে)।
        // v2.7.26 (L5) — নতুন অক্ষর টাইপ করলেই latch খোলে:
        // সাজেশন আবার চালু হয় (আগের মতোই)।
        // v2.8.7 — সাজেশন সব লেআউটে (Murad, 7 Dec): SYMBOLS
        // (নাম্বার প্যাড + চিহ্নের পেজ) থেকেও টাইপ করলে
        // স্ট্রিপ সাজেশন অবস্থায় যাবে — আগে শুধু অক্ষরের
        // কীবোর্ডেই latch খুলত, প্যাডে সাজেশন আসত না।
        if (mode == Mode.BANGLA || mode == Mode.ENGLISH || mode == Mode.SYMBOLS) {
            stripTypingActive = true
            stripLatchedToMenus = false
        }
        pushUndoSnapshot()
        // v2.7.4 — অটো-ক্যাপিটাল: বাক্যের শুরুতে (শুধু ইংরেজি,
        // শুধু অক্ষরের কি) Shift যেন চালু — নম্বর/চিহ্নের কি-তে
        // হাতে চাপা Shift-এর আউটপুটই থাকবে।
        // v2.7.5 — ক্যাপস লক থাকলে সেটাই জেতে; অক্ষর বসলে
        // ক্যাপস লক অফ হয় না (শুধু Shift চাপলেই অফ)।
        // v2.7.7 (১) — নম্বর কি-তে Shift প্রযোজ্য নয়:
        // Shift+1 চাপলেও "1" বসবে, "!" নয়।
        val effShift = (capsLock || shift || (autoShiftActive() && isAutoCapitalLetter(def))) && !isDigitKey(def)
        var out = if (effShift) def.shiftOutput ?: def.output else def.output
        var outIsConsonant = if (effShift) def.shiftIsConsonant else def.isConsonant
        var outIsPreBase = if (effShift) def.shiftIsPreBase else def.isPreBase
        // v2.7.17 (২) — Gboard-ধাঁচে কার-রূপ: বাংলায় Shift বন্ধ
        // থাকলে ব্যঞ্জনবর্ণের ঠিক পরে স্বরবর্ণের কি চাপলে পূর্ণ
        // স্বরবর্ণ নয়, তার কার-রূপ বসবে (ক + আ = কা, ক + ই = কি);
        // অ-র কার নেই বলে ব্যঞ্জনবর্ণের পরে অ চাপলে কিছুই বসবে
        // না (অন্তর্নিহিত স্বর আগেই আছে)। শব্দের শুরুতে, স্পেস/
        // বিরামচিহ্নের পরে, স্বরবর্ণের পরে, কার-চিহ্নের পরে বা
        // হসন্তের পরে পূর্ণ স্বরবর্ণই বসবে (আগের মতোই)।
        if (mode == Mode.BANGLA && !effShift && out.length == 1 &&
            out[0] in "অআইঈউঊঋএঐওঔ"
        ) {
            // v2.7.18 (৫) — কার বাতিলের পরের একটা স্বরবর্ণ
            // পূর্ণ বসবে (ক + ই = কই, কি নয়) — একবারের
            // নিয়ম; ফ্ল্যাগটা এই স্বরবর্ণেই ক্লিয়ার হয়।
            val dismissedOnce = karDismissedOnce
            karDismissedOnce = false
            if (!dismissedOnce) {
                val beforeText = ic.getTextBeforeCursor(2, 0)?.toString()
                if (endsWithKarBaseConsonant(beforeText)) {
                    if (out == "অ") return
                    val kar = karForVowel(out)
                    if (kar != null) {
                        out = kar
                        outIsConsonant = false
                        outIsPreBase = kar == "ি" || kar == "ে" || kar == "ৈ"
                    }
                }
            }
        }

        // v2.7.42 (1c-iii) — মিররের ডেল্টা: commitBangla-র
        // আগের pendingPreBase ধরে রাখো (কার-ডেল্টা হিসাবের জন্য)।
        val prePending = pendingPreBase
        if (mode == Mode.BANGLA) {
            commitBangla(out, outIsConsonant, outIsPreBase)
        } else {
            ic.commitText(out, 1)
        }
        // v2.7.42 (1c-iii) — কমিটের পর মিরর আপডেট করো:
        // composing-এ গেলে (pendingPreBase ঝুলে থাকলে) মিরর
        // বাতিল — getTextBeforeCursor কম্পোজিং লেখা ধরে কিনা
        // অনিশ্চিত, তাই নিরাপদে বাতিল; নইলে ডেল্টা যোগ করো।
        if (pendingPreBase != null) {
            fieldTextMirror = null
        } else if (fieldTextMirror != null) {
            val delta = if (mode == Mode.BANGLA) {
                if (outIsPreBase) (prePending ?: "") + out
                else if (prePending != null) { if (outIsConsonant) out + prePending else prePending + out }
                else out
            } else out
            fieldTextMirror = (fieldTextMirror!! + delta).takeLast(500)
        }

        // v2.7.18 (৫) — কার-রো আপডেট: বাংলা letter মোডে
        // (shift OFF) ব্যঞ্জন টাইপের পর উপরের সারি সেই
        // ব্যঞ্জনের কার-রূপ হয়; স্বরবর্ণ/কার টাইপের পর সারি
        // আবার স্বরবর্ণে ফেরে। কার-সেলের ট্যাপও এখান দিয়েই
        // সারি ফেরায় (output কার-চিহ্ন, ব্যঞ্জন নয়)।
        if (mode == Mode.BANGLA && !effShift) {
            val karBase = karBaseForOutput(def)
            if (karBase != null) {
                karDismissedOnce = false
                if (karRowConsonant != karBase) {
                    karRowConsonant = karBase
                    requestKarRowRefresh()
                }
            } else if (karRowConsonant != null) {
                karRowConsonant = null
                requestKarRowRefresh()
            }
        }

        // যেকোনো অক্ষর বসলেই অটো-শিফটের suppression রিসেট —
        // পরের বাক্যের শুরুতে আবার অটো-শিফট চালু হবে।
        autoShiftSuppressed = false
        if (effShift && !capsLock) {
            shift = false
            // v2.7.8 (৫) — সারি নতুন করে বানালে (removeAllViews)
            // দ্রুত দ্বিতীয় ট্যাপ হারিয়ে যায় ('HI'-তে I ওঠে
            // না): ইংরেজিতে লেবেল জায়গাতেই বদলাও (v2.7.6-এর
            // HH/HI ফিক্সের ধারাবাহিকতা); বাংলায় Shift-সারি
            // আলাদা বলে rebuild-ই লাগে।
            if (mode == Mode.BANGLA) requestRowsRefresh() else refreshShiftVisual()
        }
        updateSuggestions()
    }

    private fun onSpecialKey(type: SpecialKey) {
        // v2.10.19 (3) — ডট ছাড়া যেকোনো স্পেশাল কি
        // অটো-স্পেসের ফ্ল্যাগ মুছে দেয় (DOT শাখা নিজে
        // ফ্ল্যাগ পড়ে, তাই সেটা এই নিয়মের বাইরে)।
        if (type != SpecialKey.DOT) suggestionSpacePending = false
        // v2.7.41 (1) — Mode বাটন: প্যানেল টগল — closeToolbarPanel()
        // (নিচে) মোড-প্যানেলও বন্ধ করে, তাই টগলের আগে এখানেই
        // ধরা হলো; নইলে খোলা প্যানেলে Mode চাপলে বন্ধ না হয়ে
        // আবার খুলত।
        if (type == SpecialKey.MODE) {
            dismissAltPopup()
            toggleModePanel()
            return
        }
        // v2.10.12 (11) — ইমোজি সার্চ: স্পেস/ডিলিট/এন্টার/ABC/
        // ডট কোয়েরিতেই কাজ করে, ফিল্ডে নয় (ABC = সার্চ বন্ধ;
        // ডট কোয়েরিতে যায় না — উপেক্ষা)।
        if (mode == Mode.EMOJI && emojiSearchActive) {
            when (type) {
                SpecialKey.SPACE -> {
                    if (emojiSearchQuery.isNotEmpty() && !emojiSearchQuery.endsWith(" ")) {
                        emojiSearchQuery += " "
                        keyFeedback()
                        refreshKeyboard()
                    }
                    return
                }
                SpecialKey.DELETE -> {
                    if (emojiSearchQuery.isNotEmpty()) {
                        emojiSearchQuery = emojiSearchQuery.dropLast(1)
                        if (!holdRepeatTick) keyFeedback()
                        refreshKeyboard()
                    }
                    return
                }
                SpecialKey.ENTER, SpecialKey.ABC -> {
                    emojiSearchActive = false
                    refreshKeyboard()
                    return
                }
                SpecialKey.DOT -> return
                else -> { }
            }
        }
        closeToolbarPanel()
        // v2.7.62 (2) — অ্যাকশন বাটনে খোলা প্যানেল বন্ধ:
        // Clipboard মোডে (আইকন ধূসর) Translate/
        // Rewrite/Tone/Copy/Paste/... চাপলে প্যানেল বন্ধ হয়ে
        // ধূসর যাবে (মুরাদ, ০৩:০২) — নইলে ধূসর আটকে থাকত।
        // মোড প্যানেলের কেসটা closeToolbarPanel()-ই সামলায়
        // (ফিক্স ৪: প্যানেল খোলা থাকলে রিফ্রেশ করে); এখানে
        // শুধু CLIPBOARD মোড বন্ধ করা হলো।
        // উইন্ডো/মোড-বদলের কি (SHIFT/LANG/SYMBOLS/ABC/EMOJI/
        // CLIPBOARD/PHRASES/MIC/MODE) এখানে পড়ে না।
        if (type == SpecialKey.GRAMMAR || type == SpecialKey.TONE ||
            type == SpecialKey.REWRITE || type == SpecialKey.ASKAI ||
            type == SpecialKey.TRANSLATE || type == SpecialKey.COPY ||
            type == SpecialKey.CUT || type == SpecialKey.PASTE ||
            type == SpecialKey.UNDO || type == SpecialKey.REDO ||
            type == SpecialKey.SELECT_ALL || type == SpecialKey.SETTINGS
        ) {
            if (mode == Mode.CLIPBOARD) {
                closePanelMode()
            }
        }
        dismissAltPopup()
        val ic = currentInputConnection
        // v2.10.12 (5/6) — কি-প্রেসের ফিডব্যাক (মাইক বাদ — তার
        // নিজের ভাইব্রেশন আছে; hold-repeat-এর tick-গুলোতেও নয়)।
        if (type != SpecialKey.MIC && !holdRepeatTick) keyFeedback()
        // v2.10.12 (10) — স্পেস ছাড়া যেকোনো কি ডাবল-স্পেসের
        // ধারাবাহিকতা ভাঙে।
        if (type != SpecialKey.SPACE) lastSpaceWasSingle = false
        // v2.7.18 — স্ট্রিপ নিয়ম: টুলবার ফেরে শুধু স্পেসে।
        if (type == SpecialKey.SPACE) stripTypingActive = false
        // v2.7.18 (৫) — কার-রো/বাতিল-ফ্ল্যাগ: স্পেস/ডট/
        // এন্টার/ডিলিট চাপলে কার-রো সরে যায় (এগুলো নিজে
        // সারি রিবিল্ড করে না, তাই এখানে রিফ্রেশ লাগে)।
        if (type == SpecialKey.SPACE || type == SpecialKey.DOT ||
            type == SpecialKey.ENTER || type == SpecialKey.DELETE
        ) {
            if (karRowConsonant != null || karDismissedOnce) {
                karRowConsonant = null
                karDismissedOnce = false
                requestKarRowRefresh()
            }
        }
        // v2.7.18 (৫) — শিফট/ভাষা/মোড-বদল নিজেই সারি
        // রিবিল্ড করে — কার-রো/বাতিল-ফ্ল্যাগ শুধু সাফ করলেই
        // হবে। মোড-বদলে (সিম্বল/ইমোজি/ক্লিপবোর্ড/
        // ABC) স্ট্রিপ-টাইপিং অবস্থাও সাফ হয় (ফিরে এলে
        // টুলবার দেখাবে) — শিফট/ভাষা বদলে স্ট্রিপ অক্ষত থাকে।
        if (type == SpecialKey.SHIFT || type == SpecialKey.LANG ||
            type == SpecialKey.SYMBOLS || type == SpecialKey.SYMBOLS_PAGE ||
            type == SpecialKey.ABC || type == SpecialKey.EMOJI ||
            type == SpecialKey.CLIPBOARD ||
            type == SpecialKey.PHRASES
        ) {
            karRowConsonant = null
            karDismissedOnce = false
            // v2.10.12 (11) — মোড বদলালে (শিফট ছাড়া) ইমোজি
            // সার্চও বন্ধ (কোয়েরিসহ মুছে)।
            if (type != SpecialKey.SHIFT) {
                emojiSearchActive = false
                emojiSearchQuery = ""
            }
        }
        if (type == SpecialKey.SYMBOLS || type == SpecialKey.SYMBOLS_PAGE ||
            type == SpecialKey.ABC || type == SpecialKey.EMOJI ||
            type == SpecialKey.CLIPBOARD ||
            type == SpecialKey.PHRASES
        ) {
            stripTypingActive = false
        }
        when (type) {
            SpecialKey.SHIFT -> {
                // v2.7.5 — ক্যাপস লক (Gboard-ধাঁচে): ৩৫০ms-এর
                // ভেতরে দ্বিতীয় ট্যাপ = ক্যাপস লক টগল (সব অক্ষর
                // বড় হাতের, শুধু Shift চাপলেই অফ); একক ট্যাপ =
                // শুধু পরের অক্ষর বড় হাতের (আগের মতো)। ক্যাপস
                // লক চালু থাকলে একক ট্যাপে সেটা বন্ধ হয়।
                val now = SystemClock.uptimeMillis()
                val doubleTap = now - lastShiftTapTime < 350L
                lastShiftTapTime = now
                if (doubleTap) {
                    capsLock = !capsLock
                    shift = false
                    autoShiftSuppressed = false
                } else if (capsLock) {
                    capsLock = false
                    shift = false
                } else if (autoShiftActive() && !shift) {
                    // v2.7.4 — অটো-শিফট চালু থাকলে (বাক্যের শুরু)
                    // Shift চাপা মানে সেটা অফ করা — মুরাদের ইচ্ছাই
                    // জিতবে; নইলে আগের মতো টগল।
                    autoShiftSuppressed = true
                } else {
                    shift = !shift
                }
                refreshKeyboard()
            }
            SpecialKey.DELETE -> {
                // v2.5.14 — undo snapshot শুধু প্রতি প্রেসে একবার
                // (hold-repeat-এর tick-গুলোতে নয়)।
                if (!holdRepeatTick) pushUndoSnapshot()
                if (pendingPreBase != null) {
                    pendingPreBase = null
                    ic?.finishComposingText()
                } else {
                    // v2.5.14 — সিলেকশন থাকলে পুরো সিলেক্ট করা
                    // লেখাটা একসাথে মুছে দাও: deleteSurroundingText
                    // সিলেকশন মোছে না, তাই commitText("", 1) দিয়ে
                    // মুছতে হয় (composing থাকলে আগে শেষ করে নাও)।
                    val selected = ic?.getSelectedText(0)?.toString()
                    if (!selected.isNullOrEmpty()) {
                        ic?.finishComposingText()
                        ic?.commitText("", 1)
                    } else {
                        ic?.deleteSurroundingText(1, 0)
                        // v2.7.42 (1c-iii) — মিরর থেকে এক অক্ষর কমাও।
                        if (ic != null && fieldTextMirror != null) fieldTextMirror = fieldTextMirror!!.dropLast(1)
                    }
                }
                // v2.7.4 — মুছে বাক্যের শুরুতে ফিরলে অটো-শিফট
                // আবার চালু হবে (suppression রিসেট)।
                autoShiftSuppressed = false
                // v2.7.23 (৬) — শব্দ মুছে খালি হলে স্ট্রিপ
                // মেনুতে ফেরে (স্পেসের মতো): WhatsApp সার্চে
                // শব্দ মুছে খালি করলেও স্ট্রিপ সাজেশনে আটকে
                // থাকত। শুধু DELETE-এই — "."-এর পর (ডিলিট
                // নয়) আগের মতোই সাজেশনে থাকে (v2.7.18)।
                if (currentWord().isEmpty()) stripTypingActive = false
                updateSuggestions()
            }
            SpecialKey.KAR_CANCEL -> dismissKarRow()
            SpecialKey.LANG -> {
                flushPending()
                mode = if (mode == Mode.BANGLA) Mode.ENGLISH else Mode.BANGLA
                lastLangMode = mode
                shift = false
                capsLock = false
                autoShiftSuppressed = false
                refreshKeyboard()
            }
            SpecialKey.SYMBOLS -> {
                flushPending()
                mode = Mode.SYMBOLS
                symbolsPage = 0
                shift = false
                capsLock = false
                autoShiftSuppressed = false
                toolbarPanelOpen = false
                refreshKeyboard()
            }
            SpecialKey.SYMBOLS_PAGE -> {
                // নম্বর প্যাড ↔ চিহ্নের পেজ।
                symbolsPage = 1 - symbolsPage
                refreshKeyboard()
            }
            SpecialKey.ABC -> {
                flushPending()
                mode = lastLangMode
                clipboardEditMode = false
                toolbarPanelOpen = false
                shift = false
                capsLock = false
                autoShiftSuppressed = false
                refreshKeyboard()
            }
            SpecialKey.EMOJI -> {
                // v2.10.9 (7) — টগল (Clipboard-এর মতো,
                // v2.7.62 (1)): ইমোজি খোলা থাকলে দ্বিতীয়
                // ট্যাপে বন্ধ হয়ে অক্ষরের কীবোর্ডে ফেরে
                // (closePanelMode: mode = lastLangMode);
                // বন্ধ থাকলে খোলে — টুলবারসহ।
                if (mode == Mode.EMOJI) {
                    flushPending()
                    closePanelMode()
                } else {
                    flushPending()
                    mode = Mode.EMOJI
                    modePanelOpen = false
                    toolbarPanelOpen = false
                    refreshKeyboard()
                }
            }
            SpecialKey.CLIPBOARD -> {
                // v2.7.62 (1) — টগল: Clipboard খোলা থাকলে
                // দ্বিতীয় ক্লিকে বন্ধ হবে (মোডের মতো — মুরাদ,
                // ০৩:০৬)। closePanelMode() মোড হোমে ফেরায় +
                // রিফ্রেশ করে (ধূসরও ওঠে)।
                if (mode == Mode.CLIPBOARD) {
                    flushPending()
                    closePanelMode()
                } else {
                    flushPending()
                    mode = Mode.CLIPBOARD
                    // v2.7.49 (2) — অটো-ক্লোজ: Mode প্যানেল বন্ধ।
                    modePanelOpen = false
                    toolbarPanelOpen = false
                    refreshKeyboard()
                }
            }
            SpecialKey.PHRASES -> {
                flushPending()
                mode = Mode.PHRASES
                toolbarPanelOpen = false
                refreshKeyboard()
            }
            SpecialKey.SPACE -> {
                flushPending()
                // v2.10.12 (10) — ডাবল-স্পেস → দাঁড়ি/পিরিয়ড + স্পেস:
                // আগের স্পেসের ৪০০ms-এর ভেতরে আরেক স্পেস চাপলে
                // আগের স্পেসটা মুছে "। "/"। " বসে (বাংলায় দাঁড়ি,
                // ইংরেজিতে পিরিয়ড); ধীরে চাপলে দুটো স্পেসই থাকে।
                val nowSpace = SystemClock.uptimeMillis()
                if (lastSpaceWasSingle && lastSpaceCommitMs > 0L &&
                    nowSpace - lastSpaceCommitMs < 400L
                ) {
                    lastSpaceCommitMs = 0L
                    lastSpaceWasSingle = false
                    pushUndoSnapshot()
                    ic?.deleteSurroundingText(1, 0)
                    val punct = if (mode == Mode.BANGLA) "। " else ". "
                    ic?.commitText(punct, 1)
                    if (ic != null && fieldTextMirror != null) {
                        fieldTextMirror = (fieldTextMirror!!.dropLast(1) + punct).takeLast(500)
                    }
                    updateSuggestions()
                } else {
                    // v2.7.13 (১) — শব্দ শেষ হলো: শেখো (ফ্রিকোয়েন্সি + bigram)।
                    learnCurrentWord()
                    pushUndoSnapshot()
                    ic?.commitText(" ", 1)
                    // v2.7.42 (1c-iii) — মিররে স্পেস যোগ করো।
                    if (ic != null && fieldTextMirror != null) fieldTextMirror = (fieldTextMirror!! + " ").takeLast(500)
                    lastSpaceCommitMs = nowSpace
                    lastSpaceWasSingle = true
                    updateSuggestions()
                }
            }
            SpecialKey.DOT -> {
                flushPending()
                // v2.7.13 (১) — শব্দ শেষ হলো: শেখো।
                learnCurrentWord()
                pushUndoSnapshot()
                // v2.10.19 (3) — সাজেশন ট্যাপের অটো-স্পেসের
                // পরে ডট/দাঁড়ি: ফ্ল্যাগ সেট থাকলে আর কার্সরের
                // আগের অক্ষর স্পেস হলে স্পেসটা মুছে চিহ্নটা
                // শব্দের গায়ে বসাও ("word." / "শব্দ।")।
                // ব্যবহারকারীর নিজের স্পেস মুছবে না — ফ্ল্যাগ
                // শুধু অটো-স্পেসেই সেট হয়।
                val mark = if (mode == Mode.BANGLA) "।" else "."
                if (suggestionSpacePending) {
                    val before = try {
                        ic?.getTextBeforeCursor(1, 0)?.toString()
                    } catch (_: Exception) {
                        null
                    }
                    if (before == " ") {
                        ic?.deleteSurroundingText(1, 0)
                        if (fieldTextMirror != null) fieldTextMirror = fieldTextMirror!!.dropLast(1)
                    }
                }
                suggestionSpacePending = false
                ic?.commitText(mark, 1)
                // v2.7.42 (1c-iii) — মিররে ডট/দাঁড়ি যোগ করো।
                if (ic != null && fieldTextMirror != null) fieldTextMirror = (fieldTextMirror!! + if (mode == Mode.BANGLA) "।" else ".").takeLast(500)
                updateSuggestions()
            }
            SpecialKey.ENTER -> {
                flushPending()
                // v2.7.13 (১) — শব্দ শেষ হলো: শেখো।
                learnCurrentWord()
                ic?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                ic?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                // v2.7.42 (1c-iii) — Enter-এর পর ফিল্ডের লেখা
                // এডিটর বদলায় (নতুন লাইন/সাবমিট) — মিরর বাতিল।
                fieldTextMirror = null
            }
            SpecialKey.MIC -> toggleVoiceTyping()
            // v2.7.41 (1) — MODE এখানে আসে না (ফাংশনের শুরুতে
            // ধরা হয় — toggleModePanel); when exhaustive রাখতে
            // শুধু এই শাখাটা আছে।
            SpecialKey.MODE -> { }
            SpecialKey.GRAMMAR -> runGrammarFix()
            SpecialKey.TONE -> runToneChange()
            SpecialKey.REWRITE -> runRewrite()
            SpecialKey.ASKAI -> runAskAi()
            SpecialKey.TRANSLATE -> runTranslate()
            SpecialKey.SETTINGS -> openSettings()
            SpecialKey.PASTE -> doPaste()
            SpecialKey.COPY -> doCopy()
            SpecialKey.CUT -> doCut()
            SpecialKey.UNDO -> doUndo()
            SpecialKey.REDO -> doRedo()
            SpecialKey.SELECT_ALL -> selectAllText()
            SpecialKey.ONE_HANDED -> toggleOneHanded()
        }
    }

    private fun flushPending() {
        val p = pendingPreBase
        if (p != null) {
            pendingPreBase = null
            currentInputConnection?.commitText(p, 1)
        }
    }

    /** Bengali consonants: ক–হ (U+0995–U+09B9) and ড়, ঢ়, য় (U+09DC–U+09DF). */
    private fun isBengaliConsonant(ch: Char): Boolean =
        (ch in '\u0995'..'\u09B9') || (ch in '\u09DC'..'\u09DF')

    /** v2.7.17 (২) — কার-রূপের জন্য ব্যঞ্জনবর্ণ: isBengaliConsonant-এর
     *  সেট + ৎ (স্পেকের rows 2–5-এর তালিকা অনুযায়ী); ং/ঃ-এর পরে
     *  কার বসে না বলে ওরা এই সেটে নেই। */
    private fun isKarBaseConsonant(ch: Char): Boolean =
        isBengaliConsonant(ch) || ch == '\u09CE'

    /** v2.7.17 (২) — পূর্ণ স্বরবর্ণ → তার কার-রূপ (Gboard-ধাঁচে)।
     *  অ-র কোনো কার নেই (null ফেরে → ব্যঞ্জনবর্ণের পরে অ চাপলে
     *  কিছুই বসবে না)। */
    private fun karForVowel(vowel: String): String? = when (vowel) {
        "আ" -> "া"
        "ই" -> "ি"
        "ঈ" -> "ী"
        "উ" -> "ু"
        "ঊ" -> "ূ"
        "ঋ" -> "ৃ"
        "এ" -> "ে"
        "ঐ" -> "ৈ"
        "ও" -> "ো"
        "ঔ" -> "ৌ"
        else -> null
    }

    /** v2.7.17 (২) — ফিল্ডের শেষ grapheme-টা কার-রূপের যোগ্য
     *  ব্যঞ্জনবর্ণ কি না: ড়/ঢ়/য় Layouts.kt-তে ড + নুকতা
     *  (U+09BC) হিসেবে থাকে, তাই শেষ অক্ষর নুকতা হলে তার
     *  আগেরটা দেখতে হয়। */
    private fun endsWithKarBaseConsonant(before: CharSequence?): Boolean {
        if (before.isNullOrEmpty()) return false
        val last = before[before.length - 1]
        if (last == '\u09BC' && before.length >= 2) {
            return isKarBaseConsonant(before[before.length - 2])
        }
        return isKarBaseConsonant(last)
    }

    /** v2.7.18 (৫) — কার-রো-র ১০ সেল: [খালি ব্যঞ্জন, ব্যঞ্জন+া,
     *  +ি, +ী, +ু, +ূ, +ে, +ৈ, +ো, +ৌ] — স্বরবর্ণের ক্রমে
     *  (অ আ ই ঈ উ ঊ এ ঐ ও ঔ)। প্রথম সেলটা KAR_CANCEL
     *  (খালি ব্যঞ্জন চাপলে কার-রো সরে যায়); বাকি ৯টা কার-সেল
     *  (label পুরো রূপ "কি", output শুধু কার "ি" — ি/ে/ৈ
     *  pre-base, commitBangla পথে বসে)। */
    private fun karRowDefs(consonant: String): List<UiKey> {
        val kars = listOf(
            "া" to false, "ি" to true, "ী" to false, "ু" to false,
            "ূ" to false, "ে" to true, "ৈ" to true, "ো" to false, "ৌ" to false
        )
        val cells = mutableListOf<UiKey>()
        cells.add(UiKey.Special(SpecialKey.KAR_CANCEL, consonant, 1.0f, textSizeSp = keyFontSizeSp))
        for ((kar, preBase) in kars) {
            cells.add(UiKey.Char(KeyDef(consonant + kar, kar, isPreBase = preBase)))
        }
        return cells
    }

    /** v2.7.18 (৫) — টাইপ করা কি-টা কার-রো খোলার মতো ব্যঞ্জন
     *  কিনা: একক কার-বেইজ ব্যঞ্জন (ড়/ঢ়/য় নুকতাসহ), বা
     *  shiftRow3-র ক্ষ (যুক্তাক্ষর; v2.7.19-এ row5 থেকে তোলা)। */
    private fun karBaseForOutput(def: KeyDef): String? {
        val out = def.output
        val base = out.removeSuffix("\u09BC")
        return when {
            base.length == 1 && isKarBaseConsonant(base[0]) -> out
            out == "ক্ষ" -> out
            else -> null
        }
    }

    /** v2.7.18 (৫) — কার-রো বাতিল: সারি আবার স্বরবর্ণে ফেরে;
     *  পরের একটা স্বরবর্ণ পূর্ণ বসবে (one-shot)। কার না
     *  থাকলে কিছু করে না। */
    private fun dismissKarRow() {
        if (karRowConsonant == null && !karDismissedOnce) return
        karRowConsonant = null
        karDismissedOnce = true
        requestKarRowRefresh()
    }

    /** v2.7.9 (১) — rebuild স্থগিত করা যায়: কোনো pointer
     *  ডাউন থাকলে ভিউ নতুন করে বানালে চলমান টাচের ভিউ
     *  নষ্ট হয়ে ট্যাপ হারায় — তাই সব pointer উঠলে তবে
     *  বানাবে (noteTouchUp থেকে চলে); না থাকলে এখনই। */
    private fun refreshKeyboard() {
        if (activeTouchPointers.isEmpty()) refreshKeyboardNow()
        else pendingKeyboardRefresh = true
    }

    private fun refreshKeyboardNow() {
        dismissAltPopup()
        stopHoldRepeat()
        // v2.10.16 (7) — rebuild-এর আগে সেটিংস নতুন করে পড়ো,
        // যাতে এক হাতের মোড টগল করলেই উচ্চতার ৮০% স্কেল
        // (loadSettings-এ) সঙ্গে সঙ্গে ধরে।
        loadSettings()
        setInputView(buildView())
        // v2.7.20 (4) — built view's fingerprint updated: the
        // fingerprint now includes mode, so a manual mode change
        // (e.g. ?123) followed by refresh must not cause another
        // rebuild on the next onStartInputView.
        lastBuiltLayoutFingerprint = currentLayoutFingerprint()
        updateSuggestions()
    }

    /** v2.10.12 (8) — এক হাতে চালানো টগল (স্ট্রিপের এক হাতের
     *  মোড আইকন): ফুল → ডানদিকে সরু (ডানহাতি), সরু → ফুল। পাশ
     *  বদল আর ফুল-উইডথে ফেরা পাশের স্ট্রিপের বাটনে (wrapOneHanded)। */
    private fun toggleOneHanded() {
        oneHandedSide = if (oneHandedSide == 0) 1 else 0
        refreshKeyboard()
    }

    private fun flipOneHandedSide() {
        if (oneHandedSide == 0) return
        oneHandedSide = -oneHandedSide
        refreshKeyboard()
    }

    private fun exitOneHanded() {
        if (oneHandedSide == 0) return
        oneHandedSide = 0
        refreshKeyboard()
    }

    /** v2.10.12 (8) — এক হাতে চালানো: পুরো কীবোর্ড-ভিউ
     *  (টুলবার + সারিসহ) স্ক্রিনের ৮০% চওড়ায় এক পাশে;
     *  বাকি ২০% ফাঁকা স্ট্রিপে পাশ-বদল ("⇄") আর ফুল-উইডথে
     *  ফেরার ("↔") বাটন। টুলবারের মেনু/মাইক অ্যাঙ্কর সরু
     *  ভিউয়ের ভেতরেই থাকে (buildView-এ effective width)। */
    private fun wrapOneHanded(root: LinearLayout): View {
        if (oneHandedSide == 0) return root
        val sideStrip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(bgColor())
        }
        val flipButton = Button(this).apply {
            text = "⇄"
            textSize = 20f
            isAllCaps = false
            minimumHeight = 0
            setTextColor(textColor())
            background = toolbarRippleBg()
            setPadding(dp(4), dp(10), dp(4), dp(10))
            setOnClickListener { flipOneHandedSide() }
        }
        val expandButton = Button(this).apply {
            text = "↔"
            textSize = 20f
            isAllCaps = false
            minimumHeight = 0
            setTextColor(textColor())
            background = toolbarRippleBg()
            setPadding(dp(4), dp(10), dp(4), dp(10))
            setOnClickListener { exitOneHanded() }
        }
        sideStrip.addView(
            flipButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        sideStrip.addView(
            expandButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(bgColor())
        }
        val rootLp = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f
        )
        val stripLp = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.MATCH_PARENT, 0.2f
        )
        if (oneHandedSide < 0) {
            container.addView(root, rootLp)
            container.addView(sideStrip, stripLp)
        } else {
            container.addView(sideStrip, stripLp)
            container.addView(root, rootLp)
        }
        return container
    }

    /**
     * v2.2 — ⚙️ settings icon in the toolbar. Opens the NexaKeyboard
     * Settings screen (MainActivity) straight from the keyboard, so
     * Murad never has to leave the app he is typing in and open
     * NexaKeyboard from the launcher. A service is not an activity,
     * so the Intent needs FLAG_ACTIVITY_NEW_TASK. Any pending
     * pre-base sign is committed first, so nothing typed is lost.
     */
    private fun openSettings() {
        flushPending()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // v2.10.16 (4) — স্ট্রিপের মেনু থেকে Settings চাপলে
            // সরাসরি অ্যাপের Settings ট্যাবে যাবে (হোমে নয়)।
            putExtra("open_tab", "settings")
        }
        startActivity(intent)
    }

    // ---------- Paste / clipboard ----------

    private fun doPaste() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.getItemAt(0)?.text?.toString()
        if (text.isNullOrEmpty()) {
            toast("Clipboard is empty")
            return
        }
        pushUndoSnapshot()
        currentInputConnection?.commitText(text, 1)
        SettingsStore.addClipboardItem(this, text)
        // v2.5.14 — টুলবারের 📥 দিয়ে পেস্ট করলেও চিপে আর দেখাবে না।
        lastPastedClipboardText = text
        clipboardChipDirty = true
        updateSuggestions()
    }

    /** v2.7.40 (2) — Copy: সিলেকশন থাকলে সিলেক্ট করা অংশ,
     *  না থাকলে ফিল্ডের পুরো লেখা (Copy All); ফিল্ড খালি
     *  থাকলে কপি করার কিছু নেই। ক্লিপবোর্ডে বসানো হয় —
     *  clipboardListener নিজে থেকে চিপ + হিস্ট্রি আপডেট
     *  করে। নোটিশ: উপরের ব্যানারে (toast), সাজেশন বারে নয়। */
    private fun doCopy() {
        val target = readCopyCutTarget()
        if (target == null) {
            toast("কপি করার মতো কিছু নেই")
            return
        }
        copyToClipboard(target.text)
        toast("কপি করা হয়েছে")
    }

    /** v2.7.40 (2) — Cut: সিলেকশন থাকলে সিলেক্ট করা অংশ
     *  কপি করে মুছে ফেলো; না থাকলে ফিল্ডের পুরো লেখা কপি
     *  করে এক ক্লিকে মুছে ফেলো (Cut All — Select All +
     *  Backspace লাগে না)। মোছার আগে undo-স্ন্যাপশট, যাতে
     *  Undo-তে ফেরানো যায়। ফিল্ড খালি থাকলে কাট করার
     *  কিছু নেই। নোটিশ: উপরের ব্যানারে (toast)। */
    private fun doCut() {
        val target = readCopyCutTarget()
        if (target == null) {
            toast("কাট করার মতো কিছু নেই")
            return
        }
        pushUndoSnapshot()
        copyToClipboard(target.text)
        val ic = currentInputConnection
        if (target.isWholeField) {
            // পুরো ফিল্ড: সিলেকশন না করে সরাসরি মোছো (কিছু
            // ফিল্ডে setSelection কাজ করে না) — পড়া লেখার
            // দৈর্ঘ্য দিয়েই মোছো।
            val before = ic?.getTextBeforeCursor(100000, 0)?.length ?: 0
            val after = ic?.getTextAfterCursor(100000, 0)?.length ?: 0
            ic?.deleteSurroundingText(before, after)
        } else {
            // সিলেকশন: খালি কমিট করলেই সিলেকশন মুছে যায়।
            ic?.commitText("", 1)
        }
        toast("কাট করা হয়েছে")
        updateSuggestions()
    }

    /** v2.7.40 (2) — ক্লিপবোর্ডে লেখা বসাও (Copy/Cut-এর
     *  ভাগ করা অংশ)। */
    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("NexaKeyboard", text))
    }

    /** v2.7.40 (2) — ফিল্ড থেকে Copy/Cut-এর লক্ষ্য পড়ো:
     *  সিলেকশন → সেটাই; না থাকলে পুরো ফিল্ড; ফিল্ড খালি
     *  থাকলে null। সিদ্ধান্তটা pure copyCutTarget()-এ। */
    private fun readCopyCutTarget(): CopyCutTarget? {
        val ic = currentInputConnection ?: return null
        val selected = try { ic.getSelectedText(0)?.toString() } catch (e: Exception) { null }
        val before = try { ic.getTextBeforeCursor(100000, 0)?.toString() ?: "" } catch (e: Exception) { "" }
        val after = try { ic.getTextAfterCursor(100000, 0)?.toString() ?: "" } catch (e: Exception) { "" }
        return copyCutTarget(selected, before, after)
    }

    // ---------- Voice typing ----------

    /**
     * v2.4 — no-beep voice typing: the recognizer service plays a
     * short beep when listening starts (and some builds beep again
     * while listening). Mute the streams it uses before
     * startListening() and unmute as soon as the session ends, so
     * voice typing is silent. Muting is restored in onResults,
     * onError, the startListening catch, and onDestroy — the phone's
     * normal sound is never left muted.
     */
    private fun setVoiceBeepsMuted(muted: Boolean) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamMute(AudioManager.STREAM_MUSIC, muted)
            am.setStreamMute(AudioManager.STREAM_NOTIFICATION, muted)
            am.setStreamMute(AudioManager.STREAM_SYSTEM, muted)
        } catch (e: Exception) {
            // Muting is best-effort only; never break voice typing.
        }
    }

    /**
     * v2.5.7 — একটানা ভয়েস টাইপিং (টগল মাইক): মাইক বাটনে একবার
     * চাপলে রেকর্ড শুরু, আবার চাপলে রেকর্ড থামে + ফাইল
     * প্রসেসিং ("লেখা হচ্ছে") শুরু। v2.7.58 — ফাইল-ভিত্তিক:
     * ২য় চাপ অবশ্যই প্রসেসিং-এ যাবে, ক্যানসেল/টুলবারে নয়
     * (v2.7.57-এর টগল বাগ); প্রসেসিং চলাকালীন মাইক চাপ
     * উপেক্ষা হয়। শোনার পুরো সেশন জুড়ে বিপ মিউট থাকে;
     * শুধু চূড়ান্তভাবে থামলেই মিউট খোলে।
     */
    private fun toggleVoiceTyping() {
        // v2.7.7 (৯) — মাইক চাপলে (শোনা শুরু/থামা — দুই
        // চাপেই) ছোট একটা ভাইব্রেশন।
        vibrateMic()
        // v2.7.58 — প্রসেসিং চলছে (২য় চাপের পর): আর চাপলে
        // কিছু নয় — ২য় চাপই প্রসেসিং শুরু করেছে।
        if (voiceFileProcessing) return
        if (isVoiceListening) stopVoiceTyping() else startVoiceTyping()
    }

    /** v2.7.7 (৯) — মাইকের ভাইব্রেশন (~৫০ms): Vibrator
     *  সার্ভিস দিয়ে — ফোনের হ্যাপটিক সেটিং বন্ধ থাকলেও
     *  এটা ভাইব্রেট করে (performHapticFeedback নয়)। */
    private fun vibrateMic() {
        try {
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator ?: return
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                vib.vibrate(android.os.VibrationEffect.createOneShot(50, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(50)
            }
        } catch (e: Exception) {
        }
    }

    /** v2.10.12 (5) — কি-চাপের ভাইব্রেশন (মাইক বাদ — তার
     *  নিজের vibrateMic() আগের মতোই): light ~18ms,
     *  medium ~40ms, off = কিছু নয়। */
    private fun vibrateKeyOnce(ms: Long) {
        try {
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator ?: return
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                vib.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(ms)
            }
        } catch (e: Exception) {
        }
    }

    /** v2.10.15 — কি-চাপের শব্দ (পিকার): SoundPool + res/raw-এর
     *  ৪টা নরম শব্দ (soft / gentle / typewriter / pop)। বাছা শব্দ
     *  SettingsStore.keypressSoundStyle থেকে পড়া হয় (ডিফল্ট "off"
     *  = কোনো শব্দ নয়); স্টাইল বদলালে পরের চাপ থেকে নতুন শব্দ বাজে
     *  (লোড হওয়া স্টাইল মনে রাখা হয়, মিললে আবার লোড হয় না)।
     *  v2.10.14-এর key_click.wav পুরো বাদ — মুরাদ: বিকট শোনাতো।
     *  ভলিউম পূর্ণ (১.০) — শব্দগুলো নিজেই নরম করে বানানো (পিক
     *  ০.১৮–০.৩২), তাই জোরে বাজে না। */
    private var keySoundPool: SoundPool? = null
    private var keySoundId: Int = 0
    private var keySoundLoaded: Boolean = false
    private var keySoundLoadedStyle: String? = null

    private fun keySoundResId(style: String): Int = when (style) {
        "soft" -> R.raw.key_soft
        "gentle" -> R.raw.key_gentle
        "typewriter" -> R.raw.key_typewriter
        "pop" -> R.raw.key_pop
        else -> 0
    }

    private fun playKeypressSound() {
        try {
            val style = SettingsStore.keypressSoundStyle(this)
            val resId = keySoundResId(style)
            if (resId == 0) return
            var pool = keySoundPool
            if (pool == null || keySoundLoadedStyle != style) {
                pool?.release()
                keySoundLoaded = false
                pool = SoundPool.Builder()
                    .setMaxStreams(4)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .build()
                pool.setOnLoadCompleteListener { _, sampleId, status ->
                    if (sampleId == keySoundId && status == 0) keySoundLoaded = true
                }
                keySoundPool = pool
                keySoundLoadedStyle = style
                keySoundId = pool.load(this, resId, 1)
            }
            if (keySoundLoaded && keySoundId != 0) {
                pool?.play(keySoundId, 1.0f, 1.0f, 1, 0, 1.0f)
            }
        } catch (e: Exception) {
        }
    }

    /** v2.10.12 (5/6) — কি-প্রেসের ফিডব্যাক: ভাইব্রেশন
     *  (vibration_mode — ডিফল্ট light) + কি-চাপের শব্দ
     *  (keypress_sound_style — ডিফল্ট "off")। মাইকের পথে ডাকা হয়
     *  না (toggleVoiceTyping → vibrateMic)।
     *  v2.10.15 — শব্দ এখন পিকার থেকে (soft / gentle /
     *  typewriter / pop); key_click.wav পুরো বাদ। */
    private fun keyFeedback() {
        when (SettingsStore.vibrationMode(this)) {
            "off" -> { }
            "medium" -> vibrateKeyOnce(40)
            else -> vibrateKeyOnce(18)
        }
        if (SettingsStore.isKeypressSoundEnabled(this)) {
            playKeypressSound()
        }
    }

    /** v2.10.12 (7) — লং-প্রেসের সময় (Settings থেকে,
     *  চাপের মুহূর্তে পড়া — বদলালেই সাথে সাথে কার্যকর):
     *  short 250ms / medium 400ms / long 650ms। */
    private fun longPressDelayMs(): Long = SettingsStore.longPressDelayMs(this)

    /** v2.7.58 — ভয়েস টাইপিং থামানো: ফাইল-ভিত্তিক পথ
     *  (stopFileVoiceTyping) — রেকর্ড থামিয়ে পুরো ফাইল
     *  Gemini-কে পাঠানো হয়, তারপর আগের মতোই
     *  commitVoiceBuffer-এ refine হয়ে বসে। */
    private fun stopVoiceTyping() {
        stopFileVoiceTyping()
    }

    /** v2.7.54 (P5) — ভয়েস ডায়াগনস্টিক লগ (লোকাল ফাইল, UI নয়):
     *  প্রতি সেগমেন্টে শুরু/ready/partial/final/error, ভাষা-সুইচ,
     *  Gemini in/out শব্দ-সংখ্যা — ফোনে যাচাইয়ের জন্য। ফাইল বড়
     *  হলে (২০০KB+) নতুন করে শুরু হয়। */
    private fun voiceDiag(msg: String) {
        try {
            val f = java.io.File(filesDir, "voice-diag.log")
            if (f.exists() && f.length() > 200_000) f.delete()
            val ts = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
            f.appendText("$ts $msg\n")
        } catch (e: Exception) {
        }
    }

    /** v2.7.54 (P4) — শব্দ-সংখ্যা (স্পেসে ভাগ করে, খালি বাদ)। */
    private fun countWords(text: String): Int =
        text.trim().split("\\s+".toRegex()).count { it.isNotEmpty() }

    /** v2.9.11 — refined লেখায় কাঁচা লেখার চেয়ে একটা শব্দও
     *  কমলে সত্যি (তখন refined বাদ দিয়ে কাঁচা লেখাই বসবে)।
     *  আগের ১৫% গার্ড ছোট লেখায় ১–৩ শব্দের ক্ষতি ধরে না
     *  (৩/৫৬=৫.৪% < ১৫% — v2.9.10-এর লগে ৬ সেশনের ৩টায়
     *  ক্ষতি); মুরাদের মান ১০/১০ — শব্দ না হারানোই
     *  অগ্রাধিকার, ফিলার থাকা ক্ষতির চেয়ে ভালো। */
    private fun voiceRefinedTooShort(raw: String, refined: String): Boolean {
        val rawWords = countWords(raw)
        if (rawWords == 0) return false
        return countWords(refined) < rawWords
    }

    // v2.7.13 (৩) — micButtonBg()/menuButtonBg() তোলা:
    // মাইক আর ☰-র গোল ব্যাকগ্রাউন্ড আর নেই (মুরাদ ১৭:৪০) —
    // দুটো বাটনই এখন অন্য টুলবার আইকনের মতো ট্রান্সপারেন্ট।

    /** টুলবারের মাইক আইকন: শুনতে থাকলে লাল tint, না শুনলে
     *  নরমাল ধূসর tint (v2.5.16 — WhatsApp-ধাঁচের vector
     *  আইকন, 🎤/🔴 emoji নয়)।
     *  v2.10.26 — প্রসেসিংয়ে (micAnimState 2, "লেখা হচ্ছে")
     *  মাইক আইকনের বদলে মোটা স্পিনার ঘোরে (মুরাদের
     *  নির্দেশ): রং থিমের textColor — আগে এই অবস্থায়
     *  মাইকের tint যেটা হতো, তাই লাইট থিমেও দেখা যায়।
     *  এই ফাংশনই একমাত্র জায়গা যেখানে আইকন/স্পিনার বাছাই
     *  হয়, তাই টুলবার রিবিল্ডেও প্রসেসিং অবস্থায় স্পিনারই
     *  থাকে; অবস্থা বদলালে মাইক আইকন ফিরে আসে আর
     *  স্পিনার থামে। */
    private fun updateMicIcon() {
        val view = micButtonView ?: return
        if (micAnimState == 2) {
            // v2.10.27 — স্পিনার টুলবারের অন্য আইকনের সমান
            // আকারে (toolbarIconSizeDp, সাধারণত ১৮–২১dp;
            // আগে ২৬dp — পাশের আইকনের চেয়ে বড় দেখাত,
            // মুরাদ ১১ ডিসেম্বর ২০২৬)। stroke ৩dp — ছোট
            // আকারেও মোটা ভাব থাকে। কি-সাইজ বদলালে ক্যাশ
            // করা স্পিনারের আকার মিলবে না, তখন নতুন বানাও।
            val spinnerSize = dp(toolbarIconSizeDp())
            val cached = micSpinner
            val spinner = if (cached != null && cached.intrinsicWidth == spinnerSize) cached
                else ThickSpinnerDrawable(spinnerSize, dp(3).toFloat(), textColor())
                    .also { micSpinner = it }
            spinner.color = textColor()
            if (view.drawable !== spinner) view.setImageDrawable(spinner)
            view.clearColorFilter()
            if (!spinner.isRunning) spinner.start()
        } else {
            micSpinner?.stop()
            if (view.drawable === micSpinner) {
                view.setImageResource(R.drawable.ic_mic_big)
            }
            view.setColorFilter(
                if (isVoiceListening) Color.parseColor("#FF3B30") else textColor()
            )
        }
    }

    /** v2.7.5 — ভয়েস ক্যান্সেল: রেকর্ডিং থামাও, জমানো ভয়েস
     *  বাফার মুছে ফেলো, কিছুই লেখা বসবে না। Gemini "লিখছে"
     *  পর্যায়ে থাকলেও (উত্তর আসার আগে) ক্যান্সেল করলে ওই
     *  উত্তরের লেখা আর বসবে না (সেশন নম্বর বাড়িয়ে দাও)।
     *  মাইক বাটন চাপা = থামা + লেখা বসা (আগের মতোই) —
     *  ক্যান্সেল = মাইক চেপে ধরা (লং-প্রেস, v2.7.6)। */
    private fun cancelVoiceTyping() {
        // v2.7.58 — ক্যান্সেল: চলতি রেকর্ড/প্রসেসিং থাকলে
        // সেটা বাতিল — ক্যান্সেল মানেই সাথে সাথে থামা,
        // কমিট ছাড়াই (আগের মতোই)।
        voiceStopping = false
        voiceFileProcessing = false
        // v2.7.8 (৮) — ক্যান্সেল করলে "কোন ভয়েস ইনপুট
        // পাওয়া যায়নি" লেখাটাও সাথে সাথে সরে যাবে।
        clearVoiceNoInput()
        // v2.7.9 (৬) — ক্যান্সেল: নীরব-শেষের মেসেজ আর আসবে না।
        voiceNoInputAllowed = false
        if (!isVoiceListening && micAnimState == 0) return
        // চলতি Gemini উত্তরের লেখা যাতে আর না বসে।
        voiceCommitSession++
        // জমানো কথা মুছে ফেলো — কিছুই বসবে না।
        voiceSegments.clear()
        // রেকর্ডিং/শোনা থামাও — কমিট ছাড়াই।
        voiceFileRecorder?.cancel()
        voiceFileRecorder = null
        // v2.9.6 — প্রিভিউ recognizer-ও থামাও (আর কিছু বসবে না)।
        stopVoicePreview()
        voicePreviewText = null
        voiceFileHandler.removeCallbacks(voiceChunkPollRunnable)
        // v2.9.0 — Live সেশন থাকলে সাথে সাথে থামাও (কোনো
        // কলব্যাক আসবে না — cancel-এ listener null হয়)।
        // থামার অপেক্ষায় থাকা থ্রেড থাকলে ল্যাচ খুলে দাও।
        liveVoice?.cancel()
        liveVoice = null
        liveVoiceActive = false
        liveVoiceFailed = false
        liveReadySeen = false
        voiceLiveText = null
        liveFailReason = null
        liveStopCompleted = true
        liveStopLatch?.countDown()
        liveStopLatch = null
        isVoiceListening = false
        setVoiceBeepsMuted(false)
        updateMicIcon()
        stopMicAnimation()
        // v2.7.38 (4) — ক্যানসেলের মেসেজ উপরের ব্যানারে নয়,
        // সাজেশন বারের সেন্টারে (মুরাদ, ৪ ডিসেম্বর ১২:২২)।
        showStripVoiceMessage("বাতিল করা হয়েছে")
    }

    /** v2.7.3 — মাইক বাটনের অ্যানিমেশন, সাজেশন বারের
     *  "Listening…"/"Writing…" লেখার বদলে: শোনার সময়
     *  লাল মাইক ধীরে পালস করে (বড়-ছোট হয়) — অপরিবর্তিত।
     *  লেখার/প্রসেসিংয়ের সময় v2.10.26 থেকে ধূসর পালসের
     *  বদলে মোটা স্পিনার (startMicAnimationWriting দেখো)।
     *  থামলে বন্ধ হয়ে বাটন আগের মতো স্থির থাকে। */
    private fun startMicAnimationListening() {
        if (micAnimState == 1 && micAnimator != null) return
        micAnimState = 1
        val view = micButtonView ?: return
        stopMicAnimatorOnly()
        // v2.10.26 — প্রসেসিং স্পিনার থেকে এলে মাইক আইকন
        // ফেরাও (updateMicIcon অবস্থা দেখে বাছে); শোনার
        // লাল পালস আগের মতোই অপরিবর্তিত।
        updateMicIcon()
        micAnimator = ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat("scaleX", 1f, 1.3f, 1f),
            PropertyValuesHolder.ofFloat("scaleY", 1f, 1.3f, 1f)
        ).apply {
            duration = 900
            repeatCount = ObjectAnimator.INFINITE
            start()
        }
        updateStripState()
    }

    // v2.10.26 — লেখার/প্রসেসিংয়ের সময় সাদা/ধূসর মাইক
    // পালসের বদলে মাইকের জায়গায় মোটা স্পিনার ঘোরে
    // (মুরাদের নির্দেশ ১১ ডিসেম্বর ২০২৬ — দেখলেই বোঝা
    // যাবে প্রসেস চলছে)। পালস অ্যানিমেটর আর নয়;
    // updateMicIcon() micAnimState==2 দেখে স্পিনার বসায়
    // + চালায়। রিবিল্ডেও এই ফাংশনই চলে, তাই নতুন
    // ভিউতেও স্পিনার ফিরে আসে। আচরণ অপরিবর্তিত:
    // প্রসেসিংয়ে মাইক চাপ উপেক্ষা হয়
    // (toggleVoiceTyping-এর voiceFileProcessing গার্ড),
    // ক্যানসেল শুধু ✕/Back-এ।
    private fun startMicAnimationWriting() {
        micAnimState = 2
        if (micButtonView == null) return
        stopMicAnimatorOnly()
        updateMicIcon()
        updateStripState()
    }

    private fun stopMicAnimatorOnly() {
        micAnimator?.cancel()
        micAnimator = null
        micButtonView?.apply { scaleX = 1f; scaleY = 1f; rotation = 0f }
    }

    /** অ্যানিমেশন বন্ধ + বাটন স্থির + সাজেশন বার রিফ্রেশ
     *  (আগে স্ট্যাটাস মোছার সময় এই রিফ্রেশটাই হতো)। */
    private fun stopMicAnimation() {
        micAnimState = 0
        stopMicAnimatorOnly()
        // v2.7.37 (9) — শেষ অবস্থা স্পষ্ট: স্থির + ধূসর।
        updateMicIcon()
        updateSuggestions()
    }

    /** v2.7.4 — AI বাটনের busy ইন্ডিকেটর: Rewrite/Ask AI/Grammar/
     *  Tone (Refine) চাপার পর Gemini উত্তর দিতে কয়েক সেকেন্ড নেয় —
     *  সেই সময় বাটনটাই পালস করে (scale ১.০↔১.২, ৭০০ms), যাতে
     *  বোঝা যায় কাজ চলছে। বাটন টুলবারে না থাকলে (লুকানো) কিছুই
     *  হয় না। উত্তর আসলে বা ব্যর্থ হলে stopAiBusy() থামায়। */
    private fun startAiBusy(key: SpecialKey) {
        val item = when (key) {
            SpecialKey.GRAMMAR -> "grammar"
            SpecialKey.TONE -> "tone"
            SpecialKey.REWRITE -> "rewrite"
            SpecialKey.ASKAI -> "askai"
            SpecialKey.TRANSLATE -> "translate"
            else -> return
        }
        val view = toolbarButtonViews[item] ?: return
        aiBusyKey = key
        stopAiBusyAnimatorOnly()
        aiBusyAnimator = ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat("scaleX", 1f, 1.2f, 1f),
            PropertyValuesHolder.ofFloat("scaleY", 1f, 1.2f, 1f)
        ).apply {
            duration = 700
            repeatCount = ObjectAnimator.INFINITE
            start()
        }
    }

    private fun stopAiBusyAnimatorOnly() {
        aiBusyAnimator?.cancel()
        aiBusyAnimator = null
        aiBusyKey?.let { key ->
            val item = when (key) {
                SpecialKey.GRAMMAR -> "grammar"
                SpecialKey.TONE -> "tone"
                SpecialKey.REWRITE -> "rewrite"
                SpecialKey.ASKAI -> "askai"
                SpecialKey.TRANSLATE -> "translate"
                else -> null
            }
            item?.let { toolbarButtonViews[it]?.apply { scaleX = 1f; scaleY = 1f } }
        }
    }

    /** AI বাটনের busy অ্যানিমেশন বন্ধ + বাটন স্থির। সফল আর
     *  ব্যর্থ — দুই পথেই ডাকা হয়। */
    private fun stopAiBusy() {
        stopAiBusyAnimatorOnly()
        aiBusyKey = null
    }

    /**
     * v2.7.58 — ভয়েস টাইপিং শুরু (ডিসপ্যাচার): ফাইল-ভিত্তিক —
     * মাইক থেকে সরাসরি অডিও ফাইলে রেকর্ড করা হয় (Live
     * স্ট্রিম নেই, SpeechRecognizer নেই)। শোনা = ফাইল
     * ট্রান্সক্রিপশন (Gemini REST), গোছানো = শুধু Gemini
     * (তিন মোডের প্রম্পট আগের মতোই)।
     * v2.9.0 — ফাইলের পাশাপাশি Gemini Live স্ট্রিমও চলে
     * (বলার সময়ই লেখা); Live ফেল করলে ফাইল-পথ ফলব্যাক।
     */
    private fun startVoiceTyping() {
        // v2.10.0 — প্রিমিয়াম গেট (শুধু এন্ট্রি চেক; ভয়েসের
        // ভেতরের লজিক অপরিবর্তিত — v2.9.14 ফ্রোজেন)।
        if (!requirePremiumAi()) return
        // v2.4 — BUG FIX: RECORD_AUDIO was declared in the manifest
        // but NEVER requested at runtime, so the mic "failed on
        // click". A service cannot request a permission itself, so
        // check first — and if it is missing, tell the user plainly
        // and open Settings where he can grant it.
        if (ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            toast("Microphone permission not granted — open the NexaKeyboard app and allow it")
            openSettings()
            return
        }
        // v2.7.8 (৮) — নতুন সেশন: আগের "কোন ভয়েস ইনপুট
        // পাওয়া যায়নি" লেখা থাকলে সরিয়ে ফেলো।
        clearVoiceNoInput()
        // v2.7.9 (৬) — মাইক চাপা হয়েছে: এই সেশন নীরবে
        // শেষ হলে "কোন ভয়েস ইনপুট পাওয়া যায়নি" দেখানো যাবে।
        voiceNoInputAllowed = true
        startFileVoiceTyping()
    }

    /** v2.7.58 — ফাইল-ভিত্তিক ভয়েস রেকর্ড শুরু: মাইক থেকে
     *  সরাসরি অডিও ফাইলে জমে (VoiceFileRecorder); ফাইলই
     *  সত্যের উৎস। v2.9.0 — ফাইলের পাশাপাশি Gemini Live
     *  সেশনও চলে (startLiveVoice): বলার সময়ই লেখা আসে;
     *  Live ফেল করলে ফাইল-পথ ফলব্যাক। v2.9.7 — কী না
     *  থাকলেও রেকর্ড চলে — প্রিভিউ স্ট্রিপে দেখায়; কিন্তু
     *  কমিটের উৎস (Live/ফাইল) দুটোই কী চায় বলে বক্সে
     *  কিছু বসবে না। */
    private fun startFileVoiceTyping() {
        voiceStopping = false
        voiceFileProcessing = false
        clearVoiceNoInput()
        voiceNoInputAllowed = true
        voiceSegments.clear()
        // v2.8.9 (6c/6e) — নতুন সেশন: চাঙ্কের অবস্থা আর
        // ধাপের লেখা সাফ।
        voiceChunkTexts.clear()
        voiceChunkSentBytes = 0
        voiceChunkFailed = false
        // কী (active প্রথম, তারপর বাকি) — ফাইল
        // ট্রান্সক্রিপশনের failover-এর জন্য (429-এ)।
        // v2.9.7 — কী না থাকলেও ভয়েস চলবে: recognizer-
        // প্রিভিউ স্ট্রিপে দেখাবে (শুধু দেখা) — কিন্তু
        // কমিটের উৎস নেই বলে কী ছাড়া বক্সে কিছু বসবে না
        // (Live/ফাইল re-hear দুটোই কী চায়)।
        val entries = SettingsStore.apiKeys(this)
        val keys = (entries.filter { it.active } + entries.filter { !it.active })
            .map { it.key }.filter { it.isNotBlank() }
        val recorder = VoiceFileRecorder(filesDir) { msg -> voiceDiag(msg) }
        voiceFileRecorder = recorder
        // v2.9.6 — একই PCM চাঙ্ক Live-এ (feedPcm) আর প্রিভিউ
        // recognizer-এ (DraftRecognizer) — SVW-র মতো এক অডিও,
        // তিন জায়গা (Live + প্রিভিউ + ফাইল)। start()-এর
        // আগেই বসাও, যাতে প্রথম চাঙ্কটাও হারায় না।
        voiceFileRecorder?.onChunk = { chunk ->
            liveVoice?.feedPcm(chunk)
            draftRecognizer?.feedPcm(chunk)
        }
        if (!recorder.start()) {
            toast("Microphone not found — check the mic")
            voiceFileRecorder = null
            return
        }
        isVoiceListening = true
        setVoiceBeepsMuted(true)
        startMicAnimationListening()
        updateMicIcon()
        voiceDiag("FILE voice record start")
        // v2.9.6 — on-device প্রিভিউ শুরু (Live-এর আগে — বলার
        // সময়ই স্ট্রিপে লেখা উঠবে, সার্ভারের অপেক্ষা নেই)।
        startVoicePreview()
        // v2.9.0 — Live সেশন শুরু (ফাইলের পাশাপাশি): বলার
        // সময়ই লেখা আসবে। কী না থাকলে Live শুরু হয় না —
        // প্রিভিউ শুধু দেখাবে, কমিট হবে না। Live না উঠলে
        // ফাইল-পথই চলবে।
        if (keys.isNotEmpty()) startLiveVoice(keys)
        // v2.8.9 (6c) — রেকর্ড চলাকালীন চাঙ্ক-পোল শুরু।
        // v2.9.3 — Live চলাকালীনও চলে (গেট তোলা): Live
        // ফেল করলে থামার সময় চাঙ্ক তৈরি থাকে, পুরো ফাইল
        // একবারে পাঠাতে হয় না। চাঙ্ক-পোল স্ট্রিপ/Live
        // ছোঁয় না — শুধু ফাইলের কাজ এগিয়ে রাখে।
        voiceFileHandler.postDelayed(voiceChunkPollRunnable, 5000)
    }

    /** v2.9.0 — Live সেশন শুরু: রেকর্ডারের প্রতি চাঙ্ক Live-এ
     *  যাবে (feedPcm); আংশিক/চূড়ান্ত লেখা লিসনারে আসবে।
     *  Live-এর লেখা শুধু Live সফল হলেই বসে — ফেল করলে
     *  ফাইল-পথ ফলব্যাক (চাঙ্ক-পোল আবার শুরু হয়)। */
    private fun startLiveVoice(keys: List<String>) {
        // v2.9.6 — আগের সেশনের Live orphan থাকলে (কানেক্টে
        // আটকে থাকা) সেটা থামাও — নইলে তার late কলব্যাক
        // নতুন সেশনের অবস্থা নষ্ট করত।
        liveVoice?.cancel()
        liveVoice = null
        liveVoiceFailed = false
        liveReadySeen = false
        liveStopCompleted = false
        liveStopLatch = null
        liveStopResult = null
        liveStopFailed = false
        voiceLiveText = null
        liveFailReason = null
        val live = GeminiLiveVoice(
            postToMain = { r -> voiceFileHandler.post(r) },
            diag = { msg -> voiceDiag(msg) }
        )
        liveVoice = live
        liveVoiceActive = true
        val languageTag = try { SettingsStore.voiceLastLanguage(this) } catch (e: Exception) { "bn-BD" }
        live.start(keys, languageTag, object : GeminiLiveVoice.Listener {
            override fun onReady() {
                liveReadySeen = true
                // v2.9.4 — আগের চেষ্টার ফেল-লেখা থাকলে সরাও —
                // Live এখন চলছে, লাইভ লেখাই দেখাবে।
                if (liveFailReason != null) {
                    liveFailReason = null
                    updateStripState()
                }
                voiceDiag("LIVE ready")
            }
            override fun onTranscript(displayText: String) {
                if (liveStopCompleted) return
                voiceLiveText = displayText
                updateStripState()
            }
            override fun onFinal(text: String) {
                val latch = liveStopLatch ?: return
                if (liveStopCompleted) return
                liveStopResult = text
                latch.countDown()
            }
            override fun onError(reason: String, canFallbackToFile: Boolean) {
                if (liveStopCompleted) return
                val latch = liveStopLatch
                if (latch != null) {
                    // v2.9.2 — থামার সময় ফেল করলেও কারণটা
                    // রাখো (আগে ল্যাচ-পথে কারণ হারিয়ে যেত
                    // বলে স্ট্রিপে কিছু দেখাত না)।
                    liveVoiceFailed = true
                    liveFailReason = liveFailReasonBn(reason)
                    liveStopFailed = true
                    latch.countDown()
                    updateStripState()
                    return
                }
                // রেকর্ড চলাকালীন Live ফেল — ফাইল-পথে ফিরো:
                // চাঙ্ক-পোল আবার শুরু (থামার পর পুরো ফাইল নয়,
                // চাঙ্ক+শেষটুকু দিয়েই শেষ হবে)।
                liveVoiceFailed = true
                liveVoiceActive = false
                liveVoice = null
                // v2.9.6 — onChunk বসানোই থাকে (প্রিভিউ ফিড
                // চলবে — শুধু Live-এর feedPcm no-op হয়)।
                voiceLiveText = null
                // v2.9.1 — স্ট্রিপে Live ফেলের কারণ (বাংলা) দেখাও:
                // "Live ফেল: <কারণ> — ফাইল পথে চলছে"।
                liveFailReason = liveFailReasonBn(reason)
                voiceDiag("LIVE failed mid-record ($reason) — file path resumes")
                updateStripState()
                if (isVoiceListening && !voiceStopping && !voiceFileProcessing) {
                    voiceFileHandler.postDelayed(voiceChunkPollRunnable, 5000)
                }
            }
            override fun onFirstFailure(reason: String) {
                // v2.9.4 — প্রথম ব্যর্থতার কারণ সাথে সাথে
                // স্ট্রিপে দেখাও (ল্যাডার চলতে থাকে — Live
                // বন্ধ করো না, liveVoiceFailed বসিও না)।
                if (liveStopCompleted) return
                if (liveReadySeen) return
                liveFailReason = liveFailReasonBn(reason)
                voiceDiag("LIVE first failure shown ($reason)")
                updateStripState()
            }
            override fun onKeyWorked(key: String) {
                GeminiClient.onKeySwitched?.invoke(key)
            }
        }, applicationContext)
    }

    /** v2.9.6 — on-device প্রিভিউ শুরু (SVW-র DraftRecognizer):
     *  একই PCM পাইপ দিয়ে ফোনের SpeechRecognizer-কে খাওয়ানো
     *  হয় — ড্রাফট শুধু quality gate-এর তুলনায় জমে (v2.9.10:
     *  বলার সময় partial লেখা আর স্ট্রিপে ওঠে না)। SDK ৩১-এর
     *  নিচে বা recognizer না থাকলে প্রিভিউ হয় না (null থাকে)
     *  — তখন Live/ফাইল পথই চলে। */
    private fun startVoicePreview() {
        voicePreviewText = null
        if (android.os.Build.VERSION.SDK_INT < 31) {
            voiceDiag("PREVIEW skipped: SDK < 31")
            return
        }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceDiag("PREVIEW skipped: recognizer unavailable")
            return
        }
        val languageTag = try { SettingsStore.voiceLastLanguage(this) } catch (e: Exception) { "bn-BD" }
        val preview = DraftRecognizer(this, languageTag) { text ->
            voiceFileHandler.post {
                voicePreviewText = text.takeIf { it.isNotBlank() }
                if (isVoiceListening) updateStripState()
            }
        }
        draftRecognizer = preview
        if (!preview.start()) {
            voiceDiag("PREVIEW start failed")
            draftRecognizer = null
        } else {
            voiceDiag("PREVIEW start lang=$languageTag")
        }
    }

    /** v2.9.7 — প্রিভিউ থামাও; থামার মুহূর্তের ড্রাফট লেখা
     *  ফেরত দাও — শুধু quality gate-এর তুলনায় (কমিটের উৎস
     *  নয় — SVW es0 শুধু দেখায়)। */
    private fun stopVoicePreview(): String {
        val text = draftRecognizer?.draftText()?.trim().orEmpty()
        draftRecognizer?.stop()
        draftRecognizer = null
        return text
    }

    /** v2.9.0 — থামার সময় Live-এর চূড়ান্ত লেখার অপেক্ষা:
     *  onFinal/onError এলে ল্যাচ খুলে যায়; ৫ সেকেন্ডে না
     *  এলে null (ফাইল ফলব্যাক)। */
    private fun waitForLiveFinal(audioSeconds: Double): String? {
        val latch = java.util.concurrent.CountDownLatch(1)
        liveStopLatch = latch
        liveStopResult = null
        liveStopFailed = false
        // Live থামার ঠিক আগে ফেল করলে (latch বানানোর আগেই
        // onError চলে গেলে) অপেক্ষা নয় — সরাসরি ফাইল ফলব্যাক।
        if (liveVoiceFailed || liveVoice == null) {
            liveStopCompleted = true
            liveStopLatch = null
            return null
        }
        liveVoice?.stop()
        try {
            // v2.10.36 — SVW টাইমার: Live-এর পুরো হিসাব + ২সে বাফার
            latch.await(LiveTiming.serviceWaitMs(audioSeconds), java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            return null
        } finally {
            liveStopCompleted = true
            liveStopLatch = null
        }
        if (liveStopFailed) return null
        return liveStopResult?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** v2.7.58 — ফাইল ভয়েস থামানো (২য় মাইক চাপ): রেকর্ড
     *  থামিয়ে পুরো ফাইল Gemini-কে পাঠানো হয়। **প্রথমেই**
     *  প্রসেসিং অবস্থা দেখানো হয় ("লেখা হচ্ছে") — তারপর
     *  async কাজ, তাই স্ট্রিপ কখনো টুলবারে ফিরতে পারে না
     *  (v2.7.57-এর টগল বাগের মূল কারণ ছিল Live-এর async
     *  এরর-পথ স্ট্রিপ রিসেট করে দেওয়া)। */
    private fun stopFileVoiceTyping() {
        if (voiceStopping) return
        voiceStopping = true
        voiceFileProcessing = true
        voiceFileHandler.removeCallbacks(voiceChunkPollRunnable)
        // v2.8.9 (6a) — থামামাত্র মাইক ধূসর: isVoiceListening
        // এখনই false (আগে ট্রান্সক্রিপশন ফেরার পর হতো বলে
        // মাইক লাল জ্বলে থাকত) — updateMicIcon লাল দেখায়
        // শুধু শুনলে।
        isVoiceListening = false
        // v2.9.11 — "পাঠানো হচ্ছে…" আর নেই (মুরাদের নির্দেশ):
        // স্ট্রিপে শুধু "এখনই বলুন"/"লেখা হচ্ছে"।
        // প্রসেসিং অবস্থা সবার আগে — স্ট্রিপ "লেখা হচ্ছে"।
        startMicAnimationWriting()
        updateStripState()
        // v2.9.7 — আগের সেশনের বাসি ফেল-লেখা মুছো (থামার
        // পরের সেশনে যাতে না দেখায়)।
        liveFailReason = null
        val recorder = voiceFileRecorder
        voiceFileRecorder = null
        if (recorder == null) {
            // রেকর্ড শুরুই হয়নি — কিছুই জমেনি।
            // v2.9.0 — Live থাকলে সেটাও থামাও।
            liveVoice?.cancel()
            liveVoice = null
            liveVoiceActive = false
            voiceLiveText = null
            liveFailReason = null
            voiceStopping = false
            voiceFileProcessing = false
            isVoiceListening = false
            setVoiceBeepsMuted(false)
            updateMicIcon()
            stopMicAnimation()
            return
        }
        // ক্যাপচার থামানো + ফাইল পড়া ব্যাকগ্রাউন্ডে (join
        // ব্লক করতে পারে); Gemini কল নিজেই main-থ্রেডে
        // কলব্যাক দেয় (GeminiClient দেখো)। ক্যানসেল হলে
        // (Back/লক/অ্যাপ বদল) commitSession বাড়ে — তখন
        // এই উত্তরের লেখা আর বসবে না।
        val commitSessionAtStop = voiceCommitSession
        Thread {
            val bytes = recorder.stop()
            voiceDiag("FILE record stop bytes=$bytes")
            // v2.9.7 — প্রিভিউ থামাও (আর অডিও আসবে না);
            // ড্রাফট লেখাটা শুধু quality gate-এর তুলনায়
            // (কমিটের উৎস নয় — SVW es0 শুধু দেখায়)।
            val draftText = stopVoicePreview()
            if (bytes <= VoiceFileRecorder.MIN_RECORD_BYTES) {
                voiceFileHandler.post {
                    if (commitSessionAtStop != voiceCommitSession) return@post
                    onFileFinalTranscript("")
                }
                return@Thread
            }
            val pcm = recorder.readPcm()
            if (pcm == null || pcm.size <= VoiceFileRecorder.MIN_RECORD_BYTES) {
                voiceFileHandler.post {
                    if (commitSessionAtStop != voiceCommitSession) return@post
                    onFileFinalTranscript("")
                }
                return@Thread
            }
            // v2.7.60 (1) — নীরবতা-গেট: স্থায়ী কথা চাই (MAX-উইন্ডো
            // নয়) — মিনিমাম একটা ওয়ার্ড (পরপর ৩টা ১০০ms উইন্ডো)।
            // ৫০ms ভাইব্রেশন বাজ/টোকা/পপ একটাই উইন্ডো জোরালো করে,
            // তাই গেট পার হয় না — সরাসরি "কোনো ভয়েস ইনপুট পাওয়া যায়নি।"।
            if (!pcmHasSpeech(pcm)) {
                voiceDiag("FILE silence gate: speechRun=${pcmSpeechRun(pcm)} -> NO-INPUT")
                voiceFileHandler.post {
                    if (commitSessionAtStop != voiceCommitSession) return@post
                    onFileFinalTranscript("")
                }
                return@Thread
            }
            voiceDiag("FILE speech gate: speechRun=${pcmSpeechRun(pcm)} maxRms=${pcmMaxWindowRms(pcm).toInt()} baseline=${pcmBaselineRms(pcm).toInt()} threshold=${pcmSpeechThreshold(pcm).toInt()} -> transcribe")
            val key = SettingsStore.geminiKey(this)
            val audioSeconds = bytes / 32000.0
            // v2.9.7 — SVW-র কমিট-পথ (we1.i()/ip4.k): প্রিভিউ
            // শুধু দেখানোর জন্য — কমিটের উৎস কখনো নয়
            // (v2.9.6-এ প্রিভিউ কমিট করায় বাক্য হারিয়েছে)।
            // কমিটের উৎস: (ক) Live ফাইনাল (cumulative
            // inputTranscription / modelTurn), (খ) না থাকলে
            // ফাইল re-hear (নিচের ফাইল পথ)। প্রিভিউ লেখা শুধু
            // quality gate-এর তুলনায় (ড্রাফট শব্দ-সংখ্যা)।
            var liveFinal: String? = null
            if (liveVoiceActive && !liveVoiceFailed && liveReadySeen) {
                // Live READY — turnComplete-এ চূড়ান্ত লেখার
                // জন্য অপেক্ষা (সর্বোচ্চ ৫ সেকেন্ড)।
                liveFinal = waitForLiveFinal(audioSeconds)
                if (commitSessionAtStop != voiceCommitSession) return@Thread
            } else {
                // Live কখনো READY হয়নি (সেটআপে আটকে/ফেল) —
                // ল্যাডার থামাও; ফাইল re-hear-ই লেখা দেবে
                // (SVW we1.j() — Live ফেল → পুরো ফাইল শোনা)।
                liveVoice?.cancel()
                liveVoice = null
                liveVoiceActive = false
            }
            // v2.9.7 — Quality gate (SVW ip4.java k()): Live
            // উত্তর খালি, বা ড্রাফটের ৬০%-এর কম (ড্রাফট ≥৮
            // শব্দ হলে), বা অডিও ≥২০ সেকেন্ডে Live শব্দ
            // অডিও-সেকেন্ডের ৫০%-এর কম হলে বাতিল — ফাইল
            // re-hear হবে (প্রিভিউ বসবে না)।
            val draftWords = countWords(draftText)
            val liveWords = countWords(liveFinal ?: "")
            if (!liveFinal.isNullOrBlank() &&
                ((draftWords >= 8 && liveWords < draftWords * 0.6) ||
                    (audioSeconds >= 20 && liveWords < 0.5 * audioSeconds))
            ) {
                voiceDiag("LIVE gate reject live=$liveWords draft=$draftWords secs=$audioSeconds")
                liveFinal = null
            }
            if (!liveFinal.isNullOrBlank()) {
                // Live আর দরকার নেই — cancel() দিয়ে listener-ও
                // খুলে দাও (late কলব্যাক নতুন সেশনে না পড়ে)।
                liveVoice?.cancel()
                liveVoice = null
                liveVoiceActive = false
                // v2.10.36 — Live ফাইনালেও হিন্দি-শব্দ গার্ড:
                // আগে গার্ড শুধু refine পথে ছিল, Live ফাইনাল
                // refine ছাড়াই বসত বলে হিন্দি শব্দ ফাঁকি দিত।
                var liveText = liveFinal!!
                if (key.isNotBlank() && VoiceScriptFix.containsHindiWords(liveText)) {
                    voiceDiag("HINDI words in Live final -> converting to Bangla")
                    val convLatch = java.util.concurrent.CountDownLatch(1)
                    var convText: String? = null
                    GeminiClient.convertHindiToBanglaDetailed(liveText, key) { conv ->
                        if (conv is GeminiClient.GeminiResult.Ok &&
                            conv.text.isNotBlank() &&
                            !VoiceScriptFix.containsHindiWords(conv.text)
                        ) convText = conv.text
                        convLatch.countDown()
                    }
                    try { convLatch.await(15, java.util.concurrent.TimeUnit.SECONDS) }
                    catch (e: InterruptedException) { }
                    convText?.let { liveText = it }
                }
                val committedLive = commitVoiceTextNow(liveText, commitSessionAtStop)
                // v2.9.10 — Live ফাইনাল (outputTranscription/
                // modelTurn) ইতিমধ্যে দাঁড়ি-সহ পরিষ্কার লেখা —
                // আলাদা Refine REST কল অপ্রয়োজনীয় (v2.9.9-এর
                // লগে in=26 out=26 — প্রায় একই লেখা)। Refine
                // শুধু Professional মোডে (স্টাইল বদল দরকার);
                // ফাইল-পথের লেখায় commitVoiceBuffer-এর refine
                // আগের মতোই চলবে।
                if (key.isNotBlank() && SettingsStore.tone(this) == "Professional") {
                    refineCommittedInBackground(committedLive, key, commitSessionAtStop)
                } else {
                    voiceDiag("REFINE skipped — Live final already clean (mode=${SettingsStore.tone(this)})")
                }
                return@Thread
            }
            // Live ফাইনাল নেই (বা বাতিল) — ফাইল পথ
            // (চাঙ্ক+শেষটুকু/পুরো ফাইল)। কী না থাকলে এখানেই
            // থামো — ট্রান্সক্রাইব করার উপায় নেই।
            if (key.isBlank()) {
                voiceFileHandler.post {
                    if (commitSessionAtStop != voiceCommitSession) return@post
                    stopFileWithError("Gemini API key needed — set it in NexaKeyboard settings")
                }
                return@Thread
            }
            voiceDiag("LIVE no final text — full-file fallback")
            // v2.9.11 — স্ট্রিপে "পাঠানো হচ্ছে…" আর নেই:
            // "লেখা হচ্ছে"-ই থাকে (থামার সময় বসানো হয়েছে)।
            // v2.8.9 (6c) — বলার সময় চাঙ্কে ট্রান্সক্রাইব হয়ে
            // থাকলে থামার পর শুধু শেষটুকু ট্রান্সক্রাইব হয়;
            // চাঙ্ক ফেল করলে বা চাঙ্ক না থাকলে পুরো ফাইল।
            val chunkHead = waitForVoiceChunks()
            if (chunkHead != null) {
                val from = voiceChunkSentBytes.toInt().coerceAtMost(pcm.size)
                val tail = pcm.copyOfRange(from, pcm.size)
                if (tail.size >= 16000 && pcmHasSpeech(tail)) {
                    val tailB64 = android.util.Base64.encodeToString(
                        LiveWav.pcmToWav(tail), android.util.Base64.NO_WRAP
                    )
                    voiceDiag("FILE tail transcribe: ${tail.size} bytes PCM -> REST")
                    GeminiClient.transcribeAudioWavDetailed(tailB64, key) { result ->
                        if (commitSessionAtStop != voiceCommitSession) return@transcribeAudioWavDetailed
                        when (result) {
                            is GeminiClient.GeminiResult.Ok -> {
                                voiceDiag("FILE tail transcribe ok words=${countWords(result.text)}")
                                val combined = listOf(chunkHead, result.text.trim())
                                    .filter { it.isNotBlank() }.joinToString(" ")
                                onFileFinalTranscript(combined)
                            }
                            is GeminiClient.GeminiResult.Fail -> {
                                voiceDiag("FILE tail transcribe FAIL (${result.reason}) -> full-file fallback")
                                transcribeWholeVoiceFile(pcm, key, commitSessionAtStop)
                            }
                        }
                    }
                } else {
                    voiceFileHandler.post {
                        if (commitSessionAtStop != voiceCommitSession) return@post
                        onFileFinalTranscript(chunkHead)
                    }
                }
                return@Thread
            }
            transcribeWholeVoiceFile(pcm, key, commitSessionAtStop)
        }.start()
    }

    /** v2.8.9 (6c) — পুরো ফাইল একবারে ট্রান্সক্রাইব (আগের পথ +
     *  চাঙ্ক-ফলব্যাক): উত্তর এলে onFileFinalTranscript, ফেল
     *  করলে stopFileWithError। */
    private fun transcribeWholeVoiceFile(pcm: ByteArray, key: String, commitSessionAtStop: Int) {
        val wavB64 = android.util.Base64.encodeToString(
            LiveWav.pcmToWav(pcm), android.util.Base64.NO_WRAP
        )
        voiceDiag("FILE transcribe: ${pcm.size} bytes PCM -> REST")
        GeminiClient.transcribeAudioWavDetailed(wavB64, key) { result ->
            if (commitSessionAtStop != voiceCommitSession) return@transcribeAudioWavDetailed
            when (result) {
                is GeminiClient.GeminiResult.Ok -> {
                    voiceDiag("FILE transcribe ok words=${countWords(result.text)}")
                    onFileFinalTranscript(result.text)
                }
                is GeminiClient.GeminiResult.Fail -> {
                    voiceDiag("FILE transcribe FAIL (${result.reason})")
                    stopFileWithError("Voice typing failed — try again")
                }
            }
        }
    }

    /** v2.8.9 (6c) — থামার সময় চাঙ্কগুলোর উত্তর আসার অপেক্ষা:
     *  সব চাঙ্কের লেখা এলে জোড়া লেখা ফেরত দাও; কোনো চাঙ্ক
     *  ফেল করলে বা ২০ সেকেন্ডে উত্তর না এলে null (থামার সময়
     *  পুরো ফাইল দিয়ে ট্রান্সক্রাইব হবে — কোনো শব্দ হারাবে না)। */
    private fun waitForVoiceChunks(): String? {
        if (voiceChunkFailed || voiceChunkTexts.isEmpty()) return null
        var waitedMs = 0
        while (waitedMs < 20000) {
            val ready = synchronized(voiceChunkTexts) { voiceChunkTexts.all { it != null } }
            if (ready) return synchronized(voiceChunkTexts) { voiceChunkTexts.filterNotNull().joinToString(" ") }
            if (voiceChunkFailed) return null
            try { Thread.sleep(200) } catch (e: InterruptedException) { return null }
            waitedMs += 200
        }
        return null
    }

    /** v2.8.9 (6c) — রেকর্ড চলাকালীন চাঙ্ক-পোল: ৫ সেকেন্ড
     *  পরপর ফাইলে নতুন অডিও দেখো; জমলে চাঙ্ক পাঠাও। */
    private fun pollVoiceChunk() {
        if (!isVoiceListening || voiceStopping || voiceFileProcessing) return
        tryDispatchVoiceChunk()
        voiceFileHandler.postDelayed(voiceChunkPollRunnable, 5000)
    }

    /** v2.8.9 (6c) — একটা চাঙ্ক পাঠানোর চেষ্টা: নতুন অডিও
     *  ~১০ সেকেন্ড হলে শেষ বিরতিতে কেটে Gemini-তে পাঠাও।
     *  বিরতি না মিললে অপেক্ষা করো; বিরতি ছাড়া টানা ২০
     *  সেকেন্ড কথা চললে চাঙ্ক পাঠিয়ো না — ফলব্যাক-চিহ্ন
     *  দাও (থামার সময় পুরো ফাইল দিয়ে ট্রান্সক্রাইব হবে,
     *  সীমানায় শব্দ কাটা পড়বে না)। */
    private fun tryDispatchVoiceChunk() {
        val recorder = voiceFileRecorder ?: return
        val key = SettingsStore.geminiKey(this)
        if (key.isBlank()) return
        val file = recorder.audioFile
        val len = try { file.length() } catch (e: Exception) { return }
        // শেষ ৩২০০ বাইট (একটা ক্যাপচার-রাইট) এখনো লেখা হতে
        // পারে — সেটা ছুঁয়ো না, যাতে আধা-লেখা বাইট না যায়।
        val safeLen = (len - VoiceFileRecorder.CHUNK_BYTES).coerceAtLeast(0)
        val available = safeLen - voiceChunkSentBytes
        if (available < 160_000) return // এখনো ১০ সেকেন্ড হয়নি
        val pcm = try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(voiceChunkSentBytes)
                val n = (safeLen - voiceChunkSentBytes).toInt()
                ByteArray(n).also { raf.readFully(it) }
            }
        } catch (e: Exception) { return }
        val evenLen = pcm.size and 1.inv()
        val pcmEven = if (evenLen == pcm.size) pcm else pcm.copyOf(evenLen)
        val cut = pcmLastPauseEnd(pcmEven)
        if (cut < 160_000) {
            val continuous = available - maxOf(cut, 0)
            if (continuous >= 320_000) {
                voiceChunkFailed = true
                voiceDiag("FILE chunk: 20s continuous speech, no pause -> full-file fallback at stop")
            }
            return
        }
        val chunkPcm = pcmEven.copyOf(cut)
        voiceChunkSentBytes += cut
        val slot = voiceChunkTexts.size
        voiceChunkTexts.add(null)
        val wavB64 = android.util.Base64.encodeToString(
            LiveWav.pcmToWav(chunkPcm), android.util.Base64.NO_WRAP
        )
        voiceDiag("FILE chunk $slot: ${chunkPcm.size} bytes -> REST")
        val sessionAtDispatch = voiceCommitSession
        GeminiClient.transcribeAudioWavDetailed(wavB64, key) { result ->
            if (sessionAtDispatch != voiceCommitSession) return@transcribeAudioWavDetailed
            when (result) {
                is GeminiClient.GeminiResult.Ok -> {
                    // v2.10.31 — ক্র্যাশ ফিক্স: callback আসার
                    // আগেই নতুন সেশনে তালিকা clear হয়ে গেলে
                    // slot থাকে না (IndexOutOfBounds, slot 0
                    // length 0) — bounds যাচাই করে তবেই বসাও।
                    synchronized(voiceChunkTexts) {
                        if (slot < voiceChunkTexts.size) {
                            voiceChunkTexts[slot] = result.text.trim()
                        }
                    }
                    voiceDiag("FILE chunk $slot ok words=${countWords(result.text)}")
                }
                is GeminiClient.GeminiResult.Fail -> {
                    voiceChunkFailed = true
                    voiceDiag("FILE chunk $slot FAIL (${result.reason}) -> full-file fallback at stop")
                }
            }
        }
    }

    /** v2.7.58 — ফাইলের ট্রান্সক্রিপশন এলো (খালি হলেও):
     *  আগের মতোই commitVoiceBuffer-এ মোডের প্রম্পটে
     *  refine হয়ে বসবে; খালি হলে "কোনো ভয়েস ইনপুট
     *  পাওয়া যায়নি।" দেখাবে। */
    private fun onFileFinalTranscript(raw: String) {
        voiceStopping = false
        voiceFileProcessing = false
        // v2.9.6 — Live সেশন থাকলে থামাও (থামার পথে orphan
        // worker-এর late কলব্যাক নতুন সেশনের অবস্থা নষ্ট করত)।
        liveVoice?.cancel()
        liveVoice = null
        liveVoiceActive = false
        // v2.8.9 (6e) — ট্রান্সক্রিপশন এলো: রিফাইনের সময়
        // ধাপের লেখা আর নয় — "লেখা হচ্ছে" (আগের মতোই)।
        isVoiceListening = false
        setVoiceBeepsMuted(false)
        updateMicIcon()
        // বলা ভাষা মনে রাখো (পরের সেশনের জন্য)।
        if (raw.isNotBlank()) {
            SettingsStore.setVoiceLastLanguage(this, if (isBanglaSpoken(raw)) "bn-BD" else "en-US")
        }
        voiceSegments.clear()
        if (raw.isNotBlank()) voiceSegments.add(raw.trim())
        commitVoiceBuffer()
    }

    /** v2.9.7 — Live ফাইনাল লেখা বক্সে বসাও (SVW-র ধাঁচ):
     *  সার্ভারের অপেক্ষা নয় — Live ফাইনাল (cumulative
     *  ট্রান্সক্রিপ্ট) এখনই বসে। v2.9.10: Refine মোডে এটাই
     *  ফাইনাল (আলাদা Refine নেই — Live ফাইনাল ইতিমধ্যে
     *  পরিষ্কার); Professional মোডে refine ব্যাকগ্রাউন্ডে
     *  হয়ে পরে বদলাবে (refineCommittedInBackground দেখো)। কী না
     *  থাকলে লোকাল যতিচিহ্নসহ Live ফাইনাল লেখাই চূড়ান্ত। */
    /** v2.9.14 — শেষ অক্ষর যতিচিহ্ন কিনা
     *  (applyLocalPunctuation-এর সেট)। */
    private fun hasTrailingPunctuation(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val last = t.last()
        return last == '.' || last == '।' || last == '!' ||
            last == '?' || last == '…' || last == ','
    }

    /** v2.10.19 (4) — ভয়েসের চূড়ান্ত লেখা বসানোর একটাই
     *  পয়েন্ট: script-ফিক্স (VoiceScriptFix) + শেষে একটা
     *  স্পেস। Live / REST / refine-replace — সব ভয়েস কমিট
     *  এখান দিয়ে যায়, তাই কোনো মোডে/পথেই বাংলিশ বা
     *  উল্টো-অক্ষরের শব্দ বসবে না। খালি লেখা বসায় না।
     *  যতিচিহ্ন/guard/গতি — কিছুই বদলায় না। */
    private fun commitVoiceFinal(ic: InputConnection, text: String) {
        val fixed = VoiceScriptFix.fix(text.trim())
        if (fixed.isEmpty()) return
        ic.commitText("$fixed ", 1)
    }

    private fun commitVoiceTextNow(text: String, commitSessionAtStop: Int): String {
        val clean = text.trim()
        if (clean.isEmpty()) return clean
        // v2.9.14 — Live ফাইনালে লোকাল যতিচিহ্ন: কাঁচা
        // ট্রান্সক্রিপ্ট (যতিচিহ্নহীন) এলে শেষে দাঁড়ি/
        // ফুলস্টপ বসাও — ফোনের ভেতরেই, সার্ভারে নয়।
        // যতিচিহ্নসহ ফাইনাল হুবহু থাকবে (ডাবল দাঁড়ি নয়)।
        // ফেরত: আসলে যা বসানো হবে (Professional refine-এর
        // replace-চেক ওই লেখাটাই খুঁজবে)।
        val committedRaw = if (hasTrailingPunctuation(clean)) clean
            else punctuateVoiceBuffer(listOf(clean), isBanglaSpoken(clean))
        // v2.10.19 (4) — script-ফিক্স: ফেরত-মানটাও ফিক্সড
        // লেখাই (Professional refine-এর replace-চেক ওই
        // লেখাটাই খুঁজবে)।
        val committed = VoiceScriptFix.fix(committedRaw)
        voiceFileHandler.post {
            if (commitSessionAtStop != voiceCommitSession) return@post
            voiceStopping = false
            voiceFileProcessing = false
            isVoiceListening = false
            setVoiceBeepsMuted(false)
            updateMicIcon()
            SettingsStore.setVoiceLastLanguage(this, if (isBanglaSpoken(clean)) "bn-BD" else "en-US")
            val ic = currentInputConnection
            if (ic == null) {
                stopMicAnimation()
                return@post
            }
            val key = SettingsStore.geminiKey(this)
            if (key.isBlank()) {
                // কী নেই — লোকাল যতিচিহ্নসহ Live ফাইনাল
                // লেখাই চূড়ান্ত।
                toast("No Gemini key — voice text kept as heard (set a key in Settings for AI refine)")
                pushUndoSnapshot()
                commitVoiceFinal(ic, committed)
                stopMicAnimation()
                updateSuggestions()
                return@post
            }
            pushUndoSnapshot()
            commitVoiceFinal(ic, committed)
            stopMicAnimation()
            updateSuggestions()
        }
        return committed
    }

    /** v2.9.6 — বক্সে বসা ভয়েস লেখা পরে বদলানো (re-hear /
     *  refine): কার্সরের ঠিক আগের লেখাটা এখনো আমাদের বসানো
     *  লেখাটাই কিনা যাচাই করে তবেই বদলাও — এর মধ্যে
     *  ব্যবহারকারী কিছু লিখলে বা কার্সর সরালে কিছু বদলাবে না। */
    private fun replaceCommittedVoiceText(oldText: String, newText: String, commitSessionAtStop: Int) {
        val cleanOld = oldText.trim()
        val cleanNew = newText.trim()
        if (cleanOld.isEmpty() || cleanNew.isEmpty() || cleanOld == cleanNew) return
        if (commitSessionAtStop != voiceCommitSession) return
        voiceFileHandler.post {
            if (commitSessionAtStop != voiceCommitSession) return@post
            val ic = currentInputConnection ?: return@post
            val before = try {
                ic.getTextBeforeCursor(cleanOld.length + 1, 0)
            } catch (e: Exception) {
                null
            } ?: return@post
            if (before.toString() != "$cleanOld ") return@post
            pushUndoSnapshot()
            ic.deleteSurroundingText(cleanOld.length + 1, 0)
            commitVoiceFinal(ic, cleanNew)
            updateSuggestions()
        }
    }

    /** v2.9.6 — ব্যাকগ্রাউন্ড refine: বসা লেখা refine করে
     *  ১৫% গার্ড পাস করলে সেটা দিয়ে বদলাও; ফেল করলে বসা
     *  লেখাই থাকে (টোস্ট নয় — লেখা ইতিমধ্যে বক্সে আছে)। */
    private fun refineCommittedInBackground(text: String, key: String, commitSessionAtStop: Int) {
        if (commitSessionAtStop != voiceCommitSession) return
        refineVoiceChunk(text, key) { result ->
            if (commitSessionAtStop != voiceCommitSession) return@refineVoiceChunk
            when (result) {
                is GeminiClient.GeminiResult.Ok -> {
                    val refined = result.text.trim()
                    if (refined.isNotEmpty() && refined != text && !voiceRefinedTooShort(text, refined)) {
                        voiceDiag("REFINE background in=${countWords(text)} out=${countWords(refined)} — replacing")
                        replaceCommittedVoiceText(text, refined, commitSessionAtStop)
                    }
                }
                is GeminiClient.GeminiResult.Fail -> {
                    voiceDiag("REFINE background FAIL (${result.reason}) — committed text kept")
                }
            }
        }
    }

    /** v2.7.58 — ফাইল ভয়েস ব্যর্থ: ট্রান্সক্রিপশন হয়নি —
     *  কিছু বসবে না, ব্যর্থতার টোস্ট। */
    private fun stopFileWithError(reason: String) {
        voiceStopping = false
        voiceFileProcessing = false
        isVoiceListening = false
        setVoiceBeepsMuted(false)
        updateMicIcon()
        stopMicAnimation()
        // মাইক/কী-র সমস্যাটা সরাসরি বলা হয়; বাকি সব
        // (নেটওয়ার্ক/সার্ভার) একই ব্যর্থতার টোস্ট।
        if (reason == "Microphone not found — check the mic" ||
            reason.startsWith("Gemini API key needed")) toast(reason)
        else toast("Voice typing failed — try again")
    }

    /** v2.5.11 — থামার সময় জমানো লেখা একসাথে ঠিক করে বসানো:
     *  মাইক বন্ধ করলে (ম্যানুয়াল, কীবোর্ড বন্ধ, বা error-এ থেমে
     *  গেলে) জমানো সব সেগমেন্ট + চলমান সেগমেন্টের শেষ partial
     *  একসাথে refine করে মেসেজ ঘরে বসানো হয়। কথা বলার সময়
     *  ফিল্ডে কিছু বসে না — শুধু মাইক শোনে। জমানো লেখা খালি
     *  থাকলে (ভুলে মাইক চাপলে) কিছু বসে না, চুপচাপ থামে। */
    private fun commitVoiceBuffer() {
        // v2.7.20 (1) — commit-session guard: capture the session
        // number at entry — if a cancel (Back / screen-off /
        // app-switch) has happened, none of the synchronous commits
        // below may run either. The async refine paths already
        // check this session.
        val commitSessionAtEntry = voiceCommitSession
        if (voiceSegments.isEmpty()) {
            // v2.7.8 (৮) — কিছু শোনা যায়নি: কিছুই বসবে না;
            // টুলবারে সংক্ষিপ্ত সময় "কোন ভয়েস ইনপুট পাওয়া
            // যায়নি" লেখা আসবে (টোস্ট নয়)।
            showVoiceNoInput()
            return
        }
        // v2.7.54 (P3-9) — <800ms সময়-গেট বাদ: সময় নয়,
        // লেখার পরিমাণই ঠিক করবে — জমানো লেখা খালি বা অতি
        // ছোট (<২টি non-space অক্ষর) হলে তবেই ফেলে দাও
        // ("কোন ভয়েস ইনপুট পাওয়া যায়নি" দেখাও); আসল ছোট
        // লাইন (partial-সহ) বসবেই।
        val harvestedVoiceText = voiceSegments.joinToString(" ")
        if (harvestedVoiceText.count { !it.isWhitespace() } < 2) {
            voiceSegments.clear()
            showVoiceNoInput()
            return
        }
        // v2.5.17 — লোকাল যতিচিহ্ন ফলব্যাকের ভাষা আর
        // কীবোর্ডের লেআউট থেকে নেওয়া হয় না (ইংরেজি লেআউটে
        // বাংলা বললে লেখা বাংলাতেই আসে) — প্রতিটা ভাগের লেখা
        // দেখে ধরা হয় (isBanglaSpoken)। Gemini refine-এর
        // প্রম্পটে কিছু বদলায়নি — সেটা আগের মতোই "keep the
        // same language as the transcript" বলে, বাংলা লেখায়
        // "।" আর ইংরেজিতে "." বসায়।
        // লিস্টের কপি রাখো — refine async, এর মধ্যে নতুন সেশনের
        // সেগমেন্ট জমতে পারে; সেগুলোর সাথে গুলিয়ে যাবে না।
        val segments = voiceSegments.toList()
        voiceSegments.clear()
        val ic = currentInputConnection
        if (ic == null) {
            // কীবোর্ড বন্ধ হয়ে গেছে — লেখা বসানোর জায়গা নেই।
            stopMicAnimation()
            return
        }
        // v2.7.44 (3) — Original-ও এখন Gemini দিয়ে যায়
        // (শুধু যতিচিহ্ন/বানান ঠিক করে, হুবহু লেখাই থাকে) —
        // v2.7.3-এর sync bypass তোলা হলো। কী না থাকলে নিচের
        // no-key শাখাই (toast + লোকাল যতিচিহ্ন) Original-কেও
        // সেভাবে বসায়।
        val key = SettingsStore.geminiKey(this)
        if (key.isBlank()) {
            // কী নেই — প্রতি সেগমেন্টে লোকাল যতিচিহ্ন বসিয়ে বসাও।
            // v2.7.5 — নীরবে নয়: কী না থাকায় AI refine হয়নি,
            // শোনা লেখাটাই বসেছে — স্পষ্ট করে জানাও।
            toast("No Gemini key — voice text kept as heard (set a key in Settings for AI refine)")
            // v2.7.20 (1) — no-key sync commit: never commit
            // after a cancel (this path had no session guard).
            if (commitSessionAtEntry != voiceCommitSession) {
                stopMicAnimation()
                return
            }
            pushUndoSnapshot()
            commitVoiceFinal(ic, punctuateVoiceBuffer(segments, isBanglaSpoken(segments.joinToString(" "))))
            stopMicAnimation()
            updateSuggestions()
            return
        }
        // v2.8.9 (6b) — Original মোডে রিফাইন বাদ: ট্রান্সক্রিপশনের
        // কাঁচা লেখাই সরাসরি বসে — দ্বিতীয় Gemini কল নয়।
        // Refine/Professional আগের মতোই refine-এ যাবে। শোনা
        // এখনো Gemini-ই করে (SpeechRecognizer নয় — তাতে শব্দ
        // হারানোর পুরনো সমস্যা ফিরত)।
        if (SettingsStore.tone(this) == "Original") {
            if (commitSessionAtEntry != voiceCommitSession) {
                stopMicAnimation()
                return
            }
            pushUndoSnapshot()
            commitVoiceFinal(ic, segments.joinToString(" ").trim())
            stopMicAnimation()
            updateSuggestions()
            return
        }
        // v2.7.3 — Gemini কাজ করছে — মাইক বাটন "লিখছে"
        // অ্যানিমেশনে যায়, যাতে বোঝা যায় আটকে যায়নি।
        startMicAnimationWriting()
        // v2.5.12 — লম্বা লেখা (৩০০০ অক্ষরের বেশি) একবারে refine
        // করলে ছাঁটা পড়তে বা timeout খেতে পারে — তাই সেগমেন্টের
        // সীমানায় ভাগ করে প্রতিটা ভাগ (~৩০০০ অক্ষর) আলাদা করে
        // refine করা হয়, তারপর refined ভাগগুলো জোড়া দিয়ে বসানো
        // হয়। ছোট লেখায় আগের মতোই একবারে refine হয়।
        // v2.7.5 — ক্যান্সেল সেশন (refineAndCommitVoice দেখো):
        // ক্যান্সেল করলে voiceCommitSession বাড়ে, এই উত্তরের
        // লেখা আর বসবে না।
        val commitSession = voiceCommitSession
        val chunks = splitVoiceSegments(segments)
        if (chunks.size <= 1) {
            refineAndCommitVoice(chunks.first(), key, isBanglaSpoken(chunks.first().joinToString(" ")))
            return
        }
        // v2.8.9 (6d) — লম্বা লেখার রিফাইন সমান্তরাল: ভাগগুলো
        // একসাথে পাঠানো হয়, ক্রম ঠিক রেখে জোড়া লাগে (আগে
        // একের পর এক সিরিয়াল হতো)।
        val refinedParts = MutableList<String?>(chunks.size) { null }
        var anyRefineFailed = false
        var refineCompleted = 0
        fun finishRefineIfDone() {
            if (refineCompleted < chunks.size) return
            // সব ভাগ শেষ — জোড়া দিয়ে একবারে বসাও।
            // v2.7.20 (1) — session guard on the final commit
            // too (it had none — only the chunk callbacks
            // were guarded).
            if (commitSession != voiceCommitSession) return
            if (!isVoiceListening) stopMicAnimation()
            val target = currentInputConnection ?: return
            pushUndoSnapshot()
            commitVoiceFinal(target, refinedParts.filterNotNull().joinToString(" "))
            if (anyRefineFailed) {
                toast("Part of AI refine failed — the original text was kept for that part")
            }
            updateSuggestions()
        }
        for (index in chunks.indices) {
            val rawChunkText = chunks[index].joinToString(" ").trim()
            refineVoiceChunk(rawChunkText, key) { result ->
                if (commitSession != voiceCommitSession) return@refineVoiceChunk
                when (result) {
                    is GeminiClient.GeminiResult.Ok -> {
                        // v2.7.54 (P4-11) — শব্দ-গণনা গার্ড (ভাগেও):
                        // refined-এ ১৫%-এর বেশি শব্দ কমলে এই
                        // ভাগের কাঁচা লেখাই বসবে।
                        if (voiceRefinedTooShort(rawChunkText, result.text)) {
                            voiceDiag("GUARD chunk $index raw=${countWords(rawChunkText)} refined=${countWords(result.text)} — using raw")
                            anyRefineFailed = true
                            refinedParts[index] = punctuateVoiceBuffer(chunks[index], isBanglaSpoken(chunks[index].joinToString(" ")))
                        } else {
                            voiceDiag("GEMINI chunk $index in=${countWords(rawChunkText)} out=${countWords(result.text)}")
                            refinedParts[index] = result.text
                        }
                    }
                    is GeminiClient.GeminiResult.Fail -> {
                        voiceDiag("GEMINI chunk $index FAIL (${result.reason})")
                        anyRefineFailed = true
                        refinedParts[index] = punctuateVoiceBuffer(chunks[index], isBanglaSpoken(chunks[index].joinToString(" ")))
                    }
                }
                refineCompleted++
                finishRefineIfDone()
            }
        }
    }

    /** v2.7.4 — ভয়েস রিফাইনের এক জায়গা: Tone = Professional
     *  হলে একটাই কলে refine + প্রফেশনাল ঢঙে লেখা (দুটো কল
     *  করলে দেরি আর খরচ দুটোই বাড়ত); নইলে আগের refine। */
    private fun refineVoiceChunk(
        text: String,
        key: String,
        callback: (GeminiClient.GeminiResult) -> Unit
    ) {
        // v2.10.31 — শব্দের ভাষা যাচাই (মুরাদ): refined
        // লেখায় হিন্দি শব্দ থাকলে বাংলায় রূপান্তর করে
        // বসাও; স্বাভাবিক বাংলা/ইংরেজিতে কোনো ছোঁয়া নয়,
        // বাড়তি কলও নয়। রূপান্তর ব্যর্থ হলে আসল লেখাই।
        refineVoiceChunkRaw(text, key) { result ->
            if (result is GeminiClient.GeminiResult.Ok &&
                VoiceScriptFix.containsHindiWords(result.text)
            ) {
                voiceDiag("HINDI words detected -> converting to Bangla")
                GeminiClient.convertHindiToBanglaDetailed(result.text, key) { conv ->
                    if (conv is GeminiClient.GeminiResult.Ok &&
                        conv.text.isNotBlank() &&
                        !VoiceScriptFix.containsHindiWords(conv.text)
                    ) callback(conv) else callback(result)
                }
            } else callback(result)
        }
    }

    private fun refineVoiceChunkRaw(
        text: String,
        key: String,
        callback: (GeminiClient.GeminiResult) -> Unit
    ) {
        // v2.7.44 (3) — তিন মোডই Gemini দিয়ে যায়: Original =
        // হুবহু + যতিচিহ্ন/বানান, Professional = প্রফেশনাল,
        // নইলে Refine।
        if (SettingsStore.tone(this) == "Original") {
            GeminiClient.formatVoiceTextOriginalDetailed(text, key, callback)
        } else if (SettingsStore.tone(this) == "Professional") {
            GeminiClient.refineVoiceTextProfessionalDetailed(text, key, callback)
        } else {
            GeminiClient.refineVoiceTextDetailed(text, key, callback)
        }
    }

    /** v2.5.12 — একটাই ভাগের refine শেষে বসানো (ছোট লেখার পথ):
     *  Ok হলে refined লেখা, Fail হলে লোকাল যতিচিহ্নসহ আসল লেখা। */
    private fun refineAndCommitVoice(
        chunkSegments: List<String>,
        key: String,
        isBangla: Boolean
    ) {
        // v2.7.5 — ক্যান্সেল সেশন: ক্যান্সেল করলে voiceCommitSession
        // বাড়ে — তখন এই উত্তরের লেখা আর বসবে না।
        val commitSession = voiceCommitSession
        refineVoiceChunk(chunkSegments.joinToString(" ").trim(), key) { result ->
            if (commitSession != voiceCommitSession) return@refineVoiceChunk
            // রিফাইন শেষ হতে হতে নতুন সেশন শুরু হয়ে গিয়ে থাকলে
            // স্ট্যাটাস মোছা যাবে না — সেটা নতুন সেগমেন্টের "Listening…"।
            if (!isVoiceListening) stopMicAnimation()
            val target = currentInputConnection ?: return@refineVoiceChunk
            when (result) {
                is GeminiClient.GeminiResult.Ok -> {
                    // v2.7.54 (P4-11) — শব্দ-গণনা গার্ড: refined-এ
                    // কাঁচা লেখার চেয়ে ১৫%-এর বেশি শব্দ কমলে
                    // refined বাদ দিয়ে কাঁচা লেখাই (লোকাল
                    // যতিচিহ্নসহ) বসবে — Gemini নীরবে লেখা
                    // ছাঁটতে পারবে না।
                    val rawVoiceText = chunkSegments.joinToString(" ").trim()
                    if (voiceRefinedTooShort(rawVoiceText, result.text)) {
                        voiceDiag("GUARD single raw=${countWords(rawVoiceText)} refined=${countWords(result.text)} — using raw")
                        pushUndoSnapshot()
                        commitVoiceFinal(target, punctuateVoiceBuffer(chunkSegments, isBangla))
                    } else {
                        voiceDiag("GEMINI single in=${countWords(rawVoiceText)} out=${countWords(result.text)}")
                        pushUndoSnapshot()
                        commitVoiceFinal(target, result.text)
                    }
                }
                is GeminiClient.GeminiResult.Fail -> {
                    voiceDiag("GEMINI single FAIL (${result.reason})")
                    // v2.7.61 (4) — খালি-উত্তর সুরক্ষা: refine খালি
                    // উত্তর দিলে কাঁচা লেখাটা নীরব অডিওর
                    // হ্যালুসিনেশন হতে পারে ("তুমি কি কিছু বলতে
                    // চাও"-ধরনের মনগড়া লেখা) — তাই কাঁচা লেখা
                    // না বসিয়ে "কোনো ভয়েস ইনপুট পাওয়া যায়নি।" দেখাও।
                    // নেটওয়ার্ক/কোটা-জাতীয় ব্যর্থতায় আগের মতোই
                    // কাঁচা লেখা বসে (আসল কথা হারানো যাবে না)।
                    if (result.reason.contains("empty reply") ||
                        result.reason.contains("empty response")) {
                        showVoiceNoInput()
                        updateSuggestions()
                        return@refineVoiceChunk
                    }
                    pushUndoSnapshot()
                    commitVoiceFinal(target, punctuateVoiceBuffer(chunkSegments, isBangla))
                    // v2.7.5 — ব্যর্থতা নীরবে নয়: লম্বা টোস্টে
                    // কারণসহ জানাও (আসল লেখাটাই বসেছে)।
                    toast("AI refine failed (${result.reason}) — original text kept")
                }
            }
            updateSuggestions()
        }
    }

    /** v2.5.12 — জমানো সেগমেন্টগুলোকে সেগমেন্টের সীমানায়
     *  ~৩০০০ অক্ষরের ভাগে ভাগ করো (একটা সেগমেন্ট নিজেই ৩০০০
     *  ছাড়িয়ে গেলে সেটা একাই একটা ভাগ হয়)। */
    private fun splitVoiceSegments(segments: List<String>): List<List<String>> {
        val chunks = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var currentLen = 0
        for (segment in segments) {
            val segLen = segment.length + 1
            if (current.isNotEmpty() && currentLen + segLen > 3000) {
                chunks.add(current)
                current = mutableListOf()
                currentLen = 0
            }
            current.add(segment)
            currentLen += segLen
        }
        if (current.isNotEmpty()) chunks.add(current)
        return chunks
    }

    /** v2.5.17 — এই লেখার ভাষা বাংলা কি না: বাংলা ইউনিকোড
     *  অক্ষর (U+0980–U+09FF) থাকলেই বাংলা, না থাকলে ইংরেজি।
     *  লোকাল যতিচিহ্ন ফলব্যাকে ("।" না ".") শুধু এটাই ভাষা
     *  ঠিক করে; Gemini refine নিজেই ভাষা ধরে। */
    private fun isBanglaSpoken(text: String): Boolean =
        text.any { it.code in 0x0980..0x09FF }

    /** লোকাল ফলব্যাক (Gemini কী না থাকলে, বা refine ব্যর্থ হলে):
     *  প্রতিটি জমানো সেগমেন্টে আলাদা করে যতিচিহ্ন বসিয়ে জোড়া
     *  দাও — বাংলায় "।" (প্রশ্ন হলে "?"), ইংরেজিতে "."/"?"। */
    private fun punctuateVoiceBuffer(segments: List<String>, isBangla: Boolean): String {
        return segments.map { applyLocalPunctuation(it, isBangla) }.joinToString(" ")
    }

    /**
     * v2.5.7 — লোকাল যতিচিহ্ন ফলব্যাক (Gemini কী না থাকলে):
     * সেগমেন্টের শেষে যতিচিহ্ন না থাকলে বসিয়ে দাও — বাংলায় "।",
     * ইংরেজিতে "."। ইংরেজিতে প্রথম অক্ষর বড় হাতের করো।
     * v2.5.9 — প্রশ্ন চিনলে শেষে "?" বসে, দাঁড়ি নয়: বাংলায়
     * কেমন/কি/কী/কবে/কোথায়/কেন/কিভাবে/কখন/কত/কোন থাকলে, আর
     * ইংরেজিতে what/where/when/why/how/who/which/is/are/do/does/
     * did/can/could/will/would দিয়ে শুরু হলে।
     */
    private fun isVoiceQuestion(text: String, isBangla: Boolean): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        return if (isBangla) {
            // শব্দ ধরে ধরে মেলানো — শুধু contains দিলে "কিছু"-র
            // ভেতরের "কি"-ও মিলে যেত, সেটা প্রশ্ন নয়।
            val questionWords = setOf(
                "কেমন", "কি", "কী", "কবে", "কোথায়", "কেন", "কিভাবে",
                "কখন", "কত", "কোন", "কোনটা", "কোনটি", "কয়টা", "কয়টি"
            )
            t.split("\\s+".toRegex()).any { word ->
                word.trim('।', '.', '?', '!', ',', '…') in questionWords
            }
        } else {
            val first = t.split("\\s+".toRegex()).firstOrNull()
                ?.trim('.', '?', '!', ',')?.lowercase() ?: ""
            first in setOf(
                "what", "where", "when", "why", "how", "who", "which",
                "whose", "whom", "is", "are", "do", "does", "did",
                "can", "could", "will", "would", "shall", "should", "am"
            )
        }
    }

    private fun applyLocalPunctuation(text: String, isBangla: Boolean): String {
        val t = text.trim()
        if (t.isEmpty()) return t
        val last = t.last()
        val hasPunctuation = last == '.' || last == '।' || last == '!' ||
            last == '?' || last == '…' || last == ','
        if (hasPunctuation) {
            return if (isBangla) t else t.replaceFirstChar { it.uppercaseChar() }
        }
        if (isVoiceQuestion(t, isBangla)) {
            return if (isBangla) "$t?" else "${t.replaceFirstChar { it.uppercaseChar() }}?"
        }
        return if (isBangla) {
            "$t।"
        } else {
            "${t.replaceFirstChar { it.uppercaseChar() }}."
        }
    }

    // ---------- AI: Grammar Fix / Tone Change ----------

    /** v2.7.38 (7) — AI কাজের (Grammar/Tone/Rewrite/Ask AI)
     *  লক্ষ্য লেখা: ফিল্ডে লেখা সিলেক্ট করা থাকলে সিলেক্ট
     *  করা লেখাটাই (ফলাফল দিয়ে সিলেকশন বদলে যাবে); না
     *  থাকলে টেক্সটবক্সের সব লেখা (পুরো ফিল্ড, কার্সরের
     *  আগে+পরে) — শুধু শেষ বাক্য নয় (মুরাদ, ৪ ডিসেম্বর
     *  ১২:৫০)। আগের currentSentence() শেষ চিহ্নের পরের
     *  অংশটাই বাক্য ধরত — লেখা চিহ্ন দিয়ে শেষ হলে ওই
     *  অংশ খালি হয়ে "Type something first" আসত, যদিও
     *  বক্সে লেখা ছিল; পুরো ফিল্ড নিলে এই বাগ আপনাআপনি
     *  ঠিক হয় (পুরো লেখা কখনো খালি নয় — খালি ফিল্ডে
     *  আগের মতোই null)। translateTargetText()-এর ধাঁচে।
     *  ফেরত: (লেখা, সিলেকশন কি না, কার্সরের আগের
     *  দৈর্ঘ্য — সিলেকশনে 0)। */
    private fun aiTargetText(): Triple<String, Boolean, Int>? {
        val ic = currentInputConnection ?: return null
        val selected = ic.getSelectedText(0)?.toString()
        if (!selected.isNullOrEmpty()) return Triple(selected, true, 0)
        val before = ic.getTextBeforeCursor(10000, 0)?.toString() ?: ""
        val after = ic.getTextAfterCursor(10000, 0)?.toString() ?: ""
        val full = before + after
        if (full.isBlank()) return null
        return Triple(full, false, before.length)
    }

    /** v2.7.38 (7) — AI ফলাফল বসানো: সিলেকশনে commitText-ই
     *  সিলেকশন বদলে দেয়; পুরো ফিল্ডে আগে পুরো লেখাটা
     *  মুছে (কার্সরের আগে+পরে) তারপর বসাতে হয়।
     *  replaceTranslateTarget-এর ধাঁচে। */
    private fun replaceAiTarget(text: String, isSelection: Boolean, beforeLength: Int) {
        val ic = currentInputConnection ?: return
        pushUndoSnapshot()
        if (!isSelection) {
            val before = ic.getTextBeforeCursor(10000, 0)?.length ?: beforeLength
            val after = ic.getTextAfterCursor(10000, 0)?.length ?: 0
            ic.deleteSurroundingText(before, after)
        }
        ic.commitText(text, 1)
        updateSuggestions()
    }

    /** v2.10.0 — প্রিমিয়াম গেট: AI ফিচার (ভয়েস টাইপিং,
     *  গ্রামার/টোন/রিরাইট/Ask AI/ট্রান্সলেট) শুধু ট্রায়াল বা
     *  পেইড ইউজারের জন্য। সার্ভার কনফিগার না থাকলে গেট খোলা
     *  (LicenseManager.isPremium সবসময় true) — তখন আগের
     *  আচরণ হুবহু এক থাকে। শুধু boolean চেক — ভয়েসের
     *  ভেতরের ট্রান্সক্রিপশন/রিফাইন লজিক ছোঁয়া হয়নি। */
    private fun requirePremiumAi(): Boolean {
        if (LicenseManager.isPremium(this)) return true
        toast("AI features need Premium — open the NexaKeyboard app, Account, to start your 7-day free trial")
        return false
    }

    private fun requireGeminiKey(): String? {
        val key = SettingsStore.geminiKey(this)
        if (key.isBlank()) {
            toast("Gemini API key needed — set it in NexaKeyboard settings")
            return null
        }
        return key
    }

    private fun runGrammarFix() {
        if (!requirePremiumAi()) return
        val key = requireGeminiKey() ?: return
        val (text, isSelection, length) = aiTargetText() ?: run {
            toast("Type something first")
            return
        }
        startAiBusy(SpecialKey.GRAMMAR)
        GeminiClient.fixGrammar(text, key) { corrected ->
            stopAiBusy()
            if (corrected == null) {
                toast("AI failed — try again")
                return@fixGrammar
            }
            replaceAiTarget(corrected, isSelection, length)
        }
    }

    // v2.7.4 — Tone এখন ৩টা: Original = কোনো বদল নয় (API কল
    // নয়), Refine = Gemini দিয়ে লেখা পরিষ্কার করা, Professional =
    // Gemini দিয়ে প্রফেশনাল/ফরমাল ঢঙে নতুন করে লেখা — তিনটেই
    // একই সেভ করা Gemini API কী দিয়ে (requireGeminiKey)।
    private fun runToneChange() {
        val tone = SettingsStore.tone(this)
        if (tone == "Original") {
            toast("Original — text will stay as it is")
            return
        }
        if (!requirePremiumAi()) return
        val key = requireGeminiKey() ?: return
        val (text, isSelection, length) = aiTargetText() ?: run {
            toast("Type something first")
            return
        }
        startAiBusy(SpecialKey.TONE)
        if (tone == "Professional") {
            GeminiClient.changeTone(text, "professional", key) { rewritten ->
                stopAiBusy()
                if (rewritten == null) {
                    toast("AI failed — try again")
                    return@changeTone
                }
                replaceAiTarget(rewritten, isSelection, length)
            }
        } else {
            GeminiClient.refineText(text, key) { rewritten ->
                stopAiBusy()
                if (rewritten == null) {
                    toast("AI failed — try again")
                    return@refineText
                }
                replaceAiTarget(rewritten, isSelection, length)
            }
        }
    }

    /** v2.5 — Rewrite: restate the current sentence in different
     *  words (same meaning), via Gemini. Same replace-the-sentence
     *  pattern as Grammar Fix / Tone Change. */
    private fun runRewrite() {
        if (!requirePremiumAi()) return
        val key = requireGeminiKey() ?: return
        val (text, isSelection, length) = aiTargetText() ?: run {
            toast("Type something first")
            return
        }
        startAiBusy(SpecialKey.REWRITE)
        GeminiClient.rewriteText(text, key) { rewritten ->
            stopAiBusy()
            if (rewritten == null) {
                toast("AI failed — try again")
                return@rewriteText
            }
            replaceAiTarget(rewritten, isSelection, length)
        }
    }

    /** v2.5 — Ask AI (Gemini), short Q&A only in this step: the
     *  typed sentence is the question, the short answer replaces
     *  it. No full Ask AI panel, no ChatGPT. */
    private fun runAskAi() {
        if (!requirePremiumAi()) return
        val key = requireGeminiKey() ?: return
        val (text, isSelection, length) = aiTargetText() ?: run {
            toast("Type the question first")
            return
        }
        startAiBusy(SpecialKey.ASKAI)
        GeminiClient.askAi(text, key) { answer ->
            stopAiBusy()
            if (answer == null) {
                toast("AI failed — try again")
                return@askAi
            }
            replaceAiTarget(answer, isSelection, length)
        }
    }

    /** v2.7.10 (5) — Translate-এর লক্ষ্য লেখা: ফিল্ডে লেখা
     *  সিলেক্ট করা থাকলে সিলেক্টেড অংশটুকু; না থাকলে ফিল্ডের
     *  পুরো লেখা (aiTargetText নয় — সেটা বর্তমান বাক্য নেয়)।
     *  ফেরত: (লেখা, সিলেকশন কি না, কার্সরের আগের দৈর্ঘ্য)। */
    private fun translateTargetText(): Triple<String, Boolean, Int>? {
        val ic = currentInputConnection ?: return null
        val selected = ic.getSelectedText(0)?.toString()
        if (!selected.isNullOrEmpty()) return Triple(selected, true, 0)
        val before = ic.getTextBeforeCursor(10000, 0)?.toString() ?: ""
        val after = ic.getTextAfterCursor(10000, 0)?.toString() ?: ""
        val full = before + after
        if (full.isBlank()) return null
        return Triple(full, false, before.length)
    }

    /** Translate-এর ফলাফল বসানো: সিলেকশনে commitText-ই
     *  সিলেকশন বদলে দেয়; পুরো ফিল্ডে আগে পুরো লেখাটা মুছে
     *  তারপর বসাতে হয় (কার্সর যেখানেই থাকুক)। */
    private fun replaceTranslateTarget(text: String, isSelection: Boolean, beforeLength: Int) {
        val ic = currentInputConnection ?: return
        pushUndoSnapshot()
        if (!isSelection) {
            val before = ic.getTextBeforeCursor(10000, 0)?.length ?: beforeLength
            val after = ic.getTextAfterCursor(10000, 0)?.length ?: 0
            ic.deleteSurroundingText(before, after)
        }
        ic.commitText(text, 1)
        updateSuggestions()
    }

    /** v2.7.10 (5) — Translate: সেভ করা Gemini API কী দিয়ে
     *  ভাষা চিনে অন্য ভাষায় (বাংলা<->ইংরেজি) অনুবাদ করে
     *  ফলাফলটা অটোমেটিক জায়গায় বসিয়ে দেয় (আগের লেখা
     *  ডিলিট হয়ে অনুবাদ বসে)। কী না থাকলে / Gemini ব্যর্থ
     *  হলে আসল লেখা অক্ষত থাকে; কাজ করার সময় বাটন পালস করে। */
    private fun runTranslate() {
        if (!requirePremiumAi()) return
        val key = requireGeminiKey() ?: return
        val (text, isSelection, length) = translateTargetText() ?: run {
            toast("Type something first")
            return
        }
        startAiBusy(SpecialKey.TRANSLATE)
        GeminiClient.translateText(text, key) { result ->
            stopAiBusy()
            when (result) {
                is GeminiClient.GeminiResult.Ok -> replaceTranslateTarget(result.text, isSelection, length)
                is GeminiClient.GeminiResult.Fail -> {
                    toast("Translate failed (${result.reason}) — text kept")
                }
            }
        }
    }

    // ---------- suggestions ----------

    private fun currentWord(): String {
        val text = try {
            currentInputConnection?.getTextBeforeCursor(40, 0)?.toString()
        } catch (_: Exception) {
            null
        } ?: return ""
        return currentWordFrom(text)
    }

    /** v2.10.30 — ব্যাকস্পেস স্লাইড-সিলেক্ট শুরু (Gboard-ধাঁচে,
     *  মুরাদ ১১ ডিসেম্বর ২০২৬): কার্সরের আগের লেখা ও শব্দ-
     *  সীমানা ধরে প্রথম শব্দটা শুধু সিলেক্ট করে, মোছে না।
     *  শব্দের সীমানা আগের deleteWordBeforeCursor-এর যুক্তিতেই
     *  (শব্দের পরের স্পেসসহ)। সফল হলে true; লেখা না থাকলে/
     *  composing থাকলে false (সাধারণ হোল্ড-ডিলিট চলতে থাকে,
     *  পরের MOVE-এ আবার চেষ্টা হয়)। */
    private fun beginSwipeSelect(): Boolean {
        val ic = currentInputConnection ?: return false
        if (pendingPreBase != null) {
            pendingPreBase = null
            ic.finishComposingText()
            return false
        }
        val text = textBeforeCursor()
        if (text.isEmpty()) return false
        // কার্সর থেকে পেছনে শব্দ ধরে ধরে cumulative দৈর্ঘ্য।
        val lengths = mutableListOf<Int>()
        var end = text.length
        while (end > 0) {
            val sub = text.substring(0, end)
            val trimmed = sub.trimEnd()
            if (trimmed.isEmpty()) {
                lengths.add(text.length)
                break
            }
            val idx = trimmed.indexOfLast { it == ' ' || it == '\n' || it == '\t' }
            val start = idx + 1
            lengths.add(text.length - start)
            end = start
        }
        if (lengths.isEmpty()) return false
        // কার্সরের absolute অবস্থান (সিলেকশন দেখাতে লাগে)।
        // partial/অজানা হলে -1 — তখন হাইলাইট দেখা যাবে না,
        // কিন্তু UP-এ দৈর্ঘ্য দিয়ে ডিলিট ঠিকই হবে।
        val extracted = try {
            ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
        } catch (_: Exception) {
            null
        }
        swipeSelectCursorEnd = if (extracted != null && extracted.text != null &&
            extracted.partialStartOffset < 0 && extracted.partialEndOffset < 0 &&
            extracted.selectionStart >= 0 &&
            extracted.selectionStart == extracted.selectionEnd
        ) {
            extracted.selectionStart
        } else {
            -1
        }
        swipeSelectLengths = lengths
        swipeSelectCount = 1
        swipeSelectActive = true
        // সিলেকশন চলাকালীন hold-repeat-এর অক্ষর মোছা বন্ধ।
        stopHoldRepeat()
        applySwipeSelect()
        // সাজেশন স্ট্রিপ স্বাভাবিক (মেনু) অবস্থায় ফেরে।
        stripTypingActive = false
        updateSuggestions()
        return true
    }

    /** v2.10.30 — চলতি সিলেকশন ফিল্ডে বসাও (কার্সর জানা থাকলে)। */
    private fun applySwipeSelect() {
        val ic = currentInputConnection ?: return
        val end = swipeSelectCursorEnd
        if (end < 0) return
        if (swipeSelectCount <= 0) {
            ic.setSelection(end, end)
        } else {
            val len = swipeSelectLengths[swipeSelectCount - 1]
            ic.setSelection((end - len).coerceAtLeast(0), end)
        }
    }

    /** v2.10.30 — স্লাইডের ধাপ: বামে প্রতি ২৪dp-তে আরেক শব্দ
     *  সিলেক্ট, ডানে প্রতি ২৪dp-তে এক শব্দ কম। নতুন anchor ফেরত। */
    private fun moveSwipeSelect(x: Float, anchorX: Float): Float {
        var anchor = anchorX
        val step = dp(24).toFloat()
        var changed = false
        while (x <= anchor - step && swipeSelectCount < swipeSelectLengths.size) {
            swipeSelectCount++
            anchor -= step
            changed = true
        }
        while (x >= anchor + step && swipeSelectCount > 0) {
            swipeSelectCount--
            anchor += step
            changed = true
        }
        // প্রান্তে আটকে গেলে anchor আঙুলের সাথে রাখো, যাতে
        // উল্টো দিকে সরলেই সাথে সাথে সাড়া পাওয়া যায়।
        if (swipeSelectCount >= swipeSelectLengths.size && x < anchor) anchor = x
        if (swipeSelectCount <= 0 && x > anchor) anchor = x
        if (changed) applySwipeSelect()
        return anchor
    }

    /** v2.10.30 — স্লাইড শেষ: delete=true (আঙুল তোলা) হলে
     *  সিলেক্ট অংশ মুছে যায়; delete=false (CANCEL/কীবোর্ড
     *  লুকানো) হলে কিছু মোছে না, কার্সর আগের জায়গায় ফেরে।
     *  undo snapshot DOWN-এরটাই পুরো জেসচার ধরে। */
    private fun finishSwipeSelect(delete: Boolean) {
        if (!swipeSelectActive) return
        val ic = currentInputConnection
        val count = swipeSelectCount
        val len = if (count > 0) swipeSelectLengths[count - 1] else 0
        val end = swipeSelectCursorEnd
        swipeSelectActive = false
        swipeSelectCount = 0
        swipeSelectLengths = emptyList()
        swipeSelectCursorEnd = -1
        if (ic == null) return
        if (delete && len > 0) {
            ic.finishComposingText()
            if (end >= 0) {
                // সিলেকশন বসানোই আছে — খালি কমিটে মুছে যায়,
                // কার্সর সিলেকশনের শুরুতে থাকে।
                ic.commitText("", 1)
            } else {
                ic.deleteSurroundingText(len, 0)
            }
            fieldTextMirror = null
            autoShiftSuppressed = false
            stripTypingActive = false
            updateSuggestions()
        } else if (end >= 0) {
            ic.setSelection(end, end)
        }
    }

    // v2.7.32 (1) - ফিল্ডের লেখা থেকে চলতি শব্দ: updateSuggestions()
    // একবার পড়া ১০০-অক্ষরের লেখা থেকেও এটাই ব্যবহার হয় (শেষ ৪০)।
    private fun currentWordFrom(before: String?): String {
        val text = before ?: return ""
        val idx = text.indexOfLast {
            it == ' ' || it == '\n' || it == '\t' || it == ',' ||
                it == '.' || it == '।' || it == '!' || it == '?'
        }
        return if (idx >= 0) text.substring(idx + 1) else text
    }

    // ---------- v2.7.13 (১) — শেখা সাজেশন ----------
    // কীবোর্ড মুরাদের লেখা থেকে শেখে: কোন শব্দ বেশি লেখেন
    // (ফ্রিকোয়েন্সি) আর কোন শব্দের পর কোনটা লেখেন (bigram)।
    // শেখা সম্পূর্ণ ফোনের ভেতরেই (SettingsStore — JSON);
    // সুইচ বন্ধ থাকলে শেখাও বন্ধ, সাজেশনেও আসবে না।
    private var learnedWordsCache: MutableMap<String, SettingsStore.LearnedWord>? = null
    private var learnedBigramsCache: MutableList<SettingsStore.LearnedBigram>? = null
    // v2.7.42 (1d) — শেখা সেভ ব্যাচ করা: প্রতি শব্দে JSON
    // সেভ নয় — মেমরিতে জমিয়ে ২ সেকেন্ড ডিবাউন্স / ২০ শব্দ /
    // কীবোর্ড বন্ধে সেভ।
    private var learnSavePending = false
    private var learnUnsavedCount = 0
    private val learnSaveHandler = Handler(Looper.getMainLooper())
    private val learnSaveRunnable = Runnable { flushLearnedSave() }

    private fun ensureLearnedLoaded() {
        if (learnedWordsCache == null) {
            learnedWordsCache = SettingsStore.learnedWords(this)
                .associateBy { it.word.lowercase() }.toMutableMap()
        }
        if (learnedBigramsCache == null) {
            learnedBigramsCache = SettingsStore.learnedBigrams(this).toMutableList()
        }
    }

    /** শেখার যোগ্য শব্দ: অন্তত ২ অক্ষর, ৩০-এর বেশি নয়, অন্তত একটা অক্ষর থাকতে হবে (সংখ্যা/চিহ্ন-শুধু নয়)। */
    private fun isLearnWordOk(word: String): Boolean {
        if (word.length < 2 || word.length > 30) return false
        return word.any { it.isLetter() }
    }

    /** চলতি শব্দটা শেষ হলো (স্পেস/দাঁড়ি/এন্টার/সাজেশন-ট্যাপ) — শেখো: ফ্রিকোয়েন্সি + আগের শব্দের সাথে bigram। */
    /** v2.7.42 (1d) — বাকি থাকা শেখা ডেটা এখনই সেভ করো
     *  (কীবোর্ড বন্ধ / ধ্বংসের সময়)। */
    private fun flushLearnedSave() {
        if (!learnSavePending) return
        learnSavePending = false
        learnUnsavedCount = 0
        learnSaveHandler.removeCallbacks(learnSaveRunnable)
        ensureLearnedLoaded()
        SettingsStore.saveLearnedWords(this, learnedWordsCache!!.values.toList())
        SettingsStore.saveLearnedBigrams(this, learnedBigramsCache!!)
    }

    private fun learnCommittedWord(word: String, prevWord: String) {
        if (!SettingsStore.isLearnEnabled(this)) return
        if (!isLearnWordOk(word)) return
        ensureLearnedLoaded()
        val key = word.lowercase()
        val words = learnedWordsCache!!
        val old = words[key]
        words[key] = SettingsStore.LearnedWord(word, (old?.count ?: 0) + 1)
        val prev = prevWord.trim()
        if (prev.isNotEmpty() && isLearnWordOk(prev)) {
            val bigrams = learnedBigramsCache!!
            val idx = bigrams.indexOfFirst { it.prev.lowercase() == prev.lowercase() && it.next.lowercase() == key }
            if (idx >= 0) {
                val b = bigrams[idx]
                bigrams[idx] = b.copy(count = b.count + 1)
            } else {
                bigrams.add(SettingsStore.LearnedBigram(prev, word, 1))
            }
        }
        // v2.7.42 (1d) — প্রতি শব্দে JSON সেভ নয়: মেমরিতে
        // জমিয়ে রাখো, ২ সেকেন্ড বিরতিতে / ২০ শব্দে / কীবোর্ড
        // বন্ধে সেভ হবে (flushLearnedSave)।
        learnSavePending = true
        learnUnsavedCount++
        learnSaveHandler.removeCallbacks(learnSaveRunnable)
        if (learnUnsavedCount >= 20) flushLearnedSave()
        else learnSaveHandler.postDelayed(learnSaveRunnable, 2000)
    }

    /** ফিল্ডে কার্সরের আগের শব্দ (চলতি শব্দটা বাদে)। */
    private fun wordBeforeCurrentWord(current: String): String {
        val text = currentInputConnection?.getTextBeforeCursor(80, 0)?.toString() ?: return ""
        var t = text
        if (current.isNotEmpty() && t.endsWith(current)) t = t.substring(0, t.length - current.length)
        t = t.trimEnd()
        val idx = t.indexOfLast { it == ' ' || it == '\n' || it == '\t' || it == ',' || it == '.' || it == '।' || it == '!' || it == '?' }
        return if (idx >= 0) t.substring(idx + 1) else t
    }

    /** চলতি শব্দটা শেখো — স্পেস/দাঁড়ি/এন্টার চাপার ঠিক আগে ডাকো (শব্দটা এখনো ফিল্ডে আছে)। */
    private fun learnCurrentWord() {
        if (!SettingsStore.isLearnEnabled(this)) return
        // v2.7.32 (1) - ফিল্ডের লেখা একবারই পড়ো (১০০ অক্ষর): চলতি
        // শব্দ (শেষ ৪০), পড়া-যায়-কিনা, আর পুরো টোকেন — তিনটেই
        // এই এক read থেকে। null (WhatsApp) মানে word "" + অপঠনযোগ্য।
        val beforeText = try {
            currentInputConnection?.getTextBeforeCursor(100, 0)?.toString()
        } catch (_: Exception) {
            null
        }
        val word = currentWordFrom(beforeText?.takeLast(40))
        if (word.isEmpty()) return
        learnCommittedWord(word, wordBeforeCurrentWord(word))
    }

    /** চলতি prefix-এর সাথে মিলে এমন শেখা শব্দ — ফ্রিকোয়েন্সি বেশি আগে; টাইপ করা শব্দ ক্যাপিটালে শুরু হলে সাজেশনও ক্যাপিটালে। */
    private fun learnedPrefixSuggestions(prefix: String): List<String> {
        ensureLearnedLoaded()
        return learnedPrefixSuggestionsFrom(prefix, learnedWordsCache)
    }

    /** v2.7.42 (1c-i) — learnedPrefixSuggestions-এর pure রূপ:
     *  দেওয়া ম্যাপ (স্ন্যাপশট) থেকে মেলায় — লাইভ ক্যাশে
     *  ছোঁয় না, তাই ব্যাকগ্রাউন্ড থ্রেড থেকে ডাকা যায়। */
    private fun learnedPrefixSuggestionsFrom(prefix: String, words: Map<String, SettingsStore.LearnedWord>?): List<String> {
        if (words == null) return emptyList()
        val lower = prefix.lowercase()
        val capitalised = prefix.isNotEmpty() && prefix[0].isUpperCase()
        // v2.7.32 (1) - ক্যাশের কি-ই ছোট হাতের শব্দ (associateBy-তে
        // বানানো) — কি দিয়ে মেলাও, প্রতিটা এন্ট্রি নতুন করে
        // lowercase() নয়। আউটপুট আগের হুবহু।
        return words
            .filter { it.key.startsWith(lower) && it.key != lower }
            .values
            .sortedByDescending { it.count }
            .take(3)
            .map { if (capitalised) it.word.replaceFirstChar { c -> c.uppercaseChar() } else it.word }
    }

    /** আগের শব্দের পর যা লেখেন — bigram (যেমন "ভালো"-র পর "আছেন")। */
    // v2.7.18 (৮ বাতিল) — next-word ডিসপ্লে বাইপাস করা
    // হলো (updateSuggestions আর এটা ডাকে না); ডাটা
    // সংগ্রহ অক্ষত।
    private fun learnedNextWords(prevWord: String): List<String> {
        if (prevWord.isEmpty()) return emptyList()
        ensureLearnedLoaded()
        val prevLower = prevWord.lowercase()
        return learnedBigramsCache!!
            .filter { it.prev.lowercase() == prevLower }
            .sortedByDescending { it.count }
            .take(3)
            .map { it.next }
    }

    // v2.7.42 (1c-i) — ব্যাকগ্রাউন্ড সাজেশন গণনার ফল।
    private data class SuggestionComputeResult(
        val slots: List<SuggestionSlot>,
        val dictCenterSlot: SuggestionSlot?,
        val boldFlags: List<Boolean>
    )

    /** v2.7.42 (1c-i) — স্ন্যাপশট দিয়ে ডিকশনারিতে আছে কিনা
     *  (isInAnyDictionary-এর মতোই, কিন্তু লাইভ ফিল্ড নয় —
     *  ব্যাকগ্রাউন্ড থ্রেড থেকে ডাকার জন্য)। */
    private fun isKnownWordSnapshot(
        word: String,
        dictSet: Set<String>,
        learnedDictSet: Set<String>,
        learnedWords: Map<String, SettingsStore.LearnedWord>?
    ): Boolean {
        if (word.isEmpty()) return false
        val lower = word.lowercase()
        if (SuggestionEngine.isKnownWord(word)) return true
        if (lower in dictSet) return true
        if (lower in learnedDictSet) return true
        return learnedWords?.containsKey(lower) == true
    }

    /** v2.7.42 (1c-i) — সাজেশন গণনা (ব্যাকগ্রাউন্ড থ্রেডে):
     *  শেখা prefix + ইঞ্জিন (prefix/fuzzy) + স্লট সাজানো +
     *  বোল্ড-ফ্ল্যাগ। শুধু দেওয়া স্ন্যাপশট/মান পড়ে — লাইভ
     *  মিউটেবল ডেটা ছোঁয় না (থ্রেড-নিরাপদ)। ভিউয়ে হাত দেয় না। */
    private fun computeSuggestions(
        word: String,
        fullToken: String,
        isBangla: Boolean,
        enabled: Boolean,
        learnOn: Boolean,
        dictExpansion: String?,
        dictEntriesSnap: List<SettingsStore.DictionaryEntry>,
        learnedDictSnap: List<String>,
        learnedWordsSnap: Map<String, SettingsStore.LearnedWord>?
    ): SuggestionComputeResult {
        val learnedEntry: String? = if (learnOn) learnedSuggestionFor(fullToken, learnedDictSnap) else null
        val learnedPrefix = if (learnOn && word.isNotEmpty()) learnedPrefixSuggestionsFrom(word, learnedWordsSnap) else emptyList()
        val engineList = if (enabled && word.length >= 1) SuggestionEngine.suggest(word, isBangla) else emptyList()
        // v2.7.18 — ৩ স্লট ভরার ক্রম (v2.7.29-এ save-candidate
        // তোলা): ডিকশনারি এক্সপ্যানশন, Learned এন্ট্রি, টাইপ
        // করা শব্দ, prefix কমপ্লিশন, fuzzy সংশোধন, শেখা শব্দ।
        // বাম স্লটে টাইপ করা শব্দ আগের মতোই। next-word অফ।
        val merged = (engineList + learnedPrefix).distinctBy { it.lowercase() }
        val slotList = mutableListOf<SuggestionSlot>()
        if (dictExpansion != null) slotList.add(SuggestionSlot(dictExpansion, dictExpansion, SuggestionSlotKind.DICT))
        if (learnedEntry != null) slotList.add(SuggestionSlot(learnedEntry, learnedEntry, SuggestionSlotKind.LEARNED))
        if (word.isNotEmpty()) slotList.add(SuggestionSlot(word, word, SuggestionSlotKind.NORMAL))
        for (s in merged) slotList.add(SuggestionSlot(s, s, SuggestionSlotKind.NORMAL))
        val seenSlotValues = mutableSetOf<String>()
        val baseSlots = slotList.filter { seenSlotValues.add(it.value.lowercase()) }.take(3).toMutableList()
        // v2.10.12 (12) — সাজেশনে ইমোজি (Gboard-ধাঁচে): টাইপ করা
        // শব্দের অর্থের ইমোজি থাকলে ৩ স্লটের একটায় দেখাবে —
        // খালি থাকলে যোগ, ভরা থাকলে শেষ স্লটের জায়গায় (মাঝের
        // সেরা স্লট অক্ষত; বোল্ড নয়, '+'-ও নয়)।
        val emojiForWord = if (word.isNotEmpty()) EmojiNames.emojiForWord(word) else null
        val slots: List<SuggestionSlot> = if (emojiForWord != null &&
            baseSlots.none { it.value == emojiForWord }
        ) {
            val emojiSlot = SuggestionSlot(emojiForWord, emojiForWord, SuggestionSlotKind.EMOJI)
            if (baseSlots.size < 3) baseSlots.add(emojiSlot) else baseSlots[2] = emojiSlot
            baseSlots
        } else baseSlots
        val dictCenterSlot = slots.firstOrNull { it.kind == SuggestionSlotKind.DICT || it.kind == SuggestionSlotKind.LEARNED }
        val dictSet = dictEntriesSnap.flatMap { listOf(it.word.lowercase(), it.shortcut.lowercase()) }.toSet()
        val learnedDictSet = learnedDictSnap.map { it.lowercase() }.toSet()
        val boldFlags = slots.map { isKnownWordSnapshot(it.value, dictSet, learnedDictSet, learnedWordsSnap) }
        return SuggestionComputeResult(slots, dictCenterSlot, boldFlags)
    }

    /** v2.7.42 (1c-i) — ব্যাকগ্রাউন্ড গণনার ফল মূল থ্রেডে
     *  ভিউয়ে বসাও (আগে updateSuggestions-এর ভেতরে সিঙ্ক্রোনাস
     *  হতো — গণনা আর ভিউ-আপডেট আলাদা হলো)। word = যে শব্দের
     *  জন্য এই ফল। */
    private fun applySuggestionResult(gen: Int, result: SuggestionComputeResult, word: String) {
        if (gen != suggestionGen) return
        val slots = result.slots
        suggestionSlots = slots
        dictCenterSlot = result.dictCenterSlot
        dictCenterSlot?.let {
            val (centerText, centerSize) = dictCenterDisplay(it.display)
            dictCenterView?.text = centerText
            dictCenterView?.textSize = centerSize
        } ?: run { dictCenterView?.text = "" }
        // v2.7.29 (১) — মাঝের স্লট সেরাই থাকে (অবস্থান
        // দিয়ে); বোল্ড আর এর উপর নির্ভর করে না।
        val middleIsBest = slots.size >= 2 && word.isNotEmpty()
        // v2.7.23 (৯) — দুই লাইনের স্লট আছে কিনা (নিচে
        // স্ট্রিপের উচ্চতা বাড়ানোর জন্য)।
        var twoLineSlot = false
        for (i in suggestionViews.indices) {
            val slot = slots.getOrNull(i)
            val isBold = result.boldFlags.getOrNull(i) == true
            val addable = slot != null && !isBold && slot.kind != SuggestionSlotKind.EMOJI
            val (slotText, slotSize) = slot?.let {
                when (it.kind) {
                    SuggestionSlotKind.LEARNED -> learnedDisplay(it.display, slotView = suggestionViews[i], addPlus = addable)
                    SuggestionSlotKind.EMOJI -> it.display to suggestionTextSp()
                    else -> normalSlotDisplay(it.display, suggestionViews[i], addPlus = addable)
                }
            } ?: ("" to suggestionTextSp())
            // '+' সুপারস্ক্রিপ্ট (ছোট করে, উপরে) — শুধু ডিসপ্লেতে।
            val displayText: CharSequence = if (addable && slotText.isNotEmpty()) {
                SpannableStringBuilder(slotText).apply {
                    val plusStart = length
                    append("+")
                    setSpan(SuperscriptSpan(), plusStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(RelativeSizeSpan(0.6f), plusStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            } else slotText
            suggestionViews[i].text = displayText
            suggestionViews[i].textSize = slotSize
            // Long entry (email) shows on two lines, split
            // before @; the real value stays in suggestionSlots.
            suggestionViews[i].maxLines = if (slotText.contains('\n')) 2 else 1
            if (slotText.contains('\n')) twoLineSlot = true
            suggestionViews[i].visibility = if (slotText.isNotEmpty()) View.VISIBLE else View.GONE
            // v2.7.29 (১) — বোল্ড মানে ডিকশনারিতে আছে
            // (বিল্ট-ইন / ম্যানুয়াল / Learned / অটো-শেখা);
            // না থাকলে নরমাল। মাঝের স্লট সেরাই থাকে —
            // অবস্থান দিয়ে, বোল্ড দিয়ে নয়।
            suggestionViews[i].setTypeface(null, if (isBold) Typeface.BOLD else Typeface.NORMAL)
        }
        // v2.7.23 (৯) — দুই লাইনের স্লট দেখা গেলে স্ট্রিপের
        // মাঝের কন্টেইনারের ৩২dp ছাদ তুলে দাও (WRAP_CONTENT),
        // নইলে দ্বিতীয় লাইন ("@gmail.com") ছাদের নিচে কাটা
        // পড়ে; এক লাইনে ফিরলে আবার ৩২dp।
        // v2.7.24 (২) — ডিকশনারি সেন্টার-ডিসপ্লে এক লাইনে:
        // লুকানো ৩-স্লট বক্সের দুই লাইনের জন্য center-এর
        // উচ্চতা বাড়বে না।
        if (dictCenterSlot != null) twoLineSlot = false
        val centerLp = toolbarCenterView?.layoutParams as? LinearLayout.LayoutParams
        if (centerLp != null) {
            val wantHeight = if (twoLineSlot) LinearLayout.LayoutParams.WRAP_CONTENT else dp(stripHeightDp())
            if (centerLp.height != wantHeight) {
                centerLp.height = wantHeight
                toolbarCenterView?.layoutParams = centerLp
            }
        }
        for (i in suggestionDividers.indices) {
            suggestionDividers[i].visibility =
                if (slots.getOrNull(i) != null && slots.getOrNull(i + 1) != null) View.VISIBLE else View.GONE
        }
        updateClipboardChip()
        updateStripState()
        // v2.7.31 — শিফটের চেহারা (তীর+লেবেল) একটাই
        // ফাংশন থেকে (refreshShiftVisual) — onUpdateSelection-ও
        // একই ফাংশন ডাকে, তাই তীর/লেবেল/টাইপ সবসময় মেলে।
        refreshShiftVisual()
    }

    // v2.10.18 (1) — ট্যাপ-সংশোধন: কার্সর শব্দের ভেতরে থাকলে
    // পুরো শব্দ (আগে+পরে) আর তার পরে-অংশের দৈর্ঘ্য — সাজেশন
    // ট্যাপে পুরো শব্দটাই বদলাবে।
    private var tapCorrectionWord: String? = null
    private var tapCorrectionAfterLen: Int = 0
    // v2.10.19 (3) — সাজেশন ট্যাপের অটো-স্পেস: সাজেশন
    // বসানোর পর একটা স্পেস আসে; তার ঠিক পরে ডট/দাঁড়ি
    // চাপলে এই স্পেসটাই মুছে চিহ্নটা শব্দের গায়ে বসবে
    // ("word." / "শব্দ।")। শুধু অটো-স্পেসেই সেট হয় —
    // অন্য যেকোনো কি-তে মুছে যায়; ব্যবহারকারীর নিজের
    // স্পেস কখনো মুছবে না।
    private var suggestionSpacePending = false
    // v2.10.18 (3) — কপি করা লেখা থেকে আলাদা করা নম্বর/ইমেইল
    // (সাজেশন বারের আলাদা চিপে) আর তাদের ভিউ।
    private var clipboardEntityTexts: List<String> = emptyList()
    // v2.10.30 — entity চিপের ধরন (true=ইমেইল, false=ফোন)
    // আর আইকন ভিউ — ধরন অনুযায়ী ফোন/খাম আইকন বসে।
    private var clipboardEntityIsEmail: List<Boolean> = emptyList()
    private var clipboardEntityChipViews: List<LinearLayout> = emptyList()
    private var clipboardEntityChipTextViews: List<TextView> = emptyList()
    private var clipboardEntityChipIconViews: List<ImageView> = emptyList()

    private fun updateSuggestions() {
        // v2.7.7 — সাজেশন বার আর আলাদা সারি নয় (৬ নম্বর) —
        // শব্দের সাজেশন এখন টুলবারের একটাই স্ট্রিপে দেখায়
        // (updateStripState); SuggestionEngine-এর লজিক অক্ষত।
        val isBangla = mode == Mode.BANGLA
        val enabled = if (isBangla) autocorrectBangla else autocorrectEnglish
        // v2.7.32 (1) — ফিল্ডের লেখা একবারই পড়ো (১০০ অক্ষর): চলতি
        // শব্দ (শেষ ৪০), পড়া-যায়-কিনা, আর পুরো টোকেন — তিনটেই
        // এই এক read থেকে। null (WhatsApp) মানে word "" + অপঠনযোগ্য।
        val beforeText = try {
            currentInputConnection?.getTextBeforeCursor(100, 0)?.toString()
        } catch (_: Exception) {
            null
        }
        val word = currentWordFrom(beforeText?.takeLast(40))
        val fieldReadable = beforeText != null
        // v2.7.28 (১) — L4 bootstrap ঠিক: latch-এর
        // early-return-এর আগেই ক্লিপবোর্ড পড়ো — নইলে
        // latch আর্ম থাকলে (fresh open / WhatsApp সার্চ)
        // clipboardFullText কখনোই সেট হয় না, চিপ আসে না
        // (v2.7.27-এর S1-এ ভাঙা)। পেস্ট-করা লেখা ফেরে না —
        // updateClipboardChip() নিজেই pasted-দাগ দেখে।
        updateClipboardChip()
        // v2.7.29 (২) / v2.7.31 — শিফটের চেহারা (তীর+লেবেল)
        // latch-এর আগেই হিসাব করো (v2.7.28-এর চিপ-প্যাটার্ন):
        // খোলার সময় L4 early-return-এ refreshShiftVisual()
        // না চললে তীর/লেবেল ডিফল্ট/পুরনো চেহারা দেখায়, অথচ
        // টাইপ ক্যাপিটাল হয় — তীর, লেবেল আর টাইপ মেলে না।
        // স্ট্রিপ/latch-এ হাত নেই।
        refreshShiftVisual()
        // v2.10.18 (1) — ট্যাপ-সংশোধন: কার্সর শব্দের ভেতরে
        // থাকলে (কার্সরের পরেও শব্দ চলছে) পুরো শব্দের
        // সংশোধন সাজেশনে দেখাও — Gboard-ধাঁচে। টাইপের
        // নরমাল ফ্লো নয়, সিঙ্ক্রোনাস (ট্যাপে সাথে সাথে)।
        tapCorrectionWord = null
        tapCorrectionAfterLen = 0
        val afterText = try {
            currentInputConnection?.getTextAfterCursor(40, 0)?.toString()
        } catch (_: Exception) {
            null
        }
        val afterWord = afterText?.takeWhile { it.isLetterOrDigit() } ?: ""
        if (afterWord.isNotEmpty()) {
            val fullWord = word + afterWord
            if (fullWord.length >= 2) {
                val corrections = SuggestionEngine.suggest(fullWord, isBangla)
                    .filter { !it.equals(fullWord, ignoreCase = true) }
                if (corrections.isNotEmpty()) {
                    // in-flight async ফল বাতিল (gen বাড়িয়ে)।
                    ++suggestionGen
                    tapCorrectionWord = fullWord
                    tapCorrectionAfterLen = afterWord.length
                    stripLatchedToMenus = false
                    stripTypingActive = true
                    val tapSlots = (listOf(fullWord) + corrections)
                        .distinctBy { it.lowercase() }.take(3)
                        .map { SuggestionSlot(it, it, SuggestionSlotKind.NORMAL) }
                    suggestionSlots = tapSlots
                    dictCenterSlot = null
                    dictCenterView?.text = ""
                    for (i in suggestionViews.indices) {
                        val slot = tapSlots.getOrNull(i)
                        suggestionViews[i].text = slot?.display ?: ""
                        suggestionViews[i].textSize = suggestionTextSp()
                        suggestionViews[i].visibility = if (slot != null) View.VISIBLE else View.GONE
                        suggestionViews[i].setTypeface(
                            null,
                            if (slot != null && SuggestionEngine.isKnownWord(slot.value)) Typeface.BOLD else Typeface.NORMAL
                        )
                    }
                    for (i in suggestionDividers.indices) {
                        suggestionDividers[i].visibility =
                            if (tapSlots.getOrNull(i) != null && tapSlots.getOrNull(i + 1) != null) View.VISIBLE else View.GONE
                    }
                    updateStripState()
                    refreshShiftVisual()
                    return
                }
            }
        }
        // v2.7.24 (৩) — ফিল্ডের লেখা পড়া না গেলে (WhatsApp
        // সার্চ: getTextBeforeCursor null) সাজেশন কখনোই
        // আসতে পারে না — তবু stripTypingActive=true স্ট্রিপকে
        // সাজেশন অবস্থায় আটকে রাখত ("m" আটকে থাকা)। পড়া
        // না গেলে টাইপিং-অবস্থা সাফ করো — টুলবার দৃশ্যমান
        // থাকে, স্ট্রিপ আটকায় না।
        if (word.isEmpty() && !fieldReadable) {
            stripTypingActive = false
            // v2.7.26 (L3) — অপঠনযোগ্য ফিল্ডে মেনুতে ফিরলেও
            // latch বসাও (ডিলিট/ব্যাক-হোল্ডের tick-এও ফিরবে না)।
            stripLatchedToMenus = true
        }
        // v2.7.25 (F3) — শব্দ খালি + ফিল্ড অপঠনযোগ্য হলে
        // শুরুতেই স্পষ্টভাবে সব সাজেশন-ভিউ মুছে দাও
        // (স্লট-লুপের ওপর ভরসা নয় — stale "m" যেন আর
        // দেখাতে না পারে)।
        if (word.isEmpty() && !fieldReadable) {
            for (v in suggestionViews) v.text = ""
            dictCenterView?.text = ""
            dictCenterSlot = null
        }
        // v2.7.26 (L4) — latch: একবার মেনুতে আটকালে নতুন
        // অক্ষর না টাইপ করা পর্যন্ত সাজেশন গণনাই করো না —
        // ভিউ মুছে, স্লট খালি করে, মেনুতে ফিরে যাও। ডিলিট/
        // ব্যাক-হোল্ডের tick, ফিল্ড-রিফ্রেশ — কোনো পথেই
        // সাজেশন ফিরে আসতে পারবে না (দোলা/ব্লিংক বন্ধ)।
        // ক্লিপবোর্ড চিপ (শব্দ খালি থাকলে) ল্যাচের বাইরে —
        // কপি করা লেখার চিপ দেখাতে নরমাল ফ্লো চলবে (শব্দ
        // খালি হলে সাজেশন আসে না, তাই দোলা ফেরে না)।
        if (stripLatchedToMenus && !stripTypingActive &&
            !(clipboardFullText != null && word.isEmpty())
        ) {
            // v2.7.43 (3) — ফ্ল্যাশ চলমান সাজেশন/ডিকশনারি-ট্যাপের
            // ক্ষেত্রে ভিউ মুছো না: কমিটের updateSuggestions()
            // ভিউ মুছলে ধূসর ফ্ল্যাশটাই উধাও হবে — ক্লিনআপ
            // ফ্ল্যাশ-রানেবলের হাতে (১২০ms পরে)।
            if (stripFlashView != null && stripFlashViewIsStripContent) return
            for (v in suggestionViews) v.text = ""
            dictCenterView?.text = ""
            dictCenterSlot = null
            suggestionSlots = emptyList()
            updateStripState()
            return
        }
        // v2.7.9 (৫) — ডিকশনারি: চলতি ওয়ার্ডটা সেভ করা
        // শর্টকাটের সাথে হুবহু মিললে এক্সপ্যানশনটা অগ্রাধিকারের
        // স্লটে (প্রথমে) দেখাবে — অটোকারেক্ট অন/অফ যাই হোক।
        // ক্লিক করলে onSuggestionClicked শর্টকাটটা মুছে পুরো
        // শব্দটা বসায় (আগের মতোই)।
        // v2.7.12 (১) — শর্টকাট ম্যাচিং case-insensitive:
        // ক্যাপিটালে সেভ করা শর্টকাট স্মলে লিখলেও মিলবে
        // (সেভ করা শর্টকাটের কেস বদলায় না)।
        val dictExpansion = dictionaryEntries.firstOrNull { it.shortcut.equals(word, ignoreCase = true) }?.word
        dictionaryExpansion = dictExpansion
        // v2.7.42 (1c-i) — সাজেশন গণনা ব্যাকগ্রাউন্ডে: সস্তা
        // জিনিস (ডিকশনারি এক্সপ্যানশন, Learned এন্ট্রি) এখানেই,
        // ভারী গণনা (শেখা prefix + ইঞ্জিন fuzzy) ব্যাকগ্রাউন্ড
        // থ্রেডে — টাইপিং কখনো অপেক্ষা করে না।
        val learnOn = SettingsStore.isLearnEnabled(this)
        val fullToken = extractFullToken(beforeText ?: "")
        val learnedEntry: String? = if (learnOn) learnedSuggestionFor(fullToken, learnedDictionaryEntries) else null
        // v2.10.36-dict-prefix-removed — ডিকশনারির লেখা শুধু
        // নির্দিষ্ট শর্টকাট কোডের হুবহু মিলেই আসবে (মুরাদ);
        // সংখ্যা/চিহ্ন টোকেনে prefix-মিল তোলা হলো।
        if (word.isEmpty() && dictExpansion == null && learnedEntry == null) {
            // কিছুই গণনার নেই — সিঙ্ক্রোনাসভাবে খালি করো।
            suggestionSlots = emptyList()
            dictCenterSlot = null
            for (v in suggestionViews) v.text = ""
            dictCenterView?.text = ""
            updateStripState()
            refreshShiftVisual()
            return
        }
        val gen = ++suggestionGen
        // পুরনো স্লট/ভিউ সিঙ্ক্রোনাসভাবে খালি করো — stale
        // ট্যাপে ভুল শব্দ বসবে না (নতুন ফল ~মিলিসেকেন্ডে আসে)।
        // updateStripState ডাকো না — স্ট্রিপের দৃশ্যমান অবস্থা
        // বদলাবে না; ফল এলে apply-ই করবে।
        suggestionSlots = emptyList()
        dictCenterSlot = null
        for (v in suggestionViews) v.text = ""
        dictCenterView?.text = ""
        val dictEntriesSnap = dictionaryEntries.toList()
        val learnedDictSnap = learnedDictionaryEntries.toList()
        val learnedWordsSnap = if (learnOn) { ensureLearnedLoaded(); learnedWordsCache?.toMap() } else null
        val wordSnap = word
        val isBanglaSnap = isBangla
        val enabledSnap = enabled
        val dictExpansionSnap = dictExpansion
        val fullTokenSnap = fullToken
        val bg = suggestionBgHandler
        if (bg == null) {
            // ব্যাকগ্রাউন্ড থ্রেড নেই (অস্বাভাবিক) — আগের মতো সিঙ্ক্রোনাস গণনা।
            val result = computeSuggestions(wordSnap, fullTokenSnap, isBanglaSnap, enabledSnap, learnOn, dictExpansionSnap, dictEntriesSnap, learnedDictSnap, learnedWordsSnap)
            applySuggestionResult(gen, result, wordSnap)
            return
        }
        bg.removeCallbacksAndMessages(null)
        bg.post {
            val result = computeSuggestions(wordSnap, fullTokenSnap, isBanglaSnap, enabledSnap, learnOn, dictExpansionSnap, dictEntriesSnap, learnedDictSnap, learnedWordsSnap)
            voiceDotsHandler.post { applySuggestionResult(gen, result, wordSnap) }
        }
    }

    /** v2.7.7 — ইউনিফায়েড স্ট্রিপের অবস্থা (৩/৪/৫ নম্বর):
     *  MENUS = টুলবারের ফিচার আইকন; SUGGESTIONS = টাইপের
     *  সময় ওয়ার্ড সাজেশন; VOICE = ভয়েস চলার সময়
     *  "এখনই বলুন"/"লেখা হচ্ছে" (center-এ, v2.7.35 (6));
     *  v2.7.18 — "."-এর পর currentWord() খালি হলেও
     *  স্ট্রিপ নিজে মেনুতে ফেরে না (টুলবার ফেরে শুধু স্পেসে)।
     *  সময় সাজেশন থাকলে সেটাই জেতে (চিপ নয়) — Gboard-ধাঁচে। */
    private enum class StripState { MENUS, SUGGESTIONS, VOICE, CHIP }

    /** v2.7.26 (N1) — আপডেটের নোটিশ: ভার্সন বদলালে কীবোর্ড
     *  প্রথমবার খুললেই একবার Toast দেখাও ("NexaKeyboard vX —
     *  নতুন ভার্সন ইনস্টল হয়েছে"), যাতে Settings না খুলেই
     *  বোঝা যায় নতুন ভার্সন এসেছে। প্রতি ভার্সনে একবারই —
     *  দেখানো ভার্সন lastShownVersion-এ রাখা হয়। */
    private fun maybeShowUpdateNotice() {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: return
        } catch (e: Exception) {
            return
        }
        val prefs = SettingsStore.prefs(this)
        if (prefs.getString("lastShownVersion", null) == version) return
        prefs.edit().putString("lastShownVersion", version).apply()
        toast("NexaKeyboard v$version — নতুন ভার্সন ইনস্টল হয়েছে")
    }

    /** v2.7.25 (F0) — জোর-করে মেনুতে ফেরা (forced return):
     *  ট্যাপ/অপঠনযোগ্য ফিল্ডে স্ট্রিপের সব দৃশ্যমান লেখা মুছে
     *  টুলবার ফেরাও — স্লট-ডেটা ছোঁয়া হয় না (কমিটের জন্য
     *  লাগতে পারে), শুধু ভিউ আর অবস্থা পরিষ্কার হয়। */
    private fun forceStripToMenus() {
        // v2.7.26 (L2) — মেনুতে ফেরার সাথে latch বসাও:
        // নতুন অক্ষর না টাইপ করা পর্যন্ত সাজেশন ফিরবে না।
        stripLatchedToMenus = true
        stripTypingActive = false
        dictCenterSlot = null
        for (v in suggestionViews) v.text = ""
        dictCenterView?.text = ""
        updateStripState()
    }

    private fun currentStripState(): StripState {
        if (toolbarPanelOpen || modePanelOpen) return StripState.MENUS
        if (isVoiceListening || micAnimState != 0 || voiceFileProcessing) return StripState.VOICE
        // v2.7.8 (৮) — "কোন ভয়েস ইনপুট পাওয়া যায়নি" লেখা
        // দেখানোর সময়ও স্ট্রিপ VOICE অবস্থায় থাকে (স্ট্যাটাস
        // ভিউটা দেখায়), তারপর মেনু ফিরে আসে।
        if (voiceNoInputActive) return StripState.VOICE
        // v2.7.48 (2a) — Clipboard মোডে স্ট্রিপে
        // সবসময় টুলবার (MENUS): টাইপিং/সাজেশন/চিপ নয় —
        // নইলে পুরনো সাজেশন বা কপি-চিপ টুল লুকিয়ে ফেলত।
        // v2.10.9 (7) — EMOJI মোডেও তাই: সাজেশন/চিপ
        // ইমোজি বাটন লুকিয়ে ফেললে দ্বিতীয় ট্যাপে বন্ধ করা যেত না।
        if (mode == Mode.CLIPBOARD || mode == Mode.EMOJI) return StripState.MENUS
        // v2.7.25 (F4) — শব্দ খালি + ফিল্ড অপঠনযোগ্য হলে
        // stale ভিউ-টেক্সট দেখে SUGGESTIONS-এ যেও না —
        // সরাসরি MENUS (voice-চেকগুলো আগেই হয়ে গেছে)।
        // v2.7.28 (১) — F4-তে চিপের ছাড়: কপি করা লেখা
        // থাকলে MENUS নয়, CHIP (নইলে WhatsApp সার্চে নতুন
        // কপির চিপ কখনোই আসত না — L4-ঠিকের পরও)। শব্দ
        // খালি বলে স্লট/সাজেশন-ভিউ খালি থাকে, তাই "m"-
        // আটকা ফেরে না — শুধু চিপ দেখায়।
        if (currentWord().isEmpty() && !isFieldTextReadable() && clipboardFullText == null) return StripState.MENUS
        // v2.7.18 — টাইপ শুরু হলে স্ট্রিপ সাজেশন অবস্থায়
        // থাকে ("." -র পরও মেনু নিজে থেকে ফেরে না) — টুলবার
        // ফেরে শুধু স্পেসবার চাপলে (stripTypingActive দেখো)।
        if (stripTypingActive) return StripState.SUGGESTIONS
        if (suggestionViews.any { it.text.isNotEmpty() }) return StripState.SUGGESTIONS
        if (clipboardFullText != null) return StripState.CHIP
        return StripState.MENUS
    }

    private fun updateStripState() {
        val center = toolbarCenterView ?: return
        val state = currentStripState()
        val showCenter = state != StripState.MENUS
        for (view in toolbarButtonViews.values) {
            view.visibility = if (showCenter) View.GONE else View.VISIBLE
        }
        // v2.10.10 — মাঝের টুলের ওভারলে সারিটাও টুলগুলোর
        // সাথেই লুকায়/দেখায় (সাজেশন/ভয়েস সেন্টার দেখা
        // গেলে সারি GONE — নইলে খালি সারি টুলবারের উপরে
        // থেকে টাচ আটকাতে পারে)।
        toolbarToolsRowView?.visibility = if (showCenter) View.GONE else View.VISIBLE
        // v2.7.24 (১) — v2.7.23-এর weight-1f বদলটা তুলে দেওয়া
        // হলো: no-input মেসেজ আর ভয়েস ইউনিটে নয় — center-এর
        // voiceNoInputView-এ এক লাইনে, মাঝখানে দেখায়; মেনু/
        // মাইক ফিক্সড ৪৮dp করে (v2.7.43 (6)) — বাটন দুটো আর
        // নড়ে না। no-input অবস্থায় ভয়েস ইউনিট GONE
        // (ক্যানসেল করার কিছু নেই — সেশন শেষ)।
        // v2.10.11 (1) — টুল দেখা গেলে সেন্টার INVISIBLE,
        // GONE নয়: GONE হলে ওজন-ভিউ জায়গা ছাড়ে আর মাইক
        // বাটন (৪৮dp) মেনু বাটনের পাশে (৫৪dp-তে) চলে আসে —
        // v2.10.10-এ মাঝের টুল ওভারলে সারিতে যাওয়ার পর
        // এটাই মাইক-রিগ্রেশনের কারণ ছিল (ফোনে নিশ্চিত,
        // 10 Dec 2026)। INVISIBLE অবস্থায় সেন্টার জায়গা
        // ধরে রাখে (আঁকে না, টাচও নেয় না), মাইক ডান
        // কিনারায় (W−৬dp) থাকে।
        center.visibility = if (showCenter) View.VISIBLE else View.INVISIBLE
        suggestionsContainerView?.visibility =
            if (state == StripState.SUGGESTIONS && dictCenterSlot == null) View.VISIBLE else View.GONE
        // v2.7.24 (২) — ডিকশনারি এন্ট্রি থাকলে ৩-স্লট বক্সের
        // বদলে সেন্টার-করা পুরো-চওড়া dictCenterView দেখায়।
        dictCenterView?.visibility =
            if (state == StripState.SUGGESTIONS && dictCenterSlot != null) View.VISIBLE else View.GONE
        // v2.7.35 (6) — ভয়েস স্ট্যাটাস লেখা center-এ ("এখনই
        // বলুন"/"লেখা হচ্ছে") — পুরনো Cancel ইউনিট তোলা।
        voiceStatusTextView?.visibility =
            if (state == StripState.VOICE && !voiceNoInputActive) View.VISIBLE else View.GONE
        voiceNoInputView?.visibility = if (voiceNoInputActive) View.VISIBLE else View.GONE
        // v2.7.24 (১) — no-input এক লাইনে: আগের দুই লাইনের
        // স্লট থেকে center WRAP_CONTENT থেকে থাকলে ৩২dp-তে
        // ফেরাও (শুধু এই অবস্থায়)।
        if (voiceNoInputActive) {
            val centerLp = center.layoutParams as? LinearLayout.LayoutParams
            if (centerLp != null && centerLp.height != dp(stripHeightDp())) {
                centerLp.height = dp(stripHeightDp())
                center.layoutParams = centerLp
            }
        }
        // v2.7.35 (6) — মেনু বাটনের আইকন ভয়েস-সচেতন (✕/☰)।
        refreshMenuButton()
        clipboardChipView?.visibility =
            if (state == StripState.CHIP) View.VISIBLE else View.GONE
        // v2.10.18 (3) — নম্বর/ইমেইল চিপ: CHIP অবস্থায়,
        // যতটা আছে ততটা (সর্বোচ্চ ২টা)।
        for (i in clipboardEntityChipViews.indices) {
            clipboardEntityChipViews[i].visibility =
                if (state == StripState.CHIP && clipboardEntityTexts.getOrNull(i) != null) View.VISIBLE else View.GONE
        }
        // v2.7.35 (6) — স্ট্যাটাস লেখা পর্যায় থেকে বসে —
        // শোনার সময় "এখনই বলুন", লেখার সময় "লেখা হচ্ছে";
        // v2.10.13 — লেখার পরে ডট অ্যানিমেশন (মুরাদ, 10 Dec
        // 2026): ডট-সংখ্যা ১→২→৩→২→১ চক্রে বাড়ে-কমে। "কোন
        // ভয়েস ইনপুট পাওয়া যায়নি" মেসেজটা showVoiceNoInput
        // নিজে বসায় (updateStripState-এর পরে), তাই এখানে
        // সেটা ছোঁয়া হয় না।
        if (state == StripState.VOICE && !voiceNoInputActive) {
            // v2.9.11 — স্ট্রিপে শুধু দুটো মেসেজ (মুরাদের
            // নির্দেশ): "এখনই বলুন" (শোনার সময়) আর "লেখা
            // হচ্ছে" (প্রসেসিংয়ের সময়)। "পাঠানো হচ্ছে…"
            // আর "Live ফেল" স্ট্রিপে আর ওঠে না — ফেলের কারণ
            // voiceDiag লগেই থাকে (Share voice log)।
            // v2.9.10 — বলার সময় স্ট্রিপে লাইভ লেখা নয়:
            // শুধু "এখনই বলুন"/"লেখা হচ্ছে" + ✕ Cancel।
            // v2.10.13 — বেস লেখা + চলতি ডট-সংখ্যা; ডট-গণনা
            // রিসেট হয় না (টিকই বাড়ায়), তাই updateStripState
            // যতবারই ডাকা হোক ডট থামে না।
            voiceStatusTextView?.text = voiceStatusTextWithDots()
            startVoiceDotsAnimation()
        } else {
            // v2.10.13 — ভয়েস স্ট্যাটাস না দেখালে (সেশন শেষ,
            // নো-ইনপুট/ক্যানসেল মেসেজ) ডট অ্যানিমেশন থামাও।
            stopVoiceDotsAnimation()
        }
    }

    /** v2.9.1 — Live fail কোড → বাংলা ছোট কারণ।
     *  v2.9.3 — reason-এ detail থাকতে পারে ("CODE|detail"):
     *  সার্ভারের আসল কারণ বন্ধনীতে দেখাও — "নেট নেই
     *  (1007: API key not valid)"। চাবি/URL কখনো দেখাবে
     *  না (detail-এ key= থাকলে মুছে ফেলো)। */
    private fun liveFailReasonBn(reason: String): String {
        val code = reason.substringBefore("|")
        val rawDetail = reason.substringAfter("|", "").trim()
        val detail = rawDetail
            .replace(Regex("key=[^\\s&]*"), "key=…")
            .take(48).trim()
        val base = when (code) {
            "MODEL" -> "মডেল নেই"
            "AUTH" -> "কী-র সমস্যা"
            "NETWORK" -> "নেট নেই"
            "TIMEOUT" -> "সময় শেষ"
            // v2.9.4 — টাইমআউট কোথায়: কানেক্ট/হ্যান্ডশেকে
            // নাকি সেটআপের উত্তরে।
            "TIMEOUT_CONNECT" -> "কানেক্টে সময় শেষ"
            "TIMEOUT_SETUP" -> "সেটআপে সময় শেষ"
            "SETUP" -> "সেটআপ ভুল"
            "DROPPED" -> "সংযোগ ছিন্ন"
            "NO_FINAL" -> "লেখা এলো না"
            else -> "চালু হয়নি"
        }
        return if (detail.isEmpty()) base else "$base ($detail)"
    }

    /** v2.7.35 (6) — মেনু বাটনের আইকন ভয়েস-সচেতন: ভয়েস চালু
     *  থাকলে (শুনছে বা লিখছে) বাটনটা ✕ দেখায় — চাপলে ভয়েস
     *  ক্যানসেল হয় (ক্লিকটা বাটন বানানোর সময়েই ভয়েস-সচেতন
     *  করা আছে); প্যানেল খোলা থাকলেও ✕; নইলে ☰। ভয়েস
     *  শেষ হলে (updateStripState-এর ভেতর থেকে ডাকা হয়)
     *  আবার ☰ ফিরে আসে — টুলবারও ফিরে আসে। */
    private fun refreshMenuButton() {
        val button = menuButtonView ?: return
        button.setImageResource(
            when {
                isVoiceListening || micAnimState != 0 || voiceFileProcessing -> R.drawable.ic_close
                // v2.7.49 (1) — Clipboard মোডেও ✕
                // (একটাই ✕, বামে — মেনু বাটন)।
                toolbarPanelOpen || modePanelOpen || mode == Mode.CLIPBOARD -> R.drawable.ic_close
                else -> R.drawable.ic_menu_hamburger
            }
        )
    }

    // v2.7.35 (6) — পুরনো Cancel ইউনিট তোলা: "এখনই বলুন"/
    // "লেখা হচ্ছে" লেখাটা এখন center-এ, updateStripState-এ
    // পর্যায় থেকে বসে। v2.10.13 — সেই লেখার পরে ডট
    // অ্যানিমেশন ফিরল (১→২→৩→২→১ চক্র, ~৪৫০ms/ধাপ) — পুরনো
    // ডট ১→৫ লুপ নয়, মুরাদের নতুন নির্দেশ অনুযায়ী।

    // v2.10.13 — ডট চক্র: ১→২→৩→২→১→২→৩→২…
    private val voiceDotsCycle = intArrayOf(1, 2, 3, 2)

    /** v2.10.13 — ভয়েস স্ট্যাটাসের ডট-সহ লেখা: বেস লেখা
     *  ("এখনই বলুন" শোনার সময়, "লেখা হচ্ছে" লেখার সময়)
     *  + চলতি ডট-সংখ্যা। */
    private fun voiceStatusTextWithDots(): String {
        val base = if (micAnimState == 2) "লেখা হচ্ছে" else "এখনই বলুন"
        val dots = voiceDotsCycle[voiceDotsIndex % voiceDotsCycle.size]
        return base + ".".repeat(dots)
    }

    /** v2.10.13 — ডট অ্যানিমেশন শুরু (idempotent): ভয়েস
     *  স্ট্যাটাস দেখা যাওয়া পর্যন্ত ~৪৫০ms পরপর ডট-সংখ্যা
     *  ১→২→৩→২→১ চক্রে বদলায়। মাইকের পালস অ্যানিমেশন
     *  আলাদা — এটা শুধু স্ট্যাটাস লেখার ডট। */
    private fun startVoiceDotsAnimation() {
        if (voiceDotsRunnable != null) return
        voiceDotsIndex = 0
        val r = object : Runnable {
            override fun run() {
                // সেশন শেষ হলে (স্ট্রিপ আর VOICE নয়, বা
                // নো-ইনপুট মেসেজ) আর পোস্ট করো না।
                if (currentStripState() != StripState.VOICE || voiceNoInputActive) {
                    voiceDotsRunnable = null
                    return
                }
                voiceStatusTextView?.text = voiceStatusTextWithDots()
                voiceDotsIndex = (voiceDotsIndex + 1) % voiceDotsCycle.size
                voiceDotsHandler.postDelayed(this, 450)
            }
        }
        voiceDotsRunnable = r
        voiceDotsHandler.post(r)
    }

    /** v2.10.13 — ডট অ্যানিমেশন থামাও (সেশন শেষে)। */
    private fun stopVoiceDotsAnimation() {
        voiceDotsRunnable?.let { voiceDotsHandler.removeCallbacks(it) }
        voiceDotsRunnable = null
        voiceDotsIndex = 0
    }

    /** v2.7.8 (৮) — "কোন ভয়েস ইনপুট পাওয়া যায়নি" লেখা
     *  সরাও (নতুন সেশন শুরু হলে বা ক্যান্সেল করলে)। */
    private fun clearVoiceNoInput() {
        if (!voiceNoInputActive && voiceNoInputRunnable == null) return
        voiceNoInputRunnable?.let { voiceDotsHandler.removeCallbacks(it) }
        voiceNoInputRunnable = null
        voiceNoInputActive = false
        updateStripState()
    }

    /** v2.7.8 (৮) — কিছু শোনা যায়নি: কিছুই কমিট না করে
     *  টুলবারের স্ট্রিপে (যেখানে "এখনই বলুন"/"লেখা হচ্ছে"
     *  থাকে) সংক্ষিপ্ত সময় (২ সেকেন্ড) "কোন ভয়েস ইনপুট
     *  পাওয়া যায়নি" দেখাও, তারপর টুলবারের মেনু ফিরে আসবে।
     *  টোস্ট নয় — মুরাদ ০৯:২৪-এ পরিষ্কার করেছেন। */
    private fun showVoiceNoInput() {
        // v2.7.9 (৬) — গেট: মাইক না চাপলে কখনো নয় (ফিল্ড
        // বদল/কীবোর্ড লুকানো/রিবিল্ড থেকে আসা থামার পথে
        // commitVoiceBuffer খালি বাফারে এটা ডাকত — তাই মাইক
        // না চাপলেও লেখাটা আসত)। একবার দেখালে গেট বন্ধ।
        if (!voiceNoInputAllowed) return
        voiceNoInputAllowed = false
        // v2.7.35 (7) — লেখাটা এখন center-এর voiceNoInputView-এ
        // (ভয়েস ইউনিটে নয়): এক লাইনে, মাঝখানে; তিন ডট বাদ
        // গেল ("কোনো ভয়েস ইনপুট পাওয়া যায়নি।"), সাইজ 16sp
        // ফিক্সড (v2.7.37 (4)(5)) — "এখনই বলুন"/"লেখা হচ্ছে"-র
        // সমান। ছোট লেখাটা ৩৬০dp ফোনের সেন্টারে (২৪০dp)
        // 16sp-তে ধরে (মাপা: ~১৭৩–১৮৫dp); ৩২০dp ফোনে (২১৩dp)-ও
        // ধরে।
        showStripVoiceMessage("কোনো ভয়েস ইনপুট পাওয়া যায়নি।")
    }

    /** v2.7.38 (4) — স্ট্রিপের সেন্টারে সংক্ষিপ্ত বার্তা
     *  (২ সেকেন্ড): নো-ইনপুট ("কোনো ভয়েস ইনপুট পাওয়া যায়নি।")
     *  আর ক্যানসেল ("বাতিল করা হয়েছে") — দুটোই একই ভিউতে
     *  (voiceNoInputView), ১৬sp নরমাল, সেন্টার, তারপর
     *  মেনুতে ফেরা। উপরের নোটিশ-ব্যানার নয় — মুরাদের
     *  নিয়ম: সব নির্দেশনা সাজেশন বারের ভেতরেই। */
    private fun showStripVoiceMessage(text: String) {
        clearVoiceNoInput()
        stopMicAnimation()
        voiceNoInputActive = true
        updateStripState()
        voiceNoInputView?.text = text
        voiceNoInputView?.textSize = stripStatusTextSp()
        val r = Runnable {
            voiceNoInputActive = false
            voiceNoInputRunnable = null
            updateStripState()
        }
        voiceNoInputRunnable = r
        voiceDotsHandler.postDelayed(r, 2000)
    }

    // v2.7.3 — setVoiceStatus ডিলিট: স্ট্যাটাস লেখা আর সাজেশন
    // বারে দেখানো হয় না — মাইক বাটনের অ্যানিমেশনই অবস্থা বোঝায়
    // (startMicAnimationListening/Writing, stopMicAnimation)।
    /**
     * v2.2 — clipboard preview chip. Reads the system clipboard every
     * time the suggestions refresh (keyboard shown, key pressed, mode
     * changed), so text copied in any app appears at once. Shows a
     * short preview (first ~20 characters, "…" if longer); the full
     * text is kept for the tap. Empty clipboard -> chip hidden, the
     * normal 3 word suggestions stay as they are.
     * v2.5.14 — একবার পেস্ট হয়ে গেলে সেই লেখাটা আর চিপে দেখায়
     * না (নতুন করে কপি না করা পর্যন্ত)।
     */
    private fun updateClipboardChip() {
        val chipText = clipboardChipTextView ?: return
        // v2.7.32 (1) - ক্লিপবোর্ড না বদলালে (dirty নয়) আবার পড়ো না —
        // আগের clipboardFullText/চিপের লেখাই থাকে।
        if (!clipboardChipDirty) return
        clipboardChipDirty = false
        val text = try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
        } catch (e: Exception) {
            null
        }
        if (text.isNullOrEmpty()) {
            clipboardFullText = null
            clipboardEntityTexts = emptyList()
            clipboardEntityIsEmail = emptyList()
            return
        }
        // v2.7.14 (২) — persisted দাগও দেখো: রিস্টার্টের পর
        // মেমরির var null থাকলেও সেভ করা মান থাকে।
        val pasted = lastPastedClipboardText ?: SettingsStore.lastPastedClipboard(this)
        if (text == pasted) {
            // ইতিমধ্যে পেস্ট করা হয়েছে — চিপে আর দেখাবে না
            // (নতুন কপি হলেই দাগ মুছে আবার আসবে, v2.10.30)।
            clipboardFullText = null
            clipboardEntityTexts = emptyList()
            clipboardEntityIsEmail = emptyList()
            return
        }
        clipboardFullText = text
        // v2.10.18 (3) — নম্বর/ইমেইল আলাদা চিপে (পেস্ট করা
        // থাকলে বাদ — পুরো লেখা পেস্ট করলেও নম্বর/ইমেইল
        // চিপ আর দেখাবে না)। ক্রম: লেখায় আসার ক্রমে।
        val entities = extractClipEntities(text)
            .filter { it.first != pasted }
            .take(2)
        clipboardEntityTexts = entities.map { it.first }
        clipboardEntityIsEmail = entities.map { it.second }
        for (i in clipboardEntityChipTextViews.indices) {
            clipboardEntityChipTextViews[i].text = clipboardEntityTexts.getOrNull(i) ?: ""
        }
        // v2.10.30 — ধরন অনুযায়ী আইকন: ইমেইলে খাম, ফোনে ফোন।
        for (i in clipboardEntityChipIconViews.indices) {
            clipboardEntityChipIconViews[i].setImageResource(
                if (clipboardEntityIsEmail.getOrNull(i) == true) {
                    R.drawable.ic_email_chip
                } else {
                    R.drawable.ic_phone_chip
                }
            )
        }
        // v2.10.31 — তিনটা চিপই সাজেশন বারের ভেতরে ধরবে
        // (মুরাদ, ১২ ডিসেম্বর ২০২৬): মোট চওড়া স্ট্রিপের
        // মাঝের জায়গা (মেনু+মাইক বাদে) অনুযায়ী ভাগ হয়;
        // প্রয়োজনে ফোন/ইমেইলের অংশ কেটে …, পুরো মেসেজের
        // দুই-একটা ওয়ার্ড + …। আগের ফিক্সড মাপে পুরো
        // লেখার চিপ বামে কেটে যেত, পেস্টের জায়গা থাকত না।
        val flat = text.replace(Regex("\\s+"), " ")
        val densityF = resources.displayMetrics.density
        // v2.10.33 — মেনু সেল (এক কি) + মাইক ৪৮dp + ইনসেট ১২dp বাদে।
        val menuCellDp = menuCellWidthPx() / densityF
        val availDp = (resources.displayMetrics.widthPixels / densityF *
            (if (oneHandedSide == 0) 1f else 0.8f) - menuCellDp - 60f).coerceAtLeast(150f)
        // চিপের আইকন + প্যাডিং ১২dp বাদে লেখা।
        val (fullFrac, entityFrac) = when (entities.size) {
            2 -> 0.32f to 0.34f
            1 -> 0.55f to 0.45f
            else -> 1f to 0f
        }
        val chipChromeDp = chipIconSizeDp() + 12f
        chipText.maxWidth = dp((availDp * fullFrac - chipChromeDp).toInt().coerceAtLeast(36))
        val entityTextMaxDp = (availDp * entityFrac - chipChromeDp).toInt().coerceAtLeast(36)
        for (tv in clipboardEntityChipTextViews) {
            tv.maxWidth = dp(entityTextMaxDp)
        }
        val preview = if (entities.isNotEmpty() && flat.length > 14) {
            // দুই-একটা ওয়ার্ড + … (মুরাদ)।
            val words = flat.split(" ")
            var p = words.take(2).joinToString(" ")
            if (p.length > 12) p = p.take(12)
            p + "…"
        } else if (flat.length > 20) flat.take(20) + "…" else flat
        chipText.text = preview
        // v2.7.7 — চিপের visibility আর এখানে বদলায় না;
        // updateStripState() স্ট্রিপের অবস্থা দেখে বসায়।
    }

    // v2.7.28 (৫) — সাজেশন/ডিকশনারি/চিপ ট্যাপের ফ্ল্যাশ:
    // ট্যাপ করা আইটেমের জায়গায় ধূসর রেকট্যাঙ্গেল (Gboard-
    // ধাঁচে) ~১২০ms দেখিয়ে তারপর কমিট — স্ট্রিপ রিফ্রেশ
    // সাথে সাথে মুছে গেলে ফ্ল্যাশ চোখে পড়ত না। একসাথে
    // একটাই pending ফ্ল্যাশ (দ্রুত দুই ট্যাপে আগেরটা বাতিল
    // — শেষ ট্যাপটাই জেতে, দুইবার কমিট হয় না)।
    private var stripFlashRunnable: Runnable? = null
    private var stripFlashView: View? = null
    // v2.7.43 (3) — ফ্ল্যাশের ভিউটা স্ট্রিপ-কনটেন্ট
    // (সাজেশন স্লট / dictCenterView) নাকি চিপ — ক্লিনআপ
    // আর L4 গার্ডের জন্য।
    private var stripFlashViewIsStripContent: Boolean = false
    private var stripFlashViewWasChip: Boolean = false
    private fun stripFlashColor(): Int = when (themePresetName) {
        // v2.10.30 — Grey-তে ফ্ল্যাশ ব্যাকগ্রাউন্ডের চেয়ে হালকা।
        "White" -> Color.parseColor("#DADCE0")
        "Grey" -> Color.parseColor("#5F6368")
        else -> Color.parseColor("#3C4043")
    }
    private fun runAfterStripFlash(view: View, block: () -> Unit) {
        // v2.7.43 (3) — কমিট সাথে সাথে হয় বলে একই ভিউতে
        // আবার ট্যাপ হলে দ্বিতীয় কমিট নয় (আগে দেরির কারণে
        // বাতিলই দ্বিতীয় কমিট ঠেকাত)।
        if (stripFlashView === view && stripFlashRunnable != null) return
        stripFlashRunnable?.let { stripFlashView?.removeCallbacks(it) }
        stripFlashView?.let { it.background = null }
        stripFlashRunnable = null
        stripFlashView = null
        stripFlashViewIsStripContent = view === suggestionViews.getOrNull(0)
            || view === suggestionViews.getOrNull(1)
            || view === suggestionViews.getOrNull(2)
            || view === dictCenterView
        stripFlashViewWasChip = view === clipboardChipView
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(4).toFloat()
            setColor(stripFlashColor())
        }
        // v2.7.43 (3) — কমিট সাথে সাথে (ট্যাপের ফিডব্যাক —
        // ধূসর — একই সময়ে দেখায়); ক্লিনআপ ~১২০ms পরে।
        block()
        val r = Runnable {
            val wasChip = stripFlashViewWasChip
            stripFlashRunnable = null
            stripFlashView = null
            stripFlashViewIsStripContent = false
            stripFlashViewWasChip = false
            view.background = null
            // ফ্ল্যাশ-ক্লিনআপ: এই ১২০ms-এ কি টাইপ হলে
            // onCharKey ল্যাচ (stripLatchedToMenus) মুছে
            // দিয়েছে — তখন মেনুতে ফেরা নয় (নতুন সাজেশন
            // মুছবে না)।
            if (stripLatchedToMenus) forceStripToMenus()
            // চিপের পেস্টে updateSuggestions() ফ্ল্যাশের
            // সময় থেমেছিল — এখন চিপ লুকাবে।
            if (wasChip) updateSuggestions()
        }
        stripFlashRunnable = r
        stripFlashView = view
        view.postDelayed(r, 120)
    }

    /** v2.10.18 (3) — কপি করা লেখা থেকে ফোন নম্বর (বাংলাদেশি)
     *  আর ইমেইল বের করো — লেখায় আসার ক্রমে (ডুপ্লিকেট বাদ)।
     *  v2.10.30 — ধরনও ফেরত (second: true=ইমেইল, false=ফোন),
     *  চিপে ফোন/খাম আইকন বসাতে। */
    private fun extractClipEntities(text: String): List<Pair<String, Boolean>> {
        val found = mutableListOf<Triple<Int, String, Boolean>>()
        val phoneRe = Regex("""\+?8801[3-9]\d{8}|01[3-9]\d{8}""")
        val emailRe = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
        for (m in phoneRe.findAll(text)) found.add(Triple(m.range.first, m.value, false))
        for (m in emailRe.findAll(text)) found.add(Triple(m.range.first, m.value, true))
        return found.sortedBy { it.first }
            .distinctBy { it.second }
            .map { it.second to it.third }
    }

    /** v2.10.18 (3) — নম্বর/ইমেইল চিপে ট্যাপ: শুধু ওই
     *  নম্বর/ইমেইলটাই পেস্ট হয় (পুরো লেখা নয়)। */
    private fun onClipboardEntityClicked(idx: Int) {
        val text = clipboardEntityTexts.getOrNull(idx) ?: return
        pasteClipboardEntity(text)
    }

    private fun pasteClipboardEntity(text: String) {
        pushUndoSnapshot()
        currentInputConnection?.commitText(text, 1)
        SettingsStore.addClipboardItem(this, text)
        // v2.10.30 — যেকোনো একটা চিপ পেস্ট হলেই তিনটা চিপই
        // চলে যাবে (মুরাদ, ১১ ডিসেম্বর ২০২৬): দাগটা শুধু এই
        // entity-তে নয়, পুরো কপি করা লেখাটায় পড়ে — তাই
        // পুরো লেখার চিপ আর অন্য entity চিপও লুকায়। আবার
        // নতুন কপি করলে (একই লেখা হলেও) তিনটাই ফিরবে
        // (ক্লিপবোর্ড লিসেনার দাগ মোছে)। হোল্ড করে বাদ
        // দিলেও একই — তিনটাই যাবে।
        lastPastedClipboardText = clipboardFullText ?: text
        clipboardChipDirty = true
        updateSuggestions()
    }

    /** Tapping the clipboard chip pastes the FULL copied text. */
    private fun onClipboardChipClicked() {
        // v2.7.28 (৫) — চিপেও ধূসর ফ্ল্যাশ দেখিয়ে তারপর পেস্ট।
        val chip = clipboardChipView
        if (chip != null) runAfterStripFlash(chip) { pasteClipboardChip() }
        else pasteClipboardChip()
    }

    private fun pasteClipboardChip() {
        val text = clipboardFullText ?: return
        pushUndoSnapshot()
        currentInputConnection?.commitText(text, 1)
        SettingsStore.addClipboardItem(this, text)
        // v2.5.14 — পেস্ট হয়ে গেল: চিপে আর দেখাবে না।
        lastPastedClipboardText = text
        clipboardChipDirty = true
        // v2.7.43 (3) — চিপে ফ্ল্যাশ চললে স্ট্রিপ রিফ্রেশ
        // ক্লিনআপে (১২০ms পরে) — এখনই রিফ্রেশ করলে চিপ
        // লুকিয়ে ধূসর ফ্ল্যাশটাই উধাও হবে।
        if (stripFlashView === clipboardChipView && stripFlashRunnable != null) return
        updateSuggestions()
    }

    private fun onSuggestionClicked(suggestion: String, addSpace: Boolean = true) {
        if (suggestion.isEmpty()) return
        val ic = currentInputConnection
        // v2.7.25 (F2) — কানেকশন নেই বলে শুধু ফিরো না —
        // স্ট্রিপ জোর করে মেনুতে ফেরাও (ট্যাপের কাজ শেষ)।
        if (ic == null) {
            forceStripToMenus()
            return
        }
        // v2.7.24 (৩) — ফিল্ডের লেখা পড়া না গেলে (WhatsApp
        // সার্চ: getTextBeforeCursor null) ট্যাপে সাজেশন
        // বসিও না — ফিল্ডে লেখাটা আগেই আছে, আবার বসালে
        // ডুপ্লিকেট হবে ("m" → "mm")। শুধু স্ট্রিপ মেনুতে
        // ফেরাও।
        if (currentWord().isEmpty() && !isFieldTextReadable()) {
            stripTypingActive = false
            updateSuggestions()
            return
        }
        pushUndoSnapshot()
        val word = currentWord()
        val prevWord = wordBeforeCurrentWord(word)
        // v2.10.18 (1) — ট্যাপ-সংশোধন: পুরো শব্দ (আগে+পরে)
        // বদলাবে, শুধু আগের অংশ নয়।
        val tapWord = tapCorrectionWord
        if (tapWord != null && tapCorrectionAfterLen > 0 && tapWord.startsWith(word)) {
            ic.deleteSurroundingText(word.length, tapCorrectionAfterLen)
            tapCorrectionWord = null
            tapCorrectionAfterLen = 0
        } else if (word.isNotEmpty()) {
            ic.deleteSurroundingText(word.length, 0)
        }
        pendingPreBase = null
        // v2.10.19 (3) — সাজেশন ট্যাপে শব্দ + একটা স্পেস
        // (৪ ডিসেম্বরের অফ-সিদ্ধান্ত বদলে, মুরাদ, ১০ ডিসেম্বর:
        // প্রতিটা শব্দের পর আবার স্পেস চাপতে হচ্ছিল)।
        // "word ." সমস্যার সমাধান DOT শাখায়: অটো-স্পেসের
        // পরে ডট/দাঁড়ি চাপলে স্পেস মুছে চিহ্ন শব্দের গায়ে
        // বসবে। DICT এক্সপ্যানশনে (addSpace=false) স্পেস নয়।
        if (addSpace) {
            ic.commitText("$suggestion ", 1)
            suggestionSpacePending = true
        } else {
            ic.commitText(suggestion, 1)
            suggestionSpacePending = false
        }
        // v2.7.18 — সাজেশন ট্যাপে শব্দ + স্পেস বসে — স্পেস
        // চাপার মতোই, তাই টুলবার ফিরবে।
        stripTypingActive = false
        // v2.7.13 (১) — সাজেশন ট্যাপে বসানো শব্দটাও শেখো।
        learnCommittedWord(suggestion.trim(), prevWord)
        updateSuggestions()
    }

    /** v2.7.24 (৩) — ফিল্ডের লেখা পড়া যায় কিনা: WhatsApp
     *  সার্চের মতো ফিল্ডে getTextBeforeCursor null দেয় —
     *  সেখানে সাজেশন/ডিলিট/কমিটের হিসেব করা যায় না। */
    private fun isFieldTextReadable(): Boolean {
        return try {
            currentInputConnection?.getTextBeforeCursor(1, 0) != null
        } catch (_: Exception) {
            true
        }
    }

    // v2.7.43 (6) — স্ট্রিপের মেনু/মাইক বাটনের ফিক্সড চওড়া
    // (আইকন + অল্প প্যাডিং, ৪৮dp): কিনারার কাছে থাকে, মাঝের
    // টুলবারে বেশি জায়গা যায়। v2.7.40-এর ফিক্সড-চওড়া
    // নিয়ম (ড্রিফট নয়) অপরিবর্তিত — শুধু ১/৬ থেকে সরু।
    private fun stripSideWidthPx(): Int = dp(48)

    // v2.10.33 — মেনু বাটনের জায়গা একটা কি-র সমান প্রশস্ত
    // (মুরাদ): নাম্বার কি-র সেল প্রস্থ (কার্যকর চওড়া − ১২dp
    // ইনসেট) / ১০ — আইকন ঠিক নিচের ১ নম্বর কি-র কেন্দ্রের
    // উপরে বসে। মাইক বাটন আগের ৪৮dp-ই থাকে, তার আইকন
    // ০-র উপরে অ্যাঙ্কর করা (anchoredSpacingDp)।
    private fun menuCellWidthPx(): Int {
        val density = resources.displayMetrics.density
        val effWidthDp = resources.displayMetrics.widthPixels / density *
            (if (oneHandedSide == 0) 1f else 0.8f)
        return Math.round((effWidthDp - 12f) / 10f * density)
    }

    /** v2.7.24 (১/২) — সেন্টার কন্টেইনারের চওড়া (px):
     *  মাপা থাকলে সেটা, নইলে স্ক্রিনের প্রস্থ থেকে দুই
     *  পাশের মেনু/মাইক বাদ (v2.7.43 (6) — মেনু/মাইক
     *  ফিক্সড ৪৮dp করে, তাই সেন্টার = প্রস্থ - ৯৬dp —
     *  টুলের সংখ্যা যাই হোক)। */
    private fun centerWidthPx(): Int {
        toolbarCenterView?.width?.takeIf { it > 0 }?.let { return it }
        // v2.10.12 (8) — সরু মোডে সেন্টার ৮০% চওড়া।
        val w = (resources.displayMetrics.widthPixels *
            (if (oneHandedSide == 0) 1f else 0.8f)).toInt()
        return (w - menuCellWidthPx() - stripSideWidthPx())
    }

    /** v2.10.36 — কাটার ধরন (মুরাদ): যতটুকু ধরে ততটুকু
     *  + শেষে ".." — মাঝখান কেটে প্রথম ৩ + শেষের ৪ নয়। */
    private fun truncateEndDisplay(value: String, paint: Paint, widthPx: Int, addPlus: Boolean = false): String {
        val suffix = if (addPlus) "..+" else ".."
        if (paint.measureText(value + if (addPlus) "+" else "") <= widthPx) return value
        var lo = 0; var hi = value.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (paint.measureText(value.take(mid) + suffix) <= widthPx) lo = mid else hi = mid - 1
        }
        return value.take(lo).trimEnd() + ".."
    }

    /** v2.7.24 (২) — ডিকশনারি এন্ট্রির সেন্টার-ডিসপ্লে: পুরো
     *  লেখা এক লাইনে, সেন্টারের পুরো চওড়ায়; v2.7.37 (5) —
     *  16sp ফিক্সড (ছোট হয় না); এক লাইনে না ধরলে শুধু তখন
     *  ডট-ছোটকরণ (প্রথম ৩ + ".." + শেষের ৪)। */
    private fun dictCenterDisplay(value: String): Pair<String, Float> {
        val paint = Paint().apply {
            typeface = Typeface.DEFAULT
            isAntiAlias = true
        }
        val sizeSp = suggestionTextSp()
        paint.textSize = sizeSp * resources.displayMetrics.scaledDensity
        return truncateEndDisplay(value, paint, centerWidthPx()) to sizeSp
    }

    /** v2.7.23 (৯) — লম্বা NORMAL স্লটের (ম্যানুয়াল ডিকশনারি
     *  এক্সপ্যানশন, যেমন Thank you very much!) ফিট-ডিসপ্লে:
     *  learnedDisplay-এর মতোই — @-এর আগে বা মাঝের স্পেসে
     *  ভেঙে দুই লাইন, v2.7.37 (5) — 16sp ফিক্সড (ছোট হয়
     *  না); দুই লাইনেও না ধরলে শুধু তখন মাঝখানে ছোটকরণ
     *  (প্রথম ৩ + ".." + শেষের ৪)। ইনভার্টেড কমা কোথাও
     *  নেই (v2.7.29 (১))। আসল value বদলায়
     *  না — ক্লিকে suggestionSlots-এর value-ই বসে। */
    private fun normalSlotDisplay(value: String, slotView: TextView, addPlus: Boolean = false): Pair<String, Float> {
        val slotWidth = slotView.width.takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels / 3 - dp(16))
        // Measure with a BOLD paint: the middle slot is bold, so
        // if it fits bold it fits in any slot.
        val paint = Paint().apply {
            typeface = Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }
        fun fits(text: String, sizeSp: Float): Boolean {
            paint.textSize = sizeSp * resources.displayMetrics.scaledDensity
            // v2.7.36 (8) — '+'-এর চওড়াও ধরো (পূর্ণ সাইজে
            // মেপে — সুপারস্ক্রিপ্ট ছোট হয়, তাই রক্ষণশীল মাপ)।
            val probe = if (addPlus) "$text+" else text
            return probe.split('\n').all { paint.measureText(it) <= slotWidth }
        }
        val candidates = mutableListOf(value)
        val at = value.indexOf('@')
        if (at > 0) candidates.add(value.substring(0, at) + "\n" + value.substring(at))
        val space = value.indices.filter { value[it] == ' ' }
            .minByOrNull { kotlin.math.abs(it - value.length / 2) }
        if (space != null && space > 0 && space < value.length - 1) {
            candidates.add(value.substring(0, space) + "\n" + value.substring(space + 1))
        }
        // v2.7.36 (6) — 16sp ফিক্সড; দুই-লাইন ভাগ থাকবে;
        // ডট-ছোটকরণ শুধু তখনই যখন ১৬sp-এ দুই লাইনেও না ধরে।
        val sizeSp = suggestionTextSp()
        for (c in candidates) if (fits(c, sizeSp)) return c to sizeSp
        paint.textSize = sizeSp * resources.displayMetrics.scaledDensity
        return truncateEndDisplay(value, paint, slotWidth, addPlus) to sizeSp
    }

    /** v2.7.21 (2) — Learned Dictionary display. Rule, in
     *  order: (a) small entries show WHOLE, within two lines
     *  — split before @, or at a space near the middle; v2.7.36
     *  (5) — 16sp ফিক্সড (ছোট হয় না), NO truncation;
     *  (b) only a big entry that cannot fit in two lines even
     *  at 16sp is shortened in the middle: first 3 + ".." +
     *  last 4 (e.g. exm...com); (c) the whole thing is tried
     *  first — dots only when it cannot fit. Returns the display
     *  text and the text size to use. v2.7.29 (১) — ইনভার্টেড
     *  কমা আর কোথাও নেই (quoted প্যারামিটার তোলা)। */
    private fun learnedDisplay(value: String, slotView: TextView, addPlus: Boolean = false): Pair<String, Float> {
        val full = value
        val slotWidth = slotView.width.takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels / 3 - dp(16))
        // Measure with a BOLD paint: the middle slot is bold, so
        // if it fits bold it fits in any slot.
        val paint = Paint().apply {
            typeface = Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }
        fun fits(text: String, sizeSp: Float): Boolean {
            paint.textSize = sizeSp * resources.displayMetrics.scaledDensity
            // v2.7.36 (8) — '+'-এর চওড়াও ধরো (পূর্ণ সাইজে
            // মেপে — সুপারস্ক্রিপ্ট ছোট হয়, তাই রক্ষণশীল মাপ)।
            val probe = if (addPlus) "$text+" else text
            return probe.split('\n').all { paint.measureText(it) <= slotWidth }
        }
        val candidates = mutableListOf(full)
        val at = full.indexOf('@')
        if (at > 0) candidates.add(full.substring(0, at) + "\n" + full.substring(at))
        val space = full.indices.filter { full[it] == ' ' }
            .minByOrNull { kotlin.math.abs(it - full.length / 2) }
        if (space != null && space > 0 && space < full.length - 1) {
            candidates.add(full.substring(0, space) + "\n" + full.substring(space + 1))
        }
        // v2.7.36 (6) — 16sp ফিক্সড; ডট-ছোটকরণ শুধু তখনই
        // যখন ১৬sp-এ দুই লাইনেও না ধরে।
        val sizeSp = suggestionTextSp()
        for (c in candidates) if (fits(c, sizeSp)) return c to sizeSp
        paint.textSize = sizeSp * resources.displayMetrics.scaledDensity
        return truncateEndDisplay(value, paint, slotWidth, addPlus) to sizeSp
    }

    /** v2.7.20 (3) — whole token before the cursor: up to the
     *  last space / newline / tab (dots/@ included) — needed
     *  to catch a full email. */
    private fun fullTokenBeforeCursor(): String {
        val text = currentInputConnection?.getTextBeforeCursor(100, 0)?.toString() ?: return ""
        return extractFullToken(text)
    }

    /** v2.7.20 (3) — strip slot tap: a Learned entry replaces
     *  the current token with the whole entry; a normal slot
     *  commits as before. v2.7.29 (১) — সিঙ্গেল ট্যাপে শুধু
     *  কমিট, কখনো সেভ নয় (সেভ শুধু long-press-এ)। */
    private fun onSuggestionSlotClicked(index: Int, tappedView: View? = null) {
        // v2.7.28 (৫) — ট্যাপ করা ভিউ থাকলে ধূসর ফ্ল্যাশ
        // দেখিয়ে তারপর কমিট; ফ্ল্যাশ ছাড়া ডাকলে আগের
        // মতোই সরাসরি।
        if (tappedView != null) {
            // v2.7.43 (3) — স্লটটা ধরে রাখো, সাথে সাথে কমিট
            // করো (ফ্ল্যাশ-হেলপারের block-এ); মেনুতে ফেরা
            // ক্লিনআপে (১২০ms পরে) — forceStripToMenus()
            // আগে ডাকলে সাজেশন-ভিউ লুকিয়ে ধূসর ফ্ল্যাশটাই
            // উধাও হবে। dictCenterView-এর ট্যাপও এই পথেই
            // আসে (onSuggestionSlotClicked(idx, it))।
            val slot = suggestionSlots.getOrNull(index)
            if (slot == null) {
                forceStripToMenus()
                return
            }
            runAfterStripFlash(tappedView) {
                // v2.7.25 (F1) — ট্যাপ করলেই জোর করে স্ট্রিপ
                // পরিষ্কার (ল্যাচ বসাও) — তবে ধূসর ফ্ল্যাশ
                // মুছে নয় (ফ্ল্যাশের নিজের ক্লিনআপ ১২০ms
                // পরে এটা করবে)।
                stripLatchedToMenus = true
                stripTypingActive = false
                when (slot.kind) {
                    SuggestionSlotKind.LEARNED -> commitLearnedEntry(slot.value)
                    SuggestionSlotKind.DICT -> onSuggestionClicked(slot.value, addSpace = false)
                    SuggestionSlotKind.EMOJI -> onSuggestionClicked(slot.value)
                    SuggestionSlotKind.NORMAL -> onSuggestionClicked(slot.value)
                }
            }
            return
        }
        // v2.7.25 (F1) — ট্যাপ করলেই জোর করে স্ট্রিপ পরিষ্কার
        // (stale ভিউ-টেক্সট মুছে দাও); তারপর স্লট থাকলে
        // স্বাভাবিক কমিট — স্লট না থাকলে মেনুতেই ফেরো।
        val slot = suggestionSlots.getOrNull(index)
        forceStripToMenus()
        if (slot == null) return
        when (slot.kind) {
            SuggestionSlotKind.LEARNED -> commitLearnedEntry(slot.value)
            SuggestionSlotKind.DICT -> onSuggestionClicked(slot.value, addSpace = false)
            SuggestionSlotKind.EMOJI -> onSuggestionClicked(slot.value)
            SuggestionSlotKind.NORMAL -> onSuggestionClicked(slot.value)
        }
    }

    /** v2.7.29 (১) — ডিকশনারিতে আছে কিনা: বিল্ট-ইন
     *  শব্দতালিকা, ম্যানুয়াল Dictionary, Learned
     *  Dictionary বা অটো-শেখা শব্দ — যেকোনো একটায়
     *  থাকলেই সাজেশন বোল্ড হবে। */
    // v2.7.42 (1c-ii) — O(1) HashSet দিয়ে: বিল্ট-ইন শব্দ
    // (SuggestionEngine.knownWordsSet), ম্যানুয়াল/ Learned
    // ডিকশনারি (dictWordsSet / learnedDictWordsSet), অটো-শেখা
    // (learnedWordsCache-এর কি — Map-এ containsKey O(1))।
    // আগে প্রতি কি-স্ট্রোকে ৬ বার ২৬১৯ শব্দের linear স্ক্যান হতো।
    private fun isInAnyDictionary(word: String): Boolean {
        if (word.isEmpty()) return false
        val lower = word.lowercase()
        if (SuggestionEngine.isKnownWord(word)) return true
        if (lower in dictWordsSet) return true
        if (lower in learnedDictWordsSet) return true
        ensureLearnedLoaded()
        return learnedWordsCache?.containsKey(lower) == true
    }

    /** v2.7.29 (১) — Learned Dictionary-তে যোগ করো
     *  (চুপচাপ — টোস্ট/আপডেট কলার করবে)। নতুন যোগ
     *  হলে true ফেরে। */
    private fun addToLearnedDictionary(token: String): Boolean {
        if (token.isEmpty()) return false
        val current = SettingsStore.learnedDictionaryEntries(this).toMutableList()
        if (current.any { it.equals(token, ignoreCase = true) }) return false
        current.add(token)
        SettingsStore.saveLearnedDictionaryEntries(this, current)
        learnedDictionaryEntries = current
        return true
    }

    /** v2.7.29 (১) — সাজেশন long-press: ডিকশনারিতে নেই
     *  এমন শব্দ Learned Dictionary-তে সেভ হয় + টেক্সট
     *  বক্সেও বসে + পপআপ জানায়। ডিকশনারিতে থাকলে শুধু
     *  বসে (সেভ নয়, পপআপ নয়)। সিঙ্গেল ট্যাপে কখনো সেভ
     *  হয় না। true ফেরে — ট্যাপ-হ্যান্ডলার চলে না। */
    private fun onSuggestionSlotLongClicked(index: Int, view: View?): Boolean {
        val slot = suggestionSlots.getOrNull(index)
        if (slot == null) {
            forceStripToMenus()
            return true
        }
        val value = slot.value
        forceStripToMenus()
        // v2.10.12 (12) — ইমোজি স্লট long-press: শুধু কমিট,
        // Learned Dictionary-তে সেভ নয় (ইমোজি শব্দ নয়)।
        if (slot.kind == SuggestionSlotKind.EMOJI) {
            onSuggestionClicked(value)
            return true
        }
        if (!isInAnyDictionary(value)) {
            addToLearnedDictionary(value)
            toast("ডিকশনারিতে সেভ করা হয়েছে")
        }
        when (slot.kind) {
            SuggestionSlotKind.LEARNED -> commitLearnedEntry(value)
            SuggestionSlotKind.DICT -> onSuggestionClicked(value, addSpace = false)
            SuggestionSlotKind.NORMAL -> onSuggestionClicked(value)
            // v2.10.12 (12) — EMOJI এখানে পৌঁছায় না (উপরে early return),
            // তবু when-exhaustive রাখতে শাখা লাগে।
            SuggestionSlotKind.EMOJI -> onSuggestionClicked(value)
        }
        return true
    }

    /** v2.7.20 (3) — Learned entry tapped: the whole entry
     *  replaces the current whole token (dots/@ included) —
     *  currentWord() would only delete the part after the
     *  last dot. Not fed to learned_words (it is already in
     *  the Learned Dictionary). */
    private fun commitLearnedEntry(entry: String) {
        if (entry.isEmpty()) return
        val ic = currentInputConnection ?: return
        pushUndoSnapshot()
        val tokenLen = fullTokenBeforeCursor().length
        val delLen = if (tokenLen > 0) tokenLen else currentWord().length
        if (delLen > 0) ic.deleteSurroundingText(delLen, 0)
        pendingPreBase = null
        // v2.10.19 (3) — Learned এন্ট্রি ট্যাপেও এন্ট্রি +
        // একটা স্পেস (onSuggestionClicked-এর মতোই); DICT
        // এক্সপ্যানশন আর ক্লিপবোর্ড পেস্টেই শুধু স্পেস নয়।
        ic.commitText("$entry ", 1)
        suggestionSpacePending = true
        stripTypingActive = false
        updateSuggestions()
    }
}

/** v2.7.40 (2) — Copy/Cut-এর লক্ষ্য (pure, টেস্টযোগ্য — কোনো
 *  Android/InputConnection ছোঁয় না):
 *  - সিলেকশন থাকলে (খালি নয়) → সিলেক্ট করা অংশই।
 *  - সিলেকশন না থাকলে → ফিল্ডের পুরো লেখা (before + after)।
 *  - ফিল্ড খালি থাকলে → null (কপি/কাট করার কিছু নেই)।
 *  isWholeField = সিলেকশন নয়, পুরো ফিল্ড (Cut-এ মোছার
 *  পদ্ধতি আলাদা: পুরো ফিল্ড deleteSurroundingText-এ,
 *  সিলেকশন খালি commitText-এ)। */
data class CopyCutTarget(val text: String, val isWholeField: Boolean)

fun copyCutTarget(selected: String?, before: String, after: String): CopyCutTarget? {
    val sel = selected?.takeIf { it.isNotEmpty() }
    if (sel != null) return CopyCutTarget(sel, false)
    val whole = before + after
    if (whole.isEmpty()) return null
    return CopyCutTarget(whole, true)
}
