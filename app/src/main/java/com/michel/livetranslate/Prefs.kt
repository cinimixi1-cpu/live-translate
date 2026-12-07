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

    /** Small on-device log so problems can be seen without a computer. */
    @Synchronized
    fun diag(c: Context, msg: String) {
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val old = sp(c).getString("diag", "") ?: ""
        val lines = (old.lines().filter { it.isNotBlank() } + "$time  $msg").takeLast(20)
        sp(c).edit().putString("diag", lines.joinToString("\n")).commit()
    }

    fun diagText(c: Context): String = sp(c).getString("diag", "") ?: ""

    @Synchronized
    fun clearDiag(c: Context) {
        sp(c).edit().putString("diag", "").commit()
    }

    fun mlReady(c: Context, lang: String): Boolean = sp(c).getBoolean("ml_$lang", false)
    fun setMlReady(c: Context, lang: String, v: Boolean) =
        sp(c).edit().putBoolean("ml_$lang", v).apply()
}
