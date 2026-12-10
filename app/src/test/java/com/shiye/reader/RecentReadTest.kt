package com.shiye.reader

import com.shiye.reader.data.RecentRead
import com.shiye.reader.data.addRecent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 最近阅读的插入规则：去重、最新在前、超上限从最早的开始丢。
 * 这几条错了界面不会报错，只会「少一篇 / 顺序不对」，所以单独钉住。
 */
class RecentReadTest {

    private fun ids(list: List<RecentRead>) = list.map { it.articleId }

    @Test
    fun `new read goes to the front`() {
        val list = mutableListOf<RecentRead>()
        addRecent(list, 1, 100L, 50)
        addRecent(list, 2, 200L, 50)
        addRecent(list, 3, 300L, 50)
        assertEquals(listOf(3L, 2L, 1L), ids(list))
        assertEquals(listOf(300L, 200L, 100L), list.map { it.at })
    }

    @Test
    fun `reopening the same article keeps one entry and moves it up`() {
        val list = mutableListOf<RecentRead>()
        addRecent(list, 1, 100L, 50)
        addRecent(list, 2, 200L, 50)
        addRecent(list, 1, 300L, 50)
        assertEquals(listOf(1L, 2L), ids(list))
        assertEquals(300L, list.first().at)
    }

    @Test
    fun `oldest falls out when over the limit`() {
        val list = mutableListOf<RecentRead>()
        for (i in 1..50) addRecent(list, i.toLong(), i.toLong(), 50)
        assertEquals(50, list.size)
        assertEquals(50L, list.first().articleId)

        addRecent(list, 51, 51L, 50)
        assertEquals(50, list.size)
        assertEquals(51L, list.first().articleId)
        // 最早打开的那篇（1）被挤出去了
        assertTrue(list.none { it.articleId == 1L })
        assertEquals(2L, list.last().articleId)
    }

    @Test
    fun `the same article never grows the list`() {
        val list = mutableListOf<RecentRead>()
        repeat(100) { addRecent(list, 7, it.toLong(), 50) }
        assertEquals(1, list.size)
        assertEquals(99L, list.first().at)
    }
}
