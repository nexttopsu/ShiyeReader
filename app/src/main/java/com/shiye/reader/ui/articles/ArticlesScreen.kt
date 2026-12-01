package com.shiye.reader.ui.articles

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shiye.reader.data.AppDatabase
import com.shiye.reader.data.ArticleListItem
import com.shiye.reader.data.DetailStatus
import com.shiye.reader.data.FontScale
import com.shiye.reader.data.Prefs
import com.shiye.reader.data.SortField
import com.shiye.reader.data.TimeText
import com.shiye.reader.data.UndoStore
import com.shiye.reader.ui.common.ArticleListSkeleton
import com.shiye.reader.ui.common.EmptyState
import com.shiye.reader.ui.common.ErrorState
import com.shiye.reader.ui.common.MetaDivider
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import com.shiye.reader.ui.common.ShiyeIcons

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ArticlesScreen(
    viewModel: ArticlesViewModel,
    fontScale: FontScale,
    onOpenArticle: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    onGoToDatabases: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val history by Prefs.history.collectAsStateWithLifecycle()
    val pendingUndo by UndoStore.pending.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAdvanced by remember { mutableStateOf(false) }

    // 删除后的撤销 Snackbar，消失即丢弃撤销数据
    LaunchedEffect(pendingUndo) {
        val pending = pendingUndo ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = if (pending.count > 1) "已删除 ${pending.count} 篇" else "已删除",
            actionLabel = "撤销",
            duration = SnackbarDuration.Long
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoLastDelete(pending)
        } else {
            UndoStore.clear()
        }
    }

    LaunchedEffect(state.error) {
        val message = state.error ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            when {
                state.selectionMode -> SelectionTopBar(
                    count = state.selection.size,
                    onCancel = viewModel::exitSelection,
                    onSelectAll = viewModel::selectAll,
                    onDelete = viewModel::deleteSelected
                )

                state.searchOpen -> SearchTopBar(
                    query = state.searchInput,
                    onQueryChange = viewModel::onSearchInputChange,
                    onSubmit = viewModel::submitSearch,
                    onBack = viewModel::closeSearch,
                    onClear = { viewModel.onSearchInputChange("") }
                )

                else -> TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "拾页",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
                            )
                            val subtitle = state.dbEntry?.displayName
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = viewModel::openSearch) {
                            Icon(Icons.Outlined.Search, contentDescription = "搜索")
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Outlined.Settings, contentDescription = "设置")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.imePadding()
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            if (!state.selectionMode) {
                FilterChipsRow(
                    state = state,
                    onSite = viewModel::setSite,
                    onCategory = viewModel::setCategory,
                    onToggleStatus = viewModel::toggleStatus,
                    onClearStatuses = { viewModel.setStatuses(emptySet()) },
                    onMore = { showAdvanced = true }
                )
            }

            if (state.searchOpen && state.searchInput.isBlank() && history.isNotEmpty()) {
                SearchHistoryCard(
                    history = history,
                    onPick = viewModel::useHistory,
                    onRemove = viewModel::removeHistory,
                    onClearAll = viewModel::clearHistory
                )
            }

            ResultHeader(
                total = state.total,
                query = state.filter.query,
                showReset = state.filter.hasAnything,
                hasDb = state.hasDb,
                onReset = viewModel::clearAll
            )

            Box(modifier = Modifier.weight(1f)) {
                when {
                    state.loading && state.items.isEmpty() && state.hasDb -> ArticleListSkeleton(
                        modifier = Modifier.fillMaxSize()
                    )

                    !state.hasDb -> EmptyState(
                        icon = ShiyeIcons.Storage,
                        title = "还没有数据库",
                        message = "导入一个由拾页采集平台导出的 .db 文件，就能离线翻阅里面的文章。",
                        actionLabel = "去导入数据库",
                        onAction = onGoToDatabases
                    )

                    state.error != null && state.items.isEmpty() -> ErrorState(
                        message = state.error ?: "读取失败",
                        onRetry = viewModel::retry
                    )

                    state.isEmptyResult -> NoResultState(
                        hasFilters = state.filter.hasAnything,
                        onReset = viewModel::clearAll
                    )

                    else -> ArticleList(
                        items = state.items,
                        query = state.filter.query,
                        selectionMode = state.selectionMode,
                        selection = state.selection,
                        loadingMore = state.loadingMore,
                        refreshing = state.refreshing,
                        hasMore = state.hasMore,
                        viewModel = viewModel,
                        fontScale = fontScale,
                        onOpenArticle = onOpenArticle
                    )
                }
            }
        }
    }

    if (showAdvanced) {
        AdvancedFilterSheet(
            state = state,
            onDismiss = { showAdvanced = false },
            onApply = { articleFrom, articleTo, createdFrom, createdTo, sort, asc ->
                viewModel.applyAdvanced(articleFrom, articleTo, createdFrom, createdTo, sort, asc)
                showAdvanced = false
            },
            onReset = {
                viewModel.resetFilters()
                showAdvanced = false
            }
        )
    }
}

