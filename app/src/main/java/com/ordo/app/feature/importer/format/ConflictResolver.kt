package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.SectionTimeSlot
import java.util.Locale

object ConflictResolver {
    fun conflicts(
        courses: List<ImportedCourseItem>,
        existing: List<ImportedCourseItem>,
        sectionTimes: List<SectionTimeSlot>,
    ): Map<Int, List<String>> {
        val sections = sectionTimes.associateBy(SectionTimeSlot::node)
        val incoming = courses.map { Meeting(it, sections) }
        val savedByDay = existing.map { Meeting(it, sections) }.groupBy { it.course.dayOfWeek }
        val incomingByDay = incoming.withIndex().groupBy { it.value.course.dayOfWeek }
        return buildMap {
            incoming.forEachIndexed { index, meeting ->
                val saved = savedByDay[meeting.course.dayOfWeek].orEmpty()
                val imported = incomingByDay[meeting.course.dayOfWeek].orEmpty()
                    .mapNotNull { it.value.takeIf { _ -> it.index != index } }
                val conflicts = (saved + imported).filter { meeting.overlaps(it) }.map { it.course.title }.distinct()
                if (conflicts.isNotEmpty()) put(index, conflicts)
            }
        }
    }

    private class Meeting(val course: ImportedCourseItem, sections: Map<Int, SectionTimeSlot>) {
        private val start = course.startMinutes ?: sections[course.startNode]?.startMinutes
        private val end = course.endMinutes ?: sections[course.endNode]?.endMinutes
        private val weeks = course.weeks.toSet()

        fun overlaps(other: Meeting): Boolean {
            if (weeks.none { it in other.weeks }) return false
            return if (start != null && end != null && other.start != null && other.end != null) {
                start < other.end && other.start < end
            } else {
                course.startNode <= other.course.endNode && other.course.startNode <= course.endNode
            }
        }
    }
}

object PaletteStopAssigner {
    fun assign(title: String, shortCode: String = ""): Int {
        val key = title.trim().lowercase(Locale.ROOT) + '\u0000' + shortCode.trim().lowercase(Locale.ROOT)
        return Math.floorMod(key.hashCode(), 5)
    }
}
