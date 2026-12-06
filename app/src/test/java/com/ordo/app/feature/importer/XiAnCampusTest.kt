package com.ordo.app.feature.importer

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XiAnCampusTest {
    @Test
    fun onlyExactCampusHostAndPortCanUseHttp() {
        assertEquals(XiAnCampus.LoginUrl, parseCampusUrl("http://jw.bxait.cn/xxgcxy/"))
        assertNull(parseCampusUrl("http://jw.bxait.cn.example.org/xxgcxy/"))
        assertNull(parseCampusUrl("http://bxait.cn/xxgcxy/"))
        assertNull(parseCampusUrl("http://jw.bxait.cn:8080/xxgcxy/"))
        assertNull(parseCampusUrl("http://user@jw.bxait.cn/xxgcxy/"))
        assertNull(parseCampusUrl("http://example.org/portal"))
        assertNotNull(parseCampusUrl("https://example.org/portal"))
        assertNull(parseHttpsUrl(XiAnCampus.LoginUrl.toString()))
    }

    @Test
    fun loginAndStudentContextUseSameOriginAndExactTimetablePath() {
        val login = XiAnCampus.LoginUrl
        val main = login.resolve("/xxgcxy_jsxsd/framework/xsMain.jsp")!!
        val timetable = XiAnCampus.timetableAt(main)
        assertFalse(XiAnCampus.isSignedIn(login))
        assertTrue(XiAnCampus.isSignedIn(main))
        assertFalse(XiAnCampus.isTimetable(main))
        assertTrue(XiAnCampus.isTimetable(timetable))
        assertFalse(XiAnCampus.isTimetable(timetable.resolve("/prefix" + XiAnCampus.TimetablePath)!!))
        assertEquals(login.origin(), timetable.origin())
    }

    @Test
    fun teachingCalendarMustMatchRequestedTermAndWeekOneMonday() {
        assertEquals(LocalDate.parse("2026-03-02"), XiAnCampus.calendarMonday(
            "2025-2026-2", "2025-2026-2", "2026年03月02",
        ))
        assertEquals(LocalDate.parse("2026-08-31"), XiAnCampus.calendarMonday(
            "2026-2027-1", "2026-2027-1", "2026年08月31日",
        ))
        assertNull(XiAnCampus.calendarMonday("2026-2027-1", "2025-2026-2", "2026年03月02"))
        assertNull(XiAnCampus.calendarMonday("2026-2027-1", "2026-2027-1", "2026年09月01"))
        assertNull(XiAnCampus.calendarMonday("2026-2027-1", "2026-2027-1", "2026年02月29"))
        assertNull(XiAnCampus.calendarMonday(null, null, "2026年03月02"))
    }
}
