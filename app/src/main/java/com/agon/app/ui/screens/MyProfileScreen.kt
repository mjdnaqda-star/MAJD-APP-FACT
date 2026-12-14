package com.agon.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.ui.theme.Success
import com.agon.app.ui.theme.Warning
import com.agon.app.viewmodel.AppViewModel

/**
 * شاشة "ملفي وحساباتي":
 * تفصل تماماً بين:
 * 1) بيانات الحساب والجهاز الموثوق
 * 2) كشف حسابي المالي (للمستفيد: سنداته ومدفوعاته ومتبقيه، وللموظف: حركاته المرتبطة فعلياً أو إفادة خلو)
 * 3) سجل نشاطي (للقراءة فقط من AuditEntry الخاص بالمستخدم)
 */
@Composable
fun MyProfileScreen(vm: AppViewModel, onNavigate: (String) -> Unit) {
    val s by vm.state.collectAsState()
    val stmt = remember(s, vm.session?.userId, vm.wellId) { vm.myProfileStatement() }
    var showDeviceDialog by remember { mutableStateOf(false) }
    var deviceReason by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val currency = stmt.activeWell?.currency ?: Currency.YER

    FormScreen(
        "ملفي وحساباتي",
        "عرض مخصص لحسابك الشخصي فقط — فصل كامل بين سجل النشاطات وكشف الحساب المالي"
    ) {
        // 1. بطاقة الهوية والربط والجهاز الموثوق
        AppCard(modifier = Modifier.testTag("card_profile_identity")) {
            SectionTitle("بيانات الحساب والجهاز الموثوق", Icons.Default.AccountCircle)
            InfoRow("الاسم", stmt.user?.name ?: vm.actorName)
            InfoRow("الهاتف / المعرف", "${stmt.user?.phone ?: "-"} · ${stmt.user?.loginId ?: "-"}")
            InfoRow("الدور", stmt.role?.label() ?: "-")
            InfoRow("المؤسسة", stmt.organization?.name ?: "المنصة العامة")
            InfoRow("البئر المرتبط", stmt.activeWell?.let { "${it.name} (${it.code})" } ?: "-")
            if (stmt.isBeneficiary && stmt.beneficiary != null) {
                InfoRow("رقم ملف المستفيد", stmt.beneficiary.id)
                if (stmt.beneficiary.address.isNotBlank()) InfoRow("العنوان", stmt.beneficiary.address)
            }
            InfoRow(
                "الجهاز الموثوق النشط",
                stmt.trustedDevice?.let { "${it.deviceLabel} (${it.deviceId.take(10)}…)" }
                    ?: if (vm.role == Role.DEVELOPER) "حساب مطوّر (غير مقيد بجهاز واحد)" else "غير مرتبط"
            )
            InfoRow("معرّف هذا الجهاز", "${vm.currentDeviceId.take(12)}…")
            if (vm.role != Role.DEVELOPER && vm.allowed(Res.DEVICE_ACCESS, Cap.CREATE)) {
                SecondaryButton(
                    "طلب تغيير الجهاز الموثوق",
                    { deviceReason = ""; msg = null; showDeviceDialog = true },
                    modifier = Modifier.testTag("btn_profile_device_change"),
                    icon = Icons.Default.PhoneAndroid
                )
            }
        }

        // 2. كشف حسابي (منفصل تماماً عن سجل النشاطات)
        AppCard(modifier = Modifier.testTag("card_financial_statement")) {
            SectionTitle("كشف حسابي المالي", Icons.Default.AccountBalanceWallet)
            if (stmt.isBeneficiary) {
                Text(
                    "يعرض سندات المياه المعتمدة والمدفوعات الفعلية والمديونية المتبقية الخاصة بحسابك في هذا البئر فقط.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                InfoRow("إجمالي الفوترة المعتمدة", moneyWithCurrency(stmt.totalBilled, currency))
                InfoRow("إجمالي المدفوع فعلياً", moneyWithCurrency(stmt.totalPaid, currency), valueColor = Success)
                InfoRow(
                    "المتبقي / المديونية",
                    moneyWithCurrency(stmt.totalRemaining, currency),
                    valueColor = if (stmt.totalRemaining > 0L) Warning else Success
                )
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                SectionTitle("سنداتي في كشف الحساب (${stmt.beneficiaryVouchers.size})", Icons.Default.Receipt)
                if (stmt.beneficiaryVouchers.isEmpty()) {
                    Text("لا توجد سندات مسجلة باسمك حتى الآن.", style = MaterialTheme.typography.bodySmall)
                } else {
                    stmt.beneficiaryVouchers.forEach { v ->
                        val isConsolidated = s.isConsolidatedIncrease(v)
                        AppCard {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(v.number, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                                StatusChip(
                                    v.status.label(),
                                    if (v.status in setOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)) Success else Warning
                                )
                            }
                            InfoRow("النوع / التاريخ", "${v.type.label()} · ${formatTime(v.createdAt)}")
                            InfoRow("الكمية المطلوبة / المضخوخة / المسلمة", "${v.requestedQty} / ${v.pumpedQty} / ${v.deliveredQty} ${v.unit}")
                            if (isConsolidated) {
                                InfoRow("الأثر المالي", "مُرحّل إلى السند الأصلي")
                            } else {
                                InfoRow("المبلغ / المدفوع / المتبقي", "${formatMoney(v.amount)} / ${formatMoney(v.paidAmount)} / ${formatMoney(v.remaining)}")
                            }
                            SecondaryButton(
                                "عرض تفاصيل السند",
                                { vm.selectVoucher(v.id); onNavigate(Routes.VOUCHER_DETAIL) },
                                icon = Icons.AutoMirrored.Filled.ArrowForward
                            )
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                SectionTitle("سجل دفعاتي وإيصالاتي (${stmt.beneficiaryPayments.size})", Icons.Default.Paid)
                if (stmt.beneficiaryPayments.isEmpty()) {
                    Text("لا توجد دفعات مقبوضة مسجلة باسمك.", style = MaterialTheme.typography.bodySmall)
                } else {
                    stmt.beneficiaryPayments.forEach { p ->
                        InfoRow(
                            "${p.receiptNo.ifBlank { p.number }} · ${formatTime(p.createdAt)}",
                            moneyWithCurrency(p.amount, p.currency)
                        )
                    }
                }
            } else {
                Text(
                    "حركات مالية مرتبطة فعلياً بهذا الحساب في البئر الحالي فقط (بلا بيانات مصطنعة).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                InfoRow("حركات قبض/دفع مسجلة بواسطتك", stmt.staffPayments.size.toString())
                InfoRow("عُهد منشأة بواسطتك", stmt.staffPettyFunds.size.toString())
                InfoRow("طلبات صرف عهدة بواسطتك", stmt.staffPettyRequests.size.toString())
                if (stmt.staffPayments.isEmpty() && stmt.staffPettyFunds.isEmpty() && stmt.staffPettyRequests.isEmpty()) {
                    EmptyState("لا توجد حركات مالية مرتبطة مباشرة بهذا الحساب.", Icons.Default.AccountBalanceWallet)
                } else {
                    stmt.staffPayments.take(15).forEach { p ->
                        InfoRow("${p.kind.label()} · ${p.number}", moneyWithCurrency(p.amount, p.currency))
                    }
                    stmt.staffPettyFunds.forEach { f ->
                        InfoRow("عهدة (${f.status})", "سقف ${formatMoney(f.ceiling)} · متبقي ${formatMoney(f.remaining)}")
                    }
                    stmt.staffPettyRequests.forEach { r ->
                        InfoRow("طلب عهدة (${r.status})", "${r.description} · ${formatMoney(r.amount)}")
                    }
                }
            }
        }

        // 3. عملياتي المرتبطة عبر طبقة الربط المركزي (بدون تكرار)
        AppCard(modifier = Modifier.testTag("card_profile_central_ops")) {
            val summary = stmt.operationsSummary
            var opsTab by remember { mutableStateOf("تنتظر إجرائي") }
            val tabs = listOf(
                "تنتظر إجرائي" to summary.awaitingMyAction,
                "أنشأتها" to summary.createdByMe,
                "نفّذتها" to summary.executedByMe,
                "اعتمدتها" to summary.approvedByMe,
                "شاركت فيها" to summary.participatedIn,
                "المكتملة" to summary.completed
            )
            SectionTitle("عملياتي المرتبطة (سجل موحّد بلا تكرار)", Icons.Default.Timeline)
            InfoRow("تنتظر إجرائي / أنشأتها", "${summary.awaitingMyAction.size} / ${summary.createdByMe.size}")
            InfoRow("نفّذتها / اعتمدتها", "${summary.executedByMe.size} / ${summary.approvedByMe.size}")
            InfoRow("إجمالي ما شاركت فيه / المكتملة", "${summary.participatedIn.size} / ${summary.completed.size}")
            ChipSelector(
                items = tabs.map { "${it.first} (${it.second.size})" },
                selected = tabs.first { it.first == opsTab }.let { "${it.first} (${it.second.size})" },
                onSelect = { lbl ->
                    opsTab = tabs.first { lbl.startsWith(it.first) }.first
                },
                modifier = Modifier.testTag("profile_ops_tabs")
            )
            val currentList = tabs.first { it.first == opsTab }.second
            if (currentList.isEmpty()) {
                Text("لا توجد عمليات ضمن هذا التصنيف.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                currentList.take(25).forEach { op ->
                    AppCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${op.operationType} · ${op.voucherNumber.ifBlank { op.operationId }}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            StatusChip(op.stage.labelAr, if (op.stage == OperationStage.COMPLETED) Success else Warning)
                        }
                        if (op.beneficiaryName.isNotBlank()) InfoRow("المستفيد / الطرف", op.beneficiaryName)
                        InfoRow("المنشئ / المعتمد", "${op.createdByName} / ${op.approvedByName.ifBlank { "-" }}")
                        InfoRow("الدور المسؤول حالياً", op.nextResponsibleRole?.label() ?: "مكتملة / منتهية")
                        if (op.voucherId != null && vm.canNavigate(Routes.VOUCHER_DETAIL)) {
                            SecondaryButton(
                                "فتح السند المرتبط",
                                { vm.selectVoucher(op.voucherId); onNavigate(Routes.VOUCHER_DETAIL) },
                                icon = Icons.AutoMirrored.Filled.ArrowForward
                            )
                        }
                    }
                }
            }
            if (vm.canNavigate(Routes.OPERATIONS_HUB)) {
                SecondaryButton(
                    "فتح شاشة متابعة العمليات الكاملة",
                    { onNavigate(Routes.OPERATIONS_HUB) },
                    icon = Icons.Default.Timeline
                )
            }
        }

        // 4. سجل نشاطي (منفصل تماماً عن كشف الحساب، للقراءة فقط)
        AppCard(modifier = Modifier.testTag("card_activity_log")) {
            SectionTitle("سجل نشاطي (${stmt.activityLog.size})", Icons.Default.History)
            Text(
                "سجل تدقيق خاص بإجراءات هذا الحساب فقط — للقراءة ولا يمكن تعديله أو حذفه.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (stmt.activityLog.isEmpty()) {
                EmptyState("لا توجد أنشطة مسجلة لهذا الحساب بعد.", Icons.Default.History)
            } else {
                stmt.activityLog.take(60).forEach { a ->
                    AppCard {
                        InfoRow(a.action, formatTime(a.at))
                        InfoRow("الكيان / النتيجة", "${a.entity} · ${a.result}")
                        if (a.previousStatus.isNotBlank() || a.newStatus.isNotBlank()) {
                            InfoRow("انتقال الحالة", "${a.previousStatus.ifBlank { "-" }} ← ${a.newStatus.ifBlank { "-" }}")
                        }
                        if (a.deviceId.isNotBlank()) {
                            InfoRow("الجهاز", "${a.deviceId.take(10)}…")
                        }
                        if (a.details.isNotBlank()) {
                            Text(a.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showDeviceDialog) {
        AlertDialog(
            onDismissRequest = { showDeviceDialog = false },
            title = { Text("طلب تغيير الجهاز الموثوق") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (vm.role == Role.BENEFICIARY) {
                            "عند اعتماد الطلب من أمين الصندوق سيتم إبطال الجهاز السابق فوراً مع بقاء جميع السندات والأرصدة محفوظة."
                        } else {
                            "عند اعتماد الطلب من المدير أو المطوّر سيتم إبطال الجهاز السابق فوراً مع بقاء جميع السجلات محفوظة."
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    AppTextField(deviceReason, { deviceReason = it }, "سبب تغيير الجهاز", maxLines = 3, singleLine = false)
                    if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val e = vm.submitDeviceChangeRequest(deviceReason)
                    if (e != null) msg = e else {
                        showDeviceDialog = false
                        vm.showToast("تم إرسال طلب تغيير الجهاز للمراجعة والاعتماد")
                    }
                }) { Text("إرسال الطلب") }
            },
            dismissButton = {
                TextButton(onClick = { showDeviceDialog = false }) { Text("إلغاء") }
            }
        )
    }
}
