package com.iboard.keyboard

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class SetupActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var prefs: SharedPreferences
    private var density = 1f
    private fun dp(v: Int) = (v * density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs.get(this)
        density = resources.displayMetrics.density
        build()
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun build() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(24), dp(20), dp(48))
        }
        val scroll = ScrollView(this).apply {
            fitsSystemWindows = true
            addView(root)
        }

        root.addView(TextView(this).apply {
            text = "iBoard"
            textSize = 30f
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "كيبورد بتصميم iPhone يدعم العربي والإنكليزي"
            textSize = 15f
            setPadding(0, dp(4), 0, dp(16))
        })

        status = TextView(this).apply { textSize = 15f; setPadding(0, 0, 0, dp(12)) }
        root.addView(status)

        root.addView(Button(this).apply {
            text = "١) تفعيل الكيبورد من الإعدادات"
            setOnClickListener { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        })
        root.addView(Button(this).apply {
            text = "٢) اختيار iBoard ككيبورد أساسي"
            setOnClickListener { getSystemService(InputMethodManager::class.java)?.showInputMethodPicker() }
        })
        root.addView(EditText(this).apply {
            hint = "اكتب هنا للتجربة… (التغييرات تطبّق مباشرة)"
            minLines = 2
        })

        // ---------------- الشكل ----------------
        root.addView(header("الشكل"))
        val modernNow = prefs.getString(Prefs.STYLE, "modern") != "classic"
        root.addView(radio(
            listOf("الحديث – مثل آيفونك (iOS 26)", "الكلاسيكي (iOS 18)"),
            if (modernNow) 0 else 1
        ) { i ->
            prefs.edit().putString(Prefs.STYLE, if (i == 0) "modern" else "classic")
                .putInt(Prefs.RADIUS, -1).apply()
            recreate()
        })

        root.addView(slider("ارتفاع الكيبورد", Prefs.HEIGHT, 70, 140, 100) { "$it%" })
        root.addView(slider("عرض الأزرار (المسافة بينها)", Prefs.GAP, 20, 100, 60) {
            "%.1f".format(it / 10f)
        })
        val defR = (KbConfig.defaultRadius(modernNow) * 10).toInt()
        root.addView(slider("استدارة حواف الأزرار", Prefs.RADIUS, 0, 160, defR, storedDefault = -1) {
            "%.1f".format(it / 10f)
        })
        root.addView(slider("حجم الحروف", Prefs.FONT, 70, 140, 100) { "$it%" })
        root.addView(slider("مكان الكيبورد (صعود / نزول)", Prefs.OFFSET, -40, 120, 0) {
            when {
                it > 0 -> "أعلى $it"
                it < 0 -> "أنزل ${-it}"
                else -> "الافتراضي"
            }
        })
        root.addView(note("يحرّك الكيبورد لفوك أو لجوه بدون ما يتغيّر حجم الأزرار. إذا نزّلته هواية يختفي صف 🌐 🎤."))

        // ---------------- الذكاء ----------------
        root.addView(header("الكتابة الذكية"))
        root.addView(switch("شريط الاقتراحات (مثل الآيفون)", Prefs.SUGGEST, true))
        root.addView(switch("التصحيح التلقائي", Prefs.AUTOCORRECT, true))
        root.addView(switch("دقة الضغط الذكية (مثل الآيفون)", Prefs.TOUCH_ASSIST, true))
        root.addView(note("يعرف الحرف اللي تقصده حتى لو ضغطت على الحافة أو بين حرفين، ويتعلم وين إصبعك يضغط عادةً."))
        root.addView(note("يتعلم كلماتك وأسلوبك ويقترح الكلمة الجاية. إذا صحّح كلمة وما تريدها اضغط حذف مرة وحدة ترجع كلمتك ويحفظها."))
        root.addView(Button(this).apply {
            text = "مسح الكلمات اللي تعلّمها"
            setOnClickListener {
                prefs.edit().putLong(Prefs.RESET_LEARN, System.currentTimeMillis()).apply()
                android.widget.Toast.makeText(this@SetupActivity, "تم المسح", android.widget.Toast.LENGTH_SHORT).show()
            }
        })

        // ---------------- الذكاء الاصطناعي ----------------
        root.addView(header("الذكاء الاصطناعي ✨"))
        root.addView(note("زر ✨ أسفل الكيبورد: تصحيح، رسمي، ودّي، اختصار، توسيع، إيموجي، ترجمة، عراقي، فصحى، «اكتب لي» (تكتب طلبك ويكتب الرسالة)، «رد على المنسوخ» (تنسخ رسالة وصلتك ويكتب الرد)، و«اسأل»."))
        root.addView(switch("إظهار زر الذكاء ✨", Prefs.AI_BUTTON, true))
        val provider = prefs.getString(Prefs.AI_PROVIDER, AiClient.GEMINI) ?: AiClient.GEMINI
        root.addView(radio(
            listOf("Google Gemini (مجاني)", "Claude (Anthropic – مدفوع)"),
            if (provider == AiClient.CLAUDE) 1 else 0
        ) { i ->
            prefs.edit().putString(Prefs.AI_PROVIDER, if (i == 1) AiClient.CLAUDE else AiClient.GEMINI)
                .putString(Prefs.AI_MODEL, "").apply()
            recreate()
        })
        root.addView(Button(this).apply {
            text = if (provider == AiClient.CLAUDE) "احصل على مفتاح Claude" else "احصل على مفتاح Gemini مجاني"
            setOnClickListener {
                val url = if (provider == AiClient.CLAUDE) "https://console.anthropic.com/settings/keys"
                else "https://aistudio.google.com/apikey"
                try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } catch (_: Exception) {}
            }
        })
        root.addView(textInput("الصق المفتاح هنا (API key)", Prefs.AI_KEY, secret = true))
        root.addView(textInput("الموديل (اتركه فارغ = ${AiClient.defaultModel(provider)})", Prefs.AI_MODEL, secret = false))
        root.addView(Button(this).apply {
            text = "جرّب الاتصال"
            setOnClickListener { btn ->
                (btn as Button).text = "جاري التجربة…"
                Thread {
                    val msg = try {
                        "✅ يشتغل: " + AiClient.complete(prefs, "Reply with exactly: تمام", "test")
                    } catch (e: Exception) {
                        "❌ " + (e.message ?: "خطأ")
                    }
                    runOnUiThread {
                        btn.text = "جرّب الاتصال"
                        android.widget.Toast.makeText(this@SetupActivity, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
        })
        root.addView(note("🔒 الكلام ما ينرسل لأي مكان إلا من تضغط زر بلوحة ✨، ويروح بس للخدمة اللي اخترتها. المفتاح محفوظ على موبايلك بس."))

        // ---------------- الحروف المنبثقة ----------------
        root.addView(header("الحروف المنبثقة"))
        root.addView(switch("إظهار فقاعة الحرف عند الضغط", Prefs.POPUP, true))
        root.addView(slider("سرعة ظهور الحروف الإضافية (ضغطة مطولة)", Prefs.LONGPRESS, 150, 800, 450) {
            "$it ms"
        })
        root.addView(note("أقل رقم = أسرع. إذا تطلع حروف مثل أ إ بالغلط وانت تكتب، كبّر الرقم."))

        // ---------------- اللمس والصوت ----------------
        root.addView(header("الاهتزاز والصوت"))
        root.addView(radio(
            listOf("بدون اهتزاز", "خفيف (مثل الآيفون)", "متوسط", "قوي"),
            prefs.getInt(Prefs.HAPTIC_LEVEL, 1)
        ) { i -> prefs.edit().putInt(Prefs.HAPTIC_LEVEL, i).apply() })
        root.addView(switch("صوت النقر", Prefs.SOUND, true))

        // ---------------- الكتابة ----------------
        root.addView(header("الكتابة"))
        root.addView(switch("حرف كبير تلقائي بأول الجملة", Prefs.AUTOCAP, true))
        root.addView(switch("مسافتين = نقطة", Prefs.DOUBLE_SPACE, true))
        root.addView(switch("إظهار زر المايك 🎤", Prefs.MIC, true))
        root.addView(switch("يبقى الكيبورد ظاهر من ترجع للتطبيق", Prefs.KEEP_OPEN, true))

        root.addView(Button(this).apply {
            text = "إرجاع الإعدادات الافتراضية"
            setOnClickListener {
                val e = prefs.edit()
                Prefs.ALL_SETTINGS.forEach { e.remove(it) }
                e.apply()
                recreate()
            }
        })

        root.addView(note(
            """
طريقة الاستخدام:
• 🌐 تبديل عربي / English (ضغطة مطولة = اختيار كيبورد آخر)
• ⇧ ضغطتين سريعتين = Caps Lock
• اضغط مطولاً على المسافة واسحب = تحريك المؤشر
• زر التشكيل جنب المسافة: ضغطة = تنوين، مطولاً = كل الحركات
• ضغطة مطولة على الحروف = حروف إضافية:
   ا ← أ إ آ   |   ي ← ئ ى   |   ء ← ئ ؤ أ إ   |   ل ← لا
   ك ← گ   ج ← چ   ب ← پ   ف ← ڤ   ز ← ژ
• اسحب من 123 إلى رمز واترك = يكتبه ويرجع للحروف
• مطولاً على حذف = يحذف حرف حرف ثم كلمة كلمة
            """.trimIndent()
        ))

        setContentView(scroll)
    }

    private fun textInput(hint: String, key: String, secret: Boolean) = EditText(this).apply {
        this.hint = hint
        setText(prefs.getString(key, "") ?: "")
        isSingleLine = true
        textSize = 15f
        inputType = if (secret) android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        else android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        textDirection = View.TEXT_DIRECTION_LTR
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                prefs.edit().putString(key, s?.toString()?.trim() ?: "").apply()
            }
        })
    }

    private fun header(t: String) = TextView(this).apply {
        text = t
        textSize = 19f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(26), 0, dp(6))
    }

    private fun note(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        alpha = 0.7f
        setPadding(0, dp(4), 0, dp(8))
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun switch(label: String, key: String, def: Boolean) = Switch(this).apply {
        text = label
        textSize = 16f
        isChecked = prefs.getBoolean(key, def)
        setPadding(0, dp(10), 0, dp(10))
        setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply() }
    }

    /** A labelled SeekBar that writes an Int pref live while dragging. */
    private fun slider(
        label: String, key: String, min: Int, max: Int, def: Int,
        storedDefault: Int = def, fmt: (Int) -> String
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        val title = TextView(this).apply { textSize = 16f }
        val stored = prefs.getInt(key, storedDefault)
        val start = (if (stored == storedDefault) def else stored).coerceIn(min, max)
        title.text = "$label: ${fmt(start)}"
        val bar = SeekBar(this).apply {
            this.min = min
            this.max = max
            progress = start
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, value: Int, fromUser: Boolean) {
                    title.text = "$label: ${fmt(value)}"
                    if (fromUser) prefs.edit().putInt(key, value).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        box.addView(title)
        box.addView(bar)
        return box
    }

    private fun radio(options: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val g = RadioGroup(this)
        options.forEachIndexed { i, o ->
            g.addView(RadioButton(this).apply {
                id = View.generateViewId()
                text = o
                textSize = 16f
                isChecked = i == selected
                setPadding(dp(6), dp(8), dp(6), dp(8))
                setOnClickListener { onPick(i) }
            })
        }
        return g
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateStatus()
    }

    private fun updateStatus() {
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        val selected = current.startsWith("$packageName/")
        status.text = when {
            selected -> "✅ الكيبورد مفعّل ومختار — جرّبه بالأسفل"
            enabled -> "☑️ مفعّل — باقي تختاره (الخطوة ٢)"
            else -> "⚠️ غير مفعّل بعد (الخطوة ١)"
        }
    }
}
