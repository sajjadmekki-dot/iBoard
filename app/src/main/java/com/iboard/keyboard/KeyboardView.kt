package com.iboard.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * iOS-style keyboard drawn entirely on a Canvas.
 * The top [headroomPx] of the view is transparent and is used for the key-preview balloons.
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onText(text: String)
        fun onSpace()
        fun onDelete(word: Boolean)
        fun onReturn()
        fun onCursorMove(dx: Int, dy: Int)
        fun onEmoji()
        fun onMic()
        fun onGlobeLongPress()
        fun onLanguageChanged(lang: Lang)
        fun onSuggestion(index: Int)
        fun onAi()
    }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    // ---------- geometry ----------
    val headroomPx = dp(72f)
    private var cfg = KbConfig(true, 100, 6f, 8.5f, 100, true, 450L, 1, true, true)
    private var smartField = true
    private var clipChip = false
    private val showStrip get() = smartField && !page.numpad && (cfg.suggest || clipChip)
    private val sugH get() = if (showStrip) (if (landscape) dp(32f) else dp(40f)) else 0f
    private val sugKeys = List(3) { Key(KT.SUGGEST, it.toString()) }
    private var sugTexts: List<String> = emptyList()
    private var sugStrong = false
    private var sugWide = false

    // ---- smart touch accuracy (like iPhone) ----
    private var prior: Map<Char, Float>? = null   // next-letter likelihood, 1.0 = most likely
    private var rowGapCur = 0f
    private val prefsStore = Prefs.get(context)
    private var biasX = prefsStore.getFloat(Prefs.BIAS_X, 0f)  // learned finger offset (in key sizes)
    private var biasY = prefsStore.getFloat(Prefs.BIAS_Y, 0f)
    private var biasSamples = 0
    private val modern get() = cfg.modern
    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val topPad get() = if (landscape) dp(6f) else if (modern) dp(14f) else dp(8f)
    private val botPad get() = dp(5f)
    private val side get() = if (modern) dp(6.5f) else dp(3f)
    private val gap get() = dp(cfg.gapDp)
    private val radius get() = dp(cfg.radiusDp)
    private val letterVGap get() = if (landscape) dp(6f) else dp(11f)
    private val baseKeyH get() = if (landscape) dp(33f) else if (modern) dp(43f) else dp(42f)
    private val contentH get() = sugH + topPad + botPad + (4 * baseKeyH + 3 * letterVGap) * cfg.heightPct / 100f
    private val baseStripH get() = if (landscape) dp(34f) else if (modern) dp(50f) else dp(46f)
    /** bottom area height: the position setting moves the keys up (bigger) or down (smaller) – key size stays the same */
    private val stripH get() = max(dp(8f), baseStripH + dp(cfg.offsetDp.toFloat()))
    private val stripButtons get() = stripH >= dp(30f)
    private val font get() = cfg.fontPct / 100f
    private val panelR get() = if (modern) dp(26f) else 0f
    private var bottomInset = 0

    // ---------- state ----------
    var lang = Lang.EN
        private set
    private var forceEn = false
    private val effLang get() = if (forceEn) Lang.EN else lang
    private var pageType = PageType.LETTERS
    private var field = Field.TEXT
    private var decimal = false
    private var signed = false
    private var shift = Shift.OFF
    private var lastShiftTap = 0L
    private var returnAction = EditorInfo.IME_ACTION_NONE
    private var theme = KbTheme(false, true)
    private var page: Page = Layouts.build(pageType, lang, field, false, false)
    private var keys: List<Key> = page.rows.flatMap { it.keys }
    private val globeKey = Key(KT.GLOBE)
    private val micKey = Key(KT.MIC)
    private val aiKey = Key(KT.AI)

    // ---------- paints ----------
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val balloonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val panelRadii = FloatArray(8)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        letterSpacing = 0.18f
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        pathEffect = CornerPathEffect(dp(2f))
    }
    private val tmpRect = RectF()
    private val tmpRect2 = RectF()
    private val path = Path()
    private val path2 = Path()

    // ---------- feedback ----------
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    // ---------- touch ----------
    private class Touch(val id: Int) {
        var key: Key? = null
        var downX = 0f
        var downY = 0f
        var lastX = 0f
        var lastY = 0f
        var fromMode = false
        var slid = false
        var longFired = false
        var trackpad = false
        var accX = 0f
        var accY = 0f
        var altIndex = -1
    }

    private val touches = LinkedHashMap<Int, Touch>()
    private val handler = Handler(Looper.getMainLooper())
    private var trackpad = false

    private var altRect = RectF()
    private var altCellW = 0f
    private val altPad get() = dp(5f)

    private var longTouch: Touch? = null
    private val longRunnable = Runnable {
        val t = longTouch
        longTouch = null
        if (t != null && touches.containsValue(t)) onLongPress(t)
    }

    private var repeatTouch: Touch? = null
    private var repeatCount = 0
    private val repeatRunnable = object : Runnable {
        override fun run() {
            if (repeatTouch == null) return
            repeatCount++
            val word = repeatCount > 18
            listener.onDelete(word)
            vibrate()
            handler.postDelayed(this, if (word) 170L else 65L)
        }
    }

    init {
        isHapticFeedbackEnabled = false
    }

    // =================================================================
    // public API (used by the service)
    // =================================================================

    fun setDark(dark: Boolean) {
        if (theme.dark != dark) {
            theme = KbTheme(dark, cfg.modern); invalidate()
        }
    }

    fun applyConfig(c: KbConfig) {
        cfg = c
        theme = KbTheme(theme.dark, c.modern)
        requestLayout()
        layoutKeys()
        invalidate()
    }

    fun setLanguage(l: Lang) {
        lang = l; rebuild()
    }

    fun setBottomInset(px: Int) {
        if (px != bottomInset) {
            bottomInset = px; requestLayout()
        }
    }

    fun setField(f: Field, dec: Boolean, sig: Boolean) {
        field = f; decimal = dec; signed = sig
        forceEn = f == Field.EMAIL || f == Field.URL
        pageType = when (f) {
            Field.NUMBER -> PageType.NUMPAD
            Field.PHONE -> PageType.PHONE
            Field.DATETIME -> PageType.NUM
            else -> PageType.LETTERS
        }
        if (shift != Shift.LOCK) shift = Shift.OFF
        reset()
        rebuild()
    }

    fun isShifted() = shift != Shift.OFF && effLang == Lang.EN

    /** Smart features allowed in this field (not passwords, e-mails, numbers…) */
    fun setSmartField(on: Boolean) {
        if (on != smartField) {
            smartField = on; requestLayout(); layoutKeys(); invalidate()
        }
    }

    /** "لصق" after copying: shown above the keys even when the suggestion bar is turned off. */
    fun setClipChip(on: Boolean) {
        if (on != clipChip) {
            clipChip = on
            requestLayout(); layoutKeys(); invalidate()
        }
    }

    fun setLetterPrior(p: Map<Char, Float>?) {
        prior = p
    }

    fun setSuggestions(texts: List<String>?, strongMiddle: Boolean, wide: Boolean = false) {
        sugTexts = texts ?: emptyList()
        sugStrong = strongMiddle
        sugWide = wide
        invalidate()
    }

    fun setReturnAction(action: Int) {
        returnAction = action; invalidate()
    }

    /** Called by the service after every cursor change (auto-capitalisation). */
    fun setAutoShift(on: Boolean) {
        if (shift == Shift.LOCK) return
        val ns = if (on) Shift.ON else Shift.OFF
        if (ns != shift) {
            shift = ns; invalidate()
        }
    }

    fun reset() {
        handler.removeCallbacks(longRunnable)
        handler.removeCallbacks(repeatRunnable)
        touches.clear()
        longTouch = null
        repeatTouch = null
        trackpad = false
        invalidate()
    }

    // =================================================================
    // layout
    // =================================================================

    private fun rebuild() {
        page = Layouts.build(pageType, effLang, field, decimal, signed)
        keys = page.rows.flatMap { it.keys }
        layoutKeys()
        invalidate()
    }

    private fun setPage(p: PageType) {
        if (p != pageType) {
            pageType = p; rebuild()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (headroomPx + contentH + stripH).toInt() + bottomInset
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeys()
    }

    private fun layoutKeys() {
        val w = width.toFloat()
        if (w <= 0f) return
        val p = page
        val rows = p.rows.size
        val rowsH = contentH - sugH
        val vGap = when {
            p.numpad -> dp(7f)
            else -> letterVGap * cfg.heightPct / 100f
        }
        val sp = if (p.numpad) dp(6f) else side
        val keyH = (rowsH - topPad - botPad - (rows - 1) * vGap) / rows
        val unit = (w - 2 * sp - (p.columns - 1f) * gap) / p.columns
        fun kw(k: Key) = k.weight * unit + max(0f, k.weight - 1f) * gap

        val sTop = headroomPx + dp(2f)
        for (i in 0 until 3) {
            sugKeys[i].rect.set(sp + i * (w - 2 * sp) / 3f, sTop, sp + (i + 1) * (w - 2 * sp) / 3f, sTop + sugH - dp(2f))
        }
        rowGapCur = vGap
        var y = headroomPx + sugH + topPad
        for (row in p.rows) {
            val ks = row.keys
            val n = ks.size
            val avail = w - 2 * sp
            val fills = ks.count { it.weight <= 0f }
            val fixed = ks.filter { it.weight > 0f }.fold(0f) { acc, k -> acc + kw(k) }
            val gaps = (n - 1) * gap
            if (fills > 0) {
                val fw = max(unit, (avail - fixed - gaps) / fills)
                var x = sp
                for (k in ks) {
                    val kwid = if (k.weight <= 0f) fw else kw(k)
                    k.rect.set(x, y, x + kwid, y + keyH)
                    x += kwid + gap
                }
            } else if (row.leftAlign && n >= 2) {
                var x = sp
                for (k in ks.subList(0, n - 1)) {
                    val kwid = kw(k)
                    k.rect.set(x, y, x + kwid, y + keyH)
                    x += kwid + gap
                }
                val last = ks.last()
                last.rect.set(w - sp - kw(last), y, w - sp, y + keyH)
            } else if (row.anchorEnds && n >= 3) {
                val first = ks.first()
                val last = ks.last()
                first.rect.set(sp, y, sp + kw(first), y + keyH)
                last.rect.set(w - sp - kw(last), y, w - sp, y + keyH)
                val mid = ks.subList(1, n - 1)
                val total = mid.fold(0f) { acc, k -> acc + kw(k) } + (mid.size - 1) * gap
                var x = (w - total) / 2f
                for (k in mid) {
                    val kwid = kw(k)
                    k.rect.set(x, y, x + kwid, y + keyH)
                    x += kwid + gap
                }
            } else {
                var x = (w - (fixed + gaps)) / 2f
                for (k in ks) {
                    val kwid = kw(k)
                    k.rect.set(x, y, x + kwid, y + keyH)
                    x += kwid + gap
                }
            }
            y += keyH + vGap
        }
        val sy = headroomPx + contentH
        val bh = min(stripH, baseStripH)
        globeKey.rect.set(0f, sy, dp(62f), sy + bh)
        micKey.rect.set(w - dp(62f), sy, w, sy + bh)
        aiKey.rect.set(w / 2f - dp(40f), sy, w / 2f + dp(40f), sy + bh)
    }

    // =================================================================
    // drawing
    // =================================================================

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        keyPaint.color = theme.bg
        if (modern) {
            val pr = panelR
            for (i in 0 until 4) panelRadii[i] = pr
            for (i in 4 until 8) panelRadii[i] = 0f
            path.reset()
            tmpRect.set(0f, headroomPx, w, height.toFloat() + pr)
            path.addRoundRect(tmpRect, panelRadii, Path.Direction.CW)
            c.drawPath(path, keyPaint)
            edgePaint.color = theme.edge
            edgePaint.strokeWidth = dp(1f)
            tmpRect.set(dp(0.5f), headroomPx + dp(0.5f), w - dp(0.5f), height.toFloat() + pr)
            path.reset()
            path.addRoundRect(tmpRect, panelRadii, Path.Direction.CW)
            c.drawPath(path, edgePaint)
        } else {
            c.drawRect(0f, headroomPx, w, height.toFloat(), keyPaint)
        }

        val preview = previewTouch()
        val pressed = HashSet<Key>()
        for (t in touches.values) t.key?.let { pressed.add(it) }

        if (showStrip && !trackpad) drawStrip(c, pressed)
        for (k in keys) drawKey(c, k, k in pressed, preview?.key === k)

        // bottom strip: globe + mic (like iPhone)
        val gAlpha = if (globeKey in pressed) 0x66 else 0xFF
        if (stripButtons) drawGlobe(c, globeKey.rect.centerX() - dp(2f), globeKey.rect.centerY() - dp(3f), withAlpha(theme.icon, gAlpha))
        val mAlpha = if (micKey in pressed) 0x66 else 0xFF
        if (stripButtons && cfg.showAi) {
            val aAlpha = if (aiKey in pressed) 0x66 else 0xFF
            drawSparkle(c, aiKey.rect.centerX(), aiKey.rect.centerY() - dp(3f), withAlpha(theme.icon, aAlpha))
        }
        if (stripButtons && cfg.showMic) drawMic(c, micKey.rect.centerX() + dp(2f), micKey.rect.centerY() - dp(3f), withAlpha(theme.icon, mAlpha))

        val alt = touches.values.firstOrNull { it.altIndex >= 0 }
        if (alt != null) drawAlts(c, alt)
        else if (preview != null && !trackpad) preview.key?.let { drawBalloon(c, it) }
    }

    private fun drawStrip(c: Canvas, pressed: Set<Key>) {
        if (sugTexts.none { it.isNotEmpty() }) return
        if (sugWide) {
            // one wide chip (clipboard), like a pill in the middle of the bar
            val t = sugTexts.firstOrNull { it.isNotEmpty() } ?: return
            val l = sugKeys[0].rect.left
            val r = sugKeys[2].rect.right
            val top = sugKeys[0].rect.top + dp(3f)
            val bot = sugKeys[0].rect.bottom - dp(3f)
            textPaint.textSize = dp(15f) * font
            val tw = min(textPaint.measureText(t) + dp(36f), r - l)
            val cx = (l + r) / 2f
            tmpRect.set(cx - tw / 2f, top, cx + tw / 2f, bot)
            keyPaint.color = if (sugKeys.any { it in pressed }) theme.keyPressed else theme.key
            c.drawRoundRect(tmpRect, tmpRect.height() / 2f, tmpRect.height() / 2f, keyPaint)
            drawText(c, t, cx, tmpRect.centerY(), dp(15f) * font, theme.text, tw - dp(24f))
            return
        }
        for (i in 0 until 3) {
            val k = sugKeys[i]
            val t = sugTexts.getOrNull(i) ?: ""
            if (t.isEmpty()) continue
            if (k in pressed) {
                keyPaint.color = theme.keyPressed
                c.drawRoundRect(k.rect, dp(10f), dp(10f), keyPaint)
            }
            val bold = i == 1 && sugStrong
            textPaint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            drawText(c, t, k.rect.centerX(), k.rect.centerY(), dp(16.5f) * font, theme.text, k.rect.width() - dp(10f))
            textPaint.typeface = Typeface.DEFAULT
        }
        keyPaint.color = theme.subText
        for (i in 1..2) {
            val x = sugKeys[i].rect.left
            val r = sugKeys[i].rect
            c.drawRect(x - dp(0.5f), r.top + r.height() * 0.28f, x + dp(0.5f), r.bottom - r.height() * 0.28f, keyPaint)
        }
    }

    private fun withAlpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

    private fun previewTouch(): Touch? {
        if (trackpad || page.numpad || !cfg.popup) return null
        return touches.values.lastOrNull { t ->
            val k = t.key
            k != null && k.type == KT.CHAR && t.altIndex < 0 && k.label.length <= 2
        }
    }

    private fun displayLabel(s: String): String {
        val up = s.length == 1 && effLang == Lang.EN && pageType == PageType.LETTERS && shift != Shift.OFF
        val t = if (up) s.uppercase() else s
        return if (t.length == 1 && (t[0].code in 0x64B..0x652 || t[0].code == 0x670)) "\u25CC$t" else t
    }

    private fun returnInfo(): Triple<String, Boolean, Boolean> { // label, blue, search icon
        val ar = effLang == Lang.AR
        return when (returnAction) {
            EditorInfo.IME_ACTION_GO -> Triple(if (ar) "انتقال" else "go", true, false)
            EditorInfo.IME_ACTION_SEARCH -> Triple("", true, true)
            EditorInfo.IME_ACTION_SEND -> Triple(if (ar) "إرسال" else "send", true, false)
            EditorInfo.IME_ACTION_NEXT -> Triple(if (ar) "التالي" else "next", false, false)
            EditorInfo.IME_ACTION_DONE -> Triple(if (ar) "تم" else "done", true, false)
            EditorInfo.IME_ACTION_PREVIOUS -> Triple(if (ar) "السابق" else "prev", false, false)
            else -> Triple(if (ar) "إدخال" else "return", false, false)
        }
    }

    private fun drawKey(c: Canvas, k: Key, pressed: Boolean, hasBalloon: Boolean) {
        if (k.type == KT.NONE) return
        val r = k.rect
        var fg = theme.text
        val fill: Int = when (k.type) {
            KT.CHAR -> if (pressed && !hasBalloon) theme.keyPressed else theme.key
            KT.SPACE -> if (pressed) theme.keyPressed else theme.key
            KT.SHIFT -> if (shift != Shift.OFF) theme.key else if (pressed) theme.fnPressed else theme.fn
            KT.RETURN -> {
                if (returnInfo().second) {
                    if (!pressed) fg = Color.WHITE
                    if (pressed) theme.fnPressed else theme.blue
                } else if (pressed) theme.fnPressed else theme.fn
            }
            KT.DELETE -> if (page.numpad) (if (pressed) theme.keyPressed else Color.TRANSPARENT)
            else if (pressed) theme.fnPressed else theme.fn
            else -> if (pressed) theme.fnPressed else theme.fn
        }
        val rad = if (page.numpad) max(radius, dp(7f)) else radius
        if (Color.alpha(fill) != 0) {
            keyPaint.color = theme.shadow
            tmpRect.set(r.left, r.top + dp(if (modern) 0.8f else 1f), r.right, r.bottom + dp(if (modern) 0.8f else 1f))
            c.drawRoundRect(tmpRect, rad, rad, keyPaint)
            keyPaint.color = fill
            c.drawRoundRect(r, rad, rad, keyPaint)
        }
        if (trackpad || hasBalloon) return

        val cx = r.centerX()
        val cy = r.centerY()
        val ar = effLang == Lang.AR
        when (k.type) {
            KT.CHAR -> {
                if (page.numpad) {
                    if (k.sub.isEmpty()) {
                        drawText(c, k.label, cx, cy, (if (k.label.length > 1) dp(20f) else dp(27f)) * font, fg)
                    } else {
                        drawText(c, k.label, cx, cy - dp(6f), dp(27f) * font, fg)
                        subPaint.textSize = dp(10.5f)
                        subPaint.color = fg
                        val fm = subPaint.fontMetrics
                        c.drawText(k.sub, cx, cy + dp(13f) - (fm.ascent + fm.descent) / 2f, subPaint)
                    }
                } else {
                    val label = displayLabel(k.label)
                    val lower = label.length == 1 && label[0].isLowerCase()
                    val size = when {
                        label.length > 2 -> dp(17f)
                        ar && pageType == PageType.LETTERS -> dp(if (modern) 25f else 22f)
                        else -> dp(if (modern) 25f else 24f)
                    } * font
                    drawText(c, label, cx, if (lower) cy - dp(2f) else cy, size, fg, r.width() - dp(4f))
                }
            }
            KT.SHIFT -> drawShift(c, cx, cy, shift != Shift.OFF, shift == Shift.LOCK, fg)
            KT.DELETE -> drawDelete(c, cx, cy, fg)
            KT.EMOJI -> drawEmojiIcon(c, cx, cy, fg)
            KT.SPACE -> {
                if (modern) {
                    // iOS 26: empty space bar + small language mark in the corner
                    textPaint.textSize = dp(11f) * font
                    textPaint.color = theme.subText
                    c.drawText(if (ar) "ع" else "EN", r.right - dp(14f), r.bottom - dp(7f), textPaint)
                } else drawText(c, if (ar) "مسافة" else "space", cx, cy, dp(16f) * font, fg)
            }
            KT.RETURN -> {
                val (label, _, search) = returnInfo()
                val plain = returnAction == EditorInfo.IME_ACTION_NONE || returnAction == EditorInfo.IME_ACTION_UNSPECIFIED
                when {
                    search -> drawSearch(c, cx, cy, fg)
                    modern && plain -> drawReturnArrow(c, cx, cy, fg)
                    else -> drawText(c, label, cx, cy, dp(16f) * font, fg, r.width() - dp(8f))
                }
            }
            KT.TO_NUM, KT.TO_SYM, KT.TO_LETTERS -> drawText(c, k.label, cx, cy, dp(17f) * font, fg, r.width() - dp(6f))
            else -> {}
        }
    }

    private fun drawText(c: Canvas, s: String, cx: Float, cy: Float, size: Float, color: Int, maxW: Float = 0f) {
        textPaint.textSize = size
        textPaint.color = color
        if (maxW > 0f) {
            val tw = textPaint.measureText(s)
            if (tw > maxW) textPaint.textSize = size * maxW / tw
        }
        val fm = textPaint.fontMetrics
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }

    /** The iOS "balloon" key preview. */
    private fun drawBalloon(c: Canvas, k: Key) {
        val r = k.rect
        val headH = min(r.height() * 1.25f + dp(2f), r.top - dp(6f))
        val headW = max(r.width() + dp(22f), r.width() * 1.5f)
        var bl = r.centerX() - headW / 2f
        var br = bl + headW
        if (bl < dp(1f)) { bl = dp(1f); br = bl + headW }
        if (br > width - dp(1f)) { br = width - dp(1f); bl = br - headW }
        val hb = r.top - dp(4f)
        val bt = hb - headH
        val rr = if (modern) dp(13f) else dp(10f)
        val kr = radius
        val p = path
        p.reset()
        p.moveTo(bl + rr, bt)
        p.lineTo(br - rr, bt)
        p.quadTo(br, bt, br, bt + rr)
        p.lineTo(br, hb)
        p.cubicTo(br, hb + dp(7f), r.right, r.top + dp(2f), r.right, r.top + dp(11f))
        p.lineTo(r.right, r.bottom - kr)
        p.quadTo(r.right, r.bottom, r.right - kr, r.bottom)
        p.lineTo(r.left + kr, r.bottom)
        p.quadTo(r.left, r.bottom, r.left, r.bottom - kr)
        p.lineTo(r.left, r.top + dp(11f))
        p.cubicTo(r.left, r.top + dp(2f), bl, hb + dp(7f), bl, hb)
        p.lineTo(bl, bt + rr)
        p.quadTo(bl, bt, bl + rr, bt)
        p.close()
        balloonPaint.color = theme.key
        c.drawPath(p, balloonPaint)
        edgePaint.color = theme.balloonEdge
        edgePaint.strokeWidth = dp(0.8f)
        c.drawPath(p, edgePaint)
        drawText(c, displayLabel(k.label), (bl + br) / 2f, bt + headH / 2f + dp(2f), dp(34f) * font, theme.text, headW - dp(8f))
    }

    private fun openAlts(t: Touch) {
        val k = t.key ?: return
        val n = k.alts.size
        val w = width.toFloat()
        altCellW = min(max(k.rect.width(), dp(30f)), (w - dp(4f) - 2 * altPad) / n)
        val pw = n * altCellW + 2 * altPad
        val ph = dp(50f)
        var left = k.rect.centerX() - altCellW / 2f - altPad
        if (left + pw > w - dp(2f)) left = w - dp(2f) - pw
        if (left < dp(2f)) left = dp(2f)
        val top = k.rect.top - ph - dp(6f)
        altRect.set(left, top, left + pw, top + ph)
        t.altIndex = altIndexFor(k.rect.centerX(), n)
    }

    private fun altIndexFor(x: Float, n: Int) = ((x - altRect.left - altPad) / altCellW).toInt().coerceIn(0, n - 1)

    private fun drawAlts(c: Canvas, t: Touch) {
        val k = t.key ?: return
        val p = path
        p.reset()
        p.addRoundRect(altRect, dp(10f), dp(10f), Path.Direction.CW)
        path2.reset()
        tmpRect2.set(k.rect.left, altRect.bottom - dp(12f), k.rect.right, k.rect.bottom)
        path2.addRoundRect(tmpRect2, radius, radius, Path.Direction.CW)
        p.op(path2, Path.Op.UNION)
        balloonPaint.color = theme.key
        c.drawPath(p, balloonPaint)
        edgePaint.color = theme.balloonEdge
        edgePaint.strokeWidth = dp(0.8f)
        c.drawPath(p, edgePaint)
        for (i in k.alts.indices) {
            val l = altRect.left + altPad + i * altCellW
            tmpRect.set(l, altRect.top + dp(5f), l + altCellW, altRect.bottom - dp(5f))
            var color = theme.text
            if (i == t.altIndex) {
                keyPaint.color = theme.blue
                c.drawRoundRect(tmpRect, dp(6f), dp(6f), keyPaint)
                color = Color.WHITE
            }
            val s = displayLabel(k.alts[i])
            drawText(c, s, tmpRect.centerX(), tmpRect.centerY(), if (s.length > 2) dp(16f) else dp(25f), color, altCellW - dp(2f))
        }
    }

    // ---------- icons ----------
    private fun stroke(color: Int, w: Float) {
        iconPaint.style = Paint.Style.STROKE
        iconPaint.color = color
        iconPaint.strokeWidth = w
    }

    private fun drawShift(c: Canvas, cx: Float, cy: Float, filled: Boolean, lock: Boolean, color: Int) {
        val s = dp(20f)
        val l = cx - s / 2f
        val t = cy - s / 2f - if (lock) dp(2f) else 0f
        fun x(f: Float) = l + f * s / 20f
        fun y(f: Float) = t + f * s / 20f
        path.reset()
        path.moveTo(x(10f), y(1.5f))
        path.lineTo(x(19f), y(10.5f))
        path.lineTo(x(14f), y(10.5f))
        path.lineTo(x(14f), y(18f))
        path.lineTo(x(6f), y(18f))
        path.lineTo(x(6f), y(10.5f))
        path.lineTo(x(1f), y(10.5f))
        path.close()
        stroke(color, dp(1.6f))
        if (filled) iconPaint.style = Paint.Style.FILL_AND_STROKE
        c.drawPath(path, iconPaint)
        if (lock) {
            iconPaint.style = Paint.Style.FILL
            c.drawRect(x(6f), y(20.5f), x(14f), y(22.3f), iconPaint)
        }
    }

    private fun drawDelete(c: Canvas, cx: Float, cy: Float, color: Int) {
        val w = dp(23f)
        val h = dp(17f)
        val l = cx - w / 2f
        val t = cy - h / 2f
        path.reset()
        path.moveTo(l, cy)
        path.lineTo(l + w * 0.3f, t)
        path.lineTo(l + w, t)
        path.lineTo(l + w, t + h)
        path.lineTo(l + w * 0.3f, t + h)
        path.close()
        stroke(color, dp(1.6f))
        c.drawPath(path, iconPaint)
        val xc = l + w * 0.63f
        val s = dp(3.3f)
        c.drawLine(xc - s, cy - s, xc + s, cy + s, iconPaint)
        c.drawLine(xc - s, cy + s, xc + s, cy - s, iconPaint)
    }

    private fun drawGlobe(c: Canvas, cx: Float, cy: Float, color: Int) {
        val r = dp(11f)
        stroke(color, dp(1.5f))
        c.drawCircle(cx, cy, r, iconPaint)
        tmpRect.set(cx - r * 0.45f, cy - r, cx + r * 0.45f, cy + r)
        c.drawOval(tmpRect, iconPaint)
        c.drawLine(cx - r, cy, cx + r, cy, iconPaint)
        val hw = r * 0.866f
        c.drawLine(cx - hw, cy - r * 0.5f, cx + hw, cy - r * 0.5f, iconPaint)
        c.drawLine(cx - hw, cy + r * 0.5f, cx + hw, cy + r * 0.5f, iconPaint)
    }

    private fun drawMic(c: Canvas, cx: Float, cy: Float, color: Int) {
        stroke(color, dp(1.6f))
        tmpRect.set(cx - dp(4.2f), cy - dp(10f), cx + dp(4.2f), cy + dp(3f))
        c.drawRoundRect(tmpRect, dp(4.2f), dp(4.2f), iconPaint)
        tmpRect.set(cx - dp(7.5f), cy - dp(5f), cx + dp(7.5f), cy + dp(7f))
        c.drawArc(tmpRect, 0f, 180f, false, iconPaint)
        c.drawLine(cx, cy + dp(7f), cx, cy + dp(10.5f), iconPaint)
    }

    private fun drawEmojiIcon(c: Canvas, cx: Float, cy: Float, color: Int) {
        stroke(color, dp(1.5f))
        c.drawCircle(cx, cy, dp(10.5f), iconPaint)
        tmpRect.set(cx - dp(5.5f), cy - dp(4f), cx + dp(5.5f), cy + dp(5.5f))
        c.drawArc(tmpRect, 25f, 130f, false, iconPaint)
        iconPaint.style = Paint.Style.FILL
        c.drawCircle(cx - dp(3.5f), cy - dp(2.8f), dp(1.4f), iconPaint)
        c.drawCircle(cx + dp(3.5f), cy - dp(2.8f), dp(1.4f), iconPaint)
    }

    private fun drawReturnArrow(c: Canvas, cx: Float, cy: Float, color: Int) {
        stroke(color, dp(1.7f))
        val w = dp(21f)
        val h = dp(9f)
        val l = cx - w / 2f
        val t = cy - h / 2f - dp(2f)
        path.reset()
        path.moveTo(l, t)
        path.lineTo(l, t + h)
        path.lineTo(l + w, t + h)
        c.drawPath(path, iconPaint)
        val a = dp(5f)
        path.reset()
        path.moveTo(l + w - a, t + h - a)
        path.lineTo(l + w, t + h)
        path.lineTo(l + w - a, t + h + a)
        c.drawPath(path, iconPaint)
    }

    /** Galaxy-AI-like sparkle ✨ */
    private fun drawSparkle(c: Canvas, cx: Float, cy: Float, color: Int) {
        iconPaint.style = Paint.Style.FILL
        iconPaint.color = color
        fun star(x: Float, y: Float, r: Float) {
            path.reset()
            path.moveTo(x, y - r)
            path.quadTo(x, y, x + r, y)
            path.quadTo(x, y, x, y + r)
            path.quadTo(x, y, x - r, y)
            path.quadTo(x, y, x, y - r)
            path.close()
            c.drawPath(path, iconPaint)
        }
        star(cx - dp(1.5f), cy + dp(1.5f), dp(9.5f))
        star(cx + dp(8f), cy - dp(7f), dp(4.2f))
        star(cx + dp(8.5f), cy + dp(8f), dp(2.6f))
    }

    private fun drawSearch(c: Canvas, cx: Float, cy: Float, color: Int) {
        stroke(color, dp(2f))
        c.drawCircle(cx - dp(2f), cy - dp(2f), dp(6.5f), iconPaint)
        c.drawLine(cx + dp(2.8f), cy + dp(2.8f), cx + dp(7.5f), cy + dp(7.5f), iconPaint)
    }

    // =================================================================
    // touch handling
    // =================================================================

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = ev.actionIndex
                down(ev.getPointerId(i), ev.getX(i), ev.getY(i))
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until ev.pointerCount) move(ev.getPointerId(i), ev.getX(i), ev.getY(i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = ev.actionIndex
                up(ev.getPointerId(i))
            }
            MotionEvent.ACTION_CANCEL -> reset()
        }
        return true
    }

    private fun keyAt(x: Float, y: Float): Key? {
        if (y < headroomPx) return null
        if (showStrip && y < headroomPx + sugH) {
            for (k in sugKeys) if (x < k.rect.right) return k
            return sugKeys[2]
        }
        if (y >= headroomPx + contentH) {
            if (!stripButtons) return null
            if (globeKey.rect.contains(x, y)) return globeKey
            if (cfg.showAi && aiKey.rect.contains(x, y)) return aiKey
            if (cfg.showMic && micKey.rect.contains(x, y)) return micKey
            return null
        }
        var best: Key? = null
        var bestD = Float.MAX_VALUE
        for (k in keys) {
            if (k.type == KT.NONE) continue
            val r = k.rect
            val dx = if (x < r.left) r.left - x else if (x > r.right) x - r.right else 0f
            val dy = if (y < r.top) r.top - y else if (y > r.bottom) y - r.bottom else 0f
            val d = dx * dx + dy * dy
            if (d < bestD) {
                bestD = d; best = k
            }
        }
        if (best != null && best.type == KT.CHAR && cfg.touchAssist && pageType == PageType.LETTERS) {
            return smartPick(x, y, best)
        }
        return best
    }

    /**
     * iPhone-style hit test: every nearby letter gets a score from
     *  (1) how close the (offset-corrected) finger is to its centre, and
     *  (2) how likely that letter is next in the word being typed.
     * A touch in the middle of a key always gives that key; only edge/gap touches are decided by the language.
     */
    private fun smartPick(x: Float, y: Float, nearest: Key): Key {
        val px = x - biasX * nearest.rect.width()
        val py = y - biasY * nearest.rect.height()
        val p = prior
        var bestK = nearest
        var bestS = -Float.MAX_VALUE
        for (k in keys) {
            if (k.type != KT.CHAR || k.label.length != 1) continue
            val dx = (px - k.rect.centerX()) / (k.rect.width() + gap)
            val dy = (py - k.rect.centerY()) / (k.rect.height() + rowGapCur)
            if (abs(dx) > 1.4f || abs(dy) > 1.4f) continue
            var s = -(dx * dx / 0.32f + dy * dy / 0.36f)
            if (p != null) {
                val c = k.label[0].lowercaseChar()
                val pr = (p[c] ?: 0f).coerceIn(0.03f, 1f)
                s += 0.55f * ln(pr)
            }
            if (s > bestS) {
                bestS = s; bestK = k
            }
        }
        return bestK
    }

    /** Learn where this person's finger usually lands relative to the key they meant. */
    private fun learnBias(t: Touch, k: Key) {
        val dx = (t.downX - k.rect.centerX()) / k.rect.width()
        val dy = (t.downY - k.rect.centerY()) / k.rect.height()
        if (abs(dx) > 0.6f || abs(dy) > 0.6f) return
        biasX = (biasX + 0.03f * (dx - biasX)).coerceIn(-0.3f, 0.3f)
        biasY = (biasY + 0.03f * (dy - biasY)).coerceIn(-0.3f, 0.3f)
        if (++biasSamples % 40 == 0) {
            prefsStore.edit().putFloat(Prefs.BIAS_X, biasX).putFloat(Prefs.BIAS_Y, biasY).apply()
        }
    }

    private fun down(id: Int, x: Float, y: Float) {
        if (trackpad) return
        // Rollover typing: a new finger commits the character still held by another finger.
        for (o in touches.values.toList()) {
            val ok = o.key
            if (o.altIndex < 0 && ok != null && ok.type == KT.CHAR) {
                cancelLong(o)
                touches.remove(o.id)
                commitChar(ok.output ?: ok.label, o.fromMode)
            }
        }
        val k = keyAt(x, y) ?: return
        val t = Touch(id).apply {
            key = k; downX = x; downY = y; lastX = x; lastY = y
        }
        touches[id] = t
        invalidate()
        when (k.type) {
            KT.SHIFT -> tapShift()
            KT.DELETE -> {
                prior = null
                listener.onDelete(false)
                repeatTouch = t
                repeatCount = 0
                handler.removeCallbacks(repeatRunnable)
                handler.postDelayed(repeatRunnable, 420L)
            }
            KT.TO_NUM, KT.TO_SYM, KT.TO_LETTERS -> {
                setPage(
                    when (k.type) {
                        KT.TO_NUM -> PageType.NUM
                        KT.TO_SYM -> PageType.SYM
                        else -> PageType.LETTERS
                    }
                )
                t.key = null
                t.fromMode = true
            }
            KT.CHAR -> if (k.alts.size > 1) scheduleLong(t, cfg.longPressMs)
            KT.SPACE -> scheduleLong(t, max(400L, cfg.longPressMs + 100L))
            KT.GLOBE -> scheduleLong(t, 500L)
            else -> {}
        }
        invalidate()
        feedback(k)
    }

    private fun move(id: Int, x: Float, y: Float) {
        val t = touches[id] ?: return
        if (t.trackpad) {
            t.accX += x - t.lastX
            t.accY += y - t.lastY
            t.lastX = x; t.lastY = y
            val sx = dp(9f)
            val sy = dp(26f)
            while (abs(t.accX) >= sx) {
                val d = if (t.accX > 0) 1 else -1
                listener.onCursorMove(d, 0); t.accX -= d * sx
            }
            while (abs(t.accY) >= sy) {
                val d = if (t.accY > 0) 1 else -1
                listener.onCursorMove(0, d); t.accY -= d * sy
            }
            return
        }
        t.lastX = x; t.lastY = y
        val k = t.key
        if (t.altIndex >= 0) {
            if (k == null) return
            val ni = altIndexFor(x, k.alts.size)
            if (ni != t.altIndex) {
                t.altIndex = ni; invalidate()
            }
            return
        }
        if (k?.type == KT.SPACE) {
            if (abs(x - t.downX) > dp(16f)) {
                cancelLong(t); enterTrackpad(t)
            }
            return
        }
        if (t.fromMode || k?.type == KT.CHAR) {
            if (!t.fromMode && k != null) {
                val dx = x - t.downX
                val dy = y - t.downY
                val lim = k.rect.width() * 0.6f
                if (dx * dx + dy * dy < lim * lim) return
            }
            val nk = keyAt(x, y)
            if (nk != null && nk !== k && nk.type == KT.CHAR) {
                cancelLong(t)
                t.key = nk
                t.slid = true
                if (nk.alts.size > 1) scheduleLong(t, cfg.longPressMs)
                invalidate()
            }
        }
    }

    private fun up(id: Int) {
        val t = touches.remove(id) ?: return
        cancelLong(t)
        if (repeatTouch === t) {
            handler.removeCallbacks(repeatRunnable); repeatTouch = null
        }
        if (t.trackpad) {
            trackpad = false; invalidate(); return
        }
        val k = t.key
        if (k == null) {
            invalidate(); return
        }
        if (t.altIndex >= 0) {
            commitChar(k.alts[t.altIndex], t.fromMode)
            invalidate(); return
        }
        when (k.type) {
            KT.CHAR -> {
                if (!t.fromMode && !t.slid && cfg.touchAssist && pageType == PageType.LETTERS) learnBias(t, k)
                commitChar(k.output ?: k.label, t.fromMode)
            }
            KT.SPACE -> {
                listener.onSpace()
                if (pageType == PageType.NUM || pageType == PageType.SYM) setPage(PageType.LETTERS)
            }
            KT.RETURN -> listener.onReturn()
            KT.EMOJI -> listener.onEmoji()
            KT.SUGGEST -> {
                val i = if (sugWide) 1 else k.label.toInt()
                if ((sugTexts.getOrNull(i) ?: "").isNotEmpty()) listener.onSuggestion(i)
            }
            KT.MIC -> listener.onMic()
            KT.AI -> listener.onAi()
            KT.GLOBE -> if (!t.longFired) toggleLang()
            else -> {}
        }
        invalidate()
    }

    private fun commitChar(raw: String, fromMode: Boolean) {
        prior = null // the word changed – wait for the new prediction
        val up = raw.length == 1 && effLang == Lang.EN && pageType == PageType.LETTERS && shift != Shift.OFF
        listener.onText(if (up) raw.uppercase() else raw)
        if (shift == Shift.ON && pageType == PageType.LETTERS) shift = Shift.OFF
        if (fromMode || (raw == "'" && (pageType == PageType.NUM || pageType == PageType.SYM))) {
            setPage(PageType.LETTERS)
        }
        invalidate()
    }

    private fun tapShift() {
        val now = SystemClock.uptimeMillis()
        shift = when {
            shift == Shift.LOCK -> Shift.OFF
            now - lastShiftTap < 320L -> Shift.LOCK
            shift == Shift.OFF -> Shift.ON
            else -> Shift.OFF
        }
        lastShiftTap = if (shift == Shift.LOCK) 0L else now
    }

    private fun toggleLang() {
        lang = if (lang == Lang.EN) Lang.AR else Lang.EN
        listener.onLanguageChanged(lang)
        if (pageType == PageType.LETTERS || pageType == PageType.NUM || pageType == PageType.SYM) rebuild()
    }

    private fun enterTrackpad(t: Touch) {
        t.trackpad = true
        t.accX = 0f; t.accY = 0f
        trackpad = true
        for (o in touches.values.toList()) if (o !== t) touches.remove(o.id)
        vibrate()
        invalidate()
    }

    private fun scheduleLong(t: Touch, ms: Long) {
        handler.removeCallbacks(longRunnable)
        longTouch = t
        handler.postDelayed(longRunnable, ms)
    }

    private fun cancelLong(t: Touch) {
        if (longTouch === t) {
            handler.removeCallbacks(longRunnable); longTouch = null
        }
    }

    private fun onLongPress(t: Touch) {
        val k = t.key ?: return
        when (k.type) {
            KT.CHAR -> if (k.alts.size > 1) {
                openAlts(t); vibrate(); invalidate()
            }
            KT.SPACE -> enterTrackpad(t)
            KT.GLOBE -> {
                t.longFired = true; listener.onGlobeLongPress()
            }
            else -> {}
        }
    }

    // ---------- feedback ----------
    private fun feedback(k: Key) {
        vibrate()
        if (cfg.sound) {
            val fx = when (k.type) {
                KT.DELETE -> AudioManager.FX_KEYPRESS_DELETE
                KT.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                KT.RETURN -> AudioManager.FX_KEYPRESS_RETURN
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }
            audio.playSoundEffect(fx, -1f)
        }
    }

    private fun vibrate() {
        val effect = when (cfg.haptic) {
            1 -> VibrationEffect.EFFECT_TICK
            2 -> VibrationEffect.EFFECT_CLICK
            3 -> VibrationEffect.EFFECT_HEAVY_CLICK
            else -> return
        }
        try {
            vibrator?.vibrate(VibrationEffect.createPredefined(effect))
        } catch (_: Exception) {
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacksAndMessages(null)
    }
}
