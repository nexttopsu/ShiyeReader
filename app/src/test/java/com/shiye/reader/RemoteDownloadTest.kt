package com.shiye.reader

import com.shiye.reader.data.ImportException
import com.shiye.reader.data.RemoteImportService
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files

/** 用 JDK 自带的 HttpServer 验证下载、错误处理与断流重试，不依赖真机/模拟器 */
class RemoteDownloadTest {

    private lateinit var server: HttpServer
    private lateinit var dir: File

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        dir = Files.createTempDirectory("shiye-dl").toFile()
    }

    @After
    fun tearDown() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"

    private fun sqliteBytes(size: Int): ByteArray {
        val data = ByteArray(size) { (it % 251).toByte() }
        val header = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
        header.copyInto(data, 0)
        return data
    }

    private fun respond(exchange: HttpExchange, code: Int, body: ByteArray) {
        exchange.sendResponseHeaders(code, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }

    @Test
    fun `完整下载并回调进度`() {
        val payload = sqliteBytes(2 * 1024 * 1024)
        server.createContext("/ok.db") { respond(it, 200, payload) }

        val progress = mutableListOf<Pair<Long, Long?>>()
        val file = runBlocking {
            RemoteImportService.downloadTo(dir, url("/ok.db")) { bytes, total ->
                progress += bytes to total
            }
        }

        assertEquals(payload.size.toLong(), file.length())
        assertEquals(payload.size.toLong(), progress.last().first)
        assertEquals(payload.size.toLong(), progress.last().second)
        assertTrue(file.name.endsWith(".db"))
    }

    @Test
    fun `404 给出可读提示`() {
        server.createContext("/missing.db") { it.sendResponseHeaders(404, -1); it.close() }
        val error = runCatching {
            runBlocking { RemoteImportService.downloadTo(dir, url("/missing.db")) }
        }.exceptionOrNull()
        assertTrue(error is ImportException)
        assertTrue(error!!.message!!.contains("链接无效"))
    }

    @Test
    fun `下载到的不是 SQLite 会被拒绝`() {
        server.createContext("/notdb.db") { respond(it, 200, "hello world, not a database".toByteArray()) }
        val error = runCatching {
            runBlocking { RemoteImportService.downloadTo(dir, url("/notdb.db")) }
        }.exceptionOrNull()
        assertTrue(error is ImportException)
        assertTrue(error!!.message!!.contains("不是 SQLite"))
    }

    @Test
    fun `断流后自动重试并完成`() {
        val payload = sqliteBytes(1024 * 1024)
        var calls = 0
        server.createContext("/flaky.db") { exchange ->
            calls++
            if (calls == 1) {
                // 声明完整长度，只写一半就断开，模拟局域网中途断流
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.write(payload, 0, payload.size / 2)
                exchange.responseBody.flush()
                exchange.close()
            } else {
                respond(exchange, 200, payload)
            }
        }

        val file = runBlocking { RemoteImportService.downloadTo(dir, url("/flaky.db")) }

        assertEquals(2, calls)
        assertEquals(payload.size.toLong(), file.length())
    }

    @Test
    fun `重复失败时给出网络中断提示`() {
        server.createContext("/broken.db") { exchange ->
            exchange.sendResponseHeaders(200, 1024 * 1024L)
            exchange.responseBody.write(ByteArray(1024))
            exchange.responseBody.flush()
            exchange.close()
        }
        val error = runCatching {
            runBlocking { RemoteImportService.downloadTo(dir, url("/broken.db")) }
        }.exceptionOrNull()
        assertTrue(error is ImportException)
        assertTrue(error!!.message!!.contains("重试"))
    }
}
