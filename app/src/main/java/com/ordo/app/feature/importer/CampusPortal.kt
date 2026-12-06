package com.ordo.app.feature.importer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.feature.importer.format.ImportEngine
import com.ordo.app.feature.importer.format.ImportedSchedulePayload
import com.ordo.app.feature.importer.format.QiangzhiBlock
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun parseHttpsUrl(raw: String): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.username.isEmpty() && it.password.isEmpty()
}

internal fun HttpUrl.origin(): String = newBuilder().encodedPath("/").query(null).fragment(null).build().toString().removeSuffix("/")

@Serializable
internal data class CampusJson(val hint: String, val data: String)

@Serializable
internal data class CampusSnapshot(
    val html: String,
    val sources: List<CampusJson>,
    val ready: Boolean,
    val school: XiAnSnapshot? = null,
)

@Serializable
internal data class XiAnSnapshot(
    val term: String? = null,
    val calendarTerm: String? = null,
    val mondayTitle: String? = null,
    val selectedWeek: Int? = null,
    val termPending: Boolean = false,
    val compact: Boolean = false,
    val empty: Boolean = false,
)

internal class CampusPortal(private val context: Context) {
    private var view: WebView? = null
    private var cookies: CookieManager? = null
    private var webStorage: WebStorage? = null
    private var allowedOrigin: String? by mutableStateOf(null)
    @Volatile private var approvedHttpOrigin: String? = null
    private var navigation = 0L

    var currentUrl: HttpUrl? by mutableStateOf(null)
        private set
    var loaded: Boolean by mutableStateOf(false)
        private set
    var error: String? by mutableStateOf(null)
        private set
    var canGoBack: Boolean by mutableStateOf(false)
        private set

    private var schoolBlock: QiangzhiBlock? by mutableStateOf(null)
    val blockedMessage: String? get() = schoolBlock?.message
    val needsOriginConfirmation: Boolean get() = loaded && currentUrl?.origin() != allowedOrigin && error == null
    val canCapture: Boolean get() {
        val url = currentUrl ?: return false
        return loaded && url.origin() == allowedOrigin && error == null && schoolBlock == null &&
            (!XiAnCampus.isSchool(url) || XiAnCampus.isTimetable(url))
    }

