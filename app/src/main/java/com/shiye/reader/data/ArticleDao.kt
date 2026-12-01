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

    fun count(db: SQLiteDatabase, filter: ArticleFilter): Int {
        val where = StringBuilder()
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

    fun cursorOf(filter: ArticleFilter, item: ArticleListItem): PageCursor {
        val value = when (filter.sort) {
            SortField.ID -> item.id.toString()
            SortField.ARTICLE_TIME -> (item.articleTime ?: item.createdAt).orEmpty()
            SortField.CREATED_AT -> item.createdAt.orEmpty()
        }
        return PageCursor(value, item.id)
    }

    private fun buildWhere(out: StringBuilder, args: MutableList<String>, f: ArticleFilter) {
        if (f.query.isNotBlank()) {
            val like = "%" + escapeLike(f.query.trim()) + "%"
            out.append(
                " AND (a.title LIKE ? ESCAPE '\\'" +
                    " OR a.summary LIKE ? ESCAPE '\\'" +
                    " OR a.content LIKE ? ESCAPE '\\')"
            )
            args += like
            args += like
            args += like
        }
        f.siteId?.let {
            out.append(" AND a.siteId = ?")
            args += it.toString()
        }
        f.categoryId?.let {
            out.append(" AND a.categoryId = ?")
            args += it.toString()
        }
        if (f.statuses.isNotEmpty()) {
            out.append(" AND a.detailStatus IN (")
            out.append(f.statuses.joinToString(",") { "?" })
            out.append(")")
            f.statuses.forEach { args += it }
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

    fun statuses(db: SQLiteDatabase): List<Pair<String, Int>> {
        val out = mutableListOf<Pair<String, Int>>()
        db.rawQuery(
            "SELECT detailStatus, COUNT(*) FROM article WHERE detailStatus IS NOT NULL GROUP BY detailStatus ORDER BY 2 DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                c.getStringOrNull(0)?.let { out += it to c.getInt(1) }
            }
        }
        return out
    }

    fun articleCount(db: SQLiteDatabase): Int {
        db.rawQuery("SELECT COUNT(*) FROM article", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    // ---------------------------------------------------------------- 删除 / 撤销

    private val ALL_COLUMNS = arrayOf(
        "id", "createdAt", "updatedAt", "siteId", "categoryId", "taskId", "title", "url",
        "author", "summary", "content", "rawHtml", "coverUrl", "extra", "detailStatus", "articleTime"
    )

    /** 删除前把整行读进内存，用于撤销 */
    fun readRows(db: SQLiteDatabase, ids: Collection<Long>): List<ArticleRow> {
        if (ids.isEmpty()) return emptyList()
        val cols = ALL_COLUMNS.joinToString(", ")
        val placeholders = ids.joinToString(",") { "?" }
        val args = ids.map { it.toString() }.toTypedArray()
        val out = mutableListOf<ArticleRow>()
        db.rawQuery("SELECT $cols FROM article WHERE id IN ($placeholders)", args).use { c ->
            while (c.moveToNext()) {
                val values = arrayOfNulls<Any?>(ALL_COLUMNS.size)
                for (i in ALL_COLUMNS.indices) {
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
        return out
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

    /** 撤销：按原 id INSERT OR REPLACE 回写（含 content / rawHtml） */
    fun restore(db: SQLiteDatabase, rows: List<ArticleRow>): Int {
        if (rows.isEmpty()) return 0
        val cols = ALL_COLUMNS.joinToString(", ")
        val placeholders = ALL_COLUMNS.joinToString(",") { "?" }
        val sql = "INSERT OR REPLACE INTO article ($cols) VALUES ($placeholders)"
        var restored = 0
        db.beginTransaction()
        try {
            rows.chunked(50).forEach { chunk ->
                val stmt = db.compileStatement(sql)
                stmt.use {
                    chunk.forEach { row ->
                        for (i in ALL_COLUMNS.indices) {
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
