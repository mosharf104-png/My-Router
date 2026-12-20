package com.example.router

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * Single persistent authenticated WebView session engine for WE Huawei DN8245V-56.
 * Lives across the entire app session so every tab reads live router data and executes
 * real commands directly inside the app without bouncing the user to the raw router page.
 */
@SuppressLint("SetJavaScriptEnabled")
class HuaweiSessionEngine(
    private val context: Context,
    private val routerManager: RouterManager
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val commandMutex = Mutex()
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

    private fun ensureWebViewOnMain(): WebView {
        webView?.let { return it }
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
                    if (autoConfirmJsDialogs) {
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

    private suspend fun evalJs(script: String): String? = withContext(Dispatchers.Main) {
        val wv = ensureWebViewOnMain()
        withTimeoutOrNull(8_000) {
            suspendCancellableCoroutine { cont ->
                wv.evaluateJavascript(script) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        }
    }

    private suspend fun loadUrlAndWait(url: String, timeoutMs: Long = 14_000): String? {
        lastMainFrameError = null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                onPageReadyCallback = { loadedUrl ->
                    if (cont.isActive) cont.resume(loadedUrl)
                }
                cont.invokeOnCancellation { onPageReadyCallback = null }
                mainHandler.post {
                    ensureWebViewOnMain().loadUrl(url)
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
     * Authenticates directly against the real Huawei DN8245V-56 inside the persistent WebView,
     * keeping the exact authenticated session alive for all in-app reads & controls.
     */
    suspend fun login(
        host: String,
        username: String,
        password: String,
        rememberCredentials: Boolean,
        forceHttp: Boolean = false
    ) = commandMutex.withLock {
        currentHost = host.trim()
        lastJsAlert = null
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
        var loadedUrl = loadUrlAndWait(initialUrl)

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
                loadedUrl = loadUrlAndWait(httpUrl)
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
                RouterAuthState.Error("صفحة الراوتر تعرض رمز تحقق (Captcha). اضغط «فتح صفحة الراوتر مباشرة» لإدخاله يدويًا.")
            )
            return@withLock
        }

        // Fill & submit login form inside the persistent session
        routerManager.setAuthState(RouterAuthState.SubmittingCredentials(currentHost))
        val submitObj = parseJson(evalJs(HuaweiJsScripts.buildLoginScript(username.trim(), password, autoSubmit = true)))
        val filled = submitObj.optBoolean("filled", false)
        val submitted = submitObj.optBoolean("submitted", false)
        val method = submitObj.optString("method", "")
        val reason = submitObj.optString("reason", "")
        routerManager.logMessage("إرسال الدخول: filled=$filled submitted=$submitted method=$method reason=$reason")

        if (submitObj.optBoolean("hasCaptcha", false)) {
            routerManager.setAuthState(
                RouterAuthState.Error("صفحة الراوتر تعرض رمز تحقق (Captcha). اضغط «فتح صفحة الراوتر مباشرة» لإدخال الرمز يدويًا.")
            )
            return@withLock
        }
        if (!filled || !submitted) {
            val title = submitObj.optString("title", "").ifBlank { reason }
            routerManager.setAuthState(
                RouterAuthState.Error("تعذر إرسال نموذج الدخول تلقائيًا ($title). جرّب زر «فتح صفحة الراوتر مباشرة».")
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
                "لم يؤكد الراوتر تسجيل الدخول. تحقق من اسم المستخدم وكلمة المرور خلف الراوتر أو استخدم «فتح صفحة الراوتر مباشرة»."
            )
        )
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
        routerManager.setAuthState(
            RouterAuthState.Authenticated(gatewayIp = host, baseUrl = origin, username = username)
        )
        routerManager.logMessage("تم الدخول بنجاح إلى جلسة الراوتر الدائمة ($origin)")
        // Pull initial real router data silently inside the app!
        syncAllDataUnlocked()
    }

    /**
     * Silently visits all key Huawei DN8245V-56 pages in the background and populates the
     * native Arabic UI with real extracted data — without ever leaving the app.
     */
    suspend fun syncAllData(): RouterCommandResult = commandMutex.withLock {
        syncAllDataUnlocked()
    }

    private suspend fun syncAllDataUnlocked(): RouterCommandResult {
        val base = activeBase()
        routerManager.setExtracting(true)
        routerManager.setActionStatus(isBusy = true, message = "جارِ سحب بيانات الراوتر الحية...")

        val targets = listOf(
            RouterPageTarget.DEVICE_INFO to "جارِ قراءة معلومات الجهاز وخط VDSL2...",
            RouterPageTarget.CONNECTED_DEVICES to "جارِ قراءة الأجهزة المتصلة بالراوتر...",
            RouterPageTarget.WIFI_24 to "جارِ قراءة إعدادات واي فاي 2.4GHz...",
            RouterPageTarget.WIFI_5 to "جارِ قراءة إعدادات واي فاي 5GHz...",
            RouterPageTarget.MAC_FILTER to "جارِ قراءة قواعد الحظر (MAC Filter)..."
        )

        var sessionAlive = true
        for ((target, statusText) in targets) {
            routerManager.setActionStatus(isBusy = true, message = statusText)
            val result = visitAndExtractUnlocked(base, target)
            if (result is RouterCommandResult.SessionExpired) {
                sessionAlive = false
                break
            }
        }

        routerManager.setExtracting(false)
        return if (!sessionAlive) {
            routerManager.setActionStatus(isBusy = false, message = "انتهت جلسة الراوتر — سجل الدخول مجددًا.", isError = true)
            routerManager.logout(clearSavedCredentials = false)
            RouterCommandResult.SessionExpired()
        } else {
            val doneMsg = "تم تحديث بيانات الراوتر الحقيقية بنجاح"
            routerManager.setActionStatus(isBusy = false, message = doneMsg, markSuccess = true)
            RouterCommandResult.Success(doneMsg)
        }
    }

    suspend fun refreshSection(target: RouterPageTarget): RouterCommandResult = commandMutex.withLock {
        val base = activeBase()
        routerManager.setExtracting(true)
        routerManager.setActionStatus(isBusy = true, message = "جارِ تحديث ${target.titleAr}...")
        val res = visitAndExtractUnlocked(base, target)
        routerManager.setExtracting(false)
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
    }

    private suspend fun visitAndExtractUnlocked(base: String, target: RouterPageTarget): RouterCommandResult {
        var extractedSomething = false
        for (path in target.candidatePaths) {
            val url = "$base$path"
            loadUrlAndWait(url, timeoutMs = 10_000)
            delay(500)
            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            if (st.optString("status") == "login") {
                // Only declare session expired if we're genuinely redirected to the login screen
                return RouterCommandResult.SessionExpired()
            }
            val dataRaw = evalJs(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS)
            if (!dataRaw.isNullOrBlank() && dataRaw != "null") {
                val obj = parseJson(dataRaw)
                if (!obj.has("error") && obj.optInt("rowsScanned", 0) > 0) {
                    routerManager.applyExtractedRouterJson(dataRaw)
                    extractedSomething = true
                    // For DEVICE_INFO, scan all candidate paths (deviceinfo + waninfo + dslinfo)
                    if (target != RouterPageTarget.DEVICE_INFO) break
                }
            }
        }
        return if (extractedSomething) {
            RouterCommandResult.Success("تم قراءة ${target.titleAr} من الراوتر بنجاح")
        } else {
            RouterCommandResult.Failed(
                message = "لم يعثر التطبيق على بيانات ${target.titleAr} في إصدار السوفت وير الحالي.",
                fallbackTarget = target
            )
        }
    }

    /**
     * Updates real 2.4GHz or 5GHz Wi-Fi settings directly inside the authenticated Huawei session.
     */
    suspend fun updateWifiSettings(
        bandLabel: String,
        newSsid: String?,
        newPassword: String?,
        enabled: Boolean?,
        hidden: Boolean?
    ): RouterCommandResult = commandMutex.withLock {
        val target = if (bandLabel == "5GHz") RouterPageTarget.WIFI_5 else RouterPageTarget.WIFI_24
        val base = activeBase()
        routerManager.setActionStatus(isBusy = true, message = "جارِ تطبيق إعدادات واي فاي $bandLabel على الراوتر...")

        for (path in target.candidatePaths) {
            loadUrlAndWait("$base$path", timeoutMs = 10_000)
            delay(600)
            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            if (st.optString("status") == "login") {
                routerManager.logout(clearSavedCredentials = false)
                return@withLock RouterCommandResult.SessionExpired()
            }
            lastJsAlert = null
            val applyRaw = evalJs(
                HuaweiJsScripts.buildApplyWifiScript(newSsid, newPassword, enabled, hidden)
            )
            val resObj = parseJson(applyRaw)
            if (resObj.optBoolean("ok", false)) {
                delay(1800)
                // Re-read the page to confirm & sync the updated SSID/flags back into native UI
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
    }

    /**
     * Triggers a real hardware reboot directly via Huawei DN8245V-56 reset.asp inside the app.
     */
    suspend fun rebootRouter(): RouterCommandResult = commandMutex.withLock {
        val base = activeBase()
        routerManager.setActionStatus(isBusy = true, message = "جارِ إرسال أمر إعادة التشغيل الحقيقي للراوتر...")
        autoConfirmJsDialogs = true

        for (path in RouterPageTarget.REBOOT.candidatePaths) {
            loadUrlAndWait("$base$path", timeoutMs = 10_000)
            delay(500)
            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            if (st.optString("status") == "login") {
                routerManager.logout(clearSavedCredentials = false)
                return@withLock RouterCommandResult.SessionExpired()
            }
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
    }

    /**
     * Adds a real MAC address block rule directly inside the authenticated Huawei MAC filter page.
     */
    suspend fun blockDeviceMac(macAddress: String): RouterCommandResult = commandMutex.withLock {
        val cleanMac = macAddress.trim().uppercase()
        if (!RouterSecurityHelper.isValidMacAddress(cleanMac)) {
            return@withLock RouterCommandResult.Failed("عنوان MAC غير صالح: $cleanMac")
        }
        val base = activeBase()
        routerManager.setActionStatus(isBusy = true, message = "جارِ إضافة $cleanMac إلى قائمة الحظر...")

        for (path in RouterPageTarget.MAC_FILTER.candidatePaths) {
            loadUrlAndWait("$base$path", timeoutMs = 10_000)
            delay(500)
            val st = parseJson(evalJs(HuaweiJsScripts.DETECT_PAGE_STATE_JS))
            if (st.optString("status") == "login") {
                routerManager.logout(clearSavedCredentials = false)
                return@withLock RouterCommandResult.SessionExpired()
            }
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
    }

    fun logout(clearSavedCreds: Boolean) {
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
