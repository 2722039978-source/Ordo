package com.ordo.app.feature.importer

import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.feature.importer.format.ConflictResolver
import com.ordo.app.feature.importer.format.ImportedCourseItem
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewTermTest {
    private val currentSections = listOf(SectionTimeSlot(1, 480, 530))
    private val otherSections = listOf(SectionTimeSlot(1, 600, 650))
    private val currentTerm = LocalDate.of(2026, 9, 7)
    private val olderTerm = LocalDate.of(2026, 8, 31)

    @Test
    fun `rebase existing weeks and keep the original clock time`() {
        val earlier = ImportedCourseItem("Saved class", 2, 1, 1, listOf(1, 3))
        val corrected = existingForImportTerm(listOf(earlier), currentTerm, olderTerm, currentSections)

        assertEquals(listOf(2, 4), corrected.single().weeks)
        assertEquals(480, corrected.single().startMinutes)
        assertEquals(530, corrected.single().endMinutes)

        val incomingAtTen = ImportedCourseItem("Later class", 2, 1, 1, listOf(2))
        assertTrue(ConflictResolver.conflicts(listOf(incomingAtTen), corrected, otherSections).isEmpty())

        val incomingAtEight = incomingAtTen.copy(startMinutes = 500, endMinutes = 540)
        assertEquals(listOf("Saved class"), ConflictResolver.conflicts(listOf(incomingAtEight), corrected, otherSections)[0])
    }

    @Test
    fun `discard weeks outside the imported term coordinate range`() {
        val previous = ImportedCourseItem("Past class", 4, 1, 1, listOf(1))
        val current = ImportedCourseItem("Current class", 4, 1, 1, listOf(1, 2, 4), startMinutes = 485, endMinutes = 535)

        val corrected = existingForImportTerm(listOf(previous, current), olderTerm, currentTerm, currentSections)

        assertEquals(listOf(1, 3), corrected.single().weeks)
        assertEquals(485, corrected.single().startMinutes)
        assertEquals(535, corrected.single().endMinutes)
    }
}
