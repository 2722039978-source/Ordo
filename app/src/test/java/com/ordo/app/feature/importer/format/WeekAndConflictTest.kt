package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.SectionTimeSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeekAndConflictTest {
    @Test
    fun continuousParityListsAndUnicodePunctuation() {
        val examples = mapOf(
            "1-16" to (1..16).toList(),
            "第 1－16 周" to (1..16).toList(),
            "1-15单" to (1..15 step 2).toList(),
            "２～１６（双）" to (2..16 step 2).toList(),
            "{第1-16周|单周}" to (1..15 step 2).toList(),
            "1-5、7-11周(单)、13" to listOf(1, 2, 3, 4, 5, 7, 9, 11, 13),
            "1-5周,7-11周" to listOf(1, 2, 3, 4, 5, 7, 8, 9, 10, 11),
            "1-3；3、4周，4" to listOf(1, 2, 3, 4),
            "11周" to listOf(11),
            "11" to listOf(11),
        )
        examples.forEach { (raw, expected) -> assertEquals(raw, expected, WeekExpressionParser.parse(raw)) }
    }

    @Test
    fun bitmapsDistinguishEamsPlaceholderAndWeekEleven() {
        assertEquals(listOf(1, 2, 3, 4, 5, 7, 8, 9, 11), WeekExpressionParser.parse("1111101110100000"))
        assertEquals(listOf(1, 2), WeekExpressionParser.parseBitmap("11"))
        assertEquals(listOf(2, 4), WeekExpressionParser.parseBitmap("00101", skipLeadingPlaceholder = true))
        assertTrue(WeekExpressionParser.parseBitmap("0000").isEmpty())
        assertTrue(WeekExpressionParser.parseBitmap("1012").isEmpty())
    }

    @Test
    fun formattingPreservesEveryWeekAndRejectsMalformedInput() {
        for (mask in 1..255) {
            val weeks = (1..8).filter { mask and (1 shl (it - 1)) != 0 }
            assertEquals(weeks, WeekExpressionParser.parse(WeekExpressionParser.format(weeks.reversed())))
        }
        assertEquals("第1-15周(单)", WeekExpressionParser.format((1..15 step 2).toList()))
        listOf("第0周", "2-1", "时间待定", "1-4,不明", "1--4", "1-16周(单双)").forEach { raw ->
            assertTrue(raw, WeekExpressionParser.parse(raw).isEmpty())
        }
    }

    @Test
    fun conflictsRequireSharedWeeksWeekdayAndActualTimeOverlap() {
        val sections = listOf(SectionTimeSlot(1, 480, 530), SectionTimeSlot(2, 540, 590))
        val classes = listOf(
            ImportedCourseItem("绘画", 1, 1, 1, listOf(1, 3)),
            ImportedCourseItem("制图", 1, 2, 2, listOf(3), startMinutes = 525, endMinutes = 565),
            ImportedCourseItem("错周", 1, 1, 1, listOf(2)),
            ImportedCourseItem("隔日", 2, 1, 1, listOf(1)),
        )
        val existing = listOf(
            ImportedCourseItem("同日实验", 1, 1, 1, listOf(1)),
            ImportedCourseItem("交接", 1, 2, 2, listOf(3), startMinutes = 565, endMinutes = 590),
        )
        val result = ConflictResolver.conflicts(classes, existing, sections)
        assertEquals(setOf("同日实验", "制图"), result[0]!!.toSet())
        assertEquals(listOf("绘画"), result[1])
        assertFalse(result.containsKey(2))
        assertFalse(result.containsKey(3))
    }

    @Test
    fun paletteAssignmentIsStableAndLimitedToFiveStops() {
        val values = (1..150).map { PaletteStopAssigner.assign("课程 $it", "C$it") }.toSet()
        assertEquals((0..4).toSet(), values)
        assertEquals(PaletteStopAssigner.assign(" 代数 ", "AB"), PaletteStopAssigner.assign("代数", "ab"))
    }
}
