package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.defaultUniversitySections
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XiAnQiangzhiHtmlTest {
    // All course, teacher, location and enrollment values are invented for this fixture.
    private fun parse(html: String) =
        ImportEngine.parse(html, LocalDate.parse("2027-01-04"), defaultUniversitySections())

    @Test
    fun adjacentFontsAndSeparatedCoursesKeepTheirOwnMetadata() {
        val practice = course("样例工坊实训", "教师甲", "19(全部)[01-02-03-04-05-06-07-08节]", "示例工坊")
        val regular = course("虚构语言Ⅱ（进阶）", "教师乙", "2-4,7-9(全部)[01-02节]", "DEMO-101") +
            "---------------------" + course("虚构语言Ⅱ（进阶）", "教师乙", "5(全部)[01-02节]", "DEMO-202") +
            "---------------------" + course("样例制图", "教师丙", "13(全部)[01-02节]", "DEMO-303")
        val result = parse(table(
            row("第一大节", regular + "---------------------" + practice),
            row("第二大节", practice),
            row("第三大节", practice),
            row("第四大节", practice),
            row("第五大节", course("样例设备基础", "教师丁", "3-12(全部)[10节]", "示例直播间")),
            "<tr><td>备注:</td><td colspan=7>样例期末项目 教师甲,教师乙 3-12周;样例专题 教师丁 3-12周;</td></tr>",
        ))
        assertEquals(5, result.courses.size)
        val language = result.courses.filter { it.title == "虚构语言Ⅱ（进阶）" }
        assertEquals(listOf(2, 3, 4, 7, 8, 9), language.first().weeks)
        assertEquals(listOf(5), language.last().weeks)
        assertEquals("教师乙", language.first().instructor)
        assertEquals("DEMO-101", language.first().location)
        assertEquals("DEMO-202", language.last().location)
        assertEquals("教师丙", result.courses.single { it.title == "样例制图" }.instructor)
        val long = result.courses.single { it.title == "样例工坊实训" }
        assertEquals(listOf(19), long.weeks)
        assertEquals(listOf(1, 1, 8), listOf(long.dayOfWeek, long.startNode, long.endNode))
        val short = result.courses.single { it.title == "样例设备基础" }
        assertEquals(listOf(10, 10), listOf(short.startNode, short.endNode))
        assertTrue(result.warnings.single().contains("样例专题"))
    }

    @Test
    fun compactCellsUseGridAndNeverTurnClassEnrollmentIntoTeacher() {
        val result = parse(table(row("第三大节", """
            <div class="kbcontent" style="display:none">隐藏课程</div>
            <div class="kbcontent1">样例声场[24][必修]<font title="班级">示例一班<span title="选课人数">(22)3-11(单)</span></font><font title="上课地点">DEMO-404</font>-----------------样例选修[12][选修]<br>4-10(双)<br>示例直播间</div>
        """.trimIndent(), wrap = false)))
        assertEquals(listOf("样例声场", "样例选修"), result.courses.map { it.title })
        val first = result.courses.first()
        assertEquals("", first.instructor)
        assertEquals(listOf(5, 6), listOf(first.startNode, first.endNode))
        assertEquals(listOf(3, 5, 7, 9, 11), first.weeks)
        assertEquals("DEMO-404", first.location)
        assertEquals(listOf(4, 6, 8, 10), result.courses.last().weeks)
        assertEquals("示例直播间", result.courses.last().location)
    }

    @Test
    fun compactWeekAndPeriodLabelCanContainAnAdjacentClassCode() {
        val result = parse(table(row("第四大节", """
            <div class="kbcontent1">样例材料<br><font title="周次(节次)">示例Q190055班，示例Q1900662-4,7-9(全部)</font><br><font title="教室">TEST-404</font>-----------------样例光学<br><font title="周次(节次)">示例Q190066-19007711-14(全部)</font><br><font title="教室">TEST-405</font></div>
        """.trimIndent(), wrap = false)))
        assertEquals(2, result.courses.size)
        val (course, dividedClass) = result.courses
        assertEquals("样例材料", course.title)
        assertEquals(listOf(2, 3, 4, 7, 8, 9), course.weeks)
        assertEquals(listOf(7, 8), listOf(course.startNode, course.endNode))
        assertEquals("TEST-404", course.location)
        assertEquals("", course.instructor)
        assertEquals("样例光学", dividedClass.title)
        assertEquals(listOf(11, 12, 13, 14), dividedClass.weeks)
    }

    @Test
    fun blockedAndRemarkOnlyTablesNeverProduceMeetings() {
        val body = table("<tr><td>备注:</td><td colspan=7>样例专题 教师丁 3-12周;</td></tr>")
        val evaluation = parse("""<script>alert("评教未完成，不能查看课表！");</script>$body""")
        assertTrue(evaluation.courses.isEmpty())
        assertEquals("评教未完成，不能查看课表！", evaluation.warnings.first())
        val unpublished = parse("""<script>alert("课表暂未公布，不能查看课表！");</script>$body""")
        assertTrue(unpublished.courses.isEmpty())
        assertEquals("课表暂未公布，不能查看课表！", unpublished.warnings.first())
        val empty = parse(body)
        assertTrue(empty.courses.isEmpty())
        assertFalse(empty.warnings.any { it.startsWith("课表第") })
    }

    private fun course(title: String, teacher: String, time: String, room: String) =
        """$title[24][必修]<font title="老师">$teacher</font><font title="班级">示例一班<span title="选课人数">(22)$time</span></font><font title="上课地点">$room</font>"""

    private fun row(label: String, contents: String, wrap: Boolean = true): String {
        val cell = if (wrap) """<div class="kbcontent">$contents</div>""" else contents
        return "<tr><td>$label</td><td>$cell</td>${"<td></td>".repeat(6)}</tr>"
    }

    private fun table(vararg rows: String) =
        """<table id="kbtable"><tr><th>大节</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th><th>星期六</th><th>星期日</th></tr>${rows.joinToString("")}</table>"""
}
