package com.shiye.reader.ui.articles

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.shiye.reader.data.ArticleDetail
import com.shiye.reader.data.FontScale
import com.shiye.reader.data.LibraryRepository
import com.shiye.reader.data.ParseMode
import com.shiye.reader.data.Prefs
import com.shiye.reader.data.UndoStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class DetailViewModel(
    app: Application,
    savedState: SavedStateHandle
) : AndroidViewModel(app) {

    data class UiState(
        val loading: Boolean = true,
        val detail: ArticleDetail? = null,
        val error: String? = null,
        val message: String? = null,
        val favorited: Boolean = false,
        val favoriteBusy: Boolean = false
    )

    private val articleId: Long = savedState.get<Long>("id") ?: -1L

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val fontScale: FontScale get() = Prefs.settings.value.fontScale

    init {
        Prefs.init(app)
        load()
    }

    fun load() {
        if (articleId <= 0) {
            _state.update { it.copy(loading = false, error = "文章不存在") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            LibraryRepository.detail(articleId).fold(
                onSuccess = { detail ->
                    _state.update {
                        it.copy(
                            loading = false,
                            detail = detail,
                            error = if (detail == null) "这篇文章已经被删除了" else null
                        )
                    }
                },
                onFailure = { e ->
                    _state.update { it.copy(loading = false, error = e.message ?: "读取失败") }
                }
            )
            // 收藏状态单独读：库打不开时正文本来也读不出来，这里的失败不用再弹一次
            if (_state.value.detail != null) {
                LibraryRepository.isFavorite(articleId).onSuccess { on ->
                    _state.update { it.copy(favorited = on) }
                }
            }
        }
    }

    /**
     * 收藏 / 取消收藏。先落库再改 UI：写入失败（库被占用等）时按钮不该假装已经切换。
     */
    fun toggleFavorite() {
        val detail = _state.value.detail ?: return
        val snapshot = _state.value
        if (snapshot.favoriteBusy) return
        val next = !snapshot.favorited
        _state.update { it.copy(favoriteBusy = true) }
        viewModelScope.launch {
            LibraryRepository.setFavorite(detail.id, next).fold(
                onSuccess = {
                    _state.update {
                        it.copy(
                            favorited = next,
                            favoriteBusy = false,
                            message = if (next) "已加入收藏" else "已取消收藏"
                        )
                    }
                },
                onFailure = { e ->
                    _state.update {
                        it.copy(favoriteBusy = false, message = e.message ?: "操作失败")
                    }
                }
            )
        }
    }

    fun setFontScale(scale: FontScale) {
        Prefs.setFontScale(scale)
        _state.update { it.copy(message = null) }
    }

    /** 切换解析方式：只改偏好，正文由页面按新偏好重新解析一遍 */
    fun setParseMode(mode: ParseMode) {
        Prefs.setParseMode(mode)
    }

    /**
     * 单条删除：抓整行给撤销用，再删。
     *
     * 删除成功后由 [onRemoved] 负责返回上一页（只此一处返回）。
     * 以前这里还会把 `deleted` 置 true、页面再补一个 LaunchedEffect 调 onBack()，
     * 等于在一次删除里 pop 两次 —— 转场动画期间第二次很可能把列表页也退掉。
     */
    fun delete(onRemoved: (Set<Long>) -> Unit) {
        val detail = _state.value.detail ?: return
        viewModelScope.launch {
            LibraryRepository.deleteWithUndo(listOf(detail.id)).fold(
                onSuccess = { undo ->
                    UndoStore.offer(undo)
                    // 文章没了，阅读位置也一并清掉：id 被后来的文章复用时不会跳到别人的位置
                    Prefs.forgetReadingPositions(listOf(detail.id))
                    Prefs.forgetRecentReads(listOf(detail.id))
                    onRemoved(setOf(detail.id))
                },
                onFailure = { e ->
                    _state.update { it.copy(message = e.message ?: "删除失败") }
                }
            )
        }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }
}
