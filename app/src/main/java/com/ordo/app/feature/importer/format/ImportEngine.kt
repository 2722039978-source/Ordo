package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.SectionTimeSlot
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

object EduSystemDetector {
    private val icsStart = Regex("(?im)^BEGIN:VCALENDAR\\s*$")
    private val eamsActivity = Regex("(?i)\\bnew\\s+TaskActivity\\s*\\(")
    private val legacyTable = Regex("(?i)\\bid\\s*=\\s*[\"']?Table1(?=[\\s\"'>]|$)")
    private val qiangZhiMarkup = Regex("(?i)\\b(?:kbtable|kbcontent1?)\\b")
    private val kingosoftMarkup = Regex("(?i)\\btable\\b[^>]*(?:id\\s*=\\s*[\"']?kcb(?=[\\s\"'>])|class\\s*=\\s*[^>]*\\bdatagrid\\b)")
    private val urpAction = Regex("(?i)xkaction\\.do[^\"'\\s]*actiontype=6\\b")
    private val urpMarkup = Regex("(?is)<table\\b[^>]*(?:\\bid\\s*=\\s*[\"']?(?:cwtable|user)(?=[\\s\"'>])|\\bclass\\s*=\\s*[\"']?[^>]*\\bdisplaytag\\b)")

    fun detect(raw: String, sourceHint: String? = null): ImportSourceFormat? {
        val text = raw.removePrefix("\uFEFF").trim()
        return detect(text, sourceHint, jsonDocument(text))
    }

    internal fun detect(text: String, sourceHint: String?, parsed: JsonElement?): ImportSourceFormat? {
        val hint = hint(sourceHint)
        if (icsStart.containsMatchIn(text)) return ImportSourceFormat.ICS
        if (TabularScheduleParser.looksLikeCsv(text)) return ImportSourceFormat.CSV
        if (parsed != null) {
            detectJson(parsed, hint)?.let { return it }
            return hint
        }
        if (looksLikeWakeUp(text)) return ImportSourceFormat.WAKEUP_FILE
        if (eamsActivity.containsMatchIn(text)) return ImportSourceFormat.SHUWEI
        if (text.startsWith('<')) {
            if (legacyTable.containsMatchIn(text)) return ImportSourceFormat.ZHENGFANG_LEGACY
            if (qiangZhiMarkup.containsMatchIn(text)) return ImportSourceFormat.QIANGZHI
            if (kingosoftMarkup.containsMatchIn(text)) return ImportSourceFormat.KINGOSOFT
            if (urpAction.containsMatchIn(text) || urpMarkup.containsMatchIn(text)) return ImportSourceFormat.URP
        }
        return hint
    }

    internal fun hint(raw: String?): ImportSourceFormat? {
        val value = raw.orEmpty().trim().lowercase(Locale.ROOT)
        val token = value.substringBefore('?').substringBefore('#')
        return when {
            token.endsWith(".wakeup_schedule") || value in setOf("wakeup", "wakeup_file") -> ImportSourceFormat.WAKEUP_FILE
            token.endsWith(".csv") || value in setOf("csv", "wakeup_csv", "text/csv") -> ImportSourceFormat.CSV
            token.endsWith(".xlsx") || value == "xlsx" -> ImportSourceFormat.XLSX
            token.endsWith(".ics") || value in setOf("ics_calendar", "text/calendar") -> ImportSourceFormat.ICS
            "xskbcx_cxxsgrkb" in value || "/jwglxt/kbcx/" in value -> ImportSourceFormat.ZHENGFANG_V9
            "xskbcx.aspx" in value -> ImportSourceFormat.ZHENGFANG_LEGACY
            "/jsxsd/xskb/" in value || "/xxgcxy_jsxsd/xskb/" in value || "getkbcxazc" in value -> ImportSourceFormat.QIANGZHI
            "/sys/wdkb/" in value || "xsllsykb.do" in value -> ImportSourceFormat.WISEDU
            "/eams/" in value && "coursetable" in value -> ImportSourceFormat.SHUWEI
            "ajaxstudentschedule" in value || "thissemestercurriculum" in value || urpAction.containsMatchIn(value) -> ImportSourceFormat.URP
            "kbfb_classsel_rpt.aspx" in value || "pri_stusel_rpt.aspx" in value -> ImportSourceFormat.KINGOSOFT
            value in setOf("aischedule", "aischedule_json") -> ImportSourceFormat.AISCHEDULE_JS
            value in setOf("shiguang", "shiguangschedule") -> ImportSourceFormat.SHIGUANG_JS
            value in setOf("wisedu_ehall", "qiangzhi_html", "qiangzhi_app", "shu wei eams", "shuwei_eams", "urp_new", "urp_old") -> {
                when {
                    value.startsWith("wisedu") -> ImportSourceFormat.WISEDU
                    value.startsWith("qiangzhi") -> ImportSourceFormat.QIANGZHI
                    value.startsWith("urp") -> ImportSourceFormat.URP
                    else -> ImportSourceFormat.SHUWEI
                }
            }
            else -> ImportSourceFormat.entries.firstOrNull { it.name.equals(value, true) }
        }
    }

    private fun looksLikeWakeUp(text: String): Boolean {
        val lines = text.lineSequence().filter(String::isNotBlank).take(4).map(String::trimStart).toList()
        return lines.size == 4 && lines[0].startsWith('[') && lines[1].startsWith('{') &&
            lines[2].startsWith('[') && lines[3].startsWith('[')
    }

