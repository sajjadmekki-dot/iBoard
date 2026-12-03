package com.iboard.keyboard

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/** ✨ AI panel: pick an action → see the result → replace / insert / copy / retry. */
@SuppressLint("ViewConstructor")
class AiView(context: Context, private val host: Host) : LinearLayout(context) {

    class AiSource(val text: String, val selection: Boolean, val insert: Boolean)

    interface Host {
        fun aiSource(action: AiAction): AiSource?
        fun aiApply(src: AiSource, result: String)
        fun aiClose()
        fun aiOpenSettings()
    }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private val prefs = Prefs.get(context)
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var reqId = 0
    private var theme = KbTheme(false, true)

    private val header = LinearLayout(context)
    private val abc = TextView(context)
    private val title = TextView(context)
    private val body = FrameLayout(context)
    private val grid = LinearLayout(context)
    private val resultBox = LinearLayout(context)
    private val progress = ProgressBar(context)
    private val resultScroll = ScrollView(context)
    private val resultText = TextView(context)
    private val buttons = LinearLayout(context)
    private val chips = ArrayList<TextView>()
    private val btnApply = TextView(context)
    private val btnCopy = TextView(context)
    private val btnRetry = TextView(context)
    private val btnBack = TextView(context)
    private val btnSettings = TextView(context)

    private var lastAction: AiAction? = null
    private var lastSource: AiSource? = null
    private var lastResult: String? = null

    init {
        orientation = VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL

        // header
        header.orientation = HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.layoutDirection = View.LAYOUT_DIRECTION_LTR
        abc.text = "ABC"
        abc.textSize = 15f
        abc.gravity = Gravity.CENTER
        abc.setPadding(dp(16f), 0, dp(16f), 0)
        abc.setOnClickListener { reqId++; host.aiClose() }
        title.text = "✨ الذكاء"
        title.textSize = 16f
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        title.gravity = Gravity.CENTER
        header.addView(abc, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        header.addView(title, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        header.addView(View(context), LayoutParams(dp(64f), 1))
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)))

        // action grid (3 per row)
        grid.orientation = VERTICAL
        grid.setPadding(dp(6f), 0, dp(6f), dp(4f))
        val actions = AiAction.values()
        var i = 0
        while (i < actions.size) {
            val row = LinearLayout(context)
            row.orientation = HORIZONTAL
            for (j in 0 until 3) {
                val a = actions.getOrNull(i + j)
                val tv = TextView(context)
                if (a != null) {
                    tv.text = "${a.emoji}  ${a.label}"
                    tv.textSize = 14.5f
                    tv.gravity = Gravity.CENTER
                    tv.maxLines = 1
                    tv.setOnClickListener { run(a, null) }
                    chips.add(tv)
                }
                val lp = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                lp.setMargins(dp(4f), dp(4f), dp(4f), dp(4f))
                row.addView(tv, lp)
            }
            grid.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            i += 3
        }
        body.addView(grid, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // result screen
        resultBox.orientation = VERTICAL
        resultBox.visibility = View.GONE
        resultText.textSize = 16f
        resultText.setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        resultText.setLineSpacing(0f, 1.15f)
        resultText.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        resultScroll.addView(resultText)
        val pLp = LayoutParams(dp(28f), dp(28f))
        pLp.gravity = Gravity.CENTER_HORIZONTAL
        resultBox.addView(progress, pLp)
        resultBox.addView(resultScroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        buttons.orientation = HORIZONTAL
        buttons.setPadding(dp(6f), 0, dp(6f), dp(6f))
        for ((b, label) in listOf(btnApply to "استبدال", btnSettings to "الإعدادات", btnCopy to "نسخ", btnRetry to "إعادة", btnBack to "رجوع")) {
            b.text = label
            b.textSize = 15f
            b.gravity = Gravity.CENTER
            val lp = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            lp.setMargins(dp(4f), dp(2f), dp(4f), dp(2f))
            buttons.addView(b, lp)
        }
        resultBox.addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, dp(48f)))
        body.addView(resultBox, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        btnApply.setOnClickListener {
            val s = lastSource
            val r = lastResult
            if (s != null && r != null) host.aiApply(s, r)
        }
        btnCopy.setOnClickListener {
            val r = lastResult ?: return@setOnClickListener
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("iBoard", r))
            btnCopy.text = "✓ انسخ"
        }
        btnRetry.setOnClickListener { lastAction?.let { run(it, lastSource) } }
        btnBack.setOnClickListener { reqId++; showGrid() }
        btnSettings.setOnClickListener { host.aiOpenSettings() }

