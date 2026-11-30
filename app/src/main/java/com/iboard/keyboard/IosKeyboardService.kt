package com.iboard.keyboard

import android.content.SharedPreferences
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast

class IosKeyboardService : InputMethodService(), KeyboardView.Listener, EmojiView.Listener {

    private lateinit var prefs: SharedPreferences
    private var kb: KeyboardView? = null
    private var emojiView: EmojiView? = null

    // Settings change → keyboard updates live (same process as the settings screen)
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != Prefs.RECENT && key != Prefs.LANG) applyConfig()
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs.get(this)
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
    }

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        super.onDestroy()
    }

    private fun applyConfig() {
        val cfg = KbConfig.load(prefs)
        val dark = isDark()
        kb?.applyConfig(cfg)
        kb?.setDark(dark)
        emojiView?.setStyle(dark, cfg.modern)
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

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            k.setBottomInset(bottom)
            e.setPadding(0, 0, 0, bottom)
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

        val noEnter = (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        k.setReturnAction(if (noEnter) EditorInfo.IME_ACTION_NONE else action)
        updateShift()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        kb?.reset()
        hideEmoji()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        updateShift()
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

    override fun onText(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    override fun onSpace() {
        val ic = currentInputConnection ?: return
        if (prefs.getBoolean(Prefs.DOUBLE_SPACE, true)) {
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
    }

    override fun onDelete(word: Boolean) {
        val ic = currentInputConnection ?: return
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

    override fun onReturn() {
        val ic = currentInputConnection ?: return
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
        kb?.visibility = View.VISIBLE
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