    private fun detectJson(value: JsonElement, hint: ImportSourceFormat?): ImportSourceFormat? {
        if (EduJsonParsers.qiangZhiRows(value)?.any { item ->
                item is JsonObject && ("kcsj" in item || "kkzc" in item && "kcmc" in item)
            } == true
        ) return ImportSourceFormat.QIANGZHI
        val normalizedHint = hint?.takeIf {
            it == ImportSourceFormat.MANUAL || it == ImportSourceFormat.AI_VISION ||
                it == ImportSourceFormat.AISCHEDULE_JS || it == ImportSourceFormat.SHIGUANG_JS
        }
        if (value is JsonObject) {
            return when {
                "kbList" in value -> ImportSourceFormat.ZHENGFANG_V9
                value.obj("datas")?.let { "xskcb" in it || "xsllsykb" in it } == true ||
                    value.array("rows")?.any {
                        it is JsonObject && ("KCM" in it || "SKZC" in it || "KCMC" in it && "SKXQ" in it)
                    } == true -> ImportSourceFormat.WISEDU
                "dateList" in value || value.obj("data")?.containsKey("dateList") == true -> ImportSourceFormat.URP
                "courseInfos" in value -> normalizedHint ?: ImportSourceFormat.AISCHEDULE_JS
                "courses" in value || "exams" in value -> normalizedHint ?: ImportSourceFormat.SHIGUANG_JS
                else -> null
            }
        }
        val items = value as? JsonArray ?: return null
        return when {
            items.any { it is JsonObject && "sections" in it && "name" in it } -> normalizedHint ?: ImportSourceFormat.AISCHEDULE_JS
            items.any { it is JsonObject && "title" in it && "dayOfWeek" in it } -> normalizedHint ?: ImportSourceFormat.SHIGUANG_JS
            else -> null
        }
    }
}

private fun jsonDocument(text: String): JsonElement? =
    if (text.startsWith('{') || text.startsWith('[')) readJson(text) else null

object ImportEngine {
    private const val maxInputSize = 16 * 1024 * 1024

    fun parse(
        raw: String,
        termStartDate: LocalDate,
        sectionTimes: List<SectionTimeSlot>,
        sourceHint: String? = null,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ImportedSchedulePayload {
        require(raw.length <= maxInputSize) { "导入内容过大" }
        val original = raw.removePrefix("\uFEFF")
        val text = original.trim()
        require(text.isNotEmpty()) { "导入内容为空" }
        val parsed = jsonDocument(text)
        val source = EduSystemDetector.detect(text, sourceHint, parsed)
            ?: throw IllegalArgumentException("无法识别导入格式")
        val rows = ImportRows(source, sectionTimes, termStartDate)
        fun json(): JsonElement = parsed ?: throw IllegalArgumentException("JSON 内容无效")
        when (source) {
            ImportSourceFormat.ZHENGFANG_V9 -> EduJsonParsers.zhengFang(json(), rows)
            ImportSourceFormat.WISEDU -> EduJsonParsers.wisedu(json(), rows)
            ImportSourceFormat.URP -> if (text.startsWith('<')) EduHtmlParsers.parse(text, source, rows)
            else EduJsonParsers.urp(json(), rows)
            ImportSourceFormat.QIANGZHI -> if (text.startsWith('<')) EduHtmlParsers.parse(text, source, rows)
            else EduJsonParsers.qiangZhi(json(), rows)
            ImportSourceFormat.ZHENGFANG_LEGACY, ImportSourceFormat.KINGOSOFT -> EduHtmlParsers.parse(text, source, rows)
            ImportSourceFormat.SHUWEI -> EamsParser.parse(text, rows)
            ImportSourceFormat.AISCHEDULE_JS, ImportSourceFormat.SHIGUANG_JS,
            ImportSourceFormat.AI_VISION, ImportSourceFormat.MANUAL,
            -> EduJsonParsers.normalized(json(), rows)
            ImportSourceFormat.WAKEUP_FILE -> WakeUpScheduleParser.parse(original, rows)
            ImportSourceFormat.CSV -> TabularScheduleParser.csv(original, rows)
            ImportSourceFormat.XLSX -> throw IllegalArgumentException("请通过文件导入打开 XLSX 工作簿")
            ImportSourceFormat.ICS -> IcsCalendarCodec.parse(text, rows, zoneId)
        }
        return rows.result()
    }

    fun parseFile(
        bytes: ByteArray,
        filename: String,
        termStartDate: LocalDate,
        sectionTimes: List<SectionTimeSlot>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ImportedSchedulePayload {
        require(bytes.size <= maxInputSize) { "导入文件过大" }
        val hint = EduSystemDetector.hint(filename)
        if (hint == ImportSourceFormat.XLSX || bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()) {
            val rows = ImportRows(ImportSourceFormat.XLSX, sectionTimes, termStartDate)
            XlsxScheduleParser.parse(bytes, rows)
            return rows.result()
        }
        val text = decodeText(bytes, hint)
        return parse(text, termStartDate, sectionTimes, filename, zoneId)
    }

    private fun decodeText(bytes: ByteArray, hint: ImportSourceFormat?): String {
        val first = bytes.getOrNull(0)?.toInt()?.and(0xff)
        val second = bytes.getOrNull(1)?.toInt()?.and(0xff)
        val charset = if (hint != ImportSourceFormat.WAKEUP_FILE &&
            (first == 0xfe && second == 0xff || first == 0xff && second == 0xfe)
        ) Charsets.UTF_16 else Charsets.UTF_8
        fun decodeWith(encoding: Charset): String = encoding.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        return try {
            decodeWith(charset)
        } catch (error: CharacterCodingException) {
            if (hint == ImportSourceFormat.CSV) {
                try {
                    return decodeWith(Charset.forName("GB18030"))
                } catch (_: CharacterCodingException) {
                    throw IllegalArgumentException("CSV 文本编码无效", error)
                }
            }
            throw IllegalArgumentException("导入文件的文本编码无效", error)
        }
    }
}
