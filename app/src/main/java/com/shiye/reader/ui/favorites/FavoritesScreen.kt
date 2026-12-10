package com.shiye.reader.ui.favorites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shiye.reader.data.ArticleListItem
import com.shiye.reader.data.UndoStore
import com.shiye.reader.ui.articles.ArticleCard
import com.shiye.reader.ui.common.ArticleListSkeleton
import com.shiye.reader.ui.common.EmptyState
import com.shiye.reader.ui.common.ErrorState
import com.shiye.reader.ui.common.FadingScrollbar
import com.shiye.reader.ui.common.ListEntrance
import com.shiye.reader.ui.common.ShiyeIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 书架 tab：上面一个「收藏 / 最近阅读」分段，两段都用同一套卡片样式
 * （[ArticleCard] + 细分割线 + 错位淡入），都不带筛选 —— 就是一条线。
 *
 * 收藏是「我主动存的」，按收藏时间倒序、可以分页；最近阅读是「我打开过的」，
 * 存在本地偏好里、最多 50 条、不需要分页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(
    viewModel: FavoritesViewModel,
    onOpenArticle: (Long) -> Unit,
    onGoToDatabases: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pendingUndo by UndoStore.pending.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // 从书架进详情页删除后，撤销入口挂在这里（和文章列表一致）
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

    // 错误只提示一次，页面里保留错误态和「重试」，下次成功加载时 error 会自己清掉
    LaunchedEffect(state.error) {
        val message = state.error ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
    }

    val recentMode = state.section == FavoritesViewModel.Section.RECENT

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "书架",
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
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            // 没导库时两个分段都没内容可看，整行收起（和文章页筛选行同一套规矩）
            if (state.hasDb) {
                SectionSwitch(
                    section = state.section,
                    showClear = recentMode && state.recent.isNotEmpty(),
                    onSelect = viewModel::selectSection,
                    onClear = {
                        viewModel.clearRecent()
                        scope.launch {
                            snackbarHostState.showSnackbar("已清除最近阅读记录")
                        }
                    }
                )
            }

            BookHeader(
                total = if (recentMode) state.recent.size else state.total,
                hasDb = state.hasDb,
                recentMode = recentMode
            )

            Box(modifier = Modifier.weight(1f)) {
                when {
                    !state.hasDb -> EmptyState(
                        icon = ShiyeIcons.Storage,
                        title = "还没有数据库",
                        message = "导入一个由拾页采集平台导出的 .db 文件，就能离线翻阅并收藏里面的文章。",
                        actionLabel = "去导入数据库",
                        onAction = onGoToDatabases
                    )

                    recentMode -> when {
                        state.recentLoading && state.recent.isEmpty() -> ArticleListSkeleton(
                            modifier = Modifier.fillMaxSize()
                        )

                        state.isRecentEmpty -> EmptyState(
                            icon = ShiyeIcons.MenuBook,
                            title = "还没有阅读记录",
                            message = "打开任意一篇文章，这里会自动记下最近读过的，最多保留 50 篇。"
                        )

                        else -> BookList(
                            items = state.recent,
                            hasMore = false,
                            loadingMore = false,
                            refreshing = false,
                            entranceKey = FavoritesViewModel.Section.RECENT,
                            onOpenArticle = onOpenArticle,
                            onLoadMore = {},
                            progressById = state.recentProgress
                        )
                    }

                    // 首次加载（还没有任何数据）时才出骨架屏；之后刷新只在顶部走细进度条
                    state.loading && state.items.isEmpty() -> ArticleListSkeleton(
                        modifier = Modifier.fillMaxSize()
                    )

                    state.error != null && state.items.isEmpty() -> ErrorState(
                        message = state.error ?: "读取失败",
                        onRetry = viewModel::retry
                    )

                    state.isEmpty -> EmptyState(
                        icon = ShiyeIcons.Bookmark,
                        title = "还没有收藏",
                        message = "在文章详情页点「收藏」，收藏过的文章会按收藏时间倒序排在这里。"
                    )

                    else -> BookList(
                        items = state.items,
                        hasMore = state.hasMore,
                        loadingMore = state.loadingMore,
                        refreshing = state.refreshing,
                        entranceKey = FavoritesViewModel.Section.FAVORITES,
                        onOpenArticle = onOpenArticle,
                        onLoadMore = viewModel::loadMore
                    )
                }
            }
        }
    }
}

/**
 * 「收藏 / 最近阅读」两个分段。用 FilterChip 而不是 M3 的分段按钮：
 * 整个 app 的筛选项都是这个样子，这里没必要引一套新控件。
 */
@Composable
private fun SectionSwitch(
    section: FavoritesViewModel.Section,
    showClear: Boolean,
    onSelect: (FavoritesViewModel.Section) -> Unit,
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 8.dp, top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            selected = section == FavoritesViewModel.Section.FAVORITES,
            onClick = { onSelect(FavoritesViewModel.Section.FAVORITES) },
            label = { Text("收藏") }
        )
        FilterChip(
            selected = section == FavoritesViewModel.Section.RECENT,
            onClick = { onSelect(FavoritesViewModel.Section.RECENT) },
            label = { Text("最近阅读") }
        )
        Spacer(Modifier.weight(1f))
        if (showClear) {
            TextButton(onClick = onClear) {
                Text("清除", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun BookHeader(total: Int?, hasDb: Boolean, recentMode: Boolean) {
    if (!hasDb) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (total != null) "共 $total 篇" else "加载中…",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = if (recentMode) "最近打开的排在最前" else "按收藏时间倒序",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun BookList(
    items: List<ArticleListItem>,
    hasMore: Boolean,
    loadingMore: Boolean,
    refreshing: Boolean,
    entranceKey: FavoritesViewModel.Section,
    onOpenArticle: (Long) -> Unit,
    onLoadMore: () -> Unit,
    /** 只有最近阅读会传：卡片底部显示「读到 37%」 */
    progressById: Map<Long, Float> = emptyMap()
) {
    val listState = rememberLazyListState()
    var entranceWindow by remember(entranceKey) { mutableStateOf(true) }

    LaunchedEffect(entranceKey) {
        entranceWindow = true
        delay(900)
        entranceWindow = false
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            items.isNotEmpty() && lastVisible >= items.size - 6
        }
    }
    LaunchedEffect(shouldLoadMore, hasMore, items.size) {
        if (shouldLoadMore && hasMore) onLoadMore()
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                Column(modifier = Modifier.animateItem()) {
                    ListEntrance(index = index, enabled = entranceWindow) {
                        ArticleCard(
                            item = item,
                            query = "",
                            selected = false,
                            selectionMode = false,
                            onClick = { onOpenArticle(item.id) },
                            onLongClick = { onOpenArticle(item.id) },
                            modifier = Modifier.padding(horizontal = 10.dp),
                            readProgress = progressById[item.id]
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
                        textAlign = TextAlign.Center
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
        FadingScrollbar(
            state = listState,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 2.dp, top = 6.dp, bottom = 6.dp)
        )
    }
}
