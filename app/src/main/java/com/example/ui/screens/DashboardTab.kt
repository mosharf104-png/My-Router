package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.router.RouterAuthState
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.ui.theme.Band5Color
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.WEPurple
import com.example.ui.theme.WEPurpleDark
import com.example.ui.theme.WEPurpleLight
import kotlinx.coroutines.launch

@Composable
fun DashboardTab(
    routerManager: RouterManager,
    onOpenRouterPage: (RouterPageTarget) -> Unit,
    onShowDebug: () -> Unit
) {
    val info by routerManager.liveRouterInfo.collectAsState()
    val snapshot by routerManager.networkSnapshot.collectAsState()
    val probe by routerManager.probeResult.collectAsState()
    val authState by routerManager.authState.collectAsState()
    val gateway by routerManager.gatewayIp.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var isProbing by remember { mutableStateOf(false) }
    var showRebootConfirm by remember { mutableStateOf(false) }

    val activeUser = (authState as? RouterAuthState.Authenticated)?.username ?: "admin"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Real Live Session Header Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(WEPurpleDark, WEPurple, WEPurpleLight)))
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = info.routerModel ?: "Huawei DN8245V-56",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                        Text(
                            text = "البوابة: $gateway • المستخدم: $activeUser",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                    Surface(
                        color = Color.Black.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (snapshot.isWifiConnected) StatusOnline else StatusOffline)
                            )
                            Text(
                                text = if (snapshot.isWifiConnected) "متصل" else "منقطع",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }

                if (info.lastUpdatedAt != null) {
                    Text(
                        text = "آخر قراءة حية من الراوتر: ${info.lastUpdatedAt}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
            }
        }

        // Disconnection Warning Banner
        if (!snapshot.isWifiConnected) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.WifiOff, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Text(
                        text = if (snapshot.isCellularOnly) {
                            "تم التحويل لبيانات الموبايل. اتصل بشبكة واي فاي الراوتر لإدارة الجهاز."
                        } else {
                            "انقطع اتصال الواي فاي بالراوتر."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        // Quick Actions Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (!isProbing) {
                        isProbing = true
                        coroutineScope.launch {
                            routerManager.probeGateway(gateway)
                            isProbing = false
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .testTag("dashboard_refresh_button"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                if (isProbing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("فحص الاتصال", fontWeight = FontWeight.Bold)
                }
            }

            OutlinedButton(
                onClick = { onOpenRouterPage(RouterPageTarget.DEVICE_INFO) },
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .testTag("dashboard_open_info_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("قراءة مباشرة", fontWeight = FontWeight.Bold)
            }
        }

        // Real Local Wi-Fi Telemetry Card (from Android ConnectivityManager)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "بيانات اتصال الهاتف الحالية (حقيقية)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                InfoRow(label = "عنوان الهاتف (Local IP)", value = snapshot.localIp ?: "غير متاح", icon = Icons.Default.PhoneAndroid)
                InfoRow(label = "بوابة الراوتر (Gateway)", value = snapshot.gatewayIp, icon = Icons.Default.Router)
                InfoRow(
                    label = "سرعة ربط الواي فاي",
                    value = snapshot.wifiLinkSpeedMbps?.let { "$it Mbps" } ?: "—",
                    icon = Icons.Default.Speed
                )
                InfoRow(
                    label = "التردد",
                    value = snapshot.wifiFrequencyMhz?.let {
                        val band = if (it >= 4900) "5GHz" else "2.4GHz"
                        "$band ($it MHz)"
                    } ?: "—",
                    icon = Icons.Default.CellTower
                )
                InfoRow(
                    label = "استجابة المنفذ 443 / 80",
                    value = when {
                        probe == null -> "اضغط فحص الاتصال"
                        probe!!.httpsReachable -> "HTTPS ${probe!!.httpsLatencyMs ?: 0}ms"
                        probe!!.httpReachable -> "HTTP ${probe!!.httpLatencyMs ?: 0}ms"
                        else -> "غير مستجيب"
                    },
                    icon = Icons.Default.NetworkCheck,
                    valueColor = when {
                        probe == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        probe!!.preferredUrl != null -> StatusOnline
                        else -> StatusOffline
                    }
                )
            }
        }

        // Real Router Info & VDSL2 Metrics Card (Extracted from Authenticated Session)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Insights, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "حالة الراوتر وخط VDSL2",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Surface(
                        color = when {
                            info.lineHealthLabel.startsWith("ممتاز") -> StatusOnline.copy(alpha = 0.16f)
                            info.lineHealthLabel.startsWith("جيد") -> Band5Color.copy(alpha = 0.16f)
                            info.lineHealthLabel.startsWith("ضعيف") -> StatusOffline.copy(alpha = 0.16f)
                            else -> StatusWarning.copy(alpha = 0.16f)
                        },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = info.lineHealthLabel,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                info.lineHealthLabel.startsWith("ممتاز") -> StatusOnline
                                info.lineHealthLabel.startsWith("جيد") -> Band5Color
                                info.lineHealthLabel.startsWith("ضعيف") -> StatusOffline
                                else -> StatusWarning
                            }
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                val hasAnyLiveField = listOf(
                    info.softwareVersion, info.uptime, info.wanIp, info.dslStatus,
                    info.downstreamRateKbps, info.upstreamRateKbps, info.snrDownDb
                ).any { !it.isNullOrBlank() }

                if (!hasAnyLiveField) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "لم يتم استخراج قراءات الخط من صفحة الراوتر الحالية بعد.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "اضغط الزر بالأسفل لفتح صفحة معلومات الجهاز والخط الحقيقية داخل جلسة الراوتر، وسيقرأ التطبيق القيم تلقائيًا.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { onOpenRouterPage(RouterPageTarget.DEVICE_INFO) },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("فتح صفحة معلومات الجهاز والخط")
                            }
                        }
                    }
                } else {
                    InfoRow("حالة خط DSL / WAN", info.dslStatus ?: info.wanStatus ?: "—", Icons.Default.CheckCircle)
                    InfoRow("عنوان WAN IP", info.wanIp ?: "—", Icons.Default.Language)
                    InfoRow("مدة التشغيل (Uptime)", info.uptime ?: "—", Icons.Default.Timer)
                    InfoRow("إصدار البرنامج (Firmware)", info.softwareVersion ?: "—", Icons.Default.Memory)
                    InfoRow("سرعة التحميل (Down)", info.downstreamRateKbps ?: "—", Icons.Default.Download)
                    InfoRow("سرعة الرفع (Up)", info.upstreamRateKbps ?: "—", Icons.Default.Upload)
                    InfoRow("السرعة القصوى", info.maxDownstreamKbps ?: "—", Icons.AutoMirrored.Filled.TrendingUp)
                    InfoRow("هامش التشويش (SNR)", info.snrDownDb ?: "—", Icons.Default.SignalCellularAlt)
                    InfoRow("التوهين (Attenuation)", info.attenuationDownDb ?: "—", Icons.Default.Timeline)
                }
            }
        }

        // Real Reboot Action Card (opens authenticated Huawei Reset/Reboot page)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.PowerSettingsNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = "إعادة تشغيل الراوتر (Reboot)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    text = "يفتح صفحة إعادة التشغيل الرسمية داخل جلسة الراوتر المسجل بها لتنفيذ إعادة إقلاع حقيقية لجهاز Huawei DN8245V-56 بدون أي محاكاة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = { showRebootConfirm = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("dashboard_reboot_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("إعادة تشغيل الراوتر الآن", fontWeight = FontWeight.Bold)
                }
            }
        }

        OutlinedButton(
            onClick = onShowDebug,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("dashboard_debug_button"),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.BugReport, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("تفاصيل التشخيص والاتصال")
        }
    }

    if (showRebootConfirm) {
        AlertDialog(
            onDismissRequest = { showRebootConfirm = false },
            icon = { Icon(Icons.Default.PowerSettingsNew, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("تأكيد فتح إعادة تشغيل الراوتر", fontWeight = FontWeight.Bold) },
            text = {
                Text("سيتم نقلك مباشرة إلى صفحة إعادة التشغيل الرسمية في راوتر Huawei DN8245V-56 لتأكيد Restart. سينقطع الإنترنت لمدة دقيقة تقريبًا بعد التنفيذ.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRebootConfirm = false
                        onOpenRouterPage(RouterPageTarget.REBOOT)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("متابعة")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRebootConfirm = false }) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
fun InfoRow(
    label: String,
    value: String,
    icon: ImageVector,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}
