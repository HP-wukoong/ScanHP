package vn.hp.scanhp

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(c: Context) { sp = c.getSharedPreferences("scanhp", Context.MODE_PRIVATE) }

    var autoCapture: Boolean
        get() = sp.getBoolean("auto", true)
        set(v) = sp.edit().putBoolean("auto", v).apply()
    var docFilter: String
        get() = sp.getString("docFilter", Filter.AUTO.name) ?: Filter.AUTO.name
        set(v) = sp.edit().putString("docFilter", v).apply()
    var paperFilter: String
        get() = sp.getString("paperFilter", Filter.ENHANCE.name) ?: Filter.ENHANCE.name
        set(v) = sp.edit().putString("paperFilter", v).apply()
    var cardFilter: String
        get() = sp.getString("cardFilter", Filter.ENHANCE.name) ?: Filter.ENHANCE.name
        set(v) = sp.edit().putString("cardFilter", v).apply()
    /** 0 = Cao, 1 = Vừa, 2 = Nhỏ */
    var pdfQuality: Int
        get() = sp.getInt("pdfQ", 0)
        set(v) = sp.edit().putInt("pdfQ", v).apply()
    /** "A4" hoặc "FIT" */
    var pageSize: String
        get() = sp.getString("pageSize", "A4") ?: "A4"
        set(v) = sp.edit().putString("pageSize", v).apply()
    var cardBorder: Boolean
        get() = sp.getBoolean("cardBorder", true)
        set(v) = sp.edit().putBoolean("cardBorder", v).apply()
    var confirmCrop: Boolean
        get() = sp.getBoolean("confirmCrop", false)
        set(v) = sp.edit().putBoolean("confirmCrop", v).apply()
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpd", 0L)
        set(v) = sp.edit().putLong("lastUpd", v).apply()

    var ghToken: String
        get() = sp.getString("ghToken", "") ?: ""
        set(v) = sp.edit().putString("ghToken", v.trim()).apply()
    var lastVersion: String
        get() = sp.getString("lastVersion", "") ?: ""
        set(v) = sp.edit().putString("lastVersion", v).apply()
    var pendingApk: String
        get() = sp.getString("pendingApk", "") ?: ""
        set(v) = sp.edit().putString("pendingApk", v).apply()
    fun sentAt(k: String): Long = sp.getLong("sent_$k", 0L)
    fun markSent(k: String) { sp.edit().putLong("sent_$k", System.currentTimeMillis()).apply() }

    fun filterFor(type: String): String = when (type) {
        Store.TYPE_CARD -> cardFilter
        Store.TYPE_PAPER -> paperFilter
        else -> docFilter
    }
}

enum class Filter(val label: String) {
    ORIGINAL("Gốc"),
    AUTO("Tự động"),
    MAGIC("Magic Color"),
    SHADOW("Bỏ bóng"),
    ENHANCE("Tăng nét màu"),
    GRAY("Xám"),
    BW("Trắng đen");

    companion object {
        fun of(s: String?): Filter = values().firstOrNull { it.name == s } ?: AUTO
    }
}
