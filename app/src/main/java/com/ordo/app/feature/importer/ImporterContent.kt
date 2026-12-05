package com.ordo.app.feature.importer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.designsystem.ContrastPolarityEngine
import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.core.domain.defaultUniversitySections
import com.ordo.app.core.domain.weekNumber
import com.ordo.app.core.network.VisionRepository
import com.ordo.app.feature.importer.format.ImportEngine
import com.ordo.app.feature.importer.format.ImportSourceFormat
import com.ordo.app.feature.importer.format.ImportedCourseItem
import com.ordo.app.feature.importer.format.ImportedSchedulePayload
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal typealias ImportWork = suspend ((String) -> Unit) -> ImportedSchedulePayload
internal typealias StartImport = (String, ImportWork) -> Unit

private val tabLabels = listOf("教务直连", "文件导入", "AI 识图", "手动添加")
internal val importCardShape = RoundedCornerShape(18.dp)

@Composable
fun ImporterContent(
    palette: AtmosphericPalette,
    termStartDate: LocalDate,
    sectionTimes: List<SectionTimeSlot>,
    existing: List<ImportedCourseItem>,
    initialTab: Int,
    mockVision: Boolean,
    onMockChange: (Boolean) -> Unit,
    vision: VisionRepository,
    onCommit: suspend (ImportedSchedulePayload) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by remember(initialTab) { mutableStateOf(initialTab.coerceIn(tabLabels.indices)) }
    var review by remember { mutableStateOf<ImportedSchedulePayload?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var writing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val sections = sectionTimes.ifEmpty { defaultUniversitySections() }
    val accent = palette.stops.drop(2).maxBy { it.luminance() }
    val accentInk = ContrastPolarityEngine.on(accent).color
    val colors = remember(accent, accentInk, palette) {
        darkColorScheme(
            primary = accent, onPrimary = accentInk, secondary = accent, onSecondary = accentInk,
            surface = Color(0xFF121B28), onSurface = Color(0xFFF4F6F8),
            onSurfaceVariant = Color(0xFFBBC6D3), surfaceVariant = Color(0xFF213041),
            outline = Color(0xFF778598), outlineVariant = Color(0xFF3A495B),
            surfaceContainerHigh = Color(0xFF192433), error = Color(0xFFFFB8A8),
        )
    }

    fun accept(payload: ImportedSchedulePayload) {
        if (payload.courses.isEmpty() && payload.exams.isEmpty()) {
            throw ImportInputException(payload.warnings.firstOrNull() ?: "这份数据里没有可导入的课程或考试")
        }
        review = payload
    }

    val startImport: StartImport = { title, work ->
        if (progress == null && !writing) {
            progress = title
            error = null
            scope.launch {
                try {
                    accept(work { status -> progress = status })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (invalid: ImportInputException) {
                    error = invalid.message
                } catch (_: Exception) {
                    error = "导入失败。请检查所选内容后重试"
                } finally {
                    progress = null
                }
            }
        }
    }

    fun exitReview() {
        review = null
        error = null
    }

    BackHandler(enabled = review != null) { if (!writing) exitReview() }
    MaterialTheme(colorScheme = colors) {
        Column(
            modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.fillMaxWidth(0.28f).height(2.dp).background(Brush.horizontalGradient(palette.stops)))
                    Text(
                        if (review == null) "导入课程表" else "核对导入结果",
                        color = colors.onSurface, fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
                TextButton(onClick = onClose, enabled = !writing) { Text("关闭") }
            }

            if (review == null) {
                Row(
                    Modifier.fillMaxWidth().clip(importCardShape).background(colors.surface)
                        .border(1.dp, colors.outlineVariant, importCardShape).padding(3.dp).selectableGroup(),
                ) {
                    tabLabels.forEachIndexed { index, label ->
                        val selected = index == tab
                        Box(
                            Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(13.dp))
                                .background(if (selected) accent else Color.Transparent)
                                .selectable(selected, enabled = progress == null, role = Role.Tab) {
                                    tab = index
                                    error = null
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, color = if (selected) accentInk else colors.onSurfaceVariant,
                                fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                        }
                    }
                }
            }

            progress?.let {
                Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
            }
            error?.let { ImportMessage(it, colors.error) }

            val currentReview = review
            if (currentReview != null) {
                ImportReview(
                    payload = currentReview, existing = existing, currentTerm = termStartDate,
                    sections = sections, alertColor = palette.stops[4], writing = writing,
                    onBack = ::exitReview, modifier = Modifier.weight(1f),
                    onSubmit = { confirmed ->
                        if (!writing) {
                            writing = true
                            error = null
                            scope.launch {
                                try {
                                    onCommit(confirmed)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (invalid: IllegalArgumentException) {
                                    error = invalid.message ?: "课表内容有误，请修改后重试"
                                } catch (_: Exception) {
                                    error = "写入课表失败，请重试"
                                } finally {
                                    writing = false
                                }
                            }
                        }
                    },
                )
            } else {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (tab) {
                        0 -> CampusChannel(termStartDate, sections, progress != null, startImport)
                        1 -> ScheduleFileChannel(termStartDate, sections, progress != null, startImport)
                        2 -> VisionChannel(palette, vision, mockVision, onMockChange, progress != null, startImport)
                        3 -> {
                            val today = LocalDate.now()
                            CourseEntryForm(
                                fixedSections = sections, todayWeek = weekNumber(termStartDate, today),
                                initial = ImportedCourseItem("", today.dayOfWeek.value, sections.first().node,
                                    sections.first().node, (1..16).toList()),
                                submitLabel = "核对课程",
                            ) { course ->
                                error = null
                                accept(ImportedSchedulePayload(ImportSourceFormat.MANUAL, listOf(course), tableName = "手动添加"))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun ScheduleFileChannel(
    term: LocalDate,
    sections: List<SectionTimeSlot>,
    busy: Boolean,
    startImport: StartImport,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var pasted by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) startImport("读取所选文件") { status ->
            withContext(Dispatchers.IO) {
                val filename = context.importDisplayName(uri)
                val bytes = context.contentResolver.openInputStream(uri)?.use {
                    it.readAtMost(16 * 1024 * 1024, "课表文件超过 16 MB")
                } ?: throw ImportInputException("无法打开所选文件")
                withContext(Dispatchers.Main) { status("正在解析课表") }
                ImportEngine.parseFile(bytes, filename, term, sections)
            }
        }
    }
    ImportSectionTitle("选择课表文件", "WakeUp 备份、CSV、Excel（.xlsx）、日历（.ics）、教务 JSON 或 HTML")
    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text("打开文件")
    }
    ImportSectionTitle("从剪贴板导入", "粘贴课表 JSON、HTML 源码或 CSV 内容")
    OutlinedTextField(
        value = pasted, onValueChange = { if (it.length <= 350_000) pasted = it }, enabled = !busy,
        label = { Text("课表内容") }, minLines = 4, maxLines = 7, modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = { clipboard.getText()?.text?.take(350_000)?.let { pasted = it } }, enabled = !busy) { Text("粘贴") }
        OutlinedButton(
            onClick = { startImport("分析文本格式") { withContext(Dispatchers.Default) { ImportEngine.parse(pasted, term, sections) } } },
            enabled = pasted.isNotBlank() && !busy, modifier = Modifier.weight(1f),
        ) { Text("解析内容") }
    }
}

@Composable
internal fun ImportSectionTitle(title: String, supportingText: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        supportingText?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
internal fun ImportMessage(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, color = color, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

internal fun Context.importDisplayName(uri: Uri): String = contentResolver
    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    ?.use { if (it.moveToFirst()) it.getString(0) else null }
    ?: uri.lastPathSegment.orEmpty()
