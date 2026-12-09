package com.shiye.reader.ui.database

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shiye.reader.data.DbEntry
import com.shiye.reader.data.RemoteImportService
import com.shiye.reader.data.TimeText
import com.shiye.reader.ui.common.EmptyState
import java.util.Locale
import com.shiye.reader.ui.common.ShiyeIcons

private val DB_MIME_TYPES = arrayOf(
    "application/x-sqlite3",
    "application/vnd.sqlite3",
    "application/octet-stream"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatabaseScreen(
    viewModel: DatabaseViewModel,
    onScan: () -> Unit = {},
    /** 手动输入链接后的入口；由外层统一做局域网权限检查，所以不直接调 viewModel */
    onImportUrl: (String) -> Unit = { viewModel.importFromUrl(it) }
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var deleteTarget by remember { mutableStateOf<DbEntry?>(null) }
    var addSheet by remember { mutableStateOf(false) }
    var manualUrlOpen by remember { mutableStateOf(false) }
    var manualUrl by remember { mutableStateOf("") }
    var manualError by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFromUri(uri)
    }

    fun openPicker() = picker.launch(DB_MIME_TYPES)

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "数据库",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "共 ${state.entries.size} 个库",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { addSheet = true }) {
                        Icon(Icons.Outlined.Add, contentDescription = "添加数据库")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {

            state.download?.let { download ->
                DownloadCard(state = download, onCancel = viewModel::cancelDownload)
            }

            if (state.importing) {
                ImportingCard(name = state.importingName)
            }

            // registry.json 丢失/写坏时，库文件还在但没登记；这里给一条自救路径
            if (state.orphanCount > 0) {
                OrphanCard(
                    count = state.orphanCount,
                    recovering = state.recovering,
                    onRecover = viewModel::recoverOrphans
                )
            }

            // 内容区占满剩余高度：上面的「未登记库」卡片出现时，空态不会被挤到截断
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    !state.initialized -> DbListSkeleton()

                    state.entries.isEmpty() && !state.importing && state.download == null -> EmptyState(
                        icon = ShiyeIcons.Storage,
                        title = "还没有导入数据库",
                        message = "从文件管理器选一个 .db，或者扫电脑上生成的二维码直接下载。也可以直接在文件管理器里用「拾页」打开。",
                        actionLabel = "添加数据库",
                        onAction = { addSheet = true },
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    )

                    else -> LazyColumn(
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(state.entries, key = { it.id }) { entry ->
                            DbCard(
                                entry = entry,
                                current = viewModel.isCurrent(entry),
                                switching = state.switching,
                                onSwitch = { viewModel.switchTo(entry.id) },
                                onDelete = { deleteTarget = entry }
                            )
                        }
                        item {
                            Column(modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp)) {
                                Text(
                                    text = "提示：在系统文件管理器中点开 .db 文件并选择「拾页」，也能直接导入。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 同名库冲突：导入时发现同名但大小不同，问一句覆盖还是并存
    state.conflict?.let { conflict ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissConflict() },
            title = { Text("已有同名数据库") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "「${conflict.old.displayName}」已经在库里（" +
                            "${formatSize(conflict.old.sizeBytes)} · ${conflict.old.articleCount} 篇），" +
                            "这次的文件同名但内容不同（${formatSize(conflict.newSize)} · ${conflict.newArticleCount} 篇）。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "替换会用新文件覆盖旧库，旧库里的收藏和撤销记录会一起消失；" +
                            "保留两个则新增一个「${conflict.displayName}（新）」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.replaceConflict() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text("替换旧库") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.keepBothConflict() }) { Text("保留两个") }
            }
        )
    }

    deleteTarget?.let { entry ->
        val isCurrent = viewModel.isCurrent(entry)

        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(if (isCurrent) "无法删除当前数据库" else "删除这个数据库？") },
            text = {
                Text(
                    if (isCurrent) {
                        "「${entry.displayName}」正在使用中，请先切换到其他数据库再删除。"
                    } else {
                        "「${entry.displayName}」的文件会从设备上删除，里面的 ${entry.articleCount} 篇文章将一并丢失，且无法撤销。"
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                if (isCurrent) {
                    TextButton(onClick = { deleteTarget = null }) { Text("知道了") }
                } else {
                    TextButton(
                        onClick = {
                            viewModel.delete(entry)
                            deleteTarget = null
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text("删除") }
                }
            },
            dismissButton = if (isCurrent) {
                null
            } else {
                { TextButton(onClick = { deleteTarget = null }) { Text("取消") } }
            }
        )
    }

    if (addSheet) {
        ModalBottomSheet(onDismissRequest = { addSheet = false }) {
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "添加数据库",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
                AddOption(
                    icon = ShiyeIcons.UploadFile,
                    title = "从文件选择",
                    desc = "系统文件管理器里的 .db 文件",
                    onClick = {
                        addSheet = false
                        openPicker()
                    }
                )
                AddOption(
                    icon = ShiyeIcons.QrCodeScanner,
                    title = "扫码导入",
                    desc = "扫电脑上生成的二维码，下载并导入",
                    onClick = {
                        addSheet = false
                        onScan()
                    }
                )
                AddOption(
                    icon = ShiyeIcons.Link,
                    title = "输入下载链接",
                    desc = "手动粘贴 http(s) 地址",
                    onClick = {
                        addSheet = false
                        manualUrl = ""
                        manualError = null
                        manualUrlOpen = true
                    }
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (manualUrlOpen) {
        AlertDialog(
            onDismissRequest = { manualUrlOpen = false },
            title = { Text("输入下载链接") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "支持 http / https，也可以只填局域网地址。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = manualUrl,
                        onValueChange = { manualUrl = RemoteImportService.foldFullWidth(it); manualError = null },
                        singleLine = true,
                        isError = manualError != null,
                        placeholder = { Text("192.168.1.5:8000/shiye.db") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    manualError?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val normalized = runCatching {
                        RemoteImportService.normalize(manualUrl)
                    }.getOrElse { e ->
                        manualError = e.message ?: "链接格式不对"
                        return@TextButton
                    }
                    manualUrlOpen = false
                    onImportUrl(normalized)
                }) { Text("下载并导入") }
            },
            dismissButton = {
                TextButton(onClick = { manualUrlOpen = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun AddOption(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    desc: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = desc,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DownloadCard(state: DatabaseViewModel.DownloadState, onCancel: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        color = scheme.primaryContainer
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    ShiyeIcons.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = scheme.onPrimaryContainer
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = state.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onCancel) {
                    Text("取消", color = scheme.onPrimaryContainer)
                }
            }
            Spacer(Modifier.height(4.dp))
            val progress = state.progress
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = buildString {
                    append(formatSize(state.bytes))
                    state.total?.let { append(" / ").append(formatSize(it)) }
                    append(" · 下载完成后会自动校验")
                },
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = scheme.onPrimaryContainer.copy(alpha = 0.8f)
            )
        }
    }
}

@Composable
private fun DbListSkeleton() {
    val brush = com.shiye.reader.ui.common.rememberShimmerBrush()
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat(3) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.shiye.reader.ui.common.ShimmerBox(Modifier.size(40.dp), brush)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            com.shiye.reader.ui.common.ShimmerBox(Modifier.width(150.dp).height(16.dp), brush)
                            Spacer(Modifier.height(6.dp))
                            com.shiye.reader.ui.common.ShimmerBox(Modifier.width(96.dp).height(12.dp), brush)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    com.shiye.reader.ui.common.ShimmerBox(Modifier.width(180.dp).height(12.dp), brush)
                }
            }
        }
    }
}

/** 未登记的库文件：多半是 registry 写入被中断留下的，恢复即可继续用 */
@Composable
private fun OrphanCard(count: Int, recovering: Boolean, onRecover: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        color = scheme.secondaryContainer
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    ShiyeIcons.Storage,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = scheme.onSecondaryContainer
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "发现 $count 个未登记的库文件",
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSecondaryContainer
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "文件还在设备上，只是没记到数据库列表里（可能是上次写入被打断）。恢复后可以照常切换阅读。",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSecondaryContainer.copy(alpha = 0.8f)
            )
            Spacer(Modifier.height(10.dp))
            TextButton(onClick = onRecover, enabled = !recovering) {
                Text(if (recovering) "正在恢复…" else "恢复", color = scheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun ImportingCard(name: String?) {    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    ShiyeIcons.UploadFile,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = name ?: "正在导入…",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text(
                text = "正在校验文件（大库的完整性检查需要 1–2 秒）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
            )
        }
    }
}

@Composable
private fun DbCard(
    entry: DbEntry,
    current: Boolean,
    switching: Boolean,
    onSwitch: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = if (current) scheme.primaryContainer.copy(alpha = 0.55f) else scheme.surfaceContainer,
        border = if (current) BorderStroke(1.5.dp, scheme.primary) else null
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(
                            if (current) scheme.primary else scheme.surfaceContainerHighest,
                            RoundedCornerShape(14.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        ShiyeIcons.Storage,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (current) scheme.onPrimary else scheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${formatSize(entry.sizeBytes)} · ${entry.articleCount} 篇",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = scheme.onSurfaceVariant
                    )
                }
                if (current) {
                    Surface(
                        color = scheme.primary,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = scheme.onPrimary
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "使用中",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onPrimary
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "导入于 ${TimeText.absolute(entry.importedAt)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = scheme.outline
            )

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!current) {
                    FilledTonalButton(
                        onClick = onSwitch,
                        enabled = !switching,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("切换到该库", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Text(
                        text = "当前正在阅读这个库",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.primary
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = "删除数据库",
                        tint = if (current) scheme.outline else scheme.error
                    )
                }
            }
        }
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 0.1) String.format(Locale.CHINA, "%.1f MB", mb)
    else String.format(Locale.CHINA, "%d KB", (bytes / 1024).coerceAtLeast(1))
}
