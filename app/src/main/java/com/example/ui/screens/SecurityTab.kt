package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.router.HuaweiSessionEngine
import com.example.router.RouterCommandResult
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import kotlinx.coroutines.launch

@Composable
fun SecurityTab(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    onOpenFallbackPage: (RouterPageTarget) -> Unit,
    onLogout: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val rules by routerManager.macFilterRules.collectAsState()
    val actionStatus by routerManager.actionStatus.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var showClearCredsDialog by remember { mutableStateOf(false) }
    var showAddMacDialog by remember { mutableStateOf(false) }
    var macInput by remember { mutableStateOf("") }
    var macError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "الأمان والتحكم في الوصول",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )

        // In-App MAC Filter Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("قائمة الحظر (MAC Filter)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    IconButton(
                        onClick = {
                            if (!actionStatus.isBusy) {
                                coroutineScope.launch { sessionEngine.refreshSection(RouterPageTarget.MAC_FILTER) }
                            }
                        },
                        enabled = !actionStatus.isBusy
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث قائمة الحظر")
                    }
                }

                if (rules.isEmpty()) {
                    Text(
                        text = "لا توجد قواعد MAC مقروءة حاليًا. اضغط إضافة لحظر جهاز مباشرة أو تحديث لسحب القواعد من الراوتر.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    rules.forEach { rule ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(rule.macAddress, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                if (rule.label.isNotBlank()) {
                                    Text(rule.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { macInput = ""; macError = null; showAddMacDialog = true },
                        enabled = !actionStatus.isBusy,
                        modifier = Modifier.weight(1f).height(48.dp).testTag("security_add_mac_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("حظر MAC داخل التطبيق", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onOpenFallbackPage(RouterPageTarget.MAC_FILTER) },
                        modifier = Modifier.height(48.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.OpenInBrowser, contentDescription = "صفحة MAC الأصلية", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Parental Control & Admin Password (advanced pages)
        SecurityActionCard(
            title = "الرقابة الأبوية وجدولة الإنترنت",
            description = "افتح إعدادات جدولة فصل الإنترنت المتقدمة للراوتر عند الحاجة.",
            icon = Icons.Default.ChildCare,
            buttonText = "إدارة الرقابة الأبوية",
            onClick = { onOpenFallbackPage(RouterPageTarget.PARENTAL_CONTROL) }
        )

        SecurityActionCard(
            title = "تغيير كلمة مرور مشرف الراوتر",
            description = "تغيير كلمة مرور حساب admin لحماية إعدادات شبكتك.",
            icon = Icons.Default.Lock,
            buttonText = "فتح إعدادات الحساب",
            onClick = { onOpenFallbackPage(RouterPageTarget.ADMIN_PASSWORD) }
        )

        // Local encrypted credentials & logout
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("حماية الجلسة والبيانات المحفوظة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "تُحفظ بيانات الدخول محليًا بتشفير Android Keystore (AES-256) فقط عند اختيارك لحفظها.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showClearCredsDialog = true },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("security_clear_creds_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("مسح المحفوظ") }
                    Button(
                        onClick = { onLogout(false) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f).height(48.dp).testTag("security_logout_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("تسجيل الخروج")
                    }
                }
            }
        }
    }

    if (showAddMacDialog) {
        AlertDialog(
            onDismissRequest = { showAddMacDialog = false },
            title = { Text("إضافة جهاز لقائمة الحظر", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = macInput,
                    onValueChange = { macInput = it; macError = null },
                    label = { Text("عنوان MAC") },
                    placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                    isError = macError != null,
                    supportingText = macError?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
            },
            confirmButton = {
                Button(onClick = {
                    val clean = macInput.trim().uppercase()
                    if (!RouterSecurityHelper.isValidMacAddress(clean)) {
                        macError = "صيغة MAC غير صحيحة (مثال: AA:BB:CC:DD:EE:FF)"
                        return@Button
                    }
                    showAddMacDialog = false
                    coroutineScope.launch {
                        val res = sessionEngine.blockDeviceMac(clean)
                        val msg = when (res) {
                            is RouterCommandResult.Success -> res.message
                            is RouterCommandResult.Failed -> res.message
                            is RouterCommandResult.SessionExpired -> res.message
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }) { Text("تطبيق الحظر") }
            },
            dismissButton = {
                TextButton(onClick = { showAddMacDialog = false }) { Text("إلغاء") }
            }
        )
    }

    if (showClearCredsDialog) {
        AlertDialog(
            onDismissRequest = { showClearCredsDialog = false },
            title = { Text("مسح بيانات الدخول المشفرة") },
            text = { Text("هل تريد حذف اسم المستخدم وكلمة المرور المحفوظين داخل هذا الهاتف نهائيًا؟") },
            confirmButton = {
                Button(
                    onClick = {
                        routerManager.clearSavedCredentials()
                        showClearCredsDialog = false
                        Toast.makeText(context, "تم مسح البيانات المشفرة بنجاح", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("مسح") }
            },
            dismissButton = {
                TextButton(onClick = { showClearCredsDialog = false }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun SecurityActionCard(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    buttonText: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(text = description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(
                onClick = onClick,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(buttonText, fontWeight = FontWeight.Bold)
            }
        }
    }
}
