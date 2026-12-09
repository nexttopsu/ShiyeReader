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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 收藏页：只做一件事 —— 把当前库里被收藏的文章按「收藏时间倒序」列出来。
 *
 * 收藏记录存在当前库文件里，所以这里同时盯 [AppDatabase.handle]（换库要整体重读）
 * 和 [AppDatabase.revision]（详情页收藏/取消、删除文章后要刷新）。
 */
class FavoritesViewModel(app: Application) : AndroidViewModel(app) {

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
        val cursor: PageCursor? = null
    ) {
        val refreshing: Boolean get() = loading && items.isNotEmpty()
        val isEmpty: Boolean get() = !loading && error == null && hasDb && items.isEmpty()
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var moreJob: Job? = null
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
                        _state.update {
                            it.copy(
                                items = emptyList(),
                                hasMore = false,
                                loading = false,
                                loadingMore = false,
                                total = null,
                                cursor = null
                            )
                        }
                    } else {
                        reload()
                    }
                }
        }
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
