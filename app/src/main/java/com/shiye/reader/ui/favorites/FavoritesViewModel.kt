package com.shiye.reader.ui.favorites

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shiye.reader.data.AppDatabase
import com.shiye.reader.data.ArticleListItem
import com.shiye.reader.data.DbEntry
import com.shiye.reader.data.LibraryRepository
import com.shiye.reader.data.PageCursor
import com.shiye.reader.data.PendingUndo
import com.shiye.reader.data.Prefs
import com.shiye.reader.data.UndoStore
import com.shiye.reader.ui.articles.readFraction
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 书架页：上面一个分段切换，两种「书单」共用一套卡片。
 *
 * - [Section.FAVORITES]：收藏，数据在**当前库文件**里（`shiye_favorite` 表），
 *   所以同时盯 [AppDatabase.handle]（换库整体重读）和 [AppDatabase.revision]
 *   （详情页收藏/取消、删除文章后刷新）。
 * - [Section.RECENT]：最近阅读，数据在 [Prefs] 里（点进详情页就记一条，最多 50），
 *   它不动库文件，所以额外盯 [Prefs.recentRevision]。
 */
class FavoritesViewModel(app: Application) : AndroidViewModel(app) {

    enum class Section { FAVORITES, RECENT }

    data class UiState(
        val items: List<ArticleListItem> = emptyList(),
        val loading: Boolean = true,
        val loadingMore: Boolean = false,
        val hasMore: Boolean = false,
        val total: Int? = null,
        val error: String? = null,
        val dbEntry: DbEntry? = null,
        val hasDb: Boolean = false,
        /** 下一页的 keyset 游标（收藏时间 + id） */
        val cursor: PageCursor? = null,
        val section: Section = Section.FAVORITES,
        val recent: List<ArticleListItem> = emptyList(),
        val recentLoading: Boolean = false,
        /** 最近阅读里每篇的已读比例（0~1）；没有位置记录的篇目不在表里 */
        val recentProgress: Map<Long, Float> = emptyMap()
    ) {
        val refreshing: Boolean get() = loading && items.isNotEmpty()
        val isEmpty: Boolean get() = !loading && error == null && hasDb && items.isEmpty()
        val isRecentEmpty: Boolean get() = !recentLoading && hasDb && recent.isEmpty()
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var moreJob: Job? = null
    private var recentJob: Job? = null
    private var generation = 0

    init {
        Prefs.init(app)
        viewModelScope.launch {
            combine(AppDatabase.handle, AppDatabase.revision) { handle, revision -> handle to revision }
                .distinctUntilChanged()
                .collect { (handle, _) ->
                    _state.update {
                        it.copy(hasDb = handle != null, dbEntry = handle?.entry, loading = true)
                    }
                    if (handle == null) {
                        generation++
                        loadJob?.cancel()
                        recentJob?.cancel()
                        _state.update {
                            it.copy(
                                items = emptyList(),
                                hasMore = false,
                                loading = false,
                                loadingMore = false,
                                total = null,
                                cursor = null,
                                recent = emptyList(),
                                recentLoading = false,
                                recentProgress = emptyMap()
                            )
                        }
                    } else {
                        reload()
                        if (_state.value.section == Section.RECENT) reloadRecent()
                    }
                }
        }
        // 最近阅读存在 Prefs 里，不动库文件 —— 详情页退出、清空记录都要靠这个信号刷新
        viewModelScope.launch {
            Prefs.recentRevision.collect {
                if (_state.value.section == Section.RECENT) reloadRecent()
            }
        }
    }

    /**
     * 切换分段。最近阅读是「进页面才读」，切过去时才拉一次，不占收藏页的启动开销。
     * 切回收藏不用重读：收藏列表一直跟着 revision 自己刷。
     */
    fun selectSection(section: Section) {
        if (_state.value.section == section) return
        _state.update { it.copy(section = section) }
        if (section == Section.RECENT) reloadRecent()
    }

    private fun reloadRecent() {
        recentJob?.cancel()
        _state.update { it.copy(recentLoading = true) }
        recentJob = viewModelScope.launch {
            val dbId = AppDatabase.currentId.value
            val reads = Prefs.recentReads(dbId)
            val ids = reads.map { it.articleId }
            if (ids.isEmpty()) {
                _state.update {
                    it.copy(recent = emptyList(), recentLoading = false, recentProgress = emptyMap())
                }
                return@launch
            }
            // 进度在同一个线程里顺手取：位置存在内存里的 LinkedHashMap，不用再跑一趟 IO
            val progress = reads.mapNotNull { read ->
                readFraction(Prefs.readingPosition(dbId, read.articleId))?.let { read.articleId to it }
            }.toMap()
            LibraryRepository.articlesByIds(ids).fold(
                onSuccess = { list ->
                    _state.update {
                        it.copy(recent = list, recentLoading = false, recentProgress = progress)
                    }
                },
                onFailure = {
                    _state.update {
                        it.copy(recent = emptyList(), recentLoading = false, recentProgress = emptyMap())
                    }
                }
            )
        }
    }

    fun clearRecent() {
        Prefs.clearRecentReads(AppDatabase.currentId.value)
        _state.update { it.copy(recent = emptyList(), recentProgress = emptyMap()) }
    }

    fun retry() = reload()

    private fun reload() {
        loadJob?.cancel()
        val gen = ++generation
        loadJob = viewModelScope.launch {
            if (!LibraryRepository.hasDb()) {
                _state.update { it.copy(loading = false) }
                return@launch
            }
            // 旧内容先留着（顶部只出一条细进度条），列表不会突然空一下
            _state.update { it.copy(loading = true, error = null) }
            val result = LibraryRepository.favoritePage(null)
            if (gen != generation) return@launch
            result.fold(
                onSuccess = { page ->
                    _state.update {
                        it.copy(
                            items = page.items,
                            hasMore = page.hasMore,
                            loading = false,
                            loadingMore = false,
                            error = null,
                            cursor = page.lastKey
                        )
                    }
                },
                onFailure = { e ->
                    _state.update {
                        it.copy(
                            loading = false,
                            loadingMore = false,
                            error = e.friendly(),
                            items = emptyList(),
                            hasMore = false,
                            cursor = null
                        )
                    }
                }
            )
            if (gen == generation) {
                LibraryRepository.favoriteCount().onSuccess { c ->
                    _state.update { it.copy(total = c) }
                }
            }
        }
    }

    fun loadMore() {
        val snapshot = _state.value
        if (snapshot.loading || snapshot.loadingMore || !snapshot.hasMore) return
        if (moreJob?.isActive == true) return
        val cursor = snapshot.cursor ?: return
        val gen = generation
        _state.update { it.copy(loadingMore = true) }
        moreJob = viewModelScope.launch {
            val result = LibraryRepository.favoritePage(cursor)
            if (gen != generation) return@launch
            result.fold(
                onSuccess = { page ->
                    _state.update {
                        it.copy(
                            items = it.items + page.items,
                            hasMore = page.hasMore,
                            loadingMore = false,
                            cursor = page.lastKey
                        )
                    }
                },
                onFailure = {
                    _state.update { it.copy(loadingMore = false) }
                }
            )
        }
    }

    /**
     * 从收藏进详情页删掉文章后，撤销要在这里能点：回写成功会 bump revision，
     * 收藏列表自己就刷新回来了，不用再手动 reload。
     */
    fun undoLastDelete(pending: PendingUndo) {
        UndoStore.clear()
        viewModelScope.launch {
            LibraryRepository.undo(pending).onFailure { e ->
                _state.update { it.copy(error = e.friendly()) }
            }
        }
    }
}

private fun Throwable.friendly(): String = when {
    message?.contains("locked", ignoreCase = true) == true -> "数据库被占用，无法读取"
    message?.contains("no such table", ignoreCase = true) == true -> "不是有效的拾页数据库"
    else -> message ?: "读取失败"
}
