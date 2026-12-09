package com.shiye.reader.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 段落分隔符：空行。允许中间夹 NBSP / 全角空格 —— 采集器从 HTML 转纯文本时
 * 常用 `&nbsp;` 或全角空格撑出"空行"，只认 `\s` 会漏掉这类分隔。
 */
private val PARAGRAPH_BREAK = Regex("\\r?\\n[ \\t\\u00A0\\u3000]*\\r?\\n")

/** 句末标点：用来区分「一行 = 一段」和「按宽度硬折行」 */
private val SENTENCE_END = charArrayOf(
    '。', '！', '？', '；', '：', '…', '”', '』', '】', '）', '.', '!', '?', ';', ':', '"', '\''
)

/** 这一行是不是以句末标点收尾 */
internal fun String.endsSentence(): Boolean {
    val c = lastOrNull() ?: return false
    return c in SENTENCE_END
}

/**
 * 判断这些行到底是「一行一段」还是「按宽度硬折行」。
 *
 * 采集器输出两种都有：纯文本正文常常一行一段，行尾自然带句末标点；
 * 而有些站点的正文是按显示宽度折断的，行尾通常停在句子中间。
 * 只有多数行以句末标点收尾，才敢把每个换行当成段落边界 —— 否则会把一句话劈成两段。
 */
internal fun isParagraphLike(lines: List<String>): Boolean {
    if (lines.size < 2) return false
    val ends = lines.count { it.endsSentence() }
    return ends * 10 >= lines.size * 6
}

/**
 * 把正文切成段落。
 *
 * 主路径是空行分段。但真实采集数据里还有两种形态，必须分开处理：
 * 1. **一段一个换行**（`P1\nP2\nP3`）：按空行切只会得到一整块，整篇粘成一片、
 *    段间距消失 —— 所以切不出多段时按行再切一次；
 * 2. **按宽度硬折行**：每行长度接近、行尾多数没有句末标点。这种再切会把一句话
 *    拆成两段，所以交给 [isParagraphLike] 判断。
 */
private fun splitParagraphs(source: String?): List<String> {
    val body = source.orEmpty().replace("\r\n", "\n").replace('\r', '\n')
    if (body.isBlank()) return emptyList()
    val byBlank = body.split(PARAGRAPH_BREAK).map { it.trim() }.filter { it.isNotEmpty() }
    if (byBlank.size > 1) return byBlank
    val single = byBlank.firstOrNull() ?: return emptyList()
    val lines = single.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    return if (isParagraphLike(lines)) lines else listOf(single)
}

// ---------------------------------------------------------------- 逐句分段（解析方式二）

/** 句末标点：碰到就要断句。冒号不算 —— 「他说：」后面接引语，断在这里很怪 */
private const val SENTENCE_STOP = "。！？…；.!?;"

/** 紧跟在句末标点后的收尾符号，要粘在前一句上（"他说。”"里的引号属于上一句） */
private const val SENTENCE_CLOSER = "”’\"）」』】〕］]》"

/**
 * 「逐句分段」解析方式：把纯净文本切成一段一句。
 *
 * 规则是硬的，不带任何启发式判断 —— 换成这个模式的用户要的就是「结果可预期」：
 * 1. 换行符一律当分段（采集时一行一段的正文，不会因为「有多少行以句号结尾」的
 *    比例不够而被合成一整块）；
 * 2. 每一行再按句末标点切开，所以没有换行的一坨长文也会一句一段。
 *
 * 代价是「按宽度硬折行」的正文会被切断在同一句话中间 —— 这是该模式的已知取舍，
 * 它对应用户明确要的「换行符换行」语义。
 */
internal fun splitSentenceParagraphs(plain: String?): List<String> {
    val text = plain.orEmpty().replace("\r\n", "\n").replace('\r', '\n')
    if (text.isBlank()) return emptyList()
    val out = mutableListOf<String>()
    for (line in text.split('\n')) {
        // 段首要缩进的全角空格在「一句一段」里没有意义，统一收掉
        val clean = line.replace(INNER_BLANKS, " ").trim()
        if (clean.isEmpty()) continue
        splitLineSentences(clean, out)
    }
    return out
}

/** 行内连续空白（含 NBSP / 全角空格）压成一个半角空格 */
private val INNER_BLANKS = Regex("[ \\t\\u00A0\\u3000]+")

private fun isStop(c: Char): Boolean = c in SENTENCE_STOP

private fun isCloser(c: Char): Boolean = c in SENTENCE_CLOSER

