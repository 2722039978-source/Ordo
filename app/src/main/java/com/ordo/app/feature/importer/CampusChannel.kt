package com.ordo.app.feature.importer

import android.view.MotionEvent
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.ordo.app.core.domain.SectionTimeSlot
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl

@Composable
internal fun CampusChannel(
    term: LocalDate,
    sections: List<SectionTimeSlot>,
    busy: Boolean,
    startImport: StartImport,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val portal = remember(context) { CampusPortal(context) }
    var address by remember { mutableStateOf("") }
    var opened by remember { mutableStateOf<HttpUrl?>(null) }
    var httpConfirmation by remember { mutableStateOf<HttpUrl?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showAdapters by remember { mutableStateOf(false) }
    var adapterType by remember { mutableStateOf(CampusAdapterType.AI_SCHEDULE) }
    var adapterUrl by remember { mutableStateOf("") }
    var adapterState by remember { mutableStateOf<AdapterSource?>(null) }
    var adapterLoading by remember { mutableStateOf(false) }

    fun openPortal(url: HttpUrl) {
        error = null
        val attached = opened != null
        opened = url
        if (attached) portal.open(url, confirmHttp = !url.isHttps)
    }

    fun requestOpen(url: HttpUrl) {
        if (url.isHttps) openPortal(url) else httpConfirmation = url
    }

    fun loadAdapter(load: suspend () -> AdapterSource) {
        if (adapterLoading) return
        adapterLoading = true
        error = null
        scope.launch {
            try {
                adapterState = load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: ImportInputException) {
                error = invalid.message
            } catch (_: Exception) {
                error = "无法读取适配器。请检查文件、网络和 HTTPS 地址"
            } finally {
                adapterLoading = false
            }
        }
    }

    val chooseScripts = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) loadAdapter {
            withContext(Dispatchers.IO) {
                if (uris.size > 3) throw ImportInputException("请选择最多三份脚本：Provider、Parser 和 Timer")
                val files = uris.map { uri ->
                    context.contentResolver.openInputStream(uri)?.use {
                        it.readAtMost(AdapterSources.SCRIPT_LIMIT, "适配脚本过大").decodeImportText()
                    } ?: throw ImportInputException("无法打开适配脚本")
                }
                if (files.any { it.isBlank() }) throw ImportInputException("选中的适配脚本为空")
                val name = if (uris.size == 1) context.importDisplayName(uris.first()).take(70) else "${uris.size} 份本地脚本"
                AdapterSource.Scripts(name, files)
            }
        }
    }

    if (opened == null) {
        ImportSectionTitle("校园教务入口", "在教务网页内登录后，打开个人课表。")
        OutlinedButton(
            enabled = !busy && !adapterLoading,
            onClick = {
                address = XiAnCampus.LoginUrl.toString()
                requestOpen(XiAnCampus.LoginUrl)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("西安工商学院") }
    }
    OutlinedTextField(
        value = address,
        onValueChange = { if (it.length <= 2048) address = it },
        enabled = !busy && !adapterLoading,
        label = { Text("学校教务或 WebVPN 地址") },
        placeholder = { Text("https://jw.example.edu.cn") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = !busy && !adapterLoading && address.isNotBlank(), onClick = {
            val safe = parseCampusUrl(address)
            if (safe == null) {
                error = "请输入有效的 HTTPS 教务地址，或使用西安工商学院入口。"
            } else {
                requestOpen(safe)
            }
        }) { Text(if (opened == null) "打开登录页" else "打开此地址") }
        if (opened != null) {
            TextButton(onClick = portal::goBack, enabled = portal.canGoBack && !busy) { Text("网页返回") }
            TextButton(onClick = { opened = null; error = null }, enabled = !busy) { Text("结束会话") }
        }
    }

    httpConfirmation?.let { url ->
        AlertDialog(
            onDismissRequest = { httpConfirmation = null },
            title = { Text("西安工商学院 HTTP 教务") },
            text = { Text("学校入口使用未加密的 HTTP，网络中的第三方可能读取登录信息。请在可信校园网络中继续。") },
            confirmButton = {
                TextButton(onClick = { httpConfirmation = null; openPortal(url) }) { Text("继续打开") }
            },
            dismissButton = {
                TextButton(onClick = { httpConfirmation = null }) { Text("取消") }
            },
        )
    }

    val startPage = opened
    if (startPage != null) {
        ImportMessage(portal.currentUrl?.origin() ?: "正在打开教务页面")
        portal.error?.let { ImportMessage(it, MaterialTheme.colorScheme.error) }
        portal.blockedMessage?.let { ImportMessage(it, MaterialTheme.colorScheme.error) }
        val windowHeight = LocalWindowInfo.current.containerSize.height
        val browserHeight = with(LocalDensity.current) { (windowHeight.toDp() * 0.48f).coerceIn(280.dp, 480.dp) }
        AndroidView(
            factory = { viewContext -> WebView(viewContext).also { webView ->
                webView.setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> view.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                portal.attach(webView)
                portal.open(startPage, confirmHttp = !startPage.isHttps)
            } },
            modifier = Modifier.fillMaxWidth().height(browserHeight).clip(importCardShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, importCardShape),
            onReset = null,
            onRelease = portal::release,
        )
        val current = portal.currentUrl
        val currentHost = current?.origin()
        if (portal.needsOriginConfirmation && currentHost != null) {
            OutlinedButton(onClick = portal::allowCurrentOrigin, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("确认 $currentHost 为课表站点")
            }
        }
        val school = current != null && XiAnCampus.isSchool(current)
        if (school && !XiAnCampus.isTimetable(current)) {
            if (XiAnCampus.isSignedIn(current) && portal.loaded) {
                Button(
                    onClick = portal::openSchoolTimetable,
                    enabled = !busy && !adapterLoading,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("打开学生课表") }
            }
        } else {
            if (school) ImportMessage("请选择学期，周次选全部并勾选放大，等查询完成后导入。")
            Button(
                onClick = {
                    startImport(if (school) "正在读取课表和教学周历" else "正在读取当前课表") { status ->
                        val snapshot = portal.capture()
                        status("匹配教务格式与节次")
                        snapshot.parse(term, sections)
                    }
                },
                enabled = portal.canCapture && !busy && !adapterLoading,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("提取当前课表") }
        }
    }

    error?.let { ImportMessage(it, MaterialTheme.colorScheme.error) }
    TextButton(onClick = { showAdapters = !showAdapters }, enabled = !busy && !adapterLoading) {
        Text(if (showAdapters) "收起社区适配器" else "使用社区适配器")
    }
    if (!showAdapters) return
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, importCardShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, importCardShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ImportSectionTitle("社区适配器", "在登录后的课表页运行。脚本只可读取课表快照，在隔离环境内运行。")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(adapterType == CampusAdapterType.AI_SCHEDULE, { adapterType = CampusAdapterType.AI_SCHEDULE },
                label = { Text("AISchedule") }, enabled = !busy && !adapterLoading)
            FilterChip(adapterType == CampusAdapterType.SHI_GUANG, { adapterType = CampusAdapterType.SHI_GUANG },
                label = { Text("ShiGuang") }, enabled = !busy && !adapterLoading)
        }
        OutlinedTextField(adapterUrl, { if (it.length <= 6144) adapterUrl = it },
            label = { Text("HTTPS 脚本或 YAML 索引地址") }, enabled = !busy && !adapterLoading,
            supportingText = { Text("Provider、Parser 和 Timer 可各填一行") }, maxLines = 3,
            modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { chooseScripts.launch(arrayOf("*/*")) }, enabled = !busy && !adapterLoading) {
                Text("选择本地 JS")
            }
            OutlinedButton(onClick = {
                val addresses = adapterUrl.lineSequence().filter(String::isNotBlank).map(::parseHttpsUrl).toList()
                val remote = addresses.filterNotNull()
                if (remote.size != addresses.size || remote.size !in 1..3) error = "请输入 1–3 个有效的 HTTPS 地址"
                else if (remote.size == 1) {
                    val url = remote.single()
                    if (url.pathSegments.lastOrNull()?.substringAfterLast('.')?.lowercase() in setOf("yaml", "yml")) {
                        adapterType = CampusAdapterType.SHI_GUANG
                    }
                    loadAdapter { AdapterSources.load(url) }
                } else {
                    loadAdapter {
                        val scripts = remote.flatMap { url ->
                            val script = AdapterSources.load(url) as? AdapterSource.Scripts
                                ?: throw ImportInputException("多行地址仅支持 JS 脚本。YAML 索引请单独读取")
                            script.code
                        }
                        AdapterSource.Scripts("${scripts.size} 份 HTTPS 脚本", scripts)
                    }
                }
            }, enabled = !busy && !adapterLoading && adapterUrl.isNotBlank()) {
                Text(if (adapterLoading) "读取中" else "读取地址")
            }
        }
        val ready = adapterState as? AdapterSource.Scripts
        if (ready != null) {
            ImportMessage("已选 ${ready.name}")
            Button(
                onClick = {
                    startImport("建立本地课表快照") { status ->
                        val snapshot = portal.capture()
                        status("正在运行 ${adapterType.label} 适配器")
                        runCampusAdapter(context, adapterType, ready, snapshot, term, sections)
                    }
                },
                enabled = portal.canCapture && !busy && !adapterLoading,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("运行适配器") }
        }
    }
    val adapterOptions = adapterState
    if (adapterOptions is AdapterSource.Schools) AdapterPicker(
        title = "选择学校", rows = adapterOptions.items, name = { "${it.name} · ${it.id}" },
        onDismiss = { adapterState = null },
    ) { school ->
        adapterState = null
        loadAdapter { AdapterSources.load(school.manifest) }
    }
    if (adapterOptions is AdapterSource.Choices) AdapterPicker(
        title = "选择适配脚本", rows = adapterOptions.items, name = { "${it.name} · ${it.id}" },
        onDismiss = { adapterState = null },
    ) { choice ->
        adapterState = null
        loadAdapter {
            val result = AdapterSources.load(choice.script)
            (result as? AdapterSource.Scripts)?.copy(name = choice.name) ?: result
        }
    }
}

@Composable
private fun <T> AdapterPicker(
    title: String, rows: List<T>, name: (T) -> String, onDismiss: () -> Unit, onSelect: (T) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val matches = remember(query, rows) { rows.filter { name(it).contains(query.trim(), ignoreCase = true) } }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(24.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onDismiss) { Text("取消") }
            }
            OutlinedTextField(query, { query = it.take(100) }, label = { Text("按名称查找") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            if (matches.isEmpty()) ImportMessage("没有匹配的条目")
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(matches) { row -> TextButton(onClick = { onSelect(row) }, modifier = Modifier.fillMaxWidth()) { Text(name(row)) } }
            }
        }
    }
}
