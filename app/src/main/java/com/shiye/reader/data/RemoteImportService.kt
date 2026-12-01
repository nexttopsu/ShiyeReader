package com.shiye.reader.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLDecoder
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.coroutines.coroutineContext

/**
 * 扫码/链接导入：把一个 http(s) 地址上的 .db 下载到缓存目录，再交给 [ImportService] 做完整校验。
 *
 * 这里只负责「拿到一个本地文件」，安全性（SQLite 文件头、quick_check、article 表）全部复用导入流程，
 * 不因为是远程下载就放宽标准。
 */
object RemoteImportService {

    private const val TAG = "RemoteImport"

    /** 上限 1 GB：真实数据库远小于这个值，防止误扫到镜像/安装包把手机塞满 */
    private const val MAX_BYTES = 1024L * 1024 * 1024
    private const val CONNECT_TIMEOUT = 10_000
    private const val READ_TIMEOUT = 30_000
    private const val BUFFER_SIZE = 64 * 1024
    private const val MAX_ATTEMPTS = 3
    private const val SQLITE_HEADER = "SQLite format 3\u0000"
    private val SQLITE_HEADER_BYTES = SQLITE_HEADER.toByteArray(Charsets.US_ASCII)
    /**
     * 规范化用户/二维码给出的地址：
     * - 允许省略 scheme（`192.168.1.5:8000/a.db`），补成 http
     * - 只接受 http / https
     */
    fun normalize(raw: String): String {
        val text = foldFullWidth(raw).trim()
        if (text.isEmpty()) throw ImportException("链接是空的")
        val hasScheme = text.contains("://")
        val withScheme = when {
            text.startsWith("http://", ignoreCase = true) -> text
            text.startsWith("https://", ignoreCase = true) -> text
            hasScheme -> throw ImportException("只支持 http / https 链接")
            else -> "http://$text"
        }
        val uri = runCatching { java.net.URI(withScheme) }.getOrNull()
        if (uri == null || uri.host.isNullOrBlank()) {
            throw ImportException("这不是有效的下载链接")
        }
        return withScheme
    }

    /**
     * 中文输入法很容易把 `:` `.` `/` 输成全角，粘贴过来也一样。
     * 这里统一折成半角，避免用户看到「链接格式不对」却找不到原因。
     */
    fun foldFullWidth(text: String): String = buildString(text.length) {
        for (ch in text) {
            when {
                ch.code in 0xFF01..0xFF5E -> append((ch.code - 0xFEE0).toChar())
                ch == '\u3000' -> append(' ')
                ch == '。' -> append('.')
                ch == '、' -> append(',')
                else -> append(ch)
            }
        }
    }

    /**
     * 推断落盘文件名：优先 Content-Disposition，其次 URL 路径最后一段。
     * 统一补 .db 后缀，并过滤掉文件系统不接受的字符。
     */
    fun fileNameFor(url: String, contentDisposition: String? = null): String {
        val fromHeader = contentDisposition?.let { parseDisposition(it) }
        val fromUrl = runCatching {
            val path = java.net.URI(url).path.orEmpty()
            URLDecoder.decode(path.substringAfterLast('/'), "UTF-8")
        }.getOrNull()

        val candidate = fromHeader?.takeIf { it.isNotBlank() }
            ?: fromUrl?.takeIf { it.isNotBlank() }
            ?: "扫码导入.db"

        var name = candidate
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trim('.')
        if (name.isBlank()) name = "扫码导入.db"
        if (name.length > 60) name = name.take(56) + ".db"
        if (!ImportService.looksLikeDbFile(name)) name += ".db"
        return name
    }

