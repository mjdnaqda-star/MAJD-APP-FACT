package com.agon.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.agon.app.data.Role
import com.agon.app.data.Routes
import com.agon.app.data.label
import com.agon.app.data.landingRouteFor
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.AppViewModel

fun landingRoute(vm: AppViewModel): String =
    landingRouteFor(vm.role, vm.session?.activeWellId, vm.membershipsForSession().size)

@Composable
fun LoginScreen(vm: AppViewModel, onLoggedIn: () -> Unit) {
    var loginId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showInvite by remember { mutableStateOf(false) }
    var showRecover by remember { mutableStateOf(false) }

    FormScreen("") {
        Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
                Icon(Icons.Default.WaterDrop, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(18.dp).size(42.dp))
            }
            Text("إدارة منظومة المياه", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
            Text("نظام إداري وتشغيلي ومالي متكامل — يعمل دون إنترنت", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        AppCard {
            SectionTitle("تسجيل الدخول المعتمد", Icons.Default.Lock)
            Text("أدخل رقم الهاتف أو معرف الدخول وكلمة المرور الخاصة بحسابك.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AppTextField(loginId, { loginId = it }, "رقم الهاتف أو معرف الدخول", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
            AppTextField(password, { password = it }, "كلمة المرور", icon = Icons.Default.Lock, password = true)
            if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            PrimaryButton("دخول إلى المنظومة", {
                val e = vm.login(loginId, password)
                if (e != null) error = e else { error = null; onLoggedIn() }
            }, icon = Icons.Default.ArrowForward)
        }
        AppCard {
            SectionTitle("حساب جديد أو استعادة وصول", Icons.Default.AdminPanelSettings)
            SecondaryButton("لدي رمز دعوة — قبول الدعوة", { showInvite = true }, icon = Icons.Default.QrCode)
            SecondaryButton("استعادة الوصول برمز دعوة سابق", { showRecover = true }, icon = Icons.Default.Refresh)
            Text("الدعوات تُدار من حسابي المطوّر والمدير فقط، ويتم التحقق من الرمز والهاتف وصلاحيته قبل إنشاء أي حساب.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (showInvite) InviteDialog(vm, onDismiss = { showInvite = false })
    if (showRecover) RecoverDialog(vm, onDismiss = { showRecover = false })
}

@Composable
private fun InviteDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (done) "تم إنشاء الحساب" else "قبول دعوة انضمام") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (done) {
                    Text("تم التحقق من الرمز ومطابقة الهاتف وإنشاء العضوية. يمكنك الآن تسجيل الدخول.", color = MaterialTheme.colorScheme.primary)
                } else {
                    Text("مطابقة الرمز مع رقم الهاتف المحدد، واستخدام مرة واحدة فقط.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AppTextField(code, { code = it }, "رمز الدعوة (INV-…)", icon = Icons.Default.Key)
                    AppTextField(phone, { phone = it }, "رقم الهاتف المرتبط بالدعوة", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
                    AppTextField(name, { name = it }, "الاسم الكامل", icon = Icons.Default.Person)
                    AppTextField(password, { password = it }, "تعيين كلمة مرور", icon = Icons.Default.Lock, password = true)
                    if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    PrimaryButton("قبول الدعوة وإنشاء الحساب", {
                        val e = vm.acceptInvite(code, phone, name, password)
                        if (e != null) error = e else { error = null; done = true }
                    }, icon = Icons.Default.Check)
                    SecondaryButton("رفض الدعوة", {
                        val e = vm.rejectInvite(code, phone)
                        if (e != null) error = e else onDismiss()
                    }, icon = Icons.Default.Close)
                }
            }
        },
        confirmButton = { if (done) Button(onClick = onDismiss) { Text("حسنًا") } },
        dismissButton = { if (!done) TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

@Composable
private fun RecoverDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("استعادة الوصول الآمنة") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (done) Text("تم تعيين كلمة مرور جديدة بعد التحقق من رمز الدعوة المقبول.", color = MaterialTheme.colorScheme.primary)
                else {
                    Text("يُقبل فقط رمز دعوة مقبول سابقًا ومرتبط بنفس رقم الهاتف.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AppTextField(phone, { phone = it }, "رقم الهاتف المسجل", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
                    AppTextField(code, { code = it }, "رمز الدعوة السابق", icon = Icons.Default.Key)
                    AppTextField(password, { password = it }, "كلمة المرور الجديدة", icon = Icons.Default.Lock, password = true)
                    if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    PrimaryButton("التحقق وتحديث كلمة المرور", {
                        val e = vm.recoverAccess(phone, code, password)
                        if (e != null) error = e else { error = null; done = true }
                    }, icon = Icons.Default.Refresh)
                }
            }
        },
        confirmButton = { if (done) Button(onClick = onDismiss) { Text("حسنًا") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

@Composable
fun WellPickerScreen(vm: AppViewModel, onPicked: () -> Unit) {
    FormScreen("اختيار المؤسسة / البئر", "لديك أكثر من عضوية فعالة — اختر السياق صراحةً") {
        vm.membershipsForSession().forEach { m ->
            val well = vm.state.value.wells.firstOrNull { it.id == m.wellId }
            AppCard {
                SectionTitle(well?.name ?: m.wellId, Icons.Default.WaterDrop)
                InfoRow("الدور", m.role.label())
                InfoRow("رمز البئر", well?.code ?: "-")
                PrimaryButton("الدخول إلى هذا البئر", {
                    val e = vm.selectWell(m.wellId); if (e == null) onPicked() else vm.showToast(e)
                }, icon = Icons.Default.ArrowForward)
            }
        }
        SecondaryButton("تسجيل الخروج", { vm.logout() }, icon = Icons.Default.Logout)
    }
}

@Composable
fun NoMembershipScreen(vm: AppViewModel) {
    FormScreen("لا توجد عضوية تشغيلية", "الحساب معتمد لكنه غير مرتبط ببئر نشط") {
        EmptyState("لا يمكن عرض أي بيانات قبل منحك عضوية فعالة في بئر محدد. تواصل مع المطوّر أو مدير البئر لإصدار دعوة صحيحة.", Icons.Default.Lock)
        SecondaryButton("تسجيل الخروج", { vm.logout() }, icon = Icons.Default.Logout)
    }
}

@Composable
fun AccessDeniedScreen(onBack: () -> Unit) {
    FormScreen("الوصول غير مصرح به") {
        EmptyState("هذه الواجهة معطلة أو خارج صلاحية دورك أو عضويتك الحالية. تم منع الوصول المباشر وحماية البيانات.", Icons.Default.Security)
        PrimaryButton("العودة إلى الرئيسية", onBack, icon = Icons.Default.Dashboard)
    }
}