    private fun navigableUrl(raw: String): HttpUrl? = parseCampusUrl(raw)?.takeIf {
        it.isHttps || it.origin() == approvedHttpOrigin
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun attach(webView: WebView) {
        view = webView
        WebView.setWebContentsDebuggingEnabled(false)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(webView, "ordo-campus")
            val profile = WebViewCompat.getProfile(webView)
            cookies = profile.cookieManager
            webStorage = profile.webStorage
        } else {
            cookies = CookieManager.getInstance()
            webStorage = WebStorage.getInstance()
        }
        webView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        webView.settings.apply {
            javaScriptEnabled = true // The school's login and timetable scripts run as normal web content.
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            setAllowFileAccessFromFileURLs(false)
            @Suppress("DEPRECATION")
            setAllowUniversalAccessFromFileURLs(false)
            @Suppress("DEPRECATION")
            setSaveFormData(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            cacheMode = WebSettings.LOAD_NO_CACHE
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                WebSettingsCompat.setSafeBrowsingEnabled(this, true)
            }
        }
        // All campus cookies remain inside WebView. The app never reads them.
        cookies?.setAcceptThirdPartyCookies(webView, false)
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = true
            override fun onPermissionRequest(request: PermissionRequest) { request.deny() }

            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                val page = navigableUrl(url)
                val blocked = QiangzhiBlock.fromAlert(message)
                if (blocked != null && page != null && XiAnCampus.isTimetable(page) && page.origin() == allowedOrigin &&
                    currentUrl?.let { XiAnCampus.isTimetable(it) && it.origin() == page.origin() } == true
                ) {
                    schoolBlock = blocked
                    result.confirm()
                    return true
                }
                return super.onJsAlert(view, url, message, result)
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (navigableUrl(request.url.toString()) != null) return false
                if (request.isForMainFrame) error = "已拦截未经确认的网页跳转"
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.url.scheme?.lowercase() in setOf("blob", "data", "about") ||
                    navigableUrl(request.url.toString()) != null
                ) return null
                return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), byteArrayOf().inputStream())
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                navigation++
                loaded = false
                schoolBlock = null
                val safe = navigableUrl(url)
                if (safe == null) {
                    view.stopLoading()
                    currentUrl = null
                    error = "此页面的教务地址未经确认"
                } else {
                    currentUrl = safe
                    error = null
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                val finished = navigableUrl(url)
                if (finished == navigableUrl(view.url.orEmpty())) {
                    currentUrl = finished
                    loaded = finished != null && error == null
                    canGoBack = view.canGoBack()
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                currentUrl = navigableUrl(url)
                canGoBack = view.canGoBack()
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                this@CampusPortal.error = "教务站点证书验证失败"
                loaded = false
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && this@CampusPortal.error == null) {
                    this@CampusPortal.error = "页面加载失败，请检查校园网络或 VPN"
                    loaded = false
                }
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) {
                    error = "教务站点返回 HTTP ${response.statusCode}"
                    loaded = false
                }
            }
        }
    }

    fun open(url: HttpUrl, confirmHttp: Boolean = false) {
        if (!url.isHttps) {
            if (!XiAnCampus.isSchool(url) || !confirmHttp && url.origin() != approvedHttpOrigin) return
            approvedHttpOrigin = url.origin()
        } else {
            approvedHttpOrigin = null
        }
        navigation++
        allowedOrigin = url.origin()
        loaded = false
        schoolBlock = null
        error = null
        currentUrl = url
        view?.loadUrl(url.toString())
    }

    fun openSchoolTimetable() {
        val current = currentUrl?.takeIf { loaded && XiAnCampus.isSignedIn(it) } ?: return
        open(XiAnCampus.timetableAt(current))
    }

    fun allowCurrentOrigin() {
        if (loaded && error == null) allowedOrigin = currentUrl?.origin()
    }

    fun goBack() {
        view?.takeIf(WebView::canGoBack)?.goBack()
    }

    fun release(webView: WebView) {
        if (view !== webView) return
        view = null
        navigation++
        loaded = false
        currentUrl = null
        allowedOrigin = null
        approvedHttpOrigin = null
        schoolBlock = null
        canGoBack = false
        error = null
        webView.stopLoading()
        webView.clearHistory()
        webView.clearFormData()
        webView.clearCache(true)
        webStorage?.deleteAllData()
        cookies?.let { cookies -> cookies.removeAllCookies { cookies.flush() } }
        webStorage = null
        cookies = null
        webView.destroy()
    }

    suspend fun capture(): CampusSnapshot {
        val webView = view ?: throw ImportInputException("请先在教务页面内登录并打开个人课表")
        schoolBlock?.let { throw ImportInputException(it.message) }
        val page = navigableUrl(webView.url.orEmpty())
            ?: throw ImportInputException("请确认当前教务课表站点")
        val origin = page.origin().takeIf { it == allowedOrigin && canCapture }
            ?: throw ImportInputException("请确认当前教务课表站点")
        val epoch = navigation
        val token = UUID.randomUUID().toString().replace("-", "")
        val key = "__ordo_$token"
        val quotedKey = JsonPrimitive(key).toString()
        val quotedOrigin = JsonPrimitive(origin).toString()
        val script = withContext(Dispatchers.IO) {
            context.assets.open("importer/capture-timetable.js").bufferedReader().use { it.readText() }
        }
        fun stillOnPage(): Boolean = view === webView && epoch == navigation && loaded &&
            navigableUrl(webView.url.orEmpty()) == page

        var snapshot: CampusSnapshot? = null
        try {
            withTimeoutOrNull(6200) {
                if (!stillOnPage()) throw ImportInputException("课表页面已切换，请重新提取")
                webView.evaluate("""
                    (() => {
                        const expectedOrigin = $quotedOrigin;
                        const resultKey = $quotedKey;
                        const schoolTimetable = ${XiAnCampus.isTimetable(page)};
                        const schoolCalendarPath = ${JsonPrimitive(XiAnCampus.CalendarPath)};
                        $script
                    })()
                """.trimIndent())
                while (true) {
                    if (!stillOnPage()) throw ImportInputException("课表页面已切换，请重新提取")
                    val data = webView.evaluate("""
                        (() => {
                            if (location.origin !== $quotedOrigin) return null;
                            const value = window[$quotedKey];
                            if (!value) return null;
                            const json = JSON.stringify(value);
                            return json.length <= 490000 ? json : null;
                        })()
                    """.trimIndent())
                    if (!stillOnPage()) throw ImportInputException("课表页面已切换，请重新提取")
                    val decoded = withContext(Dispatchers.Default) {
                        runCatching {
                            val content = (Json.parseToJsonElement(data) as? JsonPrimitive)?.contentOrNull
                            content?.let { Json.decodeFromString<CampusSnapshot>(it) }
                        }.getOrNull()
                    }
                    if (!stillOnPage()) throw ImportInputException("课表页面已切换，请重新提取")
                    if (decoded != null) snapshot = decoded
                    if (decoded?.ready == true) break
                    delay(160)
                }
            }
        } finally {
            if (stillOnPage()) webView.evaluateJavascript(
                "if (location.origin === $quotedOrigin) delete window[$quotedKey]", null,
            )
        }
        schoolBlock?.let { throw ImportInputException(it.message) }
        return snapshot?.takeIf { it.school != null || it.html.isNotBlank() || it.sources.isNotEmpty() }
            ?: throw ImportInputException("当前页面未找到课表，请在教务站点查询并显示个人课表后重试")
    }
}