        setStyle(false, true)
    }

    fun open() {
        reqId++
        showGrid()
    }

    fun setStyle(dark: Boolean, modern: Boolean) {
        theme = KbTheme(dark, modern)
        val r = if (modern) 26f * density else 0f
        background = GradientDrawable().apply {
            setColor(theme.bg)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        abc.setTextColor(theme.text)
        title.setTextColor(theme.text)
        resultText.setTextColor(theme.text)
        for (c in chips) {
            c.setTextColor(theme.text)
            c.background = pill(theme.key)
        }
        for (b in listOf(btnCopy, btnRetry, btnBack, btnSettings)) {
            b.setTextColor(theme.text)
            b.background = pill(theme.key)
        }
        btnApply.setTextColor(Color.WHITE)
        btnApply.background = pill(theme.blue)
    }

    private fun pill(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = 12f * density
    }

    private fun showGrid() {
        grid.visibility = View.VISIBLE
        resultBox.visibility = View.GONE
        title.text = "✨ الذكاء"
    }

    private fun showResult(text: String, loading: Boolean, ok: Boolean, needSettings: Boolean = false) {
        grid.visibility = View.GONE
        resultBox.visibility = View.VISIBLE
        progress.visibility = if (loading) View.VISIBLE else View.GONE
        resultText.text = text
        resultScroll.scrollTo(0, 0)
        btnApply.visibility = if (ok) View.VISIBLE else View.GONE
        btnCopy.visibility = if (ok) View.VISIBLE else View.GONE
        btnRetry.visibility = if (!loading && lastAction != null && !needSettings) View.VISIBLE else View.GONE
        btnSettings.visibility = if (needSettings) View.VISIBLE else View.GONE
        btnCopy.text = "نسخ"
        btnApply.text = if (lastSource?.insert == true) "إدراج" else "استبدال"
    }

    private fun run(a: AiAction, reuse: AiSource?) {
        title.text = "${a.emoji} ${a.label}"
        lastAction = a
        lastResult = null
        if ((prefs.getString(Prefs.AI_KEY, "") ?: "").isBlank()) {
            showResult(
                "حتى يشتغل الذكاء، تحتاج مفتاح مجاني من Google (دقيقة وحدة):\n\n" +
                    "افتح إعدادات iBoard ← قسم «الذكاء الاصطناعي» ← «احصل على مفتاح مجاني» ← انسخ المفتاح والصقه.",
                loading = false, ok = false, needSettings = true
            )
            return
        }
        val src = reuse ?: host.aiSource(a)
        if (src == null) {
            showResult(
                when (a) {
                    AiAction.REPLY -> "انسخ الرسالة اللي وصلتك أول، بعدين ارجع واضغط «💬 رد على المنسوخ»."
                    AiAction.COMPOSE -> "اكتب بالخانة شنو تريد، مثلاً:\n«رسالة اعتذار لصديقي لأن تأخرت»\nوبعدين اضغط «✨ اكتب لي»."
                    AiAction.ASK -> "اكتب سؤالك بالخانة، وبعدين اضغط «🤖 اسأل»."
                    else -> "اكتب شي بالخانة أول (أو حدّد جزء من الكلام)، وبعدين اختار."
                }, loading = false, ok = false
            )
            return
        }
        lastSource = src
        showResult("جاري التفكير…", loading = true, ok = false)
        val id = ++reqId
        exec.execute {
            var result: String? = null
            var error: String? = null
            try {
                result = AiClient.complete(prefs, a.task, src.text)
            } catch (e: Exception) {
                error = e.message ?: "تأكد من الإنترنت"
            }
            main.post {
                if (id != reqId) return@post
                if (result != null) {
                    lastResult = result
                    showResult(result, loading = false, ok = true)
                } else {
                    showResult("ما زبطت 😕\n$error", loading = false, ok = false)
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        reqId++
    }
}