// ------------------------------------------------------------------ 列表

@Composable
private fun ArticleList(
    items: List<ArticleListItem>,
    query: String,
    selectionMode: Boolean,
    selection: Set<Long>,
    loadingMore: Boolean,
    refreshing: Boolean,
    hasMore: Boolean,
    viewModel: ArticlesViewModel,
    fontScale: FontScale,
    onOpenArticle: (Long) -> Unit
) {
    val listState = rememberLazyListState()
    var entranceWindow by remember { mutableStateOf(true) }
    var restored by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        delay(900)
        entranceWindow = false
    }

    LaunchedEffect(items.isNotEmpty()) {
        if (!restored && items.isNotEmpty()) {
            val index = viewModel.restoredScroll()
            if (index > 0) runCatching { listState.scrollToItem(index) }
            restored = true
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { viewModel.saveScroll(it) }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            items.isNotEmpty() && lastVisible >= items.size - 6
        }
    }
    LaunchedEffect(shouldLoadMore, hasMore, items.size) {
        if (shouldLoadMore && hasMore) viewModel.loadMore()
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                Column(modifier = Modifier.animateItem()) {
                    Entrance(index = index, enabled = entranceWindow) {
                        ArticleCard(
                            item = item,
                            query = query,
                            selected = item.id in selection,
                            selectionMode = selectionMode,
                            onClick = {
                                if (selectionMode) viewModel.toggleSelection(item.id) else onOpenArticle(item.id)
                            },
                            onLongClick = {
                                if (selectionMode) viewModel.toggleSelection(item.id)
                                else viewModel.enterSelection(item.id)
                            },
                            modifier = Modifier.padding(horizontal = 10.dp)
                        )
                    }
                    if (index < items.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp),
                            thickness = 0.6.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        )
                    }
                }
            }
            if (loadingMore) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (!hasMore && items.size > 12) {
                item {
                    Text(
                        text = "已经到底了 · 共 ${items.size} 篇",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
        if (refreshing) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** 首屏错位淡入：每项延迟 30ms，最多 8 项；只用透明度+位移，避免影响 item 测量 */
@Composable
private fun Entrance(index: Int, enabled: Boolean, content: @Composable () -> Unit) {
    var target by remember { mutableStateOf(if (enabled) 0f else 1f) }
    val alpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 260)
    )
    LaunchedEffect(Unit) {
        if (enabled) {
            delay((index.coerceAtMost(7) * 30).toLong())
            target = 1f
        }
    }
    Box(
        modifier = Modifier.graphicsLayer {
            this.alpha = alpha
            translationY = (1f - alpha) * 24f
        }
    ) {
        content()
    }
}

@Composable
private fun NoResultState(hasFilters: Boolean, onReset: () -> Unit) {
    EmptyState(
        icon = ShiyeIcons.SearchOff,
        title = "没有找到相关文章",
        message = if (hasFilters) "换个关键词，或者清除一部分筛选条件再试试。" else "这个数据库里还没有文章。",
        actionLabel = if (hasFilters) "清除筛选" else null,
        onAction = if (hasFilters) onReset else null
    )
}

// ------------------------------------------------------------------ 顶部栏

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    count: Int,
    onCancel: () -> Unit,
    onSelectAll: () -> Unit,
    onDelete: () -> Unit
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onCancel) {
                Icon(Icons.Outlined.Close, contentDescription = "取消选择")
            }
        },
        title = {
            Text(
                text = "已选 $count 项",
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
            )
        },
        actions = {
            IconButton(onClick = onSelectAll) {
                Icon(ShiyeIcons.SelectAll, contentDescription = "全选")
            }
            IconButton(onClick = onDelete, enabled = count > 0) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = "删除",
                    tint = if (count > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onClear: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
            }
        },
        title = {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
                placeholder = { Text("搜索标题、摘要或正文", style = MaterialTheme.typography.bodyMedium) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    onSubmit()
                    keyboard?.hide()
                })
            )
        },
        actions = {
            if (query.isNotEmpty()) {
                IconButton(onClick = onClear) {
                    Icon(Icons.Outlined.Clear, contentDescription = "清空")
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background
        )
    )
}

