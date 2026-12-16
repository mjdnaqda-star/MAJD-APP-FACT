package com.agon.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.unit.dp
import com.agon.app.data.cloud.CloudPhase
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.AppViewModel

/** بطاقة ربط الجهاز بـ Firebase: الحساب السحابي، مساحة العمل المشتركة، وحالة المزامنة. */
@Composable
fun CloudSyncCard(vm: AppViewModel) {
    val status by vm.cloudStatus.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val done: (String?) -> Unit = { busy = false; message = it }
    fun run(action: ((String?) -> Unit) -> Unit) { busy = true; message = null; action(done) }

    AppCard(modifier = Modifier.testTag("card_cloud_sync")) {
        SectionTitle("المزامنة السحابية (Firebase)", Icons.Default.Cloud)
        when (status.phase) {
            CloudPhase.NOT_CONFIGURED -> {
                Text(
                    "Firebase غير مهيأ في هذا الإصدار. أضف ملف google-services.json إلى مجلد app ثم أعد بناء التطبيق لتفعيل المزامنة بين الأجهزة.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            CloudPhase.SIGNED_OUT -> SignedOutForm(busy, onSignIn = { e, p -> run { vm.cloudSignIn(e, p, it) } }, onRegister = { e, p -> run { vm.cloudRegister(e, p, it) } })
            CloudPhase.NEEDS_VERIFICATION -> {
                Text("أرسلنا رابط تفعيل إلى ${status.email.orEmpty()}. افتح الرابط ثم اضغط \"تحققت من بريدي\".", style = MaterialTheme.typography.bodyMedium)
                PrimaryButton("تحققت من بريدي", { run { vm.cloudCheckVerification(it) } }, enabled = !busy, icon = Icons.Default.MarkEmailRead)
                SecondaryButton("إعادة إرسال رابط التفعيل", { run { vm.cloudResendVerification { e -> it(e ?: "تم إرسال رابط جديد") } } }, enabled = !busy, icon = Icons.Default.Email)
                SecondaryButton("تسجيل الخروج من الحساب السحابي", { run { vm.cloudSignOut(it) } }, enabled = !busy, icon = Icons.Default.Logout)
            }
            CloudPhase.NO_WORKSPACE -> WorkspaceForm(
                email = status.email.orEmpty(), busy = busy,
                onCreate = { n -> run { vm.cloudCreateWorkspace(n, it) } },
                onJoin = { id -> run { vm.cloudJoinWorkspace(id, it) } },
                onSignOut = { run { vm.cloudSignOut(it) } }
            )
            CloudPhase.CONNECTING, CloudPhase.ONLINE, CloudPhase.ERROR -> {
                val phaseLabel = when (status.phase) {
                    CloudPhase.CONNECTING -> "جارٍ الاتصال والمزامنة الأولى..."
                    CloudPhase.ONLINE -> "متصل ومتزامن"
                    else -> "متوقف بسبب خطأ"
                }
                InfoRow("الحالة", phaseLabel, if (status.phase == CloudPhase.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                InfoRow("الحساب", status.email.orEmpty())
                InfoRow("مساحة العمل", status.workspaceName ?: "-")
                Text("معرّف مساحة العمل (شاركه مع الأجهزة الأخرى):", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(status.workspaceId.orEmpty(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
                InfoRow("تعديلات محلية بانتظار الرفع", status.pendingLocalChanges.toString())
                InfoRow("آخر مزامنة", if (status.lastSyncAt > 0L) com.agon.app.data.formatTime(status.lastSyncAt) else "-")
                status.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (status.phase == CloudPhase.ERROR) {
                    SecondaryButton("إعادة المحاولة", { run { vm.cloudCheckVerification(it) } }, enabled = !busy, icon = Icons.Default.Refresh)
                }
                if (status.isAdmin) MembersSection(status.members, busy,
                    onAdd = { e, admin -> run { vm.cloudAddMember(e, admin, it) } },
                    onRemove = { e -> run { vm.cloudRemoveMember(e, it) } }
                )
                SecondaryButton("فصل هذا الجهاز عن السحابة", { run { vm.cloudSignOut(it) } }, enabled = !busy, icon = Icons.Default.CloudOff)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun SignedOutForm(busy: Boolean, onSignIn: (String, String) -> Unit, onRegister: (String, String) -> Unit) {
    val focusManager = LocalFocusManager.current
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Text(
        "سجّل الدخول بحساب سحابي (بريد إلكتروني) لمزامنة البيانات بين الأجهزة. هذا الحساب منفصل عن حساب الدخول إلى المنظومة.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    AppTextField(email, { email = it }, "البريد الإلكتروني", icon = Icons.Default.Email, keyboardType = KeyboardType.Email, enabled = !busy, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) }, autoCorrect = false)
    AppTextField(password, { password = it }, "كلمة المرور", icon = Icons.Default.Lock, password = true, enabled = !busy, imeAction = ImeAction.Done, onImeAction = { focusManager.clearFocus(); if (!busy) onSignIn(email, password) }, autoCorrect = false)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton("دخول", { focusManager.clearFocus(); onSignIn(email, password) }, modifier = Modifier.weight(1f), enabled = !busy, icon = Icons.Default.Login)
        SecondaryButton("حساب جديد", { focusManager.clearFocus(); onRegister(email, password) }, modifier = Modifier.weight(1f), enabled = !busy, icon = Icons.Default.PersonAdd)
    }
}

@Composable
private fun WorkspaceForm(email: String, busy: Boolean, onCreate: (String) -> Unit, onJoin: (String) -> Unit, onSignOut: () -> Unit) {
    val focusManager = LocalFocusManager.current
    var name by remember { mutableStateOf("") }
    var wsId by remember { mutableStateOf("") }
    InfoRow("الحساب", email)
    Text("انضم إلى مساحة عمل قائمة (يجب أن يضيف مديرها بريدك أولاً):", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    AppTextField(wsId, { wsId = it }, "معرّف مساحة العمل (WS-...)", icon = Icons.Default.Key, enabled = !busy, imeAction = ImeAction.Done, onImeAction = { focusManager.clearFocus(); if (!busy && wsId.isNotBlank()) onJoin(wsId) }, autoCorrect = false)
    PrimaryButton("انضمام ومزامنة", { focusManager.clearFocus(); onJoin(wsId) }, enabled = !busy && wsId.isNotBlank(), icon = Icons.Default.CloudDownload)
    HorizontalDivider()
    Text("أو أنشئ مساحة عمل جديدة وارفع بيانات هذا الجهاز إليها:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    AppTextField(name, { name = it }, "اسم المنظومة", icon = Icons.Default.WaterDrop, enabled = !busy, imeAction = ImeAction.Done, onImeAction = { focusManager.clearFocus(); if (!busy) onCreate(name) })
    SecondaryButton("إنشاء مساحة عمل", { focusManager.clearFocus(); onCreate(name) }, enabled = !busy, icon = Icons.Default.CloudUpload)
    TextButton(onClick = onSignOut, enabled = !busy) { Text("تسجيل الخروج من الحساب السحابي") }
}

@Composable
private fun MembersSection(
    members: List<com.agon.app.data.cloud.CloudMember>, busy: Boolean,
    onAdd: (String, Boolean) -> Unit, onRemove: (String) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var email by remember { mutableStateOf("") }
    var admin by remember { mutableStateOf(false) }
    HorizontalDivider()
    SectionTitle("الأعضاء المصرح لهم بالمزامنة", Icons.Default.Group)
    AppTextField(email, { email = it }, "بريد العضو", icon = Icons.Default.Email, keyboardType = KeyboardType.Email, enabled = !busy, imeAction = ImeAction.Done, onImeAction = { focusManager.clearFocus(); if (!busy && email.isNotBlank()) { onAdd(email, admin); email = ""; admin = false } }, autoCorrect = false)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("صلاحية إدارة الأعضاء", style = MaterialTheme.typography.bodyMedium)
        Switch(checked = admin, onCheckedChange = { admin = it })
    }
    PrimaryButton("إضافة عضو", { focusManager.clearFocus(); onAdd(email, admin); email = ""; admin = false }, enabled = !busy && email.isNotBlank(), icon = Icons.Default.PersonAdd)
    if (members.isEmpty()) Text("لا يوجد أعضاء بعد غير المالك.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    members.forEach { m ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.email, style = MaterialTheme.typography.bodyMedium)
                Text(if (m.role == "admin") "مدير أعضاء" else "عضو", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { onRemove(m.email) }, enabled = !busy) { Icon(Icons.Default.Delete, "إزالة ${m.email}", tint = MaterialTheme.colorScheme.error) }
        }
    }
}
