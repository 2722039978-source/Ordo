package com.ordo.app.core.database

import androidx.room.withTransaction
import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.core.domain.WeatherScheduleCoupler
import com.ordo.app.core.domain.monday
import com.ordo.app.core.domain.weekNumber
import com.ordo.app.feature.importer.format.IcsCalendarCodec
import com.ordo.app.feature.importer.format.ImportedCalendarExam
import com.ordo.app.feature.importer.format.ImportedCourseItem
import com.ordo.app.feature.importer.format.ImportedSchedulePayload
import com.ordo.app.feature.importer.format.PaletteStopAssigner
import com.ordo.app.feature.importer.format.WeekExpressionParser
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.flow.map

data class StoredSchedule(val term: TermEntity, val courses: List<CourseEntity>, val tasks: List<DdlTaskEntity>)

@Singleton
class ScheduleStore @Inject constructor(private val database: OrdoDatabase) {
    private val dao = database.schedule()
    val schedule = database.invalidationTracker.createFlow("courses", "tasks", "term").map {
        database.withTransaction {
            dao.term()?.let { term -> StoredSchedule(term, dao.courses(), dao.tasks()) }
        }
    }

    suspend fun ensureSeeded() {
        database.withTransaction {
            if (dao.term() != null) return@withTransaction
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            dao.saveTerm(DemoSchedule.term(today))
            val ids = DemoSchedule.courses.map { dao.addCourse(it.asEntity(DemoSchedule.sections)) }
            dao.addTasks(DemoSchedule.tasks(ids, today, zone))
        }
    }

    suspend fun snapshot(): StoredSchedule {
        ensureSeeded()
        return database.withTransaction { StoredSchedule(checkNotNull(dao.term()), dao.courses(), dao.tasks()) }
    }

    suspend fun commit(payload: ImportedSchedulePayload): Int {
        ensureSeeded()
        return database.withTransaction {
            require(payload.courses.isNotEmpty() || payload.exams.isNotEmpty()) { "没有可以导入的课程或考试" }
            val term = checkNotNull(dao.term())
            val oldTable = term.sections()
            val table = (oldTable.associateBy { it.node } + payload.sectionTimes.associateBy { it.node })
                .values.sortedBy { it.node }
            require(table.all { it.node > 0 && it.startMinutes in 0 until it.endMinutes && it.endMinutes <= 1440 } &&
                table.zipWithNext().all { (first, second) -> first.endMinutes <= second.startMinutes }) {
                "导入的作息表包含重叠或无效时间"
            }
            val zone = ZoneId.systemDefault()
            val incomingStart = payload.termStartDate?.let { LocalDate.parse(it).monday() } ?: term.date()
            val examAnchor = payload.exams.minOfOrNull {
                Instant.ofEpochMilli(it.startEpochMillis).atZone(zone).toLocalDate().monday()
            } ?: term.date()
            val oldRows = dao.courses()
            val anchor = if (oldRows.isEmpty()) minOf(incomingStart, examAnchor)
                else minOf(term.date(), incomingStart, examAnchor)
            val oldShift = ChronoUnit.WEEKS.between(anchor, term.date()).toInt()
            val incomingShift = ChronoUnit.WEEKS.between(anchor, incomingStart).toInt()

            val old = oldRows.map { course ->
                val weeks = course.weeks().map { it + oldShift }
                val followsTable = course.startMinutes == oldTable.firstOrNull { it.node == course.startNode }?.startMinutes &&
                    course.endMinutes == oldTable.firstOrNull { it.node == course.endNode }?.endMinutes
                course.copy(
                    startMinutes = if (followsTable) table.first { it.node == course.startNode }.startMinutes else course.startMinutes,
                    endMinutes = if (followsTable) table.first { it.node == course.endNode }.endMinutes else course.endMinutes,
                    weeksJson = OrdoJson.encodeToString(weeks), weekLabel = WeekExpressionParser.format(weeks),
                    noteThisWeekJson = OrdoJson.encodeToString(course.weekNotes().mapKeys { it.key + oldShift })
                )
            }
            if (old != oldRows) dao.updateCourses(old)
            val combined = old.toMutableList()
            var inserted = 0
            payload.courses.forEach { item ->
                val row = item.copy(
                    weeks = item.weeks.map { it + incomingShift },
                    noteWeek = item.noteWeek?.plus(incomingShift)
                ).asEntity(table)
                if (combined.none { it.sameOccurrence(row) }) {
                    combined.add(row.copy(id = dao.addCourse(row)))
                    inserted++
                }
            }
            val previousExams = dao.tasks().filter { it.isExam }
            val examTasks = mutableListOf<DdlTaskEntity>()
            payload.exams.forEach { exam ->
                if ((previousExams + examTasks).none { it.title == exam.title && it.dueEpochMillis == exam.startEpochMillis }) {
                    val course = combined.firstOrNull { it.title == exam.courseTitle }
                        ?: combined.firstOrNull { it.title == exam.title }
                        ?: exam.asCourse(anchor, table, zone).let { it.copy(id = dao.addCourse(it)) }.also(combined::add)
                    examTasks.add(DdlTaskEntity(
                        courseId = course.id, title = exam.title, kind = TaskKind.EXAM.name,
                        dueEpochMillis = exam.startEpochMillis, endEpochMillis = exam.endEpochMillis,
                        location = exam.location, priority = 3
                    ))
                }
            }
            if (examTasks.isNotEmpty()) dao.addTasks(examTasks)
            dao.saveTerm(term.copy(
                name = payload.tableName.ifBlank { term.name },
                startDate = anchor.toString(),
                totalWeeks = maxOf(
                    term.totalWeeks + oldShift, (payload.totalWeeks ?: 0) + incomingShift,
                    combined.maxOfOrNull { it.weeks().max() } ?: 1
                ),
                sectionsJson = OrdoJson.encodeToString(table)
            ))
            inserted + examTasks.size
        }
    }

