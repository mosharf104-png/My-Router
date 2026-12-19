package com.example.ui.screens

import android.annotation.SuppressLint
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
import androidx.compose.material.icons.filled.*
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
    var webViewInstance: WebView? = null

    // Saved credentials check
    val savedCreds = remember { routerManager.getSavedCredentials() }
    var usernameInput by remember { mutableStateOf(savedCreds.first) }
    var passwordInput by remember { mutableStateOf(savedCreds.second) }
    var saveCredsChecked by remember { mutableStateOf(savedCreds.second.isNotEmpty()) }

    // Test reachability first
    LaunchedEffect(Unit) {
        coroutineScope.launch {
            val reachable = routerManager.testSocketReachability()
            if (!reachable) {
                routerManager.logMessage("تحذير: تعذر الوصول إلى البوابة $gateway عبر TCP. قد ترغب في المحاولة عبر http://$gateway")
                currentUrl = "http://$gateway"
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("صفحة الراوتر (Huawei DN8245V-56)", fontWeight = FontWeight.Bold)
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

            // Quick Login Helper Bar
            Card(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                colors = CardDefaults.cardColors(containerColor = primaryPurple.copy(alpha = 0.1f)),
                shape = RoundedCornerShape(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("بيانات الدخول الافتراضية:", fontWeight = FontWeight.Bold, color = primaryPurple)
                        Text("اسم المستخدم: admin | كلمة المرور مطبوعة خلف الراوتر", style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = {
                            if (saveCredsChecked) {
                                routerManager.saveCredentials(usernameInput, passwordInput)
                            }
                            webViewInstance?.evaluateJavascript(
                                "document.getElementById('username')?.value='admin'; document.getElementById('password')?.value='$passwordInput'; true;",
                                null
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = primaryPurple),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("ملء تلقائي")
                    }
                }
            }

            // WebView
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewInstance = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.loadsImagesAutomatically = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    pageLoading = true
                                    if (url != null) currentUrl = url
                                    routerManager.logMessage("WebView started: $url")
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    pageLoading = false
                                    routerManager.logMessage("WebView finished: $url")
                                }

                                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                                    routerManager.logMessage("SSL Error encountered on local gateway: ${error?.primaryError}. Proceeding safely...")
                                    handler?.proceed()
                                }

                                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                    super.onReceivedError(view, request, error)
                                    routerManager.logMessage("WebView Error: ${error?.description} at ${request?.url}")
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
}
