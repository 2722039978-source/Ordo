package com.ordo.app.feature.importer

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import com.google.common.util.concurrent.ListenableFuture
import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.core.domain.monday
import com.ordo.app.feature.importer.format.ImportRows
import com.ordo.app.feature.importer.format.ImportSourceFormat
import com.ordo.app.feature.importer.format.ImportedCourseItem
import com.ordo.app.feature.importer.format.ImportedSchedulePayload
import com.ordo.app.feature.importer.format.MAX_SCHEDULE_WEEKS
import com.ordo.app.feature.importer.format.MAX_SECTION_NODE
import com.ordo.app.feature.importer.format.WeekExpressionParser
import com.ordo.app.feature.importer.format.continuousRuns
import com.ordo.app.feature.importer.format.parseClockMinutes
import com.ordo.app.feature.importer.format.parseDateOrNull
import com.ordo.app.feature.importer.format.parseWeekday
import com.ordo.app.feature.importer.format.validSection
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

internal enum class CampusAdapterType(val label: String, val format: ImportSourceFormat) {
    AI_SCHEDULE("AISchedule 小爱课程表", ImportSourceFormat.AISCHEDULE_JS),
    SHI_GUANG("ShiGuang 拾光课表", ImportSourceFormat.SHIGUANG_JS),
}

internal sealed interface AdapterSource {
    data class Scripts(val name: String, val code: List<String>) : AdapterSource
    data class Schools(val items: List<AdapterSchool>) : AdapterSource
    data class Choices(val items: List<AdapterChoice>) : AdapterSource
}

internal data class AdapterSchool(val id: String, val name: String, val manifest: HttpUrl)
internal data class AdapterChoice(val id: String, val name: String, val script: HttpUrl)

internal object AdapterSources {
    const val SCRIPT_LIMIT = 220_000
    private val fileComponent = Regex("[A-Za-z0-9_.-]{1,100}")
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(16, TimeUnit.SECONDS)
        .build()

    suspend fun load(url: HttpUrl): AdapterSource = runInterruptible(Dispatchers.IO) {
        val file = url.pathSegments.lastOrNull().orEmpty()
        if (!url.isHttps) throw ImportInputException("适配器地址必须使用 HTTPS")
        when {
            file.endsWith(".js", true) -> AdapterSource.Scripts(file, listOf(download(url, SCRIPT_LIMIT)))
            file.endsWith(".yaml", true) || file.endsWith(".yml", true) -> parseIndex(download(url, 380_000), url)
            else -> throw ImportInputException("请输入适配器 .js、root_index.yaml 或 adapters.yaml 的原始文件地址")
        }
    }

    private fun parseIndex(text: String, base: HttpUrl): AdapterSource {
        val options = LoaderOptions().apply {
            isAllowDuplicateKeys = false
            maxAliasesForCollections = 0
            nestingDepthLimit = 14
            codePointLimit = 380_000
        }
        val mapping = Yaml(SafeConstructor(options)).load<Any>(text) as? Map<*, *>
            ?: throw ImportInputException("适配索引缺少 YAML 对象")
        val schools = mapping["schools"] as? List<*>
        if (schools != null) {
            val choices = schools.take(2000).mapNotNull { value ->
                val school = value as? Map<*, *> ?: return@mapNotNull null
                val id = school["id"] as? String ?: return@mapNotNull null
                val name = school["name"] as? String ?: return@mapNotNull null
                val folder = (school["resource_folder"] as? String)?.takeIf(::validComponent) ?: return@mapNotNull null
                val indexPrefix = if (base.pathSegments.dropLast(1).lastOrNull() == "index") "../" else ""
                val manifest = sameOrigin(base, indexPrefix + "resources/$folder/adapters.yaml")
                    ?: return@mapNotNull null
                AdapterSchool(id.take(120), name.take(120), manifest)
            }
            if (choices.isEmpty()) throw ImportInputException("仓库索引内没有可读取的学校条目")
            return AdapterSource.Schools(choices.distinctBy(AdapterSchool::id))
        }
        val adapters = mapping["adapters"] as? List<*>
            ?: throw ImportInputException("适配索引缺少 schools 或 adapters 条目")
        val choices = adapters.take(200).mapNotNull { value ->
            val adapter = value as? Map<*, *> ?: return@mapNotNull null
            val id = adapter["adapter_id"] as? String ?: return@mapNotNull null
            val name = adapter["adapter_name"] as? String ?: return@mapNotNull null
            val relative = (adapter["asset_js_path"] as? String)?.takeIf {
                it.endsWith(".js", true) && it.split('/').all(::validComponent)
            } ?: return@mapNotNull null
            val script = sameOrigin(base, relative) ?: return@mapNotNull null
            AdapterChoice(id.take(120), name.take(120), script)
        }
        if (choices.isEmpty()) throw ImportInputException("学校配置内没有可读取的脚本")
        return AdapterSource.Choices(choices.distinctBy(AdapterChoice::id))
    }

