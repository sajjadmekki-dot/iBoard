package com.iboard.keyboard

import android.content.ClipboardManager
import android.content.SharedPreferences
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast

class IosKeyboardService : InputMethodService(), KeyboardView.Listener, EmojiView.Listener, AiView.Host {

    private lateinit var prefs: SharedPreferences
    private var kb: KeyboardView? = null
    private var emojiView: EmojiView? = null
    private var aiView: AiView? = null

    // ---- smart typing ----
    private lateinit var engine: SmartEngine
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var gen = 0
    private var current: Suggestions? = null
    private var smartField = true
    private var textField = true // any text field (bar is shown, paste works even in passwords)
    private var lastCorrection: Pair<String, String>? = null // original → corrected (+space)
    private var autoSpace = false
    // ---- keep keyboard open when coming back to an app ----
    private var restoreKey: String? = null
    private var restoreTime = 0L

    private fun fieldKey(info: EditorInfo?) =
        if (info == null) null else "${info.packageName}|${info.fieldId}|${info.inputType}"

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        val rk = restoreKey ?: return
        val key = fieldKey(attribute) ?: return
        if (attribute?.inputType == InputType.TYPE_NULL) return
        if (rk == key && System.currentTimeMillis() - restoreTime < 60 * 60 * 1000L &&
            prefs.getBoolean(Prefs.KEEP_OPEN, true)
        ) {
            restoreKey = null
            // let the app finish attaching its field, then reopen (like iPhone)
            main.postDelayed({ if (!isInputViewShown) requestShowSelf(0) }, 120L)
        } else if (rk != key && attribute?.packageName?.let { rk.startsWith("$it|") } == false) {
            // another app took the input – keep the memory for when the user comes back
        } else {
            restoreKey = null
        }
    }

    private val punct = setOf(".", ",", "?", "!", ";", ":", "،", "؟", "؛")

    // Settings change → keyboard updates live (same process as the settings screen)
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.RESET_LEARN) exec.execute { engine.clearLearned() }
        else if (key != Prefs.RECENT && key != Prefs.LANG) applyConfig()
    }

    // ---- clipboard: show "📋 paste" chip in the bar after copying (instead of the app's paste menu) ----
    private var clipboard: ClipboardManager? = null
    private var clipText: String? = null
    private var clipLabel = ""
    private var clipTime = 0L
    private var usedClipStamp = -1L
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { readClip() }

    private fun readClip() {
        try {
            val clip = clipboard?.primaryClip ?: return
            if (clip.itemCount == 0) return
            val text = clip.getItemAt(0).coerceToText(this)?.toString()?.takeIf { it.isNotBlank() } ?: return
            // when was it copied (works even if the keyboard wasn't running at that moment)
            val stamp = clip.description?.timestamp ?: System.currentTimeMillis()
            if (stamp == usedClipStamp) return
            clipText = text
            clipLabel = "لصق"
            clipTime = stamp
            refreshSuggestions()
        } catch (_: Exception) {
        }
    }

    private fun clipReady() = clipText != null && System.currentTimeMillis() - clipTime < 3 * 60 * 1000L

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs.get(this)
        clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.addPrimaryClipChangedListener(clipListener)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        engine = SmartEngine(this)
        exec.execute { engine.load() }
    }

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        clipboard?.removePrimaryClipChangedListener(clipListener)
        exec.execute { engine.save() }
        exec.shutdown()
        super.onDestroy()
    }

    private fun applyConfig() {
        val cfg = KbConfig.load(prefs)
        val dark = isDark()
        kb?.applyConfig(cfg)
        kb?.setDark(dark)
        emojiView?.setStyle(dark, cfg.modern)
        aiView?.setStyle(dark, cfg.modern)
    }

    private fun isDark() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val dark = isDark()
        val root = FrameLayout(this)
        val k = KeyboardView(this, this)
        k.applyConfig(KbConfig.load(prefs))
        k.setDark(dark)
        k.setLanguage(if (prefs.getString(Prefs.LANG, "en") == "ar") Lang.AR else Lang.EN)
        val e = EmojiView(this, this, prefs)

        root.addView(k, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        lp.topMargin = k.headroomPx.toInt()
        root.addView(e, lp)
        e.visibility = View.GONE
        val ai = AiView(this, this)
        val lp2 = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        lp2.topMargin = k.headroomPx.toInt()
        root.addView(ai, lp2)
        ai.visibility = View.GONE
        aiView = ai

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            k.setBottomInset(bottom)
            e.setPadding(0, 0, 0, bottom)
            ai.setPadding(0, 0, 0, bottom)
            insets
        }
        kb = k
        emojiView = e
        applyConfig()
        return root
    }

    /** Make the transparent "headroom" (used for key balloons) not count as keyboard area. */
    override fun onComputeInsets(outInsets: InputMethodService.Insets) {
        super.onComputeInsets(outInsets)
        val k = kb ?: return
        if (isFullscreenMode || !isInputViewShown) return
        val extra = k.headroomPx.toInt()
        outInsets.contentTopInsets += extra
        outInsets.visibleTopInsets += extra
        outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_VISIBLE
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val k = kb ?: return
        applyConfig()
        hideEmoji()

        val type = info.inputType
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        val field = when (cls) {
            InputType.TYPE_CLASS_PHONE -> Field.PHONE
            InputType.TYPE_CLASS_NUMBER -> Field.NUMBER
            InputType.TYPE_CLASS_DATETIME -> Field.DATETIME
            InputType.TYPE_CLASS_TEXT -> when (variation) {
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> Field.EMAIL
                InputType.TYPE_TEXT_VARIATION_URI -> Field.URL
                else -> Field.TEXT
            }
            else -> Field.TEXT
        }
        val decimal = cls == InputType.TYPE_CLASS_NUMBER && (type and InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0
        val signed = cls == InputType.TYPE_CLASS_NUMBER && (type and InputType.TYPE_NUMBER_FLAG_SIGNED) != 0
        k.setField(field, decimal, signed)
        val pw = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        smartField = field == Field.TEXT && !pw && cls == InputType.TYPE_CLASS_TEXT
        textField = cls == InputType.TYPE_CLASS_TEXT
        k.setSmartField(textField)
        lastCorrection = null
        autoSpace = false
        current = null
        k.setSuggestions(null, false)
        if (clipText == null) readClip()

        val noEnter = (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        k.setReturnAction(if (noEnter) EditorInfo.IME_ACTION_NONE else action)
        updateShift()
        refreshSuggestions()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        // finishingInput = the app/field lost focus while the keyboard was open (e.g. user left the app).
        // false = keyboard closed on purpose (back button / app hid it) → don't reopen later.
        if (finishingInput) {
            restoreKey = fieldKey(currentInputEditorInfo)
            restoreTime = System.currentTimeMillis()
        } else {
            restoreKey = null
        }
        super.onFinishInputView(finishingInput)
        kb?.reset()
        hideEmoji()
        exec.execute { engine.save() }
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        updateShift()
        refreshSuggestions()
    }

    private fun updateShift() {
        val k = kb ?: return
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo ?: return
        if (!prefs.getBoolean(Prefs.AUTOCAP, true) || info.inputType == InputType.TYPE_NULL) {
            k.setAutoShift(false); return
        }
        k.setAutoShift(ic.getCursorCapsMode(info.inputType) != 0)
    }

    // ================= KeyboardView.Listener =================

    // ================= smart helpers =================

    private fun autocorrectOn() = smartField && prefs.getBoolean(Prefs.AUTOCORRECT, true)

    private fun isWordChar(c: Char) = c.isLetter() || c == '\'' || Typo.isHarakah(c)

    /** (word being typed, previous word) — or null if there is a selection. */
    private fun wordContext(): Pair<String, String?>? {
        val ic = currentInputConnection ?: return null
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) return null
        val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: return null
        var i = before.length
        while (i > 0 && isWordChar(before[i - 1])) i--
        val word = before.substring(i)
        var j = i
        while (j > 0 && before[j - 1] == ' ') j--
        var k = j
        while (k > 0 && isWordChar(before[k - 1])) k--
        val prev = if (j < i && k < j) before.substring(k, j) else null
        return word to prev
    }

    private fun refreshSuggestions() {
        val k = kb ?: return
        val ctx = if (textField) wordContext() else null
        if (ctx == null) {
            current = null; k.setClipChip(false); k.setSuggestions(null, false); k.setLetterPrior(null); return
        }
        val (word, prev) = ctx
        val g = ++gen
        schedulePrior(word)
        // "لصق" chip after copying – shown until used or until the user starts typing
        val clip = clipText
        if (clip != null && clipReady()) {
            if (word.isEmpty()) {
                current = Suggestions("", listOf(null, Slot(clipLabel, clip, Slot.PASTE), null), null)
                k.setSuggestions(listOf("", clipLabel, ""), false, wide = true)
                k.setClipChip(true)
                return
            }
            clipText = null
            usedClipStamp = clipTime
        }
        k.setClipChip(false)
        if (!smartField || !prefs.getBoolean(Prefs.SUGGEST, true)) {
            current = null; k.setSuggestions(null, false); return
        }
        val lang = k.lang
        val cap = k.isShifted()
        val ac = autocorrectOn()
        exec.execute {
            if (g != gen) return@execute
            val r = engine.suggest(word, prev, lang, cap)
            main.post {
                if (g == gen) {
                    current = r
                    kb?.setSuggestions(r.slots.map { it?.text ?: "" }, ac && r.autocorrect != null)
                }
            }
        }
    }

    @Volatile private var priorGen = 0

    /** Next-letter probabilities for smart touch accuracy (works even with the suggestion bar off). */
    private fun schedulePrior(word: String) {
        val k = kb ?: return
        if (!smartField || !prefs.getBoolean(Prefs.TOUCH_ASSIST, true)) {
            k.setLetterPrior(null); return
        }
        val g = ++priorGen
        val lang = k.lang
        exec.execute {
            if (g != priorGen) return@execute
            val p = engine.letterPrior(word, lang)
            main.post { if (g == priorGen) kb?.setLetterPrior(p) }
        }
    }

    private fun learnAsync(prev: String?, word: String) {
        if (word.isNotEmpty()) exec.execute { engine.learn(prev, word) }
    }

    /** Called before a space / punctuation: fix the word just typed (iOS autocorrect). */
    private fun finishWord(): Boolean {
        if (!smartField) return false
        val ic = currentInputConnection ?: return false
        val (word, prev) = wordContext() ?: return false
        if (word.isEmpty()) return false
        if (autocorrectOn()) {
            val cached = current
            val fix = if (cached != null && cached.word == word) cached.autocorrect else engine.autocorrect(word)
            if (fix != null && fix != word) {
                ic.beginBatchEdit()
                ic.deleteSurroundingText(word.length, 0)
                ic.commitText(fix, 1)
                ic.endBatchEdit()
                learnAsync(prev, fix)
                lastCorrection = word to fix
                return true
            }
        }
        learnAsync(prev, word)
        return false
    }

    // ================= KeyboardView.Listener =================

    override fun onText(text: String) {
        val ic = currentInputConnection ?: return
        lastCorrection = null
        if (text in punct) {
            // iOS smart punctuation: "word |" + "." → "word. "
            if (autoSpace) {
                val b = ic.getTextBeforeCursor(1, 0)
                if (b != null && b.toString() == " ") ic.deleteSurroundingText(1, 0)
            } else finishWord()
            autoSpace = false
            ic.commitText(text, 1)
            return
        }
        autoSpace = false
        ic.commitText(text, 1)
    }

    override fun onSpace() {
        val ic = currentInputConnection ?: return
        autoSpace = false
        lastCorrection = null
        val corrected = finishWord()
        if (!corrected && prefs.getBoolean(Prefs.DOUBLE_SPACE, true)) {
            val before = ic.getTextBeforeCursor(2, 0)
            if (before != null && before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
                ic.beginBatchEdit()
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
                ic.endBatchEdit()
                return
            }
        }
        ic.commitText(" ", 1)
        if (corrected) lastCorrection = lastCorrection?.let { it.first to it.second + " " }
    }

    override fun onDelete(word: Boolean) {
        val ic = currentInputConnection ?: return
        autoSpace = false
        // Undo autocorrect with one backspace (like iOS)
        val lc = lastCorrection
        lastCorrection = null
        if (!word && lc != null) {
            val b = ic.getTextBeforeCursor(lc.second.length, 0)?.toString()
            if (b == lc.second) {
                ic.beginBatchEdit()
                ic.deleteSurroundingText(lc.second.length, 0)
                ic.commitText(lc.first, 1)
                ic.endBatchEdit()
                exec.execute { engine.keep(lc.first) }
                return
            }
        }
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) {
            ic.commitText("", 1); return
        }
        if (word) {
            val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: return
            var i = before.length
            while (i > 0 && before[i - 1].isWhitespace()) i--
            while (i > 0 && !before[i - 1].isWhitespace()) i--
            val n = before.length - i
            if (n > 0) {
                ic.deleteSurroundingText(n, 0); return
            }
        }
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    override fun onSuggestion(index: Int) {
        val ic = currentInputConnection ?: return
        val r = current ?: return
        val slot = r.slots.getOrNull(index) ?: return
        val (word, prev) = wordContext() ?: ("" to null)
        lastCorrection = null
        when (slot.kind) {
            Slot.KEEP -> {
                ic.commitText(" ", 1)
                exec.execute { engine.keep(slot.value) }
                learnAsync(prev, slot.value)
                autoSpace = true
            }
            Slot.REPLACE, Slot.PREDICT -> {
                ic.beginBatchEdit()
                if (word.isNotEmpty()) ic.deleteSurroundingText(word.length, 0)
                ic.commitText(slot.value + " ", 1)
                ic.endBatchEdit()
                learnAsync(if (word.isEmpty()) prev ?: lastWordBeforeCursor() else prev, slot.value)
                autoSpace = true
            }
            Slot.PASTE -> {
                kb?.setClipChip(false)
                ic.commitText(slot.value, 1)
                clipText = null // used – hide the chip
                usedClipStamp = clipTime
                autoSpace = false
            }
            Slot.EMOJI -> {
                ic.commitText(if (word.isNotEmpty()) " " + slot.value else slot.value, 1)
                autoSpace = false
            }
        }
    }

    private fun lastWordBeforeCursor(): String? {
        val b = currentInputConnection?.getTextBeforeCursor(40, 0)?.toString()?.trimEnd() ?: return null
        var i = b.length
        while (i > 0 && isWordChar(b[i - 1])) i--
        return b.substring(i).ifEmpty { null }
    }

    override fun onReturn() {
        val ic = currentInputConnection ?: return
        lastCorrection = null
        autoSpace = false
        finishWord()
        val info = currentInputEditorInfo ?: return
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        val noEnter = (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val multi = (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        when {
            !noEnter && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED ->
                ic.performEditorAction(action)
            multi -> ic.commitText("\n", 1)
            else -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    override fun onCursorMove(dx: Int, dy: Int) {
        val code = when {
            dx < 0 -> KeyEvent.KEYCODE_DPAD_LEFT
            dx > 0 -> KeyEvent.KEYCODE_DPAD_RIGHT
            dy < 0 -> KeyEvent.KEYCODE_DPAD_UP
            dy > 0 -> KeyEvent.KEYCODE_DPAD_DOWN
            else -> return
        }
        sendDownUpKeyEvents(code)
    }

    override fun onEmoji() {
        val e = emojiView ?: return
        e.open()
        e.visibility = View.VISIBLE
        kb?.visibility = View.INVISIBLE
    }

    private fun hideEmoji() {
        emojiView?.visibility = View.GONE
        aiView?.visibility = View.GONE
        kb?.visibility = View.VISIBLE
    }

    // ================= ✨ AI =================

    override fun onAi() {
        val a = aiView ?: return
        emojiView?.visibility = View.GONE
        a.open()
        a.visibility = View.VISIBLE
        kb?.visibility = View.INVISIBLE
    }

    override fun aiSource(action: AiAction): AiView.AiSource? {
        if (action.source == 1) {
            val t = try {
                clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
            } catch (_: Exception) {
                null
            }
            return if (t.isNullOrBlank()) null else AiView.AiSource(t, selection = false, insert = true)
        }
        val ic = currentInputConnection ?: return null
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) return AiView.AiSource(sel.toString(), selection = true, insert = false)
        val before = ic.getTextBeforeCursor(5000, 0)?.toString() ?: ""
        val after = ic.getTextAfterCursor(5000, 0)?.toString() ?: ""
        val all = before + after
        if (all.isBlank()) return null
        return AiView.AiSource(all, selection = false, insert = false)
    }

    override fun aiApply(src: AiView.AiSource, result: String) {
        val ic = currentInputConnection ?: return
        when {
            src.insert -> ic.commitText(result, 1)
            src.selection -> ic.commitText(result, 1)  // replaces the selected text
            else -> {
                val b = ic.getTextBeforeCursor(5000, 0)?.length ?: 0
                val a = ic.getTextAfterCursor(5000, 0)?.length ?: 0
                ic.beginBatchEdit()
                ic.deleteSurroundingText(b, a)
                ic.commitText(result, 1)
                ic.endBatchEdit()
            }
        }
        hideEmoji()
    }

    override fun aiClose() = hideEmoji()

    override fun aiOpenSettings() {
        val i = android.content.Intent(this, SetupActivity::class.java)
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(i)
    }

    override fun onMic() {
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        for (imi in imm.enabledInputMethodList) {
            for (st in imm.getEnabledInputMethodSubtypeList(imi, true)) {
                if (st.mode == "voice") {
                    switchInputMethod(imi.id, st)
                    return
                }
            }
        }
        Toast.makeText(this, "فعّل الكتابة الصوتية من Gboard أو Samsung Voice input", Toast.LENGTH_LONG).show()
    }

    override fun onGlobeLongPress() {
        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
    }

    override fun onLanguageChanged(lang: Lang) {
        prefs.edit().putString(Prefs.LANG, if (lang == Lang.AR) "ar" else "en").apply()
        updateShift()
    }

    // ================= EmojiView.Listener =================

    override fun onEmojiText(s: String) = onText(s)
    override fun onEmojiDelete() = onDelete(false)
    override fun onEmojiClose() = hideEmoji()
}
