package com.shiye.reader.ui.scan

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shiye.reader.data.RemoteImportService
import com.shiye.reader.ui.common.ShiyeIcons
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * 扫码导入：CameraX 出帧，ZXing 解 QR，识别到下载地址后弹确认，再交给上层下载导入。
 * 相机不可用（无权限/无摄像头）时仍可用「输入链接」完成同样的流程。
 */
@Composable
fun ScanScreen(
    onBack: () -> Unit,
    onImportUrl: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var askedOnce by remember { mutableStateOf(false) }
    var pendingUrl by remember { mutableStateOf<String?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }
    var manualOpen by remember { mutableStateOf(false) }
    var manualText by remember { mutableStateOf("") }
    var manualError by remember { mutableStateOf<String?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok ->
        granted = ok
        askedOnce = true
    }

    LaunchedEffect(Unit) {
        if (!granted) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    // 提示文字 2.5 秒后自动消失，避免一直挂在屏幕上
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(2500)
            hint = null
        }
    }

    // 扫码页是黑底，状态栏图标要切成浅色，退出时还原
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
        if (window == null) return@DisposableEffect onDispose { }
        val insets = WindowCompat.getInsetsController(window, view)
        val previous = insets.isAppearanceLightStatusBars
        insets.isAppearanceLightStatusBars = false
        onDispose { insets.isAppearanceLightStatusBars = previous }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            CameraPreview(
                pending = pendingUrl != null,
                torchOn = torchOn,
                onFlashAvailable = { hasFlash = it },
                onScanned = { text ->
                    if (isDownloadUrl(text)) {
                        pendingUrl = text.trim()
                    } else {
                        hint = "二维码里不是下载链接"
                    }
                }
            )
            ScannerMask()
        } else {
            PermissionPanel(
                askedOnce = askedOnce,
                onRequest = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                onOpenSettings = { openAppSettings(context) },
                onManual = { manualOpen = true }
            )
        }

        TopBar(
            showTorch = hasFlash && granted,
            torchOn = torchOn,
            onToggleTorch = { torchOn = !torchOn },
            onBack = onBack,
            onManual = { manualOpen = true }
        )

        if (granted) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 44.dp, start = 32.dp, end = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = hint ?: "把二维码放进框内",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (hint != null) MaterialTheme.colorScheme.primary else Color.White,
                    fontWeight = if (hint != null) FontWeight.Medium else FontWeight.Normal,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "识别后会下载并校验数据库，校验不通过不会入库",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.6f),
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    pendingUrl?.let { url ->
        AlertDialog(
            onDismissRequest = { pendingUrl = null },
            title = { Text("导入这个数据库？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = RemoteImportService.fileNameFor(url),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "下载完成后会做完整性校验，再决定是否导入。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = url
                    pendingUrl = null
                    onImportUrl(target)
                }) { Text("下载并导入") }
            },
            dismissButton = {
                TextButton(onClick = { pendingUrl = null }) { Text("重新扫描") }
            }
        )
    }

    if (manualOpen) {
        AlertDialog(
            onDismissRequest = { manualOpen = false; manualError = null },
            title = { Text("输入下载链接") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "支持 http / https，也可以只填局域网地址。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = manualText,
                        onValueChange = {
                            manualText = RemoteImportService.foldFullWidth(it)
                            manualError = null
                        },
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
                        RemoteImportService.normalize(manualText)
                    }.getOrElse { e ->
                        manualError = e.message ?: "链接格式不对"
                        return@TextButton
                    }
                    manualOpen = false
                    manualText = ""
                    onImportUrl(normalized)
                }) { Text("下载并导入") }
            },
            dismissButton = {
                TextButton(onClick = { manualOpen = false; manualError = null }) { Text("取消") }
            }
        )
    }
}

/**
 * 相机预览 + 识别：权限就绪后把分析器挂到 CameraX 上，识别到结果就解绑（暂停出帧）。
 * 预览和分析共用同一个 controller，避免两个实例抢摄像头。
 */
