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
import com.example.router.MacFilterMode
import com.example.router.RouterCommandResult
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.router.RouterSecurityHelper
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.launch

@Composable
fun SecurityTab(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    onOpenFallbackPage: (RouterPageTarget) -> Unit,
    onLogout: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val macState by routerManager.macFilterState.collectAsState()
    val pendingDeviceMac by routerManager.pendingDeviceMac.collectAsState()
    val actionStatus by routerManager.actionStatus.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var showClearCredsDialog by remember { mutableStateOf(false) }
    var showAddMacDialog by remember { mutableStateOf(false) }
    var macInput by remember { mutableStateOf("") }
    var macError by remember { mutableStateOf<String?>(null) }

    fun showResultToast(res: RouterCommandResult) {
        val msg = when (res) {
            is RouterCommandResult.Success -> res.message
            is RouterCommandResult.Failed -> res.message
            is RouterCommandResult.SessionExpired -> res.message
        }
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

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

        // Full In-App MAC Filter Control Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text("فلترة عناوين MAC", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                text = when {
                                    macState.isStale -> "بيانات قديمة — تعذر التحديث"
                                    !macState.pageFound -> "لم يُقرأ بعد من الراوتر"
                                    else -> "الوضع الحالي: ${macState.currentMode.labelAr}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (macState.isStale) StatusWarning else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            if (!actionStatus.isBusy) {
                                coroutineScope.launch {
                                    val res = sessionEngine.refreshSection(RouterPageTarget.MAC_FILTER)
                                    if (res !is RouterCommandResult.Success) showResultToast(res)
                                }
                            }
                        },
                        enabled = !actionStatus.isBusy,
                        modifier = Modifier.testTag("security_refresh_mac_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث قائمة الحظر")
                    }
                }

                if (macState.isStale && !macState.errorMessage.isNullOrBlank()) {
                    Surface(
                        color = StatusWarning.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = macState.errorMessage ?: "",
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Enable / Disable switch bound strictly to the router's verified flag
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("حالة الفلترة في الراوتر", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = when (macState.enabled) {
                                true -> "مفعّلة فعليًا"
                                false -> "معطّلة فعليًا (القواعد لا تمنع الاتصال)"
                                null -> "غير معروفة — اضغط تحديث لقراءتها"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when (macState.enabled) {
                                true -> StatusOnline
                                false -> StatusOffline
                                null -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Switch(
                        checked = macState.enabled == true,
                        enabled = !actionStatus.isBusy && macState.pageFound,
                        onCheckedChange = { wantEnabled ->
                            coroutineScope.launch {
                                showResultToast(sessionEngine.setMacFilterConfig(enabled = wantEnabled, mode = null))
                            }
                        },
                        modifier = Modifier.testTag("mac_filter_enable_switch")
                    )
                }

                // Blacklist / Whitelist selector — strictly mirrors what the firmware supports!
                if (macState.pageFound) {
                    val hasBoth = MacFilterMode.BLACKLIST in macState.supportedModes &&
                        MacFilterMode.WHITELIST in macState.supportedModes
                    if (hasBoth) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("وضع الفلترة", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = macState.currentMode == MacFilterMode.BLACKLIST,
                                    enabled = !actionStatus.isBusy,
                                    onClick = {
                                        if (macState.currentMode != MacFilterMode.BLACKLIST) {
                                            coroutineScope.launch {
                                                showResultToast(sessionEngine.setMacFilterConfig(enabled = null, mode = MacFilterMode.BLACKLIST))
                                            }
                                        }
                                    },
                                    label = { Text("قائمة سوداء (حظر)") },
                                    modifier = Modifier.weight(1f).testTag("mac_mode_blacklist_chip")
                                )
                                FilterChip(
                                    selected = macState.currentMode == MacFilterMode.WHITELIST,
                                    enabled = !actionStatus.isBusy,
                                    onClick = {
                                        if (macState.currentMode != MacFilterMode.WHITELIST) {
                                            coroutineScope.launch {
                                                showResultToast(sessionEngine.setMacFilterConfig(enabled = null, mode = MacFilterMode.WHITELIST))
                                            }
                                        }
                                    },
                                    label = { Text("قائمة بيضاء (سماح)") },
                                    modifier = Modifier.weight(1f).testTag("mac_mode_whitelist_chip")
                                )
                            }
                        }
                    } else if (macState.supportedModes.size == 1) {
                        Text(
                            text = "يدعم هذا السوفت وير وضعًا واحدًا فقط: ${macState.supportedModes.first().labelAr}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "لم تُرصد خيارات وضع القائمة السوداء/البيضاء في هذا الإصدار" +
                                (macState.rawModeLabel?.let { " (القيمة: $it)" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Rules List with real Remove / Unblock per row
                if (macState.rules.isEmpty()) {
                    Text(
                        text = if (macState.pageFound && !macState.isStale) {
                            "قائمة القواعد فارغة فعليًا داخل الراوتر."
                        } else {
                            "لا توجد قواعد مقروءة بعد. اضغط تحديث لسحب القائمة من الراوتر أو إضافة لإدراج جهاز."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text("القواعد المسجّلة (${macState.rules.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    macState.rules.forEach { rule ->
                        val isDeletingThis = pendingDeviceMac == RouterSecurityHelper.normalizeMac(rule.macAddress)
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(rule.macAddress, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                    if (rule.label.isNotBlank()) {
                                        Text(rule.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        coroutineScope.launch {
                                            showResultToast(sessionEngine.unblockDeviceMac(rule.macAddress))
                                        }
                                    },
                                    enabled = !isDeletingThis && !actionStatus.isBusy,
                                    modifier = Modifier.testTag("mac_rule_delete_${rule.macAddress}")
                                ) {
                                    if (isDeletingThis) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "حذف القاعدة",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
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
                        Text("إضافة MAC للحظر", fontWeight = FontWeight.Bold)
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
                    modifier = Modifier.fillMaxWidth().testTag("security_mac_input"),
                    shape = RoundedCornerShape(12.dp)
                )
            },
            confirmButton = {
                Button(onClick = {
                    val clean = RouterSecurityHelper.normalizeMac(macInput)
                    if (!RouterSecurityHelper.isValidMacAddress(clean)) {
                        macError = "صيغة MAC غير صحيحة (مثال: AA:BB:CC:DD:EE:FF)"
                        return@Button
                    }
                    showAddMacDialog = false
                    coroutineScope.launch { showResultToast(sessionEngine.blockDeviceMac(clean)) }
                }) { Text("تطبيق والتحقق") }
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
