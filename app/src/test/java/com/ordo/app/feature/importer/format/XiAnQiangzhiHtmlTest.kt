package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.defaultUniversitySections
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XiAnQiangzhiHtmlTest {
    private fun parse(html: String) =
        ImportEngine.parse(html, LocalDate.parse("2026-08-31"), defaultUniversitySections())

    @Test
    fun adjacentFontsAndSeparatedCoursesKeepTheirOwnMetadata() {
        val practice = course("设计构成基础项目实训", "张老师", "17(全部)[01-02-03-04-05-06-07-08节]", "校园内")
        val regular = course("大学英语Ⅱ（非艺术类）", "李老师", "1-3,5-8(全部)[01-02节]", "S1-209语音室D") +
            "---------------------" + course("大学英语Ⅱ（非艺术类）", "李老师", "4(全部)[01-02节]", "一教110室") +
            "---------------------" + course("电脑图文处理", "王老师", "16(全部)[01-02节]", "T1-603广告设计综合实训室")
        val result = parse(table(
            row("第一大节", regular + "---------------------" + practice),
            row("第二大节", practice),
            row("第三大节", practice),
            row("第四大节", practice),
            row("第五大节", course("实验室安全教育", "钱老师", "1-16(全部)[09节]", "线上")),
            "<tr><td>备注:</td><td colspan=7>体育Ⅱ 教师A,教师B 1-16周;社会实践 教师C 1-16周;</td></tr>",
        ))
        assertEquals(5, result.courses.size)
        val english = result.courses.filter { it.title == "大学英语Ⅱ（非艺术类）" }
        assertEquals(listOf(1, 2, 3, 5, 6, 7, 8), english.first().weeks)
        assertEquals(listOf(4), english.last().weeks)
        assertEquals("李老师", english.first().instructor)
        assertEquals("S1-209语音室D", english.first().location)
        assertEquals("一教110室", english.last().location)
        assertEquals("王老师", result.courses.single { it.title == "电脑图文处理" }.instructor)
        val long = result.courses.single { it.title == "设计构成基础项目实训" }
        assertEquals(listOf(17), long.weeks)
        assertEquals(listOf(1, 1, 8), listOf(long.dayOfWeek, long.startNode, long.endNode))
        val short = result.courses.single { it.title == "实验室安全教育" }
        assertEquals(listOf(9, 9), listOf(short.startNode, short.endNode))
        assertTrue(result.warnings.single().contains("社会实践"))
    }

    @Test
    fun compactCellsUseGridAndNeverTurnClassEnrollmentIntoTeacher() {
        val result = parse(table(row("第三大节", """
            <div class="kbcontent" style="display:none">隐藏课程</div>
            <div class="kbcontent1">视听语言[32][必修]<font title="班级">某班A<span title="选课人数">(33)1-9(单)</span></font><font title="上课地点">T1-603</font>-----------------选修课[16][选修]<br>2-8(双)<br>在线授课</div>
        """.trimIndent(), wrap = false)))
        assertEquals(listOf("视听语言", "选修课"), result.courses.map { it.title })
        val first = result.courses.first()
        assertEquals("", first.instructor)
        assertEquals(listOf(5, 6), listOf(first.startNode, first.endNode))
        assertEquals(listOf(1, 3, 5, 7, 9), first.weeks)
        assertEquals("T1-603", first.location)
        assertEquals(listOf(2, 4, 6, 8), result.courses.last().weeks)
        assertEquals("在线授课", result.courses.last().location)
    }

    @Test
    fun blockedAndRemarkOnlyTablesNeverProduceMeetings() {
        val body = table("<tr><td>备注:</td><td colspan=7>社会实践 教师C 1-16周;</td></tr>")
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
        """$title[16][必修]<font title="老师">$teacher</font><font title="班级">某班A<span title="选课人数">(33)$time</span></font><font title="上课地点">$room</font>"""

    private fun row(label: String, contents: String, wrap: Boolean = true): String {
        val cell = if (wrap) """<div class="kbcontent">$contents</div>""" else contents
        return "<tr><td>$label</td><td>$cell</td>${"<td></td>".repeat(6)}</tr>"
    }

    private fun table(vararg rows: String) =
        """<table id="kbtable"><tr><th>大节</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th><th>星期六</th><th>星期日</th></tr>${rows.joinToString("")}</table>"""
}
