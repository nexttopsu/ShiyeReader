package com.shiye.reader.ui.database

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shiye.reader.data.AppDatabase
import com.shiye.reader.data.AppMessages
import com.shiye.reader.data.DbEntry
import com.shiye.reader.data.ImportService
import com.shiye.reader.data.LibraryRepository
import com.shiye.reader.data.Prefs
import com.shiye.reader.data.RemoteImportService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

class DatabaseViewModel(app: Application) : AndroidViewModel(app) {

    /** 远程下载进度；null 表示没有在下载 */
    data class DownloadState(
        val name: String,
        val bytes: Long = 0,
        val total: Long? = null
    ) {
        val progress: Float?
            get() = total?.takeIf { it > 0 }?.let { (bytes.toFloat() / it).coerceIn(0f, 1f) }
    }

    data class UiState(
        val entries: List<DbEntry> = emptyList(),
        val currentId: String? = null,
        val importing: Boolean = false,
        val importingName: String? = null,
        val switching: Boolean = false,
        val initialized: Boolean = false,
        val download: DownloadState? = null,
        /** 磁盘上有、registry 里没有的库文件数量（registry 损坏时可一键恢复） */
        val orphanCount: Int = 0,
        val recovering: Boolean = false,
        /** 导入时遇到同名不同大小的库，等用户选「替换 / 保留两个」 */
        val conflict: ImportService.Conflict? = null
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var downloadJob: Job? = null

    init {
        Prefs.init(app)
        AppDatabase.attach(app)
        viewModelScope.launch {
            AppDatabase.entries.collect { list ->
                _state.update { it.copy(entries = list) }
            }
        }
        viewModelScope.launch {
            AppDatabase.currentId.collect { id ->
                _state.update { it.copy(currentId = id) }
            }
        }
        viewModelScope.launch {
            AppDatabase.busy.collect { busy ->
                _state.update { it.copy(switching = busy) }
            }
        }
        viewModelScope.launch {
            AppDatabase.orphans.collect { list ->
                _state.update { it.copy(orphanCount = list.size) }
            }
        }
        viewModelScope.launch {
            AppDatabase.initialize()
            _state.update { it.copy(initialized = true) }
        }
    }

    // ------------------------------------------------------------ 导入

    fun importFromUri(uri: android.net.Uri, displayNameHint: String? = null) {
        if (_state.value.importing) return
        viewModelScope.launch {
            _state.update { it.copy(importing = true, importingName = displayNameHint ?: "正在读取文件…") }
            val result = LibraryRepository.importFromUri(getApplication(), uri)
            _state.update { it.copy(importing = false, importingName = null) }
            handleImportResult(result)
        }
    }

    fun importFromFile(file: File) {
        if (_state.value.importing) return
        viewModelScope.launch {
            _state.update { it.copy(importing = true, importingName = file.name) }
            val result = LibraryRepository.importFromFile(getApplication(), file)
            _state.update { it.copy(importing = false, importingName = null) }
            handleImportResult(result)
        }
    }

    /**
     * 扫码/链接导入：先下载到缓存，再走和本地文件完全一致的校验导入流程。
     * 失败时只提示原因，不留下半截文件。
     */
    fun importFromUrl(rawUrl: String) {
        if (_state.value.importing || _state.value.download != null) return
        val displayName = runCatching { RemoteImportService.fileNameFor(rawUrl) }
            .getOrDefault("扫码导入.db")
        downloadJob = viewModelScope.launch {
            try {
                _state.update { it.copy(download = DownloadState(name = displayName)) }
                val file = try {
                    RemoteImportService.download(getApplication(), rawUrl) { bytes, total ->
                        _state.update { current ->
                            current.copy(
                                download = DownloadState(
                                    name = current.download?.name ?: displayName,
                                    bytes = bytes,
                                    total = total
                                )
                            )
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppMessages.message(e.message ?: "下载失败")
                    return@launch
                }

                _state.update { it.copy(importing = true, importingName = file.name) }
                val result = LibraryRepository.importFromFile(getApplication(), file)
                file.delete()
                _state.update { it.copy(importing = false, importingName = null) }
                handleImportResult(result)
            } finally {
                _state.update { it.copy(download = null) }
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _state.update { it.copy(download = null) }
    }

    private fun handleImportResult(result: Result<com.shiye.reader.data.ImportService.Result>) {
        result.fold(
            onSuccess = { res ->
                val conflict = res.conflict
                if (conflict != null) {
                    // 先别入库：同名库是覆盖还是并存只能由用户决定，暂存文件先留着
                    _state.update { it.copy(conflict = conflict) }
                } else if (res.existing) {
                    AppMessages.askSwitch(res.entry, alreadyImported = true)
                } else if (AppDatabase.currentId.value == null) {
                    switchTo(res.entry.id, silent = true)
                    AppMessages.message("已导入「${res.entry.displayName}」，共 ${res.entry.articleCount} 篇")
                } else {
                    AppMessages.askSwitch(res.entry)
                }
            },
            onFailure = { e ->
                AppMessages.message(e.message ?: "导入失败")
            }
        )
    }

    // ------------------------------------------------------------ 同名库冲突

    /** 用新文件覆盖同名旧库（旧库里的收藏、撤销记录会一起消失） */
    fun replaceConflict() {
        val conflict = _state.value.conflict ?: return
        _state.update { it.copy(conflict = null, importing = true, importingName = conflict.old.displayName) }
        viewModelScope.launch {
            val result = LibraryRepository.replaceConflict(conflict)
            _state.update { it.copy(importing = false, importingName = null) }
            result.fold(
                onSuccess = { entry ->
                    AppMessages.message("已用新文件替换「${entry.displayName}」，共 ${entry.articleCount} 篇")
                },
                onFailure = { e -> AppMessages.message(e.message ?: "替换失败") }
            )
        }
    }

    /** 两个都留：新库另起一条记录 */
    fun keepBothConflict() {
        val conflict = _state.value.conflict ?: return
        _state.update { it.copy(conflict = null, importing = true, importingName = "正在导入…") }
        viewModelScope.launch {
            val result = LibraryRepository.keepBothConflict(conflict)
            _state.update { it.copy(importing = false, importingName = null) }
            result.fold(
                onSuccess = { entry ->
                    if (AppDatabase.currentId.value == null) {
                        switchTo(entry.id, silent = true)
                        AppMessages.message("已导入「${entry.displayName}」，共 ${entry.articleCount} 篇")
                    } else {
                        AppMessages.askSwitch(entry)
                    }
                },
                onFailure = { e -> AppMessages.message(e.message ?: "导入失败") }
            )
        }
    }

    /** 放弃这次导入（点弹窗外面或返回），暂存文件删掉，已有的库不动 */
    fun dismissConflict() {
        val conflict = _state.value.conflict ?: return
        _state.update { it.copy(conflict = null) }
        ImportService.discard(conflict)
    }

    // ------------------------------------------------------------ 切换 / 删除

    fun switchTo(id: String, silent: Boolean = false) {
        viewModelScope.launch {
            AppDatabase.switchTo(id).fold(
                onSuccess = {
                    val name = AppDatabase.findEntry(id)?.displayName ?: "数据库"
                    if (!silent) AppMessages.message("已切换到「$name」")
                },
                onFailure = { e ->
                    AppMessages.message(e.message ?: "切换失败")
                }
            )
        }
    }

    fun delete(entry: DbEntry) {
        viewModelScope.launch {
            AppDatabase.removeEntry(entry.id).fold(
                onSuccess = { AppMessages.message("已删除「${entry.displayName}」") },
                onFailure = { e -> AppMessages.message(e.message ?: "删除失败") }
            )
        }
    }

    fun isCurrent(entry: DbEntry): Boolean = entry.id == _state.value.currentId

    /** 把磁盘上未登记的库文件重新收编（registry.json 丢失或写坏时的兜底） */
    fun recoverOrphans() {
        if (_state.value.recovering) return
        viewModelScope.launch {
            _state.update { it.copy(recovering = true) }
            val result = AppDatabase.recoverOrphans()
            _state.update { it.copy(recovering = false) }
            result.fold(
                onSuccess = { count ->
                    AppMessages.message(
                        if (count > 0) "已恢复 $count 个数据库" else "没有找到可恢复的库文件"
                    )
                },
                onFailure = { e -> AppMessages.message(e.message ?: "恢复失败") }
            )
        }
    }

    fun resetImportState() {
        _state.update { it.copy(importing = false, importingName = null) }
    }
}