    private fun sameOrigin(base: HttpUrl, relative: String): HttpUrl? = base.resolve(relative)
        ?.takeIf { it.isHttps && it.origin() == base.origin() && it.username.isEmpty() && it.password.isEmpty() }

    private fun validComponent(component: String): Boolean =
        component != "." && component != ".." && fileComponent.matches(component)

    private fun download(url: HttpUrl, limit: Int): String {
        val request = Request.Builder().url(url).get().build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ImportInputException("无法读取适配器文件（HTTP ${response.code}）")
            val body = response.body ?: throw ImportInputException("适配器文件为空")
            body.byteStream().readAtMost(limit, "适配器文件超过大小限制").decodeImportText().also {
                if (it.isBlank() || it.trimStart().startsWith("<!DOCTYPE html", true)) {
                    throw ImportInputException("请选择适配器的原始 JS 或 YAML 文件")
                }
            }
        }
    }
}

internal suspend fun runCampusAdapter(
    context: Context,
    type: CampusAdapterType,
    scripts: AdapterSource.Scripts,
    snapshot: CampusSnapshot,
    term: LocalDate,
    sections: List<SectionTimeSlot>,
): ImportedSchedulePayload = withContext(Dispatchers.Default) {
    if (!JavaScriptSandbox.isSupported()) throw ImportInputException("请更新 Android System WebView 以运行隔离适配器")
    val source = withContext(Dispatchers.IO) {
        context.assets.open("importer/adapter-sandbox.js").bufferedReader().use { it.readText() }
    }
    val raw = try {
        withTimeoutOrNull(9400) {
            JavaScriptSandbox.createConnectedInstanceAsync(context.applicationContext)
                .awaitResult(onDrop = JavaScriptSandbox::close).use { sandbox ->
                    if (!sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN)) {
                        throw ImportInputException("当前 WebView 缺少异步沙箱支持，请更新后重试")
                    }
                    val settings = IsolateStartupParameters()
                    if (sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
                        settings.setMaxHeapSizeBytes(32 * 1024 * 1024L)
                    }
                    if (sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
                        settings.setMaxEvaluationReturnSizeBytes(400_000)
                    }
                    sandbox.createIsolate(settings).use { isolate ->
                        val install = sandboxInput(snapshot)
                        isolate.evaluateJavaScriptAsync("$source\n$install").awaitResult()
                        for (script in scripts.code) {
                            isolate.evaluateJavaScriptAsync(script).awaitResult()
                        }
                        val finalize = if (type == CampusAdapterType.AI_SCHEDULE) aiScheduleResult else shiGuangResult
                        isolate.evaluateJavaScriptAsync(finalize).awaitResult().takeIf { it.length <= 400_000 }
                    }
                }
        } ?: throw ImportInputException("适配脚本超时或输出过大，请换用另一份脚本")
    } catch (error: CancellationException) {
        throw error
    } catch (error: ImportInputException) {
        throw error
    } catch (_: Exception) {
        throw ImportInputException("无法运行适配脚本，请检查脚本入口和数据源；适配器只可读取课表快照")
    }
    parseAdapterResult(raw, type, term, sections)
}

