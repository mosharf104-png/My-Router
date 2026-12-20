package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.router.RouterManager
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import kotlinx.coroutines.launch

@Composable
fun DebugTraceModal(
    routerManager: RouterManager,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)

    val logs by routerManager.debugLogs.collectAsState()
    val snapshot by routerManager.networkSnapshot.collectAsState()
    val gateway by routerManager.gatewayIp.collectAsState()
    val probe by routerManager.probeResult.collectAsState()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var isRefreshing by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color(0xFF0E0B14),
            contentWindowInsets = WindowInsets.systemBars,
            topBar = {
                Surface(color = Color(0xFF1A1328)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("debug_close_button")
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "إغلاق التشخيص",
                                tint = Color.White
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "سجل التشخيص الشبكي",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = "آخر فحص: ${snapshot.lastCheckedTime.ifBlank { "—" }}",
                                color = Color(0xFFB9AECA),
                                fontSize = 11.sp
                            )
                        }
                        IconButton(
                            onClick = {
                                val text = logs.joinToString("\n")
                                if (text.isNotEmpty()) {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Router Debug Logs", text))
                                    Toast.makeText(context, "تم نسخ السجل", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.testTag("debug_copy_button")
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = "نسخ السجل",
                                tint = Color.White
                            )
                        }
                        IconButton(
                            onClick = { routerManager.clearLogs() },
                            modifier = Modifier.testTag("debug_clear_button")
                        ) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = "مسح السجل",
                                tint = Color(0xFFEF9A9A)
                            )
                        }
                    }
                }
            },
            bottomBar = {
                Surface(color = Color(0xFF1A1328)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (!isRefreshing) {
                                    isRefreshing = true
                                    routerManager.refreshLocalNetworkSnapshot()
                                    coroutineScope.launch {
                                        routerManager.probeGateway(gateway)
                                        isRefreshing = false
                                    }
                                }
                            },
                            enabled = !isRefreshing,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("debug_refresh_button"),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("جاري إعادة الفحص...")
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("إعادة فحص الشبكة والمنافذ", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = Color(0xFF1E172E),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        DebugStatRow(
                            "حالة Wi-Fi",
                            if (snapshot.isWifiConnected) "متصل" else if (snapshot.isCellularOnly) "بيانات هاتف فقط" else "غير متصل",
                            if (snapshot.isWifiConnected) StatusOnline else StatusOffline
                        )
                        DebugStatRow("البوابة (Gateway)", snapshot.gatewayIp, Color.White)
                        DebugStatRow("عنوان الهاتف (Local IP)", snapshot.localIp ?: "غير متاح", Color.White)
                        DebugStatRow(
                            "DNS",
                            snapshot.dnsServers.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "غير متاح",
                            Color(0xFFD6C8EE)
                        )
                        probe?.let { p ->
                            DebugStatRow(
                                "443 / 80",
                                "HTTPS: ${if (p.httpsReachable) "OK" else "NO"} • HTTP: ${if (p.httpReachable) "OK" else "NO"}",
                                if (p.preferredUrl != null) StatusOnline else StatusOffline
                            )
                            if (p.altHttpsReachable || p.altHttpReachable) {
                                DebugStatRow(
                                    "8443 / 8080",
                                    "HTTPS: ${if (p.altHttpsReachable) "OK" else "NO"} • HTTP: ${if (p.altHttpReachable) "OK" else "NO"}",
                                    StatusOnline
                                )
                            }
                            p.diagnosticDetail?.let { diag ->
                                DebugStatRow("التشخيص", diag, Color(0xFFD6C8EE))
                            }
                        }
                    }
                }

                if (logs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "السجل فارغ حاليًا.",
                            color = Color(0xFF9F91B5),
                            fontSize = 14.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .background(Color(0xFF14101D), RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(logs.asReversed()) { line ->
                            Text(
                                text = line,
                                color = Color(0xFFC8E6C9),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DebugStatRow(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = Color(0xFFB9AECA), fontSize = 12.sp)
        Text(
            text = value,
            color = valueColor,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