private suspend fun WebView.evaluate(script: String): String = suspendCancellableCoroutine { result ->
    evaluateJavascript(script) { value -> if (result.isActive) result.resume(value ?: "null") }
}

internal suspend fun CampusSnapshot.parse(term: LocalDate, sections: List<SectionTimeSlot>): ImportedSchedulePayload =
    withContext(Dispatchers.Default) {
        val localSchool = school
        if (localSchool != null) {
            if (localSchool.termPending) throw ImportInputException("学期或周次已修改，请先在教务页面查询后再导入。")
            if (localSchool.empty) throw ImportInputException(QiangzhiBlock.Empty.message)
            if (html.isBlank()) throw ImportInputException("当前页面没有学生课表，请重新登录后打开学生课表。")
            val payload = try {
                ImportEngine.parse(html, term, sections, "qiangzhi_html")
            } catch (error: IllegalArgumentException) {
                throw ImportInputException(error.message ?: "暂未识别到西安工商学院课表。")
            }
            if (payload.courses.isEmpty()) {
                throw ImportInputException(payload.warnings.firstOrNull() ?: "暂未识别到课程，请核对学期、周次与放大选项。")
            }
            val code = XiAnCampus.validTerm(localSchool.term)
            val monday = XiAnCampus.calendarMonday(code, localSchool.calendarTerm, localSchool.mondayTitle)
            return@withContext payload.copy(
                tableName = "西安工商学院",
                termStartDate = monday?.toString(),
                campusTermCode = code,
                xiAnCampus = true,
                warnings = buildList {
                    if (monday == null) add("未能从所选学期的教学周历自动确认第 1 周周一。")
                    add("教务课表只提供节次。请在核对页核准作息时间。")
                    if (localSchool.compact) add("简明视图可能缺少教师和精确节次。勾选教务页面的放大选项可提取完整课表。")
                    localSchool.selectedWeek?.let { add("网页当前只显示第 ${it} 周覆盖的课程。导入全学期时，请先将网页周次切换为全部。") }
                    addAll(payload.warnings)
                },
            )
        }
        val candidates = (sources + CampusJson("", html)).mapNotNull { source ->
            if (source.data.isBlank()) return@mapNotNull null
            try {
                ImportEngine.parse(source.data, term, sections, source.hint.ifBlank { null })
                    .takeIf { it.courses.isNotEmpty() || it.exams.isNotEmpty() }
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        candidates.maxByOrNull { it.courses.size + it.exams.size }
            ?: throw ImportInputException("找到了课表区域，暂未识别到课程，可使用适配脚本、文件导入或识图")
    }
