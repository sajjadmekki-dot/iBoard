package com.iboard.keyboard

import android.content.Context
import android.content.SharedPreferences

/** iOS keyboard colours (light / dark). */
class KbTheme(val dark: Boolean) {
    val bg = if (dark) 0xFF2B2B2D.toInt() else 0xFFD1D4DA.toInt()
    val key = if (dark) 0xFF6C6C6E.toInt() else 0xFFFFFFFF.toInt()
    val fn = if (dark) 0xFF464648.toInt() else 0xFFABB0BA.toInt()
    val shadow = if (dark) 0xFF141414.toInt() else 0xFF898A8D.toInt()
    val text = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    val blue = if (dark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt()
    val icon = if (dark) 0xFFEBEBF0.toInt() else 0xFF3A3A3C.toInt()
    val subText = if (dark) 0x99EBEBF5.toInt() else 0x993C3C43.toInt()
}

object Prefs {
    const val SOUND = "sound"
    const val HAPTIC = "haptic"
    const val AUTOCAP = "autocap"
    const val DOUBLE_SPACE = "double_space"
    const val LANG = "lang"
    const val RECENT = "recent_emoji"

    fun get(c: Context): SharedPreferences = c.getSharedPreferences("iboard", Context.MODE_PRIVATE)
}
