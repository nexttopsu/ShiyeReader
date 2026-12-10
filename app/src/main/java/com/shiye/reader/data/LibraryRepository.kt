package com.shiye.reader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** 跨页面共享的「最近一次删除」，Snackbar 消失即丢弃 */
object UndoStore {
    private val _pending = MutableStateFlow<PendingUndo?>(null)
    val pending: StateFlow<PendingUndo?> = _pending.asStateFlow()

    fun offer(undo: PendingUndo) {
        _pending.value = undo
    }

    fun clear() {
        _pending.value = null
    }
}

/** 当前库上的读写入口：统一 Dispatchers.IO + 异常转成可展示的错误文案 */
object LibraryRepository {

    private fun db(): SQLiteDatabase =
        AppDatabase.handle.value?.db ?: throw IllegalStateException("尚未选择数据库")

    fun hasDb(): Boolean = AppDatabase.handle.value != null

    suspend fun page(filter: ArticleFilter, after: PageCursor?, limit: Int = ArticleDao.PAGE_SIZE): Result<ArticleDao.Page> =
        io { ArticleDao.page(db(), filter, after, limit) }

    suspend fun count(filter: ArticleFilter): Result<Int> = io { ArticleDao.count(db(), filter) }

    suspend fun sites(): Result<List<SiteRef>> = io { ArticleDao.sites(db()) }

    suspend fun categories(siteId: Long?): Result<List<CategoryRef>> = io { ArticleDao.categories(db(), siteId) }

    /** 按 id 列表取文章（最近阅读用），顺序跟随传入的 ids */
    suspend fun articlesByIds(ids: List<Long>): Result<List<ArticleListItem>> =
        io { ArticleDao.byIds(db(), ids) }

    suspend fun detail(id: Long): Result<ArticleDetail?> = io { ArticleDao.detail(db(), id) }

    suspend fun exists(id: Long): Result<Boolean> = io { ArticleDao.exists(db(), id) }

    suspend fun articleCount(): Result<Int> = io { ArticleDao.articleCount(db()) }

    // ---------------------------------------------------------------- 收藏

    suspend fun isFavorite(id: Long): Result<Boolean> = io { ArticleDao.isFavorite(db(), id) }

    /** 收藏状态写在当前库文件里，成功后广播 revision，收藏页据此刷新 */
    suspend fun setFavorite(id: Long, favorite: Boolean): Result<Boolean> = io {
        ArticleDao.setFavorite(db(), id, favorite)
        AppDatabase.bump()
        favorite
    }

    suspend fun favoritePage(after: PageCursor?, limit: Int = ArticleDao.PAGE_SIZE): Result<ArticleDao.FavoritePage> =
        io { ArticleDao.favoritePage(db(), after, limit) }

    /** 批量收藏：返回本次真正新增的 id（已收藏的被跳过），成功后同样广播 revision */
    suspend fun favoriteMany(ids: Collection<Long>): Result<List<Long>> = io {
        ArticleDao.favoriteMany(db(), ids).also { if (it.isNotEmpty()) AppDatabase.bump() }
    }

    /** 批量取消收藏（撤销批量收藏） */
    suspend fun unfavorite(ids: Collection<Long>): Result<Int> = io {
        ArticleDao.unfavorite(db(), ids).also { if (it > 0) AppDatabase.bump() }
    }

    suspend fun favoriteCount(): Result<Int> = io { ArticleDao.favoriteCount(db()) }

    /** 删除前抓整行（含 content/rawHtml），删除后返回撤销数据 */
    suspend fun deleteWithUndo(ids: Collection<Long>): Result<PendingUndo> = io {
        val (columns, rows) = ArticleDao.readRows(db(), ids)
        ArticleDao.delete(db(), ids)
        AppDatabase.bump()
        PendingUndo(columns = columns, rows = rows, count = rows.size)
    }

    suspend fun undo(pending: PendingUndo): Result<Int> = io {
        ArticleDao.restore(db(), pending.columns, pending.rows).also { AppDatabase.bump() }
    }

    suspend fun importFromUri(context: Context, uri: Uri): Result<ImportService.Result> = withContext(Dispatchers.IO) {
        try {
            Result.success(ImportService.importFromUri(context, uri))
        } catch (e: Exception) {
            Result.failure(ImportException(e.friendly()))
        }
    }

    suspend fun importFromFile(context: Context, file: File): Result<ImportService.Result> = withContext(Dispatchers.IO) {
        try {
            Result.success(ImportService.importFromFile(context, file))
        } catch (e: Exception) {
            Result.failure(ImportException(e.friendly()))
        }
    }

    /** 同名库冲突：覆盖旧库 */
    suspend fun replaceConflict(conflict: ImportService.Conflict): Result<DbEntry> = withContext(Dispatchers.IO) {
        try {
            Result.success(ImportService.replace(conflict))
        } catch (e: Exception) {
            Result.failure(ImportException(e.friendly()))
        }
    }

    /** 同名库冲突：两个都留 */
    suspend fun keepBothConflict(conflict: ImportService.Conflict): Result<DbEntry> = withContext(Dispatchers.IO) {
        try {
            Result.success(ImportService.keepBoth(conflict))
        } catch (e: Exception) {
            Result.failure(ImportException(e.friendly()))
        }
    }

    private suspend fun <T> io(block: () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(block())
        } catch (e: Exception) {
            Result.failure(ImportException(e.friendly()))
        }
    }

    private fun Throwable.friendly(): String = when {
        this is ImportException -> message ?: "操作失败"
        this is IllegalStateException && message?.contains("尚未选择") == true -> "尚未选择数据库"
        message?.contains("locked", ignoreCase = true) == true -> "数据库被占用，无法读取"
        message?.contains("corrupt", ignoreCase = true) == true -> "数据库文件已损坏"
        message?.contains("no such table", ignoreCase = true) == true -> "不是有效的拾页数据库"
        else -> message ?: "未知错误"
    }
}
