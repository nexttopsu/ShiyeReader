package com.shiye.reader.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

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

/**
 * 正文解析方式。
 *
 * 真实采集数据的分段信息经常是残缺的：同一段正文，有的站用 `<p>`，有的用 `<br>`，
 * 有的干脆整篇没有换行。所以这里不追求「一种规则通吃」，而是给两套策略：
 *
 * - [STRUCTURED]：按 HTML 结构 / 空行分段，保留标题层级、列表、图片、加粗。默认值，
 *   观感最好，但遇到「按宽度硬折行」的正文时只能保守地不切（否则会把句子劈开）。
 * - [SENTENCE]：先剥掉所有标签得到纯净文本，换行符一律当分段，再把每行按句末标点
 *   逐句切开。规则确定、不看运气 —— 任何文章都不会再粘成一坨，代价是丢掉图片和样式，
 *   且段落很短（一句一段）。
 */
enum class ParseMode(val label: String, val summary: String) {
    STRUCTURED("智能分段（默认）", "按 HTML 结构分段，保留标题、图片、加粗"),
    SENTENCE("逐句分段", "去掉标签取纯文本，换行即分段，再按句号、省略号等逐句切开")
}

data class AppSettings(
    val fontScale: FontScale = FontScale.MEDIUM,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val parseMode: ParseMode = ParseMode.STRUCTURED
)

/**
 * 上次读到哪儿。
 *
 * 存的是「LazyColumn 首个可见项下标 + 项内偏移（px）+ 当时列表的总项数」：
 * 下标是这一版正文分段顺序下的稳定坐标，不需要把整篇正文的字符位置算出来。
 * [total] 是为了分辨「这次的分段和上次不一样」—— 切过解析方式、或文章被重新采集过，
 * 条目数就对不上，此时按下标等比换算（见 `resumeAt`），不至于把人扔回页首。
 */
data class ReadingPosition(val index: Int, val offset: Int, val total: Int)

/**
 * 「最近阅读」的一条记录：只看 id 和时间，不关心读到了哪儿。
 *
 * 和 [ReadingPosition] 分开存是有意的：位置只在「真的滚动过」时才有意义（停在页首会
 * 被清掉），而最近阅读要的是「打开过」这件事本身 —— 点进详情页就记一条，哪怕一个字没读。
 * 两者混在一起，滑回页首清位置时会把这条历史一起删掉。
 */
data class RecentRead(val articleId: Long, val at: Long)

/**
 * 把一次「打开」插进最近阅读：同一篇先摘掉再插到头部（所以永远只有一条），
 * 超出 [max] 从尾部淘汰 —— 尾部就是最早打开的。
 *
 * 抽成纯函数是为了能单测：上限、去重、顺序这三件事出错了界面上很难看出来
 * （列表看起来「就是少了一篇」），但用户会真的找不到昨天读的那篇。
 */
internal fun addRecent(
    list: MutableList<RecentRead>,
    articleId: Long,
    at: Long,
    max: Int
) {
    list.removeAll { it.articleId == articleId }
    list.add(0, RecentRead(articleId, at))
    if (list.size > max) {
        list.subList(max, list.size).clear()
    }
}



/** 轻量偏好存储：字号、主题、搜索历史、上次停留的 tab、每篇文章读到哪儿 */
object Prefs {

    private const val FILE = "shiye_prefs"
    private const val KEY_FONT = "font_scale"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_PARSE = "parse_mode"
    private const val KEY_HISTORY = "search_history"
    private const val KEY_TAB = "last_tab"
    private const val KEY_TAB_ROUTE = "last_tab_route"
    private const val KEY_POSITIONS = "reading_positions"
    private const val KEY_RECENT = "recent_reads"
    private const val HISTORY_MAX = 10

    /** 最近阅读最多留这么多篇，多了从尾部淘汰（尾部就是最早打开的） */
    private const val RECENT_MAX = 50

    /**
     * 最多记这么多篇的阅读位置。按「最近读过」淘汰：一直只读新文章的用户，
     * 老位置留着也没人会回去，但 key 会无限长下去，SharedPreferences 里那串 JSON
     * 每次写盘都得整包重写。
     */
    private const val POSITIONS_MAX = 200

