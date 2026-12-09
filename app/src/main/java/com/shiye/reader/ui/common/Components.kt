package com.shiye.reader.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shiye.reader.data.DetailStatus
import kotlinx.coroutines.delay

// ------------------------------------------------------------------ 高亮

fun buildHighlighted(text: String, query: String, highlightColor: Color): AnnotatedString {
    if (query.isBlank() || text.isEmpty()) return AnnotatedString(text)
    val builder = AnnotatedString.Builder(text)
    val haystack = text.lowercase()
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return AnnotatedString(text)
    var index = haystack.indexOf(needle)
    while (index >= 0) {
        builder.addStyle(
            SpanStyle(background = highlightColor, fontWeight = FontWeight.Medium),
            index,
            index + needle.length
        )
        index = haystack.indexOf(needle, index + needle.length)
    }
    return builder.toAnnotatedString()
}

@Composable
fun HighlightedText(
    text: String,
    query: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Ellipsis
) {
    val color = MaterialTheme.colorScheme.primaryContainer
    Text(
        text = buildHighlighted(text, query, color),
        style = style,
        modifier = modifier,
        maxLines = maxLines,
        overflow = overflow
    )
}

// ------------------------------------------------------------------ 状态点

/** pending 灰点、failed 红点、collected 不显示 */
@Composable
fun StatusDot(status: String?, modifier: Modifier = Modifier) {
    val color = when (status) {
        DetailStatus.FAILED -> MaterialTheme.colorScheme.error
        DetailStatus.PENDING -> MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
        else -> null
    } ?: return
    Box(
        modifier = modifier
            .size(9.dp)
            .background(color, CircleShape)
    )
}

@Composable
fun StatusLabel(status: String?, modifier: Modifier = Modifier) {
    if (status.isNullOrBlank()) return
    val scheme = MaterialTheme.colorScheme
    val container = when (status) {
        DetailStatus.FAILED -> scheme.errorContainer
        DetailStatus.PENDING -> scheme.surfaceContainerHighest
        else -> scheme.secondaryContainer
    }
    Surface(
        color = container,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier
    ) {
        Text(
            text = DetailStatus.label(status),
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

// ------------------------------------------------------------------ 列表入场动画

/**
 * 首屏错位淡入：每项延迟 30ms，最多 8 项；只用透明度+位移，避免影响 item 测量。
 * 文章列表和收藏列表共用同一份，两处的手感才不会变。
 */
@Composable
fun ListEntrance(index: Int, enabled: Boolean, content: @Composable () -> Unit) {
    var target by remember { mutableStateOf(if (enabled) 0f else 1f) }
    val alpha by animateFloatAsState(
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

// ------------------------------------------------------------------ 骨架屏

@Composable
fun rememberShimmerBrush(): Brush {
    val base = MaterialTheme.colorScheme.surfaceContainerHigh
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerProgress"
    )
    val shifted = progress * 1400f - 400f
    return Brush.linearGradient(
        colors = listOf(base, MaterialTheme.colorScheme.surfaceContainerHighest, base),
        start = Offset(shifted, 0f),
        end = Offset(shifted + 400f, 200f)
    )
}

@Composable
fun ShimmerBox(modifier: Modifier, brush: Brush = rememberShimmerBrush()) {
    Box(modifier.background(brush, RoundedCornerShape(8.dp)))
}

/** 加载态：骨架屏（不用转圈） */
@Composable
fun ArticleListSkeleton(modifier: Modifier = Modifier, rows: Int = 6) {
    val brush = rememberShimmerBrush()
    Column(modifier = modifier.padding(horizontal = 16.dp)) {
        repeat(rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    ShimmerBox(Modifier.fillMaxWidth(0.86f).height(19.dp), brush)
                    Spacer(Modifier.height(8.dp))
                    ShimmerBox(Modifier.fillMaxWidth().height(13.dp), brush)
                    Spacer(Modifier.height(6.dp))
                    ShimmerBox(Modifier.fillMaxWidth(0.72f).height(13.dp), brush)
                    Spacer(Modifier.height(10.dp))
                    ShimmerBox(Modifier.width(120.dp).height(11.dp), brush)
                }
                Spacer(Modifier.width(12.dp))
                ShimmerBox(Modifier.size(56.dp), brush)
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

// ------------------------------------------------------------------ 空态 / 错误态

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(112.dp)
                .background(
                    Brush.radialGradient(
                        listOf(scheme.primaryContainer, scheme.primaryContainer.copy(alpha = 0f))
                    ),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .background(scheme.surface, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(34.dp)
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
fun ErrorState(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyState(
            icon = Icons.Outlined.Warning,
            title = "读取失败",
            message = message,
            actionLabel = if (onRetry != null) "重试" else null,
            onAction = onRetry
        )
    }
}

/** 元信息小圆点分隔符 */
@Composable
fun MetaDivider() {
    Text(
        text = "·",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(horizontal = 5.dp)
    )
}

@Composable
fun HorizontalSpacer(width: Int = 8) {
    Spacer(Modifier.width(width.dp))
}

@Composable
fun SimpleRow(content: @Composable () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
        content = { content() }
    )
}
