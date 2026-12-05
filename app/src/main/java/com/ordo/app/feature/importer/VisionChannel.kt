package com.ordo.app.feature.importer

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.network.VisionRepository
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun VisionChannel(
    palette: AtmosphericPalette,
    vision: VisionRepository,
    mock: Boolean,
    onMockChange: (Boolean) -> Unit,
    scanning: Boolean,
    startImport: StartImport,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var cameraOpen by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<VisionMedia?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var progress by remember { mutableStateOf(emptyList<String>()) }

    fun load(block: suspend () -> VisionMedia) {
        if (loading) return
        loading = true
        error = null
        scope.launch {
            try {
                selected = block()
                page = 0
                progress = emptyList()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: ImportInputException) {
                error = invalid.message
            } catch (_: Exception) {
                error = "无法预览所选内容，请尝试另一份图片或 PDF"
            } finally {
                loading = false
            }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) load { loadVisionMedia(context, uri, pdf = false) }
    }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load { loadVisionMedia(context, uri, pdf = true) }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) cameraOpen = true else error = "需要相机权限才能拍照，可从相册或本地文件选择"
    }
    val demoMedia = if (mock) remember { demoVisionMedia() } else null
    val media = demoMedia ?: selected
    val host = vision.recognitionHost

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ImportSectionTitle("从图片读取课表")
            ImportMessage(if (mock) "使用内置课表样例，识别在本地运行" else "选择截图、拍照或导入 1–6 页的 PDF")
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Switch(
                checked = mock, onCheckedChange = { checked ->
                    page = 0
                    error = null
                    progress = emptyList()
                    onMockChange(checked)
                }, enabled = !scanning && !loading,
                modifier = Modifier.semantics { contentDescription = "离线样例" },
            )
            Text("离线样例", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
    }

    ScanPreview(palette, media, page, scanning)

    if (media != null && media.pages.size > 1) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = page > 0, onClick = { page-- }) { Text("上一页") }
            ImportMessage("${page + 1} / ${media.pages.size}")
            TextButton(enabled = page < media.pages.lastIndex, onClick = { page++ }) { Text("下一页") }
        }
    }

    if (!mock) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        cameraOpen = true
                    } else cameraPermission.launch(Manifest.permission.CAMERA)
                }, enabled = !scanning && !loading, modifier = Modifier.weight(1f),
            ) { Text("拍照") }
            OutlinedButton(onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                enabled = !scanning && !loading, modifier = Modifier.weight(1f)) { Text("相册") }
            OutlinedButton(onClick = { pdfPicker.launch(arrayOf("application/pdf")) },
                enabled = !scanning && !loading, modifier = Modifier.weight(1f)) { Text("PDF") }
        }
        if (host != null) ImportMessage("点击识别后，所选图片或 PDF 页面将发送至 $host。")
        else ImportMessage("当前安装未配置识图服务。打开离线样例即可体验识图。")
    }
    if (loading) ImportMessage("正在生成本地预览")
    error?.let { ImportMessage(it, MaterialTheme.colorScheme.error) }

    Button(
        onClick = {
            val source = media ?: return@Button
            progress = emptyList()
            error = null
            startImport(if (mock) "正在扫描样例" else "正在识别所选页面") { onProgress ->
                vision.extract(source, mock) { stage ->
                    progress = (progress + stage).takeLast(4)
                    onProgress(stage)
                }
            }
        },
        enabled = !scanning && !loading && media != null && (mock || host != null),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (mock) "扫描内置样例" else "识别所选内容") }

    if (progress.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 3.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            progress.forEach { ImportMessage(it) }
        }
    }
    if (cameraOpen) CameraCapture(
        onClose = { cameraOpen = false },
        onCapture = { bitmapMedia ->
            cameraOpen = false
            selected = bitmapMedia
            page = 0
            error = null
            progress = emptyList()
        },
    )
}

