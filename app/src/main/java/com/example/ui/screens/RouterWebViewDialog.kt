package com.example.ui.screens

import android.annotation.SuppressLint
import android.net.Uri
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.router.RouterManager
import kotlinx.coroutines.launch
import org.json.JSONObject

data class SslErrorPrompt(
    val primaryError: Int,
    val url: String,
    val handler: SslErrorHandler
)

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouterWebViewDialog(
    routerManager: RouterManager,
    onDismiss: () -> Unit
) {
    val gateway by routerManager.gatewayIp.collectAsState()
    val primaryPurple = Color(0xFF5C2D91)
    val coroutineScope = rememberCoroutineScope()

    var currentUrl by remember { mutableStateOf("https://$gateway") }
    var pageLoading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableStateOf(0) }
    var webViewInstance by remember { mutableStateOf<WebView?>(null) }

    // SSL Certificate Error State for user prompt
    var pendingSslError by remember { mutableStateOf<SslErrorPrompt?>(null) }

    // Saved credentials (never logged or exposed)
    val savedCreds = remember { routerManager.getSavedCredentials() }
    var usernameInput by remember { mutableStateOf(savedCreds.first) }
    var passwordInput by remember { mutableStateOf(savedCreds.second) }
    var saveCredsChecked by remember { mutableStateOf(savedCreds.second.isNotEmpty()) }

    // Pre-flight reachability check
    LaunchedEffect(Unit) {
        coroutineScope.launch {
            val reachable = routerManager.testSocketReachability()
            if (!reachable) {
                routerManager.logMessage("ملاحظة: البوابة المشفرة https://$gateway غير مستجيبة، يتم تجربة http://$gateway")
                currentUrl = "http://$gateway"
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Security, contentDescription = null, tint = primaryPurple, modifier = Modifier.size(18.dp))
                            Text("صفحة الراوتر (Huawei DN8245V-56)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        }
                        Text(currentUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق")
                    }
                },
                actions = {
                    IconButton(onClick = { webViewInstance?.reload() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث الصفحة")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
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
                    progress = { loadProgress / 100f },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    color = primaryPurple
                )
            }

            // Quick Login Helper Bar (Safe JS Auto-fill)
            Card(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                colors = CardDefaults.cardColors(containerColor = primaryPurple.copy(alpha = 0.08f)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("مساعد تسجيل الدخول للراوتر:", fontWeight = FontWeight.Bold, color = primaryPurple, style = MaterialTheme.typography.bodyMedium)
                        Text("اسم المستخدم الافتراضي: admin (كلمة المرور مطبوعة خلف الراوتر)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(
                        onClick = {
                            if (saveCredsChecked && passwordInput.isNotBlank()) {
                                routerManager.saveCredentials(usernameInput, passwordInput)
                            }
                            // Securely encode values using JSONObject.quote to prevent script injection / XSS
                            val safeUser = JSONObject.quote(usernameInput)
                            val safePass = JSONObject.quote(passwordInput)
                            val safeFillScript = """
                                (function() {
                                    try {
                                        var u = document.querySelector('input[type="text"], #username, #txt_Username, [name="username"]');
                                        var p = document.querySelector('input[type="password"], #password, #txt_Password, [name="password"]');
                                        if (u) { u.value = $safeUser; u.dispatchEvent(new Event('input', { bubbles: true })); }
                                        if (p) { p.value = $safePass; p.dispatchEvent(new Event('input', { bubbles: true })); }
                                    } catch(e) {}
                                })();
                            """.trimIndent()
                            webViewInstance?.evaluateJavascript(safeFillScript, null)
                            routerManager.logMessage("تم إرسال بيانات الدخول بأمان إلى حقول صفحة الراوتر")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = primaryPurple),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("ملء تلقائي")
                    }
                }
            }

            // Secure WebView Instance
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewInstance = this

                            // Security Hardening: Disable local file & content access
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.setGeolocationEnabled(false)
                            settings.databaseEnabled = false
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadsImagesAutomatically = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val uri: Uri = request?.url ?: return true
                                    val host = uri.host ?: return true
                                    val scheme = uri.scheme?.lowercase() ?: ""

                                    // Only allow HTTP/HTTPS to local LAN router addresses
                                    if (scheme != "http" && scheme != "https") {
                                        routerManager.logMessage("تم حظر بروتوكول غير آمن: $scheme")
                                        return true
                                    }

                                    val isLocal = host == gateway || host == "192.168.1.1" || host == "192.168.0.1" || host.startsWith("192.168.") || host.startsWith("10.")
                                    if (!isLocal) {
                                        routerManager.logMessage("تم حظر التوجيه إلى نطاق خارجي: $host")
                                        return true
                                    }
                                    return false
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    pageLoading = true
                                    if (url != null) currentUrl = url
                                    routerManager.logMessage("بدء تحميل صفحة الراوتر: $url")
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    pageLoading = false
                                    routerManager.logMessage("اكتمل تحميل صفحة الراوتر")
                                }

                                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                                    if (handler == null) return
                                    val failingUrl = error?.url ?: currentUrl
                                    val parsedHost = Uri.parse(failingUrl).host ?: ""

                                    // Check if this error is strictly on local gateway
                                    val isLocal = parsedHost == gateway || parsedHost == "192.168.1.1" || parsedHost.startsWith("192.168.")
                                    if (isLocal) {
                                        // NEVER silently proceed. Prompt the user with explicit SSL error details!
                                        pendingSslError = SslErrorPrompt(
                                            primaryError = error?.primaryError ?: SslError.SSL_UNTRUSTED,
                                            url = failingUrl,
                                            handler = handler
                                        )
                                        routerManager.logMessage("تحذير أمان: شهادة SSL ذاتية التوقيع للراوتر على $parsedHost. بانتظار موافقة المستخدم...")
                                    } else {
                                        // Reject untrusted SSL certificate for any external host
                                        handler.cancel()
                                        routerManager.logMessage("تم إلغاء الاتصال لشهادة SSL غير موثوقة على: $failingUrl")
                                    }
                                }

                                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                    super.onReceivedError(view, request, error)
                                    if (request?.isForMainFrame == true) {
                                        routerManager.logMessage("خطأ في الاتصال بالراوتر: ${error?.description}")
                                    }
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    loadProgress = newProgress
                                    if (newProgress == 100) pageLoading = false
                                }
                            }

                            loadUrl(currentUrl)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    // Explicit SSL Certificate Warning Dialog (Required for Security Audit & Play Protect)
    pendingSslError?.let { sslPrompt ->
        val errorDescription = when (sslPrompt.primaryError) {
            SslError.SSL_UNTRUSTED -> "شهادة الراوتر ذاتية التوقيع (Self-Signed) وليست صادرة من جهة تصديق عامة."
            SslError.SSL_IDMISMATCH -> "اسم المضيف لا يتطابق تماماً مع الشهادة الرقمية للراوتر."
            SslError.SSL_EXPIRED -> "صلاحية شهادة أمان الراوتر منتهية."
            else -> "تم اكتشاف عدم تطابق في شهادة الأمان الخاصة بالبوابة المحلية."
        }

        AlertDialog(
            onDismissRequest = {
                sslPrompt.handler.cancel()
                pendingSslError = null
            },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("تحذير أمان الاتصال بالراوتر (SSL)", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "جهاز راوتر Huawei DN8245V-56 يستخدم اتصال HTTPS بشهادة أمان محلية خاصة بشركة وي:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = errorDescription,
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        text = "نظراً لأن هذا الاتصال محلي داخل شبكة منزلك، يمكنك المتابعة بأمان إذا كنت متصلاً براوترك الخاص.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        sslPrompt.handler.proceed()
                        routerManager.logMessage("وافق المستخدم على متابعة الاتصال بشهادة الراوتر المحلية")
                        pendingSslError = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = primaryPurple)
                ) {
                    Text("متابعة إلى الراوتر")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        sslPrompt.handler.cancel()
                        routerManager.logMessage("ألغى المستخدم الاتصال غير الموثوق")
                        pendingSslError = null
                    }
                ) {
                    Text("إلغاء الاتصال (آمن)")
                }
            }
        )
    }
}
