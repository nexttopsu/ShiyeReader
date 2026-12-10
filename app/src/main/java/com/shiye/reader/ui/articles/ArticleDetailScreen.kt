package com.shiye.reader.ui.articles

import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shiye.reader.data.ArticleDetail
import com.shiye.reader.data.AppDatabase
import com.shiye.reader.data.FontScale
import com.shiye.reader.data.ParseMode
import com.shiye.reader.data.Prefs
import com.shiye.reader.data.ReadingPosition
import com.shiye.reader.data.TimeText
import com.shiye.reader.data.splitSentenceParagraphs
import com.shiye.reader.ui.common.ErrorState
import com.shiye.reader.ui.common.FadingScrollbar
import com.shiye.reader.ui.common.ShimmerBox
import com.shiye.reader.ui.common.StatusLabel
import com.shiye.reader.ui.theme.readingGap
import com.shiye.reader.ui.theme.readingStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.shiye.reader.ui.common.ShiyeIcons
import com.shiye.reader.ui.html.Html
import com.shiye.reader.ui.html.HtmlBlock
import com.shiye.reader.ui.html.HtmlBody

/**
 * LazyColumn 里「一项」的近似高度（像素）。只用来把「第几项 + 项内偏移」换算成可比较、
 * 单调递增的滚动位置，用来判断用户在往下读还是往回滑 —— 不需要真实高度，
 * 只要保证跨一项的步子远大于触发阈值（28dp / 40dp）即可。
 */
private const val ITEM_STEP = 1200f

/** 正文之前的固定项数：信息条 + 分隔线 */
private const val HEAD_ITEMS = 2

/** 正文之后的固定项数：页脚 + 给操作条留的底部留白 */
private const val TAIL_ITEMS = 2

/** 滚动停手多久之后记一次位置。滚动过程中每帧写盘没有意义，停稳一次就够 */
private const val SAVE_DELAY_MS = 400L

/**
 * 把上次记下的位置换算成这次列表里的落点（下标, 项内偏移）。
 *
 * 条目总数一致（绝大多数情况）时直接用原下标和偏移，落点就是半路关掉时的那一屏；
 * 不一致说明正文分段变了 —— 切过解析方式、或文章被重新采集过。这时按「读过的比例」
 * 等比换算，宁可差几段，也不能把读了一半的人直接扔回页首。
 */
internal fun resumeAt(saved: ReadingPosition?, contentCount: Int): Pair<Int, Int> {
    if (saved == null || contentCount <= 0) return 0 to 0
    val lastContentIndex = HEAD_ITEMS + contentCount - 1
    val total = contentCount + HEAD_ITEMS + TAIL_ITEMS
    if (saved.total == total) {
        return saved.index.coerceIn(0, lastContentIndex) to saved.offset.coerceAtLeast(0)
    }
    val savedContent = (saved.total - HEAD_ITEMS - TAIL_ITEMS).coerceAtLeast(1)
    val savedIndex = (saved.index - HEAD_ITEMS).coerceIn(0, savedContent - 1)
    val target = (savedIndex.toFloat() / savedContent * contentCount).toInt()
    return (HEAD_ITEMS + target).coerceIn(0, lastContentIndex) to 0
}

/**
 * 已读比例 0~1，给「最近阅读」卡片显示「读到 37%」。
 *
 * 分母用的是记录当时的总项数（[ReadingPosition.total]），所以切过字号或换过解析方式
 * 之后比例会有点偏差 —— 那是一条历史快照，本来只用来给个大致印象，不追求精确到段。
 * 项内偏移（[ReadingPosition.offset]）也算不进去：每段高度差得太多，硬加只会假装精确。
 *
 * 没有位置记录时返回 null：停在页首的位置会被主动清掉（见 `Prefs.saveReadingPosition`），
 * 所以「点进去但一个字没读」的文章本来就没有进度可显示。
 */