@Composable
private fun ScanPreview(palette: AtmosphericPalette, media: VisionMedia?, page: Int, scanning: Boolean) {
    val image = media?.pages?.getOrNull(page)
    val bitmap = remember(image) { image?.asImageBitmap() }
    val from = palette.stops[0]
    val to = palette.stops[1]
    val line = palette.stops[3]
    val ink = MaterialTheme.colorScheme.onSurface
    val beam = if (scanning) {
        val transition = rememberInfiniteTransition(label = "课表扫描")
        transition.animateFloat(-0.16f, 1.16f, infiniteRepeatable(tween(2300, easing = LinearEasing), RepeatMode.Restart),
            label = "扫描位置")
    } else null
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER } }
    Box(
        Modifier.fillMaxWidth().height(224.dp).clip(importCardShape)
            .background(Brush.verticalGradient(listOf(from, to))).border(1.dp, MaterialTheme.colorScheme.outlineVariant, importCardShape),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = "${media?.name.orEmpty()}，第 ${page + 1} 页预览",
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Text("待选择课表图片", color = ink, style = MaterialTheme.typography.bodyMedium)
        }
        Canvas(Modifier.fillMaxSize()) {
            val inset = 13.dp.toPx()
            val corner = 15.dp.toPx()
            val width = size.width
            val height = size.height
            val frame = line.copy(alpha = if (scanning) 0.95f else 0.62f)
            for (left in listOf(true, false)) for (top in listOf(true, false)) {
                val x = if (left) inset else width - inset
                val y = if (top) inset else height - inset
                drawLine(frame, Offset(x, y), Offset(x + if (left) corner else -corner, y), 1.4.dp.toPx())
                drawLine(frame, Offset(x, y), Offset(x, y + if (top) corner else -corner), 1.4.dp.toPx())
            }
            val fraction = beam?.value ?: return@Canvas
            val y = fraction * height
            val thickness = 16.dp.toPx()
            drawRect(Color(0x41101319))
            if (y < -thickness * 3 || y > height + thickness * 3) return@Canvas
            val bandStart = (y - thickness * 2.3f).coerceAtLeast(0f)
            val bandEnd = (y + thickness * 2.3f).coerceAtMost(height)
            if (bandEnd > bandStart) drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, line.copy(alpha = 0.48f), Color.Transparent),
                    startY = y - thickness * 2.3f, endY = y + thickness * 2.3f),
                topLeft = Offset(0f, bandStart), size = Size(width, bandEnd - bandStart),
            )
            paint.textSize = thickness * 0.76f
            val columns = (width / thickness).toInt()
            val rowStart = ((y - thickness * 2f) / thickness).toInt().coerceAtLeast(0)
            val rowEnd = ((y + thickness * 2f) / thickness).toInt().coerceAtMost((height / thickness).toInt())
            drawIntoCanvas { canvas ->
                for (row in rowStart..rowEnd) {
                    val baseline = (row + 0.76f) * thickness
                    val opacity = (1f - abs(baseline - y) / (2.3f * thickness)).coerceIn(0f, 1f)
                    paint.color = line.copy(alpha = opacity).toArgb()
                    paint.setShadowLayer(4.dp.toPx(), 0f, 0f, line.copy(alpha = opacity).toArgb())
                    for (col in 0..columns) {
                        val digit = (row * 7 + col * 3 + (fraction * 90).toInt()).mod(10)
                        canvas.nativeCanvas.drawText(digit.toString(), (col + 0.5f) * thickness, baseline, paint)
                    }
                }
                paint.clearShadowLayer()
            }
            drawLine(line.copy(alpha = 0.94f), Offset(0f, y), Offset(width, y), 1.5.dp.toPx())
        }
        if (media != null) {
            Box(Modifier.align(Alignment.BottomStart).padding(10.dp)
                .background(Color(0xD2111925), RoundedCornerShape(7.dp)).padding(horizontal = 8.dp, vertical = 5.dp)) {
                Text(media.name, color = Color(0xFFF4F6F8), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun CameraCapture(onClose: () -> Unit, onCapture: (VisionMedia) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val executor = remember(context) { ContextCompat.getMainExecutor(context) }
    val scope = rememberCoroutineScope()
    val send by rememberUpdatedState(onCapture)
    val previewView = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    var activeCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var snapping by remember { mutableStateOf(false) }

    DisposableEffect(context, lifecycle, previewView) {
        val future = ProcessCameraProvider.getInstance(context)
        var alive = true
        var provider: ProcessCameraProvider? = null
        var preview: Preview? = null
        var capture: ImageCapture? = null
        future.addListener({
            if (alive) {
                try {
                    val cameraProvider = future.get()
                    val previewUse = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                    val captureUse = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .setTargetRotation(previewView.display?.rotation ?: Surface.ROTATION_0).build()
                    val camera = if (cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    } else CameraSelector.DEFAULT_FRONT_CAMERA
                    cameraProvider.bindToLifecycle(lifecycle, camera, previewUse, captureUse)
                    provider = cameraProvider
                    preview = previewUse
                    capture = captureUse
                    activeCapture = captureUse
                } catch (_: Exception) {
                    error = "无法打开本机相机，可使用相册导入"
                }
            }
        }, executor)
        onDispose {
            alive = false
            val previewUse = preview
            val captureUse = capture
            if (previewUse != null && captureUse != null) provider?.unbind(previewUse, captureUse)
        }
    }

    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(24.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("拍摄课表", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onClose) { Text("关闭") }
            }
            Box(Modifier.fillMaxWidth().aspectRatio(0.90f).clip(importCardShape).background(Color(0xFF101722))) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                if (activeCapture == null && error == null) {
                    Text("正在打开相机", Modifier.align(Alignment.Center), style = MaterialTheme.typography.labelMedium)
                }
            }
            error?.let { ImportMessage(it, MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    val capture = activeCapture ?: return@Button
                    error = null
                    snapping = true
                    capture.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                    capture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val frame = try {
                                image.use { frame ->
                                    val buffer = frame.planes.first().buffer
                                    ByteArray(buffer.remaining()).also { buffer.get(it) } to frame.imageInfo.rotationDegrees
                                }
                            } catch (_: Exception) {
                                snapping = false
                                error = "无法读取相机图像，请重试"
                                return
                            }
                            scope.launch {
                                try {
                                    val image = withContext(Dispatchers.Default) { decodeJpeg(frame.first, frame.second) }
                                    send(VisionMedia("相机照片", listOf(image)))
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    error = "无法预览这张照片，请重新拍摄"
                                } finally {
                                    snapping = false
                                }
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            snapping = false
                            error = "拍摄失败，请重试"
                        }
                    })
                },
                enabled = activeCapture != null && !snapping,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (snapping) "正在保存照片" else "拍摄") }
        }
    }
}