    suspend fun edit(id: Long, item: ImportedCourseItem) {
        database.withTransaction {
            val current = dao.course(id) ?: error("课程已移除")
            val term = checkNotNull(dao.term())
            val updated = item.asEntity(term.sections()).copy(
                id = id, paletteStopIndex = current.paletteStopIndex,
                noteAllWeeks = current.noteAllWeeks, noteThisWeekJson = current.noteThisWeekJson
            )
            dao.updateCourse(updated)
            val lastWeek = updated.weeks().max()
            if (lastWeek > term.totalWeeks) dao.saveTerm(term.copy(totalWeeks = lastWeek))
        }
    }

    suspend fun setNote(id: Long, week: Int?, text: String) = changeCourse(id) { course ->
        if (week == null) course.copy(noteAllWeeks = text) else {
            val notes = course.weekNotes().toMutableMap()
            if (text.isBlank()) notes.remove(week) else notes[week] = text
            course.copy(noteThisWeekJson = OrdoJson.encodeToString(notes))
        }
    }

    suspend fun setStop(id: Long, stop: Int) = changeCourse(id) { it.copy(paletteStopIndex = stop) }

    private suspend fun changeCourse(id: Long, update: (CourseEntity) -> CourseEntity) {
        database.withTransaction { dao.course(id)?.let { dao.updateCourse(update(it)) } }
    }

    suspend fun duplicate(id: Long): Long = database.withTransaction {
        dao.addCourse((dao.course(id) ?: error("课程已移除")).copy(id = 0))
    }

    suspend fun remove(id: Long): DeletedCourse? = database.withTransaction {
        val course = dao.course(id) ?: return@withTransaction null
        DeletedCourse(course, dao.tasksFor(id)).also { dao.deleteCourse(id) }
    }

    suspend fun restore(deleted: DeletedCourse) {
        database.withTransaction {
            dao.addCourse(deleted.course)
            if (deleted.tasks.isNotEmpty()) dao.addTasks(deleted.tasks)
        }
    }

    suspend fun toggleTask(id: Long) = dao.toggleTask(id)

    suspend fun exportCalendar(): String {
        val data = snapshot()
        val courses = data.courses.associateBy { it.id }
        val exams = data.tasks.filter { it.isExam }.map { task ->
            val course = courses[task.courseId]
            ImportedCalendarExam(
                task.title, task.dueEpochMillis, task.endEpochMillis, course?.title,
                task.location.ifBlank { course?.location.orEmpty() }
            )
        }
        return IcsCalendarCodec.export(data.courses.map { it.importItem() }, exams, data.term.date(), data.term.sections())
    }
}

private fun CourseEntity.sameOccurrence(other: CourseEntity): Boolean =
    title.equals(other.title, ignoreCase = true) && location == other.location && instructor == other.instructor &&
        dayOfWeek == other.dayOfWeek && startMinutes == other.startMinutes && endMinutes == other.endMinutes &&
        weeksJson == other.weeksJson

private fun ImportedCourseItem.asEntity(table: List<SectionTimeSlot>): CourseEntity {
    require(title.isNotBlank() && title.length <= 180) { "课程名须为 1–180 个字符" }
    require(dayOfWeek in 1..7 && startNode > 0 && endNode >= startNode) { "星期或节次无效" }
    val start = startMinutes ?: table.firstOrNull { it.node == startNode }?.startMinutes
    val end = endMinutes ?: table.firstOrNull { it.node == endNode }?.endMinutes
    require(start != null && end != null && start in 0 until end && end <= 1440) { "课程时间无效" }
    val activeWeeks = weeks.distinct().sorted()
    require(activeWeeks.isNotEmpty() && activeWeeks.all { it in 1..520 }) { "周次须在第 1 至 520 周之间" }
    return CourseEntity(
        title = title.trim(), shortCode = shortCode.trim(), location = location.trim(), instructor = instructor.trim(),
        dayOfWeek = dayOfWeek, startNode = startNode, endNode = endNode, startMinutes = start, endMinutes = end,
        weeksJson = OrdoJson.encodeToString(activeWeeks), weekLabel = WeekExpressionParser.format(activeWeeks),
        paletteStopIndex = PaletteStopAssigner.assign(title, shortCode),
        isOutdoor = WeatherScheduleCoupler.isOutdoor(title, location),
        noteAllWeeks = if (noteWeek == null) note else "",
        noteThisWeekJson = if (noteWeek == null || note.isBlank()) "{}" else OrdoJson.encodeToString(mapOf(noteWeek to note))
    )
}

private fun ImportedCalendarExam.asCourse(anchor: LocalDate, table: List<SectionTimeSlot>, zone: ZoneId): CourseEntity {
    val start = Instant.ofEpochMilli(startEpochMillis).atZone(zone)
    val end = endEpochMillis?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: start.plusHours(1)
    val startMinute = start.hour * 60 + start.minute
    val endMinute = if (end.toLocalDate() == start.toLocalDate()) {
        (end.hour * 60 + end.minute).coerceAtLeast(startMinute + 1)
    } else 1440
    val first = table.minBy { abs(it.startMinutes - startMinute) }.node
    val last = table.filter { it.node >= first }.minBy { abs(it.endMinutes - endMinute) }.node
    return ImportedCourseItem(
        title = courseTitle ?: title, dayOfWeek = start.dayOfWeek.value, startNode = first,
        endNode = last, weeks = listOf(weekNumber(anchor, start.toLocalDate())), location = location,
        startMinutes = startMinute, endMinutes = endMinute
    ).asEntity(table)
}
