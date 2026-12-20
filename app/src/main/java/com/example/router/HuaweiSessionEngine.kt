package com.example.router

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * Single persistent authenticated WebView session engine for WE Huawei DN8245V-56.
 * Runs all commands inside an engine-owned SupervisorJob scope so screen transitions
 * (e.g. LoginScreen -> MainScreen or switching tabs) NEVER cancel an active sync or leave
 * spinners stuck.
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
    private var webView: WebView? = null

    private val _pendingSslPrompt = MutableStateFlow<SslErrorPrompt?>(null)
    val pendingSslPrompt: StateFlow<SslErrorPrompt?> = _pendingSslPrompt.asStateFlow()

    @Volatile
    private var currentHost: String = "192.168.1.1"
    @Volatile
    private var lastJsAlert: String? = null
    @Volatile
    private var lastMainFrameError: String? = null
    @Volatile
    private var onPageReadyCallback: ((String?) -> Unit)? = null
    @Volatile
    private var autoConfirmJsDialogs: Boolean = true
    @Volatile
    private var discoveredRoutes: List<Pair<String, String>> = emptyList()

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

            // Give the headless session WebView real layout bounds so getBoundingClientRect()
            // reports real dimensions and Chromium does not throttle timers/scripts.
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
                    if (!message.isNullOrBlank()) {
                        lastJsAlert = message.trim()
                        routerManager.logMessage("تنبيه من الراوتر: ${message.trim()}")
                    }
                    result?.confirm()
                    return true
                }

                override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    if (!message.isNullOrBlank()) {
                        lastJsAlert = message.trim()
                        routerManager.logMessage("تأكيد من الراوتر: ${message.trim()}")
                    }
                    if (autoConfirmJsDialogs) result?.confirm() else result?.cancel()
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

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url.isNullOrBlank() || url.startsWith("chrome-error://") || url.startsWith("about:")) {
                        return
                    }
                    val cb = onPageReadyCallback
                    if (cb != null) {
                        onPageReadyCallback = null
                        cb(url)
                    }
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
                        val cb = onPageReadyCallback
                        if (cb != null) {
                            onPageReadyCallback = null
                            cb(null)
                        }
                    }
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
        onPageReadyCallback?.invoke(null)
        onPageReadyCallback = null
    }

    fun cancelCurrentOperation() {
        activeJob?.cancel()
        activeJob = null
        onPageReadyCallback?.invoke(null)
        onPageReadyCallback = null
        mainHandler.post {
            try {
                webView?.stopLoading()
            } catch (_: Exception) {
            }
        }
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
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private suspend fun loadUrlAndWait(url: String, timeoutMs: Long = 10_000): String? {
        lastMainFrameError = null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                onPageReadyCallback = { loadedUrl ->
                    if (cont.isActive) cont.resume(loadedUrl)
                }
                cont.invokeOnCancellation { onPageReadyCallback = null }
                mainHandler.post {
                    try {
                        ensureWebViewOnMain().loadUrl(url)
                    } catch (_: Exception) {
                        onPageReadyCallback = null
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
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

    /**
     * Launches login on the engine's own SupervisorJob scope so transitioning from LoginScreen
     * to MainScreen does NOT cancel the initial background data sync.
     */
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
        val job = engineScope.launch {
            syncAllData()
        }
        activeJob = job
    }

    fun launchRefreshSection(target: RouterPageTarget) {
        if (routerManager.actionStatus.value.isBusy) return
        val job = engineScope.launch {
            refreshSection(target)
        }
        activeJob = job
    }

    suspend fun login(
        host: String,
        username: String,
        password: String,
        rememberCredentials: Boolean,
        forceHttp: Boolean = false
    ) {
        val deferred = engineScope.async {
            loginInternal(host, username, password, rememberCredentials, forceHttp)
        }
        activeJob = deferred
        deferred.await()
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
            var loadedUrl = loadUrlAndWait(initialUrl, timeoutMs = 14_000)

            // If HTTPS failed, automatically fall back to HTTP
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
                    loadedUrl = loadUrlAndWait(httpUrl, timeoutMs = 14_000)
                }
            }

            // Wait cleanly if user is deciding on SSL certificate dialog
            var sslWaitLoops = 0
            while (_pendingSslPrompt.value != null && sslWaitLoops < 60) {
                delay(500)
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
                            "تعذر تحميل صفحة الراوتر ($err). تأكد من اتصال الواي فاي وإيقاف أي VPN.",
                            canRetryWithHttp = !initialUrl.startsWith("http://")
                        )
                    )
                }
                return@withLock
            }

            delay(700)
            val initialState = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            val initStatus = initialState.optString("status", "unknown")
            val initOrigin = resolveOrigin(loadedUrl ?: initialState.optString("url"), initialUrl)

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
            val submitObj = parseJson(evalJs(HuaweiJsScripts.buildLoginScript(username.trim(), password, autoSubmit = true)))
            val filled = submitObj.optBoolean("filled", false)
            val submitted = submitObj.optBoolean("submitted", false)
            val method = submitObj.optString("method", "")
            val reason = submitObj.optString("reason", "")
            routerManager.logMessage("إرسال الدخول: filled=$filled submitted=$submitted method=$method reason=$reason")

            if (submitObj.optBoolean("hasCaptcha", false)) {
                routerManager.setAuthState(
                    RouterAuthState.Error("صفحة الراوتر تعرض رمز تحقق (Captcha). اضغط «تسجيل الدخول يدويًا» لإدخال الرمز.")
                )
                return@withLock
            }
            if (!filled || !submitted) {
                val title = submitObj.optString("title", "").ifBlank { reason }
                routerManager.setAuthState(
                    RouterAuthState.Error("تعذر إرسال نموذج الدخول تلقائيًا ($title). جرّب «تسجيل الدخول يدويًا».")
                )
                return@withLock
            }

            // Poll up to ~12 seconds until Huawei DN8245V-56 confirms authentication or returns an error
            for (attempt in 1..10) {
                delay(1200)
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
        val raw = evalJs(HuaweiJsScripts.DISCOVER_MENU_ROUTES_JS, timeoutMs = 8_000)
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
            routerManager.logMessage("تم اكتشاف ${discoveredRoutes.size} مسار فعلي داخل قائمة الراوتر")
        }
    }

    private fun resolveCandidatePaths(target: RouterPageTarget): List<String> {
        val dynamicMatches = discoveredRoutes
            .filter { (path, label) ->
                val hay = "$path $label".lowercase()
                target.keywords.any { kw -> hay.contains(kw.lowercase()) }
            }
            .map { it.first }
            .filter { path ->
                val low = path.lowercase()
                when (target) {
                    RouterPageTarget.WIFI_5 -> low.contains("5g") || low.contains("wlan5") || low.contains("wlanbasic") || low.contains("wlaninfo")
                    RouterPageTarget.WIFI_24 -> low.contains("2g") || low.contains("2.4") || low.contains("wlanbasic") || low.contains("wlaninfo")
                    RouterPageTarget.CONNECTED_DEVICES -> low.contains("userdev") || low.contains("dhcp") || low.contains("lanuser") || low.contains("laninfo")
                    RouterPageTarget.MAC_FILTER -> low.contains("mac")
                    RouterPageTarget.DEVICE_INFO -> low.contains("device") || low.contains("devinfo") || low.contains("waninfo") || low.contains("dsl") || low.contains("status")
                    else -> true
                }
            }
        return (dynamicMatches + target.candidatePaths).distinct().take(7)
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
        // Discover exact menu routes BEFORE leaving the authenticated home shell!
        delay(600)
        discoverMenuRoutesUnlocked()
        // Also try reading any live data already visible on the authenticated landing page
        val homeData = evalJs(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS)
        if (parseJson(homeData).optInt("extractedFieldsCount", 0) > 0) {
            routerManager.applyExtractedRouterJson(homeData)
        }

        routerManager.setAuthState(
            RouterAuthState.Authenticated(gatewayIp = host, baseUrl = origin, username = username)
        )
        routerManager.logMessage("تم الدخول بنجاح إلى جلسة الراوتر الدائمة ($origin)")

        // Runs right inside engineScope — survives LoginScreen leaving composition!
        syncAllDataUnlocked()
    }

    suspend fun syncAllData(): RouterCommandResult = engineScope.async {
        commandMutex.withLock {
            syncAllDataUnlocked()
        }
    }.also { activeJob = it }.await()

    private suspend fun syncAllDataUnlocked(): RouterCommandResult {
        val base = activeBase()
        routerManager.setExtracting(true)
        routerManager.setActionStatus(isBusy = true, message = "جارِ سحب بيانات الراوتر الحية...")

        try {
            // If routes haven't been discovered yet (e.g. after manual console login), discover them now
            if (discoveredRoutes.isEmpty()) {
                loadUrlAndWait("$base/index.asp", timeoutMs = 8_000)
                delay(500)
                discoverMenuRoutesUnlocked()
            }

            val targets = listOf(
                RouterPageTarget.DEVICE_INFO to "جارِ قراءة معلومات الجهاز وخط VDSL2...",
                RouterPageTarget.CONNECTED_DEVICES to "جارِ قراءة الأجهزة المتصلة بالراوتر...",
                RouterPageTarget.WIFI_24 to "جارِ قراءة إعدادات واي فاي 2.4GHz...",
                RouterPageTarget.WIFI_5 to "جارِ قراءة إعدادات واي فاي 5GHz...",
                RouterPageTarget.MAC_FILTER to "جارِ قراءة قواعد الحظر (MAC Filter)..."
            )

            var allRedirectedToLogin = true
            var anySectionSucceeded = false

            for ((target, statusText) in targets) {
                routerManager.setActionStatus(isBusy = true, message = statusText)
                val result = visitAndExtractUnlocked(base, target)
                when (result) {
                    is RouterCommandResult.Success -> {
                        allRedirectedToLogin = false
                        anySectionSucceeded = true
                    }
                    is RouterCommandResult.Failed -> {
                        allRedirectedToLogin = false
                    }
                    is RouterCommandResult.SessionExpired -> {
                        // Only abort immediately if we haven't had a single non-login page yet on the 2nd check
                        if (target == RouterPageTarget.DEVICE_INFO) {
                            // Double check root page before concluding session truly expired
                            loadUrlAndWait("$base/", timeoutMs = 8_000)
                            delay(500)
                            val rootSt = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
                            if (rootSt.optString("status") == "login") {
                                routerManager.setActionStatus(
                                    isBusy = false,
                                    message = "انتهت جلسة الراوتر — سجل الدخول مجددًا.",
                                    isError = true
                                )
                                routerManager.logout(clearSavedCredentials = false)
                                return RouterCommandResult.SessionExpired()
                            } else {
                                allRedirectedToLogin = false
                            }
                        }
                    }
                }
            }

            if (allRedirectedToLogin) {
                routerManager.setActionStatus(
                    isBusy = false,
                    message = "انتهت جلسة الراوتر — سجل الدخول مجددًا.",
                    isError = true
                )
                routerManager.logout(clearSavedCredentials = false)
                return RouterCommandResult.SessionExpired()
            }

            val devCount = routerManager.connectedDevices.value.size
            val bandCount = routerManager.liveWifiBands.value.size
            val info = routerManager.liveRouterInfo.value
            val hasLineOrDevice = info.routerModel != null || info.softwareVersion != null ||
                info.downstreamRateKbps != null || info.snrDownDb != null || info.wanIp != null

            return if (anySectionSucceeded || hasLineOrDevice || devCount > 0 || bandCount > 0) {
                val summary = "تم السحب: $devCount جهاز • $bandCount شبكة واي فاي" +
                    if (hasLineOrDevice) " • بيانات الجهاز والخط متاحة" else ""
                routerManager.setActionStatus(isBusy = false, message = summary, markSuccess = true)
                RouterCommandResult.Success(summary)
            } else {
                val missMsg = "تم الاتصال بالجلسة لكن لم يتطابق هيكل الصفحات في هذا الإصدار. افتح «سجل التشخيص» لمعرفة المسارات التي استجاب لها الراوتر."
                routerManager.setActionStatus(isBusy = false, message = missMsg, isError = true)
                RouterCommandResult.Failed(missMsg, fallbackTarget = RouterPageTarget.DEVICE_INFO)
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
                val res = visitAndExtractUnlocked(base, target)
                when (res) {
                    is RouterCommandResult.Success ->
                        routerManager.setActionStatus(isBusy = false, message = res.message, markSuccess = true)
                    is RouterCommandResult.SessionExpired -> {
                        routerManager.setActionStatus(isBusy = false, message = res.message, isError = true)
                        routerManager.logout(clearSavedCredentials = false)
                    }
                    is RouterCommandResult.Failed ->
                        routerManager.setActionStatus(isBusy = false, message = res.message, isError = true)
                }
                res
            } catch (ce: CancellationException) {
                routerManager.setActionStatus(isBusy = false, message = "تم إلغاء التحديث.")
                throw ce
            } catch (e: Exception) {
                val err = "تعذر تحديث ${target.titleAr}: ${e.localizedMessage ?: "خطأ غير معروف"}"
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

    private suspend fun tryFetchDevicesViaAjaxUnlocked(): Int {
        evalJs(HuaweiJsScripts.START_AJAX_DEVICE_FETCH_JS)
        for (i in 1..8) {
            delay(400)
            val obj = parseJson(evalJs(HuaweiJsScripts.READ_AJAX_DEVICE_FETCH_JS))
            if (!obj.optBoolean("pending", false)) {
                val devs: JSONArray? = obj.optJSONArray("devices")
                val src = obj.optString("source", "none")
                if (devs != null && devs.length() > 0) {
                    val wrapped = JSONObject().put("devices", devs).put("docsScanned", 1).put("rowsScanned", devs.length())
                    routerManager.applyExtractedRouterJson(wrapped.toString())
                    routerManager.logMessage("تم سحب ${devs.length()} جهاز عبر واجهة الراوتر الداخلية ($src)")
                    return devs.length()
                }
                routerManager.logMessage("فحص XHR للأجهزة لم يعثر على بيانات ($src)")
                return 0
            }
        }
        return 0
    }

    private suspend fun visitAndExtractUnlocked(base: String, target: RouterPageTarget): RouterCommandResult {
        val paths = resolveCandidatePaths(target)
        var extractedSomething = false
        var loginHitCount = 0

        for (path in paths) {
            val url = "$base$path"
            val loaded = loadUrlAndWait(url, timeoutMs = 9_000)
            if (loaded == null && lastMainFrameError != null) {
                routerManager.logMessage("تخطي المسار $path ($lastMainFrameError)")
                continue
            }

            // Poll up to ~2.8s for AJAX-rendered tables/variables inside Huawei DN8245V-56 pages
            var bestRaw: String? = null
            var bestObj = JSONObject()
            var isLoginRedirect = false

            for (poll in 1..6) {
                delay(if (poll == 1) 450L else 450L)
                val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
                if (st.optString("status") == "login") {
                    isLoginRedirect = true
                    break
                }
                val raw = evalJs(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS)
                val obj = parseJson(raw)
                if (!obj.has("error")) {
                    val count = obj.optInt("extractedFieldsCount", 0)
                    val prevBest = bestObj.optInt("extractedFieldsCount", 0)
                    if (count >= prevBest) {
                        bestRaw = raw
                        bestObj = obj
                    }
                    if (count > 0 && poll >= 2) break
                }
            }

            if (isLoginRedirect) {
                loginHitCount++
                routerManager.logMessage("تحويل لصفحة الدخول عند فتح $path")
                continue
            }

            val fieldsFound = bestObj.optInt("extractedFieldsCount", 0)
            val rows = bestObj.optInt("rowsScanned", 0)
            val pairs = bestObj.optInt("pairsScanned", 0)
            val title = bestObj.optString("pageTitle", "").ifBlank { "-" }
            routerManager.logMessage("فحص $path -> حقول=$fieldsFound صفوف=$rows أزواج=$pairs عنوان=$title")

            if (bestRaw != null && fieldsFound > 0) {
                routerManager.applyExtractedRouterJson(bestRaw)
                extractedSomething = true
                // For DEVICE_INFO we scan multiple pages (deviceinfo + waninfo + dslinfo)
                if (target != RouterPageTarget.DEVICE_INFO) break
            }
        }

        // For CONNECTED_DEVICES, also try Huawei's real same-origin GetLanUserDevInfo.asp XHR endpoint!
        if (target == RouterPageTarget.CONNECTED_DEVICES && routerManager.connectedDevices.value.isEmpty()) {
            val ajaxDevs = tryFetchDevicesViaAjaxUnlocked()
            if (ajaxDevs > 0) extractedSomething = true
        }

        return when {
            extractedSomething -> RouterCommandResult.Success("تم قراءة ${target.titleAr} من الراوتر بنجاح")
            paths.isNotEmpty() && loginHitCount == paths.size -> RouterCommandResult.SessionExpired()
            else -> RouterCommandResult.Failed(
                message = "لم يعثر التطبيق على بيانات ${target.titleAr} في إصدار السوفت وير الحالي.",
                fallbackTarget = target
            )
        }
    }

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
            routerManager.setActionStatus(isBusy = true, message = "جارِ تطبيق إعدادات واي فاي $bandLabel على الراوتر...")
            try {
                for (path in resolveCandidatePaths(target)) {
                    loadUrlAndWait("$base$path", timeoutMs = 10_000)
                    delay(700)
                    val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
                    if (st.optString("status") == "login") {
                        continue
                    }
                    lastJsAlert = null
                    val applyRaw = evalJs(
                        HuaweiJsScripts.buildApplyWifiScript(newSsid, newPassword, enabled, hidden)
                    )
                    val resObj = parseJson(applyRaw)
                    if (resObj.optBoolean("ok", false)) {
                        delay(1800)
                        val verifyRaw = evalJs(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS)
                        routerManager.applyExtractedRouterJson(verifyRaw)
                        val alertMsg = lastJsAlert?.trim()
                        val msg = if (!alertMsg.isNullOrBlank()) {
                            "تم إرسال إعدادات $bandLabel — رسالة الراوتر: $alertMsg"
                        } else {
                            "تم تطبيق إعدادات واي فاي $bandLabel على الراوتر فعليًا"
                        }
                        routerManager.setActionStatus(isBusy = false, message = msg, markSuccess = true)
                        return@withLock RouterCommandResult.Success(msg)
                    }
                }
                val failMsg = "لم تتطابق حقول واي فاي $bandLabel مع هذا الإصدار من السوفت وير. يمكنك التعديل من الصفحة الاحتياطية."
                routerManager.setActionStatus(isBusy = false, message = failMsg, isError = true)
                RouterCommandResult.Failed(failMsg, fallbackTarget = target)
            } catch (ce: CancellationException) {
                routerManager.setActionStatus(isBusy = false, message = "تم إلغاء تعديل الواي فاي.")
                throw ce
            } catch (e: Exception) {
                val err = "تعذر تطبيق إعدادات الواي فاي: ${e.localizedMessage ?: "غير معروف"}"
                routerManager.setActionStatus(isBusy = false, message = err, isError = true)
                RouterCommandResult.Failed(err, fallbackTarget = target)
            } finally {
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    suspend fun rebootRouter(): RouterCommandResult = engineScope.async {
        commandMutex.withLock {
            val base = activeBase()
            routerManager.setActionStatus(isBusy = true, message = "جارِ إرسال أمر إعادة التشغيل الحقيقي للراوتر...")
            autoConfirmJsDialogs = true
            try {
                for (path in resolveCandidatePaths(RouterPageTarget.REBOOT)) {
                    loadUrlAndWait("$base$path", timeoutMs = 10_000)
                    delay(600)
                    val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
                    if (st.optString("status") == "login") continue
                    lastJsAlert = null
                    val resObj = parseJson(evalJs(HuaweiJsScripts.TRIGGER_REBOOT_JS))
                    if (resObj.optBoolean("ok", false)) {
                        val msg = "تم إرسال أمر إعادة التشغيل الفعلي لراوتر Huawei DN8245V-56. سيعود الإنترنت خلال دقيقة تقريبًا."
                        routerManager.logMessage(msg)
                        routerManager.setActionStatus(isBusy = false, message = msg, markSuccess = true)
                        return@withLock RouterCommandResult.Success(msg)
                    }
                }
                val failMsg = "تعذر العثور على زر إعادة التشغيل تلقائيًا. يمكنك فتح صفحة إعادة التشغيل الاحتياطية."
                routerManager.setActionStatus(isBusy = false, message = failMsg, isError = true)
                RouterCommandResult.Failed(failMsg, fallbackTarget = RouterPageTarget.REBOOT)
            } catch (ce: CancellationException) {
                routerManager.setActionStatus(isBusy = false, message = "تم إلغاء إعادة التشغيل.")
                throw ce
            } catch (e: Exception) {
                val err = "تعذر إرسال أمر إعادة التشغيل: ${e.localizedMessage ?: "غير معروف"}"
                routerManager.setActionStatus(isBusy = false, message = err, isError = true)
                RouterCommandResult.Failed(err, fallbackTarget = RouterPageTarget.REBOOT)
            } finally {
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    suspend fun blockDeviceMac(macAddress: String): RouterCommandResult = engineScope.async {
        commandMutex.withLock {
            val cleanMac = macAddress.trim().uppercase()
            if (!RouterSecurityHelper.isValidMacAddress(cleanMac)) {
                return@withLock RouterCommandResult.Failed("عنوان MAC غير صالح: $cleanMac")
            }
            val base = activeBase()
            routerManager.setActionStatus(isBusy = true, message = "جارِ إضافة $cleanMac إلى قائمة الحظر...")
            try {
                for (path in resolveCandidatePaths(RouterPageTarget.MAC_FILTER)) {
                    loadUrlAndWait("$base$path", timeoutMs = 10_000)
                    delay(600)
                    val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
                    if (st.optString("status") == "login") continue
                    lastJsAlert = null
                    val resObj = parseJson(evalJs(HuaweiJsScripts.buildAddMacFilterScript(cleanMac)))
                    if (resObj.optBoolean("ok", false)) {
                        delay(1500)
                        val verifyRaw = evalJs(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS)
                        routerManager.applyExtractedRouterJson(verifyRaw)
                        val msg = "تم إرسال قاعدة حظر الجهاز ($cleanMac) للراوتر فعليًا"
                        routerManager.setActionStatus(isBusy = false, message = msg, markSuccess = true)
                        return@withLock RouterCommandResult.Success(msg)
                    }
                }
                val failMsg = "تعذر إضافة قاعدة MAC تلقائيًا لهذا الإصدار. افتح صفحة فلترة MAC الاحتياطية لإتمام الحظر."
                routerManager.setActionStatus(isBusy = false, message = failMsg, isError = true)
                RouterCommandResult.Failed(failMsg, fallbackTarget = RouterPageTarget.MAC_FILTER)
            } catch (ce: CancellationException) {
                routerManager.setActionStatus(isBusy = false, message = "تم إلغاء إضافة قاعدة الحظر.")
                throw ce
            } catch (e: Exception) {
                val err = "تعذر إضافة قاعدة الحظر: ${e.localizedMessage ?: "غير معروف"}"
                routerManager.setActionStatus(isBusy = false, message = err, isError = true)
                RouterCommandResult.Failed(err, fallbackTarget = RouterPageTarget.MAC_FILTER)
            } finally {
                if (routerManager.actionStatus.value.isBusy) {
                    routerManager.setActionStatus(isBusy = false, message = null)
                }
            }
        }
    }.also { activeJob = it }.await()

    fun logout(clearSavedCreds: Boolean) {
        activeJob?.cancel()
        activeJob = null
        discoveredRoutes = emptyList()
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
