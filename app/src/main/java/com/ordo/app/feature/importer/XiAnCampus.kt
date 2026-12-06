package com.ordo.app.feature.importer

import java.time.DayOfWeek
import java.time.LocalDate
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object XiAnCampus {
    const val Host = "jw.bxait.cn"
    const val TimetablePath = "/xxgcxy_jsxsd/xskb/xskb_list.do"
    const val CalendarPath = "/xxgcxy_jsxsd/jxzl/jxzl_query"
    val LoginUrl = "http://$Host/xxgcxy/".toHttpUrl()
    private val termPattern = Regex("""20\d{2}-20\d{2}-[123]""")
    private val datePattern = Regex("""(20\d{2})年(0?[1-9]|1[0-2])月(0?[1-9]|[12]\d|3[01])日?""")

    fun isSchool(url: HttpUrl): Boolean =
        url.host == Host && url.port == if (url.isHttps) 443 else 80

    fun isTimetable(url: HttpUrl): Boolean = isSchool(url) && url.encodedPath == TimetablePath

    fun isSignedIn(url: HttpUrl): Boolean = isSchool(url) && url.encodedPath.startsWith("/xxgcxy_jsxsd/")

    fun timetableAt(url: HttpUrl): HttpUrl =
        url.newBuilder().encodedPath(TimetablePath).query(null).fragment(null).build()

    fun validTerm(term: String?): String? = term?.takeIf(termPattern::matches)

    fun calendarMonday(requested: String?, returned: String?, dateTitle: String?): LocalDate? {
        if (validTerm(requested) == null || requested != returned) return null
        val fields = datePattern.matchEntire(dateTitle?.trim().orEmpty())?.groupValues ?: return null
        return runCatching { LocalDate.of(fields[1].toInt(), fields[2].toInt(), fields[3].toInt()) }
            .getOrNull()?.takeIf { it.dayOfWeek == DayOfWeek.MONDAY }
    }
}

internal fun parseCampusUrl(raw: String): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
    (it.isHttps || XiAnCampus.isSchool(it)) && it.username.isEmpty() && it.password.isEmpty()
}