// ------------------------------------------------------------------ 筛选 chips

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterChipsRow(
    state: ArticlesViewModel.UiState,
    onSite: (Long?) -> Unit,
    onCategory: (Long?) -> Unit,
    onToggleStatus: (String) -> Unit,
    onClearStatuses: () -> Unit,
    onMore: () -> Unit
) {
    val filter = state.filter
    val advancedActive = filter.articleFrom != null || filter.articleToExclusive != null ||
        filter.createdFrom != null || filter.createdToExclusive != null || filter.sort != SortField.ID

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 站点
        Box {
            var open by remember { mutableStateOf(false) }
            val selectedName = state.sites.firstOrNull { it.id == filter.siteId }?.name
            FilterChip(
                selected = filter.siteId != null,
                onClick = { open = true },
                label = { Text(selectedName ?: "全部站点", maxLines = 1) }
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(
                    text = { Text("全部站点") },
                    leadingIcon = { CheckSlot(filter.siteId == null) },
                    onClick = {
                        onSite(null)
                        open = false
                    }
                )
                state.sites.forEach { site ->
                    DropdownMenuItem(
                        text = { Text(site.name) },
                        leadingIcon = { CheckSlot(filter.siteId == site.id) },
                        onClick = {
                            onSite(site.id)
                            open = false
                        }
                    )
                }
            }
        }

        // 栏目
        Box {
            var open by remember { mutableStateOf(false) }
            val selectedName = state.categories.firstOrNull { it.id == filter.categoryId }?.name
            FilterChip(
                selected = filter.categoryId != null,
                onClick = { open = true },
                label = { Text(selectedName ?: "全部栏目", maxLines = 1) }
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(
                    text = { Text("全部栏目") },
                    leadingIcon = { CheckSlot(filter.categoryId == null) },
                    onClick = {
                        onCategory(null)
                        open = false
                    }
                )
                state.categories.forEach { category ->
                    DropdownMenuItem(
                        text = { Text(category.name) },
                        leadingIcon = { CheckSlot(filter.categoryId == category.id) },
                        onClick = {
                            onCategory(category.id)
                            open = false
                        }
                    )
                }
            }
        }

        // 状态（多选）
        Box {
            var open by remember { mutableStateOf(false) }
            val count = filter.statuses.size
            FilterChip(
                selected = count > 0,
                onClick = { open = true },
                label = {
                    Text(
                        when (count) {
                            0 -> "全部状态"
                            1 -> DetailStatus.label(filter.statuses.first())
                            else -> "已选 $count 个状态"
                        }
                    )
                }
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                listOf(DetailStatus.PENDING, DetailStatus.COLLECTED, DetailStatus.FAILED).forEach { status ->
                    DropdownMenuItem(
                        text = {
                            val used = state.statuses.firstOrNull { it.first == status }?.second
                            Text(if (used != null) "${DetailStatus.label(status)}（$used）" else DetailStatus.label(status))
                        },
                        leadingIcon = { CheckSlot(status in filter.statuses) },
                        onClick = { onToggleStatus(status) }
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("清除状态筛选") },
                    onClick = {
                        onClearStatuses()
                        open = false
                    }
                )
            }
        }

        // 更多筛选
        FilterChip(
            selected = advancedActive,
            onClick = onMore,
            label = { Text("更多筛选") },
            leadingIcon = {
                Icon(ShiyeIcons.FilterList, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        )
    }
}

@Composable
private fun CheckSlot(selected: Boolean) {
    if (selected) {
        Icon(
            Icons.Outlined.Check,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.primary
        )
    } else {
        Spacer(Modifier.width(18.dp))
    }
}

// ------------------------------------------------------------------ 结果信息 / 搜索历史

@Composable
private fun ResultHeader(
    total: Int?,
    query: String,
    showReset: Boolean,
    hasDb: Boolean,
    onReset: () -> Unit
) {
    if (!hasDb) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 8.dp, top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (total != null) "共 $total 篇" else "加载中…",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (query.isNotBlank()) {
            MetaDivider()
            Text(
                text = "关键词「$query」",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.weight(1f))
        if (showReset) {
            TextButton(onClick = onReset) {
                Text("清除筛选", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchHistoryCard(
    history: List<String>,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClearAll: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "最近搜索",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClearAll, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("全部清空", style = MaterialTheme.typography.labelSmall)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                history.forEach { keyword ->
                    Row(
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.surface,
                                RoundedCornerShape(999.dp)
                            )
                            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = keyword,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clickable { onPick(keyword) }
                                .padding(top = 10.dp)
                        )
                        IconButton(onClick = { onRemove(keyword) }) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "删除该记录",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 更多筛选

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdvancedFilterSheet(
    state: ArticlesViewModel.UiState,
    onDismiss: () -> Unit,
    onApply: (LocalDate?, LocalDate?, LocalDate?, LocalDate?, SortField, Boolean) -> Unit,
    onReset: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val filter = state.filter
    var articleFrom by remember { mutableStateOf(isoToDate(filter.articleFrom)) }
    var articleTo by remember { mutableStateOf(isoToDate(filter.articleToExclusive?.let { minusOneDayIso(it) })) }
    var createdFrom by remember { mutableStateOf(isoToDate(filter.createdFrom)) }
    var createdTo by remember { mutableStateOf(isoToDate(filter.createdToExclusive?.let { minusOneDayIso(it) })) }
    var sort by remember { mutableStateOf(filter.sort) }
    var ascending by remember { mutableStateOf(filter.ascending) }

    var editing by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text("更多筛选", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(18.dp))

            Text("文章时间", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            RangeRow(
                from = articleFrom,
                to = articleTo,
                onPick = { editing = "article" },
                onClear = {
                    articleFrom = null
                    articleTo = null
                }
            )

            Spacer(Modifier.height(18.dp))
            Text("采集时间", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            RangeRow(
                from = createdFrom,
                to = createdTo,
                onPick = { editing = "created" },
                onClear = {
                    createdFrom = null
                    createdTo = null
                }
            )

            Spacer(Modifier.height(20.dp))
            Text("排序字段", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SortField.entries.forEach { field ->
                    FilterChip(
                        selected = sort == field,
                        onClick = { sort = field },
                        label = { Text(field.label) }
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("排序方向", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !ascending, onClick = { ascending = false }, label = { Text("降序（新→旧）") })
                FilterChip(selected = ascending, onClick = { ascending = true }, label = { Text("升序（旧→新）") })
            }

            Spacer(Modifier.height(26.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onReset) { Text("重置") }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onApply(articleFrom, articleTo, createdFrom, createdTo, sort, ascending) },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("应用")
                }
            }
        }
    }

    if (editing != null) {
        val from = if (editing == "article") articleFrom else createdFrom
        val to = if (editing == "article") articleTo else createdTo
        DateRangeDialog(
            initialFrom = from,
            initialTo = to,
            onDismiss = { editing = null },
            onConfirm = { f, t ->
                if (editing == "article") {
                    articleFrom = f
                    articleTo = t
                } else {
                    createdFrom = f
                    createdTo = t
                }
                editing = null
            }
        )
    }
}

@Composable
private fun RangeRow(
    from: LocalDate?,
    to: LocalDate?,
    onPick: () -> Unit,
    onClear: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = onPick, shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Outlined.DateRange, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = when {
                    from == null && to == null -> "不限"
                    from != null && to != null -> "${from} 至 $to"
                    from != null -> "$from 起"
                    else -> "至 $to"
                },
                style = MaterialTheme.typography.labelMedium
            )
        }
        if (from != null || to != null) {
            TextButton(onClick = onClear) { Text("清除") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRangeDialog(
    initialFrom: LocalDate?,
    initialTo: LocalDate?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate?, LocalDate?) -> Unit
) {
    val pickerState = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initialFrom?.let { dateToUtcMillis(it) },
        initialSelectedEndDateMillis = initialTo?.let { dateToUtcMillis(it) }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onConfirm(
                    pickerState.selectedStartDateMillis?.let { millisToDate(it) },
                    pickerState.selectedEndDateMillis?.let { millisToDate(it) }
                )
            }) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    ) {
        DateRangePicker(
            state = pickerState,
            modifier = Modifier.weight(1f),
            showModeToggle = false,
            title = {
                Text(
                    "选择时间范围",
                    modifier = Modifier.padding(start = 24.dp, top = 16.dp),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        )
    }
}

// ------------------------------------------------------------------ 日期辅助

private fun dateToUtcMillis(date: LocalDate): Long =
    date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun millisToDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

private fun isoToDate(iso: String?): LocalDate? {
    val instant = TimeText.parse(iso) ?: return null
    return instant.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
}

/** 右开区间上界 → 展示用的结束日期 */
private fun minusOneDayIso(iso: String): String {
    val instant = TimeText.parse(iso) ?: return iso
    return TimeText.dayStartIso(instant.atZone(java.time.ZoneId.systemDefault()).toLocalDate().minusDays(1))
}
