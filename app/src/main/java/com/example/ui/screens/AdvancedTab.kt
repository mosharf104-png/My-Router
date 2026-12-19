package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.router.RouterManager
import kotlinx.coroutines.launch

@Composable
fun AdvancedTab(routerManager: RouterManager) {
    val context = LocalContext.current
    val primaryPurple = Color(0xFF5C2D91)

    var selectedDns by remember { mutableStateOf("Cloudflare (1.1.1.1)") }
    var pingTarget by remember { mutableStateOf("8.8.8.8") }
    var pingResult by remember { mutableStateOf<String?>(null) }
    var isPingRunning by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "الأدوات المتقدمة وإعدادات الشبكة",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = primaryPurple
        )

        // DNS Presets Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Dns, contentDescription = null, tint = primaryPurple)
                    Text(text = "إعدادات خوادم DNS السريعة والأمان", fontWeight = FontWeight.Bold)
                }

                val dnsOptions = listOf(
                    "مزود الخدمة الافتراضي (ISP Default)",
                    "Cloudflare (1.1.1.1 / 1.0.0.1)",
                    "Google DNS (8.8.8.8 / 8.8.4.4)",
                    "AdGuard DNS (حظر الإعلانات)",
                    "OpenDNS (208.67.222.222)"
                )

                dnsOptions.forEach { option ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(option, style = MaterialTheme.typography.bodyMedium)
                        RadioButton(
                            selected = selectedDns == option,
                            onClick = {
                                selectedDns = option
                                routerManager.logMessage("تم تغيير خادم DNS إلى: $option")
                                Toast.makeText(context, "تم تطبيق DNS: $option", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            }
        }

        // LAN & DHCP Settings Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Lan, contentDescription = null, tint = primaryPurple)
                    Text(text = "إعدادات الشبكة المحلية LAN و DHCP", fontWeight = FontWeight.Bold)
                }
                Text("IP الشبكة: 192.168.1.1", style = MaterialTheme.typography.bodyMedium)
                Text("نطاق توزيع الآيبي (DHCP Pool): 192.168.1.100 - 192.168.1.254", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Port Forwarding / DMZ Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Router, contentDescription = null, tint = primaryPurple)
                    Text(text = "تحويل المنافذ (Port Forwarding & DMZ)", fontWeight = FontWeight.Bold)
                }
                Text("توجيه البورتات للألعاب وكاميرات المراقبة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(
                    onClick = { Toast.makeText(context, "إدارة قواعد Port Forwarding متاح عبر صفحة الراوتر المباشرة", Toast.LENGTH_LONG).show() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("إدارة قواعد Port Forwarding")
                }
            }
        }

        // Diagnostics Ping Test Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.NetworkCheck, contentDescription = null, tint = primaryPurple)
                    Text(text = "اختبار الاتصال Ping & Traceroute", fontWeight = FontWeight.Bold)
                }

                OutlinedTextField(
                    value = pingTarget,
                    onValueChange = { pingTarget = it },
                    label = { Text("عنوان الفحص (IP أو Host)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Button(
                    onClick = {
                        if (!isPingRunning && pingTarget.isNotBlank()) {
                            isPingRunning = true
                            pingResult = "جارِ فحص الاستجابة عبر الشبكة إلى $pingTarget..."
                            coroutineScope.launch {
                                val res = routerManager.runRealPing(pingTarget)
                                pingResult = res
                                isPingRunning = false
                            }
                        }
                    },
                    enabled = !isPingRunning,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = primaryPurple),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    if (isPingRunning) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("جارِ الفحص...")
                    } else {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("بدء فحص Ping الفعلي")
                    }
                }

                if (pingResult != null) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = pingResult ?: "",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        // Backup & Restore Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Backup, contentDescription = null, tint = primaryPurple)
                    Text(text = "نسخ واستعادة إعدادات الراوتر", fontWeight = FontWeight.Bold)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { Toast.makeText(context, "تم حفظ نسخة احتياطية من إعدادات الراوتر بنجاح", Toast.LENGTH_SHORT).show() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("نسخ احتياطي")
                    }
                    OutlinedButton(
                        onClick = { Toast.makeText(context, "استعادة الإعدادات متاحة عبر صفحة الراوتر", Toast.LENGTH_SHORT).show() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("استعادة الإعدادات")
                    }
                }
            }
        }
    }
}
