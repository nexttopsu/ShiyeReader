package com.shiye.reader.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement

/**
 * 全部 SQL 都在这里手写：rawQuery + Cursor 手动映射，cursor.use {} 防泄漏。
 * 列表查询严格只取必要字段 —— content / rawHtml 占库体积 95%，绝不进列表。
 */
object ArticleDao {

    const val PAGE_SIZE = 30

    /**
     * 收藏表名。收藏记在**当前库自己的文件里**，所以换库就换一套收藏，
     * 库文件被导出/重导时收藏也跟着走，不需要另外对账。
     */
    private const val FAVORITE_TABLE = "shiye_favorite"

    private const val LIST_COLUMNS = """
        a.id AS id,
        COALESCE(a.title, '') AS title,
        a.url AS url,
        a.author AS author,
        substr(COALESCE(NULLIF(TRIM(a.summary), ''), a.content, ''), 1, 200) AS snippet,
        a.coverUrl AS coverUrl,
        a.articleTime AS articleTime,
        a.createdAt AS createdAt,
        a.detailStatus AS detailStatus,
        a.siteId AS siteId,
        a.categoryId AS categoryId,
        s.name AS siteName,
        c.name AS categoryName
    """

    private const val FROM_LIST = """
        FROM article a
        LEFT JOIN site s ON s.id = a.siteId
        LEFT JOIN category c ON c.id = a.categoryId
    """

    data class Page(val items: List<ArticleListItem>, val hasMore: Boolean)

    // ---------------------------------------------------------------- 列表

