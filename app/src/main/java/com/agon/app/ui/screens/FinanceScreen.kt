package com.agon.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.ui.theme.Success
import com.agon.app.ui.theme.Warning
import com.agon.app.viewmodel.AppViewModel

@Composable
fun FinanceScreen(vm: AppViewModel) {
    val visibleTabs = financeTabsFor(vm.role) + if (vm.role == Role.TREASURER && vm.allowed(Res.FUND, Cap.COLLECT)) listOf("تحصيل مديونية المستفيد") else emptyList()
    var tab by remember { mutableStateOf(financeTabNames[0]) }
    val currentTab = if (tab in visibleTabs) tab else visibleTabs.firstOrNull()
    FormScreen("المالية", "الواجهات المالية والمخزنية المسموح بها لدورك فقط — كل تبويب ونموذج محكوم بصلاحية صريحة") {
        if (visibleTabs.isEmpty()) {
            EmptyState("لا تملك صلاحية عرض أي تبويب مالي.", Icons.Default.Lock)
            return@FormScreen
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            visibleTabs.forEach { t ->
                FilterChip(selected = currentTab == t, onClick = { tab = t }, label = { Text(t) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary))
            }
        }
        when (currentTab) {
            "الصناديق" -> BoxesTab(vm)
            "المدفوعات" -> PaymentsTab(vm)
            "المصروفات" -> ExpensesTab(vm)
            "المشتريات" -> PurchasesTab(vm)
            "الموردون" -> SuppliersTab(vm)
            "المخزون" -> InventoryTab(vm)
            "الورديات" -> ShiftsTab(vm)
            "القيود والفواتير" -> AccountingTab(vm)
            "التحصيل والعهدة" -> CollectionTab(vm)\n            "تحصيل مديونية المستفيد" -> BeneficiaryDebtCollectionTab(vm)
            "التقارير" -> ReportsTab(vm)
        }
    }
}