private fun splitLineSentences(line: String, out: MutableList<String>) {
    var start = 0
    var i = 0
    while (i < line.length) {
        if (!isStop(line[i]) || (line[i] == '.' && !isDotStop(line, i))) {
            i++
            continue
        }
        var end = i
        // 连排的标点算一次断句：`……` `！！！` `？！` `。”` `！”` 都只切一刀。
        // 标点和收尾引号可能交替出现（`。”！`），所以交替吞到不能再吞为止，
        // 否则会多切出一个只剩标点的空段。
        while (true) {
            var moved = false
            while (end + 1 < line.length && isStop(line[end + 1]) &&
                (line[end + 1] != '.' || isDotStop(line, end + 1))
            ) {
                end++
                moved = true
            }
            while (end + 1 < line.length && isCloser(line[end + 1])) {
                end++
                moved = true
            }
            if (!moved) break
        }
        emit(out, line.substring(start, end + 1).trim())
        start = end + 1
        i = end + 1
    }
    if (start < line.length) emit(out, line.substring(start).trim())
}

/**
 * 落一段。只有标点、没有文字的碎片（比如单独一个「！」「……”」）并回上一段 ——
 * 连排标点即便被切开，也不该在正文里留下一个只有标点的段落。
 */
private fun emit(out: MutableList<String>, piece: String) {
    if (piece.isEmpty()) return
    if (out.isNotEmpty() && piece.none { it.isLetterOrDigit() }) {
        out[out.lastIndex] = out.last() + piece
        return
    }
    out += piece
}

/**
 * 半角句点在中文正文里当断句符，但要避开小数、版本号、英文缩写：
 * 前一个字符是数字（`3.14`）、或后一个字符紧贴字母数字（`v1.2.3`、`Mr.Wang`）都不算句末。
 */
private fun isDotStop(line: String, i: Int): Boolean {
    if (i > 0 && line[i - 1].isDigit()) return false
    if (i + 1 >= line.length) return true
    return !line[i + 1].isLetterOrDigit()
}

/** 站点下拉项 / 筛选项 */
data class SiteRef(val id: Long, val name: String)

/** 栏目下拉项 / 筛选项 */
data class CategoryRef(val id: Long, val name: String)

/** 排序字段（表达式与 article 表字段严格对应） */
enum class SortField(val label: String, val expr: String) {
    ID("采集顺序", "a.id"),
    ARTICLE_TIME("文章时间", "COALESCE(NULLIF(a.articleTime,''), NULLIF(a.createdAt,''), '')"),
    CREATED_AT("采集时间", "COALESCE(a.createdAt,'')")
}

/** 详情状态 */
object DetailStatus {
    const val PENDING = "pending"
    const val COLLECTED = "collected"
    const val FAILED = "failed"

    fun label(raw: String?): String = when (raw) {
        PENDING -> "待采详情"
        COLLECTED -> "已采集"
        FAILED -> "采集失败"
        else -> "未知状态"
    }
}

/**
 * 列表查询条件。时间范围一律用「ISO8601 UTC 字符串」表示，与库内存储格式一致，
 * 因此 SQL 里可以直接做字符串比较。
 */
data class ArticleFilter(
    val query: String = "",
    val siteId: Long? = null,
    val categoryId: Long? = null,
    val statuses: Set<String> = emptySet(),
    val articleFrom: String? = null,
    val articleToExclusive: String? = null,
    val createdFrom: String? = null,
    val createdToExclusive: String? = null,
    val sort: SortField = SortField.ID,
    val ascending: Boolean = false
) {
    /** 除关键词外是否还有筛选条件 */
    val hasFilters: Boolean
        get() = siteId != null || categoryId != null || statuses.isNotEmpty() ||
            articleFrom != null || articleToExclusive != null ||
            createdFrom != null || createdToExclusive != null ||
            sort != SortField.ID || ascending

    val hasAnything: Boolean get() = hasFilters || query.isNotBlank()

    /** 除排序外（用于「重置」按钮） */
    fun resetFilters(): ArticleFilter = ArticleFilter(query = query)

    fun resetAll(): ArticleFilter = ArticleFilter()
}

