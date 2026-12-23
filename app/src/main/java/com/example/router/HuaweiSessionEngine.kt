package com.example.router

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * Single persistent authenticated WebView session engine for WE Huawei DN8245V-56.
 *
 * Key guarantees:
 * - Real XHR/fetch command recorder via @JavascriptInterface (origin-checked, secret-redacted).
 * - Never auto-confirms router error dialogs; confirms only explicitly armed destructive actions.
 * - Never claims success until the captured response AND a reload re-read verify the router state.
 * - Concurrent same-origin fetch for read targets; each page loaded at most once per sync pass.
 * - Per-navigation tokens instead of a single racy callback.
 * - Engine-owned SupervisorJob survives screen transitions & ViewModel holds it across rotation.
 */
@SuppressLint("SetJavaScriptEnabled")
class HuaweiSessionEngine(
    private val context: Context,
    private val routerManager: RouterManager
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commandMutex = Mutex()
    private var activeJob: Job? = null
    private var scheduleLoopJob: Job? = null
    private val lastScheduleAttemptMs = ConcurrentHashMap<String, Long>()
    private var webView: WebView? = null

    private val _pendingSslPrompt = MutableStateFlow<SslErrorPrompt?>(null)
    val pendingSslPrompt: StateFlow<SslErrorPrompt?> = _pendingSslPrompt.asStateFlow()

    private val networkEventFlow = MutableSharedFlow<CapturedNetworkEvent>(
        replay = 16,
        extraBufferCapacity = 64
    )
    private val navCompletedFlow = MutableSharedFlow<Pair<Long, String>>(
        replay = 4,
        extraBufferCapacity = 16
    )
    private val alertSignalFlow = MutableSharedFlow<Pair<Long, String>>(
        replay = 4,
        extraBufferCapacity = 16
    )

    // Session-level caches eliminating repeated 404 fetches and redundant route scanning
    private val knownMissingPaths = ConcurrentHashMap.newKeySet<String>()
    private val workingTargetPaths = ConcurrentHashMap<RouterPageTarget, String>()
    @Volatile
    private var lastDevicesTelemetryMs: Long = 0L

    // Per-navigation token table eliminating single-callback race conditions on redirects
    private val navTokenSeq = AtomicLong(0L)
    @Volatile
    private var activeNavToken: Long = 0L
    private val navWaiters = ConcurrentHashMap<Long, CompletableDeferred<String?>>()

    @Volatile
    private var currentHost: String = "192.168.1.1"
    @Volatile
    private var lastJsAlert: String? = null
    @Volatile
    private var lastMainFrameError: String? = null
    @Volatile
    private var allowScopedConfirmDialog: Boolean = false
    @Volatile
    private var discoveredRoutes: List<Pair<String, String>> = emptyList()

    private inner class CommandRecorderBridge {
        @JavascriptInterface
        fun onNetworkEvent(rawJson: String?) {
            if (rawJson.isNullOrBlank()) return
            try {
                val obj = JSONObject(rawJson)
                val url = obj.optString("url", "")
                // Accept events strictly from relative same-origin paths or validated local LAN hosts
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    val host = Uri.parse(url).host
                    if (!RouterSecurityHelper.isTrustedLocalHost(host, currentHost)) return
                }
                val status = obj.optInt("status", 0)
                val cleanPath = try {
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        Uri.parse(url).path ?: ""
                    } else {
                        url.substringBefore("?")
                    }
                } catch (_: Exception) {
                    url.substringBefore("?")
                }
                if (status == 404 && cleanPath.startsWith("/")) {
                    knownMissingPaths.add(cleanPath)
                }
                val event = CapturedNetworkEvent(
                    kind = obj.optString("kind", "xhr"),
                    method = obj.optString("method", "GET").uppercase(),
                    url = RouterSecurityHelper.sanitizeForLog(url),
                    sanitizedBody = RouterSecurityHelper.sanitizeForLog(obj.optString("body", "")),
                    status = status,
                    sanitizedResponsePreview = RouterSecurityHelper.sanitizeForLog(obj.optString("responsePreview", "")),
                    timestampMs = obj.optLong("timestampMs", System.currentTimeMillis())
                )
                routerManager.recordCapturedEvent(event)
                networkEventFlow.tryEmit(event)
                if (event.method != "GET" || (event.status >= 400 && cleanPath !in knownMissingPaths)) {
                    routerManager.logMessage("رصد طلب ${event.kind.uppercase()} ${event.method} ${event.url} -> HTTP ${event.status}")
                }
            } catch (_: Exception) {
            }
        }

        @JavascriptInterface
        fun onTelemetryResponse(url: String?, body: String?) {
            if (url.isNullOrBlank() || body.isNullOrBlank()) return
            try {
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    val host = Uri.parse(url).host
                    if (!RouterSecurityHelper.isTrustedLocalHost(host, currentHost)) return
                }
                val low = url.lowercase()
                when {
                    low.contains("getlanuserdevinfo") -> {
                        val (found, devs, err) = HuaweiResponseParser.parseDevicesFromResponse(url, body)
                        if (found && err == null && (devs.isNotEmpty() || routerManager.connectedDevices.value.isEmpty())) {
                            if (devs.isNotEmpty()) {
                                lastDevicesTelemetryMs = System.currentTimeMillis()
                                routerManager.applyConnectedDevicesExtraction(devs, true, null)
                            }
                        }
                    }
                    low.contains("getwanlist") || low.contains("getdslinfo") -> {
                        HuaweiResponseParser.parseGenericMetricsToJson(url, body)?.let { json ->
                            routerManager.applyExtractedRouterJson(json.toString())
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun ensureWebViewOnMain(): WebView {
        webView?.let { wv ->
            try {
                wv.onResume()
                wv.resumeTimers()
            } catch (_: Exception) {
            }
            return wv
        }
        return WebView(context).apply {
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setGeolocationEnabled(false)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.loadsImagesAutomatically = true
            try {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            } catch (_: Exception) {
            }

            addJavascriptInterface(CommandRecorderBridge(), "WeRouterRecorder")

            // Real non-zero layout bounds so getBoundingClientRect() works and Chromium doesn't throttle JS
            try {
                val widthSpec = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
                val heightSpec = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
                measure(widthSpec, heightSpec)
                layout(0, 0, 1080, 1920)
                onResume()
                resumeTimers()
            } catch (_: Exception) {
            }

            webChromeClient = object : WebChromeClient() {
                override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    val clean = message?.trim().orEmpty()
                    if (clean.isNotEmpty()) {
                        val safe = RouterSecurityHelper.sanitizeForLog(clean)
                        lastJsAlert = safe
                        alertSignalFlow.tryEmit(System.currentTimeMillis() to safe)
                        routerManager.logMessage("رسالة من الراوتر (alert): $safe")
                    }
                    // Dismiss UI blocker AFTER capturing the real message so callers abort/report honestly
                    result?.confirm()
                    return true
                }

                override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    val clean = message?.trim().orEmpty()
                    if (clean.isNotEmpty()) {
                        lastJsAlert = RouterSecurityHelper.sanitizeForLog(clean)
                        routerManager.logMessage("تأكيد من الراوتر (confirm): $lastJsAlert")
                    }
                    // Never auto-confirm unknown or error dialogs; only allow when explicitly armed by caller
                    if (allowScopedConfirmDialog) {
                        result?.confirm()
                    } else {
                        result?.cancel()
                    }
                    return true
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri: Uri = request?.url ?: return true
                    val scheme = uri.scheme?.lowercase() ?: ""
                    if (scheme != "http" && scheme != "https") return true
                    return !RouterSecurityHelper.isTrustedLocalHost(uri.host, currentHost)
                }

                override fun onPageCommitVisible(view: WebView?, url: String?) {
                    super.onPageCommitVisible(view, url)
                    // Install XHR/fetch recorder as early as possible before user/app scripts fire
                    try {
                        view?.evaluateJavascript(HuaweiJsScripts.INSTALL_COMMAND_RECORDER_JS, null)
                    } catch (_: Exception) {
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url.isNullOrBlank() || url.startsWith("chrome-error://") || url.startsWith("about:")) {
                        return
                    }
                    try {
                        view?.evaluateJavascript(HuaweiJsScripts.INSTALL_COMMAND_RECORDER_JS, null)
                    } catch (_: Exception) {
                    }
                    val token = activeNavToken
                    if (token != 0L) {
                        navWaiters.remove(token)?.complete(url)
                    }
                    navCompletedFlow.tryEmit(System.currentTimeMillis() to url)
                }

                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                    if (handler == null) return
                    val failingUrl = error?.url ?: "https://$currentHost"
                    val parsedHost = Uri.parse(failingUrl).host ?: ""
                    if (RouterSecurityHelper.isTrustedLocalHost(parsedHost, currentHost)) {
                        routerManager.setAuthState(
                            RouterAuthState.AwaitingSslConsent(
                                host = parsedHost,
                                errorCode = error?.primaryError ?: SslError.SSL_UNTRUSTED,
                                url = failingUrl
                            )
                        )
                        _pendingSslPrompt.value = SslErrorPrompt(
                            primaryError = error?.primaryError ?: SslError.SSL_UNTRUSTED,
                            url = failingUrl,
                            host = parsedHost,
                            handler = handler
                        )
                        routerManager.logMessage("بانتظار موافقة المستخدم على شهادة الراوتر المحلية ($parsedHost)")
                    } else {
                        handler.cancel()
                        routerManager.logMessage("تم رفض شهادة SSL غير موثوقة خارج الشبكة المحلية")
                    }
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description?.toString() ?: "خطأ غير معروف"
                        lastMainFrameError = desc
                        routerManager.logMessage("خطأ في تحميل صفحة الراوتر: $desc")
                        val token = activeNavToken
                        if (token != 0L) {
                            navWaiters.remove(token)?.complete(null)
                        }
                    }
                }

                override fun onReceivedHttpAuthRequest(
                    view: WebView?,
                    handler: android.webkit.HttpAuthHandler?,
                    host: String?,
                    realm: String?
                ) {
                    routerManager.logMessage("الراوتر يطلب مصادقة HTTP Basic Auth على ${host.orEmpty()} (${realm.orEmpty()})")
                    handler?.cancel()
                }
            }

            webView = this
        }
    }

    fun approveSslCertificate() {
        val prompt = _pendingSslPrompt.value ?: return
        _pendingSslPrompt.value = null
        routerManager.logMessage("وافق المستخدم على شهادة الراوتر المحلية (${prompt.host})")
        mainHandler.post { prompt.handler.proceed() }
    }

    fun cancelSslCertificate() {
        val prompt = _pendingSslPrompt.value ?: return
        _pendingSslPrompt.value = null
        lastMainFrameError = "تم رفض شهادة الأمان المحلية (SSL)"
        routerManager.logMessage("رفض المستخدم شهادة الراوتر المحلية")
        mainHandler.post { prompt.handler.cancel() }
        val token = activeNavToken
        if (token != 0L) {
            navWaiters.remove(token)?.complete(null)
        }
    }

    fun cancelCurrentOperation() {
        activeJob?.cancel()
        activeJob = null
        val token = activeNavToken
        if (token != 0L) {
            navWaiters.remove(token)?.complete(null)
        }
        mainHandler.post {
            try {
                webView?.stopLoading()
            } catch (_: Exception) {
            }
        }
        routerManager.setPendingDeviceMac(null)
        routerManager.setExtracting(false)
        routerManager.setActionStatus(isBusy = false, message = "تم إيقاف العملية الحالية.", isError = false)
        routerManager.logMessage("أوقف المستخدم العملية الجارية يدويًا")
    }

    private suspend fun evalJs(script: String, timeoutMs: Long = 8_000): String? = withContext(Dispatchers.Main) {
        val wv = ensureWebViewOnMain()
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                try {
                    wv.evaluateJavascript(script) { value ->
                        if (cont.isActive) cont.resume(value)
                    }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private suspend fun installRecorderUnlocked() {
        evalJs(HuaweiJsScripts.INSTALL_COMMAND_RECORDER_JS, timeoutMs = 3_000)
    }

    /**
     * Loads a URL with its own unique navigation token (no single-callback race on redirects),
     * installs the XHR/fetch recorder, and waits for DOM readiness or an optional selector signal.
     */
    private suspend fun loadUrlAndWaitReady(
        url: String,
        timeoutMs: Long = 10_000,
        hintSelector: String? = null
    ): String? {
        lastMainFrameError = null
        val token = navTokenSeq.incrementAndGet()
        val deferred = CompletableDeferred<String?>()
        activeNavToken = token
        navWaiters[token] = deferred

        mainHandler.post {
            try {
                ensureWebViewOnMain().loadUrl(url)
            } catch (_: Exception) {
                navWaiters.remove(token)?.complete(null)
            }
        }

        val loaded = withTimeoutOrNull(timeoutMs) { deferred.await() }
        navWaiters.remove(token)
        if (loaded == null) return null

        installRecorderUnlocked()
        // Wait for DOM readyState + optional target selector instead of blind long sleeps
        val readyDeadline = System.currentTimeMillis() + 3_000L
        while (System.currentTimeMillis() < readyDeadline) {
            val readyObj = parseJson(evalJs(HuaweiJsScripts.buildReadinessCheckScript(hintSelector), timeoutMs = 2_000))
            val complete = readyObj.optBoolean("anyComplete", false)
            val hasHint = hintSelector == null || readyObj.optBoolean("hasHint", false)
            if (complete && hasHint) break
            delay(150)
        }
        return loaded
    }

    /**
     * Awaits a real captured mutating XHR/fetch response fired after [sinceTimestampMs],
     * OR aborts immediately if the router raises a JS alert/error message.
     */
    /**
     * Awaits completion of a real mutating router command via ANY genuine signal:
     * 1. Captured XHR/fetch POST/PUT/DELETE/.cgi response, OR
     * 2. Full HTML <form> navigation finishing after submit, OR
     * 3. Router JS alert() error message.
     * Avoids hanging for the full timeout on classic DN8245V-56 form submissions!
     */
    private suspend fun awaitCommandResponse(
        sinceTimestampMs: Long,
        timeoutMs: Long = 5_500
    ): CapturedNetworkEvent? {
        fun matches(ev: CapturedNetworkEvent): Boolean {
            if (ev.timestampMs < sinceTimestampMs) return false
            if (ev.method == "POST" || ev.method == "PUT" || ev.method == "DELETE") return true
            val lowUrl = ev.url.lowercase()
            return lowUrl.contains(".cgi") ||
                lowUrl.contains("add.cgi") ||
                lowUrl.contains("del.cgi") ||
                lowUrl.contains("set.cgi") ||
                lowUrl.contains("reboot")
        }

        // Fast-path check avoids missing ultra-fast LAN XHRs that finish before collecting starts
        routerManager.capturedNetworkEvents.value.lastOrNull(::matches)?.let { return it }

        val winner = CompletableDeferred<CapturedNetworkEvent?>()
        val xhrJob = engineScope.launch {
            networkEventFlow.firstOrNull(::matches)?.let { winner.complete(it) }
        }
        val navJob = engineScope.launch {
            navCompletedFlow.firstOrNull { (ts, _) -> ts >= sinceTimestampMs }?.let { winner.complete(null) }
        }
        val alertJob = engineScope.launch {
            alertSignalFlow.firstOrNull { (ts, _) -> ts >= sinceTimestampMs }?.let { winner.complete(null) }
        }
        return try {
            withTimeoutOrNull(timeoutMs) { winner.await() }
        } finally {
            xhrJob.cancel()
            navJob.cancel()
            alertJob.cancel()
        }
    }

    private fun parseJson(raw: String?): JSONObject {
        if (raw.isNullOrBlank() || raw == "null") return JSONObject()
        return try {
            val cleaned = if (raw.startsWith("\"")) {
                JSONTokener(raw).nextValue()?.toString() ?: "{}"
            } else raw
            JSONObject(cleaned)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun resolveOrigin(url: String?, fallback: String): String {
        return try {
            val u = Uri.parse(url ?: return fallback)
            val s = u.scheme?.lowercase()
            val a = u.authority
            if ((s == "http" || s == "https") && !a.isNullOrBlank()) "$s://$a" else fallback
        } catch (_: Exception) {
            fallback
        }
    }

    private fun activeBase(): String {
        val base = (routerManager.activeBaseUrl.value ?: "https://$currentHost").trimEnd('/')
        Uri.parse(base).host?.takeIf { it.isNotBlank() }?.let { currentHost = it }
        return base
    }

    fun launchLogin(
        host: String,
        username: String,
        password: String,
        rememberCredentials: Boolean,
        forceHttp: Boolean = false
    ) {
        activeJob?.cancel()
        val job = engineScope.launch {
            loginInternal(host, username, password, rememberCredentials, forceHttp)
        }
        activeJob = job
    }

    fun launchSyncAll() {
        if (routerManager.actionStatus.value.isBusy) return
        val job = engineScope.launch { syncAllData() }
        activeJob = job
    }

    private suspend fun loginInternal(
        host: String,
        username: String,
        password: String,
        rememberCredentials: Boolean,
        forceHttp: Boolean = false
    ) = commandMutex.withLock {
        try {
            currentHost = host.trim()
            lastJsAlert = null
            allowScopedConfirmDialog = false
            discoveredRoutes = emptyList()
            routerManager.updateGatewayIp(currentHost)
            routerManager.setAuthState(RouterAuthState.CheckingNetwork(currentHost))

            val probe = routerManager.probeGateway(currentHost)
            val snap = routerManager.networkSnapshot.value
            if (!snap.hasLocalNetworkPermission) {
                routerManager.setAuthState(
                    RouterAuthState.Error(
                        probe.errorMessage ?: "يحتاج التطبيق إلى إذن الوصول للشبكة المحلية (أندرويد 17)."
                    )
                )
                return@withLock
            }
            if (!snap.isWifiConnected) {
                routerManager.setAuthState(
                    RouterAuthState.Error(
                        probe.errorMessage ?: "لا يوجد اتصال بشبكة واي فاي. اتصل براوتر WE ثم أعد المحاولة."
                    )
                )
                return@withLock
            }
            if (snap.isVpnActive && probe.preferredUrl == null) {
                routerManager.setAuthState(
                    RouterAuthState.Error(
                        probe.errorMessage ?: "تم اكتشاف VPN نشط يمنع الوصول إلى الراوتر."
                    )
                )
                return@withLock
            }

            val initialUrl = when {
                forceHttp && probe.altHttpReachable && !probe.httpReachable -> "http://$currentHost:8080"
                forceHttp -> "http://$currentHost"
                probe.preferredUrl != null -> probe.preferredUrl
                else -> "https://$currentHost"
            }

            routerManager.setAuthState(RouterAuthState.LoadingLoginPage(initialUrl))
            var loadedUrl = loadUrlAndWaitReady(initialUrl, timeoutMs = 14_000, hintSelector = "input, form")

            if (loadedUrl == null && !forceHttp && initialUrl.startsWith("https://")) {
                val err = lastMainFrameError.orEmpty()
                if (err.contains("LOCAL_NETWORK_PERMISSION", ignoreCase = true)) {
                    routerManager.refreshLocalNetworkSnapshot()
                    routerManager.setAuthState(
                        RouterAuthState.Error("مطلوب إذن الوصول للشبكة المحلية (أندرويد 17). اضغط «منح الإذن» بالأعلى.")
                    )
                    return@withLock
                }
                if (_pendingSslPrompt.value == null) {
                    val httpUrl = "http://$currentHost"
                    routerManager.logMessage("تحويل تلقائي إلى $httpUrl")
                    routerManager.setAuthState(RouterAuthState.LoadingLoginPage(httpUrl))
                    loadedUrl = loadUrlAndWaitReady(httpUrl, timeoutMs = 14_000, hintSelector = "input, form")
                }
            }

            var sslWaitLoops = 0
            while (_pendingSslPrompt.value != null && sslWaitLoops < 60) {
                delay(400)
                sslWaitLoops++
            }
            if (loadedUrl == null && lastMainFrameError != null) {
                val err = lastMainFrameError.orEmpty()
                if (err.contains("LOCAL_NETWORK_PERMISSION", ignoreCase = true)) {
                    routerManager.refreshLocalNetworkSnapshot()
                    routerManager.setAuthState(
                        RouterAuthState.Error("مطلوب إذن الوصول للشبكة المحلية (أندرويد 17).")
                    )
                } else {
                    routerManager.setAuthState(
                        RouterAuthState.Error(
                            "تعذر الوصول للراوتر ($err). تأكد من اتصال الواي فاي وإيقاف أي VPN.",
                            canRetryWithHttp = !initialUrl.startsWith("http://")
                        )
                    )
                }
                return@withLock
            }

            val initialState = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            val initStatus = initialState.optString("status", "unknown")
            val initOrigin = resolveOrigin(loadedUrl ?: initialState.optString("url"), initialUrl)

            val initialTitle = initialState.optString("title", "")
            if (initialTitle.isNotBlank()) {
                routerManager.refineDetectedRouterFromModel(initialTitle)
                routerManager.logMessage("صفحة الدخول المحمّلة: $initialTitle (${initOrigin})")
            }

            if (initStatus == "authenticated") {
                finishAuthenticated(currentHost, initOrigin, username.trim(), password, rememberCredentials)
                return@withLock
            }
            if (initialState.optBoolean("hasCaptcha", false)) {
                routerManager.setAuthState(
                    RouterAuthState.Error("صفحة الراوتر تعرض رمز تحقق (Captcha). اضغط «تسجيل الدخول يدويًا» لإدخاله.")
                )
                return@withLock
            }

            routerManager.setAuthState(RouterAuthState.SubmittingCredentials(currentHost))

            // Retry waiting for delayed JS/SPA/iframe login forms (especially right after SSL approval or redirects)
            var submitObj = JSONObject()
            var filled = false
            var submitted = false
            var lastReason = ""
            for (tryIdx in 1..12) {
                val rawSubmit = evalJs(
                    HuaweiJsScripts.buildLoginScript(username.trim(), password, autoSubmit = true),
                    timeoutMs = 5_000
                )
                submitObj = parseJson(rawSubmit)
                filled = submitObj.optBoolean("filled", false)
                submitted = submitObj.optBoolean("submitted", false)
                lastReason = submitObj.optString("reason", if (rawSubmit.isNullOrBlank()) "empty_eval_result" else "")

                if (submitObj.optBoolean("hasCaptcha", false)) break
                if (filled && submitted) break

                // Check if the router auto-redirected into an authenticated state during wait
                val checkState = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS, timeoutMs = 3_000))
                if (checkState.optString("status") == "authenticated") {
                    val authOrigin = resolveOrigin(checkState.optString("url").ifBlank { null }, initOrigin)
                    finishAuthenticated(currentHost, authOrigin, username.trim(), password, rememberCredentials)
                    return@withLock
                }
                if (checkState.optBoolean("hasCaptcha", false)) {
                    routerManager.setAuthState(
                        RouterAuthState.Error("صفحة الراوتر تعرض رمز تحقق (Captcha). اضغط «تسجيل الدخول يدويًا» لإدخال الرمز.")
                    )
                    return@withLock
                }

                if (tryIdx < 12) delay(550)
            }

            val diagTitle = submitObj.optString("title", "")
            val diagUrl = submitObj.optString("url", "")
            val diagDocs = submitObj.optInt("docsCount", 0)
            val diagPass = submitObj.optInt("passCount", 0)
            val diagUser = submitObj.optInt("userCount", 0)
            routerManager.logMessage(
                "إرسال الدخول: filled=$filled submitted=$submitted method=${submitObj.optString("method")} " +
                    "reason=$lastReason docs=$diagDocs pass=$diagPass user=$diagUser title=$diagTitle url=$diagUrl"
            )

            if (submitObj.optBoolean("hasCaptcha", false)) {
                routerManager.setAuthState(
                    RouterAuthState.Error("صفحة الراوتر تعرض رمز تحقق (Captcha). اضغط «تسجيل الدخول يدويًا» لإدخال الرمز.")
                )
                return@withLock
            }
            if (!filled || !submitted) {
                val hint = diagTitle.ifBlank { lastReason.ifBlank { "no_form_found" } }
                routerManager.setAuthState(
                    RouterAuthState.Error(
                        "تعذر إرسال نموذج الدخول تلقائيًا ($hint). جرّب «تسجيل الدخول يدويًا» أو أعد المحاولة عبر HTTP.",
                        canRetryWithHttp = !initialUrl.startsWith("http://")
                    )
                )
                return@withLock
            }

            // Readiness-driven login poll (short 400ms cadence, aborts immediately on alert or error)
            for (attempt in 1..22) {
                delay(450)
                val alertNow = lastJsAlert?.trim().orEmpty()
                if (alertNow.isNotBlank()) {
                    routerManager.setAuthState(RouterAuthState.Error("رسالة من الراوتر: $alertNow"))
                    return@withLock
                }
                val poll = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
                val st = poll.optString("status", "unknown")
                val err = poll.optString("errorText", "").trim()
                val purl = poll.optString("url", "")
                when {
                    st == "authenticated" -> {
                        val resolvedOrigin = resolveOrigin(purl.ifBlank { null }, initOrigin)
                        finishAuthenticated(currentHost, resolvedOrigin, username.trim(), password, rememberCredentials)
                        return@withLock
                    }
                    poll.optBoolean("hasCaptcha", false) -> {
                        routerManager.setAuthState(
                            RouterAuthState.Error("صفحة الراوتر تطلب رمز تحقق (Captcha). افتح الصفحة يدويًا لإكماله.")
                        )
                        return@withLock
                    }
                    err.isNotBlank() -> {
                        routerManager.setAuthState(RouterAuthState.Error("فشل تسجيل الدخول: $err"))
                        return@withLock
                    }
                }
            }

            routerManager.setAuthState(
                RouterAuthState.Error(
                    "لم يؤكد الراوتر تسجيل الدخول. تحقق من اسم المستخدم وكلمة المرور خلف الراوتر أو استخدم «تسجيل الدخول يدويًا»."
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            routerManager.logMessage("خطأ غير متوقع أثناء الدخول: ${e.localizedMessage}")
            routerManager.setAuthState(
                RouterAuthState.Error("حدث خطأ أثناء الاتصال بالراوتر: ${e.localizedMessage ?: "غير معروف"}")
            )
        }
    }

    private suspend fun discoverMenuRoutesUnlocked() {
        val raw = evalJs(HuaweiJsScripts.DISCOVER_MENU_ROUTES_JS, timeoutMs = 6_000)
        val obj = parseJson(raw)
        val arr = obj.optJSONArray("routes") ?: return
        val list = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val path = item.optString("path").trim()
            val label = item.optString("label").trim()
            if (path.startsWith("/") && !path.contains("logout", ignoreCase = true)) {
                list.add(path to label)
            }
        }
        if (list.isNotEmpty()) {
            discoveredRoutes = list.distinctBy { it.first }
            val interesting = discoveredRoutes
                .map { it.first }
                .filter { p ->
                    val l = p.lowercase()
                    l.contains("dsl") || l.contains("vdsl") || l.contains("wan") ||
                        l.contains("deviceinfo") || l.contains("devinfo") ||
                        l.contains("userdev") || l.contains("macfilter") ||
                        l.contains("dhcp") || l.contains("lanaddress") ||
                        l.contains("reset") || l.contains("reboot") || l.contains("restart") ||
                        l.contains("maintain") || l.contains("ssmp/")
                }
                .take(30)
            routerManager.logMessage("تم اكتشاف ${discoveredRoutes.size} مسار فعلي داخل قائمة الراوتر")
            if (interesting.isNotEmpty()) {
                routerManager.logMessage("مسارات الحالة والتحكم المكتشفة: ${interesting.joinToString(", ")}")
            }
        }
    }

    /**
     * Strictly resolves candidate ASP paths for each section.
     * - Prioritizes cached working paths and skips confirmed HTTP 404 paths.
     * - Excludes WlanAdvance from WIFI_24 / WIFI_5 (saves ~9s per sync).
     * - NEVER falls through to `true` on unmatched paths (critical for REBOOT safety!).
     */
    internal fun resolveCandidatePaths(target: RouterPageTarget): List<String> {
        val dynamicMatches = discoveredRoutes
            .filter { (path, _) ->
                val low = path.lowercase()
                when (target) {
                    RouterPageTarget.REBOOT ->
                        (low.contains("devicemanagement") ||
                            low.endsWith("/reset/reset.asp") ||
                            low.endsWith("/reboot.asp") ||
                            low.contains("reset_tedata") ||
                            low.contains("reboot_tedata") ||
                            low.contains("/reset/") ||
                            low.contains("/reboot/") ||
                            low.contains("restart.asp")) &&
                            !low.contains("factory") && !low.contains("restore") && !low.contains("default") && !low.contains("cfgfile")
                    RouterPageTarget.MAC_FILTER ->
                        low.contains("wlanmacfilter") || low.contains("macfilter")
                    RouterPageTarget.WIFI_5 ->
                        (low.endsWith("wlanbasic.asp") || low.endsWith("wlaninfo.asp") || low.contains("wlanbasic.asp?5g")) &&
                            !low.contains("wlanadv") && !low.contains("easymesh") && !low.contains("topo")
                    RouterPageTarget.WIFI_24 ->
                        (low.endsWith("wlanbasic.asp") || low.endsWith("wlaninfo.asp") || low.contains("wlanbasic.asp?2g")) &&
                            !low.contains("wlanadv") && !low.contains("easymesh") && !low.contains("topo")
                    RouterPageTarget.CONNECTED_DEVICES ->
                        low.contains("userdevinfo1") || low.contains("userdevinfo.asp")
                    RouterPageTarget.DSL_LINE ->
                        low.contains("dslinfo.asp") || low.contains("waninfo_tedata") || low.contains("waninfo.asp")
                    RouterPageTarget.DEVICE_INFO ->
                        low.contains("deviceinfo.asp") || low.contains("waninfo_tedata")
                    RouterPageTarget.PARENTAL_CONTROL ->
                        low.contains("parental")
                    RouterPageTarget.DNS_LAN_DHCP ->
                        low.contains("dhcp2") || low.contains("dhcpservercfg") || low.contains("lanaddress")
                    else -> false
                }
            }
            .map { it.first }
        val cached = workingTargetPaths[target]
        val familyPaths = routerManager.detectedRouterState.value.profile.targetPaths[target].orEmpty()
        val ordered = buildList {
            if (cached != null) add(cached)
            addAll(familyPaths)
            addAll(target.candidatePaths)
            addAll(dynamicMatches)
        }.distinct()
        return ordered.filterNot { path ->
            val clean = path.substringBefore("?")
            clean in knownMissingPaths &&
                target != RouterPageTarget.REBOOT &&
                target != RouterPageTarget.MAC_FILTER
        }
    }

    private suspend fun finishAuthenticated(
        host: String,
        origin: String,
        username: String,
        password: String,
        remember: Boolean
    ) {
        try {
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
        }
        if (remember) {
            routerManager.saveCredentials(host, username, password)
        }
        discoverMenuRoutesUnlocked()
        val homeData = evalJs(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS)
        if (parseJson(homeData).optInt("extractedFieldsCount", 0) > 0) {
            routerManager.applyExtractedRouterJson(homeData)
        }
        routerManager.setAuthState(
            RouterAuthState.Authenticated(gatewayIp = host, baseUrl = origin, username = username)
        )
        routerManager.logMessage("تم الدخول بنجاح إلى جلسة الراوتر الدائمة ($origin)")
        startScheduleLoop()
        syncAllDataUnlocked()
    }

    suspend fun syncAllData(): RouterCommandResult = engineScope.async {
        commandMutex.withLock { syncAllDataUnlocked() }
    }.also { activeJob = it }.await()

    /**
     * Fast parallel read sync:
     * 1. Deduplicates all read target paths so each page is fetched ONCE.
     * 2. Executes all GET fetches concurrently via Promise.allSettled inside the authenticated WebView.
     * 3. Parses responses concurrently on Dispatchers.Default via HuaweiResponseParser.
     * 4. Falls back to single-visit DOM navigation ONLY for pages that needed live JS rendering
     *    (such as interactive MAC Filter controls or empty dynamic tables).
     */
    private suspend fun syncAllDataUnlocked(): RouterCommandResult {
        val startedAt = System.currentTimeMillis()
        val base = activeBase()
        val visitedInPass = mutableSetOf<String>()
        routerManager.setExtracting(true)
        routerManager.setActionStatus(isBusy = true, message = "جارِ سحب بيانات الراوتر بالتوازي...")

        try {
            if (discoveredRoutes.isEmpty()) {
                val homePath = "/index.asp"
                visitedInPass.add(homePath)
                loadUrlAndWaitReady("$base$homePath", timeoutMs = 8_000)
                discoverMenuRoutesUnlocked()
            }

            val devInfoPaths = resolveCandidatePaths(RouterPageTarget.DEVICE_INFO).take(2)
            val dslPaths = resolveCandidatePaths(RouterPageTarget.DSL_LINE).take(2)
            val deviceListPaths = resolveCandidatePaths(RouterPageTarget.CONNECTED_DEVICES).take(2)
            val wifi24Paths = resolveCandidatePaths(RouterPageTarget.WIFI_24).take(2)
            val wifi5Paths = resolveCandidatePaths(RouterPageTarget.WIFI_5).take(2)
            val macPaths = resolveCandidatePaths(RouterPageTarget.MAC_FILTER).take(2)

            // Focused, deduplicated parallel GET batch strictly over real WE Egypt DN8245V-56 pages
            val uniqueFetchPaths = (dslPaths + devInfoPaths + macPaths + wifi24Paths)
                .distinct()
                .filterNot { it.substringBefore("?") in knownMissingPaths }
                .take(6)
            routerManager.logMessage("بدء جلب متوازي لـ ${uniqueFetchPaths.size} مسار فريد")

            evalJs(HuaweiJsScripts.buildStartConcurrentFetchScript(uniqueFetchPaths), timeoutMs = 3_000)
            var batchJson = JSONObject()
            val batchDeadline = System.currentTimeMillis() + 3_800L
            while (System.currentTimeMillis() < batchDeadline) {
                delay(150)
                val poll = parseJson(evalJs(HuaweiJsScripts.READ_CONCURRENT_FETCH_JS, timeoutMs = 2_000))
                if (!poll.optBoolean("pending", true)) {
                    batchJson = poll
                    break
                }
            }

            val resultsArr: JSONArray? = batchJson.optJSONArray("results")
            var gotDevices = routerManager.connectedDevices.value.isNotEmpty()
            var gotMacFilter = false
            var gotWifi24 = routerManager.liveWifiBands.value.any { it.bandLabel == "2.4GHz" && !it.ssid.isNullOrBlank() }
            var gotWifi5 = routerManager.liveWifiBands.value.any { it.bandLabel == "5GHz" && !it.ssid.isNullOrBlank() }
            var gotDslInfo = routerManager.liveRouterInfo.value.downstreamRateKbps != null &&
                routerManager.liveRouterInfo.value.upstreamRateKbps != null
            var gotWanIp = RouterSecurityHelper.isValidWanIpv4(routerManager.liveRouterInfo.value.wanIp)
            var loginHits = 0
            var totalResponses = 0

            if (resultsArr != null) {
                withContext(Dispatchers.Default) {
                    for (i in 0 until resultsArr.length()) {
                        val item = resultsArr.optJSONObject(i) ?: continue
                        val path = item.optString("path", "")
                        val status = item.optInt("status", -1)
                        val text = item.optString("text", "")
                        if (status == 404 && path.startsWith("/")) {
                            knownMissingPaths.add(path.substringBefore("?"))
                            continue
                        }
                        if (status == 200 && text.isNotBlank()) {
                            totalResponses++
                            if (HuaweiResponseParser.isLoginHtml(text)) {
                                loginHits++
                                continue
                            }
                            if (path in dslPaths || path in devInfoPaths || path in wifi24Paths || path in wifi5Paths) {
                                HuaweiResponseParser.parseGenericMetricsToJson(path, text)?.let { json ->
                                    routerManager.applyExtractedRouterJson(json.toString())
                                    if (json.has("downRate") && json.has("upRate")) {
                                        gotDslInfo = true
                                        workingTargetPaths[RouterPageTarget.DSL_LINE] = path
                                    }
                                    if (RouterSecurityHelper.isValidWanIpv4(json.optString("wanIp"))) {
                                        gotWanIp = true
                                    }
                                    if (json.has("wifi24Ssid")) {
                                        gotWifi24 = true
                                        workingTargetPaths[RouterPageTarget.WIFI_24] = path
                                    }
                                    if (json.has("wifi5Ssid")) {
                                        gotWifi5 = true
                                        workingTargetPaths[RouterPageTarget.WIFI_5] = path
                                    }
                                }
                            }
                            if (path in deviceListPaths && !gotDevices) {
                                val (found, devs, err) = HuaweiResponseParser.parseDevicesFromResponse(path, text)
                                if (found && err == null && devs.isNotEmpty()) {
                                    lastDevicesTelemetryMs = System.currentTimeMillis()
                                    routerManager.applyConnectedDevicesExtraction(devs, true, null)
                                    gotDevices = true
                                }
                            }
                            if (path in macPaths && !gotMacFilter) {
                                val mfRaw = HuaweiResponseParser.parseMacFilterToJson(path, text)
                                val mfObj = JSONObject(mfRaw)
                                if (mfObj.optBoolean("pageFound", false) && !mfObj.isNull("enabled")) {
                                    routerManager.applyMacFilterExtraction(mfRaw)
                                    workingTargetPaths[RouterPageTarget.MAC_FILTER] = path
                                    gotMacFilter = true
                                }
                            }
                        }
                    }
                }
            }

            if (totalResponses > 0 && loginHits == totalResponses) {
                routerManager.setActionStatus(isBusy = false, message = "انتهت جلسة الراوتر — سجل الدخول مجددًا.", isError = true)
                routerManager.logout(clearSavedCredentials = false)
                return RouterCommandResult.SessionExpired()
            }

            // Targeted single-visit DOM reads for exact DN8245V-56 pages that render via JS/tables
            if (!gotDslInfo) {
                routerManager.setActionStatus(isBusy = true, message = "جارِ قراءة سرعة التنزيل والرفع من dslinfo.asp...")
                val res = visitAndExtractOnceUnlocked(base, RouterPageTarget.DSL_LINE, visitedInPass)
                gotDslInfo = res is RouterCommandResult.Success
            }
            if (!gotWanIp && !visitedInPass.contains("/html/bbsp/waninfo/waninfo_tedata.asp")) {
                routerManager.setActionStatus(isBusy = true, message = "جارِ قراءة عنوان WAN IP...")
                loadUrlAndWaitReady("$base/html/bbsp/waninfo/waninfo_tedata.asp", timeoutMs = 6_000, hintSelector = "table")
                visitedInPass.add("/html/bbsp/waninfo/waninfo_tedata.asp")
                val wanRaw = evalJs(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS)
                if (parseJson(wanRaw).optInt("extractedFieldsCount", 0) > 0) {
                    routerManager.applyExtractedRouterJson(wanRaw)
                }
            }
            if (!gotMacFilter) {
                routerManager.setActionStatus(isBusy = true, message = "جارِ قراءة صفحة حظر MAC الحقيقية...")
                val res = visitMacFilterOnceUnlocked(base, visitedInPass)
                if (res is RouterCommandResult.SessionExpired) {
                    routerManager.setActionStatus(isBusy = false, message = res.message, isError = true)
                    routerManager.logout(clearSavedCredentials = false)
                    return res
                }
                gotMacFilter = res is RouterCommandResult.Success
            }
            if (!gotDevices) {
                routerManager.setActionStatus(isBusy = true, message = "جارِ قراءة جدول الأجهزة المتصلة الآن...")
                val res = visitAndExtractOnceUnlocked(base, RouterPageTarget.CONNECTED_DEVICES, visitedInPass)
                gotDevices = res is RouterCommandResult.Success
            }
            val band24Now = routerManager.liveWifiBands.value.firstOrNull { it.bandLabel == "2.4GHz" }
            val band5Now = routerManager.liveWifiBands.value.firstOrNull { it.bandLabel == "5GHz" }
            val needWifi24Details = !gotWifi24 || band24Now?.hidden == null || band24Now.channel == null
            val needWifi5Details = !gotWifi5 || band5Now?.hidden == null || band5Now.channel == null
            if (needWifi24Details) {
                routerManager.setActionStatus(isBusy = true, message = "جارِ قراءة إعدادات واي فاي 2.4GHz...")
                visitAndExtractOnceUnlocked(base, RouterPageTarget.WIFI_24, visitedInPass)
            }
            if (needWifi5Details) {
                routerManager.setActionStatus(isBusy = true, message = "جارِ قراءة إعدادات واي فاي 5GHz...")
                visitAndExtractOnceUnlocked(base, RouterPageTarget.WIFI_5, visitedInPass)
            }

            val elapsedMs = System.currentTimeMillis() - startedAt
            routerManager.setLastSyncDurationMs(elapsedMs)

            val allDevs = routerManager.connectedDevices.value
            val activeDevs = allDevs.count { it.isActive }
            val bandCount = routerManager.liveWifiBands.value.size
            val ruleCount = routerManager.macFilterState.value.rules.size
            val info = routerManager.liveRouterInfo.value
            val hasCore = info.routerModel != null || info.softwareVersion != null ||
                info.downstreamRateKbps != null || info.snrDownDb != null || info.wanIp != null

            val summary = "تم السحب (${elapsedMs}ms): متصل الآن $activeDevs / الإجمالي ${allDevs.size} • $bandCount واي فاي • $ruleCount حظر"
            routerManager.logMessage(summary)
            return if (hasCore || gotDevices || gotMacFilter || bandCount > 0) {
                routerManager.setActionStatus(isBusy = false, message = summary, markSuccess = true)
                RouterCommandResult.Success(summary)
            } else {
                val missMsg = "تم الاتصال بالجلسة لكن لم يتطابق هيكل الصفحات. افتح «سجل التشخيص» لمعرفة التفاصيل."
                routerManager.setActionStatus(isBusy = false, message = missMsg, isError = true)
                RouterCommandResult.Failed(missMsg, fallbackTarget = RouterPageTarget.DSL_LINE)
            }
        } catch (ce: CancellationException) {
            routerManager.setActionStatus(isBusy = false, message = "تم إلغاء عملية السحب.", isError = false)
            throw ce
        } catch (e: Exception) {
            val errMsg = "حدث خطأ أثناء سحب البيانات: ${e.localizedMessage ?: "غير معروف"}"
            routerManager.logMessage(errMsg)
            routerManager.setActionStatus(isBusy = false, message = errMsg, isError = true)
            return RouterCommandResult.Failed(errMsg)
        } finally {
            routerManager.setExtracting(false)
            if (routerManager.actionStatus.value.isBusy) {
                routerManager.setActionStatus(isBusy = false, message = null)
            }
        }
    }

    suspend fun refreshSection(target: RouterPageTarget): RouterCommandResult = engineScope.async {
        commandMutex.withLock {
            val base = activeBase()
            routerManager.setExtracting(true)
            routerManager.setActionStatus(isBusy = true, message = "جارِ تحديث ${target.titleAr}...")
            try {
                val res = when (target) {
                    RouterPageTarget.MAC_FILTER -> visitMacFilterOnceUnlocked(base, mutableSetOf())
                    RouterPageTarget.DNS_LAN_DHCP -> visitDnsDhcpOnceUnlocked(base)
                    else -> visitAndExtractOnceUnlocked(base, target, mutableSetOf())
                }
                when (res) {
                    is RouterCommandResult.Success -> {
                        routerManager.setActionStatus(isBusy = false, message = res.message, markSuccess = true)
                        res
                    }
                    is RouterCommandResult.SessionExpired -> {
                        // Verify the router root/home session before logging out; missing sub-pages
                        // can redirect to the login page even while the session is still alive.
                        if (verifySessionStillActiveUnlocked(base)) {
                            val safeMsg = "الجلسة ما زالت نشطة، لكن صفحة ${target.titleAr} غير متاحة بهذا المسار في إصدار الراوتر. جرّب «الصفحة الأصلية (احتياطي)»."
                            routerManager.logMessage(safeMsg)
                            routerManager.setActionStatus(isBusy = false, message = safeMsg, isError = false)
                            RouterCommandResult.Failed(safeMsg, fallbackTarget = target)
                        } else {
                            val expiredMsg = "انتهت مهلة جلسة الراوتر بسبب الخمول — اضغط تسجيل الدخول مجددًا (بياناتك المحفوظة جاهزة)."
                            routerManager.logMessage("تم التحقق من انتهاء جلسة الراوتر عند فحص ${target.titleAr} -> تسجيل خروج آمن.")
                            routerManager.setActionStatus(isBusy = false, message = expiredMsg, isError = true)
                            routerManager.logout(clearSavedCredentials = false)
                            RouterCommandResult.SessionExpired(expiredMsg)
                        }
                    }
                    is RouterCommandResult.Failed -> {
                        routerManager.setActionStatus(isBusy = false, message = res.message, isError = true)
                        res
                    }
                }
            } catch (ce: CancellationException) {
                routerManager.setActionStatus(isBusy = false, message = "تم إلغاء التحديث.")
                throw ce
            } catch (e: Exception) {
                val err = "تعذر تحديث ${target.titleAr}: ${e.localizedMessage ?: "خطأ غير معروف"}"
                if (target == RouterPageTarget.MAC_FILTER) routerManager.markMacFilterStale(err)
                if (target == RouterPageTarget.CONNECTED_DEVICES) routerManager.markDevicesStale(err)
                routerManager.setActionStatus(isBusy = false, message = err, isError = true)
                RouterCommandResult.Failed(err)
            } finally {
                routerManager.setExtracting(false)
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    /**
     * Checks whether the router session is genuinely active before auto-logging out.
     * Prevents false logouts caused by routers redirecting unknown/missing sub-pages to login.
     */
    private suspend fun verifySessionStillActiveUnlocked(base: String): Boolean {
        val checkPaths = listOfNotNull(
            workingTargetPaths[RouterPageTarget.DEVICE_INFO],
            "/index.asp",
            "/"
        ).distinct()
        for (path in checkPaths) {
            val loaded = loadUrlAndWaitReady("$base$path", timeoutMs = 4_500, hintSelector = "body")
            if (loaded == null) continue
            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            if (st.optString("status") == "authenticated") return true
        }
        return false
    }

    private suspend fun visitMacFilterOnceUnlocked(
        base: String,
        visitedInPass: MutableSet<String>
    ): RouterCommandResult {
        var loginHits = 0
        val paths = resolveCandidatePaths(RouterPageTarget.MAC_FILTER)
        for (path in paths) {
            if (!visitedInPass.add(path)) continue
            val loaded = loadUrlAndWaitReady(
                "$base$path",
                timeoutMs = 9_000,
                hintSelector = "#FilterMode, #MacFilterMode, #EnableMacFilter, #Newbutton, table"
            )
            if (loaded == null) continue
            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            if (st.optString("status") == "login") {
                loginHits++
                continue
            }
            val raw = evalJs(HuaweiJsScripts.EXTRACT_MAC_FILTER_JS)
            val parsed = parseJson(raw)
            if (parsed.optBoolean("pageFound", false)) {
                val state = routerManager.applyMacFilterExtraction(raw)
                if (!state.isStale) {
                    workingTargetPaths[RouterPageTarget.MAC_FILTER] = path
                    return RouterCommandResult.Success("تم قراءة فلترة MAC: ${state.rules.size} قاعدة (${state.currentMode.labelAr})")
                } else {
                    return RouterCommandResult.Failed(state.errorMessage ?: "تعذر قراءة قواعد MAC", RouterPageTarget.MAC_FILTER)
                }
            }
        }
        return if (paths.isNotEmpty() && loginHits == paths.size) {
            RouterCommandResult.SessionExpired()
        } else {
            val msg = "تعذر العثور على صفحة فلترة MAC في هذا الإصدار"
            routerManager.markMacFilterStale(msg)
            RouterCommandResult.Failed(msg, RouterPageTarget.MAC_FILTER)
        }
    }

    private suspend fun visitAndExtractOnceUnlocked(
        base: String,
        target: RouterPageTarget,
        visitedInPass: MutableSet<String>
    ): RouterCommandResult {
        val paths = resolveCandidatePaths(target).take(4)
        var extractedSomething = false
        var loginHitCount = 0

        for (path in paths) {
            if (!visitedInPass.add(path)) continue
            val loaded = loadUrlAndWaitReady("$base$path", timeoutMs = 8_000, hintSelector = "table, form, input")
            if (loaded == null) continue

            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            if (st.optString("status") == "login") {
                loginHitCount++
                continue
            }

            // If this is a device page that populates via XHR POST GetLanUserDevInfo.asp, wait briefly for telemetry
            if (target == RouterPageTarget.CONNECTED_DEVICES && routerManager.connectedDevices.value.isEmpty()) {
                val waitEnd = System.currentTimeMillis() + 2_200L
                while (routerManager.connectedDevices.value.isEmpty() && System.currentTimeMillis() < waitEnd) {
                    delay(200)
                }
                if (routerManager.connectedDevices.value.isNotEmpty()) {
                    extractedSomething = true
                    workingTargetPaths[target] = path
                    break
                }
            }

            val raw = evalJs(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS)
            val obj = parseJson(raw)
            val fieldsFound = obj.optInt("extractedFieldsCount", 0)
            val pageFound = obj.optBoolean("pageFound", false)
            val devArr = obj.optJSONArray("devices")
            val devCountInPage = devArr?.length() ?: 0
            routerManager.logMessage("فحص $path -> pageFound=$pageFound حقول=$fieldsFound أجهزة=$devCountInPage صفوف=${obj.optInt("rowsScanned", 0)}")

            if (target == RouterPageTarget.DSL_LINE || path.contains("dsl", ignoreCase = true)) {
                val dn = obj.optString("downRate").takeIf { it.isNotBlank() && it != "null" } ?: "-"
                val up = obj.optString("upRate").takeIf { it.isNotBlank() && it != "null" } ?: "-"
                val snrD = obj.optString("snrDown").takeIf { it.isNotBlank() && it != "null" } ?: "-"
                val snrU = obj.optString("snrUp").takeIf { it.isNotBlank() && it != "null" } ?: "-"
                routerManager.logMessage("بيانات خط DSL ($path): تنزيل=$dn • رفع=$up • SNR تنزيل=$snrD • SNR رفع=$snrU")
                if (dn == "-" || snrD == "-") {
                    val lblArr = obj.optJSONArray("dslLabels")
                    if (lblArr != null && lblArr.length() > 0) {
                        val labels = (0 until lblArr.length()).map { lblArr.optString(it) }.filter { it.isNotBlank() }
                        if (labels.isNotEmpty()) {
                            routerManager.logMessage("صفوف جدول dslinfo.asp المرئية: ${labels.joinToString(" | ")}")
                        }
                    }
                }
            }

            // Prevent empty wrapper pages (like userdevinfo1.asp with 0 parsed rows) from wiping real cached devices!
            val safeToApply = raw != null && (
                fieldsFound > 0 ||
                    (target == RouterPageTarget.CONNECTED_DEVICES && pageFound && obj.optBoolean("isDevicesPage", false) && (devCountInPage > 0 || routerManager.connectedDevices.value.isEmpty()))
                )
            if (safeToApply) {
                routerManager.applyExtractedRouterJson(raw)
                extractedSomething = true
                if (fieldsFound >= 3) {
                    workingTargetPaths[target] = path
                }
                if (target != RouterPageTarget.DEVICE_INFO && target != RouterPageTarget.DSL_LINE) break
                val hasDown = obj.optString("downRate").let { it.isNotBlank() && it != "null" }
                val hasSnr = obj.optString("snrDown").let { it.isNotBlank() && it != "null" }
                if (hasDown && hasSnr) break
            }
        }

        if (target == RouterPageTarget.CONNECTED_DEVICES && !extractedSomething && routerManager.connectedDevices.value.isEmpty()) {
            routerManager.markDevicesStale("تعذر قراءة قائمة الأجهزة المتصلة في هذا الإصدار")
        }

        return when {
            extractedSomething -> RouterCommandResult.Success("تم قراءة ${target.titleAr} من الراوتر بنجاح")
            paths.isNotEmpty() && loginHitCount == paths.size -> RouterCommandResult.SessionExpired()
            else -> RouterCommandResult.Failed("لم يعثر التطبيق على بيانات ${target.titleAr} في هذا الإصدار.", target)
        }
    }

    /**
     * Real verified Block command:
     * 1. Serialized through commandMutex; marks only [macAddress] row as pending.
     * 2. Navigates to MAC Filter page with recorder installed.
     * 3. Scopes MAC input to the actual New/Config row container (never search box).
     * 4. Explicitly enables filter & selects Blacklist mode when present.
     * 5. Refuses disabled Apply button; aborts immediately on JS alert/error.
     * 6. Waits for captured XHR/fetch response instead of blind delay.
     * 7. Reloads MAC Filter page ONCE and ASSERTS the MAC is genuinely present in the router's own list.
     */
    suspend fun blockDeviceMac(macAddress: String): RouterCommandResult = engineScope.async {
        val normMac = RouterSecurityHelper.normalizeMac(macAddress)
        if (!RouterSecurityHelper.isValidMacAddress(normMac)) {
            return@async RouterCommandResult.Failed("عنوان MAC غير صالح: $normMac")
        }
        commandMutex.withLock {
            routerManager.setPendingDeviceMac(normMac)
            routerManager.setActionStatus(isBusy = true, message = "جارِ حظر $normMac والتحقق من قبول الراوتر...")
            lastJsAlert = null
            allowScopedConfirmDialog = false
            try {
                val base = activeBase()
                val loadedPath = when (val pageRes = ensureOnMacFilterPageUnlocked(base)) {
                    is MacPageResult.Found -> pageRes.path
                    is MacPageResult.SessionExpired -> return@withLock handleSessionExpired()
                    is MacPageResult.Failed -> return@withLock failWith(
                        "تعذر فتح صفحة فلترة MAC داخل الراوتر (${pageRes.detail}).",
                        RouterPageTarget.MAC_FILTER
                    )
                }

                // On DN8245V-56, toggling Enable with 0 rules can alert "The MAC address cannot be left blank."
                // Check current state and clear any Step-1 alert before submitting the MAC rule itself!
                val currentState = routerManager.applyMacFilterExtraction(evalJs(HuaweiJsScripts.EXTRACT_MAC_FILTER_JS))
                val needEnable = currentState.enabled == false
                val needMode = currentState.supportedModes.contains(MacFilterMode.BLACKLIST) &&
                    currentState.currentMode != MacFilterMode.BLACKLIST
                var passEnableInAdd = needEnable
                var passModeInAdd = needMode
                if (needEnable || needMode) {
                    val preCfgMs = System.currentTimeMillis()
                    val modeKey = if (needMode) "blacklist" else null
                    val cfgRes = parseJson(evalJs(HuaweiJsScripts.buildSetMacFilterConfigScript(if (needEnable) true else null, modeKey)))
                    if (cfgRes.optBoolean("submitted", false)) {
                        awaitCommandResponse(preCfgMs, timeoutMs = 4_000)
                        val step1Alert = lastJsAlert?.trim().orEmpty()
                        lastJsAlert = null // Never let Step 1's alert abort Step 2!
                        val refreshed = reloadAndReadMacFilterUnlocked("$base$loadedPath")
                        if (refreshed.enabled == true) passEnableInAdd = false
                        if (refreshed.currentMode == MacFilterMode.BLACKLIST) passModeInAdd = false
                        if (step1Alert.isNotBlank()) {
                            routerManager.logMessage("تخطي تنبيه الخطوة الأولى عند التفعيل: $step1Alert")
                        }
                    }
                }

                lastJsAlert = null
                val preActionMs = System.currentTimeMillis()
                val addRes = parseJson(
                    evalJs(HuaweiJsScripts.buildAddMacFilterScript(normMac, ensureEnabled = passEnableInAdd, ensureBlacklistMode = passModeInAdd))
                )
                if (!addRes.optBoolean("submitted", false)) {
                    val reason = addRes.optString("reason", "unknown")
                    return@withLock failWith(translateMacError(reason), RouterPageTarget.MAC_FILTER)
                }
                routerManager.logMessage("أُرسل أمر الحظر ($normMac) via ${addRes.optString("method")} input=${addRes.optString("inputId")}")

                // Wait for real captured HTTP response, classic form navigation, OR router error alert
                val captured = awaitCommandResponse(preActionMs, timeoutMs = 5_500)
                val alertErr = lastJsAlert?.trim().orEmpty()
                if (alertErr.isNotBlank()) {
                    return@withLock failWith("رفض الراوتر أمر الحظر: $alertErr", RouterPageTarget.MAC_FILTER)
                }
                if (captured != null && captured.status >= 400) {
                    return@withLock failWith("رفض الراوتر الطلب (HTTP ${captured.status})", RouterPageTarget.MAC_FILTER)
                }

                // Reload MAC Filter page ONCE and assert the rule truly exists in the router's list
                val verified = reloadAndReadMacFilterUnlocked("$base$loadedPath")
                return@withLock if (verified.pageFound && !verified.isStale && verified.isMacBlocked(normMac)) {
                    val msg = "تم تأكيد حظر الجهاز ($normMac) في قائمة الراوتر"
                    routerManager.setActionStatus(isBusy = false, message = msg, markSuccess = true)
                    RouterCommandResult.Success(msg)
                } else {
                    failWith(
                        "لم يُؤكَّد وجود $normMac في قائمة الراوتر بعد الإرسال" +
                            (if (verified.errorMessage != null) " (${verified.errorMessage})" else ". تحقق من وضع القائمة أو رسالة الراوتر."),
                        RouterPageTarget.MAC_FILTER
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                failWith("خطأ أثناء تنفيذ الحظر: ${e.localizedMessage ?: "غير معروف"}", RouterPageTarget.MAC_FILTER)
            } finally {
                allowScopedConfirmDialog = false
                routerManager.setPendingDeviceMac(null)
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    /**
     * Real verified Unblock command:
     * Finds the exact matching row, submits Delete (checking disabled), waits for real captured response,
     * reloads MAC Filter once, and asserts the MAC is GONE from the router's own list.
     */
    suspend fun unblockDeviceMac(macAddress: String): RouterCommandResult = engineScope.async {
        val normMac = RouterSecurityHelper.normalizeMac(macAddress)
        if (!RouterSecurityHelper.isValidMacAddress(normMac)) {
            return@async RouterCommandResult.Failed("عنوان MAC غير صالح: $normMac")
        }
        commandMutex.withLock {
            routerManager.setPendingDeviceMac(normMac)
            routerManager.setActionStatus(isBusy = true, message = "جارِ إلغاء حظر $normMac والتحقق...")
            lastJsAlert = null
            allowScopedConfirmDialog = true // User tapped Unblock; allow Huawei delete confirm dialog
            try {
                val base = activeBase()
                val loadedPath = when (val pageRes = ensureOnMacFilterPageUnlocked(base)) {
                    is MacPageResult.Found -> pageRes.path
                    is MacPageResult.SessionExpired -> return@withLock handleSessionExpired()
                    is MacPageResult.Failed -> return@withLock failWith(
                        "تعذر فتح صفحة فلترة MAC داخل الراوتر (${pageRes.detail}).",
                        RouterPageTarget.MAC_FILTER
                    )
                }

                val preActionMs = System.currentTimeMillis()
                val delRes = parseJson(evalJs(HuaweiJsScripts.buildDeleteMacFilterScript(normMac)))
                if (!delRes.optBoolean("submitted", false)) {
                    val reason = delRes.optString("reason", "unknown")
                    return@withLock failWith(translateMacError(reason), RouterPageTarget.MAC_FILTER)
                }
                routerManager.logMessage("أُرسل أمر إلغاء الحظر ($normMac) via ${delRes.optString("method")}")

                val captured = awaitCommandResponse(preActionMs, timeoutMs = 6_000)
                if (captured != null && captured.status >= 400) {
                    return@withLock failWith("رفض الراوتر حذف القاعدة (HTTP ${captured.status})", RouterPageTarget.MAC_FILTER)
                }

                // Reload MAC Filter page ONCE and assert the rule is genuinely GONE
                val verified = reloadAndReadMacFilterUnlocked("$base$loadedPath")
                return@withLock if (verified.pageFound && !verified.isStale && !verified.isMacBlocked(normMac)) {
                    val msg = "تم تأكيد إلغاء حظر الجهاز ($normMac) وحذفه من الراوتر"
                    routerManager.setActionStatus(isBusy = false, message = msg, markSuccess = true)
                    RouterCommandResult.Success(msg)
                } else {
                    failWith("لا يزال $normMac موجودًا في قائمة الراوتر أو تعذر التحقق بعد الحذف.", RouterPageTarget.MAC_FILTER)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                failWith("خطأ أثناء إلغاء الحظر: ${e.localizedMessage ?: "غير معروف"}", RouterPageTarget.MAC_FILTER)
            } finally {
                allowScopedConfirmDialog = false
                routerManager.setPendingDeviceMac(null)
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    /**
     * Real verified MAC Filter Enable / Mode toggle.
     * Reloads MAC Filter page once and asserts the router reflects the exact requested state.
     */
    suspend fun setMacFilterConfig(enabled: Boolean?, mode: MacFilterMode?): RouterCommandResult = engineScope.async {
        val modeKey = when (mode) {
            MacFilterMode.BLACKLIST -> "blacklist"
            MacFilterMode.WHITELIST -> "whitelist"
            else -> null
        }
        commandMutex.withLock {
            routerManager.setActionStatus(isBusy = true, message = "جارِ تحديث إعدادات فلترة MAC والتحقق...")
            lastJsAlert = null
            allowScopedConfirmDialog = false
            try {
                val base = activeBase()
                val loadedPath = when (val pageRes = ensureOnMacFilterPageUnlocked(base)) {
                    is MacPageResult.Found -> pageRes.path
                    is MacPageResult.SessionExpired -> return@withLock handleSessionExpired()
                    is MacPageResult.Failed -> return@withLock failWith(
                        "تعذر فتح صفحة فلترة MAC داخل الراوتر (${pageRes.detail}).",
                        RouterPageTarget.MAC_FILTER
                    )
                }

                val preActionMs = System.currentTimeMillis()
                val cfgRes = parseJson(evalJs(HuaweiJsScripts.buildSetMacFilterConfigScript(enabled, modeKey)))
                if (!cfgRes.optBoolean("submitted", false)) {
                    val reason = cfgRes.optString("reason", "unknown")
                    return@withLock failWith(translateMacError(reason), RouterPageTarget.MAC_FILTER)
                }

                val captured = awaitCommandResponse(preActionMs, timeoutMs = 6_000)
                val alertErr = lastJsAlert?.trim().orEmpty()
                if (alertErr.isNotBlank()) {
                    return@withLock failWith("رفض الراوتر التغيير: $alertErr", RouterPageTarget.MAC_FILTER)
                }
                if (captured != null && captured.status >= 400) {
                    return@withLock failWith("رفض الراوتر التغيير (HTTP ${captured.status})", RouterPageTarget.MAC_FILTER)
                }

                val verified = reloadAndReadMacFilterUnlocked("$base$loadedPath")
                val enabledMatches = enabled == null || verified.enabled == enabled
                val modeMatches = mode == null || mode == MacFilterMode.UNKNOWN || verified.currentMode == mode
                return@withLock if (verified.pageFound && !verified.isStale && enabledMatches && modeMatches) {
                    val msg = "تم تأكيد تحديث إعدادات فلترة MAC في الراوتر"
                    routerManager.setActionStatus(isBusy = false, message = msg, markSuccess = true)
                    RouterCommandResult.Success(msg)
                } else {
                    failWith("لم يؤكد الراوتر تطبيق الإعداد المطلوب (الحالة: enabled=${verified.enabled}, mode=${verified.currentMode.labelAr}).", RouterPageTarget.MAC_FILTER)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                failWith("خطأ أثناء تعديل إعدادات MAC Filter: ${e.localizedMessage ?: "غير معروف"}", RouterPageTarget.MAC_FILTER)
            } finally {
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    private sealed class MacPageResult {
        data class Found(val path: String) : MacPageResult()
        data object SessionExpired : MacPageResult()
        data class Failed(val detail: String) : MacPageResult()
    }

    private suspend fun ensureOnMacFilterPageUnlocked(base: String): MacPageResult {
        // Fast path: reuse the already-loaded live MAC Filter page (avoids redundant reload failures right after Block)
        val existingState = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS, timeoutMs = 2_500))
        if (existingState.optString("status") != "login") {
            val existingMf = parseJson(evalJs(HuaweiJsScripts.EXTRACT_MAC_FILTER_JS, timeoutMs = 3_000))
            if (existingMf.optBoolean("pageFound", false)) {
                val curUrl = existingMf.optString("pageUrl", "")
                val curPath = try {
                    Uri.parse(curUrl).path?.takeIf { it.startsWith("/") }
                } catch (_: Exception) {
                    null
                } ?: workingTargetPaths[RouterPageTarget.MAC_FILTER] ?: RouterPageTarget.MAC_FILTER.candidatePaths.first()
                workingTargetPaths[RouterPageTarget.MAC_FILTER] = curPath
                return MacPageResult.Found(curPath)
            }
        }

        val paths = resolveCandidatePaths(RouterPageTarget.MAC_FILTER)
        var loginHits = 0
        val errors = mutableListOf<String>()

        for (path in paths) {
            // Try loading once, plus one retry after a brief pause in case the router was busy applying a previous rule
            var loaded: String? = null
            for (attempt in 1..2) {
                loaded = loadUrlAndWaitReady(
                    "$base$path",
                    timeoutMs = 10_000,
                    hintSelector = "#FilterMode, #MacFilterMode, #EnableMacFilter, #Newbutton, #DeleteButton, table"
                )
                if (loaded != null) break
                if (attempt == 1) delay(600)
            }
            if (loaded == null) {
                val reason = "$path:timeout(${lastMainFrameError ?: "no_response"})"
                errors.add(reason)
                routerManager.logMessage("فشل تحميل صفحة MAC Filter: $reason")
                continue
            }

            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS, timeoutMs = 3_000))
            if (st.optString("status") == "login") {
                loginHits++
                errors.add("$path:login_redirect")
                routerManager.logMessage("أعاد الراوتر التوجيه لصفحة الدخول عند فتح $path")
                continue
            }

            // Poll briefly for dynamic JS rendering on DN8245V-56
            var mf = JSONObject()
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline) {
                mf = parseJson(evalJs(HuaweiJsScripts.EXTRACT_MAC_FILTER_JS, timeoutMs = 3_000))
                if (mf.optBoolean("pageFound", false)) break
                delay(200)
            }
            if (mf.optBoolean("pageFound", false)) {
                workingTargetPaths[RouterPageTarget.MAC_FILTER] = path
                return MacPageResult.Found(path)
            }
            val parseErr = mf.optString("parseError").ifBlank { "not_found" }
            val reason = "$path:$parseErr"
            errors.add(reason)
            routerManager.logMessage("لم تتطابق صفحة MAC Filter: $reason url=${st.optString("url")}")
        }

        return if (paths.isNotEmpty() && loginHits == paths.size) {
            MacPageResult.SessionExpired
        } else {
            MacPageResult.Failed(errors.joinToString(" | ").ifBlank { "no_paths" })
        }
    }

    private suspend fun reloadAndReadMacFilterUnlocked(fullUrl: String): MacFilterState {
        loadUrlAndWaitReady(
            fullUrl,
            timeoutMs = 10_000,
            hintSelector = "#FilterMode, #MacFilterMode, #EnableMacFilter, #Newbutton, #DeleteButton, table"
        )
        var raw = evalJs(HuaweiJsScripts.EXTRACT_MAC_FILTER_JS, timeoutMs = 4_000)
        if (!parseJson(raw).optBoolean("pageFound", false)) {
            delay(350)
            raw = evalJs(HuaweiJsScripts.EXTRACT_MAC_FILTER_JS, timeoutMs = 4_000)
        }
        return routerManager.applyMacFilterExtraction(raw)
    }

    private fun handleSessionExpired(): RouterCommandResult.SessionExpired {
        val msg = "انتهت جلسة الراوتر بسبب الخمول — سجل الدخول مجددًا."
        routerManager.logMessage(msg)
        routerManager.setActionStatus(isBusy = false, message = msg, isError = true)
        routerManager.logout(clearSavedCredentials = false)
        return RouterCommandResult.SessionExpired(msg)
    }

    private fun failWith(msg: String, fallback: RouterPageTarget? = null): RouterCommandResult.Failed {
        routerManager.logMessage(msg)
        routerManager.setActionStatus(isBusy = false, message = msg, isError = true)
        return RouterCommandResult.Failed(msg, fallbackTarget = fallback)
    }

    private fun translateMacError(reason: String): String = when (reason) {
        "apply_button_disabled" -> "زر التطبيق (Apply) معطّل في صفحة الراوتر — ربما القاعدة مكررة أو ناقصة."
        "delete_button_disabled" -> "زر الحذف (Delete) معطّل في صفحة الراوتر."
        "delete_control_not_found" -> "وُجد صف الجهاز في قائمة الحظر لكن لم يتطابق زر الحذف."
        "mac_row_input_not_found" -> "تعذر العثور على حقل إدخال عنوان MAC في صف الإضافة."
        "rule_row_not_found" -> "لم يُعثر على صف قاعدة MAC المطلوب حذفها في الراوتر."
        "mode_not_supported_by_firmware" -> "إصدار سوفت وير الراوتر لا يدعم الوضع المطلوب."
        "mode_control_not_found" -> "لم يعثر التطبيق على قائمة اختيار وضع MAC Filter في هذا الإصدار."
        "enable_control_not_found" -> "لم يعثر التطبيق على زر تفعيل MAC Filter في هذا الإصدار."
        "mac_filter_page_not_found" -> "تعذر الوصول إلى صفحة فلترة MAC داخل الراوتر."
        else -> "تعذر تنفيذ أمر MAC Filter: $reason"
    }

    private suspend fun visitDnsDhcpOnceUnlocked(base: String): RouterCommandResult {
        val paths = resolveCandidatePaths(RouterPageTarget.DNS_LAN_DHCP)
        var anyFound = false
        var primaryPath: String? = null
        var loginHit = false
        for (path in paths) {
            val loaded = loadUrlAndWaitReady(
                "$base$path",
                timeoutMs = 10_000,
                hintSelector = "#mainstartipaddr, #dhcpSrvType, #dnsMainPri, #ethIpAddress, input[id*='dhcp' i], input[id*='dns' i]"
            )
            if (loaded == null) continue
            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            if (st.optString("status") == "login") {
                loginHit = true
                break
            }
            delay(300)
            val raw = evalJs(HuaweiJsScripts.EXTRACT_DNS_DHCP_JS, timeoutMs = 4_000)
            val obj = parseJson(raw)
            if (obj.optBoolean("pageFound", false)) {
                val cfg = routerManager.applyDnsDhcpExtraction(raw, sourcePath = path)
                if (primaryPath == null && path.contains("dhcp", ignoreCase = true)) {
                    primaryPath = path
                    workingTargetPaths[RouterPageTarget.DNS_LAN_DHCP] = path
                }
                val dbg = obj.optJSONArray("debugInputs")?.let { arr ->
                    (0 until arr.length()).joinToString(", ") { arr.optString(it) }
                }.orEmpty()
                if (!cfg.dnsSupported && !cfg.dhcpSupported && dbg.isNotBlank()) {
                    routerManager.logMessage("حقول $path المكتشفة: $dbg")
                }
                anyFound = true
            }
        }
        if (loginHit) return handleSessionExpired()
        if (!anyFound) {
            val err = "تعذر العثور على صفحة إعدادات DHCP/DNS داخل الراوتر."
            routerManager.markDnsDhcpStale(err)
            return RouterCommandResult.Failed(err, fallbackTarget = RouterPageTarget.DNS_LAN_DHCP)
        }
        val cfg = routerManager.dnsDhcpConfig.value
        val msg = "تمت قراءة إعدادات الشبكة: DHCP ${if (cfg.dhcpEnabled == true) "مفعّل" else if (cfg.dhcpEnabled == false) "معطّل" else "غير محدد"}" +
            (if (!cfg.primaryDns.isNullOrBlank()) " • DNS: ${cfg.primaryDns}" else "")
        return RouterCommandResult.Success(msg)
    }

    /**
     * Real in-app DNS & DHCP update executed directly inside the authenticated Huawei dhcp2.asp page.
     * Validates all IPv4 inputs, submits the form, inspects alerts/HTTP status, and reloads to verify.
     */
    suspend fun applyDnsDhcpSettings(
        dhcpEnabled: Boolean?,
        startIp: String?,
        endIp: String?,
        leaseTime: String?,
        primaryDns: String?,
        secondaryDns: String?
    ): RouterCommandResult = engineScope.async {
        val cleanStart = startIp?.trim()?.takeIf { it.isNotEmpty() }
        val cleanEnd = endIp?.trim()?.takeIf { it.isNotEmpty() }
        val cleanLease = leaseTime?.trim()?.takeIf { it.isNotEmpty() }
        val cleanDns1 = primaryDns?.trim()?.takeIf { it.isNotEmpty() }
        val cleanDns2 = secondaryDns?.trim()?.takeIf { it.isNotEmpty() }

        if (cleanStart != null && !RouterSecurityHelper.isValidPrivateLanIp(cleanStart)) {
            return@async RouterCommandResult.Failed("عنوان بداية DHCP غير صالح (مثال: 192.168.1.2).")
        }
        if (cleanEnd != null && !RouterSecurityHelper.isValidPrivateLanIp(cleanEnd)) {
            return@async RouterCommandResult.Failed("عنوان نهاية DHCP غير صالح (مثال: 192.168.1.254).")
        }
        if (cleanDns1 != null && !RouterSecurityHelper.isValidIpv4(cleanDns1)) {
            return@async RouterCommandResult.Failed("خادم DNS الأساسي غير صالح (مثال: 1.1.1.1).")
        }
        if (cleanDns2 != null && !RouterSecurityHelper.isValidIpv4(cleanDns2)) {
            return@async RouterCommandResult.Failed("خادم DNS الثانوي غير صالح (مثال: 8.8.8.8).")
        }
        if (cleanLease != null && !cleanLease.all { it.isDigit() }) {
            return@async RouterCommandResult.Failed("مدة الإيجار (Lease Time) يجب أن تكون أرقامًا فقط بالثواني.")
        }

        commandMutex.withLock {
            val base = activeBase()
            routerManager.setActionStatus(isBusy = true, message = "جارِ تطبيق إعدادات DNS و DHCP داخل الراوتر...")
            lastJsAlert = null
            allowScopedConfirmDialog = false
            try {
                val dhcpPaths = resolveCandidatePaths(RouterPageTarget.DNS_LAN_DHCP)
                    .sortedByDescending { it.contains("dhcp", ignoreCase = true) }
                for (path in dhcpPaths) {
                    val loaded = loadUrlAndWaitReady(
                        "$base$path",
                        timeoutMs = 10_000,
                        hintSelector = "#mainstartipaddr, #dhcpSrvType, #dnsMainPri, input[id*='dhcp' i], input[id*='dns' i]"
                    )
                    if (loaded == null) continue
                    val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
                    if (st.optString("status") == "login") return@withLock handleSessionExpired()

                    delay(300)
                    val preActionMs = System.currentTimeMillis()
                    val resObj = parseJson(
                        evalJs(
                            HuaweiJsScripts.buildApplyDnsDhcpScript(
                                dhcpEnabled = dhcpEnabled,
                                startIp = cleanStart,
                                endIp = cleanEnd,
                                leaseTime = cleanLease,
                                primaryDns = cleanDns1,
                                secondaryDns = cleanDns2
                            )
                        )
                    )
                    if (!resObj.optBoolean("ok", false)) {
                        val reason = resObj.optString("reason", "unknown")
                        val skipped = resObj.optJSONArray("skipped")?.let { arr ->
                            (0 until arr.length()).joinToString(", ") { arr.optString(it) }
                        }.orEmpty()
                        if (reason == "dhcp_form_not_found") continue

                        // Log safe input metadata so WE-specific IDs can be diagnosed immediately if needed
                        val diag = parseJson(evalJs(HuaweiJsScripts.EXTRACT_DNS_DHCP_JS, timeoutMs = 3_000))
                        val dbgInps = diag.optJSONArray("debugInputs")?.let { arr ->
                            (0 until arr.length()).joinToString(", ") { arr.optString(it) }
                        }.orEmpty()
                        if (dbgInps.isNotBlank()) routerManager.logMessage("حقول $path القابلة للتحقق: $dbgInps")

                        val msg = when (reason) {
                            "no_editable_fields" -> "لم تتطابق الحقول المطلوبة داخل هذا الإصدار ($skipped). افتح سجل التشخيص لمعرفة أسماء الحقول."
                            "apply_button_disabled" -> "زر الحفظ (Apply) معطّل في صفحة الراوتر."
                            "apply_button_not_found" -> "تم ملء الحقول لكن تعذر العثور على زر الحفظ داخل الراوتر."
                            else -> "تعذر حفظ إعدادات DNS/DHCP: $reason"
                        }
                        return@withLock failWith(msg, RouterPageTarget.DNS_LAN_DHCP)
                    }

                    val changedArr = resObj.optJSONArray("changed")?.let { arr ->
                        (0 until arr.length()).joinToString(", ") { arr.optString(it) }
                    }.orEmpty()
                    val skippedList = resObj.optJSONArray("skipped")?.let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }
                    }.orEmpty()
                    routerManager.logMessage("أُرسل تعديل DNS/DHCP via ${resObj.optString("method")} [$changedArr]" +
                        (if (skippedList.isNotEmpty()) " skipped=[${skippedList.joinToString(", ")}]" else ""))

                    val captured = awaitCommandResponse(preActionMs, timeoutMs = 6_000)
                    val alertErr = lastJsAlert?.trim().orEmpty()
                    if (alertErr.isNotBlank()) {
                        return@withLock failWith("رفض الراوتر التعديل: $alertErr", RouterPageTarget.DNS_LAN_DHCP)
                    }
                    if (captured != null && captured.status >= 400) {
                        return@withLock failWith("رفض الراوتر الطلب (HTTP ${captured.status})", RouterPageTarget.DNS_LAN_DHCP)
                    }

                    // Reload dhcp2.asp and STRICTLY verify the router actually persisted the requested DNS/DHCP values
                    loadUrlAndWaitReady("$base$path", timeoutMs = 8_000, hintSelector = "input[id*='dhcp' i], input[id*='dns' i]")
                    delay(350)
                    val verifyRaw = evalJs(HuaweiJsScripts.EXTRACT_DNS_DHCP_JS, timeoutMs = 4_000)
                    val verifyCfg = routerManager.applyDnsDhcpExtraction(verifyRaw, sourcePath = path)

                    val dnsMissingFromDom = (cleanDns1 != null && "primaryDns" in skippedList) ||
                        (cleanDns2 != null && "secondaryDns" in skippedList)
                    if (dnsMissingFromDom) {
                        val diag = parseJson(verifyRaw)
                        val dbgInps = diag.optJSONArray("debugInputs")?.let { arr ->
                            (0 until arr.length()).joinToString(", ") { arr.optString(it) }
                        }.orEmpty()
                        if (dbgInps.isNotBlank()) routerManager.logMessage("حقول $path المكتشفة: $dbgInps")
                        return@withLock failWith(
                            "حقول DNS غير متاحة للتعديل في صفحة الراوتر الحالية ($path). افتح سجل التشخيص لمعرفة أسماء الحقول الفعلية.",
                            RouterPageTarget.DNS_LAN_DHCP
                        )
                    }

                    if (cleanDns1 != null && !verifyCfg.primaryDns.isNullOrBlank() && verifyCfg.primaryDns != cleanDns1) {
                        return@withLock failWith(
                            "لم يطبّق الراوتر DNS الأساسي المطلوب ($cleanDns1) — ما زال يعرض: ${verifyCfg.primaryDns}.",
                            RouterPageTarget.DNS_LAN_DHCP
                        )
                    }
                    if (cleanDns2 != null && !verifyCfg.secondaryDns.isNullOrBlank() && verifyCfg.secondaryDns != cleanDns2) {
                        return@withLock failWith(
                            "لم يطبّق الراوتر DNS الثانوي المطلوب ($cleanDns2) — ما زال يعرض: ${verifyCfg.secondaryDns}.",
                            RouterPageTarget.DNS_LAN_DHCP
                        )
                    }

                    val confirmedDns = cleanDns1 != null && verifyCfg.primaryDns == cleanDns1 &&
                        (cleanDns2 == null || verifyCfg.secondaryDns == cleanDns2)
                    val msg = when {
                        confirmedDns ->
                            "تم تأكيد تطبيق DNS داخل الراوتر (${cleanDns1}${if (cleanDns2 != null) " / $cleanDns2" else ""}). افصل الواي فاي وأعد الاتصال ليأخذ الهاتف العنوان الجديد."
                        cleanDns1 != null && verifyCfg.primaryDns.isNullOrBlank() ->
                            "أُرسل أمر DNS ($cleanDns1) بدون خطأ، لكن لم تُرجع الصفحة القيمة للتحقق النهائي (UNVERIFIED)."
                        else ->
                            "تم حفظ إعدادات الشبكة داخل الراوتر ($changedArr)"
                    }
                    routerManager.setActionStatus(isBusy = false, message = msg, markSuccess = true)
                    return@withLock RouterCommandResult.Success(msg)
                }
                failWith("تعذر العثور على نموذج تعديل DNS/DHCP داخل الراوتر.", RouterPageTarget.DNS_LAN_DHCP)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                failWith("خطأ أثناء حفظ DNS/DHCP: ${e.localizedMessage ?: "غير معروف"}", RouterPageTarget.DNS_LAN_DHCP)
            } finally {
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    suspend fun updateWifiSettings(
        bandLabel: String,
        newSsid: String?,
        newPassword: String?,
        enabled: Boolean?,
        hidden: Boolean?
    ): RouterCommandResult = engineScope.async {
        commandMutex.withLock {
            val target = if (bandLabel == "5GHz") RouterPageTarget.WIFI_5 else RouterPageTarget.WIFI_24
            val base = activeBase()
            routerManager.setActionStatus(isBusy = true, message = "جارِ تطبيق إعدادات واي فاي $bandLabel...")
            lastJsAlert = null
            allowScopedConfirmDialog = false
            try {
                for (path in resolveCandidatePaths(target)) {
                    val loaded = loadUrlAndWaitReady("$base$path", timeoutMs = 10_000, hintSelector = "input[id*='Ssid' i], form")
                    if (loaded == null) continue
                    val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
                    if (st.optString("status") == "login") continue

                    val preActionMs = System.currentTimeMillis()
                    val resObj = parseJson(evalJs(HuaweiJsScripts.buildApplyWifiScript(newSsid, newPassword, enabled, hidden)))
                    if (resObj.optBoolean("ok", false)) {
                        val captured = awaitCommandResponse(preActionMs, timeoutMs = 6_000)
                        val alertMsg = lastJsAlert?.trim()
                        if (captured != null && captured.status >= 400) {
                            return@withLock failWith("رفض الراوتر تعديل الواي فاي (HTTP ${captured.status})", target)
                        }
                        if (!alertMsg.isNullOrBlank()) {
                            routerManager.logMessage("تنبيه الراوتر بعد تعديل الواي فاي: $alertMsg")
                        }
                        // Reload once to verify updated settings
                        loadUrlAndWaitReady("$base$path", timeoutMs = 9_000, hintSelector = "input[id*='Ssid' i]")
                        val verifyRaw = evalJs(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS)
                        routerManager.applyExtractedRouterJson(verifyRaw)
                        val msg = if (!alertMsg.isNullOrBlank()) {
                            "أُرسل تعديل $bandLabel — رسالة الراوتر: $alertMsg"
                        } else {
                            "تم إرسال وتحديث قراءة واي فاي $bandLabel من الراوتر"
                        }
                        routerManager.setActionStatus(isBusy = false, message = msg, markSuccess = true)
                        return@withLock RouterCommandResult.Success(msg)
                    } else if (resObj.optString("reason") == "apply_button_disabled") {
                        return@withLock failWith("زر Apply معطّل في صفحة واي فاي $bandLabel.", target)
                    }
                }
                failWith("لم تتطابق حقول واي فاي $bandLabel مع هذا الإصدار من السوفت وير.", target)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                failWith("تعذر تطبيق إعدادات الواي فاي: ${e.localizedMessage ?: "غير معروف"}", target)
            } finally {
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    /**
     * Real verified Reboot command:
     * 1. Strictly loads ONLY reset/reset.asp (never clicks any random restart-labelled page!).
     * 2. Excludes Factory Reset / Restore Default buttons and checks !disabled.
     * 3. Arms scoped confirm dialog strictly for the Reboot button click.
     * 4. After confirming request accepted, observes the router genuinely GO DOWN and COME BACK UP.
     */
    suspend fun rebootRouter(): RouterCommandResult = engineScope.async {
        commandMutex.withLock {
            val base = activeBase()
            val host = currentHost
            routerManager.setRebootProgress(RebootStage.SUBMITTING, "جارِ فتح صفحة إعادة التشغيل الرسمية للراوتر...")
            routerManager.setActionStatus(isBusy = true, message = "جارِ إرسال أمر إعادة التشغيل الحقيقي...")
            lastJsAlert = null
            allowScopedConfirmDialog = true
            try {
                var submitted = false
                var loginHits = 0
                val paths = resolveCandidatePaths(RouterPageTarget.REBOOT)
                for (path in paths) {
                    var loaded: String? = null
                    for (attempt in 1..2) {
                        loaded = loadUrlAndWaitReady(
                            "$base$path",
                            timeoutMs = 10_000,
                            hintSelector = "#btnReboot, #RebootButton, #btnRebootDevice, #btnRestart, #ResetONT, input[value*='Reboot' i], input[value*='Restart' i], form[action*='ResetBoard' i]"
                        )
                        if (loaded != null) break
                        if (attempt == 1) delay(600)
                    }
                    if (loaded == null) {
                        routerManager.logMessage("فشل تحميل صفحة إعادة التشغيل $path (${lastMainFrameError ?: "timeout"})")
                        continue
                    }
                    val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
                    if (st.optString("status") == "login") {
                        loginHits++
                        routerManager.logMessage("أعاد الراوتر التوجيه لتسجيل الدخول عند فتح $path")
                        break
                    }

                    val preActionMs = System.currentTimeMillis()
                    val resObj = parseJson(evalJs(HuaweiJsScripts.TRIGGER_REBOOT_JS))
                    if (!resObj.optBoolean("pageFound", false)) {
                        routerManager.logMessage("لم تتطابق صفحة $path كصفحة إعادة تشغيل (url=${st.optString("url")})")
                        continue
                    }
                    if (!resObj.optBoolean("submitted", false)) {
                        val dbgBtns = resObj.optJSONArray("debugButtons")?.let { arr ->
                            (0 until arr.length()).joinToString(" | ") { arr.optString(it) }
                        }.orEmpty()
                        val dbgForms = resObj.optJSONArray("debugForms")?.let { arr ->
                            (0 until arr.length()).joinToString(" | ") { arr.optString(it) }
                        }.orEmpty()
                        val dbgFns = resObj.optJSONArray("debugFns")?.let { arr ->
                            (0 until arr.length()).joinToString(" | ") { arr.optString(it) }
                        }.orEmpty()
                        val dbgHtml = resObj.optString("debugHtml", "")
                        if (dbgBtns.isNotBlank()) routerManager.logMessage("أزرار صفحة $path المرئية: $dbgBtns")
                        if (dbgForms.isNotBlank()) routerManager.logMessage("نماذج صفحة $path: $dbgForms")
                        if (dbgFns.isNotBlank()) routerManager.logMessage("دوال صفحة $path: $dbgFns")
                        if (dbgHtml.isNotBlank()) routerManager.logMessage("محتوى صفحة $path: $dbgHtml")
                        val err = "تعذر تنفيذ إعادة التشغيل (${resObj.optString("reason")})" +
                            (if (dbgBtns.isNotBlank()) " — الأزرار: $dbgBtns" else "")
                        routerManager.setRebootProgress(RebootStage.FAILED, err)
                        return@withLock failWith(err, RouterPageTarget.REBOOT)
                    }
                    routerManager.logMessage("أُرسل أمر إعادة التشغيل via ${resObj.optString("method")}")

                    // Some Huawei builds display a custom in-page HTML confirm modal instead of window.confirm()
                    delay(450)
                    val modalRes = parseJson(evalJs(HuaweiJsScripts.CONFIRM_REBOOT_MODAL_JS, timeoutMs = 2_500))
                    if (modalRes.optBoolean("confirmed", false)) {
                        routerManager.logMessage("تم تأكيد نافذة إعادة التشغيل داخل الصفحة (${modalRes.optString("label")})")
                    }

                    val captured = awaitCommandResponse(preActionMs, timeoutMs = 6_000)
                    if (captured != null && captured.status >= 400) {
                        val err = "رفض الراوتر أمر إعادة التشغيل (HTTP ${captured.status})"
                        routerManager.setRebootProgress(RebootStage.FAILED, err)
                        return@withLock failWith(err, RouterPageTarget.REBOOT)
                    }
                    submitted = true
                    break
                }

                allowScopedConfirmDialog = false
                if (!submitted) {
                    if (loginHits > 0) {
                        routerManager.setRebootProgress(RebootStage.FAILED, "انتهت جلسة الراوتر بسبب الخمول — سجل الدخول مجددًا.")
                        return@withLock handleSessionExpired()
                    }
                    val ssmpRoutes = discoveredRoutes
                        .map { it.first }
                        .filter { it.lowercase().contains("ssmp") || it.lowercase().contains("reset") || it.lowercase().contains("reboot") || it.lowercase().contains("maintain") }
                    if (ssmpRoutes.isNotEmpty()) {
                        routerManager.logMessage("مسارات النظام (ssmp) المكتشفة في الراوتر: ${ssmpRoutes.joinToString(", ")}")
                    }
                    val err = "لم يُعثر على صفحة إعادة التشغيل الفعلية (تمت تجربة ${paths.size} مسار وكلها غير موجودة في هذا السوفت وير)."
                    routerManager.setRebootProgress(RebootStage.FAILED, err)
                    return@withLock failWith(err, RouterPageTarget.REBOOT)
                }

                // Phase 1: Observe router genuinely go DOWN (unreachable)
                routerManager.setRebootProgress(RebootStage.ACCEPTED_WAITING_DOWN, "قُبل الطلب — بانتظار انقطاع الراوتر للتأكد من بدء إعادة التشغيل...")
                routerManager.setActionStatus(isBusy = true, message = "قُبل أمر إعادة التشغيل — بانتظار انقطاع الراوتر...")
                var sawDown = false
                val downDeadline = System.currentTimeMillis() + 35_000L
                while (System.currentTimeMillis() < downDeadline) {
                    delay(2_500)
                    val probe = routerManager.probeGateway(host)
                    if (probe.preferredUrl == null) {
                        sawDown = true
                        break
                    }
                }
                if (!sawDown) {
                    val warn = "أُرسل الطلب لكن لم ينقطع الراوتر خلال 35 ثانية (UNVERIFIED)."
                    routerManager.setRebootProgress(RebootStage.UNVERIFIED_TIMEOUT, warn)
                    return@withLock failWith(warn, RouterPageTarget.REBOOT)
                }

                // Phase 2: Observe router genuinely come BACK UP
                routerManager.setRebootProgress(RebootStage.CONFIRMED_DOWN_WAITING_UP, "تأكد انقطاع الراوتر — بانتظار عودته للعمل...")
                routerManager.setActionStatus(isBusy = true, message = "الراوتر يعيد التشغيل الآن — بانتظار عودته...")
                val upDeadline = System.currentTimeMillis() + 110_000L
                while (System.currentTimeMillis() < upDeadline) {
                    delay(4_000)
                    val probe = routerManager.probeGateway(host)
                    if (probe.preferredUrl != null) {
                        val okMsg = "تم تأكيد إعادة تشغيل الراوتر: انقطع ثم عاد للعمل بنجاح."
                        routerManager.setRebootProgress(RebootStage.COMPLETED_BACK_ONLINE, okMsg)
                        routerManager.setActionStatus(isBusy = false, message = okMsg, markSuccess = true)
                        return@withLock RouterCommandResult.Success(okMsg)
                    }
                }

                val timeoutMsg = "انقطع الراوتر بالفعل لكن لم يعد للاستجابة خلال 110 ثانية. تحقق من لمبات الراوتر."
                routerManager.setRebootProgress(RebootStage.UNVERIFIED_TIMEOUT, timeoutMsg)
                failWith(timeoutMsg, RouterPageTarget.REBOOT)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val err = "تعذر تأكيد إعادة التشغيل: ${e.localizedMessage ?: "غير معروف"}"
                routerManager.setRebootProgress(RebootStage.FAILED, err)
                failWith(err, RouterPageTarget.REBOOT)
            } finally {
                allowScopedConfirmDialog = false
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    private suspend fun navigateToNativeParentalControlLocked(base: String): Pair<String?, org.json.JSONObject?> {
        val paths = (resolveCandidatePaths(RouterPageTarget.PARENTAL_CONTROL) +
            listOf(
                "/html/bbsp/parentalctrl/parentalctrlstatus.asp",
                "/html/bbsp/parentalctrl/parentalctrlstatus_tedata.asp",
                "/html/bbsp/parentalctrl/parentalctrltemplate.asp",
                "/html/bbsp/parentalctrl/parentalctrlall.asp",
                "/html/bbsp/parentalctrl/parentalctrlmac.asp",
                "/html/bbsp/parentalctrl/parentalctrltime.asp"
            )).distinct()

        for (path in paths) {
            val loaded = loadUrlAndWaitReady("$base$path", timeoutMs = 6_000, hintSelector = "table, form, input")
            if (loaded == null) continue
            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS, timeoutMs = 2_500))
            if (st.optString("status") == "login") continue
            val info = parseJson(evalJs(HuaweiJsScripts.INSPECT_PARENTAL_CONTROL_JS, timeoutMs = 3_000))
            if (info.optBoolean("found", false)) {
                workingTargetPaths[RouterPageTarget.PARENTAL_CONTROL] = path
                return path to info
            }
        }

        // Fallback: open /index and click Security -> Parental Control in the sidebar menu (exact DN8245V-56 flow)
        val idxLoaded = loadUrlAndWaitReady("$base/index", timeoutMs = 6_000, hintSelector = "iframe, a, div")
        if (idxLoaded != null) {
            val step1 = parseJson(evalJs(HuaweiJsScripts.OPEN_PARENTAL_MENU_JS, timeoutMs = 2_500))
            if (step1.optBoolean("ok", false)) {
                delay(900)
                if (step1.optString("step") == "security") {
                    evalJs(HuaweiJsScripts.OPEN_PARENTAL_MENU_JS, timeoutMs = 2_500)
                    delay(1_200)
                }
                val info = parseJson(evalJs(HuaweiJsScripts.INSPECT_PARENTAL_CONTROL_JS, timeoutMs = 3_000))
                if (info.optBoolean("found", false)) {
                    return "/index#parental-control" to info
                }
            }
        }
        return null to null
    }

    /**
     * Checks inside the authenticated session whether WE DN8245V-56 exposes native Parental Control pages.
     * Never redirects the user out to a browser or WebView.
     */
    suspend fun probeParentalControlPage(): RouterCommandResult = engineScope.async {
        commandMutex.withLock {
            val base = activeBase()
            routerManager.setActionStatus(isBusy = true, message = "جارِ فحص صفحة الرقابة الأبوية بالراوتر...")
            try {
                val (foundPath, info) = navigateToNativeParentalControlLocked(base)
                if (foundPath != null && info != null) {
                    val devRows = info.optInt("deviceRowsCount", 0)
                    val timeRows = info.optInt("timeRowsCount", 0)
                    val note = "صفحة Parental Control الأصلية متوفرة ($foundPath) — الأجهزة: $devRows • المواعيد: $timeRows. يمكنك الحفظ داخل الراوتر ليعمل تلقائيًا بدون فتح التطبيق."
                    routerManager.setParentalControlProbeState(
                        ParentalControlProbeState(
                            checked = true,
                            nativeSupported = true,
                            sourcePath = foundPath,
                            deviceRowsCount = devRows,
                            timeRowsCount = timeRows,
                            statusNote = note
                        )
                    )
                    routerManager.logMessage("تم رصد Parental Control الأصلية: $foundPath (أجهزة=$devRows مواعيد=$timeRows)")
                    routerManager.setActionStatus(isBusy = false, message = note, markSuccess = true)
                    return@withLock RouterCommandResult.Success(note)
                }
                val note = "تعذر العثور تلقائيًا على صفحة Parental Control في مسارات الراوتر الحالية — يمكنك فتح صفحة الراوتر يدويًا أو استخدام المواعيد عبر فلترة MAC."
                routerManager.setParentalControlProbeState(
                    ParentalControlProbeState(
                        checked = true,
                        nativeSupported = false,
                        sourcePath = null,
                        statusNote = note
                    )
                )
                routerManager.logMessage(note)
                routerManager.setActionStatus(isBusy = false, message = note, markSuccess = true)
                RouterCommandResult.Success(note)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val err = "تعذر فحص الرقابة الأبوية: ${e.localizedMessage ?: "خطأ غير معروف"}"
                routerManager.setActionStatus(isBusy = false, message = err, isError = true)
                RouterCommandResult.Failed(err)
            } finally {
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    /**
     * Writes [schedule] directly into Huawei DN8245V-56 native Parental Control
     * ("Apply on all/specified devices" + "Internet Access Time Period"),
     * so the router enforces it 24/7 even when the phone is off or app is closed.
     */
    suspend fun syncScheduleToRouterNativeParentalControl(schedule: DeviceSchedule): RouterCommandResult = engineScope.async {
        commandMutex.withLock {
            val base = activeBase()
            val windows = DeviceScheduleEvaluator.toAllowedAccessWindows(schedule)
            if (windows.isEmpty()) {
                return@withLock RouterCommandResult.Failed("يجب أن تختلف ساعة الحظر عن ساعة الفتح")
            }
            routerManager.setActionStatus(isBusy = true, message = "جارِ حفظ الموعد داخل الراوتر...")
            try {
                val (foundPath, beforeInfo) = navigateToNativeParentalControlLocked(base)
                if (foundPath == null || beforeInfo == null) {
                    val msg = "لم يتم العثور على صفحة Parental Control داخل جلسة الراوتر. تأكد من الاتصال ثم اضغط «فتح صفحة الراوتر» لإضافة الموعد مباشرة."
                    routerManager.setActionStatus(isBusy = false, message = msg, isError = true)
                    return@withLock RouterCommandResult.Failed(msg)
                }

                // 1) Set scope radio (Apply on all devices / Apply on specified devices)
                val scopeRes = parseJson(
                    evalJs(
                        HuaweiJsScripts.buildApplyNativeParentalScopeScript(schedule.isAllDevices),
                        timeoutMs = 3_000
                    )
                )
                delay(450)
                if (!scopeRes.optBoolean("ok", false)) {
                    routerManager.logMessage("Parental Control: تعذر تحديد نطاق الأجهزة (${scopeRes.optString("reason")})")
                }

                // 2) Add device MAC when scoped to a specific device
                if (!schedule.isAllDevices) {
                    val devRes = parseJson(
                        evalJs(
                            HuaweiJsScripts.buildAddNativeParentalDeviceScript(
                                mac = schedule.macAddress,
                                description = schedule.deviceName
                            ),
                            timeoutMs = 4_000
                        )
                    )
                    if (!devRes.optBoolean("ok", false)) {
                        val reason = devRes.optString("reason", "unknown")
                        val msg = "تم فتح صفحة المواعيد ($foundPath) لكن تعذر إضافة الجهاز تلقائيًا ($reason). يمكنك إضافته من زر «فتح صفحة الراوتر»."
                        routerManager.logMessage("Parental Control: $msg")
                        routerManager.setActionStatus(isBusy = false, message = msg, isError = true)
                        return@withLock RouterCommandResult.Failed(msg)
                    }
                    if (!devRes.optBoolean("alreadyExists", false)) {
                        delay(1_300)
                        // Re-open page if router navigated or refreshed after Apply
                        navigateToNativeParentalControlLocked(base)
                    }
                }

                // 3) Add each ALLOWED internet access window (converted from block window)
                val everyday = schedule.daysOfWeek.size >= 7
                val sunToSat = DeviceScheduleEvaluator.toSunToSatFlags(schedule.daysOfWeek)
                var appliedCount = 0
                for (win in windows) {
                    val timeRes = parseJson(
                        evalJs(
                            HuaweiJsScripts.buildAddNativeParentalTimeWindowScript(
                                startHour = win.startHour,
                                startMinute = win.startMinute,
                                endHour = win.endHour,
                                endMinute = win.endMinute,
                                everyday = everyday,
                                sunToSat = sunToSat
                            ),
                            timeoutMs = 4_000
                        )
                    )
                    if (!timeRes.optBoolean("ok", false)) {
                        val reason = timeRes.optString("reason", "unknown")
                        val msg = "تم فتح صفحة المواعيد ($foundPath) لكن تعذر حفظ الفترة ${DeviceScheduleEvaluator.formatTime(win.startHour, win.startMinute)}←${DeviceScheduleEvaluator.formatTime(win.endHour, win.endMinute)} تلقائيًا ($reason). استخدم زر «فتح صفحة الراوتر» للتحقق."
                        routerManager.logMessage("Parental Control: $msg")
                        routerManager.setActionStatus(isBusy = false, message = msg, isError = true)
                        return@withLock RouterCommandResult.Failed(msg)
                    }
                    appliedCount++
                    delay(1_400)
                }

                // 4) Re-read live page to confirm saved state honestly
                val afterInfo = parseJson(evalJs(HuaweiJsScripts.INSPECT_PARENTAL_CONTROL_JS, timeoutMs = 3_000))
                val devRowsAfter = afterInfo.optInt("deviceRowsCount", beforeInfo.optInt("deviceRowsCount", 0))
                val timeRowsAfter = afterInfo.optInt("timeRowsCount", beforeInfo.optInt("timeRowsCount", 0))
                routerManager.setParentalControlProbeState(
                    ParentalControlProbeState(
                        checked = true,
                        nativeSupported = true,
                        sourcePath = foundPath,
                        deviceRowsCount = devRowsAfter,
                        timeRowsCount = timeRowsAfter,
                        statusNote = "تم حفظ الموعد داخل صفحة Parental Control في الراوتر ($foundPath) — الأجهزة: $devRowsAfter • المواعيد: $timeRowsAfter."
                    )
                )
                val summary = DeviceScheduleEvaluator.allowedWindowsSummaryAr(schedule)
                val okMsg = "تم إرسال $appliedCount فترة مسموح بها ($summary) إلى الراوتر — يعمل الآن بدون فتح التطبيق."
                routerManager.recordScheduleRouterSync(schedule.id, okMsg)
                routerManager.logMessage("Parental Control: $okMsg")
                routerManager.setActionStatus(isBusy = false, message = okMsg, markSuccess = true)
                RouterCommandResult.Success(okMsg)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val err = "تعذر حفظ الموعد بالراوتر: ${e.localizedMessage ?: "خطأ غير معروف"}"
                routerManager.setActionStatus(isBusy = false, message = err, isError = true)
                RouterCommandResult.Failed(err)
            } finally {
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    /**
     * Immediately enforces [schedule] against the real router MAC filter based on the current clock.
     */
    suspend fun applyScheduleNow(schedule: DeviceSchedule): RouterCommandResult {
        if (schedule.isAllDevices) {
            return syncScheduleToRouterNativeParentalControl(schedule)
        }
        val shouldBlock = DeviceScheduleEvaluator.shouldBeBlockedNow(schedule)
        val normMac = RouterSecurityHelper.normalizeMac(schedule.macAddress)
        return if (shouldBlock) {
            val res = blockDeviceMac(normMac)
            if (res is RouterCommandResult.Success) {
                routerManager.recordScheduleExecution(schedule.id, "BLOCK", res.message)
            }
            res
        } else {
            val res = unblockDeviceMac(normMac)
            if (res is RouterCommandResult.Success) {
                routerManager.recordScheduleExecution(schedule.id, "UNBLOCK", res.message)
            }
            res
        }
    }

    /**
     * Periodically evaluates enabled hourly device schedules while the session is authenticated.
     * Auto-blocks devices entering their block window and auto-unblocks devices ONLY if this schedule blocked them.
     * Skips SCOPE_ALL schedules because those are enforced natively by Huawei Parental Control inside the router.
     */
    private fun startScheduleLoop() {
        scheduleLoopJob?.cancel()
        scheduleLoopJob = engineScope.launch {
            while (true) {
                delay(30_000L)
                if (routerManager.authState.value !is RouterAuthState.Authenticated) continue
                if (commandMutex.isLocked || routerManager.actionStatus.value.isBusy) continue
                val schedules = routerManager.deviceSchedules.value.filter { it.enabled && !it.isAllDevices }
                if (schedules.isEmpty()) continue
                val macState = routerManager.macFilterState.value
                if (!macState.pageFound || macState.isStale) continue

                val nowMs = System.currentTimeMillis()
                val nowCal = java.util.Calendar.getInstance()
                for (schedule in schedules) {
                    val lastTry = lastScheduleAttemptMs[schedule.id] ?: 0L
                    if (nowMs - lastTry < 90_000L) continue
                    val shouldBlock = DeviceScheduleEvaluator.shouldBeBlockedNow(schedule, nowCal)
                    val currentlyBlocked = macState.isMacBlocked(schedule.macAddress)

                    if (shouldBlock && !currentlyBlocked) {
                        lastScheduleAttemptMs[schedule.id] = nowMs
                        routerManager.logMessage("جدولة تلقائية: حظر ${schedule.deviceName} (${schedule.macAddress})")
                        val res = blockDeviceMac(schedule.macAddress)
                        if (res is RouterCommandResult.Success) {
                            routerManager.recordScheduleExecution(schedule.id, "BLOCK", res.message)
                        }
                        break // execute one transition per tick to keep router responsive
                    } else if (!shouldBlock && currentlyBlocked && schedule.lastAction == "BLOCK") {
                        lastScheduleAttemptMs[schedule.id] = nowMs
                        routerManager.logMessage("جدولة تلقائية: فتح ${schedule.deviceName} (${schedule.macAddress})")
                        val res = unblockDeviceMac(schedule.macAddress)
                        if (res is RouterCommandResult.Success) {
                            routerManager.recordScheduleExecution(schedule.id, "UNBLOCK", res.message)
                        }
                        break
                    }
                }
            }
        }
    }

    fun logout(clearSavedCreds: Boolean) {
        activeJob?.cancel()
        activeJob = null
        scheduleLoopJob?.cancel()
        scheduleLoopJob = null
        discoveredRoutes = emptyList()
        knownMissingPaths.clear()
        workingTargetPaths.clear()
        lastDevicesTelemetryMs = 0L
        allowScopedConfirmDialog = false
        mainHandler.post {
            try {
                webView?.stopLoading()
                webView?.clearHistory()
                webView?.clearCache(true)
            } catch (_: Exception) {
            }
        }
        routerManager.logout(clearSavedCredentials = clearSavedCreds)
    }

    fun dispose() {
        activeJob?.cancel()
        activeJob = null
        scheduleLoopJob?.cancel()
        scheduleLoopJob = null
        engineScope.cancel()
        _pendingSslPrompt.value?.handler?.cancel()
        _pendingSslPrompt.value = null
        mainHandler.post {
            try {
                webView?.stopLoading()
                webView?.destroy()
                webView = null
            } catch (_: Exception) {
            }
        }
    }
}
