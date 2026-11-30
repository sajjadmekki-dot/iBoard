package com.iboard.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.TextView

/** iOS-like emoji panel: grid + category bar (ABC · categories · delete). */
@SuppressLint("ViewConstructor")
class EmojiView(
    context: Context,
    private val l: Listener,
    private val prefs: SharedPreferences
) : LinearLayout(context) {

    interface Listener {
        fun onEmojiText(s: String)
        fun onEmojiDelete()
        fun onEmojiClose()
    }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()

    private var theme = KbTheme(false, true)
    private val handler = Handler(Looper.getMainLooper())
    private val title = TextView(context)
    private val grid = GridView(context)
    private val adapter = EmojiAdapter()
    private val bar = LinearLayout(context)
    private val tabs = ArrayList<TextView>()
    private val abc = TextView(context)
    private val del = TextView(context)
    private var current = 1

    private val repeat = object : Runnable {
        override fun run() {
            l.onEmojiDelete()
            handler.postDelayed(this, 70L)
        }
    }

    init {
        orientation = VERTICAL

        title.setPadding(dp(14f), dp(8f), dp(14f), dp(2f))
        title.textSize = 12f
        title.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        addView(title, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = dp(46f)
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.selector = ColorDrawable(Color.TRANSPARENT)
        grid.isVerticalScrollBarEnabled = false
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ ->
            val e = adapter.items[pos]
            l.onEmojiText(e)
            addRecent(e)
        }
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        bar.orientation = HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(44f)))

        abc.text = "ABC"
        abc.textSize = 15f
        abc.gravity = Gravity.CENTER
        abc.setPadding(dp(14f), 0, dp(10f), 0)
        abc.setOnClickListener { l.onEmojiClose() }
        bar.addView(abc, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))

        EmojiData.categories.forEachIndexed { i, cat ->
            val tv = TextView(context)
            tv.text = cat.icon
            tv.textSize = 17f
            tv.gravity = Gravity.CENTER
            tv.setOnClickListener { select(i) }
            tabs.add(tv)
            bar.addView(tv, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }

        del.text = "⌫"
        del.textSize = 21f
        del.gravity = Gravity.CENTER
        del.setPadding(dp(10f), 0, dp(14f), 0)
        del.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    l.onEmojiDelete()
                    handler.postDelayed(repeat, 420L)
                    v.alpha = 0.5f
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(repeat)
                    v.alpha = 1f
                }
            }
            true
        }
        bar.addView(del, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))

        setStyle(false, true)
    }

    fun setStyle(dark: Boolean, modern: Boolean) {
        theme = KbTheme(dark, modern)
        val r = if (modern) 26f * density else 0f
        background = GradientDrawable().apply {
            setColor(theme.bg)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        title.setTextColor(theme.subText)
        abc.setTextColor(theme.text)
        del.setTextColor(theme.text)
    }

    fun open() {
        select(if (recents().isEmpty()) 1 else 0)
    }

    private fun select(i: Int) {
        current = i
        adapter.items = if (i == 0) recents() else EmojiData.categories[i].items
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
        title.text = EmojiData.categories[i].name
        tabs.forEachIndexed { idx, tv -> tv.alpha = if (idx == i) 1f else 0.45f }
    }

    private fun recents(): List<String> =
        (prefs.getString(Prefs.RECENT, "") ?: "").split(" ").filter { it.isNotEmpty() }

    private fun addRecent(e: String) {
        val list = ArrayList(recents())
        list.remove(e)
        list.add(0, e)
        while (list.size > 40) list.removeAt(list.size - 1)
        prefs.edit().putString(Prefs.RECENT, list.joinToString(" ")).apply()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacksAndMessages(null)
    }

    private inner class EmojiAdapter : BaseAdapter() {
        var items: List<String> = emptyList()
        override fun getCount() = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val tv = (convertView as? TextView) ?: TextView(context).apply {
                textSize = 30f
                gravity = Gravity.CENTER
                layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, dp(50f))
            }
            tv.text = items[position]
            return tv
        }
    }
}
