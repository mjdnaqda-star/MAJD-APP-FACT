package com.agon.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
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
    // Defense in depth: cloud account and device-link controls belong to Developer only.
    if (vm.role != com.agon.app.data.Role.DEVELOPER) return
    val status by vm.cloudStatus.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val done: (String?) -> Unit = { busy = false; message = it }
    fun run(action: ((String?) -> Unit) -> Unit) { busy = true; message = null; action(done) }

    LaunchedEffect(status.phase) {
        message = null
    }

    AppCard(modifier = Modifier.testTag("card_cloud_sync")) {
        SectionTitle("المزامنة السحابية (Firebase)", Icons.Default.Cloud)
        when (status.phase) {
            CloudPhase.NOT_CONFIGURED -> {
                Text(
                    "Firebase غير مهيأ في هذا الإصدار. أضف ملف google-services.json إلى مجلد app ثم أعد بناء التطبيق لتفعيل المزامنة بين الأجهزة.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            CloudPhase.SIGNED_OUT -> {
                CloudSignedOutForm(
                    busy = busy,
                    projectId = status.projectId,
                    onSignIn = { e, p, cb -> run { doneCb -> vm.cloudSignIn(e, p) { err -> doneCb(err); cb(err) } } },
                    onRegister = { e, p, cb -> run { doneCb -> vm.cloudRegister(e, p) { err -> doneCb(err); cb(err) } } }
                )
            }
            CloudPhase.NEEDS_VERIFICATION -> {
                Text("أرسلنا رابط تفعيل إلى ${status.email.orEmpty()}. افتح الرابط ثم اضغط \"تحققت من بريدي\".", style = MaterialTheme.typography.bodyMedium)
                PrimaryButton("تحققت من بريدي", { run { vm.cloudCheckVerification(it) } }, enabled = !busy, icon = Icons.Default.MarkEmailRead)
                SecondaryButton("إعادة إرسال رابط التفعيل", { run { vm.cloudResendVerification { e -> it(e ?: "تم إرسال رابط جديد") } } }, enabled = !busy, icon = Icons.Default.Email)
                SecondaryButton("تسجيل الخروج من الحساب السحابي", { run { vm.cloudSignOut(it) } }, enabled = !busy, icon = Icons.AutoMirrored.Filled.Logout)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                val errText = message ?: status.error
                errText?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
            CloudPhase.NO_WORKSPACE -> {
                CloudWorkspaceForm(
                    email = status.email.orEmpty(),
                    busy = busy,
                    onCreate = { name, onComplete ->
                        busy = true
                        message = null
                        vm.cloudCreateWorkspace(name) { err ->
                            busy = false
                            onComplete(err)
                        }
                    },
                    onJoin = { id, onComplete ->
                        busy = true
                        message = null
                        vm.cloudJoinWorkspace(id) { err ->
                            busy = false
                            onComplete(err)
                        }
                    },
                    onSignOut = { run { vm.cloudSignOut(it) } }
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            CloudPhase.CONNECTING, CloudPhase.ONLINE, CloudPhase.ERROR -> {
                val hasPending = status.pendingLocalChanges > 0 || status.pendingBatches > 0
                val hasFailed = status.failedLocalChanges > 0
                val phaseLabel = when {
                    status.phase == CloudPhase.ERROR -> "متوقف بسبب خطأ"
                    hasFailed -> "متوقف / فشل ${status.failedLocalChanges} عملية"
                    status.phase == CloudPhase.CONNECTING -> "جارٍ الاتصال والمزامنة الأولى..."
                    hasPending -> "بانتظار رفع ${status.pendingLocalChanges} تعديل"
                    status.phase == CloudPhase.ONLINE -> "متصل ومتزامن"
                    else -> "متوقف بسبب خطأ"
                }
                val phaseColor = when {
                    status.phase == CloudPhase.ERROR || hasFailed -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.primary
                }
                status.notice?.let { noticeText ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("cloud_workspace_notice")
                    ) {
                        Text(
                            text = noticeText,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                InfoRow("الحالة", phaseLabel, phaseColor)
                InfoRow("الحساب", status.email.orEmpty())
                InfoRow("مساحة العمل", status.workspaceName ?: "-")
                Text("معرّف مساحة العمل (ثابت للمؤسسة):", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer {
                    Text(
                        status.workspaceId.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("cloud_workspace_id")
                    )
                }
                InfoRow("تعديلات محلية بانتظار الرفع", status.pendingLocalChanges.toString())
                InfoRow(
                    "عمليات متعثرة / فاشلة",
                    status.failedLocalChanges.toString(),
                    if (hasFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                InfoRow("آخر مزامنة", if (status.lastSyncAt > 0L) com.agon.app.data.formatTime(status.lastSyncAt) else "-")
                if (status.lastServerCheckAt > 0L) {
                    InfoRow("آخر فحص خادم فعلي", com.agon.app.data.formatTime(status.lastServerCheckAt))
                }
                status.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                status.lastErrorDetail?.takeIf { it.isNotBlank() && it != status.error }?.let { detail ->
                    Text("التفاصيل: $detail", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(
                        "فحص الاتصال بالخادم",
                        { run { vm.cloudVerifyConnectivity(it) } },
                        modifier = Modifier.weight(1f).testTag("btn_cloud_verify_server"),
                        enabled = !busy,
                        icon = Icons.Default.VerifiedUser
                    )
                    if (hasPending || hasFailed || status.phase == CloudPhase.ERROR) {
                        SecondaryButton(
                            "إعادة محاولة المزامنة",
                            { run { vm.cloudRetryPendingSync(it) } },
                            modifier = Modifier.weight(1f).testTag("btn_cloud_retry_sync"),
                            enabled = !busy,
                            icon = Icons.Default.Refresh
                        )
                    }
                }
                InfoRow("دور المزامنة السحابي", cloudRoleLabelAr(status.appRole))
                InfoRow(
                    "الآبار المصرح بها سحابياً",
                    if (status.isOwner && ("*" in status.allowedWellIds || status.allowedWellIds.isEmpty())) "جميع الآبار"
                    else if (status.allowedWellIds.isEmpty()) "غير مخصص"
                    else status.allowedWellIds.joinToString("، ")
                )
                if (status.isAdmin) {
                    val wellsState by vm.state.collectAsState()
                    MembersSection(
                        members = status.members,
                        wells = if (status.isOwner) wellsState.wells else wellsState.wells.filter { it.id in status.allowedWellIds },
                        isOwner = status.isOwner,
                        currentEmail = status.email.orEmpty(),
                        busy = busy,
                        onAdd = { e, admin, appRole, wellIds ->
                            run { vm.cloudAddMember(e, admin, appRole, wellIds, it) }
                        },
                        onRemove = { e -> run { vm.cloudRemoveMember(e, it) } }
                    )
                }
                SecondaryButton("فصل هذا الجهاز عن السحابة", { run { vm.cloudSignOut(it) } }, enabled = !busy, icon = Icons.Default.CloudOff)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
internal fun CloudSignedOutForm(
    busy: Boolean,
    projectId: String?,
    onSignIn: (String, String, (String?) -> Unit) -> Unit,
    onRegister: (String, String, (String?) -> Unit) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var authError by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "سجّل الدخول بحساب سحابي (بريد إلكتروني) لمزامنة البيانات بين الأجهزة. هذا الحساب منفصل عن حساب الدخول إلى المنظومة.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!projectId.isNullOrBlank()) {
            InfoRow("المشروع السحابي", projectId)
        }
        AppTextField(
            email,
            { email = it; authError = null },
            "البريد الإلكتروني",
            icon = Icons.Default.Email,
            keyboardType = KeyboardType.Email,
            enabled = !busy,
            imeAction = ImeAction.Next,
            onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
            autoCorrect = false
        )
        AppTextField(
            password,
            { password = it; authError = null },
            "كلمة المرور",
            icon = Icons.Default.Lock,
            password = true,
            enabled = !busy,
            imeAction = ImeAction.Done,
            onImeAction = {
                focusManager.clearFocus()
                if (!busy) {
                    authError = null
                    onSignIn(email, password) { authError = it }
                }
            },
            autoCorrect = false
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        authError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("cloud_auth_error"))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(
                "دخول",
                {
                    focusManager.clearFocus()
                    authError = null
                    onSignIn(email, password) { authError = it }
                },
                modifier = Modifier.weight(1f).testTag("btn_cloud_sign_in"),
                enabled = !busy,
                icon = Icons.AutoMirrored.Filled.Login
            )
            SecondaryButton(
                "حساب جديد",
                {
                    focusManager.clearFocus()
                    authError = null
                    onRegister(email, password) { authError = it }
                },
                modifier = Modifier.weight(1f).testTag("btn_cloud_register"),
                enabled = !busy,
                icon = Icons.Default.PersonAdd
            )
        }
    }
}

@Composable
internal fun CloudWorkspaceForm(
    email: String,
    busy: Boolean,
    onCreate: (String, (String?) -> Unit) -> Unit,
    onJoin: (String, (String?) -> Unit) -> Unit,
    onSignOut: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val createLabel = "إنشاء مساحة عمل جديدة"
    val joinLabel = "الانضمام لمساحة عمل"
    var mode by remember { mutableStateOf(createLabel) }
    var orgName by remember { mutableStateOf("") }
    var joinWsId by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf<String?>(null) }
    var joinError by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InfoRow("الحساب", email)
        ChipSelector(
            items = listOf(createLabel, joinLabel),
            selected = mode,
            onSelect = { selected ->
                mode = selected
                createError = null
                joinError = null
                focusManager.clearFocus()
            }
        )

        if (mode == createLabel) {
            Text(
                "أنشئ مساحة عمل جديدة باسم منظومتك. سيُنشأ معرّف مساحة عمل فريد تلقائياً وتُسجّل مالكاً لها.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AppTextField(
                value = orgName,
                onValueChange = { orgName = it; createError = null },
                label = "اسم المنظومة",
                modifier = Modifier.testTag("input_cloud_org_name"),
                icon = Icons.Default.WaterDrop,
                enabled = !busy,
                imeAction = ImeAction.Done,
                onImeAction = {
                    focusManager.clearFocus()
                    if (!busy && orgName.trim().isNotEmpty()) {
                        createError = null
                        onCreate(orgName) { createError = it }
                    }
                }
            )
            createError?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("cloud_create_error")
                )
            }
            PrimaryButton(
                text = "إنشاء مساحة عمل",
                onClick = {
                    focusManager.clearFocus()
                    createError = null
                    onCreate(orgName) { createError = it }
                },
                modifier = Modifier.testTag("btn_cloud_create_workspace"),
                enabled = !busy && orgName.trim().isNotEmpty(),
                icon = Icons.Default.CloudUpload
            )
        } else {
            Text(
                "انضم إلى مساحة عمل قائمة بعد إضافة بريدك من مدير المساحة:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AppTextField(
                value = joinWsId,
                onValueChange = { joinWsId = it; joinError = null },
                label = "معرّف مساحة العمل (WS-...)",
                modifier = Modifier.testTag("input_cloud_join_ws_id"),
                icon = Icons.Default.Key,
                enabled = !busy,
                imeAction = ImeAction.Done,
                onImeAction = {
                    focusManager.clearFocus()
                    if (!busy && joinWsId.trim().isNotEmpty()) {
                        joinError = null
                        onJoin(joinWsId) { joinError = it }
                    }
                },
                autoCorrect = false
            )
            joinError?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("cloud_join_error")
                )
            }
            PrimaryButton(
                text = "انضمام ومزامنة",
                onClick = {
                    focusManager.clearFocus()
                    joinError = null
                    onJoin(joinWsId) { joinError = it }
                },
                modifier = Modifier.testTag("btn_cloud_join_workspace"),
                enabled = !busy && joinWsId.trim().isNotEmpty(),
                icon = Icons.Default.CloudDownload
            )
        }

        HorizontalDivider()
        TextButton(onClick = onSignOut, enabled = !busy) { Text("تسجيل الخروج من الحساب السحابي") }
    }
}

private fun cloudRoleLabelAr(code: String): String = when (code.uppercase()) {
    "OWNER" -> "مالك المساحة (كل الصلاحيات)"
    "MANAGER" -> "المدير"
    "TREASURER" -> "أمين الصندوق"
    "ACCOUNTANT" -> "المحاسب"
    "OPERATOR" -> "موظف التشغيل"
    "DISTRIBUTOR" -> "الموزع"
    "STOREKEEPER" -> "أمين المخزن"
    "AUDITOR" -> "المدقق"
    "BENEFICIARY" -> "المستفيد"
    "NONE" -> "بلا صلاحية"
    else -> code
}

@Composable
private fun MembersSection(
    members: List<com.agon.app.data.cloud.CloudMember>,
    wells: List<com.agon.app.data.Well>,
    isOwner: Boolean,
    currentEmail: String,
    busy: Boolean,
    onAdd: (String, Boolean, String, List<String>) -> Unit,
    onRemove: (String) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var email by remember { mutableStateOf("") }
    var admin by remember { mutableStateOf(false) }
    val roleOptions = remember(isOwner) {
        if (isOwner) listOf("TREASURER", "ACCOUNTANT", "MANAGER", "OPERATOR", "DISTRIBUTOR", "STOREKEEPER", "AUDITOR", "BENEFICIARY")
        else listOf("TREASURER", "ACCOUNTANT", "OPERATOR", "DISTRIBUTOR", "STOREKEEPER", "AUDITOR", "BENEFICIARY")
    }
    var selectedRole by remember(roleOptions) { mutableStateOf(roleOptions.first()) }
    val wellLabels = remember(wells) { wells.map { "${it.name} (${it.code})" } }
    var selectedWellLabel by remember(wells) { mutableStateOf(wellLabels.firstOrNull().orEmpty()) }
    val selectedWellIds: List<String> = remember(selectedWellLabel, wells) {
        listOfNotNull(wells.firstOrNull { "${it.name} (${it.code})" == selectedWellLabel }?.id)
    }

    HorizontalDivider()
    SectionTitle("الأعضاء المصرح لهم بالمزامنة", Icons.Default.Group)
    AppTextField(
        email,
        { email = it },
        "بريد العضو",
        icon = Icons.Default.Email,
        keyboardType = KeyboardType.Email,
        enabled = !busy,
        imeAction = ImeAction.Done,
        onImeAction = {
            focusManager.clearFocus()
            if (!busy && email.isNotBlank() && selectedWellIds.isNotEmpty()) {
                onAdd(email, isOwner && admin, selectedRole, selectedWellIds)
                email = ""
                admin = false
            }
        },
        autoCorrect = false
    )
    if (wells.isNotEmpty()) {
        Text("نطاق البئر المصرّح به:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChipSelector(
            items = wellLabels,
            selected = selectedWellLabel,
            onSelect = { selectedWellLabel = it }
        )
    } else {
        Text("أنشئ بئراً أولاً لتخصيص صلاحية العضو عليها.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    Text("دور العضو في المزامنة:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    ChipSelector(
        items = roleOptions.map(::cloudRoleLabelAr),
        selected = cloudRoleLabelAr(selectedRole),
        onSelect = { label ->
            selectedRole = roleOptions.firstOrNull { cloudRoleLabelAr(it) == label } ?: roleOptions.first()
        }
    )
    if (isOwner) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("صلاحية إدارة الأعضاء", style = MaterialTheme.typography.bodyMedium)
            Switch(checked = admin, onCheckedChange = { admin = it })
        }
    }
    PrimaryButton(
        "إضافة عضو",
        {
            focusManager.clearFocus()
            onAdd(email, isOwner && admin, selectedRole, selectedWellIds)
            email = ""
            admin = false
        },
        enabled = !busy && email.isNotBlank() && selectedWellIds.isNotEmpty(),
        icon = Icons.Default.PersonAdd
    )
    if (members.isEmpty()) Text("لا يوجد أعضاء بعد غير المالك.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    members.forEach { m ->
        val baseRole = when (m.role) {
            "owner" -> "مالك المساحة"
            "admin" -> "مدير أعضاء"
            else -> "عضو"
        }
        val wellsDesc = if (m.role == "owner" && ("*" in m.allowedWellIds || m.allowedWellIds.isEmpty())) "جميع الآبار"
        else if (m.allowedWellIds.isEmpty()) "بدون بئر"
        else m.allowedWellIds.joinToString("، ")
        val summary = "$baseRole · ${cloudRoleLabelAr(m.appRole)} · $wellsDesc"
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.email, style = MaterialTheme.typography.bodyMedium)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (m.role != "owner" && !m.email.equals(currentEmail, ignoreCase = true)) {
                IconButton(onClick = { onRemove(m.email) }, enabled = !busy) {
                    Icon(Icons.Default.Delete, "إزالة ${m.email}", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
