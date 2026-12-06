package com.ordo.app.feature.importer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.core.domain.defaultUniversitySections
import com.ordo.app.core.domain.minutesLabel
import com.ordo.app.feature.importer.format.ImportedCourseItem
import com.ordo.app.feature.importer.format.parseClockMinutes
import com.ordo.app.feature.importer.format.parseDateOrNull
import com.ordo.app.feature.importer.format.validSection
import java.time.DayOfWeek
import java.time.LocalDate

internal fun mergeReviewSections(base: List<SectionTimeSlot>, changes: List<SectionTimeSlot>): List<SectionTimeSlot> =
    (base.associateBy(SectionTimeSlot::node) + changes.associateBy(SectionTimeSlot::node))
        .values.sortedBy(SectionTimeSlot::node)

internal fun validReviewSections(table: List<SectionTimeSlot>): Boolean =
    table.all(::validSection) && table.zipWithNext().all { (first, second) -> first.endMinutes <= second.startMinutes }

internal fun ImportedCourseItem.followReviewSections(
    before: List<SectionTimeSlot>, after: List<SectionTimeSlot>
): ImportedCourseItem {
    if (before == after || startMinutes == null || endMinutes == null) return this
    if (startMinutes != before.firstOrNull { it.node == startNode }?.startMinutes ||
        endMinutes != before.firstOrNull { it.node == endNode }?.endMinutes
    ) return this
    return copy(
        startMinutes = after.firstOrNull { it.node == startNode }?.startMinutes ?: startMinutes,
        endMinutes = after.firstOrNull { it.node == endNode }?.endMinutes ?: endMinutes,
    )
}

internal fun xiAnReviewMonday(value: String): LocalDate? =
    parseDateOrNull(value)?.takeIf { it.dayOfWeek == DayOfWeek.MONDAY }

@Composable
internal fun XiAnImportTiming(
    monday: LocalDate?,
    sections: List<SectionTimeSlot>,
    onDismiss: () -> Unit,
    onSave: (LocalDate, List<SectionTimeSlot>) -> Unit,
) {
    val editable = remember(sections) { mergeReviewSections(defaultUniversitySections().take(10), sections) }
    var date by remember(monday) { mutableStateOf(monday?.toString().orEmpty()) }
    var times by remember(editable) {
        mutableStateOf(editable.map { minutesLabel(it.startMinutes) to minutesLabel(it.endMinutes) })
    }
    var error by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 620.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(24.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("学期与作息", style = MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(date, { if (it.length <= 10) date = it }, Modifier.fillMaxWidth(),
                    label = { Text("第 1 周周一") }, placeholder = { Text("YYYY-MM-DD") }, singleLine = true)
                ImportMessage("按学校的作息表填写。调整会应用到课表中跟随节次的课程。")
                editable.forEachIndexed { index, slot ->
                    val (start, end) = times[index]
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("${slot.node}节", style = MaterialTheme.typography.labelMedium)
                        OutlinedTextField(start, { value ->
                            if (value.length <= 5) times = times.toMutableList().apply { this[index] = value to end }
                        }, Modifier.weight(1f), label = { Text("上课") }, singleLine = true)
                        OutlinedTextField(end, { value ->
                            if (value.length <= 5) times = times.toMutableList().apply { this[index] = start to value }
                        }, Modifier.weight(1f), label = { Text("下课") }, singleLine = true)
                    }
                }
            }
            error?.let { ImportMessage(it, MaterialTheme.colorScheme.error) }
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Button(onClick = {
                    val firstMonday = xiAnReviewMonday(date)
                    val table = editable.mapIndexedNotNull { index, slot ->
                        val (start, end) = times[index]
                        val from = parseClockMinutes(start) ?: return@mapIndexedNotNull null
                        val until = parseClockMinutes(end) ?: return@mapIndexedNotNull null
                        slot.copy(startMinutes = from, endMinutes = until)
                    }
                    when {
                        firstMonday == null -> error = "请输入第 1 周周一，格式为 YYYY-MM-DD"
                        table.size != editable.size || !validReviewSections(table) -> error = "请输入 HH:mm 格式的时间，各节不得重叠"
                        else -> onSave(firstMonday, table)
                    }
                }) { Text("更新核对") }
            }
        }
    }
}
