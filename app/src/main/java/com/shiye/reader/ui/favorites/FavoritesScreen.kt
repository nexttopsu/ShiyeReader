package com.shiye.reader.ui.favorites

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shiye.reader.data.UndoStore
import com.shiye.reader.ui.articles.ArticleCard
import com.shiye.reader.ui.common.ArticleListSkeleton
import com.shiye.reader.ui.common.EmptyState
import com.shiye.reader.ui.common.ErrorState
import com.shiye.reader.ui.common.ListEntrance
import com.shiye.reader.ui.common.ShiyeIcons
import kotlinx.coroutines.delay

/**
 * 收藏 tab：和文章列表同一套卡片样式（[ArticleCard] + 细分割线 + 错位淡入），
 * 但不带任何筛选 —— 就是「按收藏时间倒序」的一条线。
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

    // 从收藏进详情页删除后，撤销入口挂在收藏页自己身上（和文章列表一致）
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

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "收藏",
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
            ResultHeader(total = state.total, hasDb = state.hasDb)

            Box(modifier = Modifier.weight(1f)) {
                when {
                    // 首次加载（还没有任何数据）时才出骨架屏；之后刷新只在顶部走细进度条
                    state.loading && state.items.isEmpty() && state.hasDb -> ArticleListSkeleton(
                        modifier = Modifier.fillMaxSize()
                    )

                    !state.hasDb -> EmptyState(
                        icon = ShiyeIcons.Storage,
                        title = "还没有数据库",
                        message = "导入一个由拾页采集平台导出的 .db 文件，就能离线翻阅并收藏里面的文章。",
                        actionLabel = "去导入数据库",
                        onAction = onGoToDatabases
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

                    else -> FavoriteList(
                        state = state,
                        onOpenArticle = onOpenArticle,
                        onLoadMore = viewModel::loadMore
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultHeader(total: Int?, hasDb: Boolean) {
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
            text = "按收藏时间倒序",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FavoriteList(
    state: FavoritesViewModel.UiState,
    onOpenArticle: (Long) -> Unit,
    onLoadMore: () -> Unit
) {
    val listState = rememberLazyListState()
    var entranceWindow by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        delay(900)
        entranceWindow = false
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            state.items.isNotEmpty() && lastVisible >= state.items.size - 6
        }
    }
    LaunchedEffect(shouldLoadMore, state.hasMore, state.items.size) {
        if (shouldLoadMore && state.hasMore) onLoadMore()
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            itemsIndexed(state.items, key = { _, item -> item.id }) { index, item ->
                Column(modifier = Modifier.animateItem()) {
                    ListEntrance(index = index, enabled = entranceWindow) {
                        ArticleCard(
                            item = item,
                            query = "",
                            selected = false,
                            selectionMode = false,
                            onClick = { onOpenArticle(item.id) },
                            onLongClick = { onOpenArticle(item.id) },
                            modifier = Modifier.padding(horizontal = 10.dp)
                        )
                    }
                    if (index < state.items.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp),
                            thickness = 0.6.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        )
                    }
                }
            }
            if (state.loadingMore) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (!state.hasMore && state.items.size > 12) {
                item {
                    Text(
                        text = "已经到底了 · 共 ${state.items.size} 篇",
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
        if (state.refreshing) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