    fun page(
        db: SQLiteDatabase,
        filter: ArticleFilter,
        after: PageCursor? = null,
        limit: Int = PAGE_SIZE
    ): Page {
        val where = StringBuilder()
        val args = mutableListOf<String>()
        buildWhere(where, args, filter)

        after?.let { cursor ->
            where.append(keysetCondition(filter, args, cursor))
        }

        val order = if (filter.ascending) "ASC" else "DESC"
        val sql = buildString {
            append("SELECT $LIST_COLUMNS $FROM_LIST ")
            append("WHERE 1=1 ").append(where)
            append(" ORDER BY ").append(filter.sort.expr).append(' ').append(order)
            append(", a.id ").append(order)
            append(" LIMIT ").append(limit + 1)
        }

        val rows = mutableListOf<ArticleListItem>()
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) rows += mapItem(c)
        }
        val hasMore = rows.size > limit
        return Page(if (hasMore) rows.subList(0, limit) else rows, hasMore)
    }

    /**
     * 按一组 id 取列表项，返回顺序跟传入的 ids 一致。
     *
     * SQL 的 `IN` 不保证顺序，所以这里在内存里按 ids 重新排一遍 —— 调用方（最近阅读）
     * 就是靠这个顺序表达「谁先打开」。查不到的 id（文章已被删）自然被跳过。
     * 分批 100 是为了避开 SQLite 的绑定变量上限，和 [favoriteMany] 同一套写法。
     */
    fun byIds(db: SQLiteDatabase, ids: List<Long>): List<ArticleListItem> {
        if (ids.isEmpty()) return emptyList()
        val found = HashMap<Long, ArticleListItem>(ids.size)
        ids.chunked(100).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            val sql = "SELECT $LIST_COLUMNS $FROM_LIST WHERE a.id IN ($placeholders)"
            db.rawQuery(sql, chunk.map { it.toString() }.toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    val item = mapItem(c)
                    found[item.id] = item
                }
            }
        }
        return ids.mapNotNull { found[it] }
    }

    fun count(db: SQLiteDatabase, filter: ArticleFilter): Int {        val where = StringBuilder()
        val args = mutableListOf<String>()
        buildWhere(where, args, filter)
        val sql = "SELECT COUNT(*) FROM article a WHERE 1=1 $where"
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun keysetCondition(filter: ArticleFilter, args: MutableList<String>, cursor: PageCursor): String {
        val cmp = if (filter.ascending) ">" else "<"
        return if (filter.sort == SortField.ID) {
            args += cursor.id.toString()
            " AND a.id $cmp ?"
        } else {
            args += cursor.sortValue
            args += cursor.sortValue
            args += cursor.id.toString()
            " AND (${filter.sort.expr} $cmp ? OR (${filter.sort.expr} = ? AND a.id $cmp ?))"
        }
    }

    /**
     * 游标值必须和 SQL 里的排序表达式算出同一个结果。
     *
     * [SortField.ARTICLE_TIME] 的 SQL 是
     * `COALESCE(NULLIF(a.articleTime,''), NULLIF(a.createdAt,''), '')`：
     * 采集器把 articleTime 写成空字符串（不是 NULL）时，库里排序用的是 createdAt。
     * 以前这里用 `articleTime ?: createdAt`，空串会被当成有效值，游标记成 ""，
     * 下一页条件 `< ''` 恒不成立 —— 列表到第一页就静默结束。
     */
    fun cursorOf(filter: ArticleFilter, item: ArticleListItem): PageCursor {
        fun String?.nonEmpty(): String? = this?.takeIf { it.isNotEmpty() }
        val value = when (filter.sort) {
            SortField.ID -> item.id.toString()
            SortField.ARTICLE_TIME ->
                item.articleTime.nonEmpty() ?: item.createdAt.nonEmpty() ?: ""
            SortField.CREATED_AT -> item.createdAt.orEmpty()
        }
        return PageCursor(value, item.id)
    }

    private fun buildWhere(out: StringBuilder, args: MutableList<String>, f: ArticleFilter) {
        // 只搜标题：正文是个几十 KB 的 TEXT，LIKE '%kw%' 是全表扫，
        // 每敲一个字都要扫一遍所有文章的全文，数据量一大就卡。
        if (f.query.isNotBlank()) {
            out.append(" AND a.title LIKE ? ESCAPE '\\'")
            args += "%" + escapeLike(f.query.trim()) + "%"
        }
        f.siteId?.let {
            out.append(" AND a.siteId = ?")
            args += it.toString()
        }
        f.categoryId?.let {
            out.append(" AND a.categoryId = ?")
            args += it.toString()
        }
        f.articleFrom?.let {
            out.append(" AND a.articleTime >= ?")
            args += it
        }
        f.articleToExclusive?.let {
            out.append(" AND a.articleTime < ?")
            args += it
        }
        f.createdFrom?.let {
            out.append(" AND a.createdAt >= ?")
            args += it
        }
        f.createdToExclusive?.let {
            out.append(" AND a.createdAt < ?")
            args += it
        }
    }

    /** 用户输入里的 % _ \ 必须自己转义，配合 ESCAPE '\' */
    fun escapeLike(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    private fun mapItem(c: Cursor) = ArticleListItem(
        id = c.getLong(c.getColumnIndexOrThrow("id")),
        title = c.getString(c.getColumnIndexOrThrow("title")).orEmpty().ifBlank { "(无标题)" },
        url = c.getStringOrNull("url"),
        author = c.getStringOrNull("author"),
        snippet = c.getString(c.getColumnIndexOrThrow("snippet")).orEmpty(),
        coverUrl = c.getStringOrNull("coverUrl"),
        articleTime = c.getStringOrNull("articleTime"),
        createdAt = c.getStringOrNull("createdAt"),
        detailStatus = c.getStringOrNull("detailStatus"),
        siteId = c.getLongOrNull("siteId"),
        categoryId = c.getLongOrNull("categoryId"),
        siteName = c.getStringOrNull("siteName"),
        categoryName = c.getStringOrNull("categoryName")
    )

    // ---------------------------------------------------------------- 详情

    fun detail(db: SQLiteDatabase, id: Long): ArticleDetail? {
        val sql = """
            SELECT a.id AS id, COALESCE(a.title,'') AS title, a.url AS url, a.author AS author,
                   a.summary AS summary, a.content AS content, a.rawHtml AS rawHtml, a.extra AS extra,
                   a.coverUrl AS coverUrl, a.articleTime AS articleTime, a.createdAt AS createdAt,
                   a.detailStatus AS detailStatus,
                   s.name AS siteName, s.domain AS siteDomain, c.name AS categoryName
            FROM article a
            LEFT JOIN site s ON s.id = a.siteId
            LEFT JOIN category c ON c.id = a.categoryId
            WHERE a.id = ?
        """
        db.rawQuery(sql, arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst()) return null
            return ArticleDetail(
                id = c.getLong(c.getColumnIndexOrThrow("id")),
                title = c.getString(c.getColumnIndexOrThrow("title")).orEmpty().ifBlank { "(无标题)" },
                url = c.getStringOrNull("url"),
                author = c.getStringOrNull("author"),
                summary = c.getStringOrNull("summary"),
                content = c.getStringOrNull("content"),
                rawHtml = c.getStringOrNull("rawHtml"),
                extra = c.getStringOrNull("extra"),
                coverUrl = c.getStringOrNull("coverUrl"),
                articleTime = c.getStringOrNull("articleTime"),
                createdAt = c.getStringOrNull("createdAt"),
                detailStatus = c.getStringOrNull("detailStatus"),
                siteName = c.getStringOrNull("siteName"),
                siteDomain = c.getStringOrNull("siteDomain"),
                categoryName = c.getStringOrNull("categoryName")
            )
        }
    }

    fun exists(db: SQLiteDatabase, id: Long): Boolean {
        db.rawQuery("SELECT 1 FROM article WHERE id = ? LIMIT 1", arrayOf(id.toString())).use { c ->
            return c.moveToFirst()
        }
    }

    // ---------------------------------------------------------------- 筛选项来源

    fun sites(db: SQLiteDatabase): List<SiteRef> {
        val sql = """
            SELECT a.siteId AS id, s.name AS name, COUNT(*) AS cnt
            FROM article a
            LEFT JOIN site s ON s.id = a.siteId
            WHERE a.siteId IS NOT NULL
            GROUP BY a.siteId
            ORDER BY cnt DESC, name ASC
        """
        val out = mutableListOf<SiteRef>()
        db.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getStringOrNull(1)?.takeIf { it.isNotBlank() } ?: "未知来源"
                out += SiteRef(id, name)
            }
        }
        return out
    }

    fun categories(db: SQLiteDatabase, siteId: Long?): List<CategoryRef> {
        val sql = StringBuilder(
            """
            SELECT a.categoryId AS id, c.name AS name, COUNT(*) AS cnt
            FROM article a
            LEFT JOIN category c ON c.id = a.categoryId
            WHERE a.categoryId IS NOT NULL
            """.trimIndent()
        )
        val args = mutableListOf<String>()
        if (siteId != null) {
            sql.append(" AND a.siteId = ?")
            args += siteId.toString()
        }
        sql.append(" GROUP BY a.categoryId ORDER BY cnt DESC, name ASC")

        val out = mutableListOf<CategoryRef>()
        db.rawQuery(sql.toString(), args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getStringOrNull(1)?.takeIf { it.isNotBlank() } ?: "未分类"
                out += CategoryRef(id, name)
            }
        }
        return out
    }

    fun articleCount(db: SQLiteDatabase): Int {
        db.rawQuery("SELECT COUNT(*) FROM article", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    // ---------------------------------------------------------------- 收藏

    /** 收藏列表一页 + 下一页游标（游标值是这一页最后一条的收藏时间） */
    data class FavoritePage(val items: List<ArticleListItem>, val hasMore: Boolean, val lastKey: PageCursor?)

    /** 没收藏过的库不会有这张表 —— 不主动写库文件，导入的原文件保持原样 */
    private fun hasFavoriteTable(db: SQLiteDatabase): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1",
            arrayOf(FAVORITE_TABLE)
        ).use { return it.moveToFirst() }
    }

    private fun ensureFavoriteTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $FAVORITE_TABLE (
                articleId INTEGER PRIMARY KEY,
                favoritedAt TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    fun isFavorite(db: SQLiteDatabase, id: Long): Boolean {
        if (!hasFavoriteTable(db)) return false
        db.rawQuery(
            "SELECT 1 FROM $FAVORITE_TABLE WHERE articleId = ? LIMIT 1",
            arrayOf(id.toString())
        ).use { return it.moveToFirst() }
    }

    /**
     * 收藏 / 取消收藏。重复收藏用 INSERT OR REPLACE 刷新 favoritedAt，
     * 于是「再收藏一次」会重新排到收藏列表最前面。
     */
    fun setFavorite(db: SQLiteDatabase, id: Long, favorite: Boolean) {
        ensureFavoriteTable(db)
        if (favorite) {
            db.execSQL(
                "INSERT OR REPLACE INTO $FAVORITE_TABLE (articleId, favoritedAt) VALUES (?, ?)",
                arrayOf<Any>(id, TimeText.nowIso())
            )
        } else {
            db.execSQL(
                "DELETE FROM $FAVORITE_TABLE WHERE articleId = ?",
                arrayOf<Any>(id)
            )
        }
    }

    /**
     * 批量收藏：只补充「还没收藏」的那些，已收藏的原样跳过。
     *
     * 这里刻意不用 `INSERT OR REPLACE`（单条收藏用的就是它）—— 那会把已收藏的
     * `favoritedAt` 刷新成现在，于是一次「全选 + 收藏」就把收藏列表的顺序整个打乱，
     * 用户看到的是一堆老文章突然跑到最前面。返回本次真正新增的 id（供提示与撤销）。
     *
     * 整批在一个事务里，`IN (...)` 按 100 条分批，避免撞上 SQLite 的绑定变量上限。
     */
    fun favoriteMany(db: SQLiteDatabase, ids: Collection<Long>): List<Long> {
        if (ids.isEmpty()) return emptyList()
        ensureFavoriteTable(db)
        val unique = ids.toSet()
        val now = TimeText.nowIso()
        val added = mutableListOf<Long>()
        db.beginTransaction()
        try {
            val existing = mutableSetOf<Long>()
            unique.chunked(100).forEach { chunk ->
                val sql = "SELECT articleId FROM $FAVORITE_TABLE " +
                    "WHERE articleId IN (${chunk.joinToString(",") { "?" }})"
                db.rawQuery(sql, chunk.map { it.toString() }.toTypedArray()).use { c ->
                    while (c.moveToNext()) existing += c.getLong(0)
                }
            }
            val fresh = unique.filterNot { it in existing }
            if (fresh.isNotEmpty()) {
                val stmt = db.compileStatement(
                    "INSERT INTO $FAVORITE_TABLE (articleId, favoritedAt) VALUES (?, ?)"
                )
                stmt.use {
                    fresh.forEach { id ->
                        it.clearBindings()
                        it.bindLong(1, id)
                        it.bindString(2, now)
                        it.executeInsert()
                        added += id
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return added
    }

    /** 批量取消收藏（批量收藏的撤销用），同样按 100 条分批 */
    fun unfavorite(db: SQLiteDatabase, ids: Collection<Long>): Int {
        if (ids.isEmpty() || !hasFavoriteTable(db)) return 0
        var removed = 0
        db.beginTransaction()
        try {
            ids.toSet().chunked(100).forEach { chunk ->
                val sql = "DELETE FROM $FAVORITE_TABLE " +
                    "WHERE articleId IN (${chunk.joinToString(",") { "?" }})"
                val stmt = db.compileStatement(sql)
                stmt.use {
                    chunk.forEachIndexed { index, id -> it.bindLong(index + 1, id) }
                    removed += it.executeUpdateDelete()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return removed
    }

    /**
     * 收藏列表：按收藏时间倒序（最近收藏的在最前），keyset 分页。
     * 只 JOIN article，文章被删掉后收藏行自然查不出来（撤销恢复后又会回来）。
     */
    fun favoritePage(
        db: SQLiteDatabase,
        after: PageCursor? = null,
        limit: Int = PAGE_SIZE
    ): FavoritePage {
        if (!hasFavoriteTable(db)) return FavoritePage(emptyList(), false, null)

        val where = StringBuilder()
        val args = mutableListOf<String>()
        after?.let {
            where.append(" AND (f.favoritedAt < ? OR (f.favoritedAt = ? AND a.id < ?))")
            args += it.sortValue
            args += it.sortValue
            args += it.id.toString()
        }

        val sql = """
            SELECT $LIST_COLUMNS, f.favoritedAt AS favoritedAt
            $FROM_LIST
            JOIN $FAVORITE_TABLE f ON f.articleId = a.id
            WHERE 1=1 $where
            ORDER BY f.favoritedAt DESC, a.id DESC
            LIMIT ${limit + 1}
        """

        // 排序键 favoritedAt 不在 ArticleListItem 里，跟着行一起收，最后一行的值就是下一页游标
        val rows = mutableListOf<Pair<ArticleListItem, String>>()
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            val timeIndex = c.getColumnIndexOrThrow("favoritedAt")
            while (c.moveToNext()) {
                val favoritedAt = if (c.isNull(timeIndex)) "" else c.getString(timeIndex).orEmpty()
                rows += mapItem(c) to favoritedAt
            }
        }
        val hasMore = rows.size > limit
        val visible = if (hasMore) rows.subList(0, limit) else rows
        val lastKey = visible.lastOrNull()?.let { PageCursor(it.second, it.first.id) }
        return FavoritePage(visible.map { it.first }, hasMore, lastKey)
    }

    fun favoriteCount(db: SQLiteDatabase): Int {
        if (!hasFavoriteTable(db)) return 0
        db.rawQuery(
            "SELECT COUNT(*) FROM $FAVORITE_TABLE f JOIN article a ON a.id = f.articleId",
            null
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    // ---------------------------------------------------------------- 删除 / 撤销

    private val ALL_COLUMNS = arrayOf(
        "id", "createdAt", "updatedAt", "siteId", "categoryId", "taskId", "title", "url",
        "author", "summary", "content", "rawHtml", "coverUrl", "extra", "detailStatus", "articleTime"
    )

    /**
     * 表里实际存在的列（按 [ALL_COLUMNS] 的顺序过滤）。
     *
     * 早期版本的导出文件可能没有 `updatedAt` / `taskId`。这两个列只在撤销回写时用到，
     * 为此直接拒绝整个库太粗暴；这里只取交集，缺列就不碰它，删除/撤销照常工作。
     */
    private fun existingColumns(db: SQLiteDatabase): List<String> {
        val found = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info(article)", null).use { c ->
            while (c.moveToNext()) c.getStringOrNull(1)?.let { found += it }
        }
        return ALL_COLUMNS.filter { it in found }
    }

    /** 删除前把整行读进内存，用于撤销；返回实际读到的列名与数据 */
    fun readRows(db: SQLiteDatabase, ids: Collection<Long>): Pair<List<String>, List<ArticleRow>> {
        if (ids.isEmpty()) return emptyList<String>() to emptyList()
        val cols = existingColumns(db)
        if (cols.isEmpty()) return emptyList<String>() to emptyList()
        val colList = cols.joinToString(", ")
        val placeholders = ids.joinToString(",") { "?" }
        val args = ids.map { it.toString() }.toTypedArray()
        val out = mutableListOf<ArticleRow>()
        db.rawQuery("SELECT $colList FROM article WHERE id IN ($placeholders)", args).use { c ->
            while (c.moveToNext()) {
                val values = arrayOfNulls<Any?>(cols.size)
                for (i in cols.indices) {
                    values[i] = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
                        else -> c.getString(i)
                    }
                }
                out += ArticleRow(values)
            }
        }
        return cols to out
    }

    /** 事务删除，每 100 条一批 */
    fun delete(db: SQLiteDatabase, ids: Collection<Long>): Int {
        if (ids.isEmpty()) return 0
        var deleted = 0
        db.beginTransaction()
        try {
            ids.chunked(100).forEach { chunk ->
                val sql = "DELETE FROM article WHERE id IN (${chunk.joinToString(",") { "?" }})"
                val stmt: SQLiteStatement = db.compileStatement(sql)
                stmt.use {
                    chunk.forEachIndexed { index, id -> it.bindLong(index + 1, id) }
                    deleted += it.executeUpdateDelete()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return deleted
    }

    /** 撤销：按原 id INSERT OR REPLACE 回写（含 content / rawHtml），列名沿用删除时那份 */
    fun restore(db: SQLiteDatabase, columns: List<String>, rows: List<ArticleRow>): Int {
        if (rows.isEmpty() || columns.isEmpty()) return 0
        val cols = columns.joinToString(", ")
        val placeholders = columns.joinToString(",") { "?" }
        val sql = "INSERT OR REPLACE INTO article ($cols) VALUES ($placeholders)"
        var restored = 0
        db.beginTransaction()
        try {
            rows.chunked(50).forEach { chunk ->
                val stmt = db.compileStatement(sql)
                stmt.use {
                    chunk.forEach { row ->
                        for (i in columns.indices) {
                            val index = i + 1
                            when (val v = row.values.getOrNull(i)) {
                                null -> it.bindNull(index)
                                is Long -> it.bindLong(index, v)
                                is Int -> it.bindLong(index, v.toLong())
                                is Double -> it.bindDouble(index, v)
                                is ByteArray -> it.bindBlob(index, v)
                                else -> it.bindString(index, v.toString())
                            }
                        }
                        it.executeInsert()
                        restored++
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return restored
    }

    // ---------------------------------------------------------------- Cursor 辅助

    private fun Cursor.getStringOrNull(name: String): String? {
        val index = getColumnIndex(name)
        return if (index < 0 || isNull(index)) null else getString(index)
    }

    private fun Cursor.getStringOrNull(index: Int): String? =
        if (index < 0 || isNull(index)) null else getString(index)

    private fun Cursor.getLongOrNull(name: String): Long? {
        val index = getColumnIndex(name)
        return if (index < 0 || isNull(index)) null else getLong(index)
    }
}
