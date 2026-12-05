package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.SectionTimeSlot
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IcsAndExcelTest {
    private val term = LocalDate.parse("2026-08-31")
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val sections = listOf(SectionTimeSlot(1, 480, 530), SectionTimeSlot(2, 540, 590))

    @Test
    fun calendarImportsWeeklyRuleExceptionsAndAuthoringTimeZone() {
        val raw = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:layout@fixture
            SUMMARY:排版\, 上机
            DESCRIPTION:教师：戴老师\n携带
             设计稿\; A3
            LOCATION:A\,楼
            DTSTART;TZID=Asia/Shanghai:20260907T080000
            DTEND:20260907T015000Z
            RRULE:FREQ=WEEKLY;INTERVAL=2;COUNT=4
            EXDATE;TZID=Asia/Shanghai:20260921T080000
            RDATE:20260928T000000Z
            END:VEVENT
            BEGIN:VEVENT
            UID:final@fixture
            CATEGORIES:EXAM
            SUMMARY:排版测验
            DTSTART:20261023T000000Z
            DURATION:PT90M
            X-ORDO-COURSE:排版\, 上机
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val result = ImportEngine.parse(raw, term, sections, zoneId = shanghai)
        assertEquals(ImportSourceFormat.ICS, result.sourceFormat)
        val course = result.courses.single()
        assertEquals("排版, 上机", course.title)
        assertEquals("戴老师", course.instructor)
        assertEquals("携带设计稿; A3", course.note)
        assertEquals("A,楼", course.location)
        assertEquals(480, course.startMinutes)
        assertEquals(590, course.endMinutes)
        assertEquals(listOf(2, 5, 6, 8), course.weeks)
        val exam = result.exams.single()
        assertEquals("排版, 上机", exam.courseTitle)
        assertEquals(Instant.parse("2026-10-23T00:00:00Z").toEpochMilli(), exam.startEpochMillis)
        assertEquals(Instant.parse("2026-10-23T01:30:00Z").toEpochMilli(), exam.endEpochMillis)
    }

    @Test
    fun calendarPreservesWallClockAcrossDstForZoneAwareWeeklyRules() {
        val newYork = ZoneId.of("America/New_York")
        val raw = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:weekly@example
            SUMMARY:Lecture
            DTSTART;TZID=America/New_York:20261026T080000
            DTEND;TZID=America/New_York:20261026T085000
            RRULE:FREQ=WEEKLY;UNTIL=20261109T130000Z;BYDAY=MO,WE;WKST=SU
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val result = ImportEngine.parse(raw, term, sections, zoneId = newYork)
        assertEquals(listOf(1, 3), result.courses.map { it.dayOfWeek })
        assertEquals(listOf(9, 10, 11), result.courses[0].weeks)
        assertEquals(listOf(9, 10), result.courses[1].weeks)
        assertEquals(listOf(480, 480), result.courses.map { it.startMinutes })
    }

    @Test
    fun calendarRoundTripsExactGapsNotesExamAndUtf8Folding() {
        val courses = listOf(
            ImportedCourseItem("材料工程研究${"高频课程".repeat(7)},实践", 1, 1, 2, listOf(1, 2, 5, 12), location = "C;102", instructor = "王哲", note = "第一行\n第二行", noteWeek = 5),
            ImportedCourseItem("工程制图", 3, 2, 2, listOf(2, 4, 6)),
        )
        val exams = listOf(ImportedCalendarExam("期末考试", 1793530800000, 1793536200000, "工程制图", "B204"))
        val raw = IcsCalendarCodec.export(courses, exams, term, sections, shanghai)
        assertTrue(raw.contains("\r\n "))
        assertTrue(raw.split("\r\n").all { it.toByteArray(Charsets.UTF_8).size <= 75 })
        assertTrue(raw.contains("RRULE:FREQ=WEEKLY;INTERVAL=2;COUNT=3"))
        assertFalse(raw.contains("20260901T080000"))
        val result = ImportEngine.parse(raw, term.plusWeeks(2), sections, zoneId = shanghai)
        assertEquals(courses.map { it.copy(startMinutes = sections[it.startNode - 1].startMinutes, endMinutes = sections[it.endNode - 1].endMinutes) }, result.courses)
        assertEquals(exams, result.exams)
        assertEquals(term.toString(), result.termStartDate)
    }

    @Test
    fun calendarHandlesFixedVtimezoneAndMovedOrCancelledRecurrences() {
        val raw = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VTIMEZONE
            TZID:Fixture
            BEGIN:STANDARD
            TZOFFSETFROM:+0800
            TZOFFSETTO:+0800
            DTSTART:19700101T000000
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:studio@example
            SUMMARY:Studio
            DTSTART;TZID=Fixture:20260831T080000
            DTEND;TZID=Fixture:20260831T085000
            RRULE:FREQ=WEEKLY;COUNT=4
            END:VEVENT
            BEGIN:VEVENT
            UID:studio@example
            RECURRENCE-ID;TZID=Fixture:20260907T080000
            DTSTART;TZID=Fixture:20260908T090000
            END:VEVENT
            BEGIN:VEVENT
            UID:studio@example
            RECURRENCE-ID;TZID=Fixture:20260914T080000
            STATUS:CANCELLED
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val result = ImportEngine.parse(raw, term, sections, zoneId = shanghai)
        assertEquals(emptyList<String>(), result.warnings)
        assertEquals(listOf(1, 2), result.courses.map(ImportedCourseItem::dayOfWeek))
        assertEquals(listOf(listOf(1, 4), listOf(2)), result.courses.map(ImportedCourseItem::weeks))
        assertEquals(listOf(480, 540), result.courses.map(ImportedCourseItem::startMinutes))
        assertEquals(listOf(530, 590), result.courses.map(ImportedCourseItem::endMinutes))
    }

    @Test
    fun excelReadsSharedRowsAndSelectsWorksheetByRelationship() {
        val worksheet = """
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
              <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c><c r="D1" t="s"><v>3</v></c><c r="E1" t="s"><v>4</v></c><c r="F1" t="s"><v>5</v></c><c r="G1" t="s"><v>6</v></c></row>
              <row r="2"><c r="A2" t="inlineStr"><is><t>基础物理</t></is></c><c r="B2"><v>2</v></c><c r="C2"><v>1</v></c><c r="D2"><v>2</v></c><c r="F2" t="inlineStr"><is><r><t>A</t></r><r><t>楼</t></r></is></c><c r="G2" t="s"><v>7</v></c></row>
            </sheetData></worksheet>
        """.trimIndent()
        val strings = listOf("课程名称", "星期", "开始节数", "结束节数", "老师", "地点", "周数", "2-6双")
            .joinToString("", "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">", "</sst>") { "<si><t>$it</t></si>" }
        val bytes = workbookZip(
            "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="春季课表" sheetId="1" r:id="rId3"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/></Relationships>""",
            "xl/worksheets/sheet2.xml" to worksheet,
            "xl/sharedStrings.xml" to strings,
        )
        val result = ImportEngine.parseFile(bytes, "课程.xlsx", term, sections)
        assertEquals(ImportSourceFormat.XLSX, result.sourceFormat)
        assertEquals("春季课表", result.tableName)
        val course = result.courses.single()
        assertEquals("基础物理", course.title)
        assertEquals("", course.instructor)
        assertEquals("A楼", course.location)
        assertEquals(listOf(2, 4, 6), course.weeks)
    }

    @Test
    fun excelRejectsDeclaredExternalEntities() {
        val bytes = workbookZip("xl/workbook.xml" to """
            <!DOCTYPE workbook SYSTEM "file:///nonexistent/ordo-workbook.dtd">
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"/>
        """.trimIndent())
        assertThrows(IllegalArgumentException::class.java) {
            ImportEngine.parseFile(bytes, "课表.xlsx", term, sections, shanghai)
        }
    }

    private fun workbookZip(vararg files: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            files.forEach { (path, text) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }
}
