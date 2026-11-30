package com.iboard.keyboard

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class SetupActivity : Activity() {

    private lateinit var status: TextView

    @Suppress("UseSwitchCompatOrMaterialCode")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs.get(this)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(24), dp(20), dp(32))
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
            setOnClickListener {
                getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
            }
        })
        root.addView(EditText(this).apply {
            hint = "اكتب هنا للتجربة…"
            minLines = 2
        })

        fun sw(label: String, key: String) = Switch(this).apply {
            text = label
            textSize = 16f
            isChecked = prefs.getBoolean(key, true)
            setPadding(0, dp(12), 0, dp(12))
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(key, checked).apply() }
        }
        root.addView(TextView(this).apply {
            text = "الإعدادات"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(20), 0, dp(4))
        })
        root.addView(sw("صوت النقر", Prefs.SOUND))
        root.addView(sw("الاهتزاز عند الكتابة", Prefs.HAPTIC))
        root.addView(sw("حرف كبير تلقائي بأول الجملة", Prefs.AUTOCAP))
        root.addView(sw("مسافتين = نقطة", Prefs.DOUBLE_SPACE))

        root.addView(TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(20), 0, 0)
            text = """
طريقة الاستخدام:
• 🌐 الكرة الأرضية: تبديل عربي / English (ضغطة مطولة = اختيار كيبورد آخر)
• ⇧ ضغطتين سريعتين = Caps Lock
• اضغط مطولاً على المسافة واسحب = تحريك المؤشر (Trackpad)
• ضغطة مطولة على الحروف = حروف إضافية:
   ا ← أ إ آ   |   ي ← ئ ى   |   ه ← ة   |   ل ← لا
   ك ← گ   ج ← چ   ب ← پ   ف ← ڤ
   ذ ← التشكيل (َ ُ ِ ّ ْ ً ٌ ٍ)
• ضغطة مطولة على أرقام العربي = الأرقام الإنكليزية
• اسحب من 123 إلى رمز واترك = يكتبه ويرجع للحروف
• مسافتين بسرعة = نقطة ومسافة
• مطولاً على حذف = يحذف حرف حرف ثم كلمة كلمة
            """.trimIndent()
        })

        setContentView(scroll)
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
