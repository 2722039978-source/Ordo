package com.ordo.app.core.database

import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.core.domain.defaultUniversitySections
import com.ordo.app.core.domain.monday
import com.ordo.app.feature.importer.format.ImportedCourseItem
import java.time.LocalDate
import java.time.ZoneId

internal object DemoSchedule {
    val sections: List<SectionTimeSlot> = defaultUniversitySections()
    private val termWeeks = (1..16).toList()
    val courses = listOf(
        ImportedCourseItem("数字媒体技术", 1, 1, 2, termWeeks, "DM201", "二教205室", "王明"),
        ImportedCourseItem("视觉传达设计基础", 1, 5, 6, (1..15 step 2).toList(), "VD102", "设计楼411", "林秋"),
        ImportedCourseItem("大学英语Ⅲ", 2, 1, 2, termWeeks, "EN203", "语音楼S1-205", "李华"),
        ImportedCourseItem("线性代数", 2, 3, 4, termWeeks, "MA102", "二教301室", "吴清"),
        ImportedCourseItem("体育Ⅲ", 2, 7, 8, termWeeks, "PE203", "风雨操场", "周启"),
        ImportedCourseItem("计算机图形学与着色器", 3, 3, 4, (2..16 step 2).toList(), "CG330", "信息楼B204", "许知行"),
        ImportedCourseItem("交互设计工作坊", 3, 7, 8, listOf(2, 4, 7, 9, 11, 13, 14, 15), "UX301", "设计楼402", "林秋"),
        ImportedCourseItem("概率论与数理统计", 4, 1, 2, termWeeks, "MA206", "一教305室", "吴清"),
        ImportedCourseItem("专业外语", 4, 5, 6, (1..14).toList(), "EN305", "二教205室", "李华"),
        ImportedCourseItem("大学英语Ⅲ", 5, 1, 2, termWeeks, "EN203", "语音楼S1-205", "李华"),
        ImportedCourseItem(
            "马克思主义基本原理", 5, 3, 4, termWeeks, "MARX101", "一教203室", "陈妍",
            "带上课堂讨论提纲"
        ),
        ImportedCourseItem("体育Ⅲ", 5, 7, 8, termWeeks, "PE203", "风雨操场", "周启"),
        ImportedCourseItem("计算机图形学与着色器", 6, 3, 4, termWeeks, "CG330", "信息楼B204", "许知行"),
        ImportedCourseItem("户外写生", 6, 5, 6, termWeeks, "ART310", "校园北门集合", "林秋"),
        ImportedCourseItem("数字媒体技术", 7, 3, 4, termWeeks, "DM201", "二教205室", "王明")
    )

    fun term(date: LocalDate) = TermEntity(
        name = "大学课程演示", startDate = date.monday().minusWeeks(13).toString(),
        totalWeeks = 20, sectionsJson = OrdoJson.encodeToString(sections)
    )

    fun tasks(ids: List<Long>, date: LocalDate, zone: ZoneId): List<DdlTaskEntity> {
        fun at(days: Long, hour: Int) = date.plusDays(days).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        return listOf(
            DdlTaskEntity(courseId = ids[10], title = "提交课堂研讨提纲", dueEpochMillis = at(0, 23), priority = 3),
            DdlTaskEntity(courseId = ids[5], title = "上传着色器实验与截图", dueEpochMillis = at(1, 20), priority = 3),
            DdlTaskEntity(courseId = ids[0], title = "数字媒体项目选题", dueEpochMillis = at(2, 18), priority = 2),
            DdlTaskEntity(courseId = ids[6], title = "整理可用性测试笔记", dueEpochMillis = at(3, 18)),
            DdlTaskEntity(
                courseId = ids[5], title = "计算机图形学期末考试", kind = TaskKind.EXAM.name,
                dueEpochMillis = at(6, 10), endEpochMillis = at(6, 12), priority = 3, location = "信息楼B204"
            ),
            DdlTaskEntity(
                courseId = ids[3], title = "线性代数期末考试", kind = TaskKind.EXAM.name,
                dueEpochMillis = at(12, 9), endEpochMillis = at(12, 11), priority = 3, location = "二教301室"
            )
        )
    }
}
