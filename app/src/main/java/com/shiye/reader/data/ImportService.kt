package com.shiye.reader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException

class ImportException(message: String) : Exception(message)

/** 导入流程：复制 → 校验 → 落盘 → 登记 registry */
object ImportService {

    private const val TAG = "ImportService"
    private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    data class Result(val entry: DbEntry, val existing: Boolean)

    suspend fun importFromUri(context: Context, uri: Uri): Result = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(context, uri)
        val dir = AppDatabase.dir
        val tmp = File(dir, "tmp_${System.currentTimeMillis()}.db")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
            } ?: throw ImportException("无法读取该文件（可能缺少读取权限）")

            if (tmp.length() == 0L) throw ImportException("文件是空的，不是有效的拾页数据库")

            finishImport(tmp, displayName)
        } catch (e: ImportException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "import failed", e)
            tmp.delete()
            throw ImportException("导入失败：${e.message ?: "未知错误"}")
        }
    }

    suspend fun importFromFile(context: Context, file: File): Result = withContext(Dispatchers.IO) {
        val dir = AppDatabase.dir
        val tmp = File(dir, "tmp_${System.currentTimeMillis()}.db")
        try {
            if (!file.exists() || !file.canRead()) throw ImportException("无法读取该文件")
            tmp.outputStream().use { output -> FileInputStream(file).use { it.copyTo(output, 256 * 1024) } }
            finishImport(tmp, file.name)
        } catch (e: ImportException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "import file failed", e)
            tmp.delete()
            throw ImportException("导入失败：${e.message ?: "未知错误"}")
        }
    }

    private suspend fun finishImport(tmp: File, rawName: String?): Result {
        val name = rawName?.takeIf { it.isNotBlank() } ?: "拾页数据库.db"

        // 1. 前 16 字节必须是 SQLite 文件头
        if (!hasSqliteHeader(tmp)) {
            throw ImportException("这不是有效的拾页数据库（不是 SQLite 文件）")
        }

        // 2. quick_check + article 表
        val info = validate(tmp)

        // 3. 重复判断：同名 + 同大小
        val duplicate = AppDatabase.entries.value.firstOrNull {
            it.sizeBytes == tmp.length() && it.displayName == name.substringBeforeLast('.')
        }
        if (duplicate != null) {
            tmp.delete()
            return Result(duplicate, existing = true)
        }

        val id = AppDatabase.newId()
        val fileName = "$id.db"
        val target = File(AppDatabase.dir, fileName)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }

        val entry = DbEntry(
            id = id,
            displayName = name.substringBeforeLast('.').ifBlank { "拾页数据库" },
            fileName = fileName,
            sizeBytes = target.length(),
            articleCount = info.articleCount,
            importedAt = TimeText.nowIso(),
            userVersion = info.userVersion
        )
        AppDatabase.addEntry(entry)
        return Result(entry, existing = false)
    }

    private class DbInfo(val articleCount: Int, val userVersion: Int)

    private fun validate(file: File): DbInfo {
        var db: SQLiteDatabase? = null
        try {
            db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
            val check = db.rawQuery("PRAGMA quick_check(1)", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            if (!check.equals("ok", ignoreCase = true)) {
                throw ImportException("这不是有效的拾页数据库（完整性校验失败）")
            }
            val hasArticle = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='article' LIMIT 1", null
            ).use { it.moveToFirst() }
            if (!hasArticle) throw ImportException("这不是有效的拾页数据库（缺少 article 表）")

            @Suppress("UNUSED_VARIABLE")
            val temp = runCatching {
                db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
            }
            val userVersion = db.rawQuery("PRAGMA user_version", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
            val count = ArticleDao.articleCount(db)
            return DbInfo(count, userVersion)
        } catch (e: ImportException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "validate failed", e)
            throw ImportException("这不是有效的拾页数据库（无法打开：${e.message ?: "未知错误"}）")
        } finally {
            runCatching { db?.close() }
        }
    }

    private fun hasSqliteHeader(file: File): Boolean {
        if (file.length() < 16) return false
        return try {
            val buf = ByteArray(16)
            FileInputStream(file).use { it.read(buf) }
            buf.contentEquals(SQLITE_HEADER)
        } catch (e: IOException) {
            false
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    /** 是否是本应用关心的数据库文件（扩展名兜底判断） */
    fun looksLikeDbFile(name: String?): Boolean {
        val lower = name?.lowercase() ?: return false
        return lower.endsWith(".db") || lower.endsWith(".sqlite") || lower.endsWith(".sqlite3") || lower.endsWith(".db3")
    }
}