    /** 旧版本用下标记录上次的 tab：0 文章 / 1 数据库 */
    private const val LEGACY_TAB_DATABASES = "databases"

    private lateinit var sp: SharedPreferences

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history: StateFlow<List<String>> = _history.asStateFlow()

    /**
     * 阅读位置。key 是「库 id + 文章 id」—— 文章 id 只在各自的库文件里唯一，
     * 换库之后同一个 id 往往是另一篇文章，只用 id 会跳到别人的阅读位置。
     * 用 LinkedHashMap 的插入顺序当「最近读过」的顺序，淘汰时从头删。
     */
    private val positions = LinkedHashMap<String, ReadingPosition>()
    private var positionsLoaded = false

    /**
     * 最近阅读：库 id → 按「最近打开」排好的文章列表（头部最新）。
     *
     * 每个库各存一份：文章 id 只在各自的库文件里唯一，混在一起会把 A 库的 id
     * 当成 B 库的某篇文章。dbId 为空（还没导入库）时用空串当 key。
     */
    private val recentByDb = LinkedHashMap<String, MutableList<RecentRead>>()
    private var recentLoaded = false

    /**
     * 每次最近阅读发生变化就自增。页面订阅它来刷新列表 ——
     * 从详情页退出、清除记录这些操作不会动库文件，AppDatabase.revision 感知不到。
     */
    private val _recentRevision = MutableStateFlow(0)
    val recentRevision: StateFlow<Int> = _recentRevision.asStateFlow()