    private fun parseDisposition(header: String): String? {
        // filename*=UTF-8''%E5%90%8D.db 优先于 filename="name.db"
        val extended = Regex("filename\\*\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(header)?.groupValues?.get(1)
        if (extended != null) {
            val value = extended.trim().trim('"')
            val encoded = value.substringAfter("''", value)
            return runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()
        }
        val plain = Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(header)?.groupValues?.get(1)
        return plain?.trim()?.trim('"')
    }

    /**
     * 下载到 cacheDir/remote-import/ 下的文件。调用方负责在用完后删除。
     * [onProgress] 在 IO 线程回调（已做节流，约每 150ms 一次）。
     *
     * 局域网传大库偶尔会中途断流，这里对网络类错误自动重试，业务错误
     * （404、不是 SQLite）不重试，避免白等。
     */
    suspend fun download(
        context: Context,
        rawUrl: String,
        onProgress: (bytes: Long, total: Long?) -> Unit = { _, _ -> }
    ): File {
        // Android 17+ 没有局域网权限时连接会被系统掐断，只表现为超时；先给一句能看懂的提示
        if (!LocalNetworkAccess.granted(context)) throw ImportException(LocalNetworkAccess.DENIED_HINT)
        return downloadTo(File(context.cacheDir, "remote-import"), rawUrl, onProgress)
    }

    /** 与 [download] 相同，但目录由调用方给出（便于单测直接指向临时目录） */
    internal suspend fun downloadTo(
        dir: File,
        rawUrl: String,
        onProgress: (bytes: Long, total: Long?) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val url = normalize(rawUrl)
        dir.mkdirs()
        cleanDir(dir)

        var lastError: Exception? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            try {
                return@withContext downloadOnce(url, dir, onProgress)
            } catch (e: ImportException) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "download attempt $attempt failed", e)
                cleanDir(dir)
                if (attempt < MAX_ATTEMPTS) delay(500L * attempt)
            }
        }

        throw ImportException(
            when (val e = lastError) {
                is UnknownHostException -> "找不到服务器，请确认手机和电脑连在同一个网络"
                is SocketTimeoutException ->
                    "连接超时。请确认手机和电脑连在同一个 Wi-Fi；若已连同一个网络，请检查 设置 → 应用 → 拾页 → 权限 里的「附近的设备」是否已允许"
                is SSLException -> "安全连接失败，如果是自建服务请改用 http"
                else -> "网络中断，重试 $MAX_ATTEMPTS 次仍未成功${e?.message?.let { "（$it）" } ?: ""}"
            }
        )
    }

    private suspend fun downloadOnce(
        url: String,
        dir: File,
        onProgress: (bytes: Long, total: Long?) -> Unit
    ): File {
        var conn: HttpURLConnection? = null
        var target: File? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT
                readTimeout = READ_TIMEOUT
                instanceFollowRedirects = true
                setRequestProperty("Accept", "*/*")
                setRequestProperty("User-Agent", "ShiyeReader/1.0 (Android)")
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                throw ImportException(
                    when (code) {
                        401, 403 -> "服务器拒绝访问（HTTP $code）"
                        404, 410 -> "链接无效或文件已被删除（HTTP $code）"
                        in 500..599 -> "服务器出错了（HTTP $code）"
                        else -> "下载失败（HTTP $code）"
                    }
                )
            }

            val total = conn.contentLengthLong.takeIf { it > 0 }
            if (total != null && total > MAX_BYTES) {
                throw ImportException("文件超过 1 GB，不像是拾页数据库")
            }

            val name = fileNameFor(url, conn.getHeaderField("Content-Disposition"))
            val file = File(dir, name)
            target = file

            var written = 0L
            var lastReport = 0L
            conn.inputStream.use { input ->
                file.outputStream().use { output ->
                    copyWithLimit(input, output) { delta ->
                        written += delta
                        if (written > MAX_BYTES) throw ImportException("文件超过 1 GB，不像是拾页数据库")
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150) {
                            lastReport = now
                            onProgress(written, total)
                        }
                    }
                }
            }
            onProgress(written, total ?: written)

            if (written == 0L) throw ImportException("服务器返回了空文件")
            // 连接提前关闭时不一定抛异常，可能只返回一个短文件；这里按 Content-Length 对账
            if (total != null && written != total) {
                throw IOException("下载不完整：$written/$total")
            }
            if (!hasSqliteHeader(file)) {
                throw ImportException("下载到的不是 SQLite 数据库，请确认二维码指向的是 .db 文件")
            }
            return file
        } catch (e: ImportException) {
            target?.delete()
            throw e
        } catch (e: Exception) {
            target?.delete()
            throw e
        } finally {
            conn?.disconnect()
        }
    }

    private fun cleanDir(dir: File) {
        runCatching { dir.listFiles()?.forEach { it.delete() } }
    }

    private suspend fun copyWithLimit(
        input: InputStream,
        output: java.io.OutputStream,
        onChunk: (Long) -> Unit
    ) {
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            coroutineContext.ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            onChunk(read.toLong())
        }
    }

    private fun hasSqliteHeader(file: File): Boolean {
        if (file.length() < 16) return false
        return runCatching {
            val buf = ByteArray(16)
            file.inputStream().use { it.read(buf) }
            buf.contentEquals(SQLITE_HEADER_BYTES)
        }.getOrDefault(false)
    }
}