internal fun readFraction(saved: ReadingPosition?): Float? {
    if (saved == null) return null
    val readable = (saved.total - HEAD_ITEMS - TAIL_ITEMS).coerceAtLeast(1)
    // 下标落在正文第一项时已经算读了一点点（否则第一篇永远显示 0%，看着像没生效）
    val read = (saved.index - HEAD_ITEMS + 1).coerceIn(0, readable)
    // 还没进正文（只滑过信息条）就当没有进度：宁可少显示，也不给「读到 0%/1%」这种噪音
    if (read <= 0) return null
    return read.toFloat() / readable
}

/**
 * 把「读到哪儿」持续记下来。挂在详情页正文列表上，页面销毁就跟着结束。
 *
 * 只在滚动停下来 [SAVE_DELAY_MS] 毫秒后写一次（`collectLatest` 会在新位置到来时
 * 取消上一个还在 delay 的任务，等于天然防抖）；退出时补记一次当前真实位置 ——
 * 半路按返回键时最后那次待写的位置往往正好被取消掉，不补的话会退回上一次停手的地方。
 */
@Composable
private fun TrackReadingPosition(
    listState: LazyListState,
    dbKey: String?,
    articleId: Long,
    itemCount: Int,
    saveEnabled: () -> Boolean
) {
    val total = itemCount + HEAD_ITEMS + TAIL_ITEMS
    LaunchedEffect(listState, dbKey, articleId, total) {
        fun snapshot() = ReadingPosition(
            index = listState.firstVisibleItemIndex,
            offset = listState.firstVisibleItemScrollOffset,
            total = total
        )
        try {
            snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                .collectLatest {
                    delay(SAVE_DELAY_MS)
                    if (saveEnabled()) Prefs.saveReadingPosition(dbKey, articleId, snapshot())
                }
        } finally {
            // 取消（离开页面、进程被杀）时补一次；读位置和写偏好都不是挂起操作，可以在 finally 里做
            if (saveEnabled()) Prefs.saveReadingPosition(dbKey, articleId, snapshot())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ArticleDetailScreen(
    viewModel: DetailViewModel,
    onBack: () -> Unit,
    onRemoved: (Set<Long>) -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by Prefs.settings.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    var confirmDelete by remember { mutableStateOf(false) }
    var fontMenu by remember { mutableStateOf(false) }
    var showParseDialog by remember { mutableStateOf(false) }

    // 悬浮操作条：向下阅读时收起，明确往回滑才浮现。
    // 这里是按 dp 累计而不是按单帧像素判断 —— 原先阈值只有 4px（约 1.3dp），
    // 手指在屏幕上轻微一抖、或者惯性滚动末尾被点停产生的回弹，都会把条子弹出来；
    // 长文里滚动距离长、这类小位移更多，误触因此更明显。
    //
    // 正文换成 LazyColumn 后没有 ScrollState 的 value/maxValue 了，这里用
    // 「首条可见项下标 × 近似项高 + 项内偏移」拼一个单调递增的虚拟位置来算位移：
    // 跨项跳变的步子（ITEM_STEP）远大于触发阈值，方向不会判错。
    // 列表还没建起来（正文在解析）时这段自然不跑，条子保持露出。
    var actionsVisible by remember { mutableStateOf(true) }
    val density = LocalDensity.current
    val revealAt = with(density) { 40.dp.toPx() }
    val hideAt = with(density) { 28.dp.toPx() }

    // 删除成功后这一页就要被 pop 掉，正文列表随之销毁、临死前还会「补记一次位置」——
    // 不拦住的话，刚被删掉的文章位置又被写回去了。这个标志只服务那一瞬间。
    val removed = remember { mutableStateOf(false) }

    // 正文解析提到这一层（原来是放在正文组件里）：只有先知道「这次要渲染多少条」，
    // 才能在第一次布局前就把列表放到上次读到的位置 —— 先组合再用 scrollToItem 纠正，
    // 会实实在在画出半帧页首再跳过去，长文里看得很明显。
    val detail = state.detail
    val scheme = MaterialTheme.colorScheme
    val body by produceState<BodyContent?>(
        initialValue = null,
        detail?.id,
        detail?.rawHtml,
        detail?.content,
        detail?.title,
        detail?.url,
        scheme.primary,
        settings.parseMode
    ) {
        val current = detail ?: return@produceState
        value = withContext(Dispatchers.Default) { parseBody(current, scheme.primary, settings.parseMode) }
    }

    val snackbarBottom by animateDpAsState(
        targetValue = if (actionsVisible) 84.dp else 16.dp,
        label = "snackbarBottom"
    )

    fun openOriginal(url: String?) {
        if (url.isNullOrBlank()) {
            scope.launch { snackbarHostState.showSnackbar("该文章没有原文链接") }
            return
        }
        val uri = Uri.parse(url)
        runCatching {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .launchUrl(context, uri)
        }.onFailure {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                .onFailure {
                    scope.launch { snackbarHostState.showSnackbar("没有可用的浏览器") }
                }
        }
    }

    // 正文里的 <a> 与配图统一经由这里，走和「原文」按钮一致的 Custom Tabs
    val linkHandler = remember {
        object : UriHandler {
            override fun openUri(uri: String) = openOriginal(uri)
        }
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeMessage()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = {
                    // 折叠后顶部栏只有一行高度，标题过长时收成单行省略，避免换行挤在一起。
                    // 用 derivedStateOf 包一层：直接读 collapsedFraction 会让标题在折叠过程中每帧重组。
                    val collapsed by remember {
                        derivedStateOf { scrollBehavior.state.collapsedFraction > 0.5f }
                    }
                    Text(
                        text = state.detail?.title ?: "文章",
                        maxLines = if (collapsed) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showParseDialog = true }) {
                        Icon(ShiyeIcons.Paragraph, contentDescription = "解析方式")
                    }
                    Box {
                        IconButton(onClick = { fontMenu = true }) {
                            Icon(ShiyeIcons.FormatSize, contentDescription = "字号")
                        }
                        DropdownMenu(expanded = fontMenu, onDismissRequest = { fontMenu = false }) {
                            FontScale.entries.forEach { scale ->
                                DropdownMenuItem(
                                    text = { Text("${scale.label}号字") },
                                    leadingIcon = {
                                        if (settings.fontScale == scale) {
                                            Icon(
                                                Icons.Outlined.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        } else {
                                            Spacer(Modifier.size(18.dp))
                                        }
                                    },
                                    onClick = {
                                        viewModel.setFontScale(scale)
                                        fontMenu = false
                                    }
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                scrollBehavior = scrollBehavior
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = snackbarBottom)
            )
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            val current = detail
            when {
                state.loading -> DetailSkeleton()
                current == null -> ErrorState(
                    message = state.error ?: "文章不存在",
                    onRetry = viewModel::load
                )
                else -> {
                    // 「最近阅读」只要求打开过：不等正文解析完、也不管有没有滚动，
                    // 一进来就记一条（在详情页待多久都不影响，重复打开只是把时间刷新）
                    LaunchedEffect(current.id) {
                        Prefs.markRead(AppDatabase.currentId.value, current.id)
                    }
                    val parsed = body
                    if (parsed == null) {
                        // 解析还在后台跑：先留在骨架上，别先闪一版空正文再跳位置
                        DetailSkeleton()
                    } else {
                        // 上次读到哪儿（按「库 + 文章」存）。位置只在这里读一次，
                        // 之后滚动写回来的值不会反过来影响本次落点。
                        // key 用 id + 条目数就够了，别拿整个 parsed 当 key —— remember 会按
                        // 结构相等比较，上千个块的 AnnotatedString 逐项比一遍是白花的开销。
                        val dbKey = remember(current.id) { AppDatabase.currentId.value }
                        val start = remember(current.id, parsed.itemCount) {
                            resumeAt(Prefs.readingPosition(dbKey, current.id), parsed.itemCount)
                        }
                        // 关键：初始下标交给 rememberLazyListState，不是先出列表再滚过去。
                        // 此时条目数已经定了，不会像「先按空列表置位」那样被夹到末尾。
                        val listState = rememberLazyListState(start.first, start.second)
                        // 从文章中间接着读，顶栏也该是收起的样子。但顶栏的高度偏移只跟滚动增量走，
                        // 一进来就落在中间时它仍然是展开的 —— 大标题 + 正文第 25 段同时出现在屏幕上，
                        // 看着就像「位置跳到了奇怪的地方」。这里等顶栏量出收起上限后一次性收起来，
                        // 收起后正文区变高，但列表仍停在同一个下标上，落点不变。
                        LaunchedEffect(listState) {
                            if (listState.firstVisibleItemIndex <= 0) return@LaunchedEffect
                            withTimeoutOrNull(600) {
                                snapshotFlow { scrollBehavior.state.heightOffsetLimit }
                                    .first { it < 0f }
                                scrollBehavior.state.heightOffset = scrollBehavior.state.heightOffsetLimit
                            }
                        }
                        TrackReadingPosition(
                            listState = listState,
                            dbKey = dbKey,
                            articleId = current.id,
                            itemCount = parsed.itemCount,
                            saveEnabled = { !removed.value }
                        )
                        LaunchedEffect(listState, revealAt, hideAt) {
                            var last = listState.firstVisibleItemIndex * ITEM_STEP +
                                listState.firstVisibleItemScrollOffset
                            var backward = 0f
                            var forward = 0f
                            snapshotFlow {
                                listState.firstVisibleItemIndex * ITEM_STEP +
                                    listState.firstVisibleItemScrollOffset
                            }.collect { pos ->
                                val delta = (pos - last).toFloat()
                                last = pos
                                when {
                                    // 首尾常驻：滚到顶或读到底不用回滑就能操作
                                    !listState.canScrollBackward || !listState.canScrollForward -> {
                                        backward = 0f
                                        forward = 0f
                                        actionsVisible = true
                                    }

                                    delta > 0f -> {
                                        backward = 0f
                                        forward += delta
                                        if (forward >= hideAt) {
                                            actionsVisible = false
                                            forward = 0f
                                        }
                                    }

                                    delta < 0f -> {
                                        forward = 0f
                                        backward -= delta
                                        // 连续往回滑够 40dp（约一行正文）才认为是「想重读」，露出操作条
                                        if (backward >= revealAt) {
                                            actionsVisible = true
                                            backward = 0f
                                        }
                                    }
                                }
                            }
                        }
                        CompositionLocalProvider(LocalUriHandler provides linkHandler) {
                            DetailContent(
                                detail = current,
                                parsed = parsed,
                                fontScale = settings.fontScale,
                                listState = listState
                            )
                        }
                        // 位置指示器：与正文共用同一个 listState，滑一下就淡入
                        FadingScrollbar(
                            state = listState,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .navigationBarsPadding()
                                .padding(end = 3.dp, top = 12.dp, bottom = 12.dp)
                        )
                    }
                }
            }

            // 悬浮操作条：不占布局高度，阅读时自动收起
            if (state.detail != null) {
                AnimatedVisibility(
                    visible = actionsVisible,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
                    exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 })
                ) {
                    DetailActionBar(
                        favorited = state.favorited,
                        favoriteBusy = state.favoriteBusy,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onCopy = {
                            val url = state.detail?.url
                            if (url.isNullOrBlank()) {
                                scope.launch { snackbarHostState.showSnackbar("该文章没有原文链接") }
                            } else {
                                clipboard.setText(AnnotatedString(url))
                                scope.launch { snackbarHostState.showSnackbar("链接已复制") }
                            }
                        },
                        onDelete = { confirmDelete = true }
                    )
                }
            }
        }
    }

    if (confirmDelete) {
        val detail = state.detail
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这篇文章？") },
            text = {
                Text(
                    "「${detail?.title.orEmpty()}」将从数据库中永久删除，删除后只能通过撤销恢复一次。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        viewModel.delete { ids ->
                            removed.value = true
                            onRemoved(ids)
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            }
        )
    }

    if (showParseDialog) {
        ParseModeDialog(
            current = settings.parseMode,
            onPick = { mode ->
                viewModel.setParseMode(mode)
                showParseDialog = false
            },
            onDismiss = { showParseDialog = false }
        )
    }
}

/**
 * 解析方式选择：两套策略讲清代价，选中即生效（正文按新偏好重新解析一遍）。
 * 这里不写「确定/取消」—— 选错了直接再点另一项就行，不需要二次确认。
 */
@Composable
private fun ParseModeDialog(
    current: ParseMode,
    onPick: (ParseMode) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("解析方式") },
        text = {
            Column {
                Text(
                    "只影响正文怎么分段，不会改动数据库里的内容。",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                ParseMode.entries.forEach { mode ->
                    val selected = mode == current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPick(mode) }
                            .padding(top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(selected = selected, onClick = { onPick(mode) })
                        Column(Modifier.padding(start = 4.dp, top = 10.dp)) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) scheme.primary else scheme.onSurface
                            )
                            Text(
                                text = mode.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

/** 详情页正文的解析结果：有 HTML 块就渲染块，否则退回按空行分段的纯文本 */
private data class BodyContent(val blocks: List<HtmlBlock>, val paragraphs: List<String>) {
    /**
     * 正文在 LazyColumn 里占多少项。空正文也占一项（那条「没有正文内容」的提示），
     * 阅读位置的换算要按真实的项数来，否则总数对不上会被当成「分段变了」。
     */
    val itemCount: Int
        get() = when {
            blocks.isNotEmpty() -> blocks.size
            paragraphs.isNotEmpty() -> paragraphs.size
            else -> 1
        }
}

/**
 * 正文解析（纯函数，跑在 Dispatchers.Default 上）。
 *
 * 顺序：`content` 本身是 HTML 就用它 → 否则用 `rawHtml`（抓的可能是整页，噪声更多）
 * → 都不是 HTML 就按空行分段当纯文本。
 */
private fun parseBody(detail: ArticleDetail, linkColor: Color, parseMode: ParseMode): BodyContent {
    val source = detail.content?.takeIf { Html.looksLikeHtml(it) }
        ?: detail.rawHtml?.takeIf { Html.looksLikeHtml(it) }
    if (parseMode == ParseMode.SENTENCE) {
        // 逐句分段：先把 HTML 压成纯净文本（标签全去），再「换行即分段 +
        // 句末标点断句」。规则是硬的，不看行尾标点比例 —— 所以任何形态的
        // 正文都不会再粘成一整块。代价是丢掉图片和样式，这是这一档的取舍。
        val plain = if (source != null) Html.toPlainText(source) else detail.content.orEmpty()
        val sentences = splitSentenceParagraphs(plain)
        // 纯文本开头常把标题重复一遍，和智能分段那边一样去掉
        val trimmed = if (sentences.firstOrNull()?.trim() == detail.title.trim()) {
            sentences.drop(1)
        } else {
            sentences
        }
        return BodyContent(emptyList(), trimmed)
    }
    if (source == null) return BodyContent(emptyList(), detail.paragraphs)
    val blocks = Html.parse(Html.bodyOf(source), linkColor, detail.url)
    // rawHtml 里的一级标题和顶部 AppBar 标题重复，去掉
    val first = blocks.firstOrNull()
    val trimmed = if (first is HtmlBlock.Heading && first.text.text.trim() == detail.title.trim()) {
        blocks.drop(1)
    } else {
        blocks
    }
    return BodyContent(trimmed, detail.paragraphs)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailContent(
    detail: ArticleDetail,
    parsed: BodyContent,
    fontScale: FontScale,
    listState: LazyListState
) {
    val scheme = MaterialTheme.colorScheme
    // 纯文本兜底分支的段间距要和 HtmlBody 保持一致，都按字号取 1em
    val bodyStyle = readingStyle(fontScale.detailSp)
    val gap = readingGap(bodyStyle)

    // 正文逐段交给 LazyColumn：上万字、上千段的文章如果一次性组合进 Column，进来时要把
    // 每个 Text 都量一遍，长文首帧会卡住一两秒（54k 字的长篇实测 p99 ≈ 2.3s）。
    // 只有可视范围附近的段落会被组合，滚动时再增量补。
    SelectionContainer {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp)
        ) {
            item(key = "meta") { DetailMeta(detail) }
            item(key = "rule") {
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f))
                Spacer(Modifier.height(18.dp))
            }

            val content = parsed
            if (content.blocks.isNotEmpty()) {
                items(content.blocks.size, key = { "block$it" }) { index ->
                    // HtmlBody 传单个块：一列一块，等于按块渲染，不用为此再拆一层
                    HtmlBody(listOf(content.blocks[index]), bodyStyle, scheme.onSurface)
                }
            } else if (content.paragraphs.isNotEmpty()) {
                items(content.paragraphs.size, key = { "para$it" }) { index ->
                    Text(
                        text = content.paragraphs[index],
                        style = bodyStyle,
                        color = scheme.onSurface,
                        modifier = Modifier.padding(bottom = gap)
                    )
                }
            } else {
                item(key = "empty") {
                    Text(
                        text = "这篇文章没有正文内容，可能还在待采集状态。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
            item(key = "footer") {
                Spacer(Modifier.height(28.dp))
                Text(
                    text = "— 全文完 —",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.outline,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
            // 给悬浮操作条留出空间，避免读完时被遮住
            item(key = "tail") { Spacer(Modifier.height(92.dp)) }
        }
    }
}

/** 详情页顶部信息条：来源 · 栏目 · 作者 · 时间 · 采集状态，外加 extra 里的键值 chips */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailMeta(detail: ArticleDetail) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = detail.displaySite,
                style = MaterialTheme.typography.labelMedium,
                color = scheme.primary
            )
            detail.categoryName?.takeIf { it.isNotBlank() }?.let {
                Text("·", style = MaterialTheme.typography.labelMedium, color = scheme.outline)
                Text(it, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            }
            detail.author?.takeIf { it.isNotBlank() }?.let {
                Text("·", style = MaterialTheme.typography.labelMedium, color = scheme.outline)
                Text(it, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            }
            Text("·", style = MaterialTheme.typography.labelMedium, color = scheme.outline)
            Text(
                text = TimeText.absolute(detail.articleTime ?: detail.createdAt),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = scheme.onSurfaceVariant
            )
            StatusLabel(detail.detailStatus)
        }

        val extra = detail.extraPairs()
        if (extra.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                extra.forEach { (key, value) ->
                    Surface(
                        color = scheme.surfaceContainer,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = "$key · $value",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailActionBar(
    favorited: Boolean,
    favoriteBusy: Boolean,
    onToggleFavorite: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit
) {
    // 系统字号放到很大时，三个按钮挤在一行放不下「复制链接」，退化成短标签
    val bigFont = LocalDensity.current.fontScale > 1.5f
    val copyLabel = if (bigFont) "复制" else "复制链接"
    val favoriteLabel = when {
        !favorited -> "收藏"
        bigFont -> "取消"
        else -> "取消收藏"
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .navigationBarsPadding()
            .shadow(14.dp, RoundedCornerShape(24.dp), clip = false),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 4.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onToggleFavorite,
                enabled = !favoriteBusy,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (favorited) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.primary,
                    contentColor = if (favorited) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(
                    imageVector = if (favorited) ShiyeIcons.BookmarkFilled else ShiyeIcons.Bookmark,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.size(5.dp))
                Text(favoriteLabel, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            Button(
                onClick = onCopy,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            ) {
                Icon(ShiyeIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(5.dp))
                Text(copyLabel, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            Button(
                onClick = onDelete,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) {
                Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(5.dp))
                Text("删除", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun DetailSkeleton() {
    val brush = com.shiye.reader.ui.common.rememberShimmerBrush()
    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        ShimmerBox(Modifier.fillMaxWidth(0.5f).height(16.dp), brush)
        Spacer(Modifier.height(20.dp))
        repeat(8) { i ->
            ShimmerBox(
                Modifier
                    .fillMaxWidth(if (i % 4 == 3) 0.62f else 1f)
                    .height(15.dp),
                brush
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}
