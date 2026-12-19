package com.adblocker.app

import android.content.Context

/** إعدادات التطبيق المحفوظة. */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("ab", Context.MODE_PRIVATE)

    /** "ads" = حجب الإعلانات ، "fw" = جدار الحماية */
    fun mode(c: Context): String = sp(c).getString("mode", "ads") ?: "ads"
    fun setMode(c: Context, v: String) = sp(c).edit().putString("mode", v).apply()

    /** "black" = قطع الإنترنت عن المحددة ، "white" = السماح للمحددة فقط */
    fun fwType(c: Context): String = sp(c).getString("fwType", "black") ?: "black"
    fun setFwType(c: Context, v: String) = sp(c).edit().putString("fwType", v).apply()

    fun apps(c: Context): Set<String> = HashSet(sp(c).getStringSet("apps", emptySet()) ?: emptySet())
    fun setApps(c: Context, s: Set<String>) = sp(c).edit().putStringSet("apps", HashSet(s)).apply()

    fun lastUpdate(c: Context): Long = sp(c).getLong("lastUpdate", 0L)
    fun setLastUpdate(c: Context, t: Long) = sp(c).edit().putLong("lastUpdate", t).apply()
}
