package com.shiye.reader.ui.articles

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.shiye.reader.data.AppDatabase
import com.shiye.reader.data.ArticleDao
import com.shiye.reader.data.ArticleFilter
import com.shiye.reader.data.ArticleListItem
import com.shiye.reader.data.CategoryRef
import com.shiye.reader.data.DbEntry
import com.shiye.reader.data.LibraryRepository
import com.shiye.reader.data.PendingUndo
import com.shiye.reader.data.Prefs
import com.shiye.reader.data.SiteRef
import com.shiye.reader.data.SortField
import com.shiye.reader.data.TimeText
import com.shiye.reader.data.UndoStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

class ArticlesViewModel(
    app: Application,
    private val savedState: SavedStateHandle
) : AndroidViewModel(app) {

    /**
     * 批量收藏的结果，交给列表页弹一次 Snackbar。
     * [added] 只含「这次真正加进去」的 id —— 撤销就按它删，不会误伤本来就收藏着的；
     * [skipped] 是所选里已经收藏过的那些（它们的时间戳没被改，收藏列表顺序不受影响）。
     */
    data class FavoriteDone(val added: Set<Long>, val skipped: Int)

    data class UiState(
        val items: List<ArticleListItem> = emptyList(),
        val filter: ArticleFilter = ArticleFilter(),
        val loading: Boolean = true,
        val loadingMore: Boolean = false,
        val hasMore: Boolean = false,
        val error: String? = null,
        val total: Int? = null,
        val sites: List<SiteRef> = emptyList(),
        val categories: List<CategoryRef> = emptyList(),
        val selectionMode: Boolean = false,
        val selection: Set<Long> = emptySet(),
        val favoriteDone: FavoriteDone? = null,
        val searchOpen: Boolean = false,
        val searchInput: String = "",
        val dbEntry: DbEntry? = null,
        val hasDb: Boolean = false,
        val switching: Boolean = false
    ) {
        val refreshing: Boolean get() = loading && items.isNotEmpty()
        val isEmptyResult: Boolean get() = !loading && error == null && hasDb && items.isEmpty()
    }

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var moreJob: Job? = null
    private var searchJob: Job? = null
    private var favoriteJob: Job? = null
    private var generation = 0

    init {
        Prefs.init(app)
        val restoredFilter = restoreFilter()
        _state.update { it.copy(filter = restoredFilter, searchInput = restoredFilter.query) }
        _state.update { it.copy(searchOpen = savedState.get<Boolean>("searchOpen") ?: false) }

        viewModelScope.launch {
            AppDatabase.handle.collect { handle ->
                val entry = handle?.entry
                _state.update {
                    it.copy(
                        hasDb = handle != null,
                        dbEntry = entry,
                        switching = false,
                        loading = true
                    )
                }
                if (handle == null) {
                    generation++
                    loadJob?.cancel()
                    _state.update {
                        it.copy(items = emptyList(), hasMore = false, loading = false, total = null)
                    }
                } else {
                    _state.update { it.copy(items = emptyList(), hasMore = false, error = null) }
                    refreshOptions()
                    reload(showSkeleton = true)
                }
            }
        }
    }

    // ------------------------------------------------------------ 加载

    private fun reload(showSkeleton: Boolean = true) {
        loadJob?.cancel()
        val gen = ++generation
        loadJob = viewModelScope.launch {
            if (!LibraryRepository.hasDb()) {
                _state.update { it.copy(loading = false) }
                return@launch
            }
            if (showSkeleton) _state.update { it.copy(loading = true, error = null) }
            val filter = _state.value.filter
            val result = LibraryRepository.page(filter, null)
            if (gen != generation) return@launch
            result.fold(
                onSuccess = { page ->
                    _state.update {
                        it.copy(
                            items = page.items,
                            hasMore = page.hasMore,
                            loading = false,
                            error = null,
                            selectionMode = false,
                            selection = emptySet()
                        )
                    }
                    savedState["scrollIndex"] = 0
                },
                onFailure = { e ->
                    _state.update {
                        it.copy(loading = false, error = e.friendly(), items = emptyList(), hasMore = false)
                    }
                }
            )
            if (gen == generation) {
                LibraryRepository.count(filter).onSuccess { c -> _state.update { it.copy(total = c) } }
            }
        }
    }

    fun loadMore() {
        val snapshot = _state.value
        if (snapshot.loading || snapshot.loadingMore || !snapshot.hasMore || snapshot.items.isEmpty()) return
        if (moreJob?.isActive == true) return
        val gen = generation
        _state.update { it.copy(loadingMore = true) }
        moreJob = viewModelScope.launch {
            val cursor = ArticleDao.cursorOf(snapshot.filter, snapshot.items.last())
            val result = LibraryRepository.page(snapshot.filter, cursor)
            if (gen != generation) return@launch
            result.fold(
                onSuccess = { page ->
                    _state.update {
                        it.copy(
                            items = it.items + page.items,
                            hasMore = page.hasMore,
                            loadingMore = false
                        )
                    }
                },
                onFailure = {
                    _state.update { it.copy(loadingMore = false) }
                }
            )
        }
    }

    fun retry() = reload(showSkeleton = true)

    private fun refreshOptions() {
        viewModelScope.launch {
            LibraryRepository.sites().onSuccess { list -> _state.update { it.copy(sites = list) } }
            refreshCategories()
        }
    }

    private fun refreshCategories() {
        viewModelScope.launch {
            LibraryRepository.categories(_state.value.filter.siteId)
                .onSuccess { list -> _state.update { it.copy(categories = list) } }
        }
    }

    // ------------------------------------------------------------ 搜索

    fun openSearch() {
        _state.update { it.copy(searchOpen = true) }
        savedState["searchOpen"] = true
    }

    fun closeSearch() {
        searchJob?.cancel()
        _state.update { it.copy(searchOpen = false, searchInput = _state.value.filter.query) }
        savedState["searchOpen"] = false
        val q = _state.value.filter.query
        if (q.isNotBlank()) Prefs.addHistory(q)
    }

    /** 输入即搜，300 ms 防抖 */
    fun onSearchInputChange(text: String) {
        _state.update { it.copy(searchInput = text) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(300)
            applyFilter(_state.value.filter.copy(query = text.trim()))
        }
    }

    fun submitSearch() {
        searchJob?.cancel()
        val q = _state.value.searchInput.trim()
        if (q.isNotEmpty()) Prefs.addHistory(q)
        applyFilter(_state.value.filter.copy(query = q), force = true)
    }

    fun useHistory(keyword: String) {
        searchJob?.cancel()
        _state.update { it.copy(searchInput = keyword) }
        Prefs.addHistory(keyword)
        applyFilter(_state.value.filter.copy(query = keyword), force = true)
    }

    fun removeHistory(keyword: String) = Prefs.removeHistory(keyword)

    fun clearHistory() = Prefs.clearHistory()

    // ------------------------------------------------------------ 筛选

    fun setSite(siteId: Long?) {
        val current = _state.value.filter
        val next = current.copy(siteId = siteId, categoryId = if (current.siteId == siteId) current.categoryId else null)
        applyFilter(next)
    }

    fun setCategory(categoryId: Long?) = applyFilter(_state.value.filter.copy(categoryId = categoryId))

    fun setArticleRange(from: LocalDate?, to: LocalDate?) = applyFilter(
        _state.value.filter.copy(
            articleFrom = from?.let { TimeText.dayStartIso(it) },
            articleToExclusive = to?.let { TimeText.dayEndExclusiveIso(it) }
        )
    )

    fun setCreatedRange(from: LocalDate?, to: LocalDate?) = applyFilter(
        _state.value.filter.copy(
            createdFrom = from?.let { TimeText.dayStartIso(it) },
            createdToExclusive = to?.let { TimeText.dayEndExclusiveIso(it) }
        )
    )

    fun setSort(field: SortField) = applyFilter(_state.value.filter.copy(sort = field))

    fun setAscending(asc: Boolean) = applyFilter(_state.value.filter.copy(ascending = asc))

    /** 更多筛选一次性应用，避免连续触发多次查询 */
    fun applyAdvanced(
        articleFrom: LocalDate?,
        articleTo: LocalDate?,
        createdFrom: LocalDate?,
        createdTo: LocalDate?,
        sort: SortField,
        ascending: Boolean
    ) {
        applyFilter(
            _state.value.filter.copy(
                articleFrom = articleFrom?.let { TimeText.dayStartIso(it) },
                articleToExclusive = articleTo?.let { TimeText.dayEndExclusiveIso(it) },
                createdFrom = createdFrom?.let { TimeText.dayStartIso(it) },
                createdToExclusive = createdTo?.let { TimeText.dayEndExclusiveIso(it) },
                sort = sort,
                ascending = ascending
            ),
            force = true
        )
    }

    fun resetFilters() = applyFilter(_state.value.filter.resetFilters())

    fun clearAll() {
        searchJob?.cancel()
        _state.update { it.copy(searchInput = "") }
        applyFilter(ArticleFilter(), force = true)
    }

    private fun applyFilter(next: ArticleFilter, force: Boolean = false) {
        val old = _state.value.filter
        if (!force && next == old) return
        persistFilter(next)
        _state.update { it.copy(filter = next, items = emptyList(), hasMore = false, total = null) }
        savedState["scrollIndex"] = 0
        if (old.siteId != next.siteId) refreshCategories()
        reload(showSkeleton = true)
    }

    private fun persistFilter(filter: ArticleFilter) {
        savedState["f_query"] = filter.query
        savedState["f_site"] = filter.siteId
        savedState["f_category"] = filter.categoryId
        savedState["f_articleFrom"] = filter.articleFrom
        savedState["f_articleTo"] = filter.articleToExclusive
        savedState["f_createdFrom"] = filter.createdFrom
        savedState["f_createdTo"] = filter.createdToExclusive
        savedState["f_sort"] = filter.sort.name
        savedState["f_asc"] = filter.ascending
    }

    private fun restoreFilter(): ArticleFilter {
        val sort = savedState.get<String>("f_sort")?.let {
            runCatching { SortField.valueOf(it) }.getOrNull()
        } ?: SortField.ID
        return ArticleFilter(
            query = savedState.get<String>("f_query") ?: "",
            siteId = savedState.get<Long>("f_site"),
            categoryId = savedState.get<Long>("f_category"),
            articleFrom = savedState.get<String>("f_articleFrom"),
            articleToExclusive = savedState.get<String>("f_articleTo"),
            createdFrom = savedState.get<String>("f_createdFrom"),
            createdToExclusive = savedState.get<String>("f_createdTo"),
            sort = sort,
            ascending = savedState.get<Boolean>("f_asc") ?: false
        )
    }

    // ------------------------------------------------------------ 选择 / 删除

    fun enterSelection(id: Long) {
        _state.update { it.copy(selectionMode = true, selection = setOf(id)) }
    }

    fun toggleSelection(id: Long) {
        _state.update { s ->
            val next = if (id in s.selection) s.selection - id else s.selection + id
            s.copy(selection = next, selectionMode = next.isNotEmpty())
        }
    }

    fun selectAll() {
        _state.update { it.copy(selection = it.items.map { item -> item.id }.toSet(), selectionMode = true) }
    }

    fun exitSelection() {
        _state.update { it.copy(selectionMode = false, selection = emptySet()) }
    }

    /**
     * 批量收藏所选。已收藏的跳过（不刷新收藏时间、不打乱收藏列表顺序），
     * 结果留在 [UiState.favoriteDone] 里由列表页弹提示条，可撤销本次新增的那些。
     */
    fun favoriteSelected() {
        val ids = _state.value.selection
        if (ids.isEmpty() || favoriteJob?.isActive == true) return
        favoriteJob = viewModelScope.launch {
            LibraryRepository.favoriteMany(ids).fold(
                onSuccess = { added ->
                    // 一条都没加说明选中的本来就都收藏过了，提示条改成「已全部收藏」
                    _state.update { s ->
                        s.copy(
                            selectionMode = false,
                            selection = emptySet(),
                            favoriteDone = FavoriteDone(added.toSet(), ids.size - added.size)
                        )
                    }
                },
                onFailure = { e ->
                    // 失败不退选择模式：多半是一时的（库被占用），留在原地再点一次就行
                    _state.update { it.copy(error = e.friendly()) }
                }
            )
        }
    }

    fun undoFavorite(ids: Set<Long>) {
        clearFavoriteDone()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            LibraryRepository.unfavorite(ids).onFailure { e ->
                _state.update { it.copy(error = e.friendly()) }
            }
        }
    }

    fun clearFavoriteDone() {
        _state.update { it.copy(favoriteDone = null) }
    }

    fun deleteSelected() {
        val ids = _state.value.selection
        if (ids.isEmpty()) return
        viewModelScope.launch {
            LibraryRepository.deleteWithUndo(ids).fold(
                onSuccess = { undo ->
                    UndoStore.offer(undo)
                    Prefs.forgetReadingPositions(ids)
                    Prefs.forgetRecentReads(ids)
                    _state.update { s ->
                        s.copy(
                            items = s.items.filterNot { it.id in ids },
                            selectionMode = false,
                            selection = emptySet(),
                            total = s.total?.let { (it - ids.size).coerceAtLeast(0) }
                        )
                    }
                    refill()
                },
                onFailure = { e ->
                    _state.update { it.copy(error = e.friendly()) }
                    exitSelection()
                }
            )
        }
    }

    /** 详情页删除后同步内存列表（不整页重刷） */
    fun removeLocally(ids: Set<Long>) {
        _state.update { s ->
            s.copy(
                items = s.items.filterNot { it.id in ids },
                total = s.total?.let { (it - ids.size).coerceAtLeast(0) }
            )
        }
        refill()
    }

    fun undoLastDelete(pending: PendingUndo) {
        UndoStore.clear()
        viewModelScope.launch {
            LibraryRepository.undo(pending).fold(
                onSuccess = {
                    reloadKeepSize(_state.value.items.size + pending.rows.size)
                },
                onFailure = { e ->
                    _state.update { it.copy(error = e.friendly()) }
                }
            )
        }
    }

    private fun reloadKeepSize(targetSize: Int) {
        viewModelScope.launch {
            val limit = targetSize.coerceIn(ArticleDao.PAGE_SIZE, 300)
            val filter = _state.value.filter
            LibraryRepository.page(filter, null, limit).fold(
                onSuccess = { page ->
                    _state.update {
                        it.copy(items = page.items, hasMore = page.hasMore, loading = false, error = null)
                    }
                },
                onFailure = { e -> _state.update { it.copy(error = e.friendly()) } }
            )
            LibraryRepository.count(filter).onSuccess { c -> _state.update { it.copy(total = c) } }
        }
    }

    /** 删除后列表变短时补一页，避免底部空出一截；整页被删光时重新取第一页 */
    private fun refill() {
        val snapshot = _state.value
        if (snapshot.items.isEmpty()) {
            if (snapshot.hasMore) reload(showSkeleton = false)
            return
        }
        if (snapshot.items.size < ArticleDao.PAGE_SIZE && snapshot.hasMore) loadMore()
    }

    // ------------------------------------------------------------ 滚动位置

    fun saveScroll(index: Int) {
        savedState["scrollIndex"] = index
    }

    fun restoredScroll(): Int = savedState.get<Int>("scrollIndex") ?: 0

    fun setSwitching(value: Boolean) {
        _state.update { it.copy(switching = value) }
    }
}

/** 把异常转成展示文案（与仓库层保持一致） */
private fun Throwable.friendly(): String = when {
    message?.contains("locked", ignoreCase = true) == true -> "数据库被占用，无法读取"
    message?.contains("no such table", ignoreCase = true) == true -> "不是有效的拾页数据库"
    else -> message ?: "读取失败"
}
