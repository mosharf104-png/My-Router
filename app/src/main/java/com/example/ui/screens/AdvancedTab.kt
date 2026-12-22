package com.example.ui.screens

import android.widget.Toast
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.router.DnsDhcpConfig
import com.example.router.HuaweiSessionEngine
import com.example.router.PingResult
import com.example.router.RouterCommandResult
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun AdvancedTab(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    onOpenRouterPage: (RouterPageTarget) -> Unit
) {
    val snapshot by routerManager.networkSnapshot.collectAsState()
    val probe by routerManager.probeResult.collectAsState()
    val gateway by routerManager.gatewayIp.collectAsState()
    val dnsDhcp by routerManager.dnsDhcpConfig.collectAsState()
    val actionStatus by routerManager.actionStatus.collectAsState()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var showDnsDhcpDialog by remember { mutableStateOf(false) }
    var isProbing by remember { mutableStateOf(false) }
    var pingTarget by remember { mutableStateOf(gateway) }
    var pingResult by remember { mutableStateOf<PingResult?>(null) }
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

        // Real In-App DNS & LAN/DHCP Control Card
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
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Dns, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "التحكم في DNS و DHCP",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    dnsDhcp.dhcpEnabled?.let { en ->
                        Surface(
                            color = if (en) StatusOnline.copy(alpha = 0.14f) else StatusOffline.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = if (en) "DHCP مفعّل" else "DHCP معطّل",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (en) StatusOnline else StatusOffline
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (dnsDhcp.pageFound) {
                    dnsDhcp.primaryDns?.let {
                        InfoRow(label = "DNS الأساسي (الراوتر)", value = it, icon = Icons.Default.Language)
                    }
                    dnsDhcp.secondaryDns?.let {
                        InfoRow(label = "DNS الثانوي (الراوتر)", value = it, icon = Icons.Default.Language)
                    }
                    if (!dnsDhcp.startIp.isNullOrBlank() || !dnsDhcp.endIp.isNullOrBlank()) {
                        InfoRow(
                            label = "نطاق DHCP",
                            value = "${dnsDhcp.startIp ?: "-"} ← ${dnsDhcp.endIp ?: "-"}",
                            icon = Icons.Default.Router
                        )
                    }
                    dnsDhcp.leaseTime?.let {
                        InfoRow(label = "مدة الإيجار (ثانية)", value = it, icon = Icons.Default.Timer)
                    }
                }

                if (snapshot.dnsServers.isNotEmpty()) {
                    val ipv4Dns = snapshot.dnsServers.filter { !it.contains(":") }
                    val ipv6LinkLocalDns = snapshot.dnsServers.filter { it.startsWith("fe80:", ignoreCase = true) }
                    val ipv6PublicDns = snapshot.dnsServers.filter { it.contains(":") && !it.startsWith("fe80:", ignoreCase = true) }

                    ipv4Dns.forEachIndexed { index, dns ->
                        InfoRow(
                            label = if (index == 0) "DNS الجهاز (الأساسي)" else if (index == 1) "DNS الجهاز (الثانوي)" else "DNS الجهاز #${index + 1}",
                            value = dns,
                            icon = Icons.Default.Wifi
                        )
                    }
                    ipv6PublicDns.forEachIndexed { index, dns ->
                        InfoRow(
                            label = "DNS IPv6 #${index + 1}",
                            value = dns,
                            icon = Icons.Default.Wifi
                        )
                    }
                    ipv6LinkLocalDns.forEach { dns ->
                        InfoRow(
                            label = "DNS الراوتر المحلي (IPv6)",
                            value = dns,
                            icon = Icons.Default.Router
                        )
                    }
                    if (ipv6LinkLocalDns.isNotEmpty()) {
                        Text(
                            text = "ملاحظة: fe80::1%wlan0 هو عنوان الراوتر الداخلي لطلبات IPv6 (طبيعي تمامًا) وليس خادمًا خارجيًا.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                (dnsDhcp.subnetMask ?: snapshot.subnetMask)?.let { mask ->
                    InfoRow(label = "قناع الشبكة الفرعية", value = mask, icon = Icons.Default.Hub)
                }

                dnsDhcp.errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { showDnsDhcpDialog = true },
                        enabled = !actionStatus.isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("advanced_dns_dhcp_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تعديل الإعدادات", fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = {
                            if (!actionStatus.isBusy) {
                                coroutineScope.launch {
                                    val res = sessionEngine.refreshSection(RouterPageTarget.DNS_LAN_DHCP)
                                    val msg = when (res) {
                                        is RouterCommandResult.Success -> res.message
                                        is RouterCommandResult.Failed -> res.message
                                        is RouterCommandResult.SessionExpired -> res.message
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = !actionStatus.isBusy,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("advanced_dns_dhcp_refresh_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "قراءة إعدادات DNS و DHCP من الراوتر", modifier = Modifier.size(18.dp))
                    }
                    OutlinedButton(
                        onClick = { onOpenRouterPage(RouterPageTarget.DNS_LAN_DHCP) },
                        modifier = Modifier.height(48.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = "فتح الصفحة الأصلية", modifier = Modifier.size(18.dp))
                    }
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

        // Real Ping Tool Card with Structured Final Result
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
                        text = "أداة اختبار Ping الحقيقية",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(gateway, "8.8.8.8", "1.1.1.1").distinct().forEach { preset ->
                        FilterChip(
                            selected = pingTarget.trim() == preset,
                            onClick = {
                                pingTarget = preset
                                pingError = null
                            },
                            label = { Text(preset, fontSize = 12.sp) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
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
                        Text("جارِ تنفيذ اختبار Ping...")
                    } else {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تشغيل اختبار Ping", fontWeight = FontWeight.Bold)
                    }
                }

                pingResult?.let { result ->
                    PingFinalResultCard(result = result)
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

    if (showDnsDhcpDialog) {
        DnsDhcpEditDialog(
            initial = dnsDhcp,
            onDismiss = { showDnsDhcpDialog = false },
            onApply = { enabled, startIp, endIp, lease, dns1, dns2 ->
                showDnsDhcpDialog = false
                coroutineScope.launch {
                    val res = sessionEngine.applyDnsDhcpSettings(
                        dhcpEnabled = enabled,
                        startIp = startIp,
                        endIp = endIp,
                        leaseTime = lease,
                        primaryDns = dns1,
                        secondaryDns = dns2
                    )
                    val msg = when (res) {
                        is RouterCommandResult.Success -> res.message
                        is RouterCommandResult.Failed -> res.message
                        is RouterCommandResult.SessionExpired -> res.message
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        )
    }
}

@Composable
private fun PingFinalResultCard(result: PingResult) {
    val accent = if (result.reachable) StatusOnline else StatusOffline
    Surface(
        color = accent.copy(alpha = 0.08f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("advanced_ping_result_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        if (result.reachable) Icons.Default.CheckCircle else Icons.Default.Error,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = if (result.reachable) "النتيجة النهائية: متاح" else "النتيجة النهائية: غير متاح",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                }
                Text(
                    text = result.methodLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            result.resolvedIp?.let { ip ->
                Text(
                    text = "العنوان: $ip",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PingStatTile(
                    label = "الاستلام",
                    value = "${result.received}/${result.sent}",
                    modifier = Modifier.weight(1f)
                )
                PingStatTile(
                    label = "الفقد",
                    value = "${result.lossPercent}%",
                    modifier = Modifier.weight(1f)
                )
                PingStatTile(
                    label = "المتوسط",
                    value = result.avgMs?.let { "${String.format(Locale.US, "%.1f", it)}ms" } ?: "-",
                    modifier = Modifier.weight(1f)
                )
            }
            if (result.minMs != null && result.maxMs != null) {
                Text(
                    text = "أقل زمن: ${String.format(Locale.US, "%.1f", result.minMs)} ms • أعلى زمن: ${String.format(Locale.US, "%.1f", result.maxMs)} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (result.rawOutput.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = result.rawOutput,
                        modifier = Modifier.padding(8.dp),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun PingStatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DnsDhcpEditDialog(
    initial: DnsDhcpConfig,
    onDismiss: () -> Unit,
    onApply: (
        dhcpEnabled: Boolean?,
        startIp: String?,
        endIp: String?,
        leaseTime: String?,
        primaryDns: String?,
        secondaryDns: String?
    ) -> Unit
) {
    var dhcpEnabled by remember { mutableStateOf(initial.dhcpEnabled ?: true) }
    var startIp by remember { mutableStateOf(initial.startIp ?: "") }
    var endIp by remember { mutableStateOf(initial.endIp ?: "") }
    var leaseTime by remember { mutableStateOf(initial.leaseTime ?: "") }
    var primaryDns by remember { mutableStateOf(initial.primaryDns ?: "") }
    var secondaryDns by remember { mutableStateOf(initial.secondaryDns ?: "") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل DNS و DHCP داخل الراوتر", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "اختصارات DNS جاهزة:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = primaryDns == "163.121.128.134",
                        onClick = {
                            primaryDns = "163.121.128.134"
                            secondaryDns = "163.121.128.135"
                            error = null
                        },
                        label = { Text("WE مصر", fontSize = 12.sp) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("dns_preset_we")
                    )
                    FilterChip(
                        selected = primaryDns == "8.8.8.8",
                        onClick = {
                            primaryDns = "8.8.8.8"
                            secondaryDns = "8.8.4.4"
                            error = null
                        },
                        label = { Text("Google", fontSize = 12.sp) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("dns_preset_google")
                    )
                    FilterChip(
                        selected = primaryDns == "1.1.1.1",
                        onClick = {
                            primaryDns = "1.1.1.1"
                            secondaryDns = "1.0.0.1"
                            error = null
                        },
                        label = { Text("Cloudflare", fontSize = 12.sp) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("dns_preset_cloudflare")
                    )
                    FilterChip(
                        selected = primaryDns == "94.140.14.14",
                        onClick = {
                            primaryDns = "94.140.14.14"
                            secondaryDns = "94.140.14.15"
                            error = null
                        },
                        label = { Text("AdGuard", fontSize = 12.sp) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("dns_preset_adguard")
                    )
                }

                OutlinedTextField(
                    value = primaryDns,
                    onValueChange = { primaryDns = it; error = null },
                    label = { Text("DNS الأساسي (مثال: 1.1.1.1)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dns_primary_input"),
                    shape = RoundedCornerShape(10.dp)
                )
                OutlinedTextField(
                    value = secondaryDns,
                    onValueChange = { secondaryDns = it; error = null },
                    label = { Text("DNS الثانوي (مثال: 1.0.0.1)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dns_secondary_input"),
                    shape = RoundedCornerShape(10.dp)
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("تفعيل خادم DHCP")
                    Switch(checked = dhcpEnabled, onCheckedChange = { dhcpEnabled = it })
                }
                OutlinedTextField(
                    value = startIp,
                    onValueChange = { startIp = it; error = null },
                    label = { Text("بداية نطاق DHCP (اختياري)") },
                    placeholder = { Text("192.168.1.2") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dhcp_start_input"),
                    shape = RoundedCornerShape(10.dp)
                )
                OutlinedTextField(
                    value = endIp,
                    onValueChange = { endIp = it; error = null },
                    label = { Text("نهاية نطاق DHCP (اختياري)") },
                    placeholder = { Text("192.168.1.254") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dhcp_end_input"),
                    shape = RoundedCornerShape(10.dp)
                )
                OutlinedTextField(
                    value = leaseTime,
                    onValueChange = { leaseTime = it; error = null },
                    label = { Text("مدة الإيجار بالثواني (اختياري)") },
                    placeholder = { Text("86400") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("dhcp_lease_input"),
                    shape = RoundedCornerShape(10.dp)
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val pDns = primaryDns.trim()
                    val sDns = secondaryDns.trim()
                    val sIp = startIp.trim()
                    val eIp = endIp.trim()
                    val lease = leaseTime.trim()
                    if (pDns.isNotEmpty() && !RouterSecurityHelper.isValidIpv4(pDns)) {
                        error = "أدخل عنوان DNS أساسي صحيح (IPv4)."
                        return@Button
                    }
                    if (sDns.isNotEmpty() && !RouterSecurityHelper.isValidIpv4(sDns)) {
                        error = "أدخل عنوان DNS ثانوي صحيح (IPv4)."
                        return@Button
                    }
                    if (sIp.isNotEmpty() && !RouterSecurityHelper.isValidPrivateLanIp(sIp)) {
                        error = "أدخل عنوان بداية DHCP صحيح (مثل 192.168.1.2)."
                        return@Button
                    }
                    if (eIp.isNotEmpty() && !RouterSecurityHelper.isValidPrivateLanIp(eIp)) {
                        error = "أدخل عنوان نهاية DHCP صحيح (مثل 192.168.1.254)."
                        return@Button
                    }
                    if (lease.isNotEmpty() && !lease.all { it.isDigit() }) {
                        error = "مدة الإيجار يجب أن تكون أرقامًا فقط."
                        return@Button
                    }
                    onApply(
                        dhcpEnabled,
                        sIp.ifBlank { null },
                        eIp.ifBlank { null },
                        lease.ifBlank { null },
                        pDns.ifBlank { null },
                        sDns.ifBlank { null }
                    )
                },
                modifier = Modifier.testTag("dns_dhcp_apply_button")
            ) {
                Text("حفظ وتطبيق بالراوتر")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}
