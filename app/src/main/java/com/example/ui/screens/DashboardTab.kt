package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.router.RouterManager
import com.example.router.RouterStatus
import kotlinx.coroutines.launch

@Composable
fun DashboardTab(
    routerManager: RouterManager,
    onOpenWebView: () -> Unit,
    onShowDebug: () -> Unit
) {
    val status by routerManager.routerStatus.collectAsState()
    val gateway by routerManager.gatewayIp.collectAsState()
    val isWifi by routerManager.isWifiConnected.collectAsState()
    val isRebooting by routerManager.isRebooting.collectAsState()
    val rebootSecondsRemaining by routerManager.rebootSecondsRemaining.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    var showRebootDialog by remember { mutableStateOf(false) }

    val primaryPurple = Color(0xFF5C2D91)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Wi-Fi Connection Warning Banner if not on Wi-Fi
        if (!isWifi) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "لست متصلاً بش الواي فاي الخاص بالمنزل!",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "قد لا تتمكن من إدارة الراوتر (البوابة: $gateway) إلا عند الاتصال بشبكة الراوتر المحลية.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }

        // Quick Actions Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { showRebootDialog = true },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.weight(1.5f).height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("إعادة تشغيل", fontWeight = FontWeight.Bold)
            }

            OutlinedButton(
                onClick = { routerManager.checkNetworkAndGateway() },
                modifier = Modifier.weight(1f).height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Sync, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("تحديث")
            }

            Button(
                onClick = onOpenWebView,
                colors = ButtonDefaults.buttonColors(containerColor = primaryPurple),
                modifier = Modifier.weight(1.5f).height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Public, contentDescription = null)
                Spacer(modifier = Modifier.width(4.dp))
                Text("صفحة الراوتر", fontWeight = FontWeight.Bold)
            }
        }

        // Router Info Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = status.routerModel,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = primaryPurple
                        )
                        Text(
                            text = "إصدار البرنامج: ${status.firmwareVersion}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Badge(
                        containerColor = Color(0xFF4CAF50),
                        contentColor = Color.White
                    ) {
                        Text(
                            text = status.healthBadge,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                InfoRow(label = "حالة الاتصال", value = status.dslStatus, icon = Icons.Default.CheckCircle, color = Color(0xFF4CAF50))
                InfoRow(label = "عنوان الآيبي الخارجي (WAN)", value = status.publicWanIp, icon = Icons.Default.Language)
                InfoRow(label = "مدة التشغيل (Uptime)", value = status.uptime, icon = Icons.Default.Timer)
                InfoRow(label = "بوابة الراوتر المحلية", value = gateway, icon = Icons.Default.Router)
            }
        }

        // VDSL2 Line Quality Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Speed, contentDescription = null, tint = primaryPurple)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "جودة خط VDSL2 والسرعة",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SpeedMetricBox(title = "سرعة التحميل (Down)", value = status.downstreamRate, color = primaryPurple)
                    SpeedMetricBox(title = "سرعة الرفع (Up)", value = status.upstreamRate, color = Color(0xFF00897B))
                }

                InfoRow(label = "السرعة القصوى المحتملة", value = status.maxAttainableRate, icon = Icons.AutoMirrored.Filled.TrendingUp)
                InfoRow(label = "هامش التشويش (SNR Margin)", value = status.snrMargin, icon = Icons.Default.SignalCellularAlt)
                InfoRow(label = "انخفاض الخط (Attenuation)", value = status.lineAttenuation, icon = Icons.Default.Timeline)
            }
        }

        // Dedicated Router Reboot Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.PowerSettingsNew, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Text(
                        text = "إعادة تشغيل الراوتر (Reboot / Restart)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    text = "يساعد إعادة تشغيل الراوتر على حل مشكلات بطء التحميل، تجديد جلسة اتصال PPPoE، وتفريغ ذاكرة راوتر Huawei DN8245V-56 دون فقدان أي إعدادات.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = { showRebootDialog = true },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("إعادة تشغيل الراوتر الآن (Reboot)", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Debug Trace Button
        OutlinedButton(
            onClick = onShowDebug,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.BugReport, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("تفاصيل التشخيص والاتصال (Debug Trace)")
        }
    }

    if (showRebootDialog) {
        AlertDialog(
            onDismissRequest = { showRebootDialog = false },
            title = { Text("تأكيد إعادة التشغيل (Restart)") },
            text = { Text("هل أنت متأكد من رغبتك في إعادة تشغيل الراوتر (Huawei DN8245V-56)؟ سينقطع الاتصال مؤقتاً لمدة دقيقة واحدة ثم يعود تلقائياً.") },
            confirmButton = {
                Button(
                    onClick = {
                        showRebootDialog = false
                        coroutineScope.launch {
                            routerManager.performReboot()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("إعادة تشغيل الآن")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRebootDialog = false }) {
                    Text("إلغاء")
                }
            }
        )
    }

    if (isRebooting) {
        AlertDialog(
            onDismissRequest = { /* uncancelable during reboot */ },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.error)
                    Text("جارِ إعادة تشغيل الراوتر...", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "$rebootSecondsRemaining ثانية",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                    LinearProgressIndicator(
                        progress = { (60 - rebootSecondsRemaining) / 60f },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = "يتم الآن إرسال أمر إعادة التشغيل وإعادة إقلاع راوتر Huawei DN8245V-56. سيتم استئناف الاتصال تلقائياً فور جاهزية الراوتر.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {}
        )
    }
}

@Composable
fun InfoRow(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(text = value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
fun SpeedMetricBox(title: String, value: String, color: Color) {
    Card(
        modifier = Modifier.width(160.dp),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.1f)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
        }
    }
}