@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun <T> ListenableFuture<T>.awaitResult(onDrop: ((T) -> Unit)? = null): T =
    suspendCancellableCoroutine { result ->
        addListener({
            try {
                val value = get()
                result.resume(value) { _, dropped, _ -> onDrop?.invoke(dropped) }
            } catch (error: Exception) {
                result.resumeWith(Result.failure(error))
            }
        }, Executor { it.run() })
        result.invokeOnCancellation { cancel(true) }
    }

private fun sandboxInput(snapshot: CampusSnapshot): String {
    val doc = Jsoup.parse(snapshot.html)
    val byId = if (doc.getElementById("kblist_table") != null) "list" else
        if (doc.getElementById("kbgrid_table_0") != null) "grid" else null
    if (byId != null) doc.body().prependElement("div").attr("id", "shcPDF").attr("data-type", byId)
    var elements = 0
    fun serialize(node: Node, depth: Int): JsonElement? {
        if (++elements > 12500 || depth > 34) return null
        return when (node) {
            is TextNode -> JsonPrimitive(node.wholeText)
            is DataNode -> JsonPrimitive(node.wholeData)
            is Element -> buildJsonObject {
                put("t", node.normalName())
                put("a", buildJsonObject { node.attributes().forEach { put(it.key, it.value) } })
                put("c", buildJsonArray { node.childNodes().forEach { child -> serialize(child, depth + 1)?.let(::add) } })
            }
            else -> null
        }
    }
    val tree = serialize(doc.selectFirst("html") ?: doc.body(), 0) ?: throw ImportInputException("课表页面过大")
    // Keep material well below older WebView's Binder message limit.
    val html = JsonPrimitive(doc.body().html()).toString()
    val treeJson = tree.toString()
    val data = Json.encodeToString(snapshot.sources)
    if ((html.length + treeJson.length + data.length) > 290_000) {
        throw ImportInputException("课表快照超出适配器大小限制，请尝试直接提取")
    }
    return "installTimetableSnapshot($html, $treeJson, $data)"
}

private val aiScheduleResult = """
    (async () => {
        let providerRes = ordoTimetable.html;
        if (typeof scheduleHtmlProvider === 'function') providerRes = await scheduleHtmlProvider('', '', document);
        if (providerRes === 'do not continue' || typeof scheduleHtmlParser !== 'function') return '{}';
        let parserRes = await scheduleHtmlParser(providerRes);
        const timer = typeof scheduleTimer === 'function' ? await scheduleTimer({ providerRes, parserRes }) : {};
        if (typeof parserRes === 'string') parserRes = JSON.parse(parserRes);
        if (typeof timer === 'string') return JSON.stringify({ rows: parserRes, timer: JSON.parse(timer) });
        return JSON.stringify({ rows: parserRes, timer });
    })()
""".trimIndent()

private val shiGuangResult = """
    (async () => {
        if (!__ordoImports.courses.length && typeof shiguangMain === 'function') await shiguangMain();
        if (!__ordoImports.courses.length && typeof shiguangImport === 'function') await shiguangImport();
        return JSON.stringify({ rows: __ordoImports.courses, preset: __ordoImports.preset, timer: __ordoImports.config,
            comboRequested: __ordoImports.comboRequested });
    })()
""".trimIndent()

