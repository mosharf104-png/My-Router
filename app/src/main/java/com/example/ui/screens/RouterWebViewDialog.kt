package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.router.HuaweiJsScripts
import com.example.router.RouterAuthState
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import com.example.router.SslErrorPrompt
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Authenticated live router console WebView targeting a specific Huawei DN8245V-56 page.
 * Shares cookies with the login session, validates local LAN hosts strictly, never silently
 * bypasses SSL errors, and provides 1-tap safe autofill and live DOM data extraction.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouterWebViewDialog(
    routerManager: RouterManager,
    initialBaseUrl: String? = null,
    targetPage: RouterPageTarget = RouterPageTarget.HOME,
    onAuthenticatedFromConsole: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val gateway by routerManager.gatewayIp.collectAsState()
    val activeBase by routerManager.activeBaseUrl.collectAsState()
    val authState by routerManager.authState.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    val startBase = remember(initialBaseUrl, activeBase, gateway) {
        (initialBaseUrl ?: activeBase ?: "http://$gateway").trimEnd('/')
    }

    var currentUrl by remember { mutableStateOf(startBase) }
    var pageLoading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var webViewInstance by remember { mutableStateOf<WebView?>(null) }
    var pendingSslError by remember { mutableStateOf<SslErrorPrompt?>(null) }
    var pendingJsAlert by remember { mutableStateOf<Pair<String, JsResult>?>(null) }
    var pendingJsConfirm by remember { mutableStateOf<Pair<String, JsResult>?>(null) }
    var statusToast by remember { mutableStateOf<String?>(null) }
    var navigatedToTarget by remember { mutableStateOf(targetPage == RouterPageTarget.HOME) }

    val savedCreds = remember { routerManager.loadCredentials() }

    BackHandler {
        val wv = webViewInstance
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onDismiss()
        }
    }

    fun extractLiveDataNow(wv: WebView?) {
        if (wv == null) return
        statusToast = "جارِ قراءة البيانات الحية من صفحة الراوتر..."
        wv.evaluateJavascript(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS) { raw ->
            routerManager.applyExtractedRouterJson(raw)
            statusToast = "تم تحديث القراءات الحية من صفحة الراوتر"
            coroutineScope.launch {
                delay(2500)
                statusToast = null
            }
        }
    }

    fun navigateInsideHuawei(wv: WebView, target: RouterPageTarget) {
        if (target == RouterPageTarget.HOME) return
        val script = HuaweiJsScripts.buildNavigateMenuScript(target.keywords)
        wv.evaluateJavascript(script) { raw ->
            val res = raw?.replace("\"", "") ?: ""
            if (res.startsWith("clicked:")) {
                routerManager.logMessage("تم فتح قسم ${target.titleAr} داخل واجهة الراوتر")
            } else {
                val candidate = target.candidatePaths.firstOrNull()
                if (candidate != null) {
                    val dest = "$startBase$candidate"
                    routerManager.logMessage("توجيه مباشر إلى صفحة ${target.titleAr}: $dest")
                    wv.loadUrl(dest)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Default.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = targetPage.titleAr,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1
                            )
                        }
                        Text(
                            text = currentUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("webview_close_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { webViewInstance?.let { if (it.canGoBack()) it.goBack() } },
                        enabled = canGoBack
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                    }
                    IconButton(
                        onClick = { extractLiveDataNow(webViewInstance) },
                        modifier = Modifier.testTag("webview_extract_button")
                    ) {
                        Icon(Icons.Default.DataObject, contentDescription = "قراءة البيانات الحية")
                    }
                    IconButton(
                        onClick = { webViewInstance?.reload() },
                        modifier = Modifier.testTag("webview_refresh_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (pageLoading) {
                LinearProgressIndicator(
                    progress = { (loadProgress / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Compact live action bar
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = statusToast ?: "جلسة راوتر محلية حية — كل التغييرات تُطبق فعليًا",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    if (savedCreds.password.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                val script = HuaweiJsScripts.buildLoginScript(
                                    savedCreds.username,
                                    savedCreds.password,
                                    autoSubmit = false
                                )
                                webViewInstance?.evaluateJavascript(script, null)
                                statusToast = "تم ملء حقول الدخول بأمان"
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("ملء آمن")
                        }
                    }
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewInstance = this
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.setGeolocationEnabled(false)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.loadsImagesAutomatically = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            try {
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            } catch (_: Exception) {
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val uri: Uri = request?.url ?: return true
                                    val scheme = uri.scheme?.lowercase() ?: ""
                                    if (scheme != "http" && scheme != "https") {
                                        routerManager.logMessage("تم حظر بروتوكول غير مسموح: $scheme")
                                        return true
                                    }
                                    if (!RouterSecurityHelper.isTrustedLocalHost(uri.host, gateway)) {
                                        routerManager.logMessage("تم حظر التوجيه خارج الشبكة المحلية: ${uri.host}")
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: Bitmap?
                                ) {
                                    super.onPageStarted(view, url, favicon)
                                    pageLoading = true
                                    canGoBack = view?.canGoBack() == true
                                    if (url != null) currentUrl = url
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    pageLoading = false
                                    canGoBack = view?.canGoBack() == true
                                    if (view == null || url.isNullOrBlank() || url.startsWith("chrome-error://") || url.startsWith("about:")) {
                                        return
                                    }

                                    // Detect if user completed manual login in the console
                                    view.evaluateJavascript(HuaweiJsScripts.DETECT_PAGE_STATE_JS) { raw ->
                                        try {
                                            val clean = if (raw != null && raw.startsWith("\"")) {
                                                JSONTokener(raw).nextValue()?.toString() ?: "{}"
                                            } else raw ?: "{}"
                                            val obj = JSONObject(clean)
                                            if (obj.optString("status") == "authenticated") {
                                                try {
                                                    CookieManager.getInstance().flush()
                                                } catch (_: Exception) {
                                                }
                                                val parsedOrigin = try {
                                                    val u = Uri.parse(url)
                                                    if (!u.scheme.isNullOrBlank() && !u.authority.isNullOrBlank()) {
                                                        "${u.scheme}://${u.authority}"
                                                    } else startBase
                                                } catch (_: Exception) { startBase }

                                                if (routerManager.authState.value !is RouterAuthState.Authenticated) {
                                                    routerManager.setAuthState(
                                                        RouterAuthState.Authenticated(
                                                            gatewayIp = gateway,
                                                            baseUrl = parsedOrigin,
                                                            username = savedCreds.username.ifBlank { "admin" }
                                                        )
                                                    )
                                                    onAuthenticatedFromConsole?.invoke()
                                                }
                                                view.evaluateJavascript(HuaweiJsScripts.EXTRACT_LIVE_DATA_JS) { d ->
                                                    routerManager.applyExtractedRouterJson(d)
                                                }
                                                if (!navigatedToTarget) {
                                                    navigatedToTarget = true
                                                    coroutineScope.launch {
                                                        delay(500)
                                                        navigateInsideHuawei(view, targetPage)
                                                    }
                                                }
                                            }
                                        } catch (_: Exception) {
                                        }
                                    }
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    if (handler == null) return
                                    val failingUrl = error?.url ?: currentUrl
                                    val parsedHost = Uri.parse(failingUrl).host ?: ""
                                    if (RouterSecurityHelper.isTrustedLocalHost(parsedHost, gateway)) {
                                        pendingSslError = SslErrorPrompt(
                                            primaryError = error?.primaryError ?: SslError.SSL_UNTRUSTED,
                                            url = failingUrl,
                                            host = parsedHost,
                                            handler = handler
                                        )
                                        routerManager.logMessage("تحذير شهادة SSL محلية للراوتر على $parsedHost")
                                    } else {
                                        handler.cancel()
                                        routerManager.logMessage("تم رفض شهادة SSL غير موثوقة خارج البوابة المحلية")
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    super.onReceivedError(view, request, error)
                                    if (request?.isForMainFrame == true) {
                                        val desc = error?.description?.toString() ?: "خطأ غير معروف"
                                        routerManager.logMessage("خطأ في تحميل صفحة الراوتر: $desc")
                                        if (desc.contains("LOCAL_NETWORK_PERMISSION", ignoreCase = true)) {
                                            routerManager.refreshLocalNetworkSnapshot()
                                            statusToast = "مطلوب إذن الوصول للشبكة المحلية (أندرويد 17) من إعدادات التطبيق"
                                        }
                                    }
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    loadProgress = newProgress
                                    if (newProgress == 100) pageLoading = false
                                }

                                override fun onJsAlert(
                                    view: WebView?,
                                    url: String?,
                                    message: String?,
                                    result: JsResult?
                                ): Boolean {
                                    if (result == null) return false
                                    pendingJsAlert = Pair(message.orEmpty(), result)
                                    return true
                                }

                                override fun onJsConfirm(
                                    view: WebView?,
                                    url: String?,
                                    message: String?,
                                    result: JsResult?
                                ): Boolean {
                                    if (result == null) return false
                                    pendingJsConfirm = Pair(message.orEmpty(), result)
                                    return true
                                }
                            }

                            loadUrl(startBase)
                        }
                    },
                    onRelease = { wv ->
                        wv.stopLoading()
                        wv.destroy()
                        webViewInstance = null
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    pendingSslError?.let { sslPrompt ->
        val errorDesc = when (sslPrompt.primaryError) {
            SslError.SSL_UNTRUSTED -> "شهادة الراوتر ذاتية التوقيع (Self-Signed) وغير صادرة من جهة تصديق عامة."
            SslError.SSL_IDMISMATCH -> "اسم المضيف لا يتطابق مع الشهادة الرقمية للراوتر."
            SslError.SSL_EXPIRED -> "صلاحية شهادة أمان الراوتر منتهية."
            else -> "عدم تطابق في شهادة الأمان الخاصة بالبوابة المحلية."
        }
        AlertDialog(
            onDismissRequest = {
                sslPrompt.handler.cancel()
                pendingSslError = null
            },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = StatusWarning) },
            title = { Text("تحذير أمان الاتصال بالراوتر (SSL)", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "جهاز Huawei DN8245V-56 على العنوان ${sslPrompt.host} يستخدم شهادة HTTPS محلية:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = errorDesc,
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        text = "يمكنك المتابعة فقط إذا كنت متصلاً براوتر منزلك الخاص.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    sslPrompt.handler.proceed()
                    routerManager.logMessage("وافق المستخدم على متابعة شهادة الراوتر المحلية")
                    pendingSslError = null
                }) {
                    Text("متابعة إلى الراوتر")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    sslPrompt.handler.cancel()
                    routerManager.logMessage("ألغى المستخدم الاتصال غير الموثوق")
                    pendingSslError = null
                }) {
                    Text("إلغاء (آمن)")
                }
            }
        )
    }

    pendingJsAlert?.let { (message, result) ->
        AlertDialog(
            onDismissRequest = {
                result.confirm()
                pendingJsAlert = null
            },
            title = { Text("تنبيه من الراوتر", fontWeight = FontWeight.Bold) },
            text = { Text(message) },
            confirmButton = {
                Button(onClick = {
                    result.confirm()
                    pendingJsAlert = null
                }) {
                    Text("موافق")
                }
            }
        )
    }

    pendingJsConfirm?.let { (message, result) ->
        AlertDialog(
            onDismissRequest = {
                result.cancel()
                pendingJsConfirm = null
            },
            title = { Text("تأكيد إجراء على الراوتر", fontWeight = FontWeight.Bold) },
            text = { Text(message) },
            confirmButton = {
                Button(onClick = {
                    result.confirm()
                    pendingJsConfirm = null
                }) {
                    Text("تأكيد")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = {
                    result.cancel()
                    pendingJsConfirm = null
                }) {
                    Text("إلغاء")
                }
            }
        )
    }
}
