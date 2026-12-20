package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import kotlinx.coroutines.launch

@Composable
fun AdvancedTab(
    routerManager: RouterManager,
    onOpenRouterPage: (RouterPageTarget) -> Unit
) {
    val snapshot by routerManager.networkSnapshot.collectAsState()
    val probe by routerManager.probeResult.collectAsState()
    val gateway by routerManager.gatewayIp.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var isProbing by remember { mutableStateOf(false) }
    var pingTarget by remember { mutableStateOf(gateway) }
    var pingResult by remember { mutableStateOf<String?>(null) }
    var pingError by remember { mutableStateOf<String?>(null) }
    var isPinging by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "الأدوات المتقدمة والتشخيص",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )

        // Real DNS & LAN/DHCP Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Dns, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "خوادم DNS وإعدادات DHCP (قراءة حقيقية)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (snapshot.dnsServers.isEmpty()) {
                    Text(
                        text = "لا توجد خوادم DNS متاحة حاليًا من اتصال الشبكة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    snapshot.dnsServers.forEachIndexed { index, dns ->
                        InfoRow(
                            label = "خادم DNS #${index + 1}",
                            value = dns,
                            icon = Icons.Default.Language
                        )
                    }
                }
                snapshot.subnetMask?.let { mask ->
                    InfoRow(label = "قناع الشبكة الفرعية", value = mask, icon = Icons.Default.Hub)
                }

                Button(
                    onClick = { onOpenRouterPage(RouterPageTarget.DNS_LAN_DHCP) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("advanced_dns_dhcp_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تعديل DNS / DHCP في الراوتر", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Real TCP Port Reachability Test Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.NetworkCheck, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "فحص استجابة منافذ الراوتر",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "يختبر الوصول الفعلي إلى البوابة $gateway عبر منفذي HTTPS (443) وHTTP (80) مرتبطًا مباشرة بشبكة Wi-Fi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                probe?.let { res ->
                    InfoRow(
                        label = "المنفذ 443 (HTTPS)",
                        value = if (res.httpsReachable) "متاح (${res.httpsLatencyMs ?: 0}ms)" else "غير مستجيب",
                        icon = Icons.Default.Https,
                        valueColor = if (res.httpsReachable) StatusOnline else StatusOffline
                    )
                    InfoRow(
                        label = "المنفذ 80 (HTTP)",
                        value = if (res.httpReachable) "متاح (${res.httpLatencyMs ?: 0}ms)" else "غير مستجيب",
                        icon = Icons.Default.Http,
                        valueColor = if (res.httpReachable) StatusOnline else StatusOffline
                    )
                    res.errorMessage?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        if (!isProbing) {
                            isProbing = true
                            coroutineScope.launch {
                                routerManager.probeGateway(gateway)
                                isProbing = false
                            }
                        }
                    },
                    enabled = !isProbing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("advanced_probe_ports_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (isProbing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("جاري الفحص...")
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("فحص المنافذ 443 و 80 الآن", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Real Ping Tool Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "أداة Ping الحقيقية",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedTextField(
                    value = pingTarget,
                    onValueChange = {
                        pingTarget = it
                        pingError = null
                    },
                    label = { Text("عنوان IP أو اسم نطاق") },
                    placeholder = { Text("مثال: 192.168.1.1 أو 8.8.8.8") },
                    singleLine = true,
                    isError = pingError != null,
                    supportingText = pingError?.let { { Text(it) } },
                    leadingIcon = { Icon(Icons.Default.TrackChanges, contentDescription = null) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("advanced_ping_input"),
                    shape = RoundedCornerShape(12.dp)
                )

                Button(
                    onClick = {
                        val trimmed = pingTarget.trim()
                        if (!RouterSecurityHelper.isValidPingTarget(trimmed)) {
                            pingError = "أدخل عنوان IP أو نطاق صحيح بدون رموز أو مسافات."
                            return@Button
                        }
                        if (!isPinging) {
                            isPinging = true
                            pingResult = null
                            coroutineScope.launch {
                                pingResult = routerManager.runRealPing(trimmed)
                                isPinging = false
                            }
                        }
                    },
                    enabled = !isPinging,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("advanced_ping_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (isPinging) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("جاري إرسال حزم Ping...")
                    } else {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تشغيل اختبار Ping", fontWeight = FontWeight.Bold)
                    }
                }

                pingResult?.let { output ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = output,
                            modifier = Modifier.padding(12.dp),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Port Forwarding & DMZ (opens real router page)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "تحويل المنافذ و DMZ",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "إدارة قواعد Port Mapping و DMZ و UPnP مباشرة داخل واجهة راوتر Huawei DN8245V-56.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { onOpenRouterPage(RouterPageTarget.PORT_FORWARDING) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("advanced_port_forwarding_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("فتح إعدادات Port Forwarding", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Backup & Restore (opens real router page)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.SettingsBackupRestore, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "النسخ الاحتياطي والاستعادة",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "احفظ أو استعد ملف إعدادات الراوتر الرسمي (Config File) من داخل صفحة الصيانة في الجهاز.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { onOpenRouterPage(RouterPageTarget.BACKUP_RESTORE) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("advanced_backup_restore_button"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("فتح صفحة النسخ الاحتياطي", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