private fun parseAdapterResult(
    raw: String,
    type: CampusAdapterType,
    term: LocalDate,
    sections: List<SectionTimeSlot>,
): ImportedSchedulePayload {
    val value = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        ?: throw ImportInputException("适配器未返回课表数据")
    val rowValue = value["rows"]
    val rows = (rowValue as? JsonArray) ?: (rowValue as? JsonObject)?.let {
        (it["courseInfos"] ?: it["courses"]) as? JsonArray
    } ?: throw ImportInputException("适配器没有生成课程，请检查登录后的课表或更换适配器")
    if (rows.isEmpty() || rows.size > 400) throw ImportInputException("适配器未返回有效的课表行")
    val timer = value["timer"] as? JsonObject
    val output = ImportRows(type.format, sections, term)
    output.tableName = type.label
    val termSetting = timer.field("startSemester", "semesterStartDate")
    output.termStartDate = (parseDateOrNull(termSetting) ?: termSetting?.toLongOrNull()
        ?.takeIf { it in 946684800000L..4102444800000L }
        ?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() })?.monday()
    output.totalWeeks = timer.field("totalWeek", "totalWeeks", "semesterTotalWeeks")?.toIntOrNull()?.takeIf { it in 1..MAX_SCHEDULE_WEEKS }

    val times = value["preset"] as? JsonArray ?: timer?.get("sections") as? JsonArray
    if (!times.isNullOrEmpty()) {
        val parsed = times.mapNotNull { rawSlot ->
            val slot = rawSlot as? JsonObject ?: return@mapNotNull null
            val node = slot.field("section", "number", "node")?.toIntOrNull() ?: return@mapNotNull null
            val start = parseClockMinutes(slot.field("startTime")) ?: return@mapNotNull null
            val end = parseClockMinutes(slot.field("endTime")) ?: return@mapNotNull null
            SectionTimeSlot(node, start, end).takeIf(::validSection)
        }.sortedBy { it.node }
        if (parsed.size == times.size && parsed.distinctBy { it.node }.size == parsed.size &&
            parsed.zipWithNext().all { (left, right) -> left.endMinutes <= right.startMinutes }) {
            output.sections = parsed
        } else {
            output.warnings += "适配器提供的作息表无效，已用当前作息表解释节次"
        }
    }
    if (value.field("comboRequested") == "true") output.warnings += "组合日期作息未导入，已使用基础时间段"

    rows.forEachIndexed { index, rawRow -> output.row("脚本第 ${index + 1} 行") {
        val row = rawRow as? JsonObject ?: throw IllegalArgumentException("缺少课程对象")
        val title = row.field("name", "title", "courseName").orEmpty()
        val day = parseWeekday(row.field("day", "dayOfWeek")) ?: throw IllegalArgumentException("星期无效")
        val weekValue = row["weeks"]
        val weeks = if (weekValue is JsonArray) weekValue.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }
            else WeekExpressionParser.parse(row.field("weeks", "week", "weekExpression").orEmpty())
        val room = row.field("position", "location", "room").orEmpty()
        val teacher = row.field("teacher", "instructor").orEmpty()
        val startTime = parseClockMinutes(row.field("customStartTime"))
        val endTime = parseClockMinutes(row.field("customEndTime"))
        val ranges = if (row.field("isCustomTime") == "true" && startTime != null && endTime != null) {
            val startNode = output.effectiveSections.minByOrNull { abs(it.startMinutes - startTime) }?.node ?: 1
            val endNode = output.effectiveSections.minByOrNull { abs(it.endMinutes - endTime) }?.node ?: startNode
            listOf(startNode..maxOf(startNode, endNode))
        } else {
            val nodes = row["sections"] as? JsonArray
            if (nodes != null) continuousRuns(nodes.mapNotNull { node ->
                val section = (node as? JsonObject).field("section", "number", "node") ?: (node as? JsonPrimitive)?.contentOrNull
                section?.toIntOrNull()
            }) else {
                val start = row.field("startSection", "startNode")?.toIntOrNull() ?: throw IllegalArgumentException("缺少起始节次")
                val end = row.field("endSection", "endNode")?.toIntOrNull() ?: start
                listOf(start..end)
            }
        }
        require(ranges.isNotEmpty() && ranges.all { it.first in 1..MAX_SECTION_NODE && it.last in it.first..MAX_SECTION_NODE }) { "节次无效" }
        ranges.forEach { range -> output.add(ImportedCourseItem(
            title, day, range.first, range.last, weeks,
            shortCode = row.field("shortCode", "courseCode").orEmpty(),
            location = room, instructor = teacher, note = row.field("note", "remark").orEmpty(),
            startMinutes = startTime, endMinutes = endTime,
        )) }
    } }
    return output.result().takeIf { it.courses.isNotEmpty() }
        ?: throw ImportInputException("适配器生成的课程字段无效，请换用其他脚本")
}

private fun JsonObject?.field(vararg names: String): String? = names.firstNotNullOfOrNull {
    (this?.get(it) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
}
