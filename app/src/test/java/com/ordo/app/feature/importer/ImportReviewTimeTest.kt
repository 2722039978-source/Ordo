package com.ordo.app.feature.importer

import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.feature.importer.format.ImportedCourseItem
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportReviewTimeTest {
    private val current = listOf(SectionTimeSlot(1, 480, 530), SectionTimeSlot(2, 540, 590))
    private val firstSlot = SectionTimeSlot(1, 490, 535)

    @Test fun reviewOverlaysPartialTimetablesAndChecksAllSlotBoundaries() {
        val updated = mergeReviewSections(current, listOf(firstSlot))
        assertEquals(listOf(firstSlot, current[1]), updated)
        assertTrue(validReviewSections(updated))
        assertFalse(validReviewSections(mergeReviewSections(current, listOf(firstSlot.copy(endMinutes = 541)))))
    }

    @Test fun changingSlotsMovesSectionBasedCoursesAndRetainsCustomTimes() {
        val updated = mergeReviewSections(current, listOf(firstSlot))
        val course = ImportedCourseItem("设计", 1, 1, 2, listOf(1), startMinutes = 480, endMinutes = 590)
        assertEquals(course.copy(startMinutes = 490), course.followReviewSections(current, updated))
        val custom = course.copy(startMinutes = 485)
        assertEquals(custom, custom.followReviewSections(current, updated))
        val deferred = course.copy(startMinutes = null, endMinutes = null)
        assertEquals(deferred, deferred.followReviewSections(current, updated))
    }

    @Test fun acceptsARealMondayForTheFirstTeachingWeek() {
        assertEquals(LocalDate.of(2026, 3, 2), xiAnReviewMonday("2026-03-02"))
        assertNull(xiAnReviewMonday("2026-03-06"))
        assertNull(xiAnReviewMonday("2026-02-30"))
    }
}
