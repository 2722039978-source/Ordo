package com.ordo.app.feature.importer.format

import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

internal data class IcsProperty(
    val name: String,
    val parameters: Map<String, String>,
    val value: String,
) {
    val text: String get() = unescapeIcsText(value)
}

internal data class IcsDocument(
    val properties: List<IcsProperty>,
    val events: List<List<IcsProperty>>,
    val fixedZones: Map<String, ZoneOffset>,
)

internal fun List<IcsProperty>.firstProperty(name: String): IcsProperty? = firstOrNull { it.name == name }
internal fun List<IcsProperty>.field(name: String): String? = firstProperty(name)?.text

internal fun readIcs(raw: String): IcsDocument {
    val properties = mutableListOf<IcsProperty>()
    val events = mutableListOf<List<IcsProperty>>()
    val fixedZones = mutableMapOf<String, ZoneOffset>()
    val stack = mutableListOf<String>()
    var event: MutableList<IcsProperty>? = null
    var timezone: String? = null
    var offsets = mutableSetOf<ZoneOffset>()
    var calendarCount = 0
    for (line in unfoldIcs(raw)) {
        val property = readProperty(line)
        when (property.name) {
            "BEGIN" -> {
                val component = property.value.trim().uppercase(Locale.ROOT)
                if (stack.isEmpty()) {
                    require(component == "VCALENDAR" && calendarCount++ == 0) { "ICS 应包含一份 VCALENDAR 日历" }
                }
                if (stack == listOf("VCALENDAR")) {
                    if (component == "VEVENT") event = mutableListOf()
                    if (component == "VTIMEZONE") {
                        timezone = null
                        offsets = mutableSetOf()
                    }
                }
                stack += component
            }
            "END" -> {
                val component = property.value.trim().uppercase(Locale.ROOT)
                require(stack.lastOrNull() == component) { "ICS 的 $component 组件未正确闭合" }
                if (stack.size == 2 && component == "VEVENT") {
                    event?.let { events += it.toList() }
                    event = null
                }
                if (stack.size == 2 && component == "VTIMEZONE") {
                    val id = timezone
                    val offset = offsets.singleOrNull()
                    if (id != null && offset != null) fixedZones[id] = offset
                }
                stack.removeAt(stack.lastIndex)
            }
            else -> when {
                stack == listOf("VCALENDAR") -> properties += property
                stack.size == 2 && stack[1] == "VEVENT" -> event?.add(property)
                stack.size == 2 && stack[1] == "VTIMEZONE" && property.name == "TZID" -> timezone = property.text
                stack.size == 3 && stack[1] == "VTIMEZONE" && property.name == "TZOFFSETTO" -> {
                    runCatching { ZoneOffset.of(property.value.trim()) }.getOrNull()?.let(offsets::add)
                }
            }
        }
    }
    require(calendarCount == 1 && stack.isEmpty()) { "ICS 文件缺少完整的 VCALENDAR" }
    return IcsDocument(properties, events, fixedZones)
}

private fun unfoldIcs(raw: String): List<String> {
    val lines = mutableListOf<StringBuilder>()
    for (physicalLine in raw.lineSequence()) {
        if (physicalLine.isEmpty()) continue
        if (physicalLine.first() == ' ' || physicalLine.first() == '\t') {
            val logical = lines.lastOrNull() ?: throw IllegalArgumentException("ICS 折行缺少前一行")
            logical.append(physicalLine.drop(1))
        } else {
            lines += StringBuilder(physicalLine)
        }
    }
    return lines.map(StringBuilder::toString)
}

private fun readProperty(line: String): IcsProperty {
    var quoted = false
    val separators = mutableListOf<Int>()
    for (index in line.indices) {
        when (line[index]) {
            '"' -> quoted = !quoted
            ';' -> if (!quoted) separators += index
            ':' -> if (!quoted) {
                val points = listOf(-1) + separators + index
                val fields = points.zipWithNext { start, end -> line.substring(start + 1, end) }
                val parameters = fields.drop(1).associate { field ->
                    val equals = field.indexOf('=')
                    require(equals > 0) { "ICS 属性参数无效" }
                    field.take(equals).uppercase(Locale.ROOT) to field.drop(equals + 1).removeSurrounding("\"")
                }
                return IcsProperty(fields.first().uppercase(Locale.ROOT), parameters, line.drop(index + 1))
            }
        }
    }
    throw IllegalArgumentException("ICS 属性缺少冒号")
}

