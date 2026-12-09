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
import com.shiye.reader.data.FontScale
import com.shiye.reader.data.ParseMode
import com.shiye.reader.data.Prefs
import com.shiye.reader.data.TimeText
import com.shiye.reader.data.splitSentenceParagraphs
import com.shiye.reader.ui.common.ErrorState
import com.shiye.reader.ui.common.ShimmerBox
import com.shiye.reader.ui.common.StatusLabel
import com.shiye.reader.ui.theme.readingGap
import com.shiye.reader.ui.theme.readingStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val listState = rememberLazyListState()

    // 悬浮操作条：向下阅读时收起，明确往回滑才浮现。
    // 这里是按 dp 累计而不是按单帧像素判断 —— 原先阈值只有 4px（约 1.3dp），
    // 手指在屏幕上轻微一抖、或者惯性滚动末尾被点停产生的回弹，都会把条子弹出来；
    // 长文里滚动距离长、这类小位移更多，误触因此更明显。
    //
    // 正文换成 LazyColumn 后没有 ScrollState 的 value/maxValue 了，这里用
    // 「首条可见项下标 × 近似项高 + 项内偏移」拼一个单调递增的虚拟位置来算位移：
    // 跨项跳变的步子（ITEM_STEP）远大于触发阈值，方向不会判错。
    var actionsVisible by remember { mutableStateOf(true) }
    val density = LocalDensity.current
    val revealAt = with(density) { 40.dp.toPx() }
    val hideAt = with(density) { 28.dp.toPx() }
    LaunchedEffect(listState, revealAt, hideAt) {
        var last = listState.firstVisibleItemIndex * ITEM_STEP +
            listState.firstVisibleItemScrollOffset
        var backward = 0f
        var forward = 0f
        snapshotFlow {
            listState.firstVisibleItemIndex * ITEM_STEP + listState.firstVisibleItemScrollOffset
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
            when {
                state.loading -> DetailSkeleton()
                state.detail == null -> ErrorState(
                    message = state.error ?: "文章不存在",
                    onRetry = viewModel::load
                )
                else -> CompositionLocalProvider(LocalUriHandler provides linkHandler) {
                    DetailContent(
                        detail = state.detail!!,
                        fontScale = settings.fontScale,
                        parseMode = settings.parseMode,
                        listState = listState
                    )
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
                        viewModel.delete(onRemoved)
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
private data class BodyContent(val blocks: List<HtmlBlock>, val paragraphs: List<String>)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailContent(
    detail: ArticleDetail,
    fontScale: FontScale,
    parseMode: ParseMode,
    listState: LazyListState
) {
    val scheme = MaterialTheme.colorScheme
    // 正文：优先渲染 HTML。content 是采集器整理过的正文，若它本身是 HTML 就用它；
    // 只有 content 是纯文本时才退回 rawHtml（rawHtml 抓的可能是整页，噪声更多）。
    val htmlSource = remember(detail.id, detail.rawHtml, detail.content) {
        detail.content?.takeIf { Html.looksLikeHtml(it) }
            ?: detail.rawHtml?.takeIf { Html.looksLikeHtml(it) }
    }
    // 解析放后台：rawHtml 可能是整页 HTML（几百 KB），写在 remember 里等于在组合期
    // 同步跑，长页面首帧必然掉帧。解析中为 null，先留白，避免闪一下纯文本兜底。
    val body by produceState<BodyContent?>(
        initialValue = null,
        htmlSource,
        detail.title,
        detail.url,
        scheme.primary,
        parseMode
    ) {
        value = withContext(Dispatchers.Default) {
            val source = htmlSource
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
                BodyContent(emptyList(), trimmed)
            } else if (source == null) {
                BodyContent(emptyList(), detail.paragraphs)
            } else {
                val blocks = Html.parse(Html.bodyOf(source), scheme.primary, detail.url)
                // rawHtml 里的一级标题和顶部 AppBar 标题重复，去掉
                val first = blocks.firstOrNull()
                val trimmed = if (first is HtmlBlock.Heading && first.text.text.trim() == detail.title.trim()) {
                    blocks.drop(1)
                } else {
                    blocks
                }
                BodyContent(trimmed, detail.paragraphs)
            }
        }
    }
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

            val parsed = body
            if (parsed != null) {
                if (parsed.blocks.isNotEmpty()) {
                    items(parsed.blocks.size, key = { "block$it" }) { index ->
                        // HtmlBody 传单个块：一列一块，等于按块渲染，不用为此再拆一层
                        HtmlBody(listOf(parsed.blocks[index]), bodyStyle, scheme.onSurface)
                    }
                } else if (parsed.paragraphs.isNotEmpty()) {
                    items(parsed.paragraphs.size, key = { "para$it" }) { index ->
                        Text(
                            text = parsed.paragraphs[index],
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
                // 正文还没解析完（body == null）时不显示页脚，免得「全文完」先闪一下再被顶开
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
