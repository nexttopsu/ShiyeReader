package com.shiye.reader

import com.shiye.reader.data.ArticleDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 正文分段。真实数据里同时存在「空行分段」「一行一段」「按宽度硬折行」三种形态，
 * 切错的表现是段间距消失或一句话被拆成两段，界面上没有报错，所以单独钉住。
 */
class ParagraphSplitTest {

    private fun detail(content: String?) = ArticleDetail(
        id = 1L,
        title = "标题",
        url = null,
        author = null,
        summary = null,
        content = content,
        rawHtml = null,
        extra = null,
        coverUrl = null,
        articleTime = null,
        createdAt = null,
        detailStatus = null,
        siteName = null,
        siteDomain = null,
        categoryName = null
    )

    private val p1 = "第一段：地铁里没有信号，飞机上关掉网络，深夜不想被打扰。"
    private val p2 = "第二段：真实数据永远是脏的，所以所有关联查询都用 LEFT JOIN。"
    private val p3 = "第三段：分页用 keyset 而不是 OFFSET，深页不会变慢。"

    @Test
    fun `空行分段`() {
        val out = detail("$p1\n\n$p2\n\n$p3").paragraphs
        assertEquals(listOf(p1, p2, p3), out)
    }

    @Test
    fun `CRLF 空行也能分段`() {
        val out = detail("$p1\r\n\r\n$p2").paragraphs
        assertEquals(listOf(p1, p2), out)
    }

    @Test
    fun `NBSP 撑起来的空行同样算分隔`() {
        val out = detail("$p1\n\u00A0\n$p2").paragraphs
        assertEquals(listOf(p1, p2), out)
    }

    @Test
    fun `一行一段时按行切分`() {
        val out = detail("$p1\n$p2\n$p3").paragraphs
        assertEquals(listOf(p1, p2, p3), out)
    }

    @Test
    fun `硬折行不拆成多段`() {
        // 每行都在句子中间断开、行尾没有句末标点 —— 这是排版折行，不是分段
        val wrapped = "这一行是被宽度折断的，结尾没有标点\n接着上一句继续往下写，这一段还没说完\n所以整块应当保持为一段"
        val out = detail(wrapped).paragraphs
        assertEquals(1, out.size)
        assertTrue(out[0].contains("\n"))
    }

    @Test
    fun `单行正文就是一段`() {
        assertEquals(listOf(p1), detail(p1).paragraphs)
    }

    @Test
    fun `空正文没有段落`() {
        assertTrue(detail(null).paragraphs.isEmpty())
        assertTrue(detail("   \n\n  ").paragraphs.isEmpty())
    }
}
