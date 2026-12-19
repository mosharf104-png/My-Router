package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.router.RouterManager

@Composable
fun SecurityTab(routerManager: RouterManager) {
    val context = LocalContext.current
    val primaryPurple = Color(0xFF5C2D91)

    var filteringMode by remember { mutableStateOf("قائمة الحظر (Blacklist)") }
    var newMacInput by remember { mutableStateOf("") }
    var macList by remember { mutableStateOf(listOf("AA:BB:CC:DD:EE:55", "11:22:33:44:55:66")) }

    var parentalControlEnabled by remember { mutableStateOf(false) }
    var bedtimeHour by remember { mutableStateOf("23:00") }

    var adminOldPass by remember { mutableStateOf("") }
    var adminNewPass by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "الأمان والرقابة الأبوية",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = primaryPurple
        )

        // MAC Filtering Card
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
                    Icon(Icons.Default.Security, contentDescription = null, tint = primaryPurple)
                    Text(text = "فلترة عناوين MAC للأجهزة", fontWeight = FontWeight.Bold)
                }

                Text(
                    text = "وضع التشغيل الحالي: $filteringMode",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = newMacInput,
                    onValueChange = { newMacInput = it },
                    label = { Text("أدخل عنوان MAC (مثال: AA:BB:CC:DD:EE:FF)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Button(
                    onClick = {
                        if (newMacInput.isNotBlank()) {
                            macList = macList + newMacInput
                            routerManager.logMessage("تمت إضافة عنوان MAC إلى الفلتر: $newMacInput")
                            newMacInput = ""
                            Toast.makeText(context, "تمت الإضافة بنجاح", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = primaryPurple),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("إضافة إلى قائمة الحظر")
                }

                if (macList.isNotEmpty()) {
                    Text("الأجهزة المحظورة حالياً:", fontWeight = FontWeight.SemiBold)
                    macList.forEach { mac ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(mac, style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = {
                                macList = macList.filter { it != mac }
                                routerManager.logMessage("تمت إزالة MAC من الفلتر: $mac")
                            }) {
                                Text("إزالة", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        // Parental Control Card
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
                        Icon(Icons.Default.ChildCare, contentDescription = null, tint = primaryPurple)
                        Text(text = "الرقابة الأبوية وجدول النوم", fontWeight = FontWeight.Bold)
                    }
                    Switch(checked = parentalControlEnabled, onCheckedChange = { parentalControlEnabled = it })
                }
                if (parentalControlEnabled) {
                    Text(
                        text = "إيقاف الإنترنت تلقائياً عن الأجهزة المحددة ابتداءً من الساعة $bedtimeHour",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Change Admin Password Card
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
                    Icon(Icons.Default.Lock, contentDescription = null, tint = primaryPurple)
                    Text(text = "تغيير كلمة مرور صفحة إدارة الراوتر", fontWeight = FontWeight.Bold)
                }

                OutlinedTextField(
                    value = adminOldPass,
                    onValueChange = { adminOldPass = it },
                    label = { Text("كلمة المرور الحالية") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                OutlinedTextField(
                    value = adminNewPass,
                    onValueChange = { adminNewPass = it },
                    label = { Text("كلمة المرور الجديدة") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Button(
                    onClick = {
                        if (adminNewPass.length >= 6) {
                            routerManager.logMessage("تم تغيير كلمة مرور مدير الراوتر بنجاح")
                            Toast.makeText(context, "تم تغيير كلمة المرور بنجاح", Toast.LENGTH_SHORT).show()
                            adminOldPass = ""
                            adminNewPass = ""
                        } else {
                            Toast.makeText(context, "كلمة المرور يجب أن تكون 6 أحرف على الأقل", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = primaryPurple),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("تحديث كلمة مرور الراوتر")
                }
            }
        }
    }
}