/** 列表页一行数据（绝不包含 content / rawHtml） */
data class ArticleListItem(
    val id: Long,
    val title: String,
    val url: String?,
    val author: String?,
    val snippet: String,
    val coverUrl: String?,
    val articleTime: String?,
    val createdAt: String?,
    val detailStatus: String?,
    val siteId: Long?,
    val categoryId: Long?,
    val siteName: String?,
    val categoryName: String?
) {
    val displaySite: String get() = siteName?.takeIf { it.isNotBlank() } ?: "未知来源"
    val displayCategory: String get() = categoryName?.takeIf { it.isNotBlank() } ?: ""
    /** 用于快速定位的稳定 key（跨库切换后也不冲突，因为列表会整体重建） */
    val timeForDisplay: String? get() = articleTime ?: createdAt
}

/** 详情页完整数据（含 content / rawHtml、extra） */
data class ArticleDetail(
    val id: Long,
    val title: String,
    val url: String?,
    val author: String?,
    val summary: String?,
    val content: String?,
    val rawHtml: String?,
    val extra: String?,
    val coverUrl: String?,
    val articleTime: String?,
    val createdAt: String?,
    val detailStatus: String?,
    val siteName: String?,
    val siteDomain: String?,
    val categoryName: String?
) {
    val displaySite: String get() = siteName?.takeIf { it.isNotBlank() } ?: "未知来源"

    /** 正文按段落切分，避免把整段塞进一个 Text 里（详见 [splitParagraphs]） */
    val paragraphs: List<String>
        get() = splitParagraphs(content)

    /** extra 里的简单键值对，用于顶部 chips */
    fun extraPairs(): List<Pair<String, String>> {
        val raw = extra?.trim().orEmpty()
        if (raw.isEmpty() || raw == "{}" || !raw.startsWith("{")) return emptyList()
        return runCatching {
            val json = org.json.JSONObject(raw)
            val out = mutableListOf<Pair<String, String>>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = json.opt(k)?.toString().orEmpty()
                if (v.isNotBlank() && v != "null" && !v.startsWith("{") && !v.startsWith("[") && v.length <= 40) {
                    out += k to v
                }
            }
            out.take(8)
        }.getOrDefault(emptyList())
    }
}

/** 删除前抓取的整行数据，用于撤销（含 content / rawHtml） */
data class ArticleRow(val values: Array<Any?>)

/**
 * 一次删除操作的撤销数据。
 *
 * [columns] 记录这次实际读到的列：不同版本的导出文件可能没有 updatedAt / taskId，
 * 回写时按同一份列名绑定，就不会去碰库里不存在的列。
 */
data class PendingUndo(
    val columns: List<String>,
    val rows: List<ArticleRow>,
    val count: Int
)

/** 分页游标（keyset 分页，绝不用 LIMIT/OFFSET） */
data class PageCursor(val sortValue: String, val id: Long)

/** 时间工具：库内是 ISO8601 UTC 字符串，展示时转本地时区 */
object TimeText {

    private val DB_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun parse(iso: String?): Instant? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso) }.getOrElse {
            runCatching {
                java.time.OffsetDateTime.parse(iso).toInstant()
            }.getOrElse {
                runCatching {
                    java.time.LocalDateTime.parse(iso).atZone(ZoneOffset.UTC).toInstant()
                }.getOrNull()
            }
        }
    }

    /** yyyy-MM-dd HH:mm（本地时区） */
    fun absolute(iso: String?): String {
        val instant = parse(iso) ?: return "—"
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault())
            .format(instant)
    }

    /** 今天 → "3 小时前"；7 天内 → "3 天前"；更早 → 日期 */
    fun relative(iso: String?): String {
        val instant = parse(iso) ?: return "—"
        val now = Instant.now()
        val seconds = java.time.Duration.between(instant, now).seconds
        if (seconds < 60) return "刚刚"
        if (seconds < 3600) return "${seconds / 60} 分钟前"

        val zone = ZoneId.systemDefault()
        val day = instant.atZone(zone).toLocalDate()
        val today = now.atZone(zone).toLocalDate()
        val days = java.time.temporal.ChronoUnit.DAYS.between(day, today)
        return when {
            days <= 0L -> "${seconds / 3600} 小时前"
            days < 7L -> "$days 天前"
            else -> day.format(DATE_FORMAT)
        }
    }

    /** 日期（本地时区）起点的 ISO 字符串，宽度固定，便于字符串比较 */
    fun dayStartIso(date: LocalDate): String =
        DB_FORMAT.format(date.atStartOfDay(ZoneId.systemDefault()).toInstant())

    /** 日期（本地时区）次日起点，作为右开区间上界 */
    fun dayEndExclusiveIso(date: LocalDate): String =
        DB_FORMAT.format(date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant())

    fun nowIso(): String = DB_FORMAT.format(Instant.now())
}
