package com.shiye.reader.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * 一条只在滑动时露面的细滚动条（Compose 没有内置滚动条，见 README 里的说明）。
 *
 * 为什么自己做：`LazyColumn` 没有 View 那层滚动容器，框架不会帮我们画滑块；
 * 常驻滑块又会一直占着正文右边那几像素，所以做成「滑动淡入、停手 0.8 秒淡出」。
 *
 * 计算方式：用可见项的下标范围估出「内容有多长、当前在哪」——
 * 首项用 `offset / size` 把「停在两项之间」也算进去，滑块移动才是连续的，不会一格一跳。
 * 一屏能装下的列表不显示（没有可滚的，画出来只会误导）。
 *
 * 只做指示器，不接拖动：正文页的长文滑块真要能拖，还得处理快速甩动、落点回调，
 * 现阶段先保证「读到文档的哪个位置」一眼可见。
 */
@Composable
fun FadingScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier,
    thumbWidth: Dp = 3.dp,
    minThumbHeight: Dp = 40.dp
) {
    val scheme = MaterialTheme.colorScheme

    var active by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state) {
        // collectLatest + delay：手指再次按下时，上一轮「等 0.8 秒再隐藏」会被取消
        snapshotFlow { state.isScrollInProgress }.collectLatest { scrolling ->
            if (scrolling) {
                active = true
            } else {
                delay(800)
                active = false
            }
        }
    }

    val metrics by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val total = info.totalItemsCount
            val visible = info.visibleItemsInfo
            if (total <= 0 || visible.isEmpty()) {
                null
            } else {
                val first = visible.first()
                val firstFraction = if (first.size > 0) {
                    (first.offset.toFloat() / first.size).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val start = (first.index + firstFraction).coerceIn(0f, total.toFloat())
                val end = (visible.last().index + 1).toFloat().coerceIn(start, total.toFloat())
                if (end - start >= total) {
                    null // 全部内容都在可视范围里，没什么可滚的
                } else {
                    start / total to (end - start) / total
                }
            }
        }
    }

    val target = if (active && metrics != null) 1f else 0f
    val alpha by animateFloatAsState(target, tween(durationMillis = 180), label = "scrollbar-alpha")
    val m = metrics
    if (alpha <= 0.01f || m == null) return

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(thumbWidth)
            .graphicsLayer { this.alpha = alpha }
    ) {
        val (progress, visibleFraction) = m
        val track = maxHeight
        val thumb = (track * visibleFraction).coerceAtLeast(minThumbHeight).coerceAtMost(track)
        Box(
            modifier = Modifier
                .offset(y = (track - thumb) * progress.coerceIn(0f, 1f))
                .width(thumbWidth)
                .height(thumb)
                .clip(RoundedCornerShape(thumbWidth))
                .background(scheme.primary.copy(alpha = 0.45f))
        )
    }
}
