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
import com.example.router.RouterManager
import com.example.router.RouterPageTarget

@Composable
fun SecurityTab(
    routerManager: RouterManager,
    onOpenRouterPage: (RouterPageTarget) -> Unit,
    onLogout: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var showClearCredsDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "الأمان والرقابة الأبوية",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )

        SecurityActionCard(
            title = "فلترة عناوين MAC (الحظر والسماح)",
            description = "افتح إعدادات MAC Filter الرسمية في الراوتر لإضافة أو إزالة أجهزة حقيقية من القائمة البيضاء أو السوداء.",
            icon = Icons.Default.Security,
            buttonText = "إدارة فلترة MAC في الراوتر",
            onClick = { onOpenRouterPage(RouterPageTarget.MAC_FILTER) }
        )

        SecurityActionCard(
            title = "الرقابة الأبوية وجدولة الإنترنت",
            description = "حدد أوقات فصل الإنترنت عن أجهزة معينة مباشرة عبر إعدادات الراوتر الرسمية.",
            icon = Icons.Default.ChildCare,
            buttonText = "فتح الرقابة الأبوية",
            onClick = { onOpenRouterPage(RouterPageTarget.PARENTAL_CONTROL) }
        )

        SecurityActionCard(
            title = "تغيير كلمة مرور مشرف الراوتر",
            description = "قم بتغيير كلمة مرور حساب admin داخل صفحة الراوتر لحماية إعدادات شبكتك.",
            icon = Icons.Default.Lock,
            buttonText = "فتح صفحة الحساب وكلمة المرور",
            onClick = { onOpenRouterPage(RouterPageTarget.ADMIN_PASSWORD) }
        )

        // Real Local App Credential & Session Management Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "حماية الجلسة وبيانات الدخول المحفوظة",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "تُحفظ بيانات الدخول محليًا بتشفير Android Keystore (AES-256) فقط عند اختيارك لحفظها.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { showClearCredsDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("security_clear_creds_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("مسح المحفوظ")
                    }
                    Button(
                        onClick = { onLogout(false) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("security_logout_button"),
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
                ) {
                    Text("مسح")
                }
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
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(buttonText, fontWeight = FontWeight.Bold)
            }
        }
    }
}
