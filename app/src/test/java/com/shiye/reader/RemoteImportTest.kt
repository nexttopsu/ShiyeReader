package com.shiye.reader

import com.shiye.reader.data.ImportException
import com.shiye.reader.data.RemoteImportService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯 JVM 单测：地址规范化与文件名推断（不涉及网络和 Android 运行时） */
class RemoteImportTest {

    @Test
    fun `无 scheme 的局域网地址补成 http`() {
        assertEquals("http://192.168.1.5:8000/shiye.db", RemoteImportService.normalize("192.168.1.5:8000/shiye.db"))
        assertEquals("http://nas.local/a.db", RemoteImportService.normalize("  nas.local/a.db  "))
    }

    @Test
    fun `http 与 https 原样保留`() {
        assertEquals("https://example.com/a.db", RemoteImportService.normalize("https://example.com/a.db"))
        assertEquals("http://10.0.2.2:8000/a.db", RemoteImportService.normalize("http://10.0.2.2:8000/a.db"))
    }

    @Test
    fun `非 http scheme 被拒绝`() {
        for (bad in listOf("ftp://example.com/a.db", "file:///sdcard/a.db", "content://x/y.db")) {
            val error = runCatching { RemoteImportService.normalize(bad) }.exceptionOrNull()
            assertTrue("$bad 应该被拒绝，实际是 $error", error is ImportException)
        }
    }

    @Test
    fun `空链接和缺 host 被拒绝`() {
        for (bad in listOf("", "   ", "http://", "https:///path.db")) {
            val error = runCatching { RemoteImportService.normalize(bad) }.exceptionOrNull()
            assertTrue("[$bad] 应该被拒绝，实际是 $error", error is ImportException)
        }
    }

    @Test
    fun `中文输入法输入的全角符号会被折成半角`() {
        assertEquals(
            "http://192.168.1.5:8000/a.db",
            RemoteImportService.normalize("http：／／192.168.1.5：8000／a.db")
        )
        assertEquals(
            "http://10.0.2.2:8001/big.db",
            RemoteImportService.normalize("http：／／10。0。2。2：8001／big。db")
        )
    }

    @Test
    fun `文件名取 URL 最后一段`() {
        assertEquals("sample-large.db", RemoteImportService.fileNameFor("http://1.2.3.4:8000/db/sample-large.db"))
        assertEquals("a.db", RemoteImportService.fileNameFor("http://1.2.3.4:8000/a.db?token=1"))
    }

    @Test
    fun `没有扩展名时补 db`() {
        assertEquals("shiyedb.db", RemoteImportService.fileNameFor("http://1.2.3.4:8000/shiyedb"))
        assertEquals("扫码导入.db", RemoteImportService.fileNameFor("http://1.2.3.4:8000/"))
    }

    @Test
    fun `Content-Disposition 优先于 URL`() {
        assertEquals(
            "我的库.db",
            RemoteImportService.fileNameFor(
                "http://1.2.3.4:8000/download",
                "attachment; filename=\"我的库.db\""
            )
        )
        assertEquals(
            "采集数据.db",
            RemoteImportService.fileNameFor(
                "http://1.2.3.4:8000/download",
                "attachment; filename*=UTF-8''%E9%87%87%E9%9B%86%E6%95%B0%E6%8D%AE.db"
            )
        )
    }

    @Test
    fun `非法字符被替换且长度受限`() {
        val name = RemoteImportService.fileNameFor("http://1.2.3.4:8000/a%3Ab%3Fc.db")
        assertTrue("实际名字：$name", name.none { it in "\\/:*?\"<>|" })

        val long = RemoteImportService.fileNameFor("http://1.2.3.4:8000/" + "x".repeat(200) + ".db")
        assertTrue("长度应该受限，实际 ${long.length}", long.length <= 60)
        assertTrue(long.endsWith(".db"))
    }
}
