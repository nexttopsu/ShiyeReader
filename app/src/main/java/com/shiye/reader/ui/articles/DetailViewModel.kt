package com.shiye.reader.ui.articles

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.shiye.reader.data.ArticleDetail
import com.shiye.reader.data.FontScale
import com.shiye.reader.data.LibraryRepository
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
        val deleted: Boolean = false,
        val message: String? = null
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
        }
    }

    fun setFontScale(scale: FontScale) {
        Prefs.setFontScale(scale)
        _state.update { it.copy(message = null) }
    }

    /** 单条删除：抓整行给撤销用，再删 */
    fun delete(onRemoved: (Set<Long>) -> Unit) {
        val detail = _state.value.detail ?: return
        viewModelScope.launch {
            LibraryRepository.deleteWithUndo(listOf(detail.id)).fold(
                onSuccess = { undo ->
                    UndoStore.offer(undo)
                    onRemoved(setOf(detail.id))
                    _state.update { it.copy(deleted = true) }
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
