package com.shiye.reader

import androidx.compose.ui.graphics.Color
import com.shiye.reader.ui.html.Html
import com.shiye.reader.ui.html.HtmlBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HTML 正文里的「段」：`<p>` 是最常见的一种，但采集数据里还有 `<br><br>`、
 * 甚至纯 `\n` 撑出来的分段。切不出来时整篇会粘成一块、段间距消失，所以钉住。
 */
class HtmlParagraphTest {

    private val linkColor = Color(0xFF6750A4)

    private fun paragraphs(html: String): List<String> =
        Html.parse(html, linkColor)
            .filterIsInstance<HtmlBlock.Paragraph>()
            .map { it.text.text }

    private val p1 = "第一段：地铁里没有信号，飞机上关掉网络。"
    private val p2 = "第二段：所有关联查询都用 LEFT JOIN，取不到名字就显示未知来源。"
    private val p3 = "第三段：分页用 keyset 而不是 OFFSET，深页不会变慢。"

    @Test
    fun `p 标签一段一块`() {
        assertEquals(listOf(p1, p2, p3), paragraphs("<p>$p1</p><p>$p2</p><p>$p3</p>"))
    }

    @Test
    fun `br 撑出来的空行也拆成段落`() {
        val out = paragraphs("$p1<br><br>$p2<br><br>$p3")
        assertEquals(3, out.size)
        assertEquals(listOf(p1, p2, p3), out)
    }

    @Test
    fun `单个 br 一段时按句末标点判定`() {
        val out = paragraphs("$p1<br>$p2<br>$p3")
        assertEquals(listOf(p1, p2, p3), out)
    }

    @Test
    fun `br 硬折行不拆成多段`() {
        val html = "这一行是被宽度折断的，结尾没有标点<br>" +
            "接着上一句继续往下写，这一段还没说完<br>" +
            "所以整块应当保持为一段"
        val out = paragraphs(html)
        assertEquals(1, out.size)
        assertTrue(out[0].contains("\n"))
    }

    @Test
    fun `空段落不会产生空块`() {
        val out = paragraphs("<p>$p1</p><p><br></p><p>$p2</p>")
        assertEquals(listOf(p1, p2), out)
    }

    @Test
    fun `后续段落保留全角缩进`() {
        // 中文小说习惯用两个全角空格缩进，拆段时不能被当成空白裁掉
        val out = paragraphs("$p1<br>　　$p2<br>　　$p3")
        assertEquals(listOf(p1, "　　$p2", "　　$p3"), out)
    }
}