internal fun unescapeIcsText(value: String): String = buildString {
    var index = 0
    while (index < value.length) {
        val character = value[index++]
        if (character != '\\' || index == value.length) {
            append(character)
            continue
        }
        when (val escaped = value[index++]) {
            'n', 'N' -> append('\n')
            '\\', ',', ';' -> append(escaped)
            else -> append('\\').append(escaped)
        }
    }
}

internal fun escapeIcsText(value: String): String = value
    .replace("\\", "\\\\").replace("\r\n", "\n").replace('\r', '\n')
    .replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;")

internal fun foldIcsLine(line: String): String = buildString {
    var index = 0
    var column = 0
    while (index < line.length) {
        val codePoint = line.codePointAt(index)
        val width = when {
            codePoint <= 0x7f -> 1
            codePoint <= 0x7ff -> 2
            codePoint <= 0xffff -> 3
            else -> 4
        }
        if (column + width > 75) {
            append("\r\n ")
            column = 1
        }
        val characters = Character.charCount(codePoint)
        append(line, index, index + characters)
        column += width
        index += characters
    }
}

internal data class IcsTime(val value: ZonedDateTime, val isDate: Boolean)

internal val icsClockFormat: DateTimeFormatter = DateTimeFormatter
    .ofPattern("uuuuMMdd'T'HHmmss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

private val shortClock = Regex("\\d{8}T\\d{4}")
private val offsetClock = Regex("(\\d{8}T\\d{6})([+-]\\d{4})")
private val dateOnly = Regex("\\d{8}")

internal fun resolveIcsZone(id: String, custom: Map<String, ZoneOffset>): ZoneId {
    custom[id]?.let { return it }
    val value = id.trim()
    try {
        return ZoneId.of(value)
    } catch (_: DateTimeException) {
        val iana = ZoneId.getAvailableZoneIds().firstOrNull { value.endsWith("/$it") }
        if (iana != null) return ZoneId.of(iana)
        throw IllegalArgumentException("无法识别时区 $value")
    }
}

internal fun readIcsTime(property: IcsProperty, floatingZone: ZoneId, customZones: Map<String, ZoneOffset>): IcsTime {
    val raw = property.value.trim().uppercase(Locale.ROOT)
    try {
        if (property.parameters["VALUE"].equals("DATE", true) || dateOnly.matches(raw)) {
            require(dateOnly.matches(raw)) { "ICS 的 ${property.name} 日期格式无效" }
            return IcsTime(LocalDate.parse(raw, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(floatingZone), true)
        }
        if (raw.endsWith('Z')) return IcsTime(readIcsLocal(raw.dropLast(1)).atZone(ZoneOffset.UTC), false)
        val offset = offsetClock.matchEntire(raw)
        if (offset != null) return IcsTime(
            readIcsLocal(offset.groupValues[1]).atZone(ZoneOffset.of(offset.groupValues[2])), false,
        )
        val zone = property.parameters["TZID"]?.let { resolveIcsZone(it, customZones) } ?: floatingZone
        return IcsTime(readIcsLocal(raw).atZone(zone), false)
    } catch (error: DateTimeException) {
        throw IllegalArgumentException("ICS 的 ${property.name} 时间无效", error)
    }
}

private fun readIcsLocal(raw: String): LocalDateTime =
    LocalDateTime.parse(if (shortClock.matches(raw)) raw + "00" else raw, icsClockFormat)

internal data class IcsDuration(val days: Long = 0, val exact: Duration = Duration.ZERO) {
    fun end(start: ZonedDateTime): ZonedDateTime = start.plusDays(days).plus(exact)
}

private val durationPattern = Regex("\\+?P(?:(\\d+)W|(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?)")

internal fun readIcsDuration(raw: String): IcsDuration {
    val match = durationPattern.matchEntire(raw.trim().uppercase(Locale.ROOT))
        ?: throw IllegalArgumentException("ICS DURATION 格式无效")
    val fields = match.groupValues.drop(1)
    require(fields.any(String::isNotEmpty)) { "ICS DURATION 缺少持续时间" }
    val numbers = fields.map {
        if (it.isEmpty()) 0 else it.toLongOrNull()?.takeIf { value -> value in 0..31_536_000 }
            ?: throw IllegalArgumentException("ICS DURATION 超出范围")
    }
    return IcsDuration(
        days = numbers[0] * 7 + numbers[1],
        exact = Duration.ofHours(numbers[2]).plusMinutes(numbers[3]).plusSeconds(numbers[4]),
    )
}
