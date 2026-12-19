package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.router.RouterManager

@Composable
fun WifiTab(routerManager: RouterManager) {
    val context = LocalContext.current
    val primaryPurple = Color(0xFF5C2D91)

    var s24Ssid by remember { mutableStateOf(routerManager.wifi24Ssid.value) }
    var s24Pass by remember { mutableStateOf(routerManager.wifi24Pass.value) }
    var s24Enabled by remember { mutableStateOf(routerManager.wifi24Enabled.value) }
    var s24Hidden by remember { mutableStateOf(routerManager.wifi24Hidden.value) }
    var showPass24 by remember { mutableStateOf(false) }

    var s5Ssid by remember { mutableStateOf(routerManager.wifi5Ssid.value) }
    var s5Pass by remember { mutableStateOf(routerManager.wifi5Pass.value) }
    var s5Enabled by remember { mutableStateOf(routerManager.wifi5Enabled.value) }
    var s5Hidden by remember { mutableStateOf(routerManager.wifi5Hidden.value) }
    var showPass5 by remember { mutableStateOf(false) }

    var guestEn by remember { mutableStateOf(routerManager.guestEnabled.value) }
    var guestSsid by remember { mutableStateOf(routerManager.guestSsid.value) }
    var guestPass by remember { mutableStateOf(routerManager.guestPass.value) }
    var wpsEn by remember { mutableStateOf(routerManager.wpsEnabled.value) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "إعدادات شبكات الواي فاي (Dual Band)",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = primaryPurple
        )

        // 2.4GHz Card
        WifiBandCard(
            title = "شبكة 2.4GHz (المدى الواسع)",
            enabled = s24Enabled,
            onToggleEnabled = { s24Enabled = it },
            ssid = s24Ssid,
            onSsidChange = { s24Ssid = it },
            pass = s24Pass,
            onPassChange = { s24Pass = it },
            hidden = s24Hidden,
            onToggleHidden = { s24Hidden = it },
            showPass = showPass24,
            onToggleShowPass = { showPass24 = !showPass24 },
            accentColor = Color(0xFFEF6C00)
        )

        // 5GHz Card
        WifiBandCard(
            title = "شبكة 5GHz (السرعة الفائقة)",
            enabled = s5Enabled,
            onToggleEnabled = { s5Enabled = it },
            ssid = s5Ssid,
            onSsidChange = { s5Ssid = it },
            pass = s5Pass,
            onPassChange = { s5Pass = it },
            hidden = s5Hidden,
            onToggleHidden = { s5Hidden = it },
            showPass = showPass5,
            onToggleShowPass = { showPass5 = !showPass5 },
            accentColor = Color(0xFF00897B)
        )

        // Guest Wi-Fi Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Group, contentDescription = null, tint = primaryPurple)
                        Text(text = "شبكة الضيوف (Guest Wi-Fi)", fontWeight = FontWeight.Bold)
                    }
                    Switch(checked = guestEn, onCheckedChange = { guestEn = it })
                }
                if (guestEn) {
                    OutlinedTextField(
                        value = guestSsid,
                        onValueChange = { guestSsid = it },
                        label = { Text("اسم شبكة الضيوف") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = guestPass,
                        onValueChange = { guestPass = it },
                        label = { Text("كلمة سر الضيوف") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        // WPS Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Row(
                modifier = Modifier.padding(16.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Router, contentDescription = null, tint = primaryPurple)
                    Column {
                        Text(text = "خاصية الاتصال السريع WPS", fontWeight = FontWeight.Bold)
                        Text(text = "توصيل الأجهزة بضغط زر دون كلمة سر", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Switch(checked = wpsEn, onCheckedChange = { wpsEn = it })
            }
        }

        Button(
            onClick = {
                routerManager.wifi24Ssid.value = s24Ssid
                routerManager.wifi24Pass.value = s24Pass
                routerManager.wifi5Ssid.value = s5Ssid
                routerManager.wifi5Pass.value = s5Pass
                routerManager.guestEnabled.value = guestEn
                routerManager.wpsEnabled.value = wpsEn
                routerManager.logMessage("تم تطبيق وحفظ إعدادات الواي فاي للراوتر بنجاح")
                Toast.makeText(context, "تم حفظ وتطبيق إعدادات الواي فاي بنجاح", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = primaryPurple),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.Save, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("حفظ وتطبيق التغييرات على الراوتر", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun WifiBandCard(
    title: String,
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    ssid: String,
    onSsidChange: (String) -> Unit,
    pass: String,
    onPassChange: (String) -> Unit,
    hidden: Boolean,
    onToggleHidden: (Boolean) -> Unit,
    showPass: Boolean,
    onToggleShowPass: () -> Unit,
    accentColor: Color
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Wifi, contentDescription = null, tint = accentColor)
                    Text(text = title, fontWeight = FontWeight.Bold, color = accentColor)
                }
                Switch(checked = enabled, onCheckedChange = onToggleEnabled)
            }

            if (enabled) {
                OutlinedTextField(
                    value = ssid,
                    onValueChange = onSsidChange,
                    label = { Text("اسم الشبكة (SSID)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                OutlinedTextField(
                    value = pass,
                    onValueChange = onPassChange,
                    label = { Text("كلمة المرور") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = onToggleShowPass) {
                            Icon(
                                imageVector = if (showPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null
                            )
                        }
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("إخفاء الشبكة (Hide SSID)")
                    Switch(checked = hidden, onCheckedChange = onToggleHidden)
                }
            }
        }
    }
}
