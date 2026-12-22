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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.router.HuaweiSessionEngine
import com.example.router.LiveWifiBand
import com.example.router.RouterCommandResult
import com.example.router.RouterManager
import com.example.router.RouterPageTarget
import com.example.ui.theme.Band24Color
import com.example.ui.theme.Band5Color
import com.example.ui.theme.StatusOffline
import com.example.ui.theme.StatusOnline
import kotlinx.coroutines.launch

@Composable
fun WifiTab(
    routerManager: RouterManager,
    sessionEngine: HuaweiSessionEngine,
    onOpenFallbackPage: (RouterPageTarget) -> Unit
) {
    val bands by routerManager.liveWifiBands.collectAsState()
    val actionStatus by routerManager.actionStatus.collectAsState()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val band24 = bands.firstOrNull { it.bandLabel == "2.4GHz" }
    val band5 = bands.firstOrNull { it.bandLabel == "5GHz" }

    var editingBand by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "إدارة الواي فاي داخل التطبيق",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "يقرأ ويعدّل إعدادات الشبكة مباشرة في الراوتر دون مغادرة التطبيق.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = {
                    if (!actionStatus.isBusy) {
                        coroutineScope.launch {
                            sessionEngine.refreshSection(RouterPageTarget.WIFI_24)
                            sessionEngine.refreshSection(RouterPageTarget.WIFI_5)
                        }
                    }
                },
                enabled = !actionStatus.isBusy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("wifi_refresh_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("تحديث")
            }
        }

        WifiBandControlCard(
            title = "شبكة 2.4GHz (المدى الأوسع)",
            band = band24,
            icon = Icons.Default.Wifi,
            accent = Band24Color,
            busy = actionStatus.isBusy,
            editTag = "wifi_edit_24_button",
            onEdit = { editingBand = "2.4GHz" },
            onFallback = { onOpenFallbackPage(RouterPageTarget.WIFI_24) }
        )

        WifiBandControlCard(
            title = "شبكة 5GHz (السرعة الفائقة)",
            band = band5,
            icon = Icons.Default.WifiTethering,
            accent = Band5Color,
            busy = actionStatus.isBusy,
            editTag = "wifi_edit_5_button",
            onEdit = { editingBand = "5GHz" },
            onFallback = { onOpenFallbackPage(RouterPageTarget.WIFI_5) }
        )

        // Secondary optional shortcuts for less-common pages
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("خيارات واي فاي إضافية (متقدمة)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onOpenFallbackPage(RouterPageTarget.GUEST_WIFI) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("wifi_open_guest_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("شبكة الضيوف")
                    }
                    OutlinedButton(
                        onClick = { onOpenFallbackPage(RouterPageTarget.WPS) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("wifi_open_wps_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("إعدادات WPS")
                    }
                }
            }
        }
    }

    editingBand?.let { bandLabel ->
        val current = if (bandLabel == "5GHz") band5 else band24
        WifiEditDialog(
            bandLabel = bandLabel,
            initial = current,
            onDismiss = { editingBand = null },
            onApply = { newSsid, newPass, enabled, hidden ->
                editingBand = null
                coroutineScope.launch {
                    val res = sessionEngine.updateWifiSettings(
                        bandLabel = bandLabel,
                        newSsid = newSsid.ifBlank { null },
                        newPassword = newPass.ifBlank { null },
                        enabled = enabled,
                        hidden = hidden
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
private fun WifiBandControlCard(
    title: String,
    band: LiveWifiBand?,
    icon: ImageVector,
    accent: Color,
    busy: Boolean,
    editTag: String,
    onEdit: () -> Unit,
    onFallback: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(color = accent.copy(alpha = 0.14f), shape = RoundedCornerShape(12.dp), modifier = Modifier.size(42.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = accent) }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = accent)
                    Text(
                        text = band?.ssid?.let { "الاسم الحالي: $it" } ?: "اضغط «تحديث» لسحب الاسم الحالي من الراوتر",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                band?.enabled?.let { en ->
                    Surface(
                        color = if (en) StatusOnline.copy(alpha = 0.15f) else StatusOffline.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (en) "مفعّلة" else "مغلقة",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (en) StatusOnline else StatusOffline
                        )
                    }
                }
            }

            if (band != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                band.hidden?.let { h ->
                    InfoRow(
                        label = "الظهور",
                        value = if (h) "مخفية" else "ظاهرة للجميع",
                        icon = if (h) Icons.Default.VisibilityOff else Icons.Default.Visibility
                    )
                }
                band.channel?.let { ch -> InfoRow("القناة (Channel)", ch, Icons.Default.Tune) }
                band.securityMode?.let { sec -> InfoRow("نوع الحماية", sec, Icons.Default.Shield) }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onEdit,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = accent),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).height(48.dp).testTag(editTag)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تعديل الإعدادات", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onFallback,
                    modifier = Modifier.height(48.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Default.OpenInBrowser, contentDescription = "الصفحة الأصلية", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun WifiEditDialog(
    bandLabel: String,
    initial: LiveWifiBand?,
    onDismiss: () -> Unit,
    onApply: (ssid: String, password: String, enabled: Boolean, hidden: Boolean) -> Unit
) {
    var ssid by remember { mutableStateOf(initial?.ssid ?: "") }
    var password by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(initial?.enabled ?: true) }
    var hidden by remember { mutableStateOf(initial?.hidden ?: false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل واي فاي $bandLabel", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = ssid,
                    onValueChange = { ssid = it; error = null },
                    label = { Text("اسم الشبكة (SSID)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("wifi_edit_ssid_input"),
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text("كلمة مرور جديدة (اتركها فارغة لعدم التغيير)") },
                    singleLine = true,
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPass = !showPass }) {
                            Icon(if (showPass) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("wifi_edit_password_input"),
                    shape = RoundedCornerShape(12.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("تفعيل الشبكة")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("إخفاء الشبكة (Hidden SSID)")
                    Switch(checked = hidden, onCheckedChange = { hidden = it })
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (password.isNotEmpty() && password.length < 8) {
                        error = "كلمة مرور الواي فاي يجب أن تكون 8 أحرف على الأقل."
                        return@Button
                    }
                    if (ssid.isBlank() && password.isBlank() && initial == null) {
                        error = "أدخل اسم الشبكة أو كلمة مرور جديدة أولًا."
                        return@Button
                    }
                    onApply(ssid.trim(), password, enabled, hidden)
                },
                modifier = Modifier.testTag("wifi_edit_apply_button")
            ) {
                Text("حفظ وتطبيق بالراوتر")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}
