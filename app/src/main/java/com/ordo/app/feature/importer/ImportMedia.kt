package com.ordo.app.feature.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class ImportInputException(message: String) : IllegalArgumentException(message)

internal data class VisionMedia(val name: String, val pages: List<Bitmap>)

internal fun InputStream.copyAtMost(output: java.io.OutputStream, limit: Int, message: String) {
    val buffer = ByteArray(16 * 1024)
    var remaining = limit
    while (true) {
        val read = read(buffer)
        if (read < 0) return
        remaining -= read
        if (remaining < 0) throw ImportInputException(message)
        output.write(buffer, 0, read)
    }
}

internal fun InputStream.readAtMost(limit: Int, message: String): ByteArray =
    ByteArrayOutputStream().also { copyAtMost(it, limit, message) }.toByteArray()

internal fun ByteArray.decodeImportText(): String {
    if (size >= 2 && ((this[0] == 0xFF.toByte() && this[1] == 0xFE.toByte()) ||
            (this[0] == 0xFE.toByte() && this[1] == 0xFF.toByte()))) {
        return toString(Charsets.UTF_16).removePrefix("\uFEFF")
    }
    return try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(this)).toString().removePrefix("\uFEFF")
    } catch (_: java.nio.charset.CharacterCodingException) {
        toString(charset("GB18030"))
    }
}

internal suspend fun loadVisionMedia(context: Context, uri: Uri, pdf: Boolean): VisionMedia =
    withContext(Dispatchers.IO) {
        if (pdf) loadPdf(context, uri)
        else VisionMedia("相册图片", listOf(decodePhoto(context, uri)))
    }

private suspend fun loadPdf(context: Context, uri: Uri): VisionMedia = withContext(Dispatchers.IO) {
    val temp = File.createTempFile("vision-", ".pdf", context.cacheDir)
    try {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw ImportInputException("无法打开这个 PDF")
        input.use { source ->
            temp.outputStream().use { source.copyAtMost(it, 24 * 1024 * 1024, "PDF 超过 24 MB") }
        }
        val descriptor = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (error: Exception) {
            descriptor.close()
            throw error
        }
        renderer.use { pdf ->
            if (pdf.pageCount !in 1..6) throw ImportInputException("请选择 1–6 页的 PDF")
            val pages = (0 until pdf.pageCount).map { index ->
                ensureActive()
                pdf.openPage(index).use { page ->
                    val scale = minOf(2.5f, 1800f / max(page.width, page.height))
                    Bitmap.createBitmap(
                        (page.width * scale).roundToInt().coerceAtLeast(1),
                        (page.height * scale).roundToInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888,
                    ).apply {
                        eraseColor(Color.WHITE)
                        page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
            VisionMedia("PDF · ${pages.size} 页", pages)
        }
    } finally {
        temp.delete()
    }
}

private fun decodePhoto(context: Context, uri: Uri): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            val scale = minOf(1f, 1800f / max(width, height))
            decoder.setTargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    val bytes = context.contentResolver.openInputStream(uri)?.use {
        it.readAtMost(24 * 1024 * 1024, "图片超过 24 MB")
    } ?: throw ImportInputException("无法打开这张图片")
    val orientation = runCatching {
        ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val sample = decodeJpeg(bytes)
    val transform = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { transform.setRotate(90f); transform.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { transform.setRotate(-90f); transform.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(-90f)
    }
    return if (transform.isIdentity) sample else applyBitmapTransform(sample, transform)
}

internal fun decodeJpeg(bytes: ByteArray, rotation: Int = 0): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val largestEdge = max(bounds.outWidth, bounds.outHeight)
    if (largestEdge <= 0) throw ImportInputException("无法读取图片内容")
    var sample = 1
    while (largestEdge / sample > 2200) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: throw ImportInputException("无法读取图片内容")
    return if (rotation == 0) bitmap else applyBitmapTransform(bitmap, Matrix().apply { setRotate(rotation.toFloat()) })
}

private fun applyBitmapTransform(source: Bitmap, transform: Matrix): Bitmap =
    Bitmap.createBitmap(source, 0, 0, source.width, source.height, transform, true).also { result ->
        if (result !== source) source.recycle()
    }

internal fun demoVisionMedia(): VisionMedia {
    val page = Bitmap.createBitmap(900, 520, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(page)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.drawColor(Color.rgb(248, 243, 234))
    paint.color = Color.rgb(29, 42, 49)
    paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    paint.textSize = 45f
    canvas.drawText("课程表 · 扫描样例", 54f, 89f, paint)
    paint.textSize = 23f
    paint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val rows = listOf(
        listOf("课程", "星期", "节次", "周次", "教室"),
        listOf("设计方法", "周一", "1–2", "1–16", "二教 205"),
        listOf("媒介研究", "周一", "2–3", "1–16", "一教 308"),
        listOf("摄影基础", "周三", "5–6", "1–15 单", "实训楼 21"),
    )
    val columns = listOf(54f, 287f, 410f, 543f, 665f)
    rows.forEachIndexed { index, row ->
        val y = 163f + 87f * index
        paint.color = if (index == 0) Color.rgb(98, 104, 104) else Color.rgb(29, 42, 49)
        row.forEachIndexed { column, value -> canvas.drawText(value, columns[column], y, paint) }
        paint.color = Color.rgb(186, 187, 174)
        canvas.drawLine(54f, y + 29f, 846f, y + 29f, paint)
    }
    return VisionMedia("内置课表样例", listOf(page))
}
