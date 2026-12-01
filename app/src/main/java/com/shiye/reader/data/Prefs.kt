package com.shiye.reader.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

enum class FontScale(val label: String, val detailSp: Float) {
    SMALL("小", 15f),
    MEDIUM("中", 17f),
    LARGE("大", 20f)
}

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色")
}

data class AppSettings(
    val fontScale: FontScale = FontScale.MEDIUM,
    val themeMode: ThemeMode = ThemeMode.SYSTEM
)

/** 轻量偏好存储：字号、主题、搜索历史、上次停留的 tab */
object Prefs {

    private const val FILE = "shiye_prefs"
    private const val KEY_FONT = "font_scale"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_HISTORY = "search_history"
    private const val KEY_TAB = "last_tab"
    private const val HISTORY_MAX = 10

    private lateinit var sp: SharedPreferences

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history: StateFlow<List<String>> = _history.asStateFlow()

    fun init(context: Context) {
        if (::sp.isInitialized) return
        sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        _settings.value = AppSettings(
            fontScale = runCatching { FontScale.valueOf(sp.getString(KEY_FONT, FontScale.MEDIUM.name)!!) }
                .getOrDefault(FontScale.MEDIUM),
            themeMode = runCatching { ThemeMode.valueOf(sp.getString(KEY_THEME, ThemeMode.SYSTEM.name)!!) }
                .getOrDefault(ThemeMode.SYSTEM)
        )
        _history.value = readHistory()
    }

    fun setFontScale(scale: FontScale) {
        sp.edit().putString(KEY_FONT, scale.name).apply()
        _settings.value = _settings.value.copy(fontScale = scale)
    }

    fun setThemeMode(mode: ThemeMode) {
        sp.edit().putString(KEY_THEME, mode.name).apply()
        _settings.value = _settings.value.copy(themeMode = mode)
    }

    fun addHistory(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val next = (listOf(q) + _history.value.filterNot { it.equals(q, ignoreCase = true) }).take(HISTORY_MAX)
        _history.value = next
        writeHistory(next)
    }

    fun removeHistory(query: String) {
        val next = _history.value.filterNot { it == query }
        _history.value = next
        writeHistory(next)
    }

    fun clearHistory() {
        _history.value = emptyList()
        writeHistory(emptyList())
    }

    private fun readHistory(): List<String> = runCatching {
        val raw = sp.getString(KEY_HISTORY, null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }.getOrDefault(emptyList())

    private fun writeHistory(list: List<String>) {
        sp.edit().putString(KEY_HISTORY, JSONArray(list).toString()).apply()
    }

    fun lastTab(): Int = if (::sp.isInitialized) sp.getInt(KEY_TAB, 0) else 0

    fun setLastTab(index: Int) {
        if (::sp.isInitialized) sp.edit().putInt(KEY_TAB, index).apply()
    }
}
