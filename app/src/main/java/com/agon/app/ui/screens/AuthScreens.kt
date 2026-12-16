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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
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
fun LoginScreen(vm: AppViewModel, onLoggedIn: (String) -> Unit) {
    val s by vm.state.collectAsState()
    val isLoggingIn by vm.isLoggingIn.collectAsState()
    val blockedUserId by vm.blockedDeviceUserId.collectAsState()
    val blockedReason by vm.blockedDeviceReason.collectAsState()
    val focusManager = LocalFocusManager.current
    var loginId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showInvite by remember { mutableStateOf(false) }
    var showRecover by remember { mutableStateOf(false) }
    var showBenRegister by remember { mutableStateOf(false) }
    var showDeviceChange by remember { mutableStateOf(false) }
    var showCloud by remember { mutableStateOf(false) }

    fun triggerLogin() {
        if (isLoggingIn) return
        error = null
        focusManager.clearFocus()
        vm.submitLogin(loginId, password) { err, targetRoute ->
            if (err != null) {
                error = err
            } else if (targetRoute != null) {
                error = null
                onLoggedIn(targetRoute)
            } else {
                error = "تعذر تحديد وجهة الدخول — يرجى المحاولة مجدداً"
            }
        }
    }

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
            AppTextField(
                value = loginId,
                onValueChange = { loginId = it; if (error != null) error = null },
                label = "رقم الهاتف أو معرف الدخول",
                modifier = Modifier.testTag("input_login_id"),
                icon = Icons.Default.Person,
                keyboardType = KeyboardType.Text,
                enabled = !isLoggingIn,
                imeAction = ImeAction.Next,
                onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
                autoCorrect = false
            )
            AppTextField(
                value = password,
                onValueChange = { password = it; if (error != null) error = null },
                label = "كلمة المرور",
                modifier = Modifier.testTag("input_login_password"),
                icon = Icons.Default.Lock,
                password = true,
                enabled = !isLoggingIn,
                imeAction = ImeAction.Done,
                onImeAction = { triggerLogin() },
                autoCorrect = false
            )
            if (error != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                        Text(
                            text = error ?: "",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("login_error_text")
                        )
                    }
                }
            }
            if (isLoggingIn) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("login_loading_indicator"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("جارٍ التحقق وتسجيل الدخول...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            PrimaryButton(
                text = if (isLoggingIn) "جارٍ الدخول..." else "دخول إلى المنظومة",
                onClick = { triggerLogin() },
                modifier = Modifier.testTag("btn_login_submit"),
                enabled = !isLoggingIn,
                icon = Icons.Default.ArrowForward
            )
        }
        if (blockedUserId != null) {
            AppCard(modifier = Modifier.testTag("card_blocked_device")) {
                SectionTitle("الحساب مقيد بجهاز موثوق آخر", Icons.Default.Security)
                Text(
                    blockedReason ?: "هذا الحساب مرتبط بجهاز موثوق آخر ولا يمكن فتحه من هذا الجهاز قبل الموافقة على طلب تغيير الجهاز.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                InfoRow("معرّف الجهاز الحالي", "${vm.currentDeviceId.take(12)}…")
                PrimaryButton(
                    "تقديم طلب تغيير جهاز",
                    { showDeviceChange = true },
                    modifier = Modifier.testTag("btn_open_device_change"),
                    icon = Icons.Default.PhoneAndroid
                )
            }
        }
        AppCard {
            SectionTitle("حساب جديد أو استعادة وصول", Icons.Default.AdminPanelSettings)
            SecondaryButton(
                "تسجيل مستفيد جديد (يرتبط ببئر واحد)",
                { showBenRegister = true },
                modifier = Modifier.testTag("btn_register_beneficiary"),
                icon = Icons.Default.PersonAdd
            )
            SecondaryButton("لدي رمز دعوة — قبول الدعوة", { showInvite = true }, icon = Icons.Default.QrCode)
            SecondaryButton(
                "استعادة الحساب وإعادة تعيين كلمة المرور",
                { showRecover = true },
                modifier = Modifier.testTag("btn_open_recover"),
                icon = Icons.Default.Refresh
            )
            SecondaryButton(
                if (showCloud) "إخفاء إعدادات المزامنة السحابية" else "ربط هذا الجهاز بالسحابة (Firebase)",
                { showCloud = !showCloud },
                modifier = Modifier.testTag("btn_toggle_cloud"),
                icon = Icons.Default.Cloud
            )
            if (showCloud) CloudSyncCard(vm)
            Text(
                "تسجيل المستفيدين الجدد يمر باعتماد أمين الصندوق، ودعوات الموظفين والمديرين تُدار من المطوّر والمدير فقط.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showInvite) InviteDialog(vm, onDismiss = { showInvite = false })
    if (showRecover) RecoverDialog(vm, onDismiss = { showRecover = false })
    if (showBenRegister) BeneficiaryRegisterDialog(vm, s.wells, onDismiss = { showBenRegister = false })
    if (showDeviceChange && blockedUserId != null) {
        DeviceChangeRequestDialog(vm, blockedUserId!!, onDismiss = { showDeviceChange = false })
    }
}

@Composable
private fun BeneficiaryRegisterDialog(
    vm: AppViewModel,
    wells: List<com.agon.app.data.Well>,
    onDismiss: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var selectedWellId by remember(wells) { mutableStateOf(wells.firstOrNull()?.id ?: "") }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }

    fun submitReg() {
        focusManager.clearFocus()
        val e = vm.submitBeneficiaryRegistration(selectedWellId, name, phone, password, address, notes)
        if (e != null) error = e else { error = null; done = true }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (done) "تم إرسال طلب التسجيل" else "تسجيل مستفيد جديد") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (done) {
                    Text(
                        "تم إرسال طلب تسجيلك إلى أمين الصندوق المختص بالبئر. لا يُفعّل الدخول قبل اعتماد الطلب.",
                        color = MaterialTheme.colorScheme.primary
                    )
                } else if (wells.isEmpty()) {
                    Text(
                        "لا توجد آبار مفعّلة في المنظومة بعد. لا يمكن التسجيل دون اختيار بئر صالح.",
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Text(
                        "اختر البئر الذي ستتعامل معه فقط. لا يمكن ربط رقم الهاتف الواحد بأكثر من بئر.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    DropdownPicker(
                        "اختر البئر",
                        wells.map { it.id to "${it.name} (${it.code})" },
                        selectedWellId,
                        { selectedWellId = it }
                    )
                    AppTextField(name, { name = it }, "الاسم الكامل", icon = Icons.Default.Person, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) })
                    AppTextField(phone, { phone = it }, "رقم الهاتف (للدخول والمتابعة)", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                    AppTextField(password, { password = it }, "كلمة المرور (6 أحرف فأكثر)", icon = Icons.Default.Lock, password = true, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                    AppTextField(address, { address = it }, "العنوان (اختياري)", icon = Icons.Default.Place, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) })
                    AppTextField(notes, { notes = it }, "ملاحظات (اختياري)", imeAction = ImeAction.Done, onImeAction = { submitReg() })
                    if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    PrimaryButton("إرسال طلب التسجيل", { submitReg() }, modifier = Modifier.testTag("btn_submit_beneficiary_reg"), icon = Icons.Default.Check)
                }
            }
        },
        confirmButton = { if (done) Button(onClick = onDismiss) { Text("حسنًا") } },
        dismissButton = { if (!done) TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

@Composable
private fun DeviceChangeRequestDialog(vm: AppViewModel, targetUserId: String, onDismiss: () -> Unit) {
    var reason by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (done) "تم إرسال الطلب" else "طلب تغيير الجهاز الموثوق") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (done) {
                    Text(
                        "تم إرسال طلب تغيير الجهاز إلى الإدارة وأمين الصندوق للمراجعة والاعتماد. ستبقى جميع بياناتك وأرصدتك محفوظة.",
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Text(
                        "سيتم ربط هذا الجهاز مؤقتاً بالطلب حتى يعتمده المدير أو أمين الصندوق أو المطوّر، وعندها يتوقف الجهاز القديم تلقائياً.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    InfoRow("الجهاز الحالي", "${vm.currentDeviceLabel} (${vm.currentDeviceId.take(10)}…)")
                    AppTextField(reason, { reason = it }, "سبب تغيير الجهاز", maxLines = 3, singleLine = false)
                    if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (done) {
                Button(onClick = onDismiss) { Text("حسنًا") }
            } else {
                Button(onClick = {
                    val e = vm.submitDeviceChangeRequest(reason, targetUserId)
                    if (e != null) error = e else { error = null; done = true }
                }) { Text("إرسال الطلب") }
            }
        },
        dismissButton = { if (!done) TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
private fun InviteDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val focusManager = LocalFocusManager.current
    var code by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }

    fun submitAccept() {
        focusManager.clearFocus()
        val e = vm.acceptInvite(code, phone, name, password)
        if (e != null) error = e else { error = null; done = true }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (done) "تم إنشاء الحساب" else "قبول دعوة انضمام") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (done) {
                    Text("تم التحقق من الرمز ومطابقة الهاتف وإنشاء العضوية. يمكنك الآن تسجيل الدخول.", color = MaterialTheme.colorScheme.primary)
                } else {
                    Text("مطابقة الرمز مع رقم الهاتف المحدد، واستخدام مرة واحدة فقط.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AppTextField(code, { code = it }, "رمز الدعوة (INV-…)", icon = Icons.Default.Key, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                    AppTextField(phone, { phone = it }, "رقم الهاتف المرتبط بالدعوة", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                    AppTextField(name, { name = it }, "الاسم الكامل", icon = Icons.Default.Person, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) })
                    AppTextField(password, { password = it }, "تعيين كلمة مرور", icon = Icons.Default.Lock, password = true, imeAction = ImeAction.Done, onImeAction = { submitAccept() }, autoCorrect = false)
                    if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    PrimaryButton("قبول الدعوة وإنشاء الحساب", { submitAccept() }, modifier = Modifier.testTag("btn_accept_invite"), icon = Icons.Default.Check)
                    SecondaryButton("رفض الدعوة", {
                        focusManager.clearFocus()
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
    val focusManager = LocalFocusManager.current
    val trustedLabel = "الجهاز الموثوق والبئر"
    val inviteLabel = "رمز دعوة سابق"
    var mode by remember { mutableStateOf(trustedLabel) }
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var wellCode by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }

    fun submitTrusted() {
        focusManager.clearFocus()
        val e = vm.recoverPasswordOnTrustedDevice(phone, wellCode, password)
        if (e != null) error = e else { error = null; done = true }
    }

    fun submitInviteRecover() {
        focusManager.clearFocus()
        val e = vm.recoverAccess(phone, code, password)
        if (e != null) error = e else { error = null; done = true }
    }

    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("استعادة الحساب وإعادة تعيين كلمة المرور") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (done) {
                    Text(
                        "تم التحقق وإعادة تعيين كلمة المرور مع الحفاظ على الحساب وجميع السجلات المرتبطة به.",
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    ChipSelector(
                        listOf(trustedLabel, inviteLabel),
                        mode,
                        { mode = it; error = null }
                    )
                    if (mode == trustedLabel) {
                        Text(
                            "تُقبل الاستعادة فقط من نفس الجهاز الموثوق المرتبط بالحساب وبعد مطابقة الهاتف ورمز البئر.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        AppTextField(phone, { phone = it }, "رقم الهاتف المسجل", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                        AppTextField(wellCode, { wellCode = it }, "رمز البئر", icon = Icons.Default.WaterDrop, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                        AppTextField(password, { password = it }, "كلمة المرور الجديدة (6 أحرف فأكثر)", icon = Icons.Default.Lock, password = true, imeAction = ImeAction.Done, onImeAction = { submitTrusted() }, autoCorrect = false)
                        if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        PrimaryButton(
                            "التحقق وإعادة تعيين كلمة المرور",
                            { submitTrusted() },
                            modifier = Modifier.testTag("btn_recover_trusted_submit"),
                            icon = Icons.Default.Refresh
                        )
                    } else {
                        Text(
                            "يُقبل فقط رمز دعوة مقبول سابقًا ومرتبط بنفس رقم الهاتف.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        AppTextField(phone, { phone = it }, "رقم الهاتف المسجل", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                        AppTextField(code, { code = it }, "رمز الدعوة السابق", icon = Icons.Default.Key, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                        AppTextField(password, { password = it }, "كلمة المرور الجديدة", icon = Icons.Default.Lock, password = true, imeAction = ImeAction.Done, onImeAction = { submitInviteRecover() }, autoCorrect = false)
                        if (error != null) Text(error ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        PrimaryButton(
                            "التحقق وتحديث كلمة المرور",
                            { submitInviteRecover() },
                            modifier = Modifier.testTag("btn_recover_invite_submit"),
                            icon = Icons.Default.Refresh
                        )
                    }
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
