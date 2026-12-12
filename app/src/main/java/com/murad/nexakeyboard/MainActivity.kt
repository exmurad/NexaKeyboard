package com.murad.nexakeyboard

import android.Manifest
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.media.AudioAttributes
import android.media.SoundPool
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.RelativeSizeSpan
import android.text.style.SuperscriptSpan
import android.transition.Fade
import android.transition.TransitionManager
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.widget.NestedScrollView
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * NexaKeyboard app (v2.8.0 — Home + bottom navigation).
 *
 * v2.8.0 — Home page + bottom navigation (Home / Dictionary / Help /
 * Settings). The app opens on Home now; the old settings live in the
 * Settings tab, regrouped into Keyboard / Theme / Typing / AI.
 * The Dictionary tab manages shortcuts + learned words on the big
 * screen; Help opens a WhatsApp chat with Murad (+8801711753575).
 * Every old settings view ID is unchanged, so the wiring below is
 * untouched — only tab switching + the three new pages are new.
 *
 * v2.8.2 — VPN-style top title + Settings rows (Murad's correction,
 * 7 Dec 2026): the top shows the CURRENT tab's name in big plain
 * text (no app name, no icon, no X); Settings is groups of rows
 * (icon + title + subtitle + chevron) and tapping a row opens that
 * setting's own sub-page (openSettingsSub). Switches sit at the
 * right end of their rows. All old control IDs are kept — only
 * btn_enable / btn_pick / btn_mic_permission / btn_clear_learned
 * became rows (row_* IDs).
 *
 * v2.7.0 redesign (Hazari-style): every section sits in a
 * rounded-corner card with its title outside, above the card.
 * v2.8.3 — the choice options are option rows now (setupOptionRows):
 * one row per option in a card, title + subtitle, the selected
 * row shows a white check — the old segmented controls are gone.
 * Switches sit at the right end of their row. Functionality is
 * unchanged — same prefs, same names, only the layout changed.
 * Colours are the VPN sample's exact palette (page #1D3446, card
 * #334A58, subtitle #97A8B4, muted #A3B4C2, divider #253C4A).
 *
 * Sections (top to bottom): microphone permission, Gemini API key
 * (save / update / clear / REAL test that calls Gemini), enable /
 * pick keyboard, per-language
 * autocorrect (Settings › Typing › Auto-correction › By language),
 * theme editor (theme presets + key font size),
 * toolbar order (reorderable/hideable, incl. Ask AI + Rewrite),
 * Quick Phrases (add/delete), clipboard history (clear).
 *
 * The full API key is never displayed — only the masked form on
 * each key card (first 6 + last 4 characters), so the user can see
 * WHICH key is saved. A key that does not start with "AIza" (old
 * Standard key) or "AQ." (new Auth key, from 2026) is NOT a Gemini
 * API key, so saving one shows a warning Toast (but still saves
 * it). v2.5.14 — save/test/delete feedback is Toast-only; there is
 * no persistent status line in Settings.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQUEST_MIC = 1001
        private const val REQUEST_CREATE_BACKUP = 1002
        private const val REQUEST_OPEN_BACKUP = 1003

        /** v2.8.0 — Murad's WhatsApp number, shown on the Help tab. */
        const val WHATSAPP_NUMBER = "+8801711753575"

        /** wa.me link for the Help tab — digits only, no '+' or spaces. */
        fun whatsappLink(number: String): String =
            "https://wa.me/" + number.filter { it.isDigit() }

        /** Home status line for (enabled, current). Pure — the test
         *  script (test-v280.kt) mirrors this mapping exactly. */
        fun homeStatusText(enabled: Boolean, current: Boolean): String = when {
            current -> "NexaKeyboard is active"
            enabled -> "NexaKeyboard is enabled"
            else -> "NexaKeyboard is not enabled yet"
        }

        fun homeStatusSub(enabled: Boolean, current: Boolean): String = when {
            current -> "You are typing with NexaKeyboard."
            enabled -> "It is enabled, but another keyboard is currently selected."
            else -> "Enable it in system settings to start typing with it."
        }
    }

    /**
     * v2.8.3 — option rows (replaces the v2.7.0 segmented controls):
     * the choices sit in a card, one row per option — title +
     * subtitle, like the Settings list — and the selected row
     * shows a white check (ic_done_check) at the right. Tapping
     * a row saves it via onSelect and re-renders with the new
     * selection. Same prefs, same names — only the look changed
     * (Murad: the sub-pages were the old design copied in).
     */
    private fun setupOptionRows(
        container: LinearLayout,
        options: List<Triple<String, String, String>>,
        current: String,
        // v2.10.29 — অপশনের পাশে ছোট ব্যাজ (যেমন Yearly
        // প্যাকেজে "Save 58%"); value → ব্যাজের লেখা।
        badges: Map<String, String> = emptyMap(),
        // v2.10.31 — ব্যাজের ব্যাকগ্রাউন্ড value অনুযায়ী
        // (Lifetime সোনালি, Yearly সবুজ)।
        badgeDrawables: Map<String, Int> = emptyMap(),
        onSelect: (String) -> Unit
    ) {
        container.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        options.forEachIndexed { index, (value, title, subtitle) ->
            if (index > 0) {
                container.addView(View(this).apply {
                    // v2.10.27 — ডিভাইডার ইনসেট (সিলেক্ট
                    // হাইলাইটের ইনসেটের সাথে মিলিয়ে)।
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
                    ).apply { marginStart = dp(16); marginEnd = dp(16) }
                    setBackgroundColor(Color.parseColor("#253C4A"))
                })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                // v2.10.27 — সিলেক্ট রোতে আধুনিক হাইলাইট
                // (ইনসেট গোল ব্যাকগ্রাউন্ড + রিপল, মুরাদ:
                // সিলেক্ট বাটনও সুন্দর হবে); বাকি রোতে আগের
                // selectable রিপলই। মার্জিন ইনসেট যাতে
                // হাইলাইট কার্ডের কোনা না ছাড়ায়।
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(8); marginEnd = dp(8)
                    topMargin = dp(2); bottomMargin = dp(2)
                }
                if (value == current) {
                    setBackgroundResource(R.drawable.bg_option_selected)
                } else {
                    val out = android.util.TypedValue()
                    theme.resolveAttribute(
                        android.R.attr.selectableItemBackground, out, true
                    )
                    setBackgroundResource(out.resourceId)
                }
                setPadding(dp(16), dp(12), dp(16), dp(12))
                setOnClickListener {
                    onSelect(value)
                    setupOptionRows(container, options, value, badges, badgeDrawables, onSelect)
                }
            }
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginEnd = dp(12) }
            }
            // v2.10.29 — টাইটেল + পাশে ব্যাজ (থাকলে)।
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(TextView(this).apply {
                text = title
                textSize = 16f
                setTextColor(Color.WHITE)
            })
            badges[value]?.let { badgeText ->
                titleRow.addView(TextView(this).apply {
                    text = badgeText
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    background = ContextCompat.getDrawable(
                        this@MainActivity,
                        badgeDrawables[value] ?: R.drawable.bg_save_badge
                    )
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(8) }
                })
            }
            texts.addView(titleRow)
            texts.addView(TextView(this).apply {
                text = subtitle
                textSize = 14f
                setTextColor(Color.parseColor("#97A8B4"))
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(texts)
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_done_check)
                // v2.10.27 — চেক সবুজ অ্যাকসেন্টে (আগে সাদা)।
                setColorFilter(Color.parseColor("#66BB6A"))
                visibility =
                    if (value == current) View.VISIBLE else View.INVISIBLE
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            })
            container.addView(row)
        }
    }

    // ---------- v2.10.15 — Keypress sound picker preview ----------
    // The picked style's display name, used by the Settings row
    // subtitle (refreshSettingsRows above).
    private fun keypressSoundDisplayName(style: String): String = when (style) {
        "soft" -> "Soft click"
        "gentle" -> "Gentle tap"
        "typewriter" -> "Typewriter"
        "pop" -> "Pop"
        else -> "Off"
    }

    private fun keypressSoundResId(style: String): Int = when (style) {
        "soft" -> R.raw.key_soft
        "gentle" -> R.raw.key_gentle
        "typewriter" -> R.raw.key_typewriter
        "pop" -> R.raw.key_pop
        else -> 0
    }

    // Preview SoundPool: the 4 sounds are preloaded when the picker
    // sub-page opens, so tapping a row plays it at once (SoundPool
    // load is async — loading on tap would leave the first tap silent).
    private var soundPreviewPool: SoundPool? = null
    private val soundPreviewIds = mutableMapOf<String, Int>()

    private fun preloadKeypressSoundPreview() {
        try {
            var pool = soundPreviewPool
            if (pool == null) {
                pool = SoundPool.Builder()
                    .setMaxStreams(2)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .build()
                soundPreviewPool = pool
            }
            val p = pool ?: return
            for (style in listOf("soft", "gentle", "typewriter", "pop")) {
                if (!soundPreviewIds.containsKey(style)) {
                    soundPreviewIds[style] = p.load(this, keypressSoundResId(style), 1)
                }
            }
        } catch (e: Exception) {
        }
    }

    private fun previewKeypressSound(style: String) {
        if (style == "off") return
        try {
            preloadKeypressSoundPreview()
            val id = soundPreviewIds[style] ?: return
            soundPreviewPool?.play(id, 1.0f, 1.0f, 1, 0, 1.0f)
        } catch (e: Exception) {
        }
    }

    // ---------- v2.8.0 — Bottom navigation pages ----------
    private var currentPage = 0

    // v2.10.23 (1) — Change password ফ্লো চলছে (ফরম খোলা থেকে
    // সফলের পপআপ বন্ধ হওয়া পর্যন্ত): এই সময়ে অ্যাপ যেন
    // প্রোগ্রাম-থেকে অন্য পেজে না সরে — showPage() এই ফ্ল্যাগ
    // দেখে পেজ বদল আটকায়। যাচাই-সাইন-ইনে অ্যাপ মূল পেজে
    // সরে গিয়ে ইনলাইন "Password changed" লেখাটা দেখা
    // যায়নি (মুরাদ, ১০ ডিসেম্বর ২০২৬) — তাই সফলের
    // খবর এখন মডাল পপআপে আসে, পপআপ বন্ধ হলেই Account
    // পেজে যাওয়া হয়।
    private var changePasswordFlowActive = false
    private val pageIds = listOf(
        R.id.page_home, R.id.page_wordbank, R.id.page_help, R.id.page_settings
    )
    // v2.8.4 — the top title is the tab name; the Dictionary tab's
    // title is "Personal Dictionary" while its bottom-nav label stays
    // "Dictionary" (Murad, 7 Dec 13:42).
    private val pageTitles = listOf("Home", "Personal Dictionary", "Help and Support", "Settings")
    private val tabIds = listOf(
        R.id.tab_home, R.id.tab_wordbank, R.id.tab_help, R.id.tab_settings
    )
    private val tabIconIds = listOf(
        R.id.tab_home_icon, R.id.tab_wordbank_icon,
        R.id.tab_help_icon, R.id.tab_settings_icon
    )
    private val tabLabelIds = listOf(
        R.id.tab_home_label, R.id.tab_wordbank_label,
        R.id.tab_help_label, R.id.tab_settings_label
    )

    private fun showPage(index: Int) {
        // v2.10.23 (1) — Change password ফ্লো চলছে: প্রোগ্রাম-
        // থেকে পেজ বদল নয় (ফরমটা মডাল, তাই ট্যাব-ট্যাপও
        // এই সময়ে আসে না)।
        if (changePasswordFlowActive) return
        // v2.10.23 (2) — পেজ বদলে হঠাৎ কাট নয়, ১২০ms ফেড:
        // লগইন/লগআউট আর সব নেভিগেশন বাটন এই showPage()
        // দিয়েই পেজ বদলায়, তাই এক জায়গায় দিলেই সব
        // জায়গায় চলে।
        try {
            TransitionManager.beginDelayedTransition(
                findViewById<ViewGroup>(android.R.id.content),
                Fade().apply { duration = 120 }
            )
        } catch (_: Exception) { }
        currentPage = index
        pageIds.forEachIndexed { i, id ->
            findViewById<View>(id).visibility =
                if (i == index) View.VISIBLE else View.GONE
        }
        // v2.8.2 — plain big title: the current tab's name only.
        findViewById<TextView>(R.id.text_page_title).text = pageTitles[index]
        // v2.10.5 — Home has its own logo header (mockup), so the
        // shared tab title is hidden on Home only.
        findViewById<TextView>(R.id.text_page_title).visibility =
            if (index == 0) View.GONE else View.VISIBLE
        // A tab switch always returns to the Settings / Help list,
        // never to a half-open sub-page.
        closeSettingsSub()
        closeHelpSub()
        closeWordBankSub()
        // v2.8.6 — the Undo bar belongs to the Dictionary tab only.
        hideWordBankUndo()
        tabIconIds.forEachIndexed { i, id ->
            findViewById<ImageView>(id).setColorFilter(
                if (i == index) Color.WHITE else Color.parseColor("#B8C6D1")
            )
        }
        tabLabelIds.forEachIndexed { i, id ->
            val tv = findViewById<TextView>(id)
            tv.setTextColor(
                if (i == index) Color.WHITE else Color.parseColor("#B8C6D1")
            )
            tv.setTypeface(null, if (i == index) Typeface.BOLD else Typeface.NORMAL)
        }
        if (index == 0) refreshHomeStatus()
        if (index == 1) refreshWordBank()
    }

    // v2.10.25 (2) — same 120ms fade as showPage(), for every
    // other page open/close: Settings / Help / Dictionary
    // sub-pages and their close paths. One helper so the
    // duration stays identical everywhere.
    private fun pageFade() {
        try {
            TransitionManager.beginDelayedTransition(
                findViewById<ViewGroup>(android.R.id.content),
                Fade().apply { duration = 120 }
            )
        } catch (_: Exception) { }
    }

    // v2.10.25 — every app popup fades in/out (120ms), like pages.
    // A dialog is a separate window, so the page Fade never reaches
    // it; the animation goes on the dialog window itself. One place
    // so the duration stays identical everywhere.
    private fun showFadeDialog(builder: AlertDialog.Builder): AlertDialog {
        val dialog = fadeDialog(builder.create())
        dialog.show()
        return dialog
    }

    private fun fadeDialog(dialog: AlertDialog): AlertDialog {
        val lp = dialog.window?.attributes
        if (lp != null) {
            lp.windowAnimations = R.style.NexaDialogFade
            dialog.window?.attributes = lp
        }
        return dialog
    }

    private fun fadeDialog(dialog: Dialog): Dialog {
        val lp = dialog.window?.attributes
        if (lp != null) {
            lp.windowAnimations = R.style.NexaDialogFade
            dialog.window?.attributes = lp
        }
        return dialog
    }

    // ---------- v2.8.2 — Settings drill-in sub-pages ----------
    // The Settings list shows one row per setting; tapping a row
    // opens that setting's own sub-page (settings_sub) with only
    // its block visible. Back (arrow or phone Back) returns to
    // the list. The bottom navigation stays visible throughout.
    private val settingsSubBlocks = listOf(
        R.id.block_key_font_size, R.id.block_keyboard_height,
        R.id.block_theme_preset,
        R.id.block_key_shape, R.id.block_key_style, // v2.10.36-keystyle-block
        R.id.block_autocorrect, R.id.block_api_key,
        R.id.block_ai_writing_mode, R.id.block_account,
        R.id.block_vibration, R.id.block_long_press_delay,
        R.id.block_purchase, R.id.block_keypress_sound
    )

    private fun openSettingsSub(blockId: Int, title: String) {
        pageFade()
        findViewById<TextView>(R.id.text_sub_title).text = title
        settingsSubBlocks.forEach { id ->
            findViewById<View>(id).visibility =
                if (id == blockId) View.VISIBLE else View.GONE
        }
        findViewById<View>(R.id.settings_list).visibility = View.GONE
        findViewById<ScrollView>(R.id.settings_sub).visibility = View.VISIBLE
        findViewById<ScrollView>(R.id.settings_sub).scrollTo(0, 0)
    }

    private fun closeSettingsSub() {
        pageFade()
        settingsSubBlocks.forEach { id ->
            findViewById<View>(id).visibility = View.GONE
        }
        findViewById<View>(R.id.settings_sub).visibility = View.GONE
        findViewById<View>(R.id.settings_list).visibility = View.VISIBLE
    }

    private fun isSettingsSubOpen(): Boolean =
        findViewById<View>(R.id.settings_sub).visibility == View.VISIBLE

    // ---------- v2.8.5 — Help drill-in sub-pages (guides / About) —
    // same pattern as the Settings sub-pages above.
    private val helpSubBlocks = listOf(
        R.id.block_guide_howto, R.id.block_guide_keyboard,
        R.id.block_guide_voice, R.id.block_help_about
    )

    private fun openHelpSub(blockId: Int, title: String) {
        pageFade()
        findViewById<TextView>(R.id.text_help_sub_title).text = title
        helpSubBlocks.forEach { id ->
            findViewById<View>(id).visibility =
                if (id == blockId) View.VISIBLE else View.GONE
        }
        findViewById<View>(R.id.help_list).visibility = View.GONE
        findViewById<ScrollView>(R.id.help_sub).visibility = View.VISIBLE
        findViewById<ScrollView>(R.id.help_sub).scrollTo(0, 0)
    }

    private fun closeHelpSub() {
        pageFade()
        helpSubBlocks.forEach { id ->
            findViewById<View>(id).visibility = View.GONE
        }
        findViewById<View>(R.id.help_sub).visibility = View.GONE
        findViewById<View>(R.id.help_list).visibility = View.VISIBLE
    }

    private fun isHelpSubOpen(): Boolean =
        findViewById<View>(R.id.help_sub).visibility == View.VISIBLE

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (isSettingsSubOpen()) {
            closeSettingsSub()
        } else if (isHelpSubOpen()) {
            closeHelpSub()
        } else if (isWordBankSubOpen()) {
            closeWordBankSub()
        } else {
            super.onBackPressed()
        }
    }

    // v2.10.15 — release the keypress-sound preview SoundPool.
    override fun onDestroy() {
        soundPreviewPool?.release()
        soundPreviewPool = null
        soundPreviewIds.clear()
        super.onDestroy()
    }

    /** v2.8.2 — row subtitles show the live value of each setting. */
    private fun refreshSettingsRows() {
        val fontSize = SettingsStore.keyFontSize(this)
        findViewById<TextView>(R.id.text_sub_font_size).text =
            fontSize.replaceFirstChar { it.uppercase() }
        val height = SettingsStore.keyboardHeight(this)
        findViewById<TextView>(R.id.text_sub_keyboard_height).text =
            height.replaceFirstChar { it.uppercase() }
        findViewById<TextView>(R.id.text_sub_theme_preset).text =
            SettingsStore.themePreset(this)
        val shape = SettingsStore.keyShape(this)
        findViewById<TextView>(R.id.text_sub_key_shape).text =
            shape.replaceFirstChar { it.uppercase() }
        findViewById<TextView>(R.id.text_sub_key_style).text =
            SettingsStore.keyStyle(this).replaceFirstChar { it.uppercase() }
        val bn = if (SettingsStore.autocorrectBangla(this)) "on" else "off"
        val en = if (SettingsStore.autocorrectEnglish(this)) "on" else "off"
        findViewById<TextView>(R.id.text_sub_autocorrect).text =
            "Bangla $bn · English $en"
        // v2.10.12 (5) — Typing rows: vibration / sound /
        // long-press delay / glide typing (Worker B reads the
        // same keys; defaults match the task exactly).
        val vib = SettingsStore.prefs(this).getString("vibration_mode", "light") ?: "light"
        findViewById<TextView>(R.id.text_sub_vibration).text =
            vib.replaceFirstChar { it.uppercase() }
        // v2.10.15 — Keypress sound subtitle shows the picked sound
        // (picker sub-page; "Off" = no sound, the default).
        findViewById<TextView>(R.id.text_sub_keypress_sound).text =
            keypressSoundDisplayName(SettingsStore.keypressSoundStyle(this))
        val lpd = SettingsStore.prefs(this).getString("long_press_delay", "medium") ?: "medium"
        findViewById<TextView>(R.id.text_sub_long_press_delay).text =
            lpd.replaceFirstChar { it.uppercase() }
        // v2.10.24 — Glide subtitle always says the layout limit;
        // the Switch itself already shows on/off.
        findViewById<TextView>(R.id.text_sub_glide_typing).text = "English layout only"
        val activeKey = SettingsStore.apiKeys(this).firstOrNull { it.active }
        findViewById<TextView>(R.id.text_sub_api_key).text =
            activeKey?.name ?: "No key added"
        findViewById<TextView>(R.id.text_sub_ai_writing_mode).text =
            SettingsStore.tone(this)
        // v2.10.0 — Account row: logged-in email, else licence status.
        findViewById<TextView>(R.id.text_sub_account).text =
            AuthRepository.currentEmail(this) ?: LicenseManager.statusText(this)
    }

    private fun isKeyboardEnabled(): Boolean {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    private fun isKeyboardCurrent(): Boolean {
        val current = Settings.Secure.getString(
            contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD
        ) ?: ""
        return current.startsWith(packageName)
    }

    /** Home status card — live state, no fake data. */
    private fun refreshHomeStatus() {
        val enabled = isKeyboardEnabled()
        val current = isKeyboardCurrent()
        findViewById<TextView>(R.id.home_status_text).text =
            homeStatusText(enabled, current)
        findViewById<TextView>(R.id.home_status_sub).text =
            homeStatusSub(enabled, current)
        findViewById<Button>(R.id.home_btn_enable).visibility =
            if (!enabled) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.home_btn_pick).visibility =
            if (enabled && !current) View.VISIBLE else View.GONE
        // v2.10.5 — Home redesign: Account card + My info, all live.
        findViewById<ImageView>(R.id.home_status_check).setBackgroundResource(
            if (current) R.drawable.bg_circle_green else R.drawable.bg_circle_grey)
        findViewById<TextView>(R.id.home_account_email).text =
            AuthRepository.currentEmail(this) ?: "Not logged in"
        // v2.10.28 — হোমের Package রো আর Account-এর Status
        // রো হুবহু একই লেখা/রং (statusLabelText দেখো)।
        findViewById<TextView>(R.id.home_account_package).text =
            statusLabelText("#97A8B4")
        findViewById<TextView>(R.id.home_account_ai).text =
            if (LicenseManager.isPremium(this)) "Unlocked" else "Locked"
        findViewById<Button>(R.id.home_btn_upgrade).visibility =
            if (LicenseManager.isPermanentPremium(this)) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.home_info_learned).text =
            SettingsStore.learnedDictionaryEntries(this).size.toString()
        findViewById<TextView>(R.id.home_info_shortcuts).text =
            SettingsStore.dictionaryEntries(this).size.toString()
    }

    // v2.8.6 — Undo for Learned Dictionary deletes: the deleted
    // word + its position, restored if Undo is tapped within 5s.
    private val wbUndoHandler = Handler(Looper.getMainLooper())
    private var wbUndoRunnable: Runnable? = null
    private var wbUndoWord: String? = null
    private var wbUndoIndex: Int = -1
    // v2.10.7 — Dictionary "See all" state: which section's
    // separate full page is open ("dict" / "learned" / null) and
    // the current search query on that page.
    private var wbSubKind: String? = null
    private var wbSubQuery: String = ""
    // v2.10.10 — Dictionary redesign state: which tab is showing
    // ("dict" / "learned", default Shortcuts) and the main tab's
    // search query (filters the active tab's list live).
    private var wbTab: String = "dict"
    private var wbQuery: String = ""

    private fun wbDp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** v2.10.5 — Dictionary inner lists did not scroll at all
     *  (v2.10.4 regression, phone-reported): with nested scrolling
     *  off, the outer page is never engaged as a nested parent, so
     *  its onInterceptTouchEvent steals the drag past touch slop
     *  and the inner view never gets MOVE events. Disallowing
     *  intercept for the whole gesture keeps the drag inside the
     *  inner view so it scrolls itself; nested dispatch stays off,
     *  so the page still never scrolls from inside a box. */
    private fun keepScrollInBox(scroll: NestedScrollView) {
        scroll.setOnTouchListener { v, event ->
            // requestDisallowInterceptTouchEvent lives on ViewParent
            // (ViewGroup), not on View — so it goes via v.parent.
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }

    /** Dictionary lists — shortcuts + learned words.
     *  v2.10.10 — redesign (Murad, 10 Dec 2026): Opt 3 base +
     *  Opt 2 tabs. Search box on top filters the ACTIVE tab's
     *  list live (same case-insensitive matching as the See-all
     *  page); segmented Shortcuts | Learned tabs show one list
     *  at a time (default Shortcuts). Every See-all shows the
     *  actual count; the Shortcuts header has a small green
     *  + Add (no count pill — v2.10.11). Main-tab rows have NO Edit/Delete —
     *  rows just accumulate; Edit/Delete live only on the
     *  See-all full page (wordBank*Row showActions = false here).
     *  Row icons: tag for shortcuts, open book for learned
     *  (the old muted dot is gone). 5-row cap (v2.10.11), alphabetical
     *  sorting, keepScrollInBox inner scroll — all as before. */
    private fun refreshWordBank() {
        val q = wbQuery.trim().lowercase()
        // --- Tabs: selected pill + white bold, inactive muted. ---
        val tabDict = findViewById<TextView>(R.id.text_wb_tab_shortcuts)
        val tabLearned = findViewById<TextView>(R.id.text_wb_tab_learned)
        if (wbTab == "dict") {
            tabDict.background = ContextCompat.getDrawable(this, R.drawable.bg_segment_selected)
            tabDict.setTextColor(Color.WHITE)
            tabDict.setTypeface(null, Typeface.BOLD)
            tabLearned.background = null
            tabLearned.setTextColor(Color.parseColor("#A3B4C2"))
            tabLearned.setTypeface(null, Typeface.NORMAL)
        } else {
            tabLearned.background = ContextCompat.getDrawable(this, R.drawable.bg_segment_selected)
            tabLearned.setTextColor(Color.WHITE)
            tabLearned.setTypeface(null, Typeface.BOLD)
            tabDict.background = null
            tabDict.setTextColor(Color.parseColor("#A3B4C2"))
            tabDict.setTypeface(null, Typeface.NORMAL)
        }
        findViewById<View>(R.id.layout_wb_section_dict).visibility =
            if (wbTab == "dict") View.VISIBLE else View.GONE
        findViewById<View>(R.id.layout_wb_section_learned).visibility =
            if (wbTab == "learned") View.VISIBLE else View.GONE

        // --- Shortcuts. ---
        // v2.8.9 — অক্ষর অনুযায়ী সাজানো (Murad, 8 Dec): আগের
        // অক্ষর প্রথমে, পরের অক্ষর শেষে (case-insensitive;
        // সংখ্যা অক্ষরের আগে)। শুধু দেখানো ক্রম — স্টোরেজ বদলায় না।
        val entries = SettingsStore.dictionaryEntries(this)
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.shortcut })
        val shownDict = entries.filter { q.isEmpty() ||
            it.shortcut.lowercase().contains(q) || it.word.lowercase().contains(q) }
        val dictContainer = findViewById<LinearLayout>(R.id.layout_wordbank_dictionary)
        dictContainer.removeAllViews()
        if (shownDict.isEmpty()) {
            dictContainer.addView(wordBankEmptyText(
                if (q.isEmpty()) "No shortcuts yet." else "No matches found."))
        } else {
            shownDict.take(4).forEachIndexed { i, e ->
                if (i > 0) dictContainer.addView(wordBankDivider())
                dictContainer.addView(wordBankShortcutRow(e.shortcut, e.word, false))
            }
        }
        val dictScroll = findViewById<NestedScrollView>(R.id.scroll_wordbank_dictionary)
        // v2.10.4 — XML-এ nestedScrollingEnabled দিলে ইনফ্লেশনে ক্র্যাশ (লাইন ২৬২); কোডে সেট করা।
        dictScroll.isNestedScrollingEnabled = false
        keepScrollInBox(dictScroll)
        val dictRows = shownDict.size.coerceAtMost(4)
        dictScroll.layoutParams.height = if (shownDict.isEmpty()) wbDp(42)
        else dictRows * wbDp(40) + (dictRows - 1) * wbDp(1)
        dictScroll.requestLayout()
        // See-all bottom row: only when more matches than the 4 shown.
        findViewById<View>(R.id.row_wb_see_all_dict).visibility =
            if (shownDict.size > 4) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.text_wb_see_all_dict).text =
            "See all ${shownDict.size} shortcuts"

        // --- Learned words. ---
        val learned = SettingsStore.learnedDictionaryEntries(this)
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
        val shownLearned = learned.filter { q.isEmpty() || it.lowercase().contains(q) }
        val learnedContainer = findViewById<LinearLayout>(R.id.layout_wordbank_learned)
        learnedContainer.removeAllViews()
        if (shownLearned.isEmpty()) {
            learnedContainer.addView(wordBankEmptyText(
                if (q.isEmpty()) "No learned words yet — long-press a + word from suggestion."
                else "No matches found."))
        } else {
            shownLearned.take(4).forEachIndexed { i, w ->
                if (i > 0) learnedContainer.addView(wordBankDivider())
                learnedContainer.addView(wordBankRow(w, false))
            }
        }
        val learnedScroll = findViewById<NestedScrollView>(R.id.scroll_wordbank_learned)
        learnedScroll.isNestedScrollingEnabled = false
        keepScrollInBox(learnedScroll)
        val learnedRows = shownLearned.size.coerceAtMost(4)
        // v2.10.7 — the empty box wraps its content now (was a
        // fixed 42dp, which clipped even one line): the message
        // may run to two lines and must never be cut off.
        learnedScroll.layoutParams.height = if (shownLearned.isEmpty())
            ViewGroup.LayoutParams.WRAP_CONTENT
        else learnedRows * wbDp(40) + (learnedRows - 1) * wbDp(1)
        learnedScroll.requestLayout()
        // Bottom row carries the count (never plain "See all");
        // the header "See all N" link is gone (v2.10.11).
        findViewById<View>(R.id.row_wb_see_all_learned).visibility =
            if (shownLearned.size > 4) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.text_wb_see_all_learned_row).text =
            "See all ${shownLearned.size} words"
        // Keep the separate full page in sync when the tab's data
        // changes (a delete/edit inside it calls refreshWordBank).
        if (isWordBankSubOpen()) refreshWordBankSub()
    }

    /** v2.10.7 — Dictionary "See all" separate full page (Murad,
     *  10 Dec 2026): NOT a popup, no ✕ button — a full page like
     *  the Settings sub-pages, back arrow at the top, search box
     *  filtering the full list. Rows here keep Edit + Delete
     *  (v2.10.10 — the main tab has none). */
    private fun openWordBankSub(kind: String, query: String = "") {
        pageFade()
        wbSubKind = kind
        // v2.10.10 — a See-all tap from the main tab carries its
        // search query over, so the full page shows the same matches.
        wbSubQuery = query
        findViewById<EditText>(R.id.edit_wb_search).setText(query)
        findViewById<TextView>(R.id.text_wb_sub_title).text =
            if (kind == "dict") "Dictionary with Shortcuts" else "Learned Dictionary"
        findViewById<View>(R.id.page_wordbank).visibility = View.GONE
        findViewById<View>(R.id.wordbank_sub).visibility = View.VISIBLE
        findViewById<ScrollView>(R.id.wordbank_sub).scrollTo(0, 0)
        refreshWordBankSub()
    }

    private fun closeWordBankSub() {
        if (!isWordBankSubOpen()) return
        pageFade()
        wbSubKind = null
        findViewById<EditText>(R.id.edit_wb_search).clearFocus()
        findViewById<View>(R.id.wordbank_sub).visibility = View.GONE
        findViewById<View>(R.id.page_wordbank).visibility = View.VISIBLE
        refreshWordBank()
    }

    private fun isWordBankSubOpen(): Boolean =
        findViewById<View>(R.id.wordbank_sub).visibility == View.VISIBLE

    private fun refreshWordBankSub() {
        val kind = wbSubKind ?: return
        val container = findViewById<LinearLayout>(R.id.layout_wb_sub_list)
        container.removeAllViews()
        val q = wbSubQuery.trim().lowercase()
        if (kind == "dict") {
            val entries = SettingsStore.dictionaryEntries(this)
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.shortcut })
                .filter { q.isEmpty() || it.shortcut.lowercase().contains(q) ||
                    it.word.lowercase().contains(q) }
            if (entries.isEmpty()) {
                container.addView(wordBankEmptyText(
                    if (q.isEmpty()) "No shortcuts yet." else "No matches found."))
            } else {
                entries.forEachIndexed { i, e ->
                    if (i > 0) container.addView(wordBankDivider())
                    container.addView(wordBankShortcutRow(e.shortcut, e.word, true, { showAddWordDialog(e) }) {
                        confirmDeleteShortcut(e)
                    })
                }
            }
        } else {
            val learned = SettingsStore.learnedDictionaryEntries(this)
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
                .filter { q.isEmpty() || it.lowercase().contains(q) }
            if (learned.isEmpty()) {
                container.addView(wordBankEmptyText(
                    if (q.isEmpty()) "No learned words yet — long-press a + word from suggestion."
                    else "No matches found."))
            } else {
                learned.forEachIndexed { i, w ->
                    if (i > 0) container.addView(wordBankDivider())
                    container.addView(wordBankRow(w, true) {
                        deleteLearnedWord(w)
                    })
                }
            }
        }
    }

    // ---------- v2.10.8 — Dictionary Backup & Restore ----------
    // Backup file (JSON): {"version":1,
    //   "shortcuts":[{"shortcut":"thx","word":"Thank you very much!"}],
    //   "learned":["word", ...]} — BOTH lists, so the words survive
    // an app delete or a wiped phone. Export uses the system file
    // picker (ACTION_CREATE_DOCUMENT — the user saves/sends the file
    // to Drive, WhatsApp, ...); import uses the file picker
    // (ACTION_OPEN_DOCUMENT). Restore MERGES: a backed-up shortcut
    // whose code already exists is NOT auto-replaced — it is skipped
    // and the existing duplicate rule is shown ("অলরেডি আগে এই
    // কোডে সেভ করা আছে।"). Result shows in the page's own message
    // line (text_wb_backup_msg) — an in-app message, never a system
    // Toast under the keyboard.
    private fun wbBackupMsg(text: String, ok: Boolean) {
        findViewById<TextView>(R.id.text_wb_backup_msg).apply {
            this.text = text
            setTextColor(Color.parseColor(if (ok) "#81C784" else "#FF8A80"))
            visibility = View.VISIBLE
        }
    }

    private fun dictionaryBackupJson(): String {
        val root = JSONObject()
        root.put("version", 1)
        val shortcuts = JSONArray()
        SettingsStore.dictionaryEntries(this).forEach { e ->
            shortcuts.put(JSONObject().put("shortcut", e.shortcut).put("word", e.word))
        }
        root.put("shortcuts", shortcuts)
        val learned = JSONArray()
        SettingsStore.learnedDictionaryEntries(this).forEach { learned.put(it) }
        root.put("learned", learned)
        return root.toString()
    }

    private fun startDictionaryBackup() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "nexakeyboard-dictionary-backup.json")
        }
        startActivityForResult(intent, REQUEST_CREATE_BACKUP)
    }

    private fun startDictionaryRestore() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            // "*/*": some file pickers hide .json files behind an
            // application/json filter; the JSON is validated below.
            type = "*/*"
        }
        startActivityForResult(intent, REQUEST_OPEN_BACKUP)
    }

    private fun writeDictionaryBackup(uri: Uri): Boolean {
        return try {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(dictionaryBackupJson().toByteArray(Charsets.UTF_8))
            } ?: return false
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun restoreDictionaryFromUri(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            } ?: run {
                wbBackupMsg("Could not read the backup file — nothing was restored", false)
                return
            }
            val root = JSONObject(text)
            val entries = SettingsStore.dictionaryEntries(this).toMutableList()
            var addedShortcuts = 0
            var skippedShortcuts = 0
            val arr = root.optJSONArray("shortcuts")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val sc = o.optString("shortcut", "").trim()
                    val w = o.optString("word", "").trim()
                    if (sc.isEmpty() || w.isEmpty()) continue
                    if (entries.any { it.shortcut.equals(sc, ignoreCase = true) }) {
                        skippedShortcuts++
                    } else {
                        entries.add(SettingsStore.DictionaryEntry(sc, w))
                        addedShortcuts++
                    }
                }
            }
            if (addedShortcuts > 0) SettingsStore.saveDictionaryEntries(this, entries)
            val learned = SettingsStore.learnedDictionaryEntries(this).toMutableList()
            var addedLearned = 0
            val learnedArr = root.optJSONArray("learned")
            if (learnedArr != null) {
                for (i in 0 until learnedArr.length()) {
                    val w = learnedArr.optString(i, "").trim()
                    if (w.isEmpty()) continue
                    if (learned.none { it.equals(w, ignoreCase = true) }) {
                        learned.add(w)
                        addedLearned++
                    }
                }
            }
            if (addedLearned > 0) SettingsStore.saveLearnedDictionaryEntries(this, learned)
            refreshWordBank()
            val parts = mutableListOf<String>()
            parts.add("Restored $addedShortcuts shortcut(s) and $addedLearned learned word(s)")
            if (skippedShortcuts > 0) {
                parts.add("$skippedShortcuts shortcut(s) skipped — This code is already saved.")
            }
            wbBackupMsg(parts.joinToString(". "), true)
        } catch (e: Exception) {
            wbBackupMsg("Backup file is not valid — nothing was restored", false)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQUEST_CREATE_BACKUP -> {
                val count = SettingsStore.dictionaryEntries(this).size
                val learned = SettingsStore.learnedDictionaryEntries(this).size
                if (writeDictionaryBackup(uri)) {
                    wbBackupMsg(
                        "Backup saved — $count shortcut(s) and $learned learned word(s)", true
                    )
                } else {
                    wbBackupMsg("Backup failed — try again", false)
                }
            }
            REQUEST_OPEN_BACKUP -> restoreDictionaryFromUri(uri)
        }
    }

    // v2.8.6 — Dictionary shortcut delete asks first (Murad): a
    // wrong tap used to delete the shortcut at once, with no way back.
    private fun confirmDeleteShortcut(e: SettingsStore.DictionaryEntry) {
        showFadeDialog(AlertDialog.Builder(this)
            .setTitle("Delete shortcut?")
            .setMessage("Delete '${e.shortcut}'?")
            .setPositiveButton("Delete") { _, _ ->
                SettingsStore.saveDictionaryEntries(
                    this,
                    SettingsStore.dictionaryEntries(this).filter {
                        it.shortcut != e.shortcut || it.word != e.word
                    }
                )
                refreshWordBank()
            }
            .setNegativeButton("Cancel", null)
            )
    }

    // v2.8.6 — Learned word delete: gone at once, but Undo brings
    // it back for 5 seconds (Murad).
    private fun deleteLearnedWord(w: String) {
        val learned = SettingsStore.learnedDictionaryEntries(this)
        val index = learned.indexOf(w)
        if (index < 0) return
        SettingsStore.saveLearnedDictionaryEntries(
            this, learned.filter { it != w }
        )
        refreshWordBank()
        showWordBankUndo(w, index)
    }

    private fun showWordBankUndo(word: String, index: Int) {
        wbUndoWord = word
        wbUndoIndex = index
        findViewById<TextView>(R.id.text_wb_undo_msg).text = "Deleted '$word'"
        findViewById<LinearLayout>(R.id.layout_wb_undo).visibility = View.VISIBLE
        wbUndoRunnable?.let { wbUndoHandler.removeCallbacks(it) }
        val r = Runnable { hideWordBankUndo() }
        wbUndoRunnable = r
        wbUndoHandler.postDelayed(r, 5000)
    }

    private fun hideWordBankUndo() {
        wbUndoRunnable?.let { wbUndoHandler.removeCallbacks(it) }
        wbUndoRunnable = null
        wbUndoWord = null
        wbUndoIndex = -1
        findViewById<LinearLayout>(R.id.layout_wb_undo).visibility = View.GONE
    }

    private fun undoWordBankDelete() {
        val word = wbUndoWord ?: return
        val index = wbUndoIndex
        val learned = SettingsStore.learnedDictionaryEntries(this).toMutableList()
        if (index in 0..learned.size) learned.add(index, word)
        else learned.add(word)
        SettingsStore.saveLearnedDictionaryEntries(this, learned)
        hideWordBankUndo()
        refreshWordBank()
    }

    // v2.8.4 — Add-word window: opens on top from the + next to
    // "Dictionary with Shortcuts". Save puts the entry straight into
    // the Dictionary list (same add logic as the old inline form).
    // v2.8.7 — Edit: existing != null হলে ফরমে আগের
    // shortcut + word ভরা থাকে; ডুপ্লিকেট শর্টকাটে সেভ নয়
    // (Murad, 7 Dec) — "অলরেডি আগে এই কোডে সেভ করা আছে।"
    // অটো-বদল নয় — ব্যবহারকারী নিজে কোড বদলাবে।
    private fun showAddWordDialog(existing: SettingsStore.DictionaryEntry? = null) {
        val dialog = fadeDialog(Dialog(this))
        dialog.setContentView(R.layout.dialog_add_word)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.findViewById<TextView>(R.id.text_wb_dialog_title).text =
            if (existing != null) "Edit shortcut" else "Add word"
        // v2.8.9 — ডায়ালগের মেসেজ ডায়ালগের ভেতরেই (Murad, 8 Dec):
        // সিস্টেম Toast কীবোর্ড খোলা থাকলে কীবোর্ডের নিচে চাপা
        // পড়ে — এই TextView-ই নোটিশের ফিক্সড জায়গা।
        val dialogMsg = dialog.findViewById<TextView>(R.id.text_wb_dialog_msg)
        // v2.10.19 (1) — "Saved" টাইটেলের পাশের ফাঁকা জায়গায়
        // (ডানদিকে) দেখাবে: নিচের dialogMsg এখন শুধু
        // ভুল/সতর্কতার লাইন।
        val titleSaved = dialog.findViewById<TextView>(R.id.text_wb_dialog_saved)
        val shortcutInput = dialog.findViewById<EditText>(R.id.input_wb_shortcut)
        val wordInput = dialog.findViewById<EditText>(R.id.input_wb_word)
        if (existing != null) {
            shortcutInput.setText(existing.shortcut)
            wordInput.setText(existing.word)
        }
        dialog.findViewById<Button>(R.id.btn_wb_add).setOnClickListener {
            val s = shortcutInput.text.toString().trim()
            val w = wordInput.text.toString().trim()
            if (s.isEmpty() || w.isEmpty()) {
                dialogMsg.text = "Enter both a shortcut and a word"
                dialogMsg.setTextColor(Color.parseColor("#FF8A80"))
                dialogMsg.visibility = View.VISIBLE
                titleSaved.visibility = View.GONE
                return@setOnClickListener
            }
            val entries = SettingsStore.dictionaryEntries(this)
            val clash = entries.any {
                it.shortcut.equals(s, ignoreCase = true) &&
                    !(existing != null && it.shortcut == existing.shortcut && it.word == existing.word)
            }
            if (clash) {
                dialogMsg.text = "This code is already saved."
                dialogMsg.setTextColor(Color.parseColor("#FF8A80"))
                dialogMsg.visibility = View.VISIBLE
                titleSaved.visibility = View.GONE
                return@setOnClickListener
            }
            val updated = if (existing != null) {
                entries.filter { !(it.shortcut == existing.shortcut && it.word == existing.word) } +
                    SettingsStore.DictionaryEntry(s, w)
            } else {
                entries.filter { it.shortcut != s } + SettingsStore.DictionaryEntry(s, w)
            }
            SettingsStore.saveDictionaryEntries(this, updated)
            refreshWordBank()
            // v2.10.19 (1) — "Saved" টাইটেলের পাশের ফাঁকা
            // জায়গায় (ডানদিকে): নিচের মেসেজ-লাইন এখন শুধু
            // ভুল/সতর্কতার জন্য; সেভ হলে এখানেই "Saved"।
            titleSaved.text = "Saved"
            titleSaved.visibility = View.VISIBLE
            dialogMsg.visibility = View.GONE
            Handler(Looper.getMainLooper()).postDelayed({ if (dialog.isShowing) dialog.dismiss() }, 900)
        }
        dialog.show()
    }

    private fun wordBankEmptyText(text: String): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#A3B4C2"))
            textSize = 15f
            setPadding(wbDp(16), wbDp(12), wbDp(16), wbDp(12))
        }

    private fun wordBankDivider(): View =
        View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, wbDp(1)
            )
            setBackgroundColor(Color.parseColor("#253C4A"))
        }

    // v2.10.10 — row icons (the muted dot is gone): a tag for a
    // shortcut row, an open book for a learned word (mockups).
    // 20dp, white, 12dp gap to the text — same slot the dot had.
    private fun wordBankTagIcon(): ImageView =
        ImageView(this).apply {
            setImageResource(R.drawable.ic_tag)
            setColorFilter(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(wbDp(20), wbDp(20)).apply {
                marginEnd = wbDp(12)
            }
        }

    private fun wordBankBookIcon(): ImageView =
        ImageView(this).apply {
            setImageResource(R.drawable.ic_dictionary)
            setColorFilter(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(wbDp(20), wbDp(20)).apply {
                marginEnd = wbDp(12)
            }
        }

    // One learned word: book icon + word (16sp = Manage row
    // titles, v2.10.11). The row is explicitly 40dp tall — the
    // scroll-height formula (rows * 40dp) only matches if the row
    // really is 40dp; before, wrap_content rows were ~20dp and the
    // card showed an empty band under the last row (v2.10.11).
    // showActions =
    // false on the main tab (Murad, 10 Dec 2026 — no Edit/Delete
    // there, rows just accumulate); true on the See-all page,
    // where the boxed ✕ deletes (Undo bar).
    private fun wordBankRow(text: String, showActions: Boolean, onDelete: () -> Unit = {}): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, wbDp(40)
            )
            setPadding(wbDp(16), 0, if (showActions) 0 else wbDp(16), 0)
            addView(wordBankBookIcon())
            addView(TextView(this@MainActivity).apply {
                this.text = text
                setTextColor(Color.WHITE)
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            if (showActions) addView(wordBankDeleteBox(onDelete))
        }

    // One shortcut, one line (v2.8.8-SHORTCUT-ROW — Murad,
    // 8 Dec 2026): tag icon + BOLD shortcut → muted word... —
    // single line, ellipsized; same 40dp height as learned rows
    // (v2.10.6). showActions = false on the main tab (no pencil,
    // no ✕); true on the See-all page: pencil (Edit) before the
    // boxed ✕, as before.
    private fun wordBankShortcutRow(shortcut: String, word: String, showActions: Boolean, onEdit: () -> Unit = {}, onDelete: () -> Unit = {}): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // v2.10.11 — explicit 40dp height (see wordBankRow):
            // 16sp text like the Manage titles, and the row really
            // is 40dp so the scroll-height formula leaves no gap.
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, wbDp(40)
            )
            setPadding(wbDp(16), 0, if (showActions) 0 else wbDp(16), 0)
            addView(wordBankTagIcon())
            addView(TextView(this@MainActivity).apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
                text = SpannableStringBuilder().apply {
                    append(shortcut)
                    setSpan(
                        StyleSpan(Typeface.BOLD),
                        0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    append(" → ")
                    val start = length
                    append(word)
                    setSpan(
                        ForegroundColorSpan(Color.parseColor("#97A8B4")),
                        start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            })
            if (showActions) {
                addView(wordBankEditBox(onEdit))
                addView(wordBankDeleteBox(onDelete))
            }
        }

    // The boxed ✕: a 20dp box with a 10sp ✕, centred in a 40dp
    // tap zone (the full row height, v2.10.6 compact), so it stays
    // easy to tap even though the box itself is small.
    private fun wordBankDeleteBox(onDelete: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(wbDp(40), wbDp(40))
            addView(TextView(this@MainActivity).apply {
                this.text = "✕"
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#A3B4C2"))
                textSize = 10f
                background = ContextCompat.getDrawable(
                    this@MainActivity, R.drawable.bg_delete_box
                )
                layoutParams = LinearLayout.LayoutParams(wbDp(20), wbDp(20))
            })
            setOnClickListener { onDelete() }
        }

    // v2.8.7 — Edit (পেনসিল): Delete বক্সের আগে বসে (Murad,
    // 7 Dec) — একই 40dp (v2.10.6 compact) ট্যাপ জোন, 20dp পেনসিল আইকন।
    private fun wordBankEditBox(onEdit: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(wbDp(40), wbDp(40))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_edit_pencil)
                setColorFilter(Color.parseColor("#A3B4C2"))
                layoutParams = LinearLayout.LayoutParams(wbDp(20), wbDp(20))
            })
            setOnClickListener { onEdit() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        // v2.5.4-diag — install the crash handler before super.onCreate,
        // so crashes while AppCompat starts are caught too and can
        // show CrashActivity.
        CrashHandler.install(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // v2.10.2 — দিনে একবারের লাইসেন্স sync (২৪ ঘণ্টা পার
        // হলে সার্ভার থেকে প্যাকেজ নামাবে; ব্যর্থ হলে কিছুই
        // বদলাবে না)।
        LicenseManager.syncLicenseIfDue(this)

        // v2.10.29 — আপডেট ব্যবস্থা: ব্যাকগ্রাউন্ড দৈনিক
        // চেক বসানো, অ্যাপ খুললে দিনে একবার পপআপ,
        // নোটিফিকেশন অনুমতি একবার চাওয়া, Settings-এর
        // "Check for updates" রো, আর নোটিফিকেশনে চাপ
        // দিয়ে খুললে সরাসরি আপডেট ডায়ালগ।
        UpdateManager.scheduleBackgroundCheck(this)
        UpdateManager.maybeCheckOnAppOpen(this)
        UpdateManager.maybeRequestNotificationPermission(this)
        findViewById<LinearLayout>(R.id.row_check_updates)
            .setOnClickListener { row ->
                val subtitle =
                    findViewById<TextView>(R.id.text_sub_check_updates)
                row.isEnabled = false
                UpdateManager.checkManually(this) { checking ->
                    row.isEnabled = !checking
                    subtitle.text = if (checking) {
                        "Checking for updates…"
                    } else {
                        versionLabel()
                    }
                }
            }
        handleUpdateIntent(intent)

        // ---------- 0. Microphone permission (v2.4) ----------
        // Voice typing needs RECORD_AUDIO at RUNTIME — declaring it in
        // the manifest alone is not enough, and no code ever asked for
        // it, so the mic failed the instant it was tapped. Ask on
        // launch (with an explanation first) and show the
        // state in a visible row the user can come back to.
        refreshMicStatus()
        // v2.8.2 — the mic row itself is the tap target now (the
        // old "Allow microphone permission" button is gone).
        findViewById<LinearLayout>(R.id.mic_permission_row).setOnClickListener {
            requestMicPermission()
        }
        if (!hasMicPermission()) {
            Toast.makeText(
                this, "Microphone permission is needed for voice typing",
                Toast.LENGTH_LONG
            ).show()
            requestMicPermission()
        }

        // v2.7.23 (৪) — ফোনের অনুমতির সারি তোলা হলো:
        // READ_PHONE_STATE আর নেই (মুরাদের সিদ্ধান্ত)।

        // ---------- 1. Enable / pick (v2.8.2 — rows now) ----------
        findViewById<LinearLayout>(R.id.row_enable_keyboard).setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        findViewById<LinearLayout>(R.id.row_pick_keyboard).setOnClickListener {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }

        // ---------- v2.8.2 — Settings rows open their sub-page ----------
        findViewById<LinearLayout>(R.id.row_key_font_size).setOnClickListener {
            openSettingsSub(R.id.block_key_font_size, "Key font size")
        }
        findViewById<LinearLayout>(R.id.row_keyboard_height).setOnClickListener {
            openSettingsSub(R.id.block_keyboard_height, "Keyboard height")
        }
        findViewById<LinearLayout>(R.id.row_theme_preset).setOnClickListener {
            openSettingsSub(R.id.block_theme_preset, "Keyboard theme presets")
        }
        findViewById<LinearLayout>(R.id.row_key_shape).setOnClickListener {
            openSettingsSub(R.id.block_key_shape, "Key shape")
        }
        findViewById<LinearLayout>(R.id.row_key_style).setOnClickListener {
            openSettingsSub(R.id.block_key_style, "Key style")
        }
        findViewById<LinearLayout>(R.id.row_autocorrect).setOnClickListener {
            openSettingsSub(R.id.block_autocorrect, "Auto-correction")
        }
        // v2.10.12 (5) — Typing selector rows open their sub-page.
        findViewById<LinearLayout>(R.id.row_vibration).setOnClickListener {
            openSettingsSub(R.id.block_vibration, "Keypress vibration")
        }
        // v2.10.15 — Keypress sound opens its picker sub-page; the
        // preview sounds are preloaded so a tap on a row plays at once.
        findViewById<LinearLayout>(R.id.row_keypress_sound).setOnClickListener {
            preloadKeypressSoundPreview()
            openSettingsSub(R.id.block_keypress_sound, "Keypress sound")
        }
        findViewById<LinearLayout>(R.id.row_long_press_delay).setOnClickListener {
            openSettingsSub(R.id.block_long_press_delay, "Long-press delay")
        }
        findViewById<LinearLayout>(R.id.row_api_key).setOnClickListener {
            openSettingsSub(R.id.block_api_key, "Gemini API key")
        }
        findViewById<LinearLayout>(R.id.row_ai_writing_mode).setOnClickListener {
            openSettingsSub(R.id.block_ai_writing_mode, "AI writing mode")
        }
        // v2.10.0 — Account (login + packages).
        findViewById<LinearLayout>(R.id.row_account).setOnClickListener {
            openSettingsSub(R.id.block_account, "Account")
            refreshAccountUi()
        }
        // v2.9.8-diag — Voice diagnostics log শেয়ার (Live
        // তদন্ত): filesDir-এর voice-diag.log FileProvider
        // দিয়ে শেয়ার-চুজারে যায় (WhatsApp-এ সাকিনকে
        // পাঠানো যাবে)।
        findViewById<LinearLayout>(R.id.row_share_voice_log).setOnClickListener {
            shareVoiceDiagLog()
        }
        findViewById<LinearLayout>(R.id.btn_settings_back).setOnClickListener {
            closeSettingsSub()
        }

        // v2.10.7 — Dictionary full page: back arrow + search box.
        findViewById<LinearLayout>(R.id.btn_wb_back).setOnClickListener {
            closeWordBankSub()
        }
        findViewById<EditText>(R.id.edit_wb_search).addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                wbSubQuery = s?.toString() ?: ""
                refreshWordBankSub()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        // ---------- v2.8.0 — Bottom navigation (Home / Dictionary /
        // Help / Settings). The app opens on Home now, not Settings.
        tabIds.forEachIndexed { i, id ->
            findViewById<LinearLayout>(id).setOnClickListener { showPage(i) }
        }

        // Home page — same actions as the Settings buttons.
        findViewById<Button>(R.id.home_btn_enable).setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        findViewById<Button>(R.id.home_btn_pick).setOnClickListener {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }

        // v2.10.5 — Home quick actions (mockup).
        // v2.10.12 (2) — Upgrade opens the purchase page now
        // (packages + payment live there); the Account page has
        // no offers any more.
        findViewById<Button>(R.id.home_btn_upgrade).setOnClickListener {
            showPage(3)
            openSettingsSub(R.id.block_purchase, "Upgrade")
            refreshPurchaseUi()
        }
        findViewById<LinearLayout>(R.id.home_tile_writing).setOnClickListener {
            showPage(3)
            openSettingsSub(R.id.block_ai_writing_mode, "AI writing mode")
        }
        findViewById<LinearLayout>(R.id.home_tile_dictionary).setOnClickListener {
            showPage(1)
        }
        // v2.10.6 — Clipboard tile replaced by "API key" (Murad,
        // 9 Dec): opens Settings -> Gemini API key page.
        findViewById<LinearLayout>(R.id.home_tile_apikey).setOnClickListener {
            showPage(3)
            openSettingsSub(R.id.block_api_key, "Gemini API key")
        }
        findViewById<LinearLayout>(R.id.home_tile_theme).setOnClickListener {
            showPage(3)
            openSettingsSub(R.id.block_theme_preset, "Keyboard theme presets")
        }

        // v2.10.10 — Dictionary tab: "+ Add" is a small green pill
        // in the Shortcuts header now (was a row in the card).
        findViewById<LinearLayout>(R.id.row_wb_add).setOnClickListener {
            showAddWordDialog()
        }
        // v2.10.10 — Dictionary redesign: main-tab search filters
        // the active tab live; segmented tabs switch lists; the
        // See-all rows open the full page carrying the query over.
        findViewById<EditText>(R.id.edit_wb_main_search).addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                wbQuery = s?.toString() ?: ""
                refreshWordBank()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
        findViewById<TextView>(R.id.text_wb_tab_shortcuts).setOnClickListener {
            wbTab = "dict"
            refreshWordBank()
        }
        findViewById<TextView>(R.id.text_wb_tab_learned).setOnClickListener {
            wbTab = "learned"
            refreshWordBank()
        }
        findViewById<View>(R.id.row_wb_see_all_dict).setOnClickListener {
            openWordBankSub("dict", wbQuery)
        }
        findViewById<View>(R.id.row_wb_see_all_learned).setOnClickListener {
            openWordBankSub("learned", wbQuery)
        }
        // v2.10.8 — Dictionary Backup & Restore (Murad,
        // 10 Dec 2026): rows in the Backup & Restore card.
        findViewById<LinearLayout>(R.id.row_wb_backup).setOnClickListener {
            startDictionaryBackup()
        }
        findViewById<LinearLayout>(R.id.row_wb_restore).setOnClickListener {
            startDictionaryRestore()
        }
        // v2.8.6 — the Undo bar for Learned Dictionary deletes.
        findViewById<TextView>(R.id.btn_wb_undo).setOnClickListener {
            undoWordBankDelete()
        }

        // Help — v2.8.5 rebuilt like the VPN's Help and Support:
        // Quick Guides open their own sub-page; the Chat on
        // WhatsApp button (v2.8.7 — the only button now) opens a
        // WhatsApp chat with Murad (the number itself is never
        // shown on screen).
        val openWhatsApp = {
            // v2.10.31 — Help-এও আগে থেকে তৈরি মেসেজ
            // (মুরাদ): ক্লিক করে সরাসরি পাঠানো যাবে।
            val helpText = URLEncoder.encode(
                "Hello, I need help with NexaKeyboard.", "UTF-8"
            )
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                whatsappLink(WHATSAPP_NUMBER) + "?text=" + helpText
            )))
        }
        findViewById<Button>(R.id.btn_help_message_us).apply {
            addWhatsAppIcon(this)
            setOnClickListener { openWhatsApp() }
        }
        findViewById<LinearLayout>(R.id.row_help_guide_howto).setOnClickListener {
            openHelpSub(R.id.block_guide_howto, "How to use the app")
        }
        findViewById<LinearLayout>(R.id.row_help_guide_keyboard).setOnClickListener {
            openHelpSub(R.id.block_guide_keyboard, "Keyboard isn't showing up")
        }
        findViewById<LinearLayout>(R.id.row_help_guide_voice).setOnClickListener {
            openHelpSub(R.id.block_guide_voice, "Voice typing isn't working")
        }
        findViewById<LinearLayout>(R.id.row_help_about).setOnClickListener {
            openHelpSub(R.id.block_help_about, "About, legal and licences")
        }
        findViewById<LinearLayout>(R.id.btn_help_back).setOnClickListener {
            closeHelpSub()
        }
        // v2.8.5 — the version comes from the installed package, not
        // a generated version class: the manual build has no Gradle-
        // generated one, so that reference would not compile there.
        val appVersion = versionLabel()
        findViewById<TextView>(R.id.text_help_app_version).text = appVersion
        findViewById<TextView>(R.id.text_help_about_version).text = appVersion

        showPage(0)
        refreshHomeStatus()
        refreshWordBank()
        // v2.10.0 — Account page + Google লগইনের deep-link ফেরত।
        refreshAccountUi()
        handleOAuthIntent(intent)
        handleOpenTabIntent(intent)

        // ---------- 2. Gemini API key — v2.5.13 new design
        // (Murad's picture): multiple keys, masked key on a card,
        // tap to change active, pencil to edit, trash to delete,
        // "+ Add new key" button, "Test" + AI Studio link below.
        // The full key is never shown on screen.
        refreshApiKeyList()

        findViewById<Button>(R.id.btn_add_key).setOnClickListener {
            showKeyDialog(existing = null)
        }
        findViewById<Button>(R.id.btn_get_key).setOnClickListener {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com"))
            )
        }
        // v2.3 — Test now REALLY calls Gemini ("Say OK") and shows the
        // result. The button is disabled while the call runs, so the
        // user is never left with no result. v2.5.13 — the active key
        // is the one tested. v2.5.14 — the result is only a Toast
        // popup ("Test succeeded" / "Test failed — reason"), no
        // persistent status line below.
        val btnTest = findViewById<Button>(R.id.btn_test_key)
        btnTest.setOnClickListener {
            val key = SettingsStore.activeGeminiKey(this)
            if (key.isBlank()) {
                Toast.makeText(this, "No API key saved yet", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            btnTest.isEnabled = false
            GeminiClient.testKey(key) { result ->
                btnTest.isEnabled = true
                when (result) {
                    is GeminiClient.GeminiResult.Ok -> {
                        Toast.makeText(
                            this, "Test succeeded",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    is GeminiClient.GeminiResult.Fail -> {
                        Toast.makeText(
                            this, "Test failed — ${result.reason}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

        // v2.7.41 (3) — Tone সেটিংস থেকে তোলা: মোড এখন কীবোর্ডের
        // Mode বাটনেই বদলানো যায় (SettingsStore.tone একই
        // সেটিং পড়ে/বদলায় — স্টোরেজ অক্ষত, শুধু এই UI-টা গেল)।

        // ---------- 6. Autocorrect per language ----------
        val swBn = findViewById<Switch>(R.id.switch_autocorrect_bangla)
        val swEn = findViewById<Switch>(R.id.switch_autocorrect_english)
        swBn.isChecked = SettingsStore.autocorrectBangla(this)
        swEn.isChecked = SettingsStore.autocorrectEnglish(this)
        swBn.setOnCheckedChangeListener { _, checked ->
            SettingsStore.prefs(this).edit().putBoolean("autocorrect_bangla", checked).apply()
            refreshSettingsRows()
        }
        swEn.setOnCheckedChangeListener { _, checked ->
            SettingsStore.prefs(this).edit().putBoolean("autocorrect_english", checked).apply()
            refreshSettingsRows()
        }

        // ---------- 8. Suggestions learning (v2.7.13 (১)) ----------
        // কীবোর্ড মুরাদের লেখা থেকে শিখবে (ডিফল্ট: অন) — বন্ধ
        // থাকলে নতুন কিছু শিখবে না, আগে শেখা ডেটাও সাজেশনে
        // আসবে না; "Clear learned words" শেখা পুরো মুছে ফেলে।
        // v2.8.6 — both rows moved to the Dictionary tab (Murad);
        // the wiring below is unchanged, only the place moved.
        val swLearn = findViewById<Switch>(R.id.switch_learn_suggestions)
        swLearn.isChecked = SettingsStore.isLearnEnabled(this)
        swLearn.setOnCheckedChangeListener { _, checked ->
            SettingsStore.setLearnEnabled(this, checked)
        }
        // v2.8.6 — "Clear learned words" moved to the Dictionary tab
        // (no chevron: it opens no page; the trash icon sits on the
        // right instead). It asks first now, and it clears only the
        // background learning data — the Learned Dictionary list
        // above it stays (Murad, 7 Dec 2026).
        findViewById<LinearLayout>(R.id.row_clear_learned).setOnClickListener {
            showFadeDialog(AlertDialog.Builder(this)
                .setTitle("Clear learned words?")
                .setMessage("Delete all data learned from your typing? Your saved words will stay.")
                .setPositiveButton("Delete") { _, _ ->
                    SettingsStore.clearLearnedWords(this)
                    Toast.makeText(this, "Learned words cleared", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                )
        }

        // v2.5.15 — "Bangla layout" radio removed entirely: the Bijoy
        // layout was deleted, only the Gboard direct layout remains.

        // ---------- 7. Theme editor ----------
        // v2.10.30 — আলাদা Dark টগল আর Key color অপশন তোলা
        // হলো (মুরাদ): শুধু তিনটা প্রিসেট (White/Grey/Dark),
        // প্রিসেট বাছলেই সব রং একসাথে বদলায়।

        // v2.10.35 — Key style: Grey (আগের শেডিং) / Outline
        // (শুধু আউটলাইন, গ্রে ফিল নয়) — Key shape-এর মতোই
        // অপশন রো (মুরাদ)। ডিফল্ট Grey।
        setupOptionRows(
            findViewById(R.id.segment_key_style),
            listOf(
                Triple("grey", "Grey", "Grey shading behind the keys"),
                Triple("outline", "Outline", "Only an outline around each key")
            ),
            SettingsStore.keyStyle(this)
        ) { v ->
            SettingsStore.setKeyStyle(this, v)
            refreshSettingsRows()
        }

        // v2.8.3 — key shape as option rows (Rounded | Square).
        setupOptionRows(
            findViewById(R.id.segment_key_shape),
            listOf(
                Triple("rounded", "Rounded", "Rounded corners"),
                Triple("square", "Square", "Square corners")
            ),
            SettingsStore.keyShape(this)
        ) { v ->
            SettingsStore.prefs(this).edit().putString("key_shape", v).apply()
            refreshSettingsRows()
        }

        // v2.8.3 — keyboard height as option rows.
        setupOptionRows(
            findViewById(R.id.segment_keyboard_height),
            listOf(
                Triple("short", "Short", "44dp"),
                Triple("medium", "Medium", "50dp"),
                Triple("tall", "Tall", "56dp")
            ),
            SettingsStore.keyboardHeight(this)
        ) { v ->
            SettingsStore.prefs(this).edit().putString("keyboard_height", v).apply()
            refreshSettingsRows()
        }

        // v2.10.12 (5) — Keypress vibration as option rows
        // (Off / Light / Medium; default Light). Worker B reads
        // the same "vibration_mode" key.
        setupOptionRows(
            findViewById(R.id.segment_vibration),
            listOf(
                Triple("off", "Off", "No vibration"),
                Triple("light", "Light", "Gentle vibration"),
                Triple("medium", "Medium", "Stronger vibration")
            ),
            SettingsStore.prefs(this).getString("vibration_mode", "light") ?: "light"
        ) { v ->
            SettingsStore.prefs(this).edit().putString("vibration_mode", v).apply()
            refreshSettingsRows()
        }

        // v2.10.12 (5) — Long-press delay as option rows
        // (Short / Medium / Long; default Medium). Worker B reads
        // the same "long_press_delay" key.
        setupOptionRows(
            findViewById(R.id.segment_long_press_delay),
            listOf(
                Triple("short", "Short", "Faster long-press"),
                Triple("medium", "Medium", "Default delay"),
                Triple("long", "Long", "Slower long-press")
            ),
            SettingsStore.prefs(this).getString("long_press_delay", "medium") ?: "medium"
        ) { v ->
            SettingsStore.prefs(this).edit().putString("long_press_delay", v).apply()
            refreshSettingsRows()
        }

        // v2.8.5 — AI Writing Mode as option rows: the same three
        // choices as the keyboard's Mode panel, writing the same
        // SettingsStore.tone the keyboard reads.
        setupOptionRows(
            findViewById(R.id.segment_ai_writing_mode),
            listOf(
                Triple("Original", "Original", "Exact words, punctuation only"),
                Triple("Refine", "Refine", "Polished, same language"),
                Triple("Professional", "Professional", "Formal rewrite")
            ),
            SettingsStore.tone(this)
        ) { v ->
            SettingsStore.prefs(this).edit().putString("tone", v).apply()
            refreshSettingsRows()
        }

        // Number row on/off (default: on).
        val swNumberRow = findViewById<Switch>(R.id.switch_number_row)
        swNumberRow.isChecked = SettingsStore.showNumberRow(this)
        swNumberRow.setOnCheckedChangeListener { _, checked ->
            SettingsStore.prefs(this).edit().putBoolean("number_row", checked).apply()
        }

        // v2.7.17 — কি-র উপরে ছোট বিকল্প চিহ্ন (long-press-এর
        // অক্ষর/চিহ্ন) দেখাবে কি না (ডিফল্ট: বন্ধ — আগের মতোই লুকানো)।
        val swShowKeyAlts = findViewById<Switch>(R.id.switch_show_key_alts)
        swShowKeyAlts.isChecked = SettingsStore.showKeyAlts(this)
        swShowKeyAlts.setOnCheckedChangeListener { _, checked ->
            SettingsStore.setShowKeyAlts(this, checked)
        }

        // v2.10.15 — Keypress sound as option rows (Off + 4 soft
        // sounds). Tapping a row previews that sound, then saves it;
        // the keyboard reads the same "keypress_sound_style" key.
        // v2.10.14's key_click.wav is gone entirely (Murad: harsh).
        setupOptionRows(
            findViewById(R.id.segment_keypress_sound),
            listOf(
                Triple("off", "Off", "No keypress sound"),
                Triple("soft", "Soft click", "Quiet and light"),
                Triple("gentle", "Gentle tap", "Barely-there tap"),
                Triple("typewriter", "Typewriter", "Classic typewriter tick"),
                Triple("pop", "Pop", "Soft bubble pop")
            ),
            SettingsStore.keypressSoundStyle(this)
        ) { v ->
            previewKeypressSound(v)
            SettingsStore.prefs(this).edit().putString("keypress_sound_style", v).apply()
            refreshSettingsRows()
        }

        // v2.10.12 (5) — Glide typing (default: on). Worker B
        // reads the same "glide_typing" key.
        val swGlideTyping = findViewById<Switch>(R.id.switch_glide_typing)
        swGlideTyping.isChecked =
            SettingsStore.prefs(this).getBoolean("glide_typing", true)
        swGlideTyping.setOnCheckedChangeListener { _, checked ->
            SettingsStore.prefs(this).edit().putBoolean("glide_typing", checked).apply()
            refreshSettingsRows()
        }

        // ---------- 5. Theme presets ----------
        // v2.10.30 — তিনটা প্রিসেট: White, Grey, Dark (মুরাদ)।
        // প্রিসেট বাছলেই ব্যাকগ্রাউন্ড, কি-র রং আর শেডিং
        // একসাথে বদলায় (saveThemePreset dark_theme/key_colour-ও
        // মিলিয়ে সেভ করে)।
        setupOptionRows(
            findViewById(R.id.segment_theme_preset),
            listOf(
                Triple("White", "White", "White keys on a light background"),
                Triple("Grey", "Grey", "Grey keys on a grey background"),
                Triple("Dark", "Dark", "Dark keys on a black background")
            ),
            SettingsStore.themePreset(this)
        ) { name ->
            val preset = SettingsStore.THEME_PRESETS.firstOrNull { it.name == name }
                ?: SettingsStore.THEME_PRESETS.first()
            SettingsStore.saveThemePreset(this, preset.name)
            refreshSettingsRows()
            Toast.makeText(this, "Keyboard theme preset: ${preset.name} ✓", Toast.LENGTH_SHORT).show()
        }

        // ---------- 4. Key font size ----------
        // v2.8.3 — option rows (Small | Medium | Large).
        setupOptionRows(
            findViewById(R.id.segment_key_font_size),
            listOf(
                Triple("small", "Small", "24sp"),
                Triple("medium", "Medium", "26sp"),
                Triple("large", "Large", "28sp")
            ),
            SettingsStore.keyFontSize(this)
        ) { size ->
            SettingsStore.saveKeyFontSize(this, size)
            refreshSettingsRows()
        }

        // ---------- 8. Dictionary — v2.7.10 (২)-এ টুলবারে নেওয়া হয়েছে:
        // সেটিংসের সেকশন তোলা (মুরাদের সংশোধন — ডিকশনারি টুলবারে
        // চেয়েছিলেন, সেটিংসে নয়); ডেটা (dictionary_entries) অক্ষত।

        // ---------- Toolbar order — v2.7.3-এ ডিলিট: টুলবার
        // এখন কীবোর্ডের মেনুবার (ফিচার প্যানেল) থেকেই ড্র্যাগ করে
        // রিঅ্যারেঞ্জ/হাইড করা যায় — সেটিংসে আলাদা সেকশন আর
        // দরকার নেই। (toolbarOrder ডেটা অক্ষত — মেনুবারই ব্যবহার করে।)

        // v2.5.15 — "Quick Phrases" section removed entirely
        // (at Murad's request). The keyboard's phrases mode and the
        // saved phrases are unchanged — only the Settings management
        // section is gone.

        // ---------- Clipboard history — v2.7.7-এ তুলে দেওয়া
        // হয়েছে: 'Clear clipboard history' এখন কীবোর্ডের
        // ভেতরের ক্লিপবোর্ড প্যানেলের হেডারেই থাকে (সেখানে
        // পিন করা আইটেম রেখে শুধু হিস্ট্রি মোছে + Undo আছে);
        // সেটিংসে এটা আর দরকার নেই। ----------

        // ---------- v2.5.15 — version line (at the very bottom):
        // the runtime PackageManager versionName is set, so no stale
        // hardcoded number ever stays. ----------
        refreshVersionLine()
        refreshSettingsRows()
    }

    override fun onResume() {
        super.onResume()
        refreshMicStatus()
        refreshApiKeyList()
        refreshHomeStatus()
        refreshWordBank()
        refreshSettingsRows()
        refreshAccountUi()
    }

    // refreshDictionaryList — v2.7.10 (২)-এ তোলা। v2.8.9: কীবোর্ডের
    // Dictionary প্যানেল বাদ গেছে — ডিকশনারি এখন শুধু অ্যাপের
    // Dictionary ট্যাবে দেখা/যোগ/মোছা যায়;
    // SettingsStore.dictionaryEntries ডেটা অক্ষত।

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC) {
            refreshMicStatus()
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            ) {
                Toast.makeText(
                    this, "Microphone permission granted ✓ — voice typing will work now",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    this,
                    "Microphone permission not granted — voice typing won't work",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    private fun requestMicPermission() {
        ActivityCompat.requestPermissions(
            this, arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC
        )
    }


    /**
     * v2.5.19 — when permission is granted the whole mic-permission
     * row disappears (GONE) — nothing shows; otherwise only one
     * full-width button "Allow microphone permission" (tap calls
     * requestMicPermission). onResume/onRequestPermissionsResult
     * call this already, so the row hides the moment permission
     * is granted and the user comes back.
     */
    private fun refreshMicStatus() {
        val row = findViewById<LinearLayout>(R.id.mic_permission_row)
        row.visibility = if (hasMicPermission()) View.GONE else View.VISIBLE
    }

    /**
     * v2.5.15 — version line (at the very bottom of Settings):
     * the runtime versionName is set, so a hardcoded old number
     * never stays.
     */
    /** v2.10.35 — ভার্সন লেখা এক জায়গায় (মুরাদ):
     *  "Version 2.10.35 · Build 154" — নাম + বিল্ড কোড,
     *  আসল PackageInfo থেকে (হার্ডকোড নয়)। হোমের নিচে,
     *  Settings-এর Check for updates-এর নিচে আর Help-এর
     *  About — তিন জায়গাতেই হুবহু এই লেখা। */
    @Suppress("DEPRECATION")
    private fun versionLabel(): String = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        "Version ${info.versionName ?: ""} · Build ${info.versionCode}"
    } catch (e: Exception) {
        "Version"
    }

    private fun refreshVersionLine() {
        val label = versionLabel()
        findViewById<TextView>(R.id.text_version).text = label
        findViewById<TextView>(R.id.text_sub_check_updates).text = label
    }

    /**
     * v2.5.13 — rebuild the key cards: each card has a name,
     * number, masked key, ACTIVE badge (only on the active key).
     * Tap a card = make that key active; pencil = edit; trash =
     * delete after confirm (deleting the active key makes the
     * first remaining key active). With no keys, a
     * "No key added yet" line shows.
     */
    /** v2.10.3 — Gemini API key page, Option 1 (Murad's choice):
     *  active key in a large card on top (green left edge + ACTIVE
     *  pill); other keys as compact rows in one shared card below;
     *  ADD NEW KEY + TEST are full-width buttons; AI Studio is a
     *  link. All behaviours kept: tap a card/row to activate,
     *  pencil to edit, trash to delete (with confirm). */
    private fun refreshApiKeyList() {
        val container = findViewById<LinearLayout>(R.id.layout_api_keys)
        container.removeAllViews()
        val keys = SettingsStore.apiKeys(this)
        if (keys.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No key added yet — tap \"+ Add new key\""
                setTextColor(Color.parseColor("#A3B4C2"))
                textSize = 15f
            }
            container.addView(empty)
            return
        }
        val inflater = LayoutInflater.from(this)
        val activeIdx = keys.indexOfFirst { it.active }
        // Active key: large card on top, green left edge.
        if (activeIdx >= 0) {
            val card = inflater.inflate(R.layout.item_api_key, container, false)
            card.background = ContextCompat.getDrawable(this, R.drawable.bg_api_key_card_active)
            fillApiKeyCard(card, keys, activeIdx)
            container.addView(card)
        }
        // Other keys: compact rows in one shared card.
        val others = keys.indices.filter { it != activeIdx }
        if (others.isNotEmpty()) {
            container.addView(TextView(this).apply {
                text = "Other keys"
                setTextColor(Color.parseColor("#A3B4C2"))
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setPadding(0, wbDp(16), 0, wbDp(8))
            })
            val othersCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_api_key_card)
            }
            others.forEachIndexed { pos, index ->
                if (pos > 0) {
                    othersCard.addView(View(this).apply {
                        setBackgroundColor(Color.parseColor("#253C4A"))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, wbDp(1)
                        )
                    })
                }
                othersCard.addView(apiKeyRow(keys, index))
            }
            container.addView(othersCard)
        }
        refreshSettingsRows()
    }

    /** Fill one item_api_key card (name, number, masked key, ACTIVE
     *  badge) and wire tap = activate, pencil = edit, trash = delete. */
    private fun fillApiKeyCard(card: View, keys: List<SettingsStore.ApiKeyEntry>, index: Int) {
        val entry = keys[index]
        card.findViewById<TextView>(R.id.text_key_name).text = entry.name
        card.findViewById<TextView>(R.id.text_key_number).text = "#${index + 1}"
        card.findViewById<TextView>(R.id.text_key_masked).text =
            SettingsStore.maskApiKey(entry.key)
        card.findViewById<TextView>(R.id.text_key_active).visibility =
            if (entry.active) View.VISIBLE else View.GONE
        card.setOnClickListener {
            if (!entry.active) {
                val updated = keys.mapIndexed { i, e -> e.copy(active = i == index) }
                SettingsStore.saveApiKeys(this, updated)
                refreshApiKeyList()
                Toast.makeText(this, "${entry.name} activated", Toast.LENGTH_SHORT).show()
            }
        }
        card.findViewById<ImageButton>(R.id.btn_edit_key).setOnClickListener {
            showKeyDialog(existing = index)
        }
        card.findViewById<ImageButton>(R.id.btn_delete_key).setOnClickListener {
            showFadeDialog(AlertDialog.Builder(this)
                .setTitle("Delete key?")
                .setMessage("Delete \"${entry.name}\"? AI will no longer work with this key.")
                .setPositiveButton("Delete") { _, _ ->
                    val remaining = keys.filterIndexed { i, _ -> i != index }
                    SettingsStore.saveApiKeys(this, remaining)
                    refreshApiKeyList()
                    Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                )
        }
    }

    /** Compact row for a non-active key: number + key icon +
     *  name/masked, pencil + trash at the end. Tap = activate. */
    private fun apiKeyRow(keys: List<SettingsStore.ApiKeyEntry>, index: Int): LinearLayout {
        val entry = keys[index]
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // v2.10.6 — compact rows (Murad, 9 Dec): 12dp -> 7dp
            // vertical padding; whole app is compact.
            setPadding(wbDp(16), wbDp(7), wbDp(16), wbDp(7))
        }
        row.addView(TextView(this).apply {
            text = "${index + 1}"
            setTextColor(Color.parseColor("#A3B4C2"))
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        })
        row.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_key)
            // v2.10.6 — muted key icon (was bright blue #64B5F6,
            // clashed with the monochrome + green palette).
            setColorFilter(Color.parseColor("#A3B4C2"))
            layoutParams = LinearLayout.LayoutParams(wbDp(20), wbDp(20)).apply {
                marginStart = wbDp(12)
            }
        })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = wbDp(12)
            }
        }
        texts.addView(TextView(this).apply {
            text = entry.name
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        })
        texts.addView(TextView(this).apply {
            text = SettingsStore.maskApiKey(entry.key)
            setTextColor(Color.parseColor("#C7D2E0"))
            textSize = 13f
            // v2.10.8 — masked line stays on ONE line (same as
            // the active card): wrap would make the row taller.
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(texts)
        row.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_edit)
            background = null
            contentDescription = "Edit"
            // v2.10.6 — smaller edit/delete buttons: 28dp, 4dp padding.
            layoutParams = LinearLayout.LayoutParams(wbDp(28), wbDp(28))
            setPadding(wbDp(4), wbDp(4), wbDp(4), wbDp(4))
            setOnClickListener { showKeyDialog(existing = index) }
        })
        row.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_delete)
            background = null
            contentDescription = "Delete"
            // v2.10.6 — smaller edit/delete buttons: 28dp, 4dp padding.
            layoutParams = LinearLayout.LayoutParams(wbDp(28), wbDp(28)).apply {
                marginStart = wbDp(4)
            }
            setPadding(wbDp(4), wbDp(4), wbDp(4), wbDp(4))
            setOnClickListener {
                showFadeDialog(AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete key?")
                    .setMessage("Delete \"${entry.name}\"? AI will no longer work with this key.")
                    .setPositiveButton("Delete") { _, _ ->
                        val remaining = keys.filterIndexed { i, _ -> i != index }
                        SettingsStore.saveApiKeys(this@MainActivity, remaining)
                        refreshApiKeyList()
                        Toast.makeText(this@MainActivity, "Deleted", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null)
                    )
            }
        })
        row.setOnClickListener {
            if (!entry.active) {
                val updated = keys.mapIndexed { i, e -> e.copy(active = i == index) }
                SettingsStore.saveApiKeys(this, updated)
                refreshApiKeyList()
                Toast.makeText(this, "${entry.name} activated", Toast.LENGTH_SHORT).show()
            }
        }
        return row
    }

    // ---------- v2.10.0 — Account (login + packages) ----------
    // লগইন প্যানেল + প্যাকেজের স্ট্রাকচার (মুরাদের সিদ্ধান্ত,
    // ৯ ডিসেম্বর ২০২৬): ইমেইল+পাসওয়ার্ড আর Google ওয়ান-ট্যাপ;
    // ৭ দিনের ফ্রি ট্রায়াল (এক ডিভাইসে একবারই); প্যাকেজ
    // Monthly ৳৯৯ / Yearly ৳৪৯৯ / Lifetime ৳৯৯৯ (ডিফল্ট দাম);
    // পেমেন্ট WhatsApp-এ (v2.10.23 — মুরাদ যাচাই
    // করে প্যাকেজ চালু করবেন)। সার্ভার কনফিগার না থাকলে সব
    // বাটন "Server not set up yet" জানায় আর AI ফিচার ফ্রি
    // থাকে (LicenseManager.isPremium) — কীবোর্ডের বেসিক
    // ফাংশনে (টাইপিং/সাজেশন/টুলবার/ডিকশনারি/ক্লিপবোর্ড/
    // লেআউট/ভয়েসের ভেতরের লজিক) এই পেজ কিছু বদলায় না।
    private var accountSelectedPackage: String = "monthly"
    // v2.10.2 — পেমেন্ট মাধ্যম: "bkash" বা "nagad"।
    // v2.10.3 — Account form now has two separate panels (login /
    // signup); this remembers which one is shown. Default: login.
    private var accountShowSignup: Boolean = false
    private var accountMsgView: TextView? = null
    // v2.10.12 (2) — the purchase page's own inline message line.
    private var purchaseMsgView: TextView? = null

    private fun isValidAccountEmail(email: String): Boolean {
        val at = email.indexOf("@")
        return at > 0 && email.indexOf(".", at) > at + 1
    }

    private fun accountMsg(text: String, ok: Boolean) {
        accountMsgView?.let {
            it.text = text
            it.setTextColor(Color.parseColor(if (ok) "#81C784" else "#FF8A80"))
            it.visibility = View.VISIBLE
        }
    }

    // v2.10.12 (1) — auth ERRORS as a popup dialog on top (above
    // the keyboard), not in the inline line below the form: the
    // inline line sits under the keyboard when it is open, so
    // errors were invisible. Success / progress messages stay
    // inline (accountMsg). The dialog has an OK button and is
    // dismissible; showing it hides any stale inline progress
    // text ("Logging in…") under the form.
    private fun accountErrorPopup(text: String) {
        accountMsgView?.visibility = View.GONE
        purchaseMsgView?.visibility = View.GONE
        showFadeDialog(AlertDialog.Builder(this)
            .setTitle("Error")
            .setMessage(text)
            .setPositiveButton("OK", null)
            )
    }

    // v2.10.12 (2) — the purchase page's inline message line
    // (same role as accountMsg, but for the purchase page).
    private fun purchaseMsg(text: String, ok: Boolean) {
        purchaseMsgView?.let {
            it.text = text
            it.setTextColor(Color.parseColor(if (ok) "#81C784" else "#FF8A80"))
            it.visibility = View.VISIBLE
        }
    }

    // v2.10.27 — আধুনিক বাটন ছন্দ (মুরাদের নির্দেশ
    // ১১ ডিসেম্বর ২০২৬: পুরো অ্যাপের সব বাটন আধুনিক হবে,
    // আয়তকার ব্লক দেখতে খারাপ): গোল পিল ব্যাকগ্রাউন্ড
    // (drawable-এ), sentence case লেখা (textAllCaps বন্ধ),
    // সব বাটনে একই উচ্চতা/প্যাডিং (উল্লম্ব 14dp), হালকা
    // ছায়া। স্পিনার (setAccountButtonLoading) আগের মতোই
    // সেন্টারে ঘোরে।
    private fun accountButton(text: String, onClick: (Button) -> Unit): Button =
        Button(this).apply {
            this.text = text
            setBackgroundResource(R.drawable.bg_dark_button)
            setTextColor(Color.WHITE)
            textSize = 15f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            setPadding(wbDp(16), wbDp(14), wbDp(16), wbDp(14))
            elevation = wbDp(2).toFloat()
            stateListAnimator = null
            setOnClickListener { onClick(this) }
        }

    // v2.10.27 — Continue with Google: আধুনিক অ্যাপগুলোর
    // মতো হালকা ব্যাকগ্রাউন্ড, গাঢ় লেখা, বামে রঙিন G
    // আইকন, গোল পিল। লোডিং স্পিনার লেখার রঙেই ঘোরে
    // (setAccountButtonLoading textColor নেয়) আর শেষে
    // G আইকন ফিরে আসে (compound drawable সেভ/রিস্টোর)।
    private fun googleButton(text: String, onClick: (Button) -> Unit): Button =
        Button(this).apply {
            this.text = text
            setBackgroundResource(R.drawable.bg_google_button)
            setTextColor(Color.parseColor("#202124"))
            textSize = 15f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            setPadding(wbDp(16), wbDp(14), wbDp(16), wbDp(14))
            elevation = wbDp(2).toFloat()
            stateListAnimator = null
            val gIcon = ContextCompat.getDrawable(
                this@MainActivity, R.drawable.ic_google_g
            )
            compoundDrawablePadding = wbDp(12)
            setCompoundDrawablesWithIntrinsicBounds(gIcon, null, null, null)
            setOnClickListener { onClick(this) }
        }

    // v2.10.16 (10) — লগইন/সাইন-আপ বাটনে লোডিং স্পিনার: ক্লিকে
    // বাটনের লেখা উঠে গিয়ে ভেতরে গোল স্পিনার ঘোরে; কাজ শেষে
    // (সফল/ব্যর্থ — দুই ক্ষেত্রেই) লেখা ফিরে আসে। Google বাটনে
    // ব্রাউজার খুলে যায় বলে ফিরে এলে প্যানেল নতুন করে বানানো
    // হয় (onResume → refreshAccountUi) — স্পিনার এমনিই সরে।
    private val accountLoadingButtons = mutableSetOf<Button>()
    private val accountLoadingPadding = mutableMapOf<Button, IntArray>()
    // v2.10.27 — লোডিংয়ের আগের compound drawable (Google
    // বাটনের G আইকন) সংরক্ষণ — স্পিনার শেষে ফেরত দিতে।
    private val accountLoadingDrawables =
        mutableMapOf<Button, Array<android.graphics.drawable.Drawable?>>()

    private fun setAccountButtonLoading(button: Button, loading: Boolean) {
        if (loading) {
            if (button in accountLoadingButtons) return
            // v2.10.26 — মোটা স্পিনার + ঠিক সেন্টারে (মুরাদের
            // নির্দেশ ১১ ডিসেম্বর ২০২৬): আগের platform চিকন
            // রিং বাম compound drawable হিসেবে বামে থাকত,
            // লেখা সেন্টারে থাকলেও স্পিনার বামে দেখাত। এখন
            // কাস্টম মোটা রিং (ThickSpinnerDrawable, সাদা), আর
            // দুই পাশের প্যাডিং হিসাব করে সমান বসানো হয় —
            // স্পিনার বাটনের ঠিক মাঝখানে ঘোরে।
            val spinnerSize = wbDp(22)
            // v2.10.27 — স্পিনারের রং বাটনের লেখার রঙে:
            // ডার্ক/সবুজ বাটনে সাদা, Google বাটনের হালকা
            // ব্যাকগ্রাউন্ডে গাঢ় (নইলে সাদা স্পিনার দেখা
            // যেত না)।
            val spinner = ThickSpinnerDrawable(
                spinnerSize, wbDp(4).toFloat(), button.currentTextColor
            )
            button.tag = button.text
            accountLoadingDrawables[button] = button.compoundDrawables.copyOf()
            accountLoadingPadding[button] = intArrayOf(
                button.paddingLeft, button.paddingTop,
                button.paddingRight, button.paddingBottom
            )
            button.minimumHeight = button.height
            button.text = ""
            button.isEnabled = false
            val sidePad = ((button.width - spinnerSize) / 2).coerceAtLeast(0)
            button.setPadding(
                sidePad, button.paddingTop, sidePad, button.paddingBottom
            )
            button.compoundDrawablePadding = 0
            button.setCompoundDrawablesWithIntrinsicBounds(spinner, null, null, null)
            spinner.start()
            accountLoadingButtons.add(button)
        } else {
            if (button !in accountLoadingButtons) return
            (button.compoundDrawables[0] as? android.graphics.drawable.Animatable)?.stop()
            // v2.10.27 — আগের compound drawable ফেরত (Google
            // বাটনের G আইকন); না থাকলে খালি।
            val saved = accountLoadingDrawables.remove(button)
            if (saved != null) {
                button.setCompoundDrawablesWithIntrinsicBounds(
                    saved[0], saved[1], saved[2], saved[3]
                )
            } else {
                button.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0)
            }
            accountLoadingPadding.remove(button)?.let { p ->
                button.setPadding(p[0], p[1], p[2], p[3])
            }
            button.text = button.tag as? CharSequence ?: ""
            button.isEnabled = true
            button.minimumHeight = 0
            accountLoadingButtons.remove(button)
        }
    }

    private fun accountSectionTitle(text: String): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#A3B4C2"))
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, wbDp(16), 0, wbDp(8))
        }

    /** v2.10.20 — Account বিবরণের একটা রো: বামে লেবেল (ধূসর),
     *  ডানে মান (সাদা/সবুজ), এক লাইনে। */
    private fun accountDetailRow(label: String, value: String, valueColor: String = "#FFFFFF"): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, wbDp(9), 0, wbDp(9))
            addView(accountText(label, 14f, "#97A8B4"))
            addView(accountText(value, 15f, valueColor).apply {
                gravity = Gravity.END
                isSingleLine = true
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        }

    private fun accountDivider(): View = View(this).apply {
        setBackgroundColor(Color.parseColor("#253C4A"))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, wbDp(1)
        )
    }

    /** v2.10.20 — সবুজ প্রাইমারি বাটন (মকআপের Upgrade) —
     *  bg_green_button (#43A047), ADD NEW KEY-এর মতোই। */
    private fun accountGreenButton(text: String, onClick: (Button) -> Unit): Button =
        Button(this).apply {
            this.text = text
            setBackgroundResource(R.drawable.bg_green_button)
            setTextColor(Color.WHITE)
            textSize = 15f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            setPadding(wbDp(16), wbDp(14), wbDp(16), wbDp(14))
            elevation = wbDp(2).toFloat()
            stateListAnimator = null
            setOnClickListener { onClick(this) }
        }

    /** v2.10.28 — একীভূত স্ট্যাটাস লেখা (মুরাদের নির্দেশ
     *  ১১ ডিসেম্বর ২০২৬): হোমের Package রো আর Account-এর
     *  Status রো-তে হুবহু একই ফরম্যাট ("Trial · 7 days
     *  left")। প্যাকেজের নাম স্বাভাবিক রঙে (mainColor),
     *  "· 7 days left" অংশটা সবুজে (মেয়াদ শেষ হলে
     *  অ্যাম্বার) — পুরো লেখা সবুজ নয়। */
    private fun statusLabelText(mainColor: String): CharSequence {
        val label = LicenseManager.statusLabel(this)
        val suffix = label.suffix ?: return label.main
        val sb = SpannableStringBuilder()
        sb.append(label.main)
        val start = sb.length + 1
        sb.append(" ").append(suffix)
        sb.setSpan(
            ForegroundColorSpan(Color.parseColor(label.suffixColor)),
            start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        // main অংশের রং কলারের TextView-র রঙেই থাকে;
        // mainColor শুধু ডকুমেন্টেশনের জন্য নয় — span
        // দিয়ে নিশ্চিত করা হয় যাতে দুই জায়গায় একই থাকে।
        sb.setSpan(
            ForegroundColorSpan(Color.parseColor(mainColor)),
            0, label.main.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return sb
    }

    /** v2.10.28 — হোম পেজের ছোট Upgrade পিলের হুবহু কপি
     *  (24dp উঁচু, 12sp bold, bg_green_pill) — Account
     *  কার্ডের Status রো-তে বসে। */
    private fun smallUpgradePill(): Button =
        Button(this).apply {
            text = "Upgrade"
            setBackgroundResource(R.drawable.bg_green_pill)
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            minHeight = 0
            minWidth = 0
            minimumHeight = 0
            minimumWidth = 0
            setPadding(wbDp(12), 0, wbDp(12), 0)
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, wbDp(24)
            ).apply { marginStart = wbDp(8) }
            setOnClickListener {
                showPage(3)
                openSettingsSub(R.id.block_purchase, "Upgrade")
                refreshPurchaseUi()
            }
        }

    /** v2.10.28 — সরু আধুনিক Log out বাটন (মকআপ অনুমোদিত):
     *  মোটা পুরো-চওড়া বাটন নয় — মাঝখানে বসানো ছোট
     *  আউটলাইন পিল, হালকা লালচে রং, পাশে লগআউট আইকন। */
    private fun logoutButton(onClick: () -> Unit): Button =
        Button(this).apply {
            text = "Log out"
            setBackgroundResource(R.drawable.bg_logout_button)
            setTextColor(Color.parseColor("#EF9A9A"))
            textSize = 15f
            isAllCaps = false
            minHeight = 0
            minWidth = 0
            minimumHeight = 0
            minimumWidth = 0
            setPadding(wbDp(16), 0, wbDp(16), 0)
            stateListAnimator = null
            val icon = ContextCompat.getDrawable(
                this@MainActivity, R.drawable.ic_logout
            )
            compoundDrawablePadding = wbDp(8)
            setCompoundDrawablesWithIntrinsicBounds(icon, null, null, null)
            layoutParams = LinearLayout.LayoutParams(wbDp(168), wbDp(42)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = wbDp(24)
            }
            setOnClickListener { onClick() }
        }

    /** v2.10.20 — লগইন থাকা ইউজারের Account বিবরণ (মকআপ):
     *  Email / Package / Status / Activated on / Expires on /
     *  AI features। তথ্য Supabase থেকে (expiry + activation),
     *  ফোনে ক্যাশ করা; Activated on না জানা থাকলে রো লুকায়।
     *  v2.10.28 — Status রো-তেই ছোট Upgrade পিল (আলাদা
     *  বড় বাটন নয়), কার্ডের শেষে Password রো (ডানে
     *  "Change password" / Google-only হলে "Set password")। */
    /** v2.10.35 — মোবাইল নম্বর একবার যোগের ফরম (মুরাদ):
     *  যোগ হয়ে গেলে অ্যাপ থেকে বদলানো যাবে না, সাপোর্টে
     *  যোগাযোগ করতে হবে — ফরমেই লেখা থাকে। */
    private fun showAddPhoneDialog() {
        val session = AuthRepository.currentSession(this) ?: return
        val input = EditText(this).apply {
            hint = "Phone number"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setTextColor(Color.parseColor("#FFFFFF"))
            setHintTextColor(Color.parseColor("#97A8B4"))
            setSingleLine(true)
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(wbDp(20), wbDp(8), wbDp(20), 0)
            addView(input)
            addView(accountText(
                "You can add your phone number only once. " +
                    "To change it later, please contact support.",
                13f, "#97A8B4"
            ).apply { setPadding(0, wbDp(10), 0, 0) })
        }
        val dialog = showFadeDialog(AlertDialog.Builder(this)
            .setTitle("Add phone number")
            .setView(form)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null))
        val okButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        okButton.setOnClickListener {
            val phone = input.text.toString().trim()
            val digits = phone.filter { it.isDigit() }
            if (digits.length !in 11..15 ||
                !phone.all { it.isDigit() || it == '+' || it == ' ' }
            ) {
                accountErrorPopup("Enter a valid phone number")
                return@setOnClickListener
            }
            okButton.isEnabled = false
            AuthRepository.addPhoneNumber(this, session, phone) { ok, m ->
                if (!ok) {
                    okButton.isEnabled = true
                    accountErrorPopup(m)
                    refreshAccountUi()
                } else {
                    dialog.dismiss()
                    refreshAccountUi()
                    accountMsg("Phone number saved", true)
                }
            }
        }
    }

    private fun accountDetailsCard(): LinearLayout {
        val card = accountCard()
        // v2.10.34 — নাম / ইমেইল / ফোন ক্রমানুযায়ী সবার উপরে
        // (মুরাদ): নাম/ফোন সাইন-আপে নেওয়া, user_metadata-তে
        // থাকে; ক্যাশে না থাকলে সার্ভার থেকে এনে রো ভরে।
        // তথ্য না থাকলে রো দেখায় না (ফাঁকা রো দেখতে খারাপ)।
        val session = AuthRepository.currentSession(this)
        val nameRow = accountDetailRow("Name", session?.name ?: "")
        val phoneRow = accountDetailRow("Phone", session?.phone ?: "")
        val nameDivider = accountDivider()
        val phoneDivider = accountDivider()
        fun showNamePhone(name: String, phone: String) {
            (nameRow.getChildAt(1) as TextView).text = name
            nameRow.visibility = if (name.isNotBlank()) View.VISIBLE else View.GONE
            nameDivider.visibility = nameRow.visibility
            // v2.10.35 — ফোন না থাকলে রো লুকায় না: "Add phone
            // number" দেখায়, ক্লিকে একবার যোগ করা যায়
            // (মুরাদ)। যোগ হয়ে গেলে শুধু নম্বরটাই থাকে,
            // বদলানোর কোনো বাটন নেই।
            val phoneValue = phoneRow.getChildAt(1) as TextView
            if (phone.isNotBlank()) {
                phoneValue.text = phone
                phoneValue.setTextColor(Color.parseColor("#FFFFFF"))
                phoneRow.isClickable = false
                phoneRow.setOnClickListener(null)
            } else {
                phoneValue.text = "Add phone number"
                phoneValue.setTextColor(Color.parseColor("#8FB8D8"))
                phoneRow.isClickable = true
                phoneRow.isFocusable = true
                phoneRow.setOnClickListener { showAddPhoneDialog() }
            }
            phoneRow.visibility = View.VISIBLE
            phoneDivider.visibility = View.VISIBLE
        }
        card.addView(nameRow)
        card.addView(nameDivider)
        card.addView(
            accountDetailRow("Email", AuthRepository.currentEmail(this) ?: "")
        )
        card.addView(phoneDivider)
        card.addView(phoneRow)
        card.addView(accountDivider())
        showNamePhone(session?.name ?: "", session?.phone ?: "")
        if (session != null &&
            (session.name.isBlank() || session.phone.isBlank())
        ) {
            AuthRepository.fetchUserNamePhone(this, session) { name, phone ->
                showNamePhone(
                    name.ifBlank { session.name },
                    phone.ifBlank { session.phone }
                )
            }
        }
        card.addView(
            accountDetailRow("Package", LicenseManager.packageDisplayName(this))
        )
        card.addView(accountDivider())
        // Status রো: বামে লেবেল, ডানে স্ট্যাটাস লেখা +
        // হোমের মতো ছোট Upgrade পিল (Lifetime/Insider-এ
        // পিল থাকবে না — বিদ্যমান নিয়ম)।
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, wbDp(9), 0, wbDp(9))
            addView(accountText("Status", 14f, "#97A8B4"))
            addView(accountText("", 15f, "#FFFFFF").apply {
                text = statusLabelText("#FFFFFF")
                gravity = Gravity.END
                isSingleLine = true
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            if (!LicenseManager.isPermanentPremium(this@MainActivity)) {
                addView(smallUpgradePill())
            }
        })
        LicenseManager.activatedOnText(this)?.let {
            card.addView(accountDivider())
            card.addView(accountDetailRow("Activated on", it))
        }
        LicenseManager.expiresOnText(this)?.let {
            card.addView(accountDivider())
            card.addView(accountDetailRow("Expires on", it))
        }
        card.addView(accountDivider())
        val aiUnlocked = LicenseManager.isPremium(this)
        card.addView(
            accountDetailRow(
                "AI features",
                if (aiUnlocked) "Unlocked" else "Locked",
                if (aiUnlocked) "#81C784" else "#FFFFFF"
            )
        )
        // Password রো: ডান পাশের লেখায় ক্লিক করলে আগের
        // পাসওয়ার্ড বদলের ফর্মই আসে। Google-only অ্যাকাউন্টে
        // লেখাটা "Set password" — providers অ্যাসিঙ্কে জানা
        // যায় বলে প্রথমে "Change password" দেখিয়ে পরে
        // বদলে দেওয়া হয় (ক্লিকের লজিক আগের মতোই)।
        card.addView(accountDivider())
        val passwordAction = accountText("Change password", 15f, "#8FB8D8").apply {
            gravity = Gravity.END
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, wbDp(9), 0, wbDp(9))
            val ripple = android.util.TypedValue()
            theme.resolveAttribute(
                android.R.attr.selectableItemBackground, ripple, true
            )
            setBackgroundResource(ripple.resourceId)
            isClickable = true
            isFocusable = true
            addView(accountText("Password", 14f, "#97A8B4"))
            addView(passwordAction)
            setOnClickListener { showChangePasswordDialog() }
        })
        AuthRepository.currentSession(this)?.let { session ->
            AuthRepository.fetchUserProviders(session.accessToken) { providers ->
                if (providers != null && providers.size == 1 &&
                    providers[0] == "google"
                ) {
                    passwordAction.text = "Set password"
                }
            }
        }
        return card
    }

    private fun accountCard(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_dark_panel)
            setPadding(wbDp(16), wbDp(12), wbDp(16), wbDp(12))
        }

    private fun accountText(text: String, size: Float = 15f, color: String = "#FFFFFF"): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.parseColor(color))
        }

    /** v2.10.3 — পাসওয়ার্ড ঘর + চোখের আইকন (শো/হাইড টগল):
     *  চাপলে পাসওয়ার্ড দেখা যায় (চোখ সবুজ হয়), আবার চাপলে
     *  লুকায় — গ্রাহক টাইপ ঠিক হয়েছে কিনা দেখতে পারে।
     *  Row + EditText ফেরত দেয়; কলার Row-টা ফর্মে বসায়। */
    private fun passwordField(hint: String): Pair<LinearLayout, EditText> {
        var showing = false
        val input = EditText(this).apply {
            this.hint = hint
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#97A8B4"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val eye = ImageButton(this).apply {
            setImageResource(R.drawable.ic_visibility)
            background = null
            contentDescription = "Show password"
            setColorFilter(Color.parseColor("#97A8B4"))
            setPadding(wbDp(8), wbDp(8), wbDp(4), wbDp(8))
            setOnClickListener {
                showing = !showing
                input.inputType = InputType.TYPE_CLASS_TEXT or if (showing)
                    InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                else InputType.TYPE_TEXT_VARIATION_PASSWORD
                input.typeface = Typeface.DEFAULT
                setColorFilter(Color.parseColor(if (showing) "#81C784" else "#97A8B4"))
                contentDescription = if (showing) "Hide password" else "Show password"
                input.setSelection(input.text.length)
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(input)
            addView(eye)
        }
        return row to input
    }

    /** Google লগইনের deep-link ফেরত: Supabase authorize-এর
     *  পর ব্রাউজার com.murad.nexakeyboard://oauth2-এ ফেরায়;
     *  onCreate (ঠান্ডা শুরু) আর onNewIntent (গরম) — দুই
     *  জায়গা থেকেই ধরা হয়। */
    private fun handleOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme != "com.murad.nexakeyboard" || data.host != "oauth2") return
        // v2.10.22 (2) — রিসেট-লিংক (type=recovery): লগইন নয়,
        // সরাসরি নতুন পাসওয়ার্ডের ফরম খুলবে।
        val recoveryToken = AuthRepository.recoveryToken(data)
        if (recoveryToken != null) {
            showResetPasswordDialog(recoveryToken)
            return
        }
        AuthRepository.handleOAuthRedirect(
            this, data,
            onSynced = { synced ->
                // v2.10.26 — Google প্রথম লগইনেও অটো-ট্রায়াল,
                // সিঙ্ক শেষে প্যাকেজ ফ্রেশ হলেই।
                if (synced) maybeAutoStartTrialAfterLogin()
            }
        ) { result ->
            when (result) {
                is AuthRepository.AuthResult.Ok -> {
                    refreshAccountUi()
                    refreshSettingsRows()
                    Toast.makeText(
                        this, "Logged in as ${result.session.email}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is AuthRepository.AuthResult.Fail -> {
                    Toast.makeText(this, result.reason, Toast.LENGTH_LONG).show()
                    refreshAccountUi()
                }
                AuthRepository.AuthResult.NeedsEmailConfirmation -> {
                    refreshAccountUi()
                }
                AuthRepository.AuthResult.AlreadyExists -> {
                    refreshAccountUi()
                }
            }
        }
    }

    /** v2.10.26 — লগইনের পর অটো-ট্রায়াল: লাইসেন্স সিঙ্ক
     *  সফলভাবে শেষ হওয়ার পরেই ডাকা হয় (প্যাকেজ ফ্রেশ)।
     *  গার্ড: প্যাকেজ ঠিক 'free' এবং ট্রায়াল available —
     *  premium/trial/insider-এ কখনো চলে না। startTrialChecked-এর
     *  নিজের গার্ড (ফোনের trial_used + সার্ভারের trial_used +
     *  ডিভাইস RPC) ডাবল-স্টার্ট আটকায়; একবার চালু হলে
     *  প্যাকেজ 'trial' হয়ে এই গার্ডেই আর ঢোকে না। ব্যর্থ
     *  হলে চুপ — রুটিন লগইনে পপআপ নয়। */
    private fun maybeAutoStartTrialAfterLogin() {
        if (!LicenseManager.isFreePackage(this)) return
        if (!LicenseManager.isTrialAvailable(this)) return
        LicenseManager.startTrialChecked(this) { ok ->
            if (ok) {
                refreshAccountUi()
                refreshSettingsRows()
                accountMsg("Your 7-day free trial has started", true)
            }
        }
    }

    /** v2.10.22 (2) — রিসেট-লিংক থেকে আসা নতুন পাসওয়ার্ডের
     *  ফরম (ডায়ালগ): নতুন পাসওয়ার্ড + আবার লিখে নিশ্চিত করা,
     *  চোখের আইকনসহ (passwordField)। recovery টোকেন দিয়ে
     *  updateUser ডাকা হয় — সেশন সেভ হয় না, লগইন হয় না।
     *  সফল হলে ডায়ালগ বন্ধ হয়ে লগইন প্যানেলে নিয়ে যাওয়া হয়
     *  (অটো-লগইন নয় — নতুন পাসওয়ার্ডে লগইন করতে হবে)।
     *  নিয়ম signup-এর মতো: কমপক্ষে ৬ অক্ষর, দুইবার মিলতে হবে;
     *  ব্যর্থ হলে এরর পপআপ (লগইন এরর পপআপের ধাঁচে)। */
    private fun showResetPasswordDialog(recoveryToken: String) {
        val (newRow, newInput) = passwordField("New password (at least 6 characters)")
        val (confirmRow, confirmInput) = passwordField("Retype new password")
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(wbDp(4), wbDp(8), wbDp(4), 0)
            addView(newRow)
            addView(confirmRow)
        }
        val dialog = fadeDialog(AlertDialog.Builder(this)
            .setTitle("Set a new password")
            .setView(form)
            .setPositiveButton("Set password", null)
            .setNegativeButton("Cancel", null)
            .create())
        dialog.show()
        val okButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        okButton.setOnClickListener {
            val pw = newInput.text.toString()
            val cp = confirmInput.text.toString()
            if (pw.length < 6) {
                accountErrorPopup("Password must be at least 6 characters")
                return@setOnClickListener
            }
            if (pw != cp) {
                accountErrorPopup("Passwords don't match")
                return@setOnClickListener
            }
            okButton.isEnabled = false
            AuthRepository.updatePassword(recoveryToken, pw) { ok, m ->
                if (!ok) {
                    okButton.isEnabled = true
                    accountErrorPopup(m)
                } else {
                    dialog.dismiss()
                    accountShowSignup = false
                    showPage(3)
                    openSettingsSub(R.id.block_account, "Account")
                    refreshAccountUi()
                    refreshSettingsRows()
                    accountMsg("Password changed — log in with your new password", true)
                }
            }
        }
    }

    /** v2.10.22 (3) — Change password বাটনের ফরম: প্রথমে
     *  providers দেখে Google-অ্যাকাউন্ট কিনা ঠিক করো — শুধু
     *  google হলে পুরোনো পাসওয়ার্ডের ঘর ছাড়াই "Set password"
     *  ফরম; জানা না গেলে পুরোনো-ঘরসহ ফরমই (নিরাপদ ডিফল্ট)। */
    private fun showChangePasswordDialog() {
        val session = AuthRepository.currentSession(this) ?: return
        AuthRepository.fetchUserProviders(session.accessToken) { providers ->
            val googleOnly = providers != null &&
                providers.size == 1 && providers[0] == "google"
            showChangePasswordForm(googleOnly)
        }
    }

    private fun showChangePasswordForm(googleOnly: Boolean) {
        val email = AuthRepository.currentEmail(this) ?: return
        val (oldRow, oldInput) = passwordField("Old password")
        val (newRow, newInput) = passwordField("New password (at least 6 characters)")
        val (confirmRow, confirmInput) = passwordField("Retype new password")
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(wbDp(4), wbDp(8), wbDp(4), 0)
            if (!googleOnly) addView(oldRow)
            addView(newRow)
            addView(confirmRow)
        }
        val dialog = fadeDialog(AlertDialog.Builder(this)
            .setTitle(if (googleOnly) "Set password" else "Change password")
            .setView(form)
            .setPositiveButton(if (googleOnly) "Set password" else "Change password", null)
            .setNegativeButton("Cancel") { _, _ -> changePasswordFlowActive = false }
            .create())
        // v2.10.23 (1) — ফ্লো চলছে (Back / বাইরে ট্যাপে বাতিল
        // হলেও ফ্ল্যাগ ছাড়বে)।
        changePasswordFlowActive = true
        dialog.setOnCancelListener { changePasswordFlowActive = false }
        dialog.show()
        val okButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        okButton.setOnClickListener {
            val npw = newInput.text.toString()
            val cpw = confirmInput.text.toString()
            if (npw.length < 6) {
                accountErrorPopup("Password must be at least 6 characters")
                return@setOnClickListener
            }
            if (npw != cpw) {
                accountErrorPopup("Passwords don't match")
                return@setOnClickListener
            }
            // সফল হলে বর্তমান সেশনের টোকেনে updateUser।
            val doUpdate = {
                okButton.isEnabled = false
                val token = AuthRepository.currentSession(this)?.accessToken ?: ""
                AuthRepository.updatePassword(token, npw) { ok, m ->
                    if (!ok) {
                        okButton.isEnabled = true
                        accountErrorPopup(m)
                    } else {
                        dialog.dismiss()
                        showPasswordChangedPopup()
                    }
                }
            }
            if (googleOnly) {
                doUpdate()
            } else {
                val old = oldInput.text.toString()
                if (old.isEmpty()) {
                    accountErrorPopup("Enter your old password")
                    return@setOnClickListener
                }
                // পুরোনো পাসওয়ার্ড যাচাই: বর্তমান ইমেইল +
                // পুরোনো পাসওয়ার্ড দিয়ে আবার সাইন-ইন চেষ্টা।
                okButton.isEnabled = false
                AuthRepository.signIn(this, email, old) { result ->
                    when (result) {
                        is AuthRepository.AuthResult.Ok -> doUpdate()
                        is AuthRepository.AuthResult.Fail -> {
                            okButton.isEnabled = true
                            if (result.reason.contains("No internet")) {
                                accountErrorPopup(result.reason)
                            } else {
                                accountErrorPopup("Old password is wrong")
                            }
                        }
                        else -> {
                            okButton.isEnabled = true
                            accountErrorPopup("Old password is wrong")
                        }
                    }
                }
            }
        }
    }

    /** v2.10.23 (1) — পাসওয়ার্ড বদলের সফল মেসেজ মডাল পপআপে:
     *  ইনলাইন লাইন (accountMsg) Account পেজের উপরে থাকে —
     *  পেজ নিচে স্ক্রল করা থাকলে দেখা যায় না, আর যাচাই-
     *  সাইন-ইনে পেজ সরে গেলে তো আরও নয় (মুরাদ, ১০ ডিসেম্বর
     *  ২০২৬)। পপআপ বন্ধ (OK / Back) হলেই Account পেজে
     *  যাওয়া হয় — তার আগে নয়। */
    private fun showPasswordChangedPopup() {
        val goToAccount = {
            changePasswordFlowActive = false
            showPage(3)
            openSettingsSub(R.id.block_account, "Account")
            refreshAccountUi()
        }
        showFadeDialog(AlertDialog.Builder(this)
            .setTitle("Password changed")
            .setMessage("Your password has been changed.")
            .setPositiveButton("OK") { _, _ -> goToAccount() }
            .setOnCancelListener { goToAccount() }
            )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthIntent(intent)
        handleOpenTabIntent(intent)
        handleUpdateIntent(intent)
    }

    /** v2.10.29 — আপডেট নোটিফিকেশনে চাপ দিয়ে অ্যাপ
     *  খুললে সরাসরি আপডেট ডায়ালগ (extra একবারই)। */
    private fun handleUpdateIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(UpdateManager.EXTRA_OPEN_UPDATE, false)
            == true
        ) {
            intent.removeExtra(UpdateManager.EXTRA_OPEN_UPDATE)
            UpdateManager.checkFromNotification(this)
        }
    }

    /** v2.10.16 (4) — কীবোর্ডের স্ট্রিপ থেকে Settings চাপলে
     *  ("open_tab" = "settings") সরাসরি Settings ট্যাবে (পেজ ৩)
     *  যাবে, হোমে নয়। onCreate আর onNewIntent — দুই জায়গা
     *  থেকেই ধরা হয়। */
    private fun handleOpenTabIntent(intent: Intent?) {
        if (intent?.getStringExtra("open_tab") == "settings") {
            showPage(3)
        }
    }

    /** Account সাব-পেজটা পুরো কোডে বানানো হয় (layout_account)
     *  — লগইন ফরম / প্যাকেজ / ট্রায়াল / বিকাশ পেমেন্ট। */
    private fun refreshAccountUi() {
        val container = findViewById<LinearLayout>(R.id.layout_account)
        container.removeAllViews()
        // v2.10.16 (10) — প্যানেল নতুন করে বানানো হলে পুরনো
        // বাটনের লোডিং-তথ্য আর দরকার নেই।
        accountLoadingButtons.clear()
        accountMsgView = null
        val msg = TextView(this).apply {
            visibility = View.GONE
            textSize = 14f
            setPadding(0, wbDp(12), 0, 0)
        }
        accountMsgView = msg

        // Status card.
        val statusCard = accountCard()
        if (!ServerConfig.isConfigured) {
            statusCard.addView(accountText(
                "Server not set up yet — Murad will add the Supabase details. " +
                "Until then, AI features are free for everyone.", 14f, "#FFB74D"))
        }
        val email = AuthRepository.currentEmail(this)
        if (email != null) {
            statusCard.addView(accountText(email, 16f))
            statusCard.addView(accountText(LicenseManager.statusText(this), 14f, "#97A8B4").apply {
                setPadding(0, wbDp(4), 0, 0)
            })
        } else {
            statusCard.addView(accountText("Not logged in", 16f))
            statusCard.addView(accountText(LicenseManager.statusText(this), 14f, "#97A8B4").apply {
                setPadding(0, wbDp(4), 0, 0)
            })
        }
        // v2.10.20 — লগইন থাকলে সিম্পল স্ট্যাটাস কার্ডের বদলে
        // নিচের বিস্তারিত Account কার্ড দেখাবে; লগইন না থাকলে
        // বা সার্ভার সেটআপ না থাকলে আগের কার্ডই।
        if (email == null || !ServerConfig.isConfigured) container.addView(statusCard)

        if (email == null) {
            // ----- v2.10.3 — Login আর Signup আলাদা প্যানেল -----
            if (accountShowSignup) {
                // ----- Sign up panel -----
                container.addView(accountSectionTitle("SIGN UP"))
                val form = accountCard()
                val nameInput = EditText(this).apply {
                    hint = "Full name"
                    inputType = InputType.TYPE_CLASS_TEXT
                    setTextColor(Color.WHITE)
                    setHintTextColor(Color.parseColor("#97A8B4"))
                }
                val emailInput = EditText(this).apply {
                    hint = "Email"
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    setTextColor(Color.WHITE)
                    setHintTextColor(Color.parseColor("#97A8B4"))
                }
                val phoneInput = EditText(this).apply {
                    hint = "Phone number"
                    inputType = InputType.TYPE_CLASS_PHONE
                    setTextColor(Color.WHITE)
                    setHintTextColor(Color.parseColor("#97A8B4"))
                }
                val (passRow, passInput) = passwordField("Password (at least 6 characters)")
                val (confirmRow, confirmInput) = passwordField("Retype password")
                form.addView(nameInput)
                form.addView(emailInput)
                form.addView(phoneInput)
                form.addView(passRow)
                form.addView(confirmRow)
                form.addView(accountButton("Sign up and get 7-day free trial") { btn ->
                    val name = nameInput.text.toString().trim()
                    val e = emailInput.text.toString().trim()
                    val ph = phoneInput.text.toString().trim()
                    val pw = passInput.text.toString()
                    val cp = confirmInput.text.toString()
                    if (name.isEmpty()) {
                        accountErrorPopup("Enter your name"); return@accountButton
                    }
                    if (!isValidAccountEmail(e)) {
                        accountErrorPopup("Enter a valid email"); return@accountButton
                    }
                    if (ph.isEmpty()) {
                        accountErrorPopup("Enter your phone number"); return@accountButton
                    }
                    if (pw.length < 6) {
                        accountErrorPopup("Password must be at least 6 characters")
                        return@accountButton
                    }
                    if (pw != cp) {
                        accountErrorPopup("Passwords don't match"); return@accountButton
                    }
                    accountMsg("Creating account…", true)
                    setAccountButtonLoading(btn, true)
                    AuthRepository.signUp(this, e, pw, name, ph) { result ->
                        setAccountButtonLoading(btn, false)
                        when (result) {
                            is AuthRepository.AuthResult.Ok -> {
                                refreshAccountUi()
                                refreshSettingsRows()
                                // v2.10.26 — সাইন আপেই ৭ দিনের
                                // ট্রায়াল অটোমেটিক চালু (বাটনের
                                // লেখার প্রতিশ্রুতি)। এই অ্যাকাউন্ট/
                                // ডিভাইসে আগেই নেওয়া থাকলে সাইন আপ
                                // তবু সফল, শুধু পপআপে জানানো হয়।
                                LicenseManager.startTrialChecked(this) { ok ->
                                    refreshAccountUi()
                                    refreshSettingsRows()
                                    if (ok) {
                                        accountMsg(
                                            "Account created — 7-day free trial started",
                                            true
                                        )
                                    } else {
                                        accountMsg(
                                            "Account created — logged in as $e",
                                            true
                                        )
                                        accountErrorPopup(
                                            "Free trial already used on this account or device"
                                        )
                                    }
                                }
                            }
                            is AuthRepository.AuthResult.Fail -> accountErrorPopup(result.reason)
                            AuthRepository.AuthResult.AlreadyExists ->
                                accountErrorPopup("Account already exists — log in with your password")
                            AuthRepository.AuthResult.NeedsEmailConfirmation -> {
                                accountMsg(
                                    "Account created — check your email to confirm, then log in",
                                    true
                                )
                            }
                        }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = wbDp(12) }
                })
                form.addView(googleButton("Continue with Google") { btn ->
                    val url = AuthRepository.googleAuthUrl()
                    if (url == null) {
                        accountErrorPopup("Server not set up yet"); return@googleButton
                    }
                    setAccountButtonLoading(btn, true)
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = wbDp(12) }
                })
                form.addView(TextView(this).apply {
                    text = "Already have an account? Log in"
                    textSize = 14f
                    setTextColor(Color.parseColor("#8FB8D8"))
                    setPadding(0, wbDp(12), 0, 0)
                    setOnClickListener {
                        accountShowSignup = false
                        refreshAccountUi()
                    }
                })
                container.addView(form)
                // v2.10.3 (item 9) — মেসেজ ফর্মের ঠিক নিচে,
                // কীবোর্ড খোলা থাকলেও দেখা যায়।
                container.addView(msg)
            } else {
                // ----- Log in panel -----
                container.addView(accountSectionTitle("LOG IN"))
                val form = accountCard()
                val emailInput = EditText(this).apply {
                    hint = "Email or phone number"
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    setTextColor(Color.WHITE)
                    setHintTextColor(Color.parseColor("#97A8B4"))
                }
                val (passRow, passInput) = passwordField("Password")
                form.addView(emailInput)
                form.addView(passRow)
                form.addView(accountButton("Log in") { btn ->
                    val e = emailInput.text.toString().trim()
                    val pw = passInput.text.toString()
                    if (!isValidAccountEmail(e)) {
                        // ফোন নম্বর দিয়ে লগইন এখনো আসেনি —
                        // ইমেইল দিয়ে লগ ইন করতে হবে।
                        accountErrorPopup("Enter your email to log in — phone login isn't ready yet")
                        return@accountButton
                    }
                    if (pw.length < 6) {
                        accountErrorPopup("Password must be at least 6 characters")
                        return@accountButton
                    }
                    accountMsg("Logging in…", true)
                    setAccountButtonLoading(btn, true)
                    AuthRepository.signIn(
                        this, e, pw,
                        onSynced = { synced ->
                            // v2.10.26 — সিঙ্ক শেষে প্যাকেজ ফ্রেশ
                            // হলে তবেই অটো-ট্রায়াল (ইমেইল
                            // কনফার্মেশনের পর প্রথম লগইন কভার)।
                            if (synced) maybeAutoStartTrialAfterLogin()
                        }
                    ) { result ->
                        setAccountButtonLoading(btn, false)
                        when (result) {
                            is AuthRepository.AuthResult.Ok -> {
                                refreshAccountUi()
                                refreshSettingsRows()
                                accountMsg("Logged in as $e", true)
                            }
                            is AuthRepository.AuthResult.Fail -> accountErrorPopup(result.reason)
                            AuthRepository.AuthResult.AlreadyExists ->
                                accountErrorPopup("Account already exists — log in with your password")
                            AuthRepository.AuthResult.NeedsEmailConfirmation ->
                                accountErrorPopup("Check your email to confirm, then log in")
                        }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = wbDp(12) }
                })
                form.addView(googleButton("Continue with Google") { btn ->
                    val url = AuthRepository.googleAuthUrl()
                    if (url == null) {
                        accountErrorPopup("Server not set up yet"); return@googleButton
                    }
                    setAccountButtonLoading(btn, true)
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = wbDp(12) }
                })
                form.addView(TextView(this).apply {
                    text = "Forgot password?"
                    textSize = 14f
                    setTextColor(Color.parseColor("#97A8B4"))
                    setPadding(0, wbDp(12), 0, 0)
                    setOnClickListener {
                        val e = emailInput.text.toString().trim()
                        if (!isValidAccountEmail(e)) {
                            accountErrorPopup("Enter your email above first"); return@setOnClickListener
                        }
                        accountMsg("Sending reset link…", true)
                        AuthRepository.resetPassword(e) { ok, m ->
                            if (ok) accountMsg(m, true) else accountErrorPopup(m)
                        }
                    }
                })
                form.addView(TextView(this).apply {
                    text = "Don't have an account? Sign up"
                    textSize = 14f
                    setTextColor(Color.parseColor("#8FB8D8"))
                    setPadding(0, wbDp(12), 0, 0)
                    setOnClickListener {
                        accountShowSignup = true
                        refreshAccountUi()
                    }
                })
                container.addView(form)
                // v2.10.3 (item 9) — মেসেজ ফর্মের ঠিক নিচে।
                container.addView(msg)
            }
        } else {
            // ----- v2.10.20 — বিস্তারিত Account কার্ড (মকআপ) -----
            // v2.10.28 — Upgrade ছোট পিল হিসেবে কার্ডের Status
            // রো-তে, Change password কার্ডের Password রো-তে;
            // আলাদা বড় বাটন দুটোই তোলা (মুরাদের নির্দেশ)।
            container.addView(accountSectionTitle("YOUR ACCOUNT"))
            container.addView(accountDetailsCard())
            // ----- Logged in: log out (সরু আধুনিক বাটন) -----
            container.addView(logoutButton {
                AuthRepository.signOut(this)
                refreshAccountUi()
                refreshSettingsRows()
                accountMsg("Logged out", true)
            })
            // v2.10.3 (item 9) — মেসেজ উপরে, লগ-আউট বাটনের
            // ঠিক নিচে — কীবোর্ড খোলা থাকলেও দেখা যায়।
            container.addView(msg)
        }
    }

    /** v2.10.12 (2) — Purchase sub-page (free trial +
     *  packages + bKash/Nagad payment), built in code into
     *  layout_purchase — same pattern as refreshAccountUi.
     *  Moved out of the Account page: the Account page shows no
     *  offers any more; Home's Upgrade button opens this page
     *  instead. The trial section moved here too, so the Account
     *  page keeps only the customer's own info (email, package,
     *  expiry, log out) and the trial can still be started. */
    /**
     * v2.10.29 — "Chat on WhatsApp" বাটনে লেখার পাশে
     * WhatsApp আইকন (মুরাদ)। Help আর Upgrade — দুই
     * বাটনেই একই।
     * v2.10.30 — compound drawable Button-এর সেন্টার
     * গ্র্যাভিটিতে আইকনকে বাম ধারে ঠেলে দিত (ফোনে ধরা
     * পড়েছে)। এখন আইকন+ফাঁক+লেখার মোট চওড়া মেপে
     * বাম প্যাডিং হিসাব করে বসানো হয়, যাতে আইকন লেখার
     * ঠিক পাশে লাগানো থাকে আর দুটো একসাথে মাঝখানে থাকে।
     * বাটনের চওড়া বদলালে (ঘূর্ণন/রিলেআউট) আবার হিসাব হয়।
     */
    private fun addWhatsAppIcon(button: Button) {
        val icon = ContextCompat.getDrawable(this, R.drawable.ic_whatsapp) ?: return
        val size = wbDp(22)
        val gap = wbDp(8)
        icon.setBounds(0, 0, size, size)
        button.setCompoundDrawables(icon, null, null, null)
        button.compoundDrawablePadding = gap
        button.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        fun centerContent() {
            val w = button.width
            if (w <= 0) return
            val textW = button.paint.measureText(button.text.toString())
            val contentW = size + gap + textW
            val left = ((w - contentW) / 2f).toInt().coerceAtLeast(wbDp(16))
            button.setPadding(left, button.paddingTop, wbDp(16), button.paddingBottom)
        }
        button.addOnLayoutChangeListener { _, l, _, r, _, ol, _, orr, _ ->
            if (r - l != orr - ol) centerContent()
        }
        button.post { centerContent() }
    }

    private fun refreshPurchaseUi() {
        val container = findViewById<LinearLayout>(R.id.layout_purchase)
        container.removeAllViews()
        purchaseMsgView = null
        val msg = TextView(this).apply {
            visibility = View.GONE
            textSize = 14f
            setPadding(0, wbDp(12), 0, 0)
        }
        purchaseMsgView = msg
        container.addView(msg)

        // ----- Free trial -----
        // v2.10.3 (item 10) — ট্রায়াল শেষ হয়ে গেলে এই
        // সেকশনটাই (টাইটেল+কার্ড) দেখাবে না — শুধু তখনই
        // দেখাবে যখন ট্রায়াল শুরু করা যাবে বা চলছে।
        if (LicenseManager.isTrialAvailable(this) || LicenseManager.trialDaysLeft(this) > 0) {
        container.addView(accountSectionTitle("FREE TRIAL"))
        val trialCard = accountCard()
        if (LicenseManager.isTrialAvailable(this)) {
            trialCard.addView(accountText(
                "Try all AI features free for 7 days — no payment needed.",
                14f, "#97A8B4"))
            trialCard.addView(accountButton("Start 7-day free trial") { btn ->
                // v2.10.20 — ট্রায়াল শুরুর আগে সার্ভার-চেক
                // (অ্যাকাউন্ট + ডিভাইস); নেট না থাকলে ফোনের চেকই।
                setAccountButtonLoading(btn, true)
                LicenseManager.startTrialChecked(this) { ok ->
                    setAccountButtonLoading(btn, false)
                    if (ok) {
                        refreshPurchaseUi()
                        refreshAccountUi()
                        refreshSettingsRows()
                        purchaseMsg("Free trial started — 7 days of AI features", true)
                    } else {
                        accountErrorPopup("Free trial already used on this account or device")
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = wbDp(12) }
            })
        } else {
            // v2.10.29 — "(s)" বাদ, সংখ্যা অনুযায়ী day/days।
            val trialDays = LicenseManager.trialDaysLeft(this)
            trialCard.addView(accountText(
                "Your free trial is running — $trialDays " +
                if (trialDays == 1L) "day left." else "days left.",
                14f, "#97A8B4"))
        }
        container.addView(trialCard)
        }

        // ----- Packages -----
        container.addView(accountSectionTitle("PACKAGES"))
        val packagesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(
                this@MainActivity, R.drawable.bg_dark_panel
            )
        }
        setupOptionRows(
            packagesContainer,
            LicenseManager.PACKAGES.map {
                Triple(it.id, "${it.name} — ৳${it.priceBdt}", it.blurb)
            },
            accountSelectedPackage,
            // v2.10.29 — Yearly ব্যাজ: ৯৯×১২=১,১৮৮ বনাম
            // ৪৯৯, সাশ্রয় ৫৮%।
            badges = mapOf(
                "yearly" to "Save 58%",
                // v2.10.31 — Lifetime-এ "Best value" ব্যাজ
                // (মুরাদ), সোনালি রঙে।
                "lifetime" to "Best value"
            ),
            badgeDrawables = mapOf(
                "lifetime" to R.drawable.bg_best_value_badge
            )
        ) { v -> accountSelectedPackage = v }
        container.addView(packagesContainer)

        // ----- Buy via WhatsApp (v2.10.23) -----
        // (Murad, 11 Dec 2026, before launch): the bKash/Nagad
        // number + TrxID form is gone — the customer picks a
        // package above, then taps the WhatsApp button and buys
        // it there. Same teal-green pill style as Help's
        // "Chat on WhatsApp" button; the number itself is
        // never shown on screen.
        // v2.10.25 (1) — shorter line (Murad chose it, 11 Dec):
        // one line only, with space above so it is not stuck
        // to the package rows; the button stays attached below.
        container.addView(accountText(
            "Get a premium package on WhatsApp.",
            14f, "#97A8B4").apply {
            isSingleLine = true
            // v2.10.29 — লেখাটা মাঝখানে (মুরাদ)।
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = wbDp(16) }
        })
        val waButton = Button(this).apply {
            text = "Chat on WhatsApp"
            setBackgroundResource(R.drawable.bg_teal_pill)
            setTextColor(Color.WHITE)
            textSize = 16f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            setPadding(wbDp(16), wbDp(14), wbDp(16), wbDp(14))
            elevation = wbDp(2).toFloat()
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = wbDp(12) }
            setOnClickListener {
                val def = LicenseManager.packageById(accountSelectedPackage)
                val text = if (def != null) URLEncoder.encode(
                    "NexaKeyboard ${def.name} package (\u09f3${def.priceBdt}) — " +
                    "I want to buy this package.",
                    "UTF-8"
                ) else ""
                val link = whatsappLink(WHATSAPP_NUMBER) +
                    if (text.isNotEmpty()) "?text=$text" else ""
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
            }
        }
        addWhatsAppIcon(waButton)
        container.addView(waButton)

        // ----- Premium AI features (v2.10.29) -----
        // ফাঁকা জায়গায় প্রিমিয়ামে কী পাওয়া যাবে তার
        // তালিকা (সাজেশন ৪, মুরাদের অনুমোদন)। শুধু
        // যেগুলো সত্যিই প্রিমিয়াম-গেটেড ও অ্যাপে আছে:
        // ভয়েস টাইপিং, Grammar, Tone, Rewrite,
        // Translate, Ask AI (সবগুলোই requirePremiumAi
        // দিয়ে গেটেড — কোড যাচাই করা)।
        container.addView(accountSectionTitle("PREMIUM AI FEATURES"))
        val featuresCard = accountCard()
        val premiumFeatures = listOf(
            "AI voice typing" to
                "Speak in Bangla or English — Original, Refine and Professional modes",
            "Grammar fix" to "Fix grammar and spelling in one tap",
            "Tone change" to "Rewrite your text in a different tone",
            "Rewrite" to "Make your writing clearer and better",
            "Translate" to "Translate text without leaving the keyboard",
            "Ask AI" to "Ask anything and get the answer in your text"
        )
        premiumFeatures.forEachIndexed { index, (title, subtitle) ->
            if (index > 0) {
                featuresCard.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, wbDp(1)
                    ).apply { topMargin = wbDp(10); bottomMargin = wbDp(10) }
                    setBackgroundColor(Color.parseColor("#253C4A"))
                })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_done_check)
                setColorFilter(Color.parseColor("#66BB6A"))
                layoutParams = LinearLayout.LayoutParams(wbDp(22), wbDp(22))
            })
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginStart = wbDp(12) }
            }
            texts.addView(accountText(title, 15f, "#FFFFFF").apply {
                setTypeface(null, Typeface.BOLD)
            })
            texts.addView(accountText(subtitle, 13f, "#97A8B4").apply {
                setPadding(0, wbDp(2), 0, 0)
            })
            row.addView(texts)
            featuresCard.addView(row)
        }
        container.addView(featuresCard)

        // v2.10.8 — PENDING PAYMENTS section removed entirely
        // (Murad, 10 Dec 2026): it never disappears on its own
        // and is not needed — a customer with a payment problem
        // contacts Murad on WhatsApp, and sees the package
        // themselves once activated. The TrxID submit form was
        // removed in v2.10.23 (buying is via WhatsApp now);
        // LicenseManager.submitPayment stays as the backend
        // helper for the Supabase `payments` table.
    }

    /**
     * v2.9.8-diag — voice-diag.log শেয়ার (Live তদন্তের
     * জন্য): লগ filesDir-এ প্রাইভেট — FileProvider দিয়ে
     * content:// URI বানিয়ে ACTION_SEND চুজার খোলা হয়।
     * লগে key-র মান নেই (voiceDiag শুধু ডায়াগ লাইন লেখে,
     * key শুধু masked/ইনডেক্স হিসেবে আসে) — তবু শেয়ারের
     * আগে ফাইলটা থাকলেই শেয়ার হয়, না থাকলে ডায়ালগে
     * জানানো হয়।
     */
    private fun shareVoiceDiagLog() {
        val logFile = java.io.File(filesDir, "voice-diag.log")
        if (!logFile.exists() || logFile.length() == 0L) {
            showFadeDialog(AlertDialog.Builder(this)
                .setTitle("Voice log")
                .setMessage("No voice log yet \u2014 use voice typing once, then share the log.")
                .setPositiveButton("OK", null)
                )
            return
        }
        val uri = FileProvider.getUriForFile(
            this, "$packageName.fileprovider", logFile
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share voice log"))
    }

    /**
     * v2.5.13 — add/edit key dialog: name (default "API Key N")
     * and key field. The new key becomes active. A key not
     * starting with "AIza" or "AQ." still saves, with a warning.
     */
    private fun showKeyDialog(existing: Int?) {
        val keys = SettingsStore.apiKeys(this)
        val entry = existing?.let { keys.getOrNull(it) }
        val nameInput = EditText(this).apply {
            hint = "Name — e.g. Primary API Key"
            setText(entry?.name ?: "API Key ${keys.size + 1}")
        }
        val keyInput = EditText(this).apply {
            hint = "Enter Gemini API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(entry?.key ?: "")
        }
        // v2.8.9 — ডায়ালগের মেসেজ ডায়ালগের ভেতরেই (Murad, 8 Dec):
        // সিস্টেম Toast কীবোর্ড খোলা থাকলে কীবোর্ডের নিচে চাপা পড়ে।
        val keyMsgView = TextView(this).apply {
            visibility = View.GONE
            setPadding(0, 16, 0, 0)
            textSize = 14f
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 16)
            addView(nameInput)
            addView(keyInput)
            addView(keyMsgView)
        }
        // v2.8.9 — Positive বাটনের ডিফল্ট dismiss আটকানো: খালি
        // কী-তে ডায়ালগ খোলা থাকবে, মেসেজ ভেতরেই দেখাবে।
        val keyDialog = fadeDialog(AlertDialog.Builder(this)
            .setTitle(if (entry == null) "Add new key" else "Edit key")
            .setView(layout)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create())
        keyDialog.show()
        keyDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim().ifBlank {
                    "API Key ${keys.size + 1}"
                }
                val key = keyInput.text.toString().trim()
                if (key.isEmpty()) {
                    keyMsgView.text = "API key is empty — enter a key first"
                    keyMsgView.setTextColor(Color.parseColor("#FF8A80"))
                    keyMsgView.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val updated = keys.toMutableList()
                if (entry == null) {
                    // New key — the rest go inactive, this one is active.
                    for (i in updated.indices) updated[i] = updated[i].copy(active = false)
                    updated.add(SettingsStore.ApiKeyEntry(name, key, true))
                } else {
                    updated[existing] = updated[existing].copy(name = name, key = key)
                }
                SettingsStore.saveApiKeys(this, updated)
                refreshApiKeyList()
                // v2.8.9 — "Saved"/সতর্কতা ডায়ালগের ভেতরেই দেখিয়ে
                // তারপর বন্ধ করো (v2.5.14-এর Toast-only ফিডব্যাক তোলা)।
                if (!SettingsStore.isGeminiKeyFormat(key)) {
                    keyMsgView.text = "Warning: this doesn't look like a Gemini API key — it must start with 'AIza' or 'AQ.'"
                    keyMsgView.setTextColor(Color.parseColor("#FFB74D"))
                    keyMsgView.visibility = View.VISIBLE
                    Handler(Looper.getMainLooper()).postDelayed({ if (keyDialog.isShowing) keyDialog.dismiss() }, 1800)
                } else {
                    keyMsgView.text = "Saved"
                    keyMsgView.setTextColor(Color.parseColor("#81C784"))
                    keyMsgView.visibility = View.VISIBLE
                    Handler(Looper.getMainLooper()).postDelayed({ if (keyDialog.isShowing) keyDialog.dismiss() }, 900)
                }
        }
    }
}
