package com.ordo.app.feature.importer.format

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal data class IcsOccurrence(val from: IcsTime, val duration: IcsDuration? = null)

internal object IcsRecurrence {
    private val days = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU").zip(DayOfWeek.entries).toMap()
    private val implemented = setOf("FREQ", "INTERVAL", "COUNT", "UNTIL", "BYDAY", "WKST")

    fun expand(
        base: IcsTime,
        properties: List<IcsProperty>,
        zones: Map<String, ZoneOffset>,
        windowStart: Instant,
        windowEnd: Instant,
        unboundedEnd: Instant,
    ): List<IcsOccurrence> {
        val occurrences = linkedMapOf(base.value.toInstant() to IcsOccurrence(base))
        val rule = properties.firstProperty("RRULE")
        if (rule != null) {
            generate(base, rule, zones, windowStart, windowEnd, unboundedEnd).forEach {
                occurrences[it.value.toInstant()] = IcsOccurrence(it)
            }
        }
        val zone = base.value.zone
        for (property in properties.filter { it.name == "RDATE" }) {
            for (raw in property.value.split(',')) {
                val values = raw.split('/', limit = 2)
                val from = readIcsTime(property.copy(value = values[0]), zone, zones)
                val duration = if (values.size == 1) null else if (values[1].startsWith('P') || values[1].startsWith("+P")) {
                    readIcsDuration(values[1])
                } else {
                    val end = readIcsTime(property.copy(value = values[1]), zone, zones)
                    val exact = java.time.Duration.between(from.value, end.value)
                    require(!exact.isNegative && !exact.isZero) { "ICS RDATE 的持续时间无效" }
                    IcsDuration(exact = exact)
                }
                occurrences[from.value.toInstant()] = IcsOccurrence(from, duration)
            }
        }
        for (property in properties.filter { it.name == "EXDATE" }) {
            for (raw in property.value.split(',')) {
                val excluded = readIcsTime(property.copy(value = raw), zone, zones)
                occurrences.remove(excluded.value.toInstant())
            }
        }
        return occurrences.toSortedMap().values.toList()
    }

    private fun generate(
        start: IcsTime,
        rule: IcsProperty,
        zones: Map<String, ZoneOffset>,
        windowStart: Instant,
        windowEnd: Instant,
        unboundedEnd: Instant,
    ): List<IcsTime> {
        val fields = rule.value.split(';').map { part ->
            val split = part.split('=', limit = 2)
            require(split.size == 2) { "ICS RRULE 参数无效" }
            split[0].uppercase(Locale.ROOT) to split[1].uppercase(Locale.ROOT)
        }
        val entries = fields.toMap()
        require(entries.size == fields.size && entries.keys.all { it in implemented }) { "ICS 包含无法处理的重复规则字段" }
        val weekly = when (entries["FREQ"]) {
            "WEEKLY" -> true
            "DAILY" -> false
            else -> throw IllegalArgumentException("ICS 只支持每日或每周课程重复")
        }
        val interval = positiveInteger(entries["INTERVAL"], "INTERVAL") ?: 1
        val count = positiveInteger(entries["COUNT"], "COUNT")
        val zone = start.value.zone
        val clock = start.value.toLocalTime()
        val startDate = start.value.toLocalDate()
        val origin = start.value.toInstant()
        val until = entries["UNTIL"]?.let { readIcsTime(IcsProperty("UNTIL", emptyMap(), it), zone, zones) }
        require(count == null || until == null) { "ICS RRULE 不能同时指定 COUNT 和 UNTIL" }
        val weekStart = entries["WKST"]?.let { days[it] ?: throw IllegalArgumentException("ICS WKST 星期无效") } ?: DayOfWeek.MONDAY
        val selectedDays = entries["BYDAY"]?.split(',')?.map {
            days[it] ?: throw IllegalArgumentException("ICS BYDAY 星期无效")
        }?.distinct() ?: if (weekly) listOf(startDate.dayOfWeek) else DayOfWeek.entries
        val originPeriod = if (weekly) startDate.with(TemporalAdjusters.previousOrSame(weekStart)) else startDate
        val end = if (count == null && until == null) unboundedEnd else windowEnd
        val endDate = end.atZone(zone).toLocalDate()
        val lowerDate = windowStart.atZone(zone).toLocalDate()
        val lengths = if (weekly) ChronoUnit.WEEKS else ChronoUnit.DAYS
        val offsets = selectedDays.map { Math.floorMod(it.value - weekStart.value, 7) }.sorted()
        val earliest = if (count == null) (lengths.between(originPeriod, lowerDate.minusDays(1)) / interval).coerceAtLeast(0) else 0
        var period = originPeriod.plus(earliest * interval, lengths)
        var instances = 1
        var scanned = 0
        val found = mutableListOf<IcsTime>()
        while (period <= endDate && (count == null || instances < count)) {
            require(++scanned <= 20_000) { "ICS 重复规则跨越的历史日期过多" }
            val dates = if (weekly) offsets.map { period.plusDays(it.toLong()) }
            else listOf(period).filter { it.dayOfWeek in selectedDays }
            for (date: LocalDate in dates) {
                val local = date.atTime(clock)
                if (!start.isDate && zone.rules.getValidOffsets(local).isEmpty()) continue
                val zoneTime = if (start.isDate) date.atStartOfDay(zone) else local.atZone(zone)
                val instant = zoneTime.toInstant()
                if (instant <= origin) continue
                if (until != null && if (until.isDate) date > until.value.toLocalDate() else instant > until.value.toInstant()) {
                    return found
                }
                if (instant >= end) break
                instances++
                if (instant >= windowStart) found += IcsTime(zoneTime, start.isDate)
                if (count != null && instances >= count) return found
            }
            period = period.plus(interval.toLong(), lengths)
        }
        return found
    }

    private fun positiveInteger(value: String?, label: String): Int? = value?.let {
        it.toIntOrNull()?.takeIf { number -> number > 0 } ?: throw IllegalArgumentException("ICS $label 应为正整数")
    }
}
