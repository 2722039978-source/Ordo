package com.ordo.app.feature.importer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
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
internal data class CampusSnapshot(val html: String, val sources: List<CampusJson>, val ready: Boolean)

internal class CampusPortal(private val context: Context) {
    private var view: WebView? = null
    private var cookies: CookieManager? = null
    private var webStorage: WebStorage? = null
    private var allowedOrigin: String? by mutableStateOf(null)
    private var navigation = 0L

    var currentUrl: HttpUrl? by mutableStateOf(null)
        private set
    var loaded: Boolean by mutableStateOf(false)
        private set
    var error: String? by mutableStateOf(null)
        private set
    var canGoBack: Boolean by mutableStateOf(false)
        private set

    val canCapture: Boolean get() = loaded && currentUrl?.origin() == allowedOrigin && error == null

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
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (parseHttpsUrl(request.url.toString()) != null) return false
                if (request.isForMainFrame) error = "已拦截非 HTTPS 跳转"
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return when (request.url.scheme?.lowercase()) {
                    "https", "blob", "data", "about" -> null
                    else -> WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), byteArrayOf().inputStream())
                }
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                navigation++
                loaded = false
                val safe = parseHttpsUrl(url)
                if (safe == null) {
                    view.stopLoading()
                    currentUrl = null
                    error = "此页面不是 HTTPS 教务页面"
                } else {
                    currentUrl = safe
                    error = null
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                val finished = parseHttpsUrl(url)
                if (finished == parseHttpsUrl(view.url.orEmpty())) {
                    currentUrl = finished
                    loaded = finished != null && error == null
                    canGoBack = view.canGoBack()
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                currentUrl = parseHttpsUrl(url)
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

    fun open(url: HttpUrl) {
        if (!url.isHttps) return
        allowedOrigin = url.origin()
        loaded = false
        error = null
        currentUrl = url
        view?.loadUrl(url.toString())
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
        val page = parseHttpsUrl(webView.url.orEmpty())
        val origin = page?.origin()?.takeIf { it == allowedOrigin && canCapture }
            ?: throw ImportInputException("请确认当前 HTTPS 课表站点")
        val epoch = navigation
        val token = UUID.randomUUID().toString().replace("-", "")
        val key = "__ordo_$token"
        val quotedKey = JsonPrimitive(key).toString()
        val quotedOrigin = JsonPrimitive(origin).toString()
        val script = withContext(Dispatchers.IO) {
            context.assets.open("importer/capture-timetable.js").bufferedReader().use { it.readText() }
        }
        fun stillOnPage(): Boolean = view === webView && epoch == navigation && canCapture &&
            parseHttpsUrl(webView.url.orEmpty()) == page

        var snapshot: CampusSnapshot? = null
        try {
            withTimeoutOrNull(6200) {
                if (!stillOnPage()) throw ImportInputException("课表页面已切换，请重新提取")
                webView.evaluate("""
                    (() => {
                        const expectedOrigin = $quotedOrigin;
                        const resultKey = $quotedKey;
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
        return snapshot?.takeIf { it.html.isNotBlank() || it.sources.isNotEmpty() }
            ?: throw ImportInputException("当前页面未找到课表，请在教务站点查询并显示个人课表后重试")
    }
}

private suspend fun WebView.evaluate(script: String): String = suspendCancellableCoroutine { result ->
    evaluateJavascript(script) { value -> if (result.isActive) result.resume(value ?: "null") }
}

internal suspend fun CampusSnapshot.parse(term: LocalDate, sections: List<SectionTimeSlot>): ImportedSchedulePayload =
    withContext(Dispatchers.Default) {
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
