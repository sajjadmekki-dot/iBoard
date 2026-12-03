package com.iboard.keyboard

import android.content.Context
import android.content.SharedPreferences

private fun c(v: Long) = v.toInt()

/** iOS keyboard colours. modern = iOS 26 look (rounded panel, all-white keys); classic = iOS 18. */
class KbTheme(val dark: Boolean, val modern: Boolean) {
    val bg = when {
        modern && dark -> c(0xFF252528)
        modern -> c(0xFFDFE0E5)
        dark -> c(0xFF2B2B2D)
        else -> c(0xFFD1D4DA)
    }
    val key = when {
        dark && modern -> c(0xFF4E4E52)
        dark -> c(0xFF6C6C6E)
        else -> c(0xFFFFFFFF)
    }
    val fn = when {
        modern -> key
        dark -> c(0xFF464648)
        else -> c(0xFFABB0BA)
    }
    val keyPressed = when {
        modern && dark -> c(0xFF77777C)
        modern -> c(0xFFB4B8C0)
        else -> fn
    }
    val fnPressed = if (modern) keyPressed else key
    val shadow = when {
        modern && dark -> c(0x40000000)
        modern -> c(0x22000000)
        dark -> c(0xFF141414)
        else -> c(0xFF898A8D)
    }
    val edge = if (dark) c(0x30FFFFFF) else c(0xC0FFFFFF)
    val balloonEdge = if (dark) c(0x30000000) else c(0x26000000)
    val text = if (dark) c(0xFFFFFFFF) else c(0xFF000000)
    val blue = if (dark) c(0xFF0A84FF) else c(0xFF007AFF)
    val icon = if (dark) c(0xFFEBEBF0) else c(0xFF1C1C1E)
    val subText = if (dark) c(0x99EBEBF5) else c(0x993C3C43)
}

object Prefs {
    const val STYLE = "style"            // "modern" | "classic"
    const val HEIGHT = "height_pct"      // 70..140
    const val GAP = "gap_x10"            // 20..100  (dp * 10)
    const val RADIUS = "radius_x10"      // 0..160 (dp * 10), -1 = style default
    const val FONT = "font_pct"          // 70..140
    const val POPUP = "popup"
    const val LONGPRESS = "longpress_ms" // 150..700
    const val HAPTIC_LEVEL = "haptic_level" // 0 off, 1 light, 2 medium, 3 strong
    const val SOUND = "sound"
    const val MIC = "show_mic"
    const val AUTOCAP = "autocap"
    const val DOUBLE_SPACE = "double_space"
    const val SUGGEST = "suggest"
    const val AUTOCORRECT = "autocorrect"
    const val RESET_LEARN = "reset_learn"
    const val KEEP_OPEN = "keep_open"
    const val TOUCH_ASSIST = "touch_assist"
    const val OFFSET = "offset_dp"           // -40..120: move keyboard down/up without resizing keys
    const val AI_BUTTON = "ai_button"
    const val AI_PROVIDER = "ai_provider"
    const val AI_KEY = "ai_key"
    const val AI_MODEL = "ai_model"
    const val BIAS_X = "touch_bias_x"
    const val BIAS_Y = "touch_bias_y"
    const val LANG = "lang"
    const val RECENT = "recent_emoji"

    val ALL_SETTINGS = listOf(STYLE, HEIGHT, GAP, RADIUS, FONT, POPUP, LONGPRESS, HAPTIC_LEVEL, SOUND, MIC, AUTOCAP, DOUBLE_SPACE, SUGGEST, AUTOCORRECT, KEEP_OPEN, TOUCH_ASSIST, OFFSET, AI_BUTTON)

    fun get(c: Context): SharedPreferences = c.getSharedPreferences("iboard", Context.MODE_PRIVATE)
}

class KbConfig(
    val modern: Boolean,
    val heightPct: Int,
    val gapDp: Float,
    val radiusDp: Float,
    val fontPct: Int,
    val popup: Boolean,
    val longPressMs: Long,
    val haptic: Int,
    val sound: Boolean,
    val showMic: Boolean,
    val suggest: Boolean = true,
    val touchAssist: Boolean = true,
    val offsetDp: Int = 0,
    val showAi: Boolean = true
) {
    companion object {
        fun defaultRadius(modern: Boolean) = if (modern) 8.5f else 5.5f

        fun load(p: SharedPreferences): KbConfig {
            val modern = p.getString(Prefs.STYLE, "modern") != "classic"
            val r = p.getInt(Prefs.RADIUS, -1)
            return KbConfig(
                modern = modern,
                heightPct = p.getInt(Prefs.HEIGHT, 100).coerceIn(60, 160),
                gapDp = p.getInt(Prefs.GAP, 60) / 10f,
                radiusDp = if (r < 0) defaultRadius(modern) else r / 10f,
                fontPct = p.getInt(Prefs.FONT, 100).coerceIn(60, 160),
                popup = p.getBoolean(Prefs.POPUP, true),
                longPressMs = p.getInt(Prefs.LONGPRESS, 450).toLong(),
                haptic = p.getInt(Prefs.HAPTIC_LEVEL, 1),
                sound = p.getBoolean(Prefs.SOUND, true),
                showMic = p.getBoolean(Prefs.MIC, true),
                suggest = p.getBoolean(Prefs.SUGGEST, true),
                touchAssist = p.getBoolean(Prefs.TOUCH_ASSIST, true),
                offsetDp = p.getInt(Prefs.OFFSET, 0).coerceIn(-40, 140),
                showAi = p.getBoolean(Prefs.AI_BUTTON, true)
            )
        }
    }
}