    fun init(context: Context) {
        if (::sp.isInitialized) return
        sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        _settings.value = AppSettings(
            fontScale = runCatching { FontScale.valueOf(sp.getString(KEY_FONT, FontScale.MEDIUM.name)!!) }
                .getOrDefault(FontScale.MEDIUM),
            themeMode = runCatching { ThemeMode.valueOf(sp.getString(KEY_THEME, ThemeMode.SYSTEM.name)!!) }
                .getOrDefault(ThemeMode.SYSTEM),
            parseMode = runCatching {
                ParseMode.valueOf(sp.getString(KEY_PARSE, ParseMode.STRUCTURED.name)!!)
            }.getOrDefault(ParseMode.STRUCTURED)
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

    fun setParseMode(mode: ParseMode) {
        sp.edit().putString(KEY_PARSE, mode.name).apply()
        _settings.value = _settings.value.copy(parseMode = mode)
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

    // ------------------------------------------------------------ 阅读位置

    private fun positionKey(dbId: String?, articleId: Long): String = "${dbId ?: "-"}#$articleId"

    /** 位置是一次性整包读进来的（最多 200 条），不做单条懒加载，读的时候也不用上锁 */
    private fun loadPositionsOnce() {
        if (positionsLoaded) return
        positionsLoaded = true
        runCatching {
            val raw = sp.getString(KEY_POSITIONS, null) ?: return
            val root = JSONObject(raw)
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val arr = root.optJSONArray(key) ?: continue
                if (arr.length() < 3) continue
                positions[key] = ReadingPosition(arr.optInt(0), arr.optInt(1), arr.optInt(2))
            }
        }
    }

    fun readingPosition(dbId: String?, articleId: Long): ReadingPosition? {
        if (articleId <= 0 || !::sp.isInitialized) return null
        loadPositionsOnce()
        return positions[positionKey(dbId, articleId)]
    }

    fun saveReadingPosition(dbId: String?, articleId: Long, position: ReadingPosition) {
        if (articleId <= 0 || !::sp.isInitialized) return
        // 停在页首等于「没读到哪儿」：把旧位置清掉比留着更好 —— 用户读完又滑回开头
        // 关掉页面时，下次打开不该再被送到中间去
        if (position.index <= 0 && position.offset <= 0) {
            forgetReadingPositions(listOf(articleId), dbId)
            return
        }
        loadPositionsOnce()
        val key = positionKey(dbId, articleId)
        if (positions[key] == position) return
        // 先删再放，等于把它挪到 LinkedHashMap 的末尾 —— 淘汰时按这个顺序从头删
        positions.remove(key)
        positions[key] = position
        while (positions.size > POSITIONS_MAX) {
            val oldest = positions.keys.firstOrNull() ?: break
            positions.remove(oldest)
        }
        flushPositions()
    }

    /**
     * 文章被删掉后顺手清位置。不清也不会错，只是 id 被后来的文章复用时，打开就直接跳到
     * 「别人（其实是自己以前）读到的地方」。
     */
    fun forgetReadingPositions(
        articleIds: Collection<Long>,
        dbId: String? = AppDatabase.currentId.value
    ) {
        if (articleIds.isEmpty() || !::sp.isInitialized) return
        loadPositionsOnce()
        val stale = articleIds.map { positionKey(dbId, it) }.filter { positions.containsKey(it) }
        if (stale.isEmpty()) return
        stale.forEach { positions.remove(it) }
        flushPositions()
    }

    private fun flushPositions() {
        runCatching {
            val root = JSONObject()
            positions.forEach { (key, pos) ->
                root.put(key, JSONArray().put(pos.index).put(pos.offset).put(pos.total))
            }
            sp.edit().putString(KEY_POSITIONS, root.toString()).apply()
        }
    }

    // ---------------------------------------------------------------- 最近阅读

    /** 详情页一打开就调这个：同一篇只留一条，永远插到头部，超出上限从尾部砍 */
    fun markRead(dbId: String?, articleId: Long, at: Long = System.currentTimeMillis()) {
        if (articleId <= 0 || !::sp.isInitialized) return
        loadRecentOnce()
        val list = recentByDb.getOrPut(recentKey(dbId)) { mutableListOf() }
        addRecent(list, articleId, at, RECENT_MAX)
        flushRecent()
    }

    fun recentReads(dbId: String?): List<RecentRead> {
        if (!::sp.isInitialized) return emptyList()
        loadRecentOnce()
        return recentByDb[recentKey(dbId)]?.toList() ?: emptyList()
    }

    fun clearRecentReads(dbId: String? = AppDatabase.currentId.value) {
        if (!::sp.isInitialized) return
        loadRecentOnce()
        if (recentByDb.remove(recentKey(dbId)) == null) return
        flushRecent()
    }

    /** 文章被删掉后同步从最近阅读里摘掉，否则列表里会留下一行点不开的空壳 */
    fun forgetRecentReads(
        articleIds: Collection<Long>,
        dbId: String? = AppDatabase.currentId.value
    ) {
        if (articleIds.isEmpty() || !::sp.isInitialized) return
        loadRecentOnce()
        val list = recentByDb[recentKey(dbId)] ?: return
        val before = list.size
        list.removeAll { it.articleId in articleIds }
        if (list.size == before) return
        flushRecent()
    }

    private fun recentKey(dbId: String?): String = dbId ?: ""

    private fun loadRecentOnce() {
        if (recentLoaded) return
        recentLoaded = true
        runCatching {
            val raw = sp.getString(KEY_RECENT, null) ?: return
            val root = JSONObject(raw)
            val keys = root.keys()
            while (keys.hasNext()) {
                val dbId = keys.next()
                val arr = root.optJSONArray(dbId) ?: continue
                val list = mutableListOf<RecentRead>()
                for (i in 0 until arr.length()) {
                    val pair = arr.optJSONArray(i) ?: continue
                    if (pair.length() < 2) continue
                    val id = pair.optLong(0, 0L)
                    if (id <= 0L) continue
                    list += RecentRead(id, pair.optLong(1, 0L))
                }
                if (list.isNotEmpty()) recentByDb[dbId] = list
            }
        }
    }

    private fun flushRecent() {
        runCatching {
            val root = JSONObject()
            recentByDb.forEach { (dbId, list) ->
                val arr = JSONArray()
                list.forEach { arr.put(JSONArray().put(it.articleId).put(it.at)) }
                root.put(dbId, arr)
            }
            sp.edit().putString(KEY_RECENT, root.toString()).apply()
            _recentRevision.value = _recentRevision.value + 1
        }
    }
}