/* -------------------------------- الصناديق -------------------------------- */
@Composable
private fun BoxesTab(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    val currency = vm.currentWell?.currency ?: Currency.YER
    AppCard {
        SectionTitle("الصندوق الرئيسي الإلزامي", Icons.Default.AccountBalanceWallet)
        InfoRow("البئر", vm.currentWell?.name ?: "-")
        InfoRow("الرصيد الحالي", moneyWithCurrency(vm.boxBalance(), currency))
        StatusChip("لا يمكن أرشفته أو إيقافه أو حذفه", Success)
        Text("كل حركة مالية مرتبطة بالمؤسسة والبئر والصندوق والمستخدم والمرجع والعملة وسجل التدقيق.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val moves = s.payments.filter { it.wellId == vm.wellId }.sortedByDescending { it.createdAt }
    SectionTitle("حركات الصندوق (${moves.size})", Icons.Default.ListAlt)
    if (moves.isEmpty()) EmptyState("لا توجد حركات مالية بعد.", Icons.Default.AccountBalanceWallet)
    moves.take(40).forEach { p ->
        val v = s.vouchers.firstOrNull { it.id == p.voucherId }
        AppCard {
            InfoRow(p.kind.label(), moneyWithCurrency(p.amount, p.currency))
            InfoRow("المرجع", v?.number ?: p.number)
            InfoRow("المستخدم / الوقت", "${p.createdByName} · ${formatTime(p.createdAt)}")
            if (p.note.isNotBlank()) Text(p.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/* ------------------------------- المدفوعات -------------------------------- */
@Composable
private fun PaymentsTab(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    var target by remember { mutableStateOf("سند") }
    var voucherId by remember { mutableStateOf<String?>(null) }
    var beneficiaryId by remember { mutableStateOf<String?>(null) }
    var supplierId by remember { mutableStateOf<String?>(null) }
    var purchaseId by remember { mutableStateOf<String?>(null) }
    var expenseId by remember { mutableStateOf<String?>(null) }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val vouchers = vm.visibleVouchers().filter {
        it.remaining > 0 && it.status != VoucherStatus.CANCELLED && !vm.isConsolidatedIncrease(it)
    }
    val purchases = vm.purchases().filter { it.remaining > 0 && (it.status == DocStatus.APPROVED || it.status == DocStatus.EXECUTED) }
    val expenses = vm.expenses().filter { it.remaining > 0 && (it.status == DocStatus.APPROVED || it.status == DocStatus.EXECUTED) }
    if (vm.allowed(Res.FUND, Cap.EXECUTE)) AppCard {
        SectionTitle("تسجيل دفعة مرتبطة", Icons.Default.Paid)
        Text("حدد المستفيد أو السند أو المورد أو العملية — الدفعات ترتبط بالسند المحدد.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChipSelector(listOf("سند", "مستفيد", "مورد", "شراء", "مصروف"), target, { target = it })
        when (target) {
            "سند" -> DropdownPicker("السند", vouchers.map { it.id to "${it.number} · متبقي ${formatMoney(it.remaining)}" }, voucherId, { voucherId = it })
            "مستفيد" -> DropdownPicker("المستفيد", vm.beneficiaries().map { it.id to it.name }, beneficiaryId, { beneficiaryId = it })
            "مورد" -> DropdownPicker("المورد", vm.suppliers().map { it.id to it.name }, supplierId, { supplierId = it })
            "شراء" -> DropdownPicker("عملية الشراء", purchases.map { it.id to "${it.number} · ${it.supplierName}" }, purchaseId, { purchaseId = it })
            else -> DropdownPicker("المصروف", expenses.map { it.id to "${it.number} · ${it.category}" }, expenseId, { expenseId = it })
        }
        AppTextField(amount, { amount = it }, "المبلغ", icon = Icons.Default.Paid, keyboardType = KeyboardType.Decimal)
        AppTextField(note, { note = it }, "بيان الدفعة", maxLines = 2, singleLine = false)
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        PrimaryButton("حفظ الدفعة", {
            val e = vm.recordPayment(
                if (target == "سند") voucherId else null,
                if (target == "مستفيد") beneficiaryId else null,
                if (target == "مورد") supplierId else null,
                if (target == "شراء") purchaseId else null,
                if (target == "مصروف") expenseId else null,
                amount, note)
            if (e != null) msg = e else { msg = null; amount = ""; note = ""; vm.showToast("تم تسجيل الدفعة وربطها") }
        }, icon = Icons.Default.Check)
    }
    SectionTitle("سندات معتمدة عليها متبقي — تسوية بسند قبض", Icons.Default.Receipt)
    vouchers.filter {
        it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
            it.remaining > 0
    }.forEach { v ->
        AppCard {
            InfoRow(v.number, moneyWithCurrency(v.remaining, v.currency))
            InfoRow("المستفيد", v.beneficiaryName)
            if (vm.allowed(Res.FUND, Cap.COLLECT)) SecondaryButton("دفع المتبقي", { vm.showToast(vm.payRemainingVoucher(v.id, formatMoney(v.remaining)) ?: "تم تسجيل سند القبض") }, icon = Icons.Default.Paid)
            else Text("تسوية المتبقي بسند قبض من اختصاص أمين الصندوق فقط", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    SectionTitle("مشتريات عليها متبقي — دفع لاحق للمورد", Icons.Default.ShoppingCart)
    purchases.forEach { p ->
        AppCard {
            InfoRow(p.number, moneyWithCurrency(p.remaining, p.currency))
            InfoRow("المورد / السند", "${p.supplierName} · ${s.vouchers.firstOrNull { it.id == p.voucherId }?.number ?: "-"}")
            if (vm.allowed(Res.FINANCIAL_VOUCHER, Cap.CREATE)) SecondaryButton("إنشاء سند تسوية لسداد المورد (اعتماد متبادل)", {
                vm.showToast(vm.createFinancialVoucher(VoucherType.SETTLEMENT, formatMoney(p.remaining),
                    "سداد مورد: ${p.supplierName}", PaymentMethod.CASH,
                    supplierId = p.supplierId, supplierName = p.supplierName,
                    settlementDirection = -1, invoiceNumber = p.number, notes = "دفع لاحق للمورد")
                    ?: "أُنشئ سند التسوية بانتظار الطرف الآخر")
            }, icon = Icons.Default.Paid)
        }
    }
    var crossType by remember { mutableStateOf(VoucherType.RECEIPT) }
    var crossAmount by remember { mutableStateOf("") }
    var crossSubject by remember { mutableStateOf("") }
    var crossDirection by remember { mutableStateOf(1) }
    var crossMsg by remember { mutableStateOf<String?>(null) }
    if (vm.allowed(Res.FINANCIAL_VOUCHER, Cap.CREATE)) AppCard {
        SectionTitle("سند قبض / تسوية — اعتماد متبادل", Icons.Default.Receipt)
        InfoRow("المعتمد الإلزامي", if (vm.role == Role.MANAGER) Role.ACCOUNTANT.label() else Role.MANAGER.label())
        ChipSelector(listOf(VoucherType.RECEIPT.label(), VoucherType.SETTLEMENT.label()), crossType.label(),
            { l -> crossType = if (l == VoucherType.RECEIPT.label()) VoucherType.RECEIPT else VoucherType.SETTLEMENT })
        AppTextField(crossAmount, { crossAmount = it }, "المبلغ", icon = Icons.Default.Paid, keyboardType = KeyboardType.Decimal)
        AppTextField(crossSubject, { crossSubject = it }, "الطرف / البيان", icon = Icons.Default.Person)
        if (crossType == VoucherType.SETTLEMENT)
            ChipSelector(listOf("زيادة الرصيد", "تخفيض الرصيد"), if (crossDirection > 0) "زيادة الرصيد" else "تخفيض الرصيد",
                { crossDirection = if (it == "زيادة الرصيد") 1 else -1 })
        if (crossMsg != null) Text(crossMsg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        PrimaryButton("إرسال للطرف الآخر للاعتماد والتنفيذ", {
            val e = vm.createFinancialVoucher(crossType, crossAmount,
                crossSubject.ifBlank { crossType.label() }, PaymentMethod.CASH,
                beneficiaryId = null, settlementDirection = crossDirection, notes = crossSubject)
            if (e != null) crossMsg = e else { crossMsg = null; crossAmount = ""; crossSubject = ""; vm.showToast("أُنشئ السند بانتظار الطرف الآخر") }
        }, icon = Icons.Default.Send)
        Text("بعد الاعتماد تُحدّث الأرصدة والحسابات تلقائياً ومرة واحدة فقط.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    var depAmount by remember { mutableStateOf("") }
    var depProof by remember { mutableStateOf("") }
    var rcpAmount by remember { mutableStateOf("") }
    var rcpNo by remember { mutableStateOf("") }
    var rcpVoucher by remember { mutableStateOf<String?>(null) }
    var opMsg by remember { mutableStateOf<String?>(null) }
    if (vm.allowed(Res.FUND, Cap.COLLECT) || vm.allowed(Res.DEPOSIT, Cap.DEPOSIT)) AppCard {
        SectionTitle("القبض والإيداعات — المحصّل", Icons.Default.Paid)
        val receiptTargets = vm.visibleVouchers().filter {
            it.type.category() == VoucherCategory.WATER_SALE && it.remaining > 0 &&
                it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
                !vm.isConsolidatedIncrease(it)
        }
        val rcpOptions: List<Pair<String?, String>> = listOf(null to "قبض عام (بدون سند)") +
            receiptTargets.map { it.id to "${it.number} · ${it.beneficiaryName} · متبقي ${formatMoney(it.remaining)}" }
        if (vm.allowed(Res.FUND, Cap.COLLECT)) {
            DropdownPicker("السند المرتبط بالقبض", rcpOptions, rcpVoucher, { rcpVoucher = it })
            AppTextField(rcpAmount, { rcpAmount = it }, "مبلغ القبض الفعلي", keyboardType = KeyboardType.Decimal)
            AppTextField(rcpNo, { rcpNo = it }, "رقم الإيصال")
            PrimaryButton("إصدار إيصال قبض", {
                val e = vm.recordCollection(null, rcpAmount, rcpNo, rcpVoucher)
                if (e != null) opMsg = e else { opMsg = null; rcpAmount = ""; rcpNo = ""; rcpVoucher = null; vm.showToast("صدر الإيصال وارتبط بالسند") }
            }, icon = Icons.Default.Receipt)
        }
        if (vm.allowed(Res.DEPOSIT, Cap.DEPOSIT)) {
            AppTextField(depAmount, { depAmount = it }, "مبلغ الإيداع", keyboardType = KeyboardType.Decimal)
            AppTextField(depProof, { depProof = it }, "إثبات الإيداع (رقم/مرفق)")
            SecondaryButton("تسجيل الإيداع مع الإثبات", {
                val e = vm.recordDeposit(depAmount, depProof)
                if (e != null) opMsg = e else { opMsg = null; depAmount = ""; depProof = ""; vm.showToast("سُجّل الإيداع") }
            }, icon = Icons.Default.AccountBalanceWallet)
        }
        if (opMsg != null) Text(opMsg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    if (vm.allowed(Res.REPORT, Cap.EXPORT)) AppCard {
        SectionTitle("تصدير وطباعة التقارير", Icons.Default.Summarize)
        PrimaryButton("إعداد وتصدير التقرير المالي", { vm.showToast(vm.exportReport("مالي") ?: "تعذر التصدير") }, icon = Icons.Default.Summarize)
        if (vm.allowed(Res.REPORT, Cap.PRINT)) PrimaryButton("طباعة التقرير",
            { vm.showToast(vm.printReport("مالي") ?: "تعذرت الطباعة") }, icon = Icons.Default.Print)
    }
    SectionTitle("سندات مالية بانتظار الاعتماد المتبادل", Icons.Default.FactCheck)
    val pendingCross = vm.financialVouchers().filter { it.status == VoucherStatus.PENDING }.sortedByDescending { it.createdAt }
    if (pendingCross.isEmpty()) Text("لا توجد سندات معلقة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    pendingCross.forEach { CrossVoucherCard(vm, it) }
    SectionTitle("سندات القبض والتسويات المنفذة", Icons.Default.Check)
    val doneCross = vm.financialVouchers().filter {
        it.status == VoucherStatus.EXECUTED && (it.type == VoucherType.RECEIPT || it.type == VoucherType.SETTLEMENT)
    }
    if (doneCross.isEmpty()) Text("لا توجد سندات منفذة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    doneCross.forEach { CrossVoucherCard(vm, it) }
    SectionTitle("كل الدفعات (${s.payments.count { it.wellId == vm.wellId }})", Icons.Default.History)
    s.payments.filter { it.wellId == vm.wellId }.sortedByDescending { it.createdAt }.take(30).forEach { p ->
        AppCard {
            InfoRow(p.kind.label(), moneyWithCurrency(p.amount, p.currency))
            InfoRow("السند", s.vouchers.firstOrNull { it.id == p.voucherId }?.number ?: "-")
            InfoRow("الوقت", formatTime(p.createdAt))
            StatusChip(if (p.beforeApproval) "قبل الاعتماد" else "بعد الاعتماد", if (p.beforeApproval) Warning else Success)
        }
    }
}


/* ------------------------- تحصيل مديونية المستفيد ------------------------- */
@Composable
private fun BeneficiaryDebtCollectionTab(vm: AppViewModel) {
    val state by vm.state.collectAsState()
    var query by remember { mutableStateOf("") }
    var selectedBeneficiaryId by remember { mutableStateOf<String?>(null) }
    var amountText by remember { mutableStateOf("") }
    var receiptNo by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    if (vm.role != Role.TREASURER || !vm.allowed(Res.FUND, Cap.COLLECT)) {
        EmptyState("هذه الصفحة مخصصة لأمين الصندوق المخوّل فقط.", Icons.Default.Lock)
        return
    }
    val wellId = vm.wellId
    val beneficiaries = state.beneficiaries.filter { beneficiary ->
        beneficiary.wellId == wellId && !beneficiary.archived &&
            (query.isBlank() || beneficiary.name.contains(query.trim(), true) ||
                beneficiary.phone.contains(query.trim(), true))
    }.sortedBy { it.name }
    val selected = state.beneficiaries.firstOrNull {
        it.id == selectedBeneficiaryId && it.wellId == wellId && !it.archived
    }
    val debts = if (selected == null) emptyList() else state.vouchers.filter { voucher ->
        voucher.wellId == wellId && voucher.beneficiaryId == selected.id &&
            voucher.type.category() == VoucherCategory.WATER_SALE &&
            voucher.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
            voucher.remaining > 0L && !state.isConsolidatedIncrease(voucher)
    }.sortedWith(compareBy<Voucher> { it.createdAt }.thenBy { it.number })
    val totalDue = debts.sumOf { it.remaining }
    val amount = parseMoney(amountText)
    var left = amount.coerceAtLeast(0L)
    val preview = debts.mapNotNull { voucher ->
        if (left <= 0L) null else {
            val part = minOf(left, voucher.remaining)
            left -= part
            if (part > 0L) voucher to part else null
        }
    }
    val canSubmit = selected != null && amount > 0L && amount <= totalDue &&
        receiptNo.isNotBlank() && preview.sumOf { it.second } == amount && !saving

    AppCard {
        SectionTitle("تحصيل مديونية المستفيد", Icons.Default.ReceiptLong)
        Text("ابحث عن المستفيد لعرض جميع سنداته غير المسددة في البئر الحالي. يوزّع النظام الدفعة على أقدم سند أولاً، ثم يعرض التوزيع قبل الاعتماد.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        DataSearchField(query, { query = it; selectedBeneficiaryId = null; amountText = ""; message = null },
            "ابحث باسم المستفيد أو رقم الهاتف")
        if (selected == null) {
            if (beneficiaries.isEmpty()) {
                EmptyState("لا يوجد مستفيد مطابق في البئر الحالي.", Icons.Default.PersonSearch)
            } else {
                beneficiaries.take(30).forEach { beneficiary ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(beneficiary.name, style = MaterialTheme.typography.titleSmall)
                            Text(beneficiary.phone.ifBlank { "لا يوجد هاتف" }, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = {
                            selectedBeneficiaryId = beneficiary.id
                            amountText = ""
                            receiptNo = ""
                            message = null
                        }) { Text("اختيار") }
                    }
                    HorizontalDivider()
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(selected.name, style = MaterialTheme.typography.titleMedium)
                    Text(selected.phone.ifBlank { "لا يوجد هاتف" }, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = {
                    selectedBeneficiaryId = null
                    amountText = ""
                    receiptNo = ""
                    message = null
                }) { Text("تغيير") }
            }
            InfoRow("عدد السندات المستحقة", debts.size.toString())
            InfoRow("إجمالي المديونية", moneyWithCurrency(totalDue, vm.currentWell?.currency ?: Currency.YER))
            if (debts.isEmpty()) {
                EmptyState("لا توجد سندات معتمدة عليها مبالغ متبقية لهذا المستفيد.", Icons.Default.CheckCircle)
            } else {
                SectionTitle("السندات المستحقة", Icons.Default.ListAlt)
                debts.forEach { voucher ->
                    AppCard {
                        InfoRow(voucher.number, moneyWithCurrency(voucher.remaining, voucher.currency))
                        InfoRow("تاريخ السند", formatTime(voucher.createdAt))
                        InfoRow("المبلغ الأصلي / المدفوع", formatMoney(voucher.amount - voucher.discount) + " / " + formatMoney(voucher.paidAmount))
                    }
                }
                AppTextField(amountText, { amountText = it }, "مبلغ التحصيل المستلم فعلياً",
                    icon = Icons.Default.Paid, keyboardType = KeyboardType.Decimal)
                AppTextField(receiptNo, { receiptNo = it }, "رقم إيصال القبض")
                if (amount > totalDue && amount > 0L) {
                    Text("المبلغ المدخل أكبر من إجمالي المديونية.", color = MaterialTheme.colorScheme.error)
                }
                SectionTitle("معاينة توزيع الدفعة", Icons.Default.FactCheck)
                if (preview.isEmpty()) {
                    Text("أدخل مبلغ التحصيل لعرض كيفية توزيعه على السندات.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    preview.forEach { allocation ->
                        InfoRow(allocation.first.number, "سيُخصم " + moneyWithCurrency(allocation.second, allocation.first.currency))
                        InfoRow("المتبقي بعد التحصيل", moneyWithCurrency(allocation.first.remaining - allocation.second, allocation.first.currency))
                    }
                    InfoRow("إجمالي الدفعة", moneyWithCurrency(preview.sumOf { it.second }, vm.currentWell?.currency ?: Currency.YER))
                    if (left > 0L) Text("المبلغ غير الموزع: " + formatMoney(left), color = MaterialTheme.colorScheme.error)
                }
                if (message != null) Text(message ?: "", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                PrimaryButton("اعتماد التحصيل وتحديث جميع السندات", {
                    saving = true
                    val error = vm.collectBeneficiaryDebt(selected.id, amountText, receiptNo)
                    saving = false
                    if (error != null) message = error else {
                        message = null
                        amountText = ""
                        receiptNo = ""
                        vm.showToast("تم اعتماد التحصيل وتحديث أرصدة السندات والصندوق")
                    }
                }, icon = Icons.Default.Check, enabled = canSubmit)
            }
        }
    }
}

/* بطاقة موحّدة لكل السندات المالية والإدارية — نفس الصفحات، صلاحيات فعلية */
@Composable
private fun CrossVoucherCard(vm: AppViewModel, v: Voucher) {
    var showReceive by remember { mutableStateOf(false) }
    var receiveQty by remember { mutableStateOf("") }
    var receiveProof by remember { mutableStateOf("") }
    var rejectedQtyText by remember { mutableStateOf("0") }
    var damagedQtyText by remember { mutableStateOf("0") }
    var shortageNote by remember { mutableStateOf("") }
    var showReject by remember { mutableStateOf(false) }
    var rejectText by remember { mutableStateOf("") }
    var showTrail by remember { mutableStateOf(false) }
    AppCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(v.number, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            StatusChip(v.status.label(), if (v.status == VoucherStatus.EXECUTED || v.status == VoucherStatus.APPROVED) Success else Warning)
        }
        InfoRow("النوع", v.type.label())
        InfoRow("المنشئ / الدور", "${v.createdByName} · ${v.creatorRole?.label() ?: "-"}")
        InfoRow("المعتمد المطلوب", vm.requiredApproverLabel(v))
        InfoRow("المعتمد الفعلي", v.approverName.ifBlank { "-" })
        InfoRow("وقت الإنشاء / الاعتماد", "${formatTime(v.createdAt)} / ${if (v.approvedAt > 0) formatTime(v.approvedAt) else "-"}")
        InfoRow("المبلغ / الأثر المنفذ", "${formatMoney(v.amount)} / ${formatMoney(v.effectAmount)}")
        InfoRow("الغرض / الحساب أو الصندوق", v.notes.ifBlank { v.type.label() })
        InfoRow("التوقيع الثاني", v.coApproverName.ifBlank { "-" })
        InfoRow("المرفقات", if (v.attachments.isEmpty()) "لا توجد مرفقات" else v.attachments.joinToString("، "))
        InfoRow("حالة التنفيذ", "${v.status.label()} · ${v.executionId ?: "لم يُنفّذ"}")
        InfoRow("معرّف التنفيذ", v.executionId ?: "-")
        if (v.rejectReason.isNotBlank()) InfoRow("سبب الرفض", v.rejectReason)
        if (vm.allowed(Res.FINANCIAL_VOUCHER, Cap.VIEW)) SecondaryButton("عرض سجل التعديلات", { showTrail = true }, icon = Icons.Default.History)
        if (v.type == VoucherType.PURCHASE) {
            InfoRow("الكمية المستلمة / المقبولة فعلياً", "${v.receivedQty} ${v.itemUnit}")
            if (v.rejectedQty > 0 || v.damagedQty > 0) {
                InfoRow("المرفوض / التالف", "${v.rejectedQty} / ${v.damagedQty} ${v.itemUnit}")
            }
            if (v.shortageNote.isNotBlank()) {
                InfoRow("ملاحظة العجز / التلف", v.shortageNote)
            }
            InfoRow("المورد / الفاتورة", "${v.supplierName} · ${v.invoiceNumber.ifBlank { "-" }}")
        }
        if (vm.canApproveVoucher(v) && vm.allowed(Res.FINANCIAL_VOUCHER, Cap.APPROVE)) PrimaryButton(vm.approvalLabel(v),
            { vm.showToast(vm.approveVoucher(v.id) ?: "تم الاعتماد") }, icon = Icons.Default.Check)
        else if (v.status == VoucherStatus.PENDING) Text(
            "بانتظار اعتماد ${vm.requiredApproverLabel(v)} — لا أثر مالي أو تشغيلي قبل الاعتماد",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (vm.canCoApprove(v)) PrimaryButton("التوقيع الثاني للاعتماد",
            { vm.showToast(vm.coApproveVoucher(v.id) ?: "سُجّل التوقيع الثاني") }, icon = Icons.Default.Check)
        if (vm.canRejectVoucher(v)) SecondaryButton("رفض الطلب مع السبب",
            { rejectText = ""; showReject = true }, icon = Icons.Default.Cancel)
        if (vm.canExecuteDisbursement(v)) PrimaryButton("تنفيذ الصرف المعتمد (المحصّل)",
            { vm.showToast(vm.executeDisbursement(v.id) ?: "تم الصرف وخصم الصندوق مرة واحدة") }, icon = Icons.Default.Paid)
        if (vm.canReceiveGoods(v)) SecondaryButton("إثبات الاستلام الفعلي وإضافة المخزون",
            { showReceive = true }, icon = Icons.Default.Inventory)
    }
    if (showTrail) AlertDialog(onDismissRequest = { showTrail = false },
        title = { Text("سجل التعديلات والاعتمادات") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (v.auditTrail.isEmpty()) Text("لا توجد أحداث مسجلة.")
                v.auditTrail.forEach { a ->
                    InfoRow("${a.action.label()} · ${formatTime(a.at)}", a.actorName)
                    if (a.detail.isNotBlank()) Text(a.detail, style = MaterialTheme.typography.bodySmall)
                }
            }
        }, confirmButton = { Button(onClick = { showTrail = false }) { Text("إغلاق") } })
    if (showReject) AlertDialog(onDismissRequest = { showReject = false },
        title = { Text("رفض الطلب") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("سبب الرفض إلزامي ويُسجّل في سجل التدقيق.")
                AppTextField(rejectText, { rejectText = it }, "سبب الرفض", maxLines = 3, singleLine = false)
            }
        }, confirmButton = {
            Button(onClick = { vm.showToast(vm.rejectVoucher(v.id, rejectText) ?: "تم الرفض وتسجيل السبب"); showReject = false }) { Text("تأكيد الرفض") }
        }, dismissButton = { TextButton(onClick = { showReject = false }) { Text("إلغاء") } })
    if (showReceive) AlertDialog(onDismissRequest = { showReceive = false },
        title = { Text("إثبات استلام البضاعة") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("الكمية المطلوبة: ${v.itemQty} ${v.itemUnit} — يُضاف إلى المخزون الكمية المقبولة فعلياً فقط.")
                AppTextField(receiveQty, { receiveQty = it }, "الكمية المقبولة المستلمة فعلياً", keyboardType = KeyboardType.Number)
                AppTextField(rejectedQtyText, { rejectedQtyText = it }, "الكمية المرفوضة (اختياري)", keyboardType = KeyboardType.Number)
                AppTextField(damagedQtyText, { damagedQtyText = it }, "الكمية التالفة (اختياري)", keyboardType = KeyboardType.Number)
                AppTextField(shortageNote, { shortageNote = it }, "ملاحظة العجز أو التلف (اختياري)")
                AppTextField(receiveProof, { receiveProof = it }, "رقم/مرفق إثبات الاستلام")
            }
        }, confirmButton = {
            Button(onClick = {
                val err = vm.receiveGoods(v.id, receiveQty, receiveProof, rejectedQtyText, damagedQtyText, shortageNote)
                vm.showToast(err ?: "تم الاستلام وتحديث المخزون بالكمية المقبولة فقط")
                if (err == null) {
                    rejectedQtyText = "0"; damagedQtyText = "0"; shortageNote = ""
                    showReceive = false
                }
            }) { Text("تأكيد الاستلام") }
        }, dismissButton = { TextButton(onClick = { showReceive = false }) { Text("إلغاء") } })
}

/* ------------------------------- المصروفات -------------------------------- */
@Composable
private fun ExpensesTab(vm: AppViewModel) {
    var searchQuery by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(PaymentMethod.CASH) }
    var msg by remember { mutableStateOf<String?>(null) }
    var attach by remember { mutableStateOf("") }
    if (vm.allowed(Res.FINANCIAL_VOUCHER, Cap.CREATE)) AppCard {
        SectionTitle("إنشاء سند صرف — اعتماد متبادل", Icons.Default.Add)
        InfoRow("المنشئ", vm.role?.label() ?: "-")
        InfoRow("المعتمد الإلزامي", if (vm.role == Role.MANAGER) Role.ACCOUNTANT.label() else Role.MANAGER.label())
        AppTextField(amount, { amount = it }, "المبلغ", icon = Icons.Default.Paid, keyboardType = KeyboardType.Decimal)
        AppTextField(reason, { reason = it }, "السبب / البيان", maxLines = 2, singleLine = false)
        AppTextField(attach, { attach = it }, "مرفق (رقم مستند / وصف) — اختياري")
        ChipSelector(PaymentMethod.entries.map { it.label() }, method.label(), { l -> method = PaymentMethod.entries.first { it.label() == l } })
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        PrimaryButton("إرسال للطرف الآخر للاعتماد والتنفيذ", {
            val e = vm.createFinancialVoucher(VoucherType.DISBURSEMENT, amount, "سند صرف", method,
                notes = reason, attachments = listOfNotNull(attach.trim().takeIf { it.isNotBlank() }))
            if (e != null) msg = e else { msg = null; amount = ""; reason = ""; attach = ""; vm.showToast("أُنشئ السند بانتظار الطرف الآخر") }
        }, icon = Icons.Default.Send)
        Text("يُخصم من الصندوق مرة واحدة فقط بعد الاعتماد، داخل معاملة ذرية.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SectionTitle("سندات الصرف", Icons.Default.ListAlt)
    val list = vm.financialVouchers(VoucherType.DISBURSEMENT).filter { v -> searchQuery.isBlank() || listOf(v.number, v.beneficiaryName, v.supplierName, v.notes, v.createdByName).any { it.contains(searchQuery.trim(), true) } }.sortedByDescending { it.createdAt }
    DataSearchField(searchQuery, { searchQuery = it }, "ابحث برقم سند الصرف أو البيان أو الطرف")
    if (list.isEmpty()) EmptyState("لا توجد سندات صرف.", Icons.Default.Receipt)
    list.forEach { CrossVoucherCard(vm, it) }
}

/* ------------------------------- المشتريات -------------------------------- */
@Composable
private fun PurchasesTab(vm: AppViewModel) {
    var searchQuery by remember { mutableStateOf("") }
    var supplierId by remember { mutableStateOf<String?>(null) }
    var supplierName by remember { mutableStateOf("") }
    var item by remember { mutableStateOf("") }
    var qty by remember { mutableStateOf("1") }
    var unit by remember { mutableStateOf("لتر") }
    var price by remember { mutableStateOf("") }
    var received by remember { mutableStateOf("") }
    var invoice by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(PaymentMethod.DEFERRED) }
    var msg by remember { mutableStateOf<String?>(null) }
    var attachP by remember { mutableStateOf("") }
    if (vm.allowed(Res.FINANCIAL_VOUCHER, Cap.CREATE)) AppCard {
        SectionTitle("إنشاء سند مشتريات — اعتماد متبادل", Icons.Default.ShoppingCart)
        InfoRow("المعتمد الإلزامي", if (vm.role == Role.MANAGER) Role.ACCOUNTANT.label() else Role.MANAGER.label())
        val supOptions: List<Pair<String?, String>> = listOf(null to "مورد جديد بالاسم") + vm.suppliers().map { it.id to it.name }
        DropdownPicker("المورد", supOptions, supplierId, { id -> supplierId = id; if (id != null) supplierName = vm.suppliers().firstOrNull { it.id == id }?.name ?: "" })
        AppTextField(supplierName, { supplierName = it; supplierId = null }, "اسم المورد", icon = Icons.Default.Factory)
        AppTextField(item, { item = it }, "الصنف / المادة", icon = Icons.Default.Inventory)
        AppTextField(qty, { qty = it }, "الكمية المطلوبة", keyboardType = KeyboardType.Number)
        AppTextField(unit, { unit = it }, "الوحدة")
        AppTextField(price, { price = it }, "سعر الوحدة", keyboardType = KeyboardType.Decimal)
        AppTextField(invoice, { invoice = it }, "رقم فاتورة المورد")
        AppTextField(attachP, { attachP = it }, "مرفق (رقم مستند / وصف) — اختياري")
        ChipSelector(PaymentMethod.entries.map { it.label() }, method.label(), { l -> method = PaymentMethod.entries.first { it.label() == l } })
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        PrimaryButton("إرسال للطرف الآخر للاعتماد والتنفيذ", {
            val q = qty.toIntOrNull() ?: 0
            val up = parseMoney(price)
            val e = vm.createFinancialVoucher(VoucherType.PURCHASE, formatMoney(up * q),
                supplierName.ifBlank { "مورد" }, method, supplierId = supplierId,
                supplierName = supplierName, itemName = item, itemUnit = unit, itemQty = q,
                receivedQty = 0, invoiceNumber = invoice, notes = item,
                attachments = listOfNotNull(attachP.trim().takeIf { it.isNotBlank() }))
            if (e != null) msg = e else { msg = null; item = ""; qty = "1"; price = ""; received = ""; invoice = ""; attachP = ""; vm.showToast("أُنشئ السند بانتظار الطرف الآخر") }
        }, icon = Icons.Default.Send)
        Text("لا يُحدّث المخزون قبل إثبات الاستلام الفعلي من المحصّل، ولا تُربط الفاتورة قبل اعتماد الطرف الآخر.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SectionTitle("سندات المشتريات", Icons.Default.ListAlt)
    val list = vm.financialVouchers(VoucherType.PURCHASE).filter { v -> searchQuery.isBlank() || listOf(v.number, v.supplierName, v.itemName, v.invoiceNumber, v.notes, v.createdByName).any { it.contains(searchQuery.trim(), true) } }.sortedByDescending { it.createdAt }
    DataSearchField(searchQuery, { searchQuery = it }, "ابحث برقم الشراء أو المورد أو الصنف أو الفاتورة")
    if (list.isEmpty()) EmptyState("لا توجد سندات مشتريات.", Icons.Default.ShoppingCart)
    list.forEach { CrossVoucherCard(vm, it) }
}

/* -------------------------------- الموردون --------------------------------- */
@Composable
private fun SuppliersTab(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var payFor by remember { mutableStateOf<String?>(null) }
    var payAmount by remember { mutableStateOf("") }
    if (vm.allowed(Res.PURCHASE, Cap.CREATE)) AppCard {
        SectionTitle("إضافة مورد", Icons.Default.Factory)
        AppTextField(name, { name = it }, "اسم المورد", icon = Icons.Default.Factory)
        AppTextField(phone, { phone = it }, "الهاتف", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
        AppTextField(notes, { notes = it }, "ملاحظات")
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        PrimaryButton("حفظ المورد", {
            val e = vm.addSupplier(name, phone, notes)
            if (e != null) msg = e else { msg = null; name = ""; phone = ""; notes = ""; vm.showToast("تم الحفظ") }
        }, icon = Icons.Default.Add)
    }
    SectionTitle("كشف حساب الموردين", Icons.Default.ListAlt)
    val suppliers = vm.suppliers().filter { sup -> searchQuery.isBlank() || listOf(sup.name, sup.phone, sup.notes).any { it.contains(searchQuery.trim(), true) } }
    DataSearchField(searchQuery, { searchQuery = it }, "ابحث باسم المورد أو الهاتف")
    suppliers.forEach { sup ->
        val ps = s.purchases.filter { it.supplierId == sup.id && it.wellId == vm.wellId }
        val due = ps.sumOf { it.remaining }
        val paid = ps.sumOf { it.paid }
        AppCard {
            InfoRow(sup.name, sup.phone.ifBlank { "-" })
            InfoRow("الفواتير / المدفوع / المستحق", "${ps.size} / ${formatMoney(paid)} / ${formatMoney(due)}")
            if (vm.allowed(Res.FUND, Cap.DISBURSE) && due > 0) SecondaryButton("دفع لاحق للمورد", { payFor = sup.id; payAmount = formatMoney(due) }, icon = Icons.Default.Paid)
        }
    }
    if (payFor != null) AlertDialog(onDismissRequest = { payFor = null }, title = { Text("دفع للمورد") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("سترتبط الدفعة بالمورد وعمليات الشراء والسندات ذات الصلة.")
            AppTextField(payAmount, { payAmount = it }, "المبلغ", keyboardType = KeyboardType.Decimal)
        }
    }, confirmButton = {
        Button(onClick = { vm.showToast(vm.recordPayment(null, null, payFor, null, null, payAmount, "دفع لاحق للمورد") ?: "تم الدفع"); payFor = null }) { Text("تأكيد") }
    }, dismissButton = { TextButton(onClick = { payFor = null }) { Text("إلغاء") } })
}

/* -------------------------------- المخزون --------------------------------- */
@Composable
private fun InventoryTab(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("قطعة") }
    var qty by remember { mutableStateOf("0") }
    var minQty by remember { mutableStateOf("0") }
    var location by remember { mutableStateOf("المخزن الرئيسي") }
    var adjustItem by remember { mutableStateOf<String?>(null) }
    var delta by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    if (vm.allowed(Res.INVENTORY, Cap.CREATE)) AppCard {
        SectionTitle("إضافة صنف", Icons.Default.Inventory)
        AppTextField(name, { name = it }, "اسم الصنف", icon = Icons.Default.Inventory)
        AppTextField(unit, { unit = it }, "الوحدة")
        AppTextField(qty, { qty = it }, "الكمية الافتتاحية", keyboardType = KeyboardType.Number)
        AppTextField(minQty, { minQty = it }, "الحد الأدنى", keyboardType = KeyboardType.Number)
        AppTextField(location, { location = it }, "موقع التخزين")
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        PrimaryButton("حفظ الصنف", {
            val e = vm.addInventoryItem(name, unit, qty, minQty, location)
            if (e != null) msg = e else { msg = null; name = ""; qty = "0"; vm.showToast("تم الحفظ") }
        }, icon = Icons.Default.Add)
    }
    SectionTitle("الأصناف والأرصدة", Icons.Default.ListAlt)
    val items = vm.inventoryItems().filter { item -> searchQuery.isBlank() || listOf(item.name, item.unit, item.location).any { it.contains(searchQuery.trim(), true) } }
    DataSearchField(searchQuery, { searchQuery = it }, "ابحث باسم الصنف أو الوحدة أو الموقع")
    if (items.isEmpty()) EmptyState("لا توجد أصناف مخزون.", Icons.Default.Inventory)
    items.forEach { item ->
        AppCard {
            InfoRow(item.name, "${item.qty} ${item.unit}")
            InfoRow("الحد الأدنى / الموقع", "${item.minQty} / ${item.location}")
            if (item.qty <= item.minQty && item.minQty > 0) StatusChip("تنبيه نقص المخزون", Warning)
            if (vm.allowed(Res.INVENTORY, Cap.EDIT)) SecondaryButton("تسوية جرد", { adjustItem = item.id; delta = ""; note = "" }, icon = Icons.Default.Edit)
        }
    }
    SectionTitle("حركات المخزون", Icons.Default.History)
    s.stockMovements.filter { it.wellId == vm.wellId }.sortedByDescending { it.createdAt }.take(30).forEach { m ->
        AppCard {
            InfoRow(m.itemName, "${if (m.qtyDelta > 0) "+" else ""}${m.qtyDelta}")
            InfoRow(m.refType, formatTime(m.createdAt))
            if (m.note.isNotBlank()) Text(m.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (adjustItem != null) AlertDialog(onDismissRequest = { adjustItem = null }, title = { Text("تسوية جرد موثقة") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTextField(delta, { delta = it }, "الفرق (+ أو -)", keyboardType = KeyboardType.Number)
            AppTextField(note, { note = it }, "سبب التسوية")
        }
    }, confirmButton = {
        Button(onClick = { vm.showToast(vm.adjustInventory(adjustItem!!, delta, note) ?: "تمت التسوية"); adjustItem = null }) { Text("حفظ") }
    }, dismissButton = { TextButton(onClick = { adjustItem = null }) { Text("إلغاء") } })
}

/* -------------------------------- الورديات --------------------------------- */
@Composable
private fun ShiftsTab(vm: AppViewModel) {
    var searchQuery by remember { mutableStateOf("") }
    var opening by remember { mutableStateOf("0") }
    var closeFor by remember { mutableStateOf<String?>(null) }
    var actual by remember { mutableStateOf("0") }
    var note by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    if (vm.allowed(Res.FUND, Cap.CREATE)) AppCard {
        SectionTitle("فتح وردية", Icons.Default.PlayArrow)
        AppTextField(opening, { opening = it }, "الرصيد الافتتاحي", keyboardType = KeyboardType.Decimal)
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        PrimaryButton("فتح الوردية", {
            val e = vm.openShift(opening)
            if (e != null) msg = e else { msg = null; vm.showToast("تم فتح الوردية") }
        }, icon = Icons.Default.Add)
    }
    SectionTitle("الورديات", Icons.Default.ListAlt)
    val shifts = vm.shifts().filter { sh -> searchQuery.isBlank() || listOf(sh.openedBy, sh.note, sh.status.name).any { it.contains(searchQuery.trim(), true) } }.sortedByDescending { it.openedAt }
    DataSearchField(searchQuery, { searchQuery = it }, "ابحث باسم المسؤول أو حالة الوردية أو الملاحظة")
    if (shifts.isEmpty()) EmptyState("لا توجد ورديات.", Icons.Default.PlayArrow)
    shifts.forEach { sh ->
        AppCard {
            InfoRow("المسؤول", sh.openedBy)
            InfoRow("الافتتاحي / المتوقع / الفعلي", "${formatMoney(sh.openingBalance)} / ${formatMoney(sh.expectedBalance)} / ${formatMoney(sh.actualBalance)}")
            InfoRow("الفرق", formatMoney(sh.difference))
            StatusChip(if (sh.status == ShiftStatus.OPEN) "مفتوحة" else "مغلقة", if (sh.status == ShiftStatus.OPEN) Warning else Success)
            if (sh.status == ShiftStatus.OPEN && vm.allowed(Res.FUND, Cap.EDIT)) SecondaryButton("إغلاق ومطابقة", { closeFor = sh.id; actual = formatMoney(sh.expectedBalance); note = "" }, icon = Icons.Default.Check)
            if (sh.note.isNotBlank()) Text(sh.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (closeFor != null) AlertDialog(onDismissRequest = { closeFor = null }, title = { Text("إغلاق الوردية") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTextField(actual, { actual = it }, "الرصيد الفعلي", keyboardType = KeyboardType.Decimal)
            AppTextField(note, { note = it }, "سبب الفرق إن وجد")
        }
    }, confirmButton = {
        Button(onClick = { vm.showToast(vm.closeShift(closeFor!!, actual, note) ?: "تم الإغلاق"); closeFor = null }) { Text("اعتماد الإغلاق") }
    }, dismissButton = { TextButton(onClick = { closeFor = null }) { Text("إلغاء") } })
}

/* -------------------------------- التقارير --------------------------------- */
@Composable
private fun CollectionTab(vm: AppViewModel) {
    var msg by remember { mutableStateOf<String?>(null) }
    var soAmount by remember { mutableStateOf("") }
    var soPurpose by remember { mutableStateOf("") }
    var depositFor by remember { mutableStateOf<String?>(null) }
    var bankNotice by remember { mutableStateOf("") }
    var bankAttach by remember { mutableStateOf("") }
    var confirmAmount by remember { mutableStateOf("") }
    var pcCeiling by remember { mutableStateOf("") }
    var pcOpening by remember { mutableStateOf("") }
    var expenseFor by remember { mutableStateOf<String?>(null) }
    var expAmount by remember { mutableStateOf("") }
    var expDesc by remember { mutableStateOf("") }
    var expAttach by remember { mutableStateOf("") }
    var settleFor by remember { mutableStateOf<String?>(null) }
    var settleAmount by remember { mutableStateOf("") }
    var settleNote by remember { mutableStateOf("") }
    var meterVoucher by remember { mutableStateOf<String?>(null) }
    var meterBefore by remember { mutableStateOf("") }
    var meterAfter by remember { mutableStateOf("") }
    var showOrders by remember { mutableStateOf(false) }

    // كشف التحصيل اليومي — أرقام فعلية فقط
    AppCard {
        SectionTitle("كشف التحصيل اليومي", Icons.Default.Summarize)
        val d = vm.dailyCollection()
        InfoRow("إجمالي المحصّل اليوم", moneyWithCurrency(d.totalIncome, vm.currentWell?.currency ?: Currency.YER))
        InfoRow("عدد الحركات", d.lines.size.toString())
        d.lines.take(5).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        if (d.lines.isEmpty()) Text(d.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SectionTitle("سندات القبض (${vm.receipts().size})", Icons.Default.Receipt)
        vm.receipts().take(6).forEach { p ->
            InfoRow("${p.receiptNo.ifBlank { p.number }} · ${formatTime(p.createdAt)}", moneyWithCurrency(p.amount, p.currency))
            InfoRow("السند المرتبط", p.voucherId?.let { id -> vm.visibleVouchers().firstOrNull { it.id == id }?.number ?: id } ?: "عام")
        }
    }

    // أوامر التوريد والإيداع
    AppCard {
        SectionTitle("أوامر التوريد والإيداع", Icons.Default.AccountBalanceWallet)
        if (vm.buttonAllowed("إنشاء أمر توريد")) {
            AppTextField(soAmount, { soAmount = it }, "مبلغ أمر التوريد", keyboardType = KeyboardType.Decimal)
            AppTextField(soPurpose, { soPurpose = it }, "الغرض")
            PrimaryButton("إنشاء أمر توريد", {
                val e = vm.createBankSupplyOrder(soAmount, soPurpose)
                if (e != null) msg = e else { msg = null; soAmount = ""; soPurpose = ""; vm.showToast("أُنشئ أمر التوريد للمحصّل") }
            }, icon = Icons.Default.Send)
            Text("المحصّل وحده ينفّذ الإيداع الفعلي؛ لا يُنشأ الإيداع بمجرد إنشاء الأمر.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SecondaryButton(if (showOrders) "إخفاء أوامر التوريد" else "عرض أمر التوريد", { showOrders = !showOrders }, icon = Icons.Default.Visibility)
        if (showOrders) vm.supplyOrders().sortedByDescending { it.createdAt }.forEach { o ->
            AppCard {
                InfoRow(o.number, when (o.status) { "EXECUTED" -> "منفّذ"; "APPROVED" -> "معتمد"; else -> "بانتظار الاعتماد" })
                InfoRow("المبلغ / الغرض", "${formatMoney(o.amount)} · ${o.purpose}")
                InfoRow("أعدّه", "${o.createdByName} · ${formatTime(o.createdAt)}")
                InfoRow("اعتماد المدير", o.approvedByName.ifBlank { "-" })
                if (vm.buttonAllowed("اعتماد أمر التوريد") && o.approvedBy == null)
                    SecondaryButton("اعتماد أمر التوريد", { vm.showToast(vm.approveSupplyOrder(o.id) ?: "تم الاعتماد") }, icon = Icons.Default.Check)
                val dep = vm.state.value.deposits.firstOrNull { it.supplyOrderId == o.id }
                if (dep != null) {
                    InfoRow("إشعار البنك / المرفق", "${dep.bankNoticeNo} · ${dep.attachment}")
                    InfoRow("حالة المطابقة", if (dep.reconciled) "مطابق بواسطة ${dep.reconciledBy}" else "بانتظار المطابقة")
                    if (vm.buttonAllowed("عرض حالة المطابقة") && !dep.reconciled)
                        SecondaryButton("عرض حالة المطابقة", { vm.showToast(vm.reconcileDeposit(dep.id) ?: "تمت المطابقة") }, icon = Icons.Default.Check)
                }
                if (vm.buttonAllowed("تسجيل الإيداع الفعلي") && o.approvedBy != null && o.status != "EXECUTED")
                    PrimaryButton("تسجيل الإيداع الفعلي", {
                        depositFor = o.id; bankNotice = ""; bankAttach = ""; confirmAmount = formatMoney(o.amount)
                    }, icon = Icons.Default.Paid)
            }
        }
    }

    // العهدة النقدية
    AppCard {
        SectionTitle("العهدة النقدية", Icons.Default.AccountBalanceWallet)
        if (vm.buttonAllowed("إنشاء عهدة نقدية")) {
            AppTextField(pcCeiling, { pcCeiling = it }, "سقف العهدة", keyboardType = KeyboardType.Decimal)
            AppTextField(pcOpening, { pcOpening = it }, "الرصيد الافتتاحي", keyboardType = KeyboardType.Decimal)
            SecondaryButton("إنشاء عهدة نقدية", {
                val e = vm.createPettyCashFund(pcCeiling, pcOpening)
                if (e != null) msg = e else { msg = null; pcCeiling = ""; pcOpening = ""; vm.showToast("أُنشئت العهدة بانتظار التوقيعين") }
            }, icon = Icons.Default.Add)
        }
        vm.pettyCashFunds().forEach { f ->
            AppCard {
                InfoRow("العهدة", f.id)
                InfoRow("السقف / الافتتاحي / المتبقي", "${formatMoney(f.ceiling)} / ${formatMoney(f.opening)} / ${formatMoney(f.remaining)}")
                InfoRow("الحالة", if (f.status == "ACTIVE") "مفعّلة" else "بانتظار التوقيعين")
                InfoRow("توقيع المدير", f.managerApproval?.userName ?: "-")
                InfoRow("توقيع المحاسب", f.accountantApproval?.userName ?: "-")
                if (vm.buttonAllowed("اعتماد العهدة") && f.status != "ACTIVE")
                    SecondaryButton("اعتماد العهدة", { vm.showToast(vm.approvePettyCashFund(f.id) ?: "سُجّل التوقيع") }, icon = Icons.Default.Check)
                if (vm.buttonAllowed("تسجيل مصروف عهدة") && f.status == "ACTIVE")
                    SecondaryButton("طلب صرف عهدة", { expenseFor = f.id; expAmount = ""; expDesc = ""; expAttach = "" }, icon = Icons.Default.Paid)
                vm.pettyCashRequests().filter { it.fundId == f.id }.forEach { r ->
                    AppCard {
                        InfoRow("طلب صرف · ${formatTime(r.createdAt)}", formatMoney(r.amount))
                        InfoRow("الحالة", when (r.status) { "APPROVED" -> "معتمد بتوقيعين"; "EXECUTED" -> "منفّذ"; else -> "بانتظار التوقيعين" })
                        InfoRow("توقيع المدير / المحاسب", "${r.managerApproval?.userName ?: "-"} / ${r.accountantApproval?.userName ?: "-"}")
                        if (vm.buttonAllowed("اعتماد العهدة") && r.status == "PENDING")
                            SecondaryButton("توقيع طلب الصرف", { vm.showToast(vm.approvePettyCashRequest(r.id) ?: "سُجّل التوقيع") }, icon = Icons.Default.Check)
                        if (vm.buttonAllowed("تسجيل مصروف عهدة") && r.status == "APPROVED")
                            SecondaryButton("تنفيذ الصرف المعتمد", { vm.showToast(vm.executePettyCashRequest(r.id) ?: "نُفّذ الصرف") }, icon = Icons.Default.Paid)
                    }
                }
                if (vm.buttonAllowed("تسوية العهدة") && f.status == "ACTIVE")
                    SecondaryButton("تسوية العهدة", { settleFor = f.id; settleAmount = ""; settleNote = "" }, icon = Icons.Default.Refresh)
                SectionTitle("الحركات (${vm.pettyCashMovements(f.id).size})", Icons.Default.History)
                vm.pettyCashMovements(f.id).sortedByDescending { it.createdAt }.forEach { m ->
                    InfoRow("${if (m.kind == "EXPENSE") "مصروف" else "تسوية"} · ${formatTime(m.createdAt)}", formatMoney(m.amount))
                    InfoRow("البيان / المرفق", "${m.description} · ${m.attachment}")
                }
            }
        }
    }

    // قراءة العدادات عند التكليف
    if (vm.buttonAllowed("تسجيل قراءة العداد")) AppCard {
        SectionTitle("قراءة العدادات (عند التكليف)", Icons.Default.ListAlt)
        val assigned = vm.visibleVouchers().filter { it.assignedCollectorId == vm.session?.userId }
        DropdownPicker("السند المكلّف", assigned.map { it.id to it.number }, meterVoucher, { meterVoucher = it })
        AppTextField(meterBefore, { meterBefore = it }, "القراءة قبل")
        AppTextField(meterAfter, { meterAfter = it }, "القراءة بعد")
        PrimaryButton("تسجيل قراءة العداد", {
            val e = vm.recordMeterReading(meterVoucher ?: "", meterBefore, meterAfter)
            if (e != null) msg = e else { msg = null; meterBefore = ""; meterAfter = ""; vm.showToast("سُجّلت القراءة") }
        }, icon = Icons.Default.Check)
        vm.meterReadings().take(5).forEach { InfoRow("${it.before} → ${it.after}", formatTime(it.createdAt)) }
    }
    if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

    if (depositFor != null) {
        val o = vm.supplyOrders().firstOrNull { it.id == depositFor }
        AlertDialog(onDismissRequest = { depositFor = null }, title = { Text("تسجيل الإيداع الفعلي") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("أمر التوريد ${o?.number ?: "-"} · المبلغ ${o?.let { formatMoney(it.amount) } ?: "-"}")
                AppTextField(bankNotice, { bankNotice = it }, "رقم إشعار البنك")
                AppTextField(bankAttach, { bankAttach = it }, "صورة/مرفق إشعار البنك")
                AppTextField(confirmAmount, { confirmAmount = it }, "تأكيد المبلغ المودع", keyboardType = KeyboardType.Decimal)
            }
        }, confirmButton = {
            Button(onClick = { val e = vm.executeBankDeposit(depositFor!!, bankNotice, bankAttach, confirmAmount)
                if (e != null) msg = e else { depositFor = null; vm.showToast("سُجّل الإيداع مرة واحدة") } }) { Text("تأكيد الإيداع") }
        }, dismissButton = { TextButton(onClick = { depositFor = null }) { Text("إلغاء") } })
    }
    if (expenseFor != null) AlertDialog(onDismissRequest = { expenseFor = null }, title = { Text("طلب صرف من العهدة") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("يحتاج توقيع المسؤول المالي والمدير قبل التنفيذ؛ لا يُصرف المبلغ هنا.")
            AppTextField(expAmount, { expAmount = it }, "المبلغ", keyboardType = KeyboardType.Decimal)
            AppTextField(expDesc, { expDesc = it }, "البيان")
            AppTextField(expAttach, { expAttach = it }, "المرفق (إلزامي)")
        }
    }, confirmButton = {
        Button(onClick = { val e = vm.requestPettyCashExpense(expenseFor!!, expAmount, expDesc, expAttach)
            if (e != null) msg = e else { expenseFor = null; vm.showToast("أُنشئ الطلب بانتظار التوقيعين") } }) { Text("إرسال الطلب") }
    }, dismissButton = { TextButton(onClick = { expenseFor = null }) { Text("إلغاء") } })
    if (settleFor != null) AlertDialog(onDismissRequest = { settleFor = null }, title = { Text("تسوية العهدة") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTextField(settleAmount, { settleAmount = it }, "مبلغ التسوية", keyboardType = KeyboardType.Decimal)
            AppTextField(settleNote, { settleNote = it }, "ملاحظة")
        }
    }, confirmButton = {
        Button(onClick = { val e = vm.settlePettyCash(settleFor!!, settleAmount, settleNote)
            if (e != null) msg = e else { settleFor = null; vm.showToast("سُجّلت التسوية") } }) { Text("حفظ") }
    }, dismissButton = { TextButton(onClick = { settleFor = null }) { Text("إلغاء") } })
}

@Composable
private fun AccountingTab(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    var entryKind by remember { mutableStateOf("إيراد") }
    var entryAmount by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var entryDesc by remember { mutableStateOf("") }
    var entryAttach by remember { mutableStateOf("") }
    var invParty by remember { mutableStateOf("") }
    var invAmount by remember { mutableStateOf("") }
    var invDesc by remember { mutableStateOf("") }
    var supAmount by remember { mutableStateOf("") }
    var supSupplier by remember { mutableStateOf("") }
    var supItem by remember { mutableStateOf("") }
    var supQty by remember { mutableStateOf("1") }
    var supUnit by remember { mutableStateOf("قطعة") }
    var disAmount by remember { mutableStateOf("") }
    var disPurpose by remember { mutableStateOf("") }
    var recActual by remember { mutableStateOf("") }
    var recNote by remember { mutableStateOf("") }
    var attachFor by remember { mutableStateOf<String?>(null) }
    var attachText by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var showFund by remember { mutableStateOf(false) }
    var showStock by remember { mutableStateOf(false) }

    if (vm.allowed(Res.ACCOUNT_ENTRY, Cap.CREATE)) AppCard {
        SectionTitle("الدفاتر والسجلات المالية — إضافة قيد محاسبي", Icons.Default.ListAlt)
        ChipSelector(listOf("إيراد", "مصروف"), entryKind, { entryKind = it })
        AppTextField(entryAmount, { entryAmount = it }, "المبلغ", keyboardType = KeyboardType.Decimal)
        AppTextField(account, { account = it }, "الحساب")
        AppTextField(entryDesc, { entryDesc = it }, "البيان")
        AppTextField(entryAttach, { entryAttach = it }, "إرفاق مستند (رقم/وصف) — اختياري")
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        val label = if (entryKind == "إيراد") "تسجيل إيراد محاسبي" else "تسجيل مصروف محاسبي"
        if (vm.buttonAllowed(label)) PrimaryButton(label, {
            val e = vm.addAccountingEntry(entryKind, entryAmount, account, entryDesc, entryAttach)
            if (e != null) msg = e else { msg = null; entryAmount = ""; account = ""; entryDesc = ""; entryAttach = ""; vm.showToast("سُجّل القيد الدفتري") }
        }, icon = Icons.Default.Add)
        Text("القيود الدفترية لا تُغيّر رصيد الصندوق؛ القبض والصرف الفعليان للمحصّل.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SectionTitle("القيود المسجلة (${vm.accountingEntries().size})", Icons.Default.History)
        vm.accountingEntries().sortedByDescending { it.createdAt }.take(5).forEach { e ->
            AppCard { InfoRow("${e.kind} · ${e.account}", moneyWithCurrency(e.amount, e.currency)); InfoRow("الوقت", formatTime(e.createdAt)) }
        }
    }

    if (vm.buttonAllowed("إصدار فاتورة")) AppCard {
        SectionTitle("إصدار فاتورة", Icons.Default.Receipt)
        AppTextField(invParty, { invParty = it }, "الطرف")
        AppTextField(invAmount, { invAmount = it }, "المبلغ", keyboardType = KeyboardType.Decimal)
        AppTextField(invDesc, { invDesc = it }, "البيان")
        PrimaryButton("إصدار فاتورة", {
            val e = vm.issueInvoice(invParty, invAmount, invDesc)
            if (e != null) msg = e else { msg = null; invParty = ""; invAmount = ""; invDesc = ""; vm.showToast("صدرت الفاتورة") }
        }, icon = Icons.Default.Receipt)
        SectionTitle("الفواتير (${vm.invoices().size})", Icons.Default.ListAlt)
        vm.invoices().sortedByDescending { it.createdAt }.take(5).forEach { i ->
            InfoRow(i.number, "${i.partyName} · ${moneyWithCurrency(i.amount, i.currency)}")
        }
    }

    if (vm.buttonAllowed("إنشاء أمر توريد") || vm.buttonAllowed("إنشاء أمر صرف")) AppCard {
        SectionTitle("أوامر التوريد والصرف (تحتاج اعتماداً)", Icons.Default.ShoppingCart)
        if (vm.buttonAllowed("إنشاء أمر توريد")) {
            AppTextField(supAmount, { supAmount = it }, "مبلغ أمر التوريد", keyboardType = KeyboardType.Decimal)
            AppTextField(supSupplier, { supSupplier = it }, "المورد")
            AppTextField(supItem, { supItem = it }, "الصنف")
            AppTextField(supQty, { supQty = it }, "الكمية", keyboardType = KeyboardType.Number)
            AppTextField(supUnit, { supUnit = it }, "الوحدة")
            PrimaryButton("إنشاء أمر توريد", {
                val e = vm.createSupplyOrder(supAmount, supSupplier, supItem, supQty, supUnit)
                if (e != null) msg = e else { msg = null; supAmount = ""; supSupplier = ""; supItem = ""; supQty = "1"; vm.showToast("أُنشئ أمر التوريد بانتظار اعتماد المدير") }
            }, icon = Icons.Default.Send)
        }
        if (vm.buttonAllowed("إنشاء أمر صرف")) {
            AppTextField(disAmount, { disAmount = it }, "مبلغ أمر الصرف", keyboardType = KeyboardType.Decimal)
            AppTextField(disPurpose, { disPurpose = it }, "الغرض")
            PrimaryButton("إنشاء أمر صرف", {
                val e = vm.createDisbursementOrder(disAmount, disPurpose)
                if (e != null) msg = e else { msg = null; disAmount = ""; disPurpose = ""; vm.showToast("أُنشئ أمر الصرف بانتظار اعتماد المدير") }
            }, icon = Icons.Default.Send)
        }
        Text("إنشاء الأمر لا ينفّذ صرفاً نقدياً؛ يلزم اعتماد الطرف الآخر والتوقيع الثاني ثم تنفيذ المحصّل.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    SectionTitle("طلباتي بانتظار الاعتماد / طلبات المدير", Icons.Default.FactCheck)
    val own = vm.financialVouchers().filter { it.createdBy == vm.session?.userId && it.status == VoucherStatus.PENDING }
    val fromManager = vm.financialVouchers().filter { it.creatorRole == Role.MANAGER }
    if (vm.buttonAllowed("إرسال طلب اعتماد")) own.forEach { v ->
        AppCard {
            InfoRow(v.number, v.type.label())
            InfoRow("المعتمد المطلوب", vm.requiredApproverLabel(v))
            SecondaryButton("إرسال طلب اعتماد", { vm.showToast(vm.submitForApproval(v.id) ?: "أُرسل للاعتماد") }, icon = Icons.Default.Send)
        }
    }
    if (vm.buttonAllowed("اعتماد أو رفض طلب المدير")) fromManager.take(5).forEach { CrossVoucherCard(vm, it) }

    val waterAccountingDocs = vm.waterVouchers().sortedByDescending { it.createdAt }
    val waterCurrency = vm.currentWell?.currency ?: Currency.YER
    val totalWaterReceivable = waterAccountingDocs.filterNot { vm.isConsolidatedIncrease(it) }.sumOf { it.remaining }
    AppCard {
        SectionTitle("سندات المياه والزيادات المعتمدة (متابعة الحسابات — بلا قبض تلقائي)", Icons.Default.WaterDrop)
        InfoRow("عدد السندات المعتمدة", waterAccountingDocs.size.toString())
        InfoRow("إجمالي المتبقي غير المحصّل", moneyWithCurrency(totalWaterReceivable, waterCurrency))
        if (waterAccountingDocs.isEmpty()) {
            Text("لا توجد سندات مياه أو زيادات معتمدة في هذا البئر حالياً.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            waterAccountingDocs.take(8).forEach { wv ->
                val net = (wv.amount - wv.discount).coerceAtLeast(0L)
                AppCard {
                    InfoRow(wv.number, "${wv.type.label()} · ${wv.beneficiaryName}")
                    InfoRow("الكمية / الصافي", "${wv.requestedQty} ${wv.unit} · ${moneyWithCurrency(net, wv.currency)}")
                    if (vm.isConsolidatedIncrease(wv)) {
                        val baseNo = s.vouchers.firstOrNull { it.id == wv.linkedVoucherId }?.number ?: wv.linkedVoucherId ?: "-"
                        InfoRow("مرتبط ومُرحّل للأصل", baseNo)
                    } else {
                        InfoRow("المحصّل فعلياً / المتبقي", "${moneyWithCurrency(wv.paidAmount, wv.currency)} / ${moneyWithCurrency(wv.remaining, wv.currency)}")
                    }
                }
            }
        }
    }

    if (vm.buttonAllowed("مراجعة سند")) AppCard {
        SectionTitle("مراجعة السندات", Icons.Default.FactCheck)
        vm.financialVouchers().take(5).forEach { v ->
            AppCard {
                InfoRow(v.number, v.status.label())
                SecondaryButton("مراجعة سند", { vm.showToast(vm.reviewVoucher(v.id, "مراجعة محاسبية") ?: "سُجّلت المراجعة") }, icon = Icons.Default.Visibility)
                if (vm.buttonAllowed("إرفاق مستند")) SecondaryButton("إرفاق مستند", { attachFor = v.id; attachText = "" }, icon = Icons.Default.AttachFile)
            }
        }
    }

    if (vm.buttonAllowed("مطابقة رصيد")) AppCard {
        SectionTitle("مطابقة رصيد الصندوق", Icons.Default.AccountBalanceWallet)
        InfoRow("الرصيد المتوقع", moneyWithCurrency(vm.boxBalance(), vm.currentWell?.currency ?: Currency.YER))
        AppTextField(recActual, { recActual = it }, "الرصيد الفعلي", keyboardType = KeyboardType.Decimal)
        AppTextField(recNote, { recNote = it }, "ملاحظة الفرق")
        PrimaryButton("مطابقة رصيد", {
            val e = vm.reconcileFund(recActual, recNote)
            if (e != null) msg = e else { msg = null; recActual = ""; recNote = ""; vm.showToast("سُجّلت المطابقة") }
        }, icon = Icons.Default.Check)
    }

    if (vm.buttonAllowed("عرض حركة الصندوق")) AppCard {
        SectionTitle("عرض حركة الصندوق", Icons.Default.History)
        SecondaryButton(if (showFund) "إخفاء الحركات" else "عرض حركة الصندوق", { showFund = !showFund }, icon = Icons.Default.ListAlt)
        if (showFund) vm.fundMovements().take(10).forEach { p ->
            InfoRow("${p.kind.label()} · ${formatTime(p.createdAt)}", moneyWithCurrency(p.amount, p.currency))
        }
    }
    if (vm.buttonAllowed("عرض حركة المخزون")) AppCard {
        SectionTitle("عرض حركة المخزون", Icons.Default.Inventory)
        SecondaryButton(if (showStock) "إخفاء الحركات" else "عرض حركة المخزون", { showStock = !showStock }, icon = Icons.Default.ListAlt)
        if (showStock) vm.stockMovements().take(10).forEach { m ->
            InfoRow("${m.itemName} · ${formatTime(m.createdAt)}", "${if (m.qtyDelta > 0) "+" else ""}${m.qtyDelta} ${m.refType}")
        }
    }

    if (attachFor != null) AlertDialog(onDismissRequest = { attachFor = null },
        title = { Text("إرفاق مستند مالي") }, text = {
            AppTextField(attachText, { attachText = it }, "رقم/وصف المستند")
        }, confirmButton = {
            Button(onClick = { vm.showToast(vm.attachDocument(attachFor!!, attachText) ?: "أُرفق المستند"); attachFor = null }) { Text("حفظ") }
        }, dismissButton = { TextButton(onClick = { attachFor = null }) { Text("إلغاء") } })
}

@Composable
private fun ReportsTab(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    val sum = vm.summary()
    val currency = vm.currentWell?.currency ?: Currency.YER
    var period by remember { mutableStateOf(todayOnly(nowMillis())) }
    var selected by remember { mutableStateOf(StatementType.MONTHLY_REVENUE_EXPENSE) }
    var msg by remember { mutableStateOf<String?>(null) }
    val canViewFund = vm.allowed(Res.FUND, Cap.VIEW)
    if (canViewFund) {
        val approvedWaterDocs = vm.waterVouchers()
        val waterUncollected = approvedWaterDocs.filterNot { vm.isConsolidatedIncrease(it) }.sumOf { it.remaining }
        AppCard {
            SectionTitle("ملخص محسوب من السجلات الفعلية", Icons.Default.Summarize)
            InfoRow("السندات / المعلقة / المعتمدة", "${sum.vouchers} / ${sum.pending} / ${sum.approved}")
            InfoRow("سندات المياه والزيادات المعتمدة", approvedWaterDocs.size.toString())
            InfoRow("مستحقات مياه غير محصّلة", moneyWithCurrency(waterUncollected, currency))
            InfoRow("إجمالي التحصيل", moneyWithCurrency(sum.income, currency))
            InfoRow("المصروفات والمشتريات المدفوعة", moneyWithCurrency(sum.expenses, currency))
            InfoRow("رصيد الصندوق", moneyWithCurrency(vm.boxBalance(), currency))
            InfoRow("القيود الدفترية / الفواتير / الكشوف", "${vm.accountingEntries().size} / ${vm.invoices().size} / ${vm.statements().size}")
        }
    } else {
        AppCard {
            SectionTitle("ملخص المخزون (بدون بيانات مالية)", Icons.Default.Inventory)
            InfoRow("أصناف المخزون", vm.inventoryItems().size.toString())
            InfoRow("حركات المخزون", vm.stockMovements().size.toString())
            InfoRow("سندات المشتريات", vm.visibleVouchers().count { it.type == VoucherType.PURCHASE }.toString())
        }
    }
    if (canViewFund) AppCard {
        SectionTitle("النماذج والكشوف المالية (دليل التدريب)", Icons.Default.ListAlt)
        AppTextField(period, { period = it }, "الفترة (YYYY-MM-DD أو YYYY-MM أو YYYY)")
        DropdownPicker("نوع الكشف", StatementType.entries.map { it to it.label() }, selected, { selected = it })
        val data = vm.reportData(selected, period)
        if (!data.available) {
            StatusChip("غير متوفر", Warning)
            Text(data.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            InfoRow("الإيرادات / المصروفات / الفائض أو العجز",
                "${formatMoney(data.totalIncome)} / ${formatMoney(data.totalExpense)} / ${formatMoney(data.surplus)}")
            InfoRow("عدد السطور المحسوبة", data.lines.size.toString())
            data.lines.take(8).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (data.lines.size > 8) Text("… و${data.lines.size - 8} سطراً آخر", style = MaterialTheme.typography.bodySmall)
            if (data.note.isNotBlank()) Text(data.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        if (vm.buttonAllowed("إعداد كشف مالي")) PrimaryButton("إعداد كشف مالي", {
            val e = vm.prepareStatement(selected, period)
            if (e != null) msg = e else { msg = null; vm.showToast("حُفظ الكشف المحسوب") }
        }, icon = Icons.Default.Summarize)
        if (vm.allowed(Res.REPORT, Cap.EXPORT)) SecondaryButton("تصدير تقرير", {
            vm.showToast(vm.exportReport(selected.label()) ?: "تعذر التصدير")
        }, icon = Icons.Default.Summarize)
        if (vm.allowed(Res.REPORT, Cap.PRINT)) SecondaryButton("طباعة تقرير", {
            vm.showToast(vm.printReport(selected.label()) ?: "تعذرت الطباعة")
        }, icon = Icons.Default.Print)
        Text("كل الأرقام محسوبة من القيود والسجلات الفعلية؛ لا تُعرض أرقام وهمية ولا تقارير شكلية.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (canViewFund) AppCard {
        SectionTitle("الكشوف المحفوظة (${vm.statements().size})", Icons.Default.History)
        if (vm.statements().isEmpty()) EmptyState("لم يُعد أي كشف بعد.", Icons.Default.Summarize)
        vm.statements().sortedByDescending { it.generatedAt }.take(10).forEach { st ->
            AppCard {
                InfoRow(st.type.label(), st.period)
                InfoRow("الفائض / العجز", moneyWithCurrency(st.surplus, currency))
                InfoRow("أعدّه / الوقت", "${st.generatedByName} · ${formatTime(st.generatedAt)}")
                st.lines.take(4).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

