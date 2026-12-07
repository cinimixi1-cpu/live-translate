package com.michel.livetranslate

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun lang(c: Context): String = sp(c).getString("lang", "en") ?: "en"
    fun setLang(c: Context, v: String) = sp(c).edit().putString("lang", v).apply()

    /** Subtitle text size in sp. */
    fun size(c: Context): Int = sp(c).getInt("size", 20)
    fun setSize(c: Context, v: Int) = sp(c).edit().putInt("size", v).apply()

    /** 0 = bottom, 1 = middle, 2 = top */
    fun pos(c: Context): Int = sp(c).getInt("pos", 0)
    fun setPos(c: Context, v: Int) = sp(c).edit().putInt("pos", v).apply()

    fun mlReady(c: Context, lang: String): Boolean = sp(c).getBoolean("ml_$lang", false)
    fun setMlReady(c: Context, lang: String, v: Boolean) =
        sp(c).edit().putBoolean("ml_$lang", v).apply()
}
