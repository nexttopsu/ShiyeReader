package com.shiye.reader.ui.articles

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.shiye.reader.data.ArticleListItem
import com.shiye.reader.data.TimeText
import com.shiye.reader.ui.common.HighlightedText
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArticleCard(
    item: ArticleListItem,
    query: String,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** 已读比例 0~1，只有「最近阅读」会传；null 时卡片下方不占任何高度 */
    readProgress: Float? = null
) {
    val scheme = MaterialTheme.colorScheme
    val container = when {
        selected -> scheme.primaryContainer
        else -> Color.Transparent
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(container)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                    modifier = Modifier.padding(end = 6.dp, top = 2.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                HighlightedText(
                    text = item.title,
                    query = query,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.snippet.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    HighlightedText(
                        text = item.snippet,
                        query = query,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = scheme.onSurfaceVariant,
                            lineHeight = MaterialTheme.typography.bodySmall.fontSize * 1.45f
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(10.dp))
                // 用 FlowRow 而不是 Row：字号 200% 时「站点 · 栏目 · 时间 · 状态」
                // 一行放不下，Row 会把日期从中间掰成 "2026-09-" / "07" 两行，
                // FlowRow 则以整个信息为单位换行。
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MetaText(item.displaySite, scheme.primary)
                    if (item.displayCategory.isNotBlank()) {
                        MetaDot(scheme.outline)
                        MetaText(item.displayCategory, scheme.onSurfaceVariant)
                    }
                    MetaDot(scheme.outline)
                    MetaText(TimeText.relative(item.timeForDisplay), scheme.onSurfaceVariant)
                    // 采集状态不在列表里显示：一屏十几条，状态点/状态词只会占地方；
                    // 文章能不能看，点进去详情页顶部那枚 chip 会说清楚。
                    // 已读进度：并进这行元信息，不额外占一行高度（只有最近阅读会传）
                    if (readProgress != null) {
                        val percent = (readProgress.coerceIn(0f, 1f) * 100).roundToInt()
                            .coerceIn(1, 100)
                        MetaDot(scheme.outline)
                        MetaText("读到 $percent%", scheme.primary)
                    }
                }
            }
            if (!item.coverUrl.isNullOrBlank()) {
                Spacer(Modifier.width(12.dp))
                CoverThumb(url = item.coverUrl!!, title = item.title)
            }
        }
    }
}

@Composable
private fun CoverThumb(url: String, title: String) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        // 首字色块常驻底层，图片解码成功后自然覆盖上去。
        // 这里刻意不用 SubcomposeAsyncImage：subcomposition 会绕开 LazyColumn 的
        // 常规测量路径，首屏 30 张封面叠加时足以让首帧掉到几百毫秒以上。
        LetterBlock(title)
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(url)
                .crossfade(true)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/** 卡片底部元信息的一段文字；等宽数字让时间列不跳动 */
@Composable
private fun MetaText(text: String, color: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

/** 元信息之间的间隔点 */
@Composable
private fun MetaDot(color: Color) {
    Text(text = "·", style = MaterialTheme.typography.labelSmall, color = color)
}

/** 图片加载失败/加载中的静默降级：首字色块 */
@Composable
private fun LetterBlock(title: String) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title.trim().take(1).ifBlank { "拾" },
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onPrimaryContainer
        )
    }
}
