package com.shiye.reader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.StatFs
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

    /**
     * 读取路径真正用到的列。缺任何一列，列表或详情查询都会直接抛 `no such column`，
     * 表现成「这个库打不开」，所以在导入阶段就拦下来，给一句能看懂的文案。
     */
    private val REQUIRED_COLUMNS = listOf(
        "id", "title", "url", "author", "summary", "content", "rawHtml", "extra",
        "coverUrl", "detailStatus", "articleTime", "createdAt", "siteId", "categoryId"
    )
    /** 只有撤销回写才用到，缺了按实际存在的列降级，不影响阅读 */
    private val OPTIONAL_COLUMNS = listOf("updatedAt", "taskId")

    data class Result(
        val entry: DbEntry,
        /** 同名同大小：这个库之前就导入过，[entry] 是那条旧记录 */
        val existing: Boolean = false,
        /** 同名不同大小：新文件已暂存，等用户决定覆盖还是并存；此时 [entry] 是旧记录 */
        val conflict: Conflict? = null
    )

    /**
     * 同名但内容不一样的新文件。暂存文件先留在 db 目录里（`tmp_` 前缀），
     * 由用户选「替换」或「保留两个」后再落成正式库；两种选择都走 [resolve]，
     * 用户直接取消则调 [discard] 把暂存文件清掉。
     *
     * 只存字节数和文章数，不回读文件 —— 暂存文件已经被 [validate] 打开过，
     * 再打开一次既慢又多一次失败点。
     */
    class Conflict internal constructor(
        val old: DbEntry,
        val newSize: Long,
        val newArticleCount: Int,
        internal val newUserVersion: Int,
        internal val staged: File,
        internal val displayName: String
    )

    /** 缺了哪些必需列（纯函数，单测直接调） */
    fun missingColumns(found: Collection<String>): List<String> =
        REQUIRED_COLUMNS.filterNot { it in found }

    suspend fun importFromUri(context: Context, uri: Uri): Result = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(context, uri)
        val dir = AppDatabase.dir
        val tmp = File(dir, "tmp_${System.currentTimeMillis()}.db")
        try {
            // 先按文件系统报的大小估一下空间，别等复制到一半才 ENOSPC
            val expected = querySize(context, uri)
            expected?.let { requireSpace(it) }

            var copied = 0L
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> copied = input.copyTo(output, 256 * 1024) }
            } ?: throw ImportException("无法读取该文件（可能缺少读取权限）")

            if (tmp.length() == 0L) throw ImportException("文件是空的，不是有效的拾页数据库")
            if (expected != null && expected > 0 && copied != expected) {
                throw ImportException("只读到了 ${copied / 1024} KB / ${expected / 1024} KB，文件可能已被移动或损坏")
            }

            finishImport(tmp, displayName)
        } catch (e: ImportException) {
            discardTmp(tmp)
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "import failed", e)
            discardTmp(tmp)
            throw ImportException("导入失败：${e.message ?: "未知错误"}")
        }
    }

    suspend fun importFromFile(context: Context, file: File): Result = withContext(Dispatchers.IO) {
        val dir = AppDatabase.dir
        val tmp = File(dir, "tmp_${System.currentTimeMillis()}.db")
        try {
            if (!file.exists() || !file.canRead()) throw ImportException("无法读取该文件")
            requireSpace(file.length())
            var copied = 0L
            tmp.outputStream().use { output ->
                FileInputStream(file).use { copied = it.copyTo(output, 256 * 1024) }
            }
            if (copied != file.length()) {
                throw ImportException("复制不完整（${copied / 1024} KB / ${file.length() / 1024} KB），请重试")
            }
            finishImport(tmp, file.name)
        } catch (e: ImportException) {
            discardTmp(tmp)
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "import file failed", e)
            discardTmp(tmp)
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
        val displayName = name.substringBeforeLast('.').ifBlank { "拾页数据库" }

        // 3. 重复判断：先看名字，再看大小
        //    同名同大小 → 就是同一个库，直接提示「已导入过」；
        //    同名不同大小 → 多半是同一个库重新导出过，交给用户决定要不要覆盖，
        //    不再像以前那样静默留下两个一模一样的名字。
        val sameName = AppDatabase.entries.value.filter { it.displayName == displayName }
        sameName.firstOrNull { it.sizeBytes == tmp.length() }?.let {
            discardTmp(tmp)
            return Result(it, existing = true)
        }
        sameName.firstOrNull()?.let { older ->
            return Result(
                older,
                conflict = Conflict(
                    old = older,
                    newSize = tmp.length(),
                    newArticleCount = info.articleCount,
                    newUserVersion = info.userVersion,
                    staged = tmp,
                    displayName = displayName
                )
            )
        }

        return Result(land(tmp, displayName, info.articleCount, info.userVersion))
    }

    /** 冲突处理：用新文件覆盖同名旧库，库 id 和文件名都不变（正在使用的话会重新打开） */
    suspend fun replace(conflict: Conflict): DbEntry = withContext(Dispatchers.IO) {
        try {
            AppDatabase.replaceFile(
                id = conflict.old.id,
                source = conflict.staged,
                articleCount = conflict.newArticleCount,
                userVersion = conflict.newUserVersion
            ).getOrThrow()
        } catch (e: Exception) {
            Log.w(TAG, "replace conflict failed", e)
            discardTmp(conflict.staged)
            throw ImportException("替换失败：${e.message ?: "未知错误"}")
        }
    }

    /** 冲突处理：两个都留着，新库另起一条记录（名字加「（新）」避免列表里两行完全一样） */
    suspend fun keepBoth(conflict: Conflict): DbEntry = withContext(Dispatchers.IO) {
        try {
            land(conflict.staged, "${conflict.displayName}（新）", conflict.newArticleCount, conflict.newUserVersion)
        } catch (e: Exception) {
            Log.w(TAG, "keep both failed", e)
            discardTmp(conflict.staged)
            throw ImportException("导入失败：${e.message ?: "未知错误"}")
        }
    }

    /** 用户放弃了这次导入：暂存文件连同伴生文件一起清掉 */
    fun discard(conflict: Conflict) = discardTmp(conflict.staged)

    private suspend fun land(tmp: File, displayName: String, articleCount: Int, userVersion: Int): DbEntry {
        val id = AppDatabase.newId()
        val fileName = "$id.db"
        val target = File(AppDatabase.dir, fileName)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            discardTmp(tmp)
        }

        val entry = DbEntry(
            id = id,
            displayName = displayName,
            fileName = fileName,
            sizeBytes = target.length(),
            articleCount = articleCount,
            importedAt = TimeText.nowIso(),
            userVersion = userVersion
        )
        AppDatabase.addEntry(entry)
        return entry
    }

    internal class DbInfo(val articleCount: Int, val userVersion: Int)

    /** 供「扫描恢复」复用：能通过完整校验就返回统计信息，否则 null */
    internal fun inspect(file: File): DbInfo? = runCatching { validate(file) }.getOrNull()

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

            // 只校验表存在是不够的：缺列时列表能打开、删除却报 no such column，
            // 用户看到的是原始 SQL 文案，所以这里把列也核一遍。
            val columns = mutableListOf<String>()
            db.rawQuery("PRAGMA table_info(article)", null).use { c ->
                while (c.moveToNext()) c.getString(1)?.let { columns += it }
            }
            val missing = missingColumns(columns)
            if (missing.isNotEmpty()) {
                throw ImportException(
                    "这个库的结构和当前版本不匹配（缺少 ${missing.joinToString("、")} 列），" +
                        "请用最新版采集平台重新导出"
                )
            }
            OPTIONAL_COLUMNS.filterNot { it in columns }.takeIf { it.isNotEmpty() }?.let {
                Log.i(TAG, "可选列缺失，撤销时按实际列降级：$it")
            }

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

    /**
     * 复制前先看一眼剩余空间：几十上百 MB 的库复制到一半 ENOSPC，
     * 用户只能看到系统原始报错，还留个半截文件。
     */
    private fun requireSpace(needed: Long) {
        if (needed <= 0) return
        val available = runCatching { StatFs(AppDatabase.dir.absolutePath).availableBytes }.getOrNull() ?: return
        // 留 16 MB 余量给 SQLite 自己的 -journal / 临时文件
        val margin = 16L * 1024 * 1024
        if (available < needed + margin) {
            throw ImportException(
                "存储空间不足：导入需要约 ${mb(needed)}，当前可用 ${mb(available)}"
            )
        }
    }

    private fun mb(bytes: Long): String = "${bytes / (1024 * 1024)} MB"

    private fun querySize(context: Context, uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    /**
     * 删临时库文件时连 SQLite 的伴生文件一起删。
     * 只删 .db 的话，校验失败的导入会在 filesDir/db 里留下 tmp_*.db-journal，
     * 这些文件不在 registry 里、也没有任何入口能清，只会一直占着空间。
     */
    private fun discardTmp(file: File) {
        listOf("", "-journal", "-wal", "-shm").forEach { suffix ->
            runCatching { File(file.path + suffix).delete() }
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
