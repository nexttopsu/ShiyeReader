package com.shiye.reader

import com.shiye.reader.data.splitSentenceParagraphs
import com.shiye.reader.ui.html.Html
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「逐句分段」解析方式。
 *
 * 这套规则的卖点是**结果可预期**：换行符一律分段、每行再按句末标点切断。
 * 因此测试重点不是「分得好不好看」，而是边界别出错：
 * 连续标点（…… !!!）、句末引号归属、小数/版本号的点号、空行、无标点长文。
 */
class SentenceSplitTest {

    @Test
    fun `换行即分段`() {
        val out = splitSentenceParagraphs("第一行\n第二行\n第三行")
        assertEquals(listOf("第一行", "第二行", "第三行"), out)
    }

    @Test
    fun `一行多句按句号切开`() {
        val out = splitSentenceParagraphs("他推开门。屋里没有人！你确定？")
        assertEquals(listOf("他推开门。", "屋里没有人！", "你确定？"), out)
    }

    @Test
    fun `省略号整体算一个句末`() {
        val out = splitSentenceParagraphs("他想了很久…………然后摇头。")
        assertEquals(listOf("他想了很久…………", "然后摇头。"), out)
    }

    @Test
    fun `标点连排只切一次`() {
        // 「！」「？”」「。”」这类连排，不能切出中间的空段
        assertEquals(
            listOf("“快跑！”", "“谁？”", "“走吧。”"),
            splitSentenceParagraphs("“快跑！”“谁？”“走吧。”")
        )
        assertEquals(listOf("真的吗？！", "太好了！！！"), splitSentenceParagraphs("真的吗？！太好了！！！"))
    }

    @Test
    fun `标点与引号交替也只有一个断点`() {
        assertEquals(listOf("他摇头。”！", "众人哗然。"), splitSentenceParagraphs("他摇头。”！众人哗然。"))
    }

    @Test
    fun `只有标点的碎片并回上一段`() {
        val out = splitSentenceParagraphs("他说完就走。！")
        assertEquals(listOf("他说完就走。！"), out)
    }

    @Test
    fun `句末引号跟着前一句`() {
        val out = splitSentenceParagraphs("“走吧。”他说。")
        assertEquals(listOf("“走吧。”", "他说。"), out)
    }

    @Test
    fun `小数和版本号不断句`() {
        val out = splitSentenceParagraphs("圆周率约等于3.14。版本v1.2.3已发布。")
        assertEquals(listOf("圆周率约等于3.14。", "版本v1.2.3已发布。"), out)
    }

    @Test
    fun `没有标点的长文不会被切碎`() {
        val blob = "这一段完全没有标点于是它只能保持完整"
        assertEquals(listOf(blob), splitSentenceParagraphs(blob))
    }

    @Test
    fun `空行与全角缩进被清掉`() {
        val out = splitSentenceParagraphs("\u3000\u3000第一句。\n\n\u3000\u3000第二句。")
        assertEquals(listOf("第一句。", "第二句。"), out)
    }

    @Test
    fun `最后一句没有句末标点也保留`() {
        val out = splitSentenceParagraphs("第一句。第二句没写完")
        assertEquals(listOf("第一句。", "第二句没写完"), out)
    }

    @Test
    fun `分号也断句`() {
        val out = splitSentenceParagraphs("甲说要去；乙说算了。")
        assertEquals(listOf("甲说要去；", "乙说算了。"), out)
    }

    @Test
    fun `空白输入返回空`() {
        assertTrue(splitSentenceParagraphs(null).isEmpty())
        assertTrue(splitSentenceParagraphs("   \n\n  ").isEmpty())
    }

    // ---------------------------------------------------------------- HTML → 纯净文本

    @Test
    fun `br 与块级标签变成换行`() {
        val text = Html.toPlainText("<div>第一句<br>第二句</div><p>第三句</p>")
        assertEquals(listOf("第一句", "第二句", "第三句"), splitSentenceParagraphs(text))
    }

    @Test
    fun `空 p 充当分隔符时不会把两段粘连`() {
        // 真实数据的主流形态：<p></p> 当分隔符，正文是裸文本
        val html = "<p>甲段内容</p>乙段内容<p></p>丙段内容"
        assertEquals(listOf("甲段内容", "乙段内容", "丙段内容"), splitSentenceParagraphs(Html.toPlainText(html)))
    }

    @Test
    fun `行内标签不插空格`() {
        val text = Html.toPlainText("<p>他<b>说</b>道：<span>好</span>。</p>")
        assertEquals("他说道：好。", text.trim())
    }

    @Test
    fun `实体解码并去掉图片`() {
        val text = Html.toPlainText("<p>A&amp;B&nbsp;&nbsp;公司<img src=\"x.png\"></p>")
        assertEquals("A&B 公司", text.replace('\u00A0', ' ').trim())
    }

    @Test
    fun `script style nav 等噪声不进入正文`() {
        val html = "<html><head><style>p{color:red}</style></head><body>" +
            "<nav>首页 关于</nav><article><p>正文一句。</p></article></body></html>"
        assertEquals(listOf("正文一句。"), splitSentenceParagraphs(Html.toPlainText(html)))
    }
}