@Composable
private fun CameraPreview(
    pending: Boolean,
    torchOn: Boolean,
    onFlashAvailable: (Boolean) -> Unit,
    onScanned: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraController = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            setImageAnalysisBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        }
    }
    val executor = remember { Executors.newSingleThreadExecutor() }
    // pending 变化时重建分析器，等于把上一帧的「已识别」标记重置掉
    val analyzer = remember(pending) { QrAnalyzer(onScanned) }

    LaunchedEffect(cameraController) {
        cameraController.bindToLifecycle(lifecycleOwner)
        onFlashAvailable(cameraController.cameraInfo?.hasFlashUnit() == true)
    }

    LaunchedEffect(pending, analyzer) {
        if (pending) {
            cameraController.clearImageAnalysisAnalyzer()
        } else {
            cameraController.setImageAnalysisAnalyzer(executor, analyzer)
        }
    }

    LaunchedEffect(torchOn) {
        runCatching { cameraController.enableTorch(torchOn) }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraController.clearImageAnalysisAnalyzer() }
            runCatching { cameraController.unbind() }
            executor.shutdown()
        }
    }

    AndroidView(
        factory = { ctx ->
            PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                this.controller = cameraController
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun PermissionPanel(
    askedOnce: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    onManual: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 36.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            ShiyeIcons.QrCodeScanner,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = Color.White.copy(alpha = 0.85f)
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = "需要相机权限才能扫码",
            style = MaterialTheme.typography.titleMedium,
            color = Color.White
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "扫码只是读取二维码里的下载地址，不会保存或上传相机画面。",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.65f),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequest, shape = RoundedCornerShape(18.dp)) {
            Text("授予权限")
        }
        if (askedOnce) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onOpenSettings) {
                Text("去系统设置里打开", color = Color.White.copy(alpha = 0.85f))
            }
        }
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onManual) {
            Text("手动输入下载链接", color = Color.White.copy(alpha = 0.85f))
        }
    }
}

@Composable
private fun TopBar(
    showTorch: Boolean,
    torchOn: Boolean,
    onToggleTorch: () -> Unit,
    onBack: () -> Unit,
    onManual: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", tint = Color.White)
        }
        Text(
            text = "扫码导入",
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            modifier = Modifier.weight(1f)
        )
        if (showTorch) {
            IconButton(onClick = onToggleTorch) {
                Icon(
                    ShiyeIcons.Flashlight,
                    contentDescription = if (torchOn) "关闭手电筒" else "打开手电筒",
                    tint = if (torchOn) MaterialTheme.colorScheme.primary else Color.White
                )
            }
        }
        IconButton(onClick = onManual) {
            Icon(ShiyeIcons.Link, contentDescription = "手动输入链接", tint = Color.White)
        }
    }
}

/** 半透明遮罩 + 四角取景框 */
@Composable
private fun ScannerMask() {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(modifier = Modifier.fillMaxSize()) {
        val side = min(size.width * 0.72f, size.height * 0.46f)
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        val mask = Color.Black.copy(alpha = 0.55f)

        drawRect(mask, topLeft = Offset(0f, 0f), size = Size(size.width, top))
        drawRect(mask, topLeft = Offset(0f, top + side), size = Size(size.width, size.height - top - side))
        drawRect(mask, topLeft = Offset(0f, top), size = Size(left, side))
        drawRect(mask, topLeft = Offset(left + side, top), size = Size(size.width - left - side, side))

        val corner = side * 0.13f
        val stroke = 3.dp.toPx()
        listOf(
            Pair(Offset(left, top + corner), Offset(left, top)),
            Pair(Offset(left, top), Offset(left + corner, top)),
            Pair(Offset(left + side - corner, top), Offset(left + side, top)),
            Pair(Offset(left + side, top), Offset(left + side, top + corner)),
            Pair(Offset(left, top + side - corner), Offset(left, top + side)),
            Pair(Offset(left, top + side), Offset(left + corner, top + side)),
            Pair(Offset(left + side - corner, top + side), Offset(left + side, top + side)),
            Pair(Offset(left + side, top + side - corner), Offset(left + side, top + side))
        ).forEach { (start, end) ->
            drawLine(accent, start, end, strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

/** ZXing 解码：YUV 的 Y 平面直接转灰度，跳过色彩转换 */
private class QrAnalyzer(
    private val onResult: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val main = Handler(Looper.getMainLooper())
    @Volatile
    private var finished = false

    override fun analyze(image: ImageProxy) {
        if (finished) {
            image.close()
            return
        }
        try {
            val text = decode(image)
            if (text != null) {
                finished = true
                main.post { onResult(text) }
            }
        } catch (_: Throwable) {
            // 单帧异常不影响后续帧
        } finally {
            image.close()
        }
    }

    private fun decode(image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null

        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val data = ByteArray(width * height)

        if (pixelStride == 1 && rowStride == width) {
            buffer.get(data, 0, min(buffer.remaining(), data.size))
        } else {
            val row = ByteArray(rowStride)
            var out = 0
            for (y in 0 until height) {
                val start = y * rowStride
                if (start >= buffer.limit()) break
                buffer.position(start)
                val len = min(rowStride, buffer.remaining())
                buffer.get(row, 0, len)
                System.arraycopy(row, 0, data, out, width)
                out += width
            }
        }

        return QrDecoder.decodeYuv(data, width, height)
    }
}

private fun isDownloadUrl(raw: String): Boolean {
    val text = raw.trim()
    if (text.isEmpty() || text.any { it.isWhitespace() }) return false
    if (text.startsWith("http://", true) || text.startsWith("https://", true)) return true
    // 省略 scheme 的局域网地址：192.168.1.5:8000/shiye.db
    return Regex("^[A-Za-z0-9.-]+(:\\d{1,5})?/\\S+$").matches(text)
}

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null)
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
