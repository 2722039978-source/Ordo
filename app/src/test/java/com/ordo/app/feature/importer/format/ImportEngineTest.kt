package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.SectionTimeSlot
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportEngineTest {
    private val term = LocalDate.parse("2026-08-31")
    private val zone = ZoneId.of("Asia/Shanghai")
    private val sections = listOf(
        SectionTimeSlot(1, 480, 530), SectionTimeSlot(2, 540, 590),
        SectionTimeSlot(3, 610, 660), SectionTimeSlot(4, 670, 720),
        SectionTimeSlot(5, 840, 890), SectionTimeSlot(6, 900, 950),
    )

    private fun parse(raw: String, hint: String? = null) = ImportEngine.parse(raw.trimIndent(), term, sections, hint, zone)

    @Test
    fun zhengFangV9ParsesMetadataAndReportsEachMalformedCourse() {
        val result = parse("""
            {"kbList":[
                {"kcmc":"马克思主义基本原理","kch":"MARX101","jsmc":"一教203室","xm":"陈妍","xqj":"5","jcs":"3-4","zcd":"1-5周,7-11周(单)"},
                {"kcmc":"计算机网络","xqj":"9","jcs":"3-4","zcd":"1-16周"},
                {"kcmc":"物理","xqj":"1","jcs":"1","zcd":"1-4周,考试日期待定"}
            ]}
        """)
        assertEquals(ImportSourceFormat.ZHENGFANG_V9, result.sourceFormat)
        assertEquals(2, result.warnings.size)
        val course = result.courses.single()
        assertEquals("MARX101", course.shortCode)
        assertEquals("一教203室", course.location)
        assertEquals("陈妍", course.instructor)
        assertEquals(5, course.dayOfWeek)
        assertEquals(610, course.startMinutes)
        assertEquals(720, course.endMinutes)
        assertEquals(listOf(1, 2, 3, 4, 5, 7, 9, 11), course.weeks)
    }

    @Test
    fun legacyZhengFangSeparatesCoursesAndPreservesRowspan() {
        val result = parse("""
            <table id="Table1">
              <tr><th colspan="2">节次</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th><th>星期六</th><th>星期日</th></tr>
              <tr><th rowspan="2">上午</th><th>第1节</th>
                <td rowspan="2">高等数学<br>周一第1,2节{第1-6周|单周}<br>张老师<br>二教205室<br><br>线性代数<br>周一第1-2节{第2-6周|双周}<br>林老师<br>二教206室</td>
                <td></td><td></td><td></td><td></td><td></td><td></td>
              </tr>
              <tr><th>第2节</th><td>写作<br>周二第2节{第1-4周}<br>金老师<br>307</td><td></td><td></td><td></td><td></td><td></td></tr>
            </table>
        """)
        assertEquals(ImportSourceFormat.ZHENGFANG_LEGACY, result.sourceFormat)
        assertEquals(listOf("高等数学", "线性代数", "写作"), result.courses.map { it.title })
        assertEquals(listOf(1, 3, 5), result.courses[0].weeks)
        assertEquals(listOf(2, 4, 6), result.courses[1].weeks)
        assertEquals(2, result.courses[0].endNode)
        assertEquals(2, result.courses[2].dayOfWeek)
        assertEquals(2, result.courses[2].startNode)
    }

    @Test
    fun qiangZhiHtmlReadsFontMetadataAndBrOnlyFallback() {
        val result = parse("""
            <table id="kbtable">
              <tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><th>第1-2节</th><td><div class="kbcontent">软件工程<br><font title="老师">张一</font><br><font title="周次(节次)">1-16(周)[01-02节]</font><br><font title="教室">图书馆301</font><br>---------------------<br>算法<br>王二<br>2-8周(双)<br>303</div></td><td></td></tr>
            </table>
        """)
        assertEquals(ImportSourceFormat.QIANGZHI, result.sourceFormat)
        assertEquals(listOf("软件工程", "算法"), result.courses.map { it.title })
        assertEquals("张一", result.courses[0].instructor)
        assertEquals("图书馆301", result.courses[0].location)
        assertEquals(2, result.courses[0].endNode)
        assertEquals(listOf(2, 4, 6, 8), result.courses[1].weeks)
        assertEquals("王二", result.courses[1].instructor)
        assertEquals("303", result.courses[1].location)
    }

    @Test
    fun qiangZhiAppDecodesPackedDayAndPeriods() {
        val result = parse("""
            [{"kcmc":"合唱","kcsj":"50304","kkzc":"2-12(双)","jsxm":"田老师","jsmc":"艺术楼","kssj":"1030","jssj":"1220"}]
        """)
        val course = result.courses.single()
        assertEquals(ImportSourceFormat.QIANGZHI, result.sourceFormat)
        assertEquals(listOf(5, 3, 4), listOf(course.dayOfWeek, course.startNode, course.endNode))
        assertEquals(listOf(2, 4, 6, 8, 10, 12), course.weeks)
        assertEquals(630, course.startMinutes)
        assertEquals(740, course.endMinutes)
    }

    @Test
    fun wiseduBitmapTakesPriorityEvenWhenShortOrAllZero() {
        val result = parse("""
            {"datas":{"xsllsykb":{"rows":[
                {"KCM":"数字媒体","KCH":"DM201","JASMC":"二教205室","SKJS":"王明","SKXQ":1,"KSJC":1,"JSJC":2,"SKZC":"11","ZCMC":"1-16周"},
                {"KCM":"研讨","SKXQ":3,"KSJC":1,"JSJC":1,"SKZC":"1010010"},
                {"KCM":"已取消","SKXQ":2,"KSJC":1,"JSJC":2,"SKZC":"00000","ZCMC":"1-16周"}
            ]}}}
        """)
        assertEquals(ImportSourceFormat.WISEDU, result.sourceFormat)
        assertEquals(listOf(listOf(1, 2), listOf(1, 3, 6)), result.courses.map { it.weeks })
        assertEquals(1, result.warnings.size)
    }

    @Test
    fun eamsMergesContiguousUnitsAcrossBlocksAndKeepsGapsAndDays() {
        val result = parse("""
            <script>
            var actTeacherId = "42";
            var actTeacherName = "张, 明";
            var unitCount = 12;
            activity = new TaskActivity(actTeacherId, actTeacherName, "V1", "视觉,传达", "R1", "T1-411", "01011");
            index = 0 * unitCount + 0;
            index = 0 * unitCount + 1;
            index = 1 * unitCount + 2;
            activity = new TaskActivity("42", "张, 明", "V1", "视觉,传达", "R1", "T1-411", "01011");
            index = 0 * unitCount + 2;
            index = 0 * unitCount + 4;
            </script>
        """)
        assertEquals(ImportSourceFormat.SHUWEI, result.sourceFormat)
        assertEquals(listOf(Triple(1, 1, 3), Triple(1, 5, 5), Triple(2, 3, 3)), result.courses.map { Triple(it.dayOfWeek, it.startNode, it.endNode) })
        result.courses.forEach { course ->
            assertEquals(listOf(1, 3, 4), course.weeks)
            assertEquals("张, 明", course.instructor)
            assertEquals("视觉,传达", course.title)
        }
    }

    @Test
    fun newUrpUsesLengthAndExplicitBitmap() {
        val result = parse("""
            {"dateList":[{"selectCourseList":[{"courseName":"书法","courseNumber":"A3","attendClassTeacher":"章老师","timeAndPlaceList":[
                {"teachingBuildingName":"教学楼","classroomName":"202","classDay":"4","classSessions":"2","continuingSession":"2","classWeek":"01011"},
                {"classDay":6,"classSessions":1,"continuingSession":1,"classWeek":"11"}
            ]}]}]}
        """)
        assertEquals(ImportSourceFormat.URP, result.sourceFormat)
        assertEquals("教学楼202", result.courses[0].location)
        assertEquals(listOf(2, 4, 5), result.courses[0].weeks)
        assertEquals(listOf(1, 2), result.courses[1].weeks)
        assertEquals(3, result.courses[0].endNode)
    }

    @Test
    fun oldUrpParsesBrRowsAndCourseMetadata() {
        val result = parse("""
            <table id="user">
              <tr><th>节次</th><th>星期一</th><th>星期二</th></tr>
              <tr><td>1</td><td><b>大学英语</b><br>李老师<br>1-20周(单)<br>1号楼302</td><td>计算机<br>2-18周(双)<br>王老师<br>206</td></tr>
            </table>
        """)
        assertEquals(ImportSourceFormat.URP, result.sourceFormat)
        assertEquals(listOf("大学英语", "计算机"), result.courses.map { it.title })
        assertEquals(listOf(2, 4, 6, 8, 10, 12, 14, 16, 18), result.courses[1].weeks)
        assertEquals("李老师", result.courses[0].instructor)
        assertEquals("1号楼302", result.courses[0].location)
    }

    @Test
    fun oldUrpCourseListInheritsTitleAndTeacherThroughRowspan() {
        val result = parse("""
            <table class="displayTag">
              <thead><tr><th>课程名</th><th>教师</th><th>周次</th><th>星期</th><th>节次</th><th>节数</th><th>教学楼</th><th>教室</th></tr></thead>
              <tbody>
                <tr><td rowspan="2">视觉文化</td><td rowspan="2">林明</td><td>1-9周(单)</td><td>星期一</td><td>第1小节</td><td>2</td><td>艺术楼</td><td>201</td></tr>
                <tr><td>2-8周(双)</td><td>星期三</td><td>第3小节</td><td>2</td><td>艺术楼</td><td>408</td></tr>
              </tbody>
            </table>
        """)
        assertEquals(ImportSourceFormat.URP, result.sourceFormat)
        assertEquals(listOf("视觉文化", "视觉文化"), result.courses.map { it.title })
        assertEquals(listOf("林明", "林明"), result.courses.map { it.instructor })
        assertEquals(listOf("艺术楼201", "艺术楼408"), result.courses.map { it.location })
        assertEquals(listOf(1, 3), result.courses.map { it.dayOfWeek })
        assertEquals(listOf(2, 4), result.courses.map { it.endNode })
    }

    @Test
    fun kingosoftExpandsColspanAndSkipsPriorRowspanOccupancy() {
        val result = parse("""
            <table id="kcb">
              <tr><th colspan="2">节次</th><th>星期一</th><th>星期二</th><th>星期三</th><th>星期四</th><th>星期五</th><th>星期六</th><th>星期日</th></tr>
              <tr><td rowspan="2">上午</td><td>第一节</td><td rowspan="2"><table><tr><td>信号处理<br>张老师<br>1-6周<br>A101</td></tr></table></td><td colspan="2"></td><td>新闻写作<br>教师：朱老师<br>周次：1-6周<br>教室：B102</td><td></td><td></td><td></td></tr>
              <tr><td>第二节</td><td colspan="2">合班实验<br>金老师<br>2-6周(双)<br>B204</td><td></td><td>传播学<br>王老师<br>1-6周<br>C101</td><td></td><td></td></tr>
            </table>
        """)
        assertEquals(ImportSourceFormat.KINGOSOFT, result.sourceFormat)
        assertEquals(listOf(1, 4, 2, 3, 5), result.courses.map { it.dayOfWeek })
        assertEquals(listOf(2, 1, 2, 2, 2), result.courses.map { it.endNode })
        assertEquals("B102", result.courses[1].location)
    }

    @Test
    fun aischeduleKeepsGapsAndUsesTimerMetadata() {
        val result = parse("""
            {"courseInfos":[{"name":"定格动画","position":"A101","teacher":"李老师","weeks":[1,3,7,3],"day":1,"sections":[{"section":1},2,4]}],
             "timer":{"totalWeek":18,"startSemester":"2026-08-31","sections":[{"section":1,"startTime":"08:15","endTime":"09:00"},{"section":2,"startTime":"09:10","endTime":"09:55"},{"section":4,"startTime":"11:10","endTime":"12:00"}]}}
        """)
        assertEquals(ImportSourceFormat.AISCHEDULE_JS, result.sourceFormat)
        assertEquals(18, result.totalWeeks)
        assertEquals("2026-08-31", result.termStartDate)
        assertEquals(listOf(1, 4), result.courses.map { it.startNode })
        assertEquals(listOf(2, 4), result.courses.map { it.endNode })
        assertEquals(listOf(1, 3, 7), result.courses[0].weeks)
        assertEquals(495, result.courses[0].startMinutes)
    }

    @Test
    fun normalizedShiguangReadsCustomTimeAndExams() {
        val result = parse("""
            {"tableName":"拾光","termStartDate":"2026-08-31","totalWeeks":19,
             "sectionTimes":[{"node":1,"startMinutes":495,"endMinutes":545}],
             "courses":[{"title":"建筑史","dayOfWeek":1,"startNode":1,"endNode":1,"weeks":"1-7周(单)","instructor":"周老师","startMinutes":500,"endMinutes":550}],
             "exams":[{"title":"建筑史期末","courseTitle":"建筑史","startEpochMillis":1793530800000,"location":"C103"}]}
        """)
        assertEquals(ImportSourceFormat.SHIGUANG_JS, result.sourceFormat)
        assertEquals("拾光", result.tableName)
        assertEquals(listOf(1, 3, 5, 7), result.courses.single().weeks)
        assertEquals(500, result.courses.single().startMinutes)
        assertEquals("建筑史", result.exams.single().courseTitle)
    }

    @Test
    fun strictWakeUpJoinsIdsAndIgnoresAppearance() {
        val raw = """
            [{"node":1,"startTime":"08:15","endTime":"09:00","timeTable":1},{"node":2,"startTime":"09:10","endTime":"09:55","timeTable":1}]
            {"tableName":"2026 秋","startDate":"2026-08-31","maxWeek":20,"nodes":2,"timeTable":1}
            [{"id":0,"courseName":"化学","color":"#ff00cc","note":"带护目镜"}]
            [{"id":"0","day":4,"startNode":1,"step":2,"startWeek":1,"endWeek":8,"type":2,"room":"化学楼","teacher":"陈老师"}]
            {"background":"portrait.jpg","paletteStopIndex":99}
        """.trimIndent()
        val result = parse("\uFEFF" + raw.replace("\n", "\r\n") + "\r\n")
        assertEquals(ImportSourceFormat.WAKEUP_FILE, result.sourceFormat)
        assertEquals("2026 秋", result.tableName)
        assertEquals("2026-08-31", result.termStartDate)
        assertEquals(20, result.totalWeeks)
        val course = result.courses.single()
        assertEquals("化学", course.title)
        assertEquals("带护目镜", course.note)
        assertEquals(listOf(2, 4, 6, 8), course.weeks)
        assertEquals(595, course.endMinutes)
        assertThrows(IllegalArgumentException::class.java) { parse(raw.substringBeforeLast('\n'), ".wakeup_schedule") }
        assertThrows(IllegalArgumentException::class.java) { parse(raw.replace("\n{\"tableName", "\n\n{\"tableName"), ".wakeup_schedule") }
    }

    @Test
    fun wakeUpCsvSupportsCsvEscapesHeaderOrderingAndMalformedRowWarnings() {
        val result = parse(
            "星期,课程名称,地点,开始节数,结束节数,周数,老师\n" +
                "1,\"数据,结构\",\"B楼\"\"东\"\"\",1,2,\"1-5,7-11单\",无\n" +
                "2,\"程序\n设计\",,3,4,2-8双,李老师\n" +
                "9,非法节次,,1,2,1-5,",
        )
        assertEquals(ImportSourceFormat.CSV, result.sourceFormat)
        assertEquals(listOf("数据,结构", "程序\n设计"), result.courses.map { it.title })
        assertEquals("B楼\"东\"", result.courses[0].location)
        assertEquals("", result.courses[0].instructor)
        assertEquals(listOf(1, 2, 3, 4, 5, 7, 9, 11), result.courses[0].weeks)
        assertEquals(1, result.warnings.size)
        assertThrows(IllegalArgumentException::class.java) { parse("课程名称,星期,开始节数,结束节数,周数\n\"残缺,1,1,2,1-3") }
    }

    @Test
    fun detectorRejectsUnknownAndDistinguishesPortalAndFileFormats() {
        assertEquals(ImportSourceFormat.ZHENGFANG_LEGACY, EduSystemDetector.detect("", "https://campus.example/xskbcx.aspx"))
        assertEquals(ImportSourceFormat.KINGOSOFT, EduSystemDetector.detect("<table class='datagrid'></table>"))
        assertEquals(ImportSourceFormat.QIANGZHI, EduSystemDetector.detect("[{\"kcsj\":\"10102\"}]"))
        assertEquals(ImportSourceFormat.SHUWEI, EduSystemDetector.detect("new TaskActivity()"))
        assertEquals(ImportSourceFormat.ICS, EduSystemDetector.detect("BEGIN:VCALENDAR\nEND:VCALENDAR"))
        assertThrows(IllegalArgumentException::class.java) { parse("<html>登录后查看</html>") }
        assertTrue(parse("{\"kbList\":[{\"kcmc\":\"物理\"}]}").warnings.isNotEmpty())
    }
}
