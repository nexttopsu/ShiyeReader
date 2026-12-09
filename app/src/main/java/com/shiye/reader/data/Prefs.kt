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
    LARGE("大", 20f),

    /**
     * 特大：20 → 24sp 是 1.2 倍，正好跨过「大」还算正常阅读字号的那一档。
     * 行高在 readingStyle 里按字号的 1.7 倍算，所以这里只给字号，间距会自己跟上。
     */
    XLARGE("特大", 24f)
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
    private const val KEY_TAB_ROUTE = "last_tab_route"
    private const val HISTORY_MAX = 10

    /** 旧版本用下标记录上次的 tab：0 文章 / 1 数据库 */
    private const val LEGACY_TAB_DATABASES = "databases"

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

    /**
     * 上次停留的 tab（路由名）。早前存的是下标，1 表示数据库页 —— 底部导航加了「收藏」
     * 之后下标会整体位移（1 变成收藏页），所以旧数据要在读的时候翻译成路由，
     * 否则老用户升级后会莫名停在收藏页。
     */
    fun lastTabRoute(): String? {
        if (!::sp.isInitialized) return null
        sp.getString(KEY_TAB_ROUTE, null)?.takeIf { it.isNotBlank() }?.let { return it }
        return if (sp.getInt(KEY_TAB, 0) == 1) LEGACY_TAB_DATABASES else null
    }

    fun setLastTabRoute(route: String) {
        if (::sp.isInitialized) sp.edit().putString(KEY_TAB_ROUTE, route).apply()
    }
}
