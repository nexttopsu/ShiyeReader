package com.shiye.reader

import androidx.compose.ui.graphics.Color
import com.shiye.reader.ui.html.Html
import com.shiye.reader.ui.html.HtmlBlock
import com.shiye.reader.ui.html.decodeEntities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 正文 HTML 解析的单元测试。解析器是纯 Kotlin（不碰 android.*），
 * 所以在 JVM 上直接跑，不需要模拟器。
 */
class HtmlTest {

    private val link = Color(0xFF2F6F5E)

    private fun parse(html: String, base: String? = null) = Html.parse(html, link, base)

    @Test
    fun `普通段落按顺序拆成 block`() {
        val blocks = parse("<p>第一段</p><p>第二段</p>")
        assertEquals(2, blocks.size)
        assertEquals("第一段", (blocks[0] as HtmlBlock.Paragraph).text.text)
        assertEquals("第二段", (blocks[1] as HtmlBlock.Paragraph).text.text)
    }

    @Test
    fun `段落内的空行也拆段`() {
        // 真实数据里经常是「纯文本塞进 <p>」，空行是唯一的分段线索
        val blocks = parse("<p>第一段\n\n第二段</p>")
        assertEquals(2, blocks.size)
        assertEquals("第一段", (blocks[0] as HtmlBlock.Paragraph).text.text)
        assertEquals("第二段", (blocks[1] as HtmlBlock.Paragraph).text.text)
    }

    @Test
    fun `br 保留为段内换行`() {
        val blocks = parse("<p>第一行<br>第二行</p>")
        assertEquals(1, blocks.size)
        assertTrue((blocks[0] as HtmlBlock.Paragraph).text.text.contains("\n"))
    }

    @Test
    fun `标题层级被保留`() {
        val blocks = parse("<h2>小节</h2><p>正文</p>")
        val heading = blocks[0] as HtmlBlock.Heading
        assertEquals(2, heading.level)
        assertEquals("小节", heading.text.text)
    }

    @Test
    fun `加粗与斜体产生 spanStyle`() {
        val blocks = parse("<p>普通 <strong>加粗</strong> 和 <em>斜体</em></p>")
        val text = (blocks[0] as HtmlBlock.Paragraph).text
        assertEquals("普通 加粗 和 斜体", text.text)
        assertTrue("应该至少有 2 段样式", text.spanStyles.size >= 2)
    }

    @Test
    fun `链接保留 href 且只覆盖链接文字`() {
        val blocks = parse("""<p>详见 <a href="https://example.com/a">这篇文章</a> 的说明</p>""")
        val text = (blocks[0] as HtmlBlock.Paragraph).text
        assertEquals("详见 这篇文章 的说明", text.text)
        val links = text.getLinkAnnotations(0, text.length)
        assertEquals(1, links.size)
        val url = (links.first().item as androidx.compose.ui.text.LinkAnnotation.Url).url
        assertEquals("https://example.com/a", url)
        // 链接区间应当只覆盖「这篇文章」
        val start = text.text.indexOf("这篇文章")
        assertEquals(start, links.first().start)
        assertEquals(start + 4, links.first().end)
    }

    @Test
    fun `无序列表与有序列表的编号和层级`() {
        val blocks = parse(
            "<ul><li>甲</li><li>乙<ul><li>丙</li></ul></li></ul><ol><li>一</li><li>二</li></ol>"
        )
        val items = blocks.filterIsInstance<HtmlBlock.ListItem>()
        assertEquals(5, items.size)
        assertFalse(items[0].ordered)
        assertEquals(0, items[0].depth)
        assertEquals(1, items[2].depth)
        assertTrue(items[3].ordered)
        assertEquals(1, items[3].number)
        assertEquals(2, items[4].number)
    }

    @Test
    fun `引用块与代码块`() {
        val blocks = parse("<blockquote>引用的话</blockquote><pre><code>val a = 1\nval b = 2</code></pre>")
        assertEquals("引用的话", (blocks[0] as HtmlBlock.Quote).text.text)
        val code = blocks[1] as HtmlBlock.CodeBlock
        assertTrue(code.text.contains("val a = 1"))
        assertTrue(code.text.contains("\n"))
    }

    @Test
    fun `图片取绝对地址 相对地址按 base 解析 无法解析则丢弃`() {
        val abs = parse("""<p>前</p><img src="https://cdn.example.com/a.png" alt="图注">""")
        assertEquals("https://cdn.example.com/a.png", (abs.last() as HtmlBlock.Image).url)
        assertEquals("图注", (abs.last() as HtmlBlock.Image).alt)

        val relative = parse("""<img src="/img/b.png">""", base = "https://example.com/post/1")
        assertEquals("https://example.com/img/b.png", (relative[0] as HtmlBlock.Image).url)

        val unresolved = parse("""<img src="c.png">""", base = null)
        assertTrue(unresolved.isEmpty())
    }

    @Test
    fun `script style nav 等非正文节点被剥掉`() {
        val html = """
            <article>
              <nav>导航文字</nav>
              <script>var x = 1 < 2;</script>
              <style>.a{color:red}</style>
              <p>真正的正文</p>
            </article>
        """.trimIndent()
        val blocks = parse(Html.bodyOf(html))
        assertEquals(1, blocks.size)
        assertEquals("真正的正文", (blocks[0] as HtmlBlock.Paragraph).text.text)
    }

    @Test
    fun `bodyOf 优先取 article 再取 main 再取 body`() {
        assertEquals("A", Html.bodyOf("<html><body><article>A</article></body></html>").trim())
        assertEquals("B", Html.bodyOf("<html><body><main>B</main></body></html>").trim())
        assertEquals("C", Html.bodyOf("<html><body>C</body></html>").trim())
        // 没有容器标签时整段返回
        assertEquals("<p>D</p>", Html.bodyOf("<p>D</p>").trim())
    }

    @Test
    fun `实体被解码`() {
        assertEquals("a & b < c > d \"e\" 'f'\u00A0空格", decodeEntities("a &amp; b &lt; c &gt; d &quot;e&quot; &#39;f&#39;&nbsp;空格"))
        assertEquals("—…·", decodeEntities("&mdash;&hellip;&middot;"))
        assertEquals("A", decodeEntities("&#65;"))
        // 不认识的原样保留
        assertEquals("&unknown;", decodeEntities("&unknown;"))
    }

    @Test
    fun `纯文本不会被误判成 HTML`() {
        assertFalse(Html.looksLikeHtml(null))
        assertFalse(Html.looksLikeHtml(""))
        assertFalse(Html.looksLikeHtml("这段是纯文本，没有标签"))
        assertFalse(Html.looksLikeHtml("a < b 且 c > d"))
        assertTrue(Html.looksLikeHtml("<p>有标签</p>"))
        assertTrue(Html.looksLikeHtml("前文<br>后文"))
    }

    @Test
    fun `未闭合标签与脏数据不崩`() {
        val blocks = parse("<p>没闭合<div><span><a href=\"\">链接</a>")
        assertTrue(blocks.isNotEmpty())
        val dangling = parse("文本 < 3 且 <")
        assertTrue(dangling.isNotEmpty())
    }

    @Test
    fun `空内容返回空列表`() {
        assertTrue(parse("").isEmpty())
        assertTrue(parse("<p>   </p>").isEmpty())
        assertTrue(parse("<div><p>\n\n</p></div>").isEmpty())
    }
}
