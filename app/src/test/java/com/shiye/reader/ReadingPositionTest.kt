package com.shiye.reader

import com.shiye.reader.data.ReadingPosition
import com.shiye.reader.ui.articles.readFraction
import com.shiye.reader.ui.articles.resumeAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 「下次打开还在上次读到的位置」靠的是这套换算：条目总数一致就走精确下标，
 * 不一致（切过解析方式、文章被重新采集）就按读过的比例落点。
 *
 * 这段算错了在界面上不会报错，只会安静地把人送回页首或者扔到文末，
 * 所以把边界单独钉住。
 */
class ReadingPositionTest {

    /** 列表结构：2 个固定头（信息条 + 分隔线）+ 正文 N 项 + 2 个固定尾（页脚 + 留白） */
    private fun total(content: Int) = content + 4

    @Test
    fun `条目数一致时下标和偏移原样保留`() {
        val saved = ReadingPosition(index = 120, offset = 340, total = total(1000))
        val (index, offset) = resumeAt(saved, 1000)
        assertEquals(120, index)
        assertEquals(340, offset)
    }

    @Test
    fun `没有记录就从头开始`() {
        assertEquals(0 to 0, resumeAt(null, 1000))
        assertEquals(0 to 0, resumeAt(ReadingPosition(50, 10, total(80)), 0))
    }

    @Test
    fun `下标越界时夹到最后一段正文，不会落到页脚`() {
        // 1000 项正文的最后一项下标是 2 + 1000 - 1 = 1001
        val saved = ReadingPosition(index = 5000, offset = 0, total = total(1000))
        val (index, _) = resumeAt(saved, 1000)
        assertEquals(1001, index)
    }

    @Test
    fun `条目数变了按读过的比例换算`() {
        // 上次读到 500 项正文里的第 240 项（下标 242）→ 约 48%
        val saved = ReadingPosition(index = 242, offset = 200, total = total(500))
        val (index, offset) = resumeAt(saved, 1000)
        assertEquals(2 + 480, index)
        assertEquals(0, offset) // 分段变了，项内偏移没有可比性
    }

    @Test
    fun `条目变少也不会掉到页首`() {
        val saved = ReadingPosition(index = 900, offset = 0, total = total(1000))
        val (index, offset) = resumeAt(saved, 200)
        // 900/1000 的位置落在 200 项正文的后段，绝不是页首
        assertEquals(2 + 179, index)
        assertEquals(0, offset)
    }

    @Test
    fun `页首附近的记录仍然落在页首附近`() {
        val saved = ReadingPosition(index = 2, offset = 0, total = total(500))
        val (index, _) = resumeAt(saved, 40)
        assertEquals(2, index)
    }

    @Test
    fun `旧版本没有 total 的记录按比例换算而不是丢弃`() {
        val saved = ReadingPosition(index = 52, offset = 0, total = 0)
        val (index, _) = resumeAt(saved, 100)
        assertEquals(2, index) // 读不出原来有多长，按最保守的落点处理
    }

    @Test
    fun `没有位置记录时不给已读进度`() {
        assertNull(readFraction(null))
    }

    @Test
    fun `已读比例只算正文，头尾固定项不算`() {
        // 100 项正文的第 1 项：下标 2 → 1/100
        assertEquals(0.01f, readFraction(ReadingPosition(2, 0, total(100)))!!, 0.0001f)
        // 读到第 50 项：下标 51 → 50/100
        assertEquals(0.5f, readFraction(ReadingPosition(51, 800, total(100)))!!, 0.0001f)
        // 最后一项：下标 101 → 100/100
        assertEquals(1f, readFraction(ReadingPosition(101, 0, total(100)))!!, 0.0001f)
    }

    @Test
    fun `已读比例夹在 0 到 1 之间`() {
        // 下标越界（文章被重新采集过）不能算出 120% 这种进度条放不下的值
        assertEquals(1f, readFraction(ReadingPosition(9999, 0, total(10)))!!, 0.0001f)
        // 只滑过信息条、还没进正文：不给进度（否则界面上会出现「读到 1%」这种噪音）
        assertNull(readFraction(ReadingPosition(1, 9, total(4))))
        assertNull(readFraction(ReadingPosition(0, 0, total(10))))
    }
}
