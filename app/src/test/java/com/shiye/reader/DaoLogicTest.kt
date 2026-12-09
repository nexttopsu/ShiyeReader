package com.shiye.reader

import com.shiye.reader.data.ArticleDao
import com.shiye.reader.data.ArticleFilter
import com.shiye.reader.data.ArticleListItem
import com.shiye.reader.data.ImportService
import com.shiye.reader.data.SortField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分页游标、LIKE 转义、库结构校验 —— 这三处出错时没有任何界面提示，
 * 表现成「列表只有一页」「搜不到」「这个库打不开」，所以单独钉住。
 */
class DaoLogicTest {

    private fun item(
        id: Long = 7L,
        articleTime: String? = null,
        createdAt: String? = null
    ) = ArticleListItem(
        id = id,
        title = "标题",
        url = null,
        author = null,
        snippet = "",
        coverUrl = null,
        articleTime = articleTime,
        createdAt = createdAt,
        detailStatus = null,
        siteId = null,
        categoryId = null,
        siteName = null,
        categoryName = null
    )

    private fun cursor(filter: ArticleFilter, item: ArticleListItem) =
        ArticleDao.cursorOf(filter, item).sortValue

    // ---------------------------------------------------------------- 游标

    /**
     * SQL 的排序表达式是 COALESCE(NULLIF(articleTime,''), NULLIF(createdAt,''), '')。
     * articleTime 是空字符串时库里按 createdAt 排，游标也必须取 createdAt，
     * 否则下一页条件 `< ''` 恒不成立，列表会在第一页静默结束。
     */
    @Test
    fun `空字符串 articleTime 回退到 createdAt`() {
        val filter = ArticleFilter(sort = SortField.ARTICLE_TIME)
        val row = item(articleTime = "", createdAt = "2026-01-02T03:04:05.000Z")
        assertEquals("2026-01-02T03:04:05.000Z", cursor(filter, row))
    }

    @Test
    fun `有值的 articleTime 优先于 createdAt`() {
        val filter = ArticleFilter(sort = SortField.ARTICLE_TIME)
        val row = item(articleTime = "2025-12-31T00:00:00.000Z", createdAt = "2026-01-02T03:04:05.000Z")
        assertEquals("2025-12-31T00:00:00.000Z", cursor(filter, row))
    }

    @Test
    fun `articleTime 为 null 时用 createdAt`() {
        val filter = ArticleFilter(sort = SortField.ARTICLE_TIME)
        val row = item(articleTime = null, createdAt = "2026-01-02T03:04:05.000Z")
        assertEquals("2026-01-02T03:04:05.000Z", cursor(filter, row))
    }

    @Test
    fun `两个时间都为空时游标是空串而不是 null`() {
        val filter = ArticleFilter(sort = SortField.ARTICLE_TIME)
        assertEquals("", cursor(filter, item()))
    }

    @Test
    fun `按采集时间排序只认 createdAt`() {
        val filter = ArticleFilter(sort = SortField.CREATED_AT)
        val row = item(articleTime = "2025-12-31T00:00:00.000Z", createdAt = "2026-01-02T03:04:05.000Z")
        assertEquals("2026-01-02T03:04:05.000Z", cursor(filter, row))
    }

    @Test
    fun `按 id 排序时游标是 id 的字符串`() {
        val filter = ArticleFilter(sort = SortField.ID)
        assertEquals("42", cursor(filter, item(id = 42L)))
    }

    // ---------------------------------------------------------------- LIKE 转义

    @Test
    fun `百分号下划线和反斜杠都会被转义`() {
        assertEquals("100\\%", ArticleDao.escapeLike("100%"))
        assertEquals("a\\_b", ArticleDao.escapeLike("a_b"))
        assertEquals("c\\\\d", ArticleDao.escapeLike("c\\d"))
    }

    @Test
    fun `普通中文关键词不需要转义`() {
        assertEquals("斗罗大陆", ArticleDao.escapeLike("斗罗大陆"))
    }

    // ---------------------------------------------------------------- 库结构校验

    private val fullColumns = listOf(
        "id", "title", "url", "author", "summary", "content", "rawHtml", "extra",
        "coverUrl", "detailStatus", "articleTime", "createdAt", "siteId", "categoryId",
        "updatedAt", "taskId"
    )

    @Test
    fun `列齐全时没有缺失`() {
        assertTrue(ImportService.missingColumns(fullColumns).isEmpty())
    }

    @Test
    fun `缺少读取必需的列会被点名`() {
        val missing = ImportService.missingColumns(fullColumns - listOf("summary", "coverUrl"))
        assertEquals(listOf("summary", "coverUrl"), missing)
    }

    /** updatedAt / taskId 只用于撤销，缺了应该放行（撤销时按实际列降级） */
    @Test
    fun `缺少可选列不算不兼容`() {
        val missing = ImportService.missingColumns(fullColumns - listOf("updatedAt", "taskId"))
        assertTrue(missing.isEmpty())
    }
}
