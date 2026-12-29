package com.agon.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.ui.theme.Success
import com.agon.app.ui.theme.Warning
import com.agon.app.viewmodel.AppViewModel
import kotlinx.coroutines.launch

/* ================================ السندات ================================= */
@Composable
fun VouchersScreen(vm: AppViewModel, onNavigate: (String) -> Unit) {
    val s by vm.state.collectAsState()
    var type by remember { mutableStateOf(VoucherType.WATER) }
    var beneficiaryId by remember { mutableStateOf<String?>(null) }
    var beneficiaryName by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf("1") }
    var discount by remember { mutableStateOf("0") }
    var method by remember { mutableStateOf(PaymentMethod.CASH) }
    var qty by remember { mutableStateOf("1") }
    var notes by remember { mutableStateOf("") }
    var classification by remember { mutableStateOf(VoucherClassification.ALL) }
    var msg by remember { mutableStateOf<String?>(null) }
    var assignFor by remember { mutableStateOf<String?>(null) }
    var operatorId by remember { mutableStateOf<String?>(null) }
    var modifyFor by remember { mutableStateOf<String?>(null) }
    var modAmount by remember { mutableStateOf("") }
    var modNotes by remember { mutableStateOf("") }
    var rejectFor by remember { mutableStateOf<String?>(null) }
    var rejectReason by remember { mutableStateOf("") }
    var receiptFor by remember { mutableStateOf<String?>(null) }
    var receiptAmount by remember { mutableStateOf("") }
    var receiptNo by remember { mutableStateOf("") }
    var collectorFor by remember { mutableStateOf<String?>(null) }
    var collectorId by remember { mutableStateOf<String?>(null) }
    var showCreateForm by remember { mutableStateOf(false) }
    val well = vm.currentWell
    val bens = vm.beneficiaries()
    val list = vm.classifyVisibleVouchers(classification).sortedByDescending { it.createdAt }
    val invSummary = remember(s, classification) { vm.voucherInventorySummary() }
    var linkedBaseId by remember { mutableStateOf<String?>(null) }
    val approvedWaterVouchers = vm.waterVouchers().filter {
        it.type == VoucherType.WATER &&
            it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
    }
    FormScreen("سندات المياه والسندات", "إنشاء سند المياه واعتماده من أمين الصندوق مباشرة — والتحصيل مستقل عن الاعتماد") {
        if (vm.canCreateWaterVoucher()) {
            PrimaryButton("إضافة سند", { showCreateForm = true }, icon = Icons.Default.Add)
            if (showCreateForm) AppCard {
            SectionTitle("إضافة سند مياه واعتماده", Icons.Default.Add)
            Text("نوع السند", style = MaterialTheme.typography.labelLarge)
            ChipSelector(waterVoucherTypes.map { it.label() }, type.label(), { label ->
                type = waterVoucherTypes.first { it.label() == label }
                if (type != VoucherType.INCREASE) linkedBaseId = null
            })
            if (type == VoucherType.INCREASE && approvedWaterVouchers.isNotEmpty()) {
                val baseOptions: List<Pair<String?, String>> = listOf(null to "سند زيادة مستقل") +
                    approvedWaterVouchers.map { it.id to "${it.number} · ${it.beneficiaryName}" }
                DropdownPicker("ربط بسند مياه معتمد (اختياري)", baseOptions, linkedBaseId, { bid ->
                    linkedBaseId = bid
                    val base = approvedWaterVouchers.firstOrNull { it.id == bid }
                    if (base != null) {
                        beneficiaryId = base.beneficiaryId
                        beneficiaryName = base.beneficiaryName
                    }
                })
            }
            val benOptions: List<Pair<String?, String>> = listOf(null to "إدخال اسم يدوي") + bens.map { it.id to it.name }
            DropdownPicker("اختيار مستفيد مسجل (اختياري)", benOptions, beneficiaryId, { id ->
                beneficiaryId = id
                if (id != null) beneficiaryName = bens.firstOrNull { it.id == id }?.name ?: ""
            })
            AppTextField(beneficiaryName, { beneficiaryName = it; beneficiaryId = null }, "اسم المستفيد", icon = Icons.Default.Person)
            InfoRow("طريقة البيع المعتمدة", well?.saleMethod?.label() ?: "-")
            InfoRow("وحدة الكمية / السعر", "${well?.unitName ?: "-"} · ${formatMoney(well?.pricePerUnit ?: 0L)} ${well?.currency?.code() ?: ""}")
            InfoRow("نوع التشغيل", well?.energy?.label() ?: "-")
            AppTextField(qty, { qty = it }, "الكمية المطلوبة", icon = Icons.Default.Inventory, keyboardType = KeyboardType.Number)
            if (well?.saleMethod != SaleMethod.QUANTITY) {
                AppTextField(duration, { duration = it }, "المدة / الوحدات الزمنية", icon = Icons.Default.Timer, keyboardType = KeyboardType.Number)
            }
            AppTextField(discount, { discount = it }, "الخصم (اختياري)", icon = Icons.Default.MoneyOff, keyboardType = KeyboardType.Decimal)
            val qtyInt = qty.toIntOrNull() ?: 0
            val durInt = duration.toIntOrNull() ?: 1
            val autoTotal = vm.calculateWaterVoucherTotal(well, qtyInt, durInt)
            val discVal = parseMoney(discount)
            val netTotal = (autoTotal - discVal).coerceAtLeast(0L)
            Text("شرط الدفع (لا يُسجّل قبض عند الاعتماد)", style = MaterialTheme.typography.labelLarge)
            ChipSelector(PaymentMethod.entries.map { it.label() }, method.label(), { label -> method = PaymentMethod.entries.first { it.label() == label } })
            AppTextField(notes, { notes = it }, "ملاحظات", maxLines = 3, singleLine = false)
            AppCard {
                SectionTitle("ملخص الحساب والاعتماد التلقائي", Icons.Default.Lock)
                InfoRow("البئر", "${well?.name ?: "-"} (${well?.code ?: "-"})")
                InfoRow("الحساب التلقائي", "${qtyInt.coerceAtLeast(0)} × ${formatMoney(well?.pricePerUnit ?: 0L)} = ${moneyWithCurrency(autoTotal, well?.currency ?: Currency.YER)}")
                InfoRow("الصافي المستحق", moneyWithCurrency(netTotal, well?.currency ?: Currency.YER))
                InfoRow("الاعتماد", "فوري من أمين الصندوق عند الحفظ (بلا تحصيل نقدي تلقائي)")
            }
            if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            PrimaryButton("حفظ واعتماد السند", {
                val res = vm.createAndApproveWaterVoucher(type, beneficiaryId, beneficiaryName, method, qty, duration, discount, notes, linkedBaseId)
                res.onSuccess { v ->
                    msg = null; beneficiaryName = ""; beneficiaryId = null; linkedBaseId = null; qty = "1"; duration = "1"; discount = "0"; notes = ""; showCreateForm = false
                    vm.showToast("تم حفظ واعتماد السند ${v.number} وإطلاقه تلقائياً للتشغيل والتوزيع والحسابات")
                }.onFailure { err ->
                    msg = err.message ?: "تعذّر حفظ واعتماد السند"
                }
            }, icon = Icons.Default.Check)
            SecondaryButton("إلغاء الإضافة", { showCreateForm = false; msg = null }, icon = Icons.Default.Close)
            }
        } else if (vm.role == Role.MANAGER) {
            AppCard {
                SectionTitle("متابعة سندات المياه", Icons.Default.FactCheck)
                Text("إنشاء سندات المياه واعتمادها من اختصاص أمين الصندوق من هذه الصفحة دون اشتراط اعتماد المدير. يمكنك الاطلاع على السندات ومتابعة الضخ والتنفيذ وإسناد المشغّلين.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            AppCard {
                SectionTitle("نطاق عرضك", Icons.Default.Lock)
                Text("تُعرض لك السندات المسموح بها لدورك فقط.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AppCard {
            SectionTitle("تصنيف وجرد السندات", Icons.Default.FilterList)
            ChipSelector(
                VoucherClassification.entries.map { it.label },
                classification.label,
                { lbl -> classification = VoucherClassification.entries.first { it.label == lbl } }
            )
            if (classification == VoucherClassification.INVENTORY_BREAKDOWN) {
                val c = well?.currency ?: Currency.YER
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                InfoRow("الإجمالي / المعتمدة", "${invSummary.totalCount} / ${invSummary.approvedCount}")
                InfoRow("مسددة بالكامل / جزئياً / آجلة", "${invSummary.fullyPaidCount} / ${invSummary.partiallyPaidCount} / ${invSummary.deferredUnpaidCount}")
                InfoRow("القبض / الزيادات / الصرف / المشتريات", "${invSummary.receiptVoucherCount} / ${invSummary.increaseCount} / ${invSummary.disbursementCount} / ${invSummary.purchaseCount}")
                InfoRow("صافي سندات المياه (دون ازدواج الزيادات)", moneyWithCurrency(invSummary.waterNetTotal, c))
                InfoRow("المحصّل الفعلي / المتبقي", "${moneyWithCurrency(invSummary.waterPaidTotal, c)} / ${moneyWithCurrency(invSummary.waterRemainingTotal, c)}")
                InfoRow("إجمالي الصرف / المشتريات", "${moneyWithCurrency(invSummary.disbursementTotal, c)} / ${moneyWithCurrency(invSummary.purchaseTotal, c)}")
            }
        }
        SectionTitle("السندات (${list.size})", Icons.Default.Receipt)
        if (list.isEmpty()) EmptyState("لا توجد سندات في نطاق صلاحيتك.", Icons.Default.Receipt)
        list.forEach { v ->
            AppCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(v.number, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    StatusChip(v.status.label(), when (v.status) {
                        VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED -> Success
                        VoucherStatus.PENDING -> Warning
                        else -> MaterialTheme.colorScheme.error
                    })
                }
                InfoRow("النوع / التصنيف", "${v.type.label()} · ${if (v.type.category() == VoucherCategory.WATER_SALE) "بيع مياه" else "مالي / إداري"}")
                InfoRow("المنشئ / دوره", "${v.createdByName} · ${v.creatorRole?.label() ?: "-"}")
                InfoRow("المعتمد المطلوب", vm.requiredApproverLabel(v))
                InfoRow("المدير المسؤول", v.managerName.ifBlank { "-" })
                InfoRow("المستفيد / الطرف", v.beneficiaryName.ifBlank { v.supplierName })
                InfoRow("المعتمد", v.approverName.ifBlank { v.approvedBy.ifBlank { "-" } })
                InfoRow("مسؤول التشغيل", v.assignedOperatorName.ifBlank { "-" })
                InfoRow("مسؤول التحصيل", v.assignedCollectorName.ifBlank { "-" })
                val linkedPayments = s.payments.filter { it.voucherId == v.id && it.wellId == v.wellId }.sortedByDescending { it.createdAt }
                val linkedSessions = s.pumpingSessions.filter { it.voucherId == v.id && it.wellId == v.wellId }.sortedByDescending { it.createdAt }
                val linkedDeliveries = s.deliveries.filter { it.voucherId == v.id && it.wellId == v.wellId }.sortedByDescending { it.deliveredAt }
                InfoRow("حركات السداد", "${linkedPayments.size} · آخر حركة: ${linkedPayments.firstOrNull()?.let { formatTime(it.createdAt) } ?: "-"}")
                InfoRow("جلسات الضخ", "${linkedSessions.size} · آخر مشغّل: ${linkedSessions.firstOrNull()?.operatorName ?: "-"}")
                InfoRow("دفعات التسليم", "${linkedDeliveries.size} · آخر موزّع: ${linkedDeliveries.firstOrNull()?.responsible ?: "-"}")
                if (v.type == VoucherType.INCREASE && v.linkedVoucherId != null) {
                    val baseNum = s.vouchers.firstOrNull { it.id == v.linkedVoucherId }?.number ?: v.linkedVoucherId
                    InfoRow("مرتبط بالسند الأصلي", baseNum)
                }
                val incs = vm.linkedIncreasesFor(v.id)
                if (incs.isNotEmpty()) {
                    InfoRow("زيادات مرتبطة مدمجة", incs.joinToString("، ") { "${it.number} (+${it.requestedQty})" })
                }
                InfoRow("المبلغ / المقبوض / المتبقي", "${formatMoney(v.amount)} / ${formatMoney(v.paidAmount)} / ${formatMoney(v.remaining)}")
                if (v.type.category() == VoucherCategory.WATER_SALE) {
                    val vSessions = s.pumpingSessions.filter { it.voucherId == v.id && it.wellId == v.wellId }
                    val pumpStatus = v.pumpingWorkStatus(
                        hasRunningSession = vSessions.any { it.status == "RUNNING" },
                        hasPausedSession = vSessions.any { it.status == "PAUSED" }
                    )
                    InfoRow("حالة الضخ / التوزيع", "$pumpStatus · ${v.deliveryWorkStatus()}")
                }
                InfoRow("الضخ المنفذ / المتبقي", "${v.pumpedQty} / ${v.pumpRemaining} ${v.unit}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.selectVoucher(v.id); onNavigate(Routes.VOUCHER_DETAIL) }, modifier = Modifier.weight(1f)) { Text("التفاصيل") }
                    if (vm.canApproveVoucher(v)) Button(onClick = { vm.showToast(vm.approveVoucher(v.id) ?: "تم الاعتماد والتنفيذ") }, modifier = Modifier.weight(1f)) { Text(vm.approvalLabel(v)) }
                }
                if (vm.buttonAllowed("تسجيل قبض") && v.type.category() == VoucherCategory.WATER_SALE &&
                    v.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
                    !vm.isConsolidatedIncrease(v) && v.remaining > 0)
                    SecondaryButton("تسجيل قبض", { receiptFor = v.id; receiptAmount = formatMoney(v.remaining); receiptNo = "" }, icon = Icons.Default.Paid)
                if (vm.buttonAllowed("تكليف المحصّل بقراءة العدادات") && v.type.category() == VoucherCategory.WATER_SALE && v.status == VoucherStatus.APPROVED)
                    SecondaryButton("تكليف بقراءة العدادات", { collectorFor = v.id; collectorId = null }, icon = Icons.Default.Engineering)
                if (vm.canRejectVoucher(v) && v.type.category() == VoucherCategory.WATER_SALE)
                    SecondaryButton("رفض سند المياه مع السبب", { rejectFor = v.id; rejectReason = "" }, icon = Icons.Default.Cancel)
                if (vm.allowed(Res.TASK, Cap.ASSIGN) && v.type.category() == VoucherCategory.WATER_SALE && v.status == VoucherStatus.APPROVED)
                    SecondaryButton("إسناد مشغّل للتنفيذ", { assignFor = v.id; operatorId = null }, icon = Icons.Default.Engineering)
                if (vm.allowed(Res.WATER_VOUCHER, Cap.EDIT) && v.type.category() == VoucherCategory.WATER_SALE && v.status == VoucherStatus.PENDING) {
                    SecondaryButton("تعديل / إلغاء السند", { modifyFor = v.id; modAmount = formatMoney(v.amount); modNotes = v.notes }, icon = Icons.Default.Edit)
                }
            }
        }
    }
    if (receiptFor != null) AlertDialog(onDismissRequest = { receiptFor = null }, title = { Text("تسجيل قبض فعلي") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("يُسجّل المبلغ المستلم فعلياً فقط، ويرتبط بالسند والمستفيد، ويُحدّث المتبقي والصندوق.")
            AppTextField(receiptAmount, { receiptAmount = it }, "المبلغ المستلم", keyboardType = KeyboardType.Decimal)
            AppTextField(receiptNo, { receiptNo = it }, "رقم سند القبض / الإيصال")
        }
    }, confirmButton = {
        Button(onClick = { val e = vm.recordReceipt(receiptFor, null, receiptAmount, receiptNo)
            if (e != null) msg = e else { receiptFor = null; vm.showToast("سُجّل القبض وحدّث المتبقي والصندوق") } }) { Text("تأكيد القبض") }
    }, dismissButton = { TextButton(onClick = { receiptFor = null }) { Text("إلغاء") } })
    if (collectorFor != null) AlertDialog(onDismissRequest = { collectorFor = null },
        title = { Text("تكليف بقراءة العدادات") }, text = {
            DropdownPicker("المحصّل", vm.collectors(), collectorId, { collectorId = it })
        }, confirmButton = {
            Button(onClick = { vm.showToast(vm.assignCollector(collectorFor!!, collectorId ?: "") ?: "تم التكليف"); collectorFor = null }) { Text("تكليف") }
        }, dismissButton = { TextButton(onClick = { collectorFor = null }) { Text("إلغاء") } })
    if (rejectFor != null) AlertDialog(onDismissRequest = { rejectFor = null }, title = { Text("رفض السند") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("سبب الرفض إلزامي ويُسجّل في سجل التدقيق.")
            AppTextField(rejectReason, { rejectReason = it }, "سبب الرفض", maxLines = 3, singleLine = false)
        }
    }, confirmButton = {
        Button(onClick = { vm.showToast(vm.rejectVoucher(rejectFor!!, rejectReason) ?: "تم الرفض وتسجيل السبب"); rejectFor = null }) { Text("تأكيد الرفض") }
    }, dismissButton = { TextButton(onClick = { rejectFor = null }) { Text("إلغاء") } })
    if (assignFor != null) AlertDialog(onDismissRequest = { assignFor = null }, title = { Text("إسناد مشغّل") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DropdownPicker("المشغّل", vm.operators(), operatorId, { operatorId = it })
            Text("اختياري لتخصيص مشغّل محدد — السند المعتمد متاح تلقائياً للتشغيل والتوزيع دون اشتراط الإسناد.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = {
        Button(onClick = { vm.showToast(vm.assignOperator(assignFor!!, operatorId ?: "") ?: "تم الإسناد"); assignFor = null }) { Text("إسناد") }
    }, dismissButton = { TextButton(onClick = { assignFor = null }) { Text("إلغاء") } })
    if (modifyFor != null) AlertDialog(onDismissRequest = { modifyFor = null }, title = { Text("تعديل أو إلغاء السند") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTextField(modAmount, { modAmount = it }, "المبلغ الجديد", keyboardType = KeyboardType.Decimal)
            AppTextField(modNotes, { modNotes = it }, "ملاحظات")
        }
    }, confirmButton = {
        Button(onClick = { vm.showToast(vm.modifyVoucher(modifyFor!!, modAmount, modNotes) ?: "تم التعديل"); modifyFor = null }) { Text("حفظ التعديل") }
    }, dismissButton = {
        TextButton(onClick = { vm.showToast(vm.cancelVoucher(modifyFor!!, "إلغاء السند المعلق") ?: "تم الإلغاء"); modifyFor = null }) { Text("إلغاء السند") }
    })
}

/* ============================ تفاصيل السند ================================ */
@Composable
fun VoucherDetailScreen(vm: AppViewModel, onBack: () -> Unit, onNavigate: (String) -> Unit = {}) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val id = vm.selectedVoucherId.collectAsState().value
    val v = id?.let { vm.voucher(it) }
    var payAmount by remember { mutableStateOf("") }
    var payReceiptNo by remember { mutableStateOf("") }
    var showPay by remember { mutableStateOf(false) }
    var showIncrease by remember { mutableStateOf(false) }
    var incQty by remember { mutableStateOf("1") }
    var incMethod by remember { mutableStateOf(PaymentMethod.CASH) }
    var incReason by remember { mutableStateOf("") }
    var showReject by remember { mutableStateOf(false) }
    var rejectText by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }

    var showPrintPreview by remember { mutableStateOf(false) }
    var selectedPaper by remember(s.settings.preferredPaperSize) { mutableStateOf(s.settings.preferredPaperSize) }
    var thermalMode by remember(s.settings.thermalPrintEnabled) { mutableStateOf(s.settings.thermalPrintEnabled) }
    var showBtDialog by remember { mutableStateOf(false) }
    var btPrinters by remember { mutableStateOf<List<BtPrinterDevice>>(emptyList()) }
    var btStatus by remember { mutableStateOf<String?>(null) }
    var btPrinting by remember { mutableStateOf(false) }

    val btPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            VoucherDocumentManager.listPairedPrinters(context)
                .onSuccess { btPrinters = it; btStatus = null; showBtDialog = true }
                .onFailure { btStatus = it.message; showBtDialog = true }
        } else {
            vm.showToast("صلاحية Bluetooth مطلوبة للبحث عن الطابعات المقترنة")
        }
    }

    FormScreen("تفاصيل السند", v?.number ?: "اختر سندًا من قائمة السندات") {
        if (v == null) { EmptyState("لم يتم تحديد سند.", Icons.Default.Receipt); PrimaryButton("العودة للسندات", onBack); return@FormScreen }
        AppCard {
            SectionTitle("بيانات السند الأساسية", Icons.Default.Receipt)
            InfoRow("رقم السند", v.number)
            InfoRow("النوع", v.type.label())
            InfoRow("المؤسسة / البئر", "${s.organizations.firstOrNull { it.id == v.orgId }?.name ?: "-"} · ${v.wellName} (${v.wellCode})")
            InfoRow("المدير الثابت", v.managerName)
            InfoRow("المستفيد", v.beneficiaryName)
            InfoRow("التاريخ والوقت", formatTime(v.createdAt))
            InfoRow("المنشئ", v.createdByName)
            StatusChip(v.status.label(), if (v.status == VoucherStatus.APPROVED || v.status == VoucherStatus.EXECUTED || v.status == VoucherStatus.CLOSED) Success else Warning)
        }
        AppCard {
            SectionTitle("التسعير والكمية", Icons.Default.Paid)
            InfoRow("نوع الطاقة", v.energy.label())
            InfoRow("طريقة البيع", v.saleMethod.label())
            InfoRow("الكمية المطلوبة", "${v.requestedQty} ${v.unit}")
            InfoRow("السعر المحفوظ وقت السند", "${formatMoney(v.priceSnapshot)} ${v.currency.code()}")
            InfoRow("الإجمالي", moneyWithCurrency(v.amount, v.currency))
            InfoRow("الخصم", moneyWithCurrency(v.discount, v.currency))
            InfoRow("المدفوع فعلياً", moneyWithCurrency(v.paidAmount, v.currency))
            InfoRow("المتبقي", moneyWithCurrency(v.remaining, v.currency))
            InfoRow("شرط الدفع", v.paymentMethod.label())
            InfoRow("العملة", v.currency.code())
            if (v.notes.isNotBlank()) InfoRow("ملاحظات", v.notes)
        }

        if (v.type.category() == VoucherCategory.WATER_SALE &&
            v.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
            (vm.allowed(Res.WATER_VOUCHER, Cap.EXPORT, v.wellId) || vm.allowed(Res.WATER_VOUCHER, Cap.PRINT, v.wellId))
        ) {
            val docData = remember(v, s.settings, selectedPaper, thermalMode) {
                VoucherDocumentData.from(s, v, selectedPaper, thermalMode)
            }
            val qrBitmap = remember(docData.verificationPayload) {
                QrMatrix.encode(docData.verificationPayload).toBitmap(220, 2).asImageBitmap()
            }
            AppCard {
                SectionTitle("مشاركة وطباعة السند المعتمد", Icons.Default.Print)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(qrBitmap, contentDescription = "رمز التحقق QR", modifier = Modifier.size(92.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("رمز التحقق للسند", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(v.number, style = MaterialTheme.typography.bodySmall)
                        Text("يشمل المستند اسم المؤسسة، البئر، المستفيد، التسعير، المعتمد، ورمز QR بتخطيط عربي RTL.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("مشاركة PDF", {
                        runCatching {
                            val file = VoucherDocumentManager.createVoucherPdf(context, docData)
                            VoucherDocumentManager.shareFile(context, file, "application/pdf", "مشاركة سند مياه PDF")
                            vm.auditVoucherDocumentAction(v.id, "مشاركة السند PDF")
                        }.onFailure { vm.showToast(it.message ?: "تعذرت مشاركة PDF") }
                    }, modifier = Modifier.weight(1f), icon = Icons.Default.Share)
                    SecondaryButton("حفظ PDF", {
                        runCatching {
                            val file = VoucherDocumentManager.createVoucherPdf(context, docData)
                            VoucherDocumentManager.savePdfToDevice(context, file, "voucher_${v.number}.pdf")
                                .onSuccess { path ->
                                    vm.auditVoucherDocumentAction(v.id, "حفظ السند PDF")
                                    vm.showToast("تم حفظ PDF في: $path")
                                }
                                .onFailure { vm.showToast(it.message ?: "تعذر الحفظ") }
                        }.onFailure { vm.showToast(it.message ?: "تعذر إنشاء PDF") }
                    }, modifier = Modifier.weight(1f), icon = Icons.Default.Download)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("مشاركة كصورة", {
                        runCatching {
                            val img = VoucherDocumentManager.createVoucherImageFile(context, docData)
                            VoucherDocumentManager.shareFile(context, img, "image/png", "مشاركة صورة السند")
                            vm.auditVoucherDocumentAction(v.id, "مشاركة السند كصورة")
                        }.onFailure { vm.showToast(it.message ?: "تعذرت مشاركة الصورة") }
                    }, modifier = Modifier.weight(1f), icon = Icons.Default.Image)
                    SecondaryButton("نسخ رقم السند", {
                        clipboard.setText(AnnotatedString(v.number))
                        vm.showToast("تم نسخ رقم السند: ${v.number}")
                    }, modifier = Modifier.weight(1f), icon = Icons.Default.ContentCopy)
                }
                PrimaryButton("معاينة قبل الطباعة والطباعة", { showPrintPreview = true }, icon = Icons.Default.Print)
            }
        }

        AppCard {
            SectionTitle("الاعتماد", Icons.Default.FactCheck)
            InfoRow("الحالة", v.status.label())
            InfoRow("اعتمد بواسطة", v.approvedBy.ifBlank { "-" })
            InfoRow("وقت الاعتماد", if (v.approvedAt > 0) formatTime(v.approvedAt) else "-")
            InfoRow("المعتمد المطلوب", vm.requiredApproverLabel(v))
            InfoRow("المعتمد الفعلي", v.approverName.ifBlank { "-" })
            InfoRow("التوقيع الثاني", v.coApproverName.ifBlank { "-" })
            InfoRow("المرفقات", if (v.attachments.isEmpty()) "لا توجد مرفقات" else v.attachments.joinToString("، "))
            InfoRow("حالة التنفيذ", "${v.status.label()} · ${v.executionId ?: "لم يُنفّذ"}")
            if (v.rejectReason.isNotBlank()) InfoRow("سبب الرفض", v.rejectReason)
            if (vm.canApproveVoucher(v)) PrimaryButton(vm.approvalLabel(v), { vm.showToast(vm.approveVoucher(v.id) ?: "تم الاعتماد والتنفيذ") }, icon = Icons.Default.Check)
            if (vm.canRejectVoucher(v)) SecondaryButton("رفض الطلب مع السبب", { rejectText = ""; showReject = true }, icon = Icons.Default.Cancel)
            if (v.status == VoucherStatus.PENDING && vm.allowed(Res.WATER_VOUCHER, Cap.ARCHIVE)) SecondaryButton("إلغاء السند", { vm.showToast(vm.cancelVoucher(v.id, "إلغاء السند المعلق") ?: "تم الإلغاء") }, icon = Icons.Default.Cancel)
        }
        if (v.type.category() == VoucherCategory.WATER_SALE &&
            v.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
        ) {
            val baseVoucher = v.linkedVoucherId?.let { bid -> s.vouchers.firstOrNull { it.id == bid } }
            val linkedIncreases = s.vouchers.filter { it.linkedVoucherId == v.id }
            AppCard {
                SectionTitle("حماية السند المعتمد والعمليات المستقلة", Icons.Default.Lock)
                Text("يُمنع التعديل المباشر على السند المعتمد. عند اعتماد سند زيادة مرتبط بسند أصلي تُحدّث كميات السند الأصلي وأرصدته تلقائياً وتنعكس في التشغيل والتوزيع والحسابات.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (baseVoucher != null) {
                    InfoRow("مرتبط بالسند الأصلي", "${baseVoucher.number} · ${baseVoucher.beneficiaryName}")
                    InfoRow("إجمالي السند الأصلي بعد التحديث", "${baseVoucher.requestedQty} ${baseVoucher.unit} · متبقي ${moneyWithCurrency(baseVoucher.remaining, baseVoucher.currency)}")
                }
                if (linkedIncreases.isNotEmpty()) {
                    InfoRow("سندات الزيادة المرتبطة", linkedIncreases.joinToString("، ") { "${it.number} (+${it.requestedQty})" })
                }
                if (vm.canCreateWaterVoucher() && !vm.isConsolidatedIncrease(v)) {
                    SecondaryButton("إصدار سند زيادة موثق", {
                        incQty = "1"; incMethod = v.paymentMethod; incReason = ""; showIncrease = true
                    }, icon = Icons.Default.Add)
                }
            }
        }
        AppCard {
            SectionTitle("التحصيل والدفعات المرتبطة بالسند", Icons.Default.Paid)
            val ps = vm.paymentsForVoucher(v.id)
            if (ps.isEmpty()) Text("لا توجد دفعات مقبوضة بعد — اعتماد السند مستقل عن القبض الفعلي.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ps.forEach { p ->
                InfoRow("${p.kind.label()} · ${formatTime(p.createdAt)}", moneyWithCurrency(p.amount, p.currency))
                InfoRow("رقم الإيصال / المستلم", "${p.receiptNo.ifBlank { p.number }} · ${p.createdByName}")
            }
            if (vm.isConsolidatedIncrease(v)) {
                Text("تم ترحيل قيمة سند الزيادة إلى السند الأصلي — يتم التحصيل وسند القبض من السند الأصلي منعاً للازدواج.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (vm.allowed(Res.FUND, Cap.COLLECT) &&
                v.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
                v.remaining > 0
            ) {
                PrimaryButton("تسجيل سند قبض للمتبقي", {
                    payAmount = formatMoney(v.remaining)
                    payReceiptNo = "${v.number}-R${ps.size + 1}"
                    showPay = true
                }, icon = Icons.Default.Paid)
            } else if (v.remaining == 0L) {
                StatusChip("السند مسدد بالكامل", Success)
            }
            if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        AppCard {
            SectionTitle("الضخ المرتبط بكمية السند", Icons.Default.WaterDrop)
            InfoRow("المطلوب / المنفذ / المتبقي", "${v.requestedQty} / ${v.pumpedQty} / ${v.pumpRemaining} ${v.unit}")
            InfoRow("الجلسات المسجلة", vm.pumpingSessions(v.id).size.toString())
            if (v.pumpingLocked) StatusChip("كمية الضخ نفدت — العملية مكتملة ولا يمكن التحكم بها", Success)
            vm.pumpingSessions(v.id).forEach { ps ->
                InfoRow("جلسة ${ps.seq} · ${ps.qty} ${v.unit} · ${ps.statusLabelAr()}", formatTime(ps.createdAt))
            }
            if (vm.allowed(Res.PUMPING, Cap.EXECUTE, v.wellId) &&
                v.type.category() == VoucherCategory.WATER_SALE &&
                v.status == VoucherStatus.APPROVED &&
                !vm.isConsolidatedIncrease(v) &&
                !v.pumpingLocked && v.pumpRemaining > 0
            ) {
                PrimaryButton(
                    "الضخ",
                    { vm.selectPumpingVoucher(v.id); onNavigate(Routes.PUMPING) },
                    modifier = Modifier.testTag("btn_detail_pump_${v.id}"),
                    icon = Icons.Default.WaterDrop
                )
            }
        }
        AppCard {
            SectionTitle("التوزيع والتسليم", Icons.Default.LocalShipping)
            InfoRow("المسلّم / المتبقي للتسليم", "${v.deliveredQty} / ${(v.pumpedQty - v.deliveredQty).coerceAtLeast(0)} ${v.unit}")
            vm.deliveries(v.id).forEach { d -> InfoRow(d.number, "${d.qty} ${v.unit} · ${d.responsible}") }
        }
        AppCard {
            SectionTitle("سجل تدقيق السند", Icons.Default.History)
            InfoRow("النوع", v.type.label())
            InfoRow("المنشئ / الدور", "${v.createdByName} · ${v.creatorRole?.label() ?: "-"}")
            InfoRow("وقت الإنشاء", formatTime(v.createdAt))
            InfoRow("المعتمد / الدور", "${v.approverName.ifBlank { "-" }} · ${v.approverRole?.label() ?: "-"}")
            InfoRow("وقت الاعتماد", if (v.approvedAt > 0) formatTime(v.approvedAt) else "-")
            InfoRow("حالة السند", v.status.label())
            InfoRow("قيمة الأثر المالي", moneyWithCurrency(v.effectAmount, v.currency))
            InfoRow("معرّف التنفيذ", v.executionId ?: "-")
            v.auditTrail.forEach { a ->
                InfoRow("${a.action.label()} · ${formatTime(a.at)}", "${a.actorName} · ${formatMoney(a.effectAmount)}")
                if (a.detail.isNotBlank()) Text(a.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        PrimaryButton("العودة إلى السندات", onBack, icon = Icons.Default.ArrowForward)
    }

    if (showPrintPreview && v != null) {
        val previewDoc = remember(v, selectedPaper, thermalMode) {
            VoucherDocumentData.from(s, v, selectedPaper, thermalMode)
        }
        val previewBmp = remember(previewDoc) {
            VoucherDocumentManager.renderPreviewBitmap(previewDoc, 680).asImageBitmap()
        }
        AlertDialog(
            onDismissRequest = { showPrintPreview = false },
            title = { Text("معاينة السند قبل الطباعة") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DropdownPicker("حجم الورق", PaperSize.entries.map { it to it.label() }, selectedPaper, {
                        selectedPaper = it
                        thermalMode = it != PaperSize.A4
                    })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("وضع الطباعة الحرارية", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = thermalMode, onCheckedChange = { thermalMode = it })
                    }
                    Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.medium) {
                        Image(previewBmp, contentDescription = "معاينة السند", modifier = Modifier.fillMaxWidth().padding(4.dp), contentScale = ContentScale.FillWidth)
                    }
                    PrimaryButton("طباعة عبر خدمة أندرويد", {
                        VoucherDocumentManager.printViaAndroid(context, previewDoc)
                            .onSuccess {
                                vm.auditVoucherDocumentAction(v.id, "طباعة السند (Android Print)")
                                showPrintPreview = false
                            }
                            .onFailure { vm.showToast(it.message ?: "تعذرت الطباعة") }
                    }, icon = Icons.Default.Print)
                    SecondaryButton("طباعة عبر طابعة Bluetooth", {
                        val savedAddr = s.settings.pairedPrinterAddress
                        if (savedAddr.isNotBlank() && VoucherDocumentManager.hasBluetoothPermission(context)) {
                            btPrinting = true
                            scope.launch {
                                val res = VoucherDocumentManager.printViaBluetooth(context, savedAddr, previewDoc)
                                btPrinting = false
                                res.onSuccess { msgOk ->
                                    vm.auditVoucherDocumentAction(v.id, "طباعة Bluetooth: $savedAddr")
                                    vm.showToast(msgOk)
                                    showPrintPreview = false
                                }.onFailure { err ->
                                    btStatus = err.message
                                    VoucherDocumentManager.listPairedPrinters(context)
                                        .onSuccess { btPrinters = it }
                                    showBtDialog = true
                                }
                            }
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                        ) {
                            btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            VoucherDocumentManager.listPairedPrinters(context)
                                .onSuccess { btPrinters = it; btStatus = null; showBtDialog = true }
                                .onFailure { btStatus = it.message; showBtDialog = true }
                        }
                    }, enabled = !btPrinting, icon = Icons.Default.Bluetooth)
                }
            },
            confirmButton = { TextButton(onClick = { showPrintPreview = false }) { Text("إغلاق") } }
        )
    }

    if (showBtDialog && v != null) {
        val btDoc = remember(v, selectedPaper) {
            VoucherDocumentData.from(s, v, if (selectedPaper == PaperSize.A4) PaperSize.THERMAL_80MM else selectedPaper, true)
        }
        AlertDialog(
            onDismissRequest = { showBtDialog = false },
            title = { Text("اختيار طابعة Bluetooth متوافقة") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (btStatus != null) Text(btStatus ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (btPrinters.isEmpty()) {
                        Text("لا توجد طابعات مقترنة متوفرة. أقرن الطابعة من إعدادات البلوتوث وتحقق من دعمها لبروتوكول ESC/POS (SPP).", style = MaterialTheme.typography.bodySmall)
                    } else {
                        btPrinters.forEach { dev ->
                            AppCard {
                                InfoRow(dev.name, dev.address)
                                StatusChip(dev.compatibilityReason, if (dev.compatible) Success else MaterialTheme.colorScheme.error)
                                if (dev.compatible) {
                                    Button(enabled = !btPrinting, onClick = {
                                        btPrinting = true
                                        scope.launch {
                                            val res = VoucherDocumentManager.printViaBluetooth(context, dev.address, btDoc)
                                            btPrinting = false
                                            res.onSuccess { ok ->
                                                vm.updatePrintSettings(selectedPaper, true, dev.name, dev.address)
                                                vm.auditVoucherDocumentAction(v.id, "طباعة Bluetooth (${dev.name})")
                                                vm.showToast(ok)
                                                showBtDialog = false
                                                showPrintPreview = false
                                            }.onFailure { err ->
                                                btStatus = err.message ?: "فشلت الطباعة على هذه الطابعة"
                                            }
                                        }
                                    }) { Text(if (btPrinting) "جاري الإرسال..." else "طباعة على هذه الطابعة") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBtDialog = false }) { Text("إغلاق") } }
        )
    }

    if (showReject && v != null) AlertDialog(onDismissRequest = { showReject = false },
        title = { Text("رفض الطلب") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("سبب الرفض إلزامي ويُسجّل في سجل التدقيق وسجل السند.")
                AppTextField(rejectText, { rejectText = it }, "سبب الرفض", maxLines = 3, singleLine = false)
            }
        }, confirmButton = {
            Button(onClick = { val e = vm.rejectVoucher(v.id, rejectText); if (e != null) msg = e else { showReject = false; vm.showToast("تم الرفض وتسجيل السبب") } }) { Text("تأكيد الرفض") }
        }, dismissButton = { TextButton(onClick = { showReject = false }) { Text("إلغاء") } })
    if (showPay && v != null) AlertDialog(
        onDismissRequest = { showPay = false }, title = { Text("تسجيل سند قبض فعلي") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("المتبقي: ${moneyWithCurrency(v.remaining, v.currency)} — القبض مستقل عن الاعتماد ويُسجّل المبلغ المستلم فعلياً فقط.")
                AppTextField(payAmount, { payAmount = it }, "المبلغ المستلم", keyboardType = KeyboardType.Decimal)
                AppTextField(payReceiptNo, { payReceiptNo = it }, "رقم سند القبض")
            }
        },
        confirmButton = {
            Button(onClick = {
                val e = vm.recordReceipt(v.id, v.beneficiaryId, payAmount, payReceiptNo.ifBlank { "${v.number}-R${vm.paymentsForVoucher(v.id).size + 1}" })
                if (e != null) msg = e else { msg = null; showPay = false; vm.showToast("تم تسجيل سند القبض وتحديث المتبقي") }
            }) { Text("تأكيد القبض") }
        },
        dismissButton = { TextButton(onClick = { showPay = false }) { Text("إلغاء") } }
    )
    if (showIncrease && v != null) AlertDialog(
        onDismissRequest = { showIncrease = false },
        title = { Text("إصدار سند زيادة موثق") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("يُنشئ سند زيادة مستقل ومعتمد مرتبط بـ ${v.number} دون تعديل السند الأصلي.", style = MaterialTheme.typography.bodySmall)
                AppTextField(incQty, { incQty = it }, "الكمية الإضافية (${v.unit})", keyboardType = KeyboardType.Number)
                ChipSelector(PaymentMethod.entries.map { it.label() }, incMethod.label(), { l -> incMethod = PaymentMethod.entries.first { it.label() == l } })
                AppTextField(incReason, { incReason = it }, "سبب الزيادة الموثقة", maxLines = 2, singleLine = false)
            }
        },
        confirmButton = {
            Button(onClick = {
                val res = vm.createAndApproveIncreaseVoucher(v.id, incQty, "1", incMethod, incReason)
                res.onSuccess { created ->
                    msg = null; showIncrease = false
                    vm.showToast("صدر سند الزيادة الموثق ${created.number}")
                }.onFailure { err ->
                    msg = err.message ?: "تعذّر إصدار سند الزيادة"
                }
            }) { Text("إصدار واعتماد") }
        },
        dismissButton = { TextButton(onClick = { showIncrease = false }) { Text("إلغاء") } }
    )
}

/* ============================ الضخ والتشغيل =============================== */
@Composable
fun PumpingScreen(vm: AppViewModel, onNavigate: (String) -> Unit) {
    val s by vm.state.collectAsState()
    val well = vm.currentWell
    val energy = well?.energy ?: EnergyType.DIESEL
    var voucherId by remember { mutableStateOf<String?>(null) }
    var qty by remember { mutableStateOf("") }
    var meterBefore by remember { mutableStateOf("") }
    var meterAfter by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var stopReason by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf("") }
    var fuel by remember { mutableStateOf("") }
    var kwh by remember { mutableStateOf("") }
    var solar by remember { mutableStateOf("") }
    var generatorHours by remember { mutableStateOf("") }
    var energySource by remember { mutableStateOf(energy.label()) }
    var msg by remember { mutableStateOf<String?>(null) }
    var showStartPumpForm by remember { mutableStateOf(false) }
    var faultText by remember { mutableStateOf("") }
    var showFault by remember { mutableStateOf(false) }
    var showMaintenance by remember { mutableStateOf(false) }
    var eqName by remember { mutableStateOf("") }
    var eqStatus by remember { mutableStateOf("تعمل") }
    var eqNote by remember { mutableStateOf("") }
    var remainingFor by remember { mutableStateOf<String?>(null) }
    var remainingNote by remember { mutableStateOf("") }
    val pumpable = vm.pumpableVouchers()
    val running = vm.runningSessions()
    val locked = vm.visibleVouchers().filter { it.pumpingLocked }
    val preselectedVoucherId by vm.selectedPumpingVoucherId.collectAsState()

    LaunchedEffect(preselectedVoucherId, pumpable) {
        val candidate = preselectedVoucherId?.takeIf { id -> pumpable.any { it.id == id } }
        if (candidate != null && voucherId != candidate) {
            voucherId = candidate
            val target = vm.voucher(candidate)
            if (target != null) qty = target.pumpRemaining.toString()
        }
    }

    FormScreen("الضخ والتشغيل", "نوع تشغيل البئر: ${energy.label()} — السندات المعتمدة تظهر مباشرة للتنفيذ على دفعات حتى الصفر") {
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

        AppCard {
            SectionTitle("السندات الجاهزة للضخ (${pumpable.size})", Icons.Default.Assignment)
            if (pumpable.isEmpty()) EmptyState("لا توجد سندات معتمدة جاهزة للضخ حالياً.", Icons.Default.Assignment)
            pumpable.forEach { v ->
                AppCard {
                    InfoRow(v.number, v.beneficiaryName)
                    val vSessions = vm.pumpingSessions(v.id)
                    val pStateLabel = when {
                        v.pumpingLocked || v.pumpRemaining == 0 -> "مكتمل"
                        vSessions.any { it.status == "RUNNING" } -> "قيد التنفيذ"
                        vSessions.any { it.status == "PAUSED" } -> "متوقف مؤقتاً"
                        v.pumpedQty > 0 -> "قيد التنفيذ (جزئي)"
                        else -> "انتظار"
                    }
                    InfoRow("مرحلة الضخ", pStateLabel)
                    InfoRow("المطلوب / المنفذ / المتبقي", "${v.requestedQty} / ${v.pumpedQty} / ${v.pumpRemaining} ${v.unit}")
                    InfoRow("المسلّم / المتاح للتسليم", "${v.deliveredQty} / ${(v.pumpedQty - v.deliveredQty).coerceAtLeast(0)} ${v.unit}")
                    val incs = vm.linkedIncreasesFor(v.id)
                    if (incs.isNotEmpty()) {
                        InfoRow("زيادات مدمجة", incs.joinToString("، ") { "${it.number} (+${it.requestedQty})" })
                    }
                    InfoRow("جلسات الضخ المسجلة", vSessions.size.toString())
                    if (vm.buttonAllowed("اختيار للضخ")) SecondaryButton("اختيار للضخ", {
                        voucherId = v.id
                        vm.selectPumpingVoucher(v.id)
                        qty = v.pumpRemaining.toString()
                        vm.showToast("تم اختيار ${v.number} — المتبقي ${v.pumpRemaining} ${v.unit}")
                    }, modifier = Modifier.testTag("btn_select_pump_${v.id}"), icon = Icons.Default.PlayArrow)
                    if (vm.buttonAllowed("عرض السند المرتبط")) SecondaryButton("عرض السند المرتبط", {
                        vm.selectVoucher(v.id); onNavigate(Routes.VOUCHER_DETAIL)
                    }, icon = Icons.Default.Receipt)
                    if (vm.canNavigate(Routes.DELIVERY) && v.pumpedQty > v.deliveredQty) {
                        SecondaryButton("التوزيع والتسليم (${v.pumpedQty - v.deliveredQty} ${v.unit})", {
                            onNavigate(Routes.DELIVERY)
                        }, icon = Icons.Default.LocalShipping)
                    }
                    if (vm.buttonAllowed("تسجيل الكمية المتبقية") && v.pumpRemaining > 0)
                        SecondaryButton("تسجيل الكمية المتبقية", { remainingFor = v.id; remainingNote = "" }, icon = Icons.Default.Inventory)
                }
            }
        }

        if (vm.buttonAllowed("بدء عملية الضخ") && running.isEmpty()) {
            PrimaryButton("إضافة / بدء عملية ضخ", { showStartPumpForm = true }, icon = Icons.Default.PlayArrow)
            if (showStartPumpForm) AppCard {
            SectionTitle("بدء عملية الضخ", Icons.Default.PlayArrow)
            DropdownPicker("السند المعتمد الجاهز للضخ", pumpable.map { it.id to "${it.number} · ${it.beneficiaryName} · متبقي ${it.pumpRemaining} ${it.unit}" }, voucherId, {
                voucherId = it
                vm.selectPumpingVoucher(it)
            })
            val selected = voucherId?.let { vm.voucher(it) }
            if (selected != null) {
                InfoRow("حالة الضخ الحالية", selected.pumpingWorkStatus(false, false))
                InfoRow("المطلوب / المنفذ / المتبقي", "${selected.requestedQty} / ${selected.pumpedQty} / ${selected.pumpRemaining} ${selected.unit}")
                LaunchedEffect(selected.id) { if (qty.isBlank()) qty = selected.pumpRemaining.toString() }
            }
            if (vm.buttonAllowed("تسجيل قراءة عداد التشغيل")) AppTextField(meterBefore, { meterBefore = it }, "تسجيل قراءة العداد قبل", icon = Icons.Default.ListAlt)
            if (energy == EnergyType.HYBRID) DropdownPicker("مصدر الطاقة المستخدم",
                listOf("شمسي", "ديزل / مولد", "كهرباء عمومية").map { it to it }, energySource, { energySource = it })
            PrimaryButton("بدء عملية الضخ", {
                val e = vm.startPumping(voucherId ?: "", meterBefore, energySource)
                if (e != null) msg = e else { msg = null; showStartPumpForm = false; vm.showToast("بدأت عملية الضخ — سجّل الكمية عند الإيقاف") }
            }, modifier = Modifier.testTag("btn_start_pumping"), icon = Icons.Default.PlayArrow, enabled = voucherId != null)
            Text("لا يبدأ الضخ قبل اعتماد السند، ويمكن إيقاف الجلسة واستئناف دفعات إضافية حتى نفاذ الكمية.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton("إلغاء الإضافة", { showStartPumpForm = false; msg = null }, icon = Icons.Default.Close)
            }
        }

        if (running.isNotEmpty() && vm.buttonAllowed("إيقاف العملية")) AppCard {
            val session = running.first()
            val v = vm.voucher(session.voucherId)
            val isPaused = session.status == "PAUSED"
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SectionTitle("إدارة جلسة الضخ الجارية", Icons.Default.Pause)
                StatusChip(session.statusLabelAr(), if (isPaused) Warning else Success)
            }
            InfoRow("الجلسة / السند", "${session.seq} · ${v?.number ?: "-"}")
            InfoRow("المنفّذ", "${session.operatorName} (${session.operatorRole?.label() ?: "-"})")
            InfoRow("وقت بدء الضخ", formatTime(session.startTime))
            if (session.pausedAt > 0L) InfoRow("وقت الإيقاف المؤقت", formatTime(session.pausedAt))
            if (session.resumedAt > 0L) InfoRow("وقت استئناف الضخ", formatTime(session.resumedAt))
            InfoRow("المطلوب / المنفذ سابقاً / المتبقي", "${v?.requestedQty ?: 0} / ${v?.pumpedQty ?: 0} / ${v?.pumpRemaining ?: 0} ${v?.unit ?: ""}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isPaused) {
                    SecondaryButton("إيقاف مؤقت للضخ", {
                        val e = vm.pausePumping(session.id, stopReason.ifBlank { "إيقاف مؤقت للضخ" })
                        if (e != null) msg = e else { msg = null; vm.showToast("تم إيقاف الجلسة مؤقتاً") }
                    }, modifier = Modifier.weight(1f).testTag("btn_pause_pumping"), icon = Icons.Default.Pause)
                } else {
                    PrimaryButton("استئناف الضخ", {
                        val e = vm.resumePumping(session.id)
                        if (e != null) msg = e else { msg = null; vm.showToast("تم استئناف الضخ") }
                    }, modifier = Modifier.weight(1f).testTag("btn_resume_pumping"), icon = Icons.Default.PlayArrow)
                }
            }
            AppTextField(qty, { qty = it }, "تسجيل الكمية المضخوخة فعلياً", modifier = Modifier.testTag("input_pump_qty"), icon = Icons.Default.Inventory, keyboardType = KeyboardType.Number)
            val enteredQty = qty.toIntOrNull()
            if (v != null && enteredQty != null) {
                val nextRemaining = v.pumpRemaining - enteredQty
                if (enteredQty <= 0 || nextRemaining < 0) {
                    Text(
                        "تحذير: الكمية المدخلة تتجاوز المتبقي (${v.pumpRemaining} ${v.unit}) أو غير صالحة.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    InfoRow("الكمية المتبقية بعد الحفظ", "$nextRemaining ${v.unit}")
                }
            }
            AppTextField(meterAfter, { meterAfter = it }, "تسجيل قراءة العداد بعد", icon = Icons.Default.ListAlt)
            if (vm.buttonAllowed("تسجيل سبب التوقف")) AppTextField(stopReason, { stopReason = it }, "تسجيل سبب التوقف")
            if (vm.buttonAllowed("تسجيل ساعات التشغيل")) AppTextField(duration, { duration = it }, "تسجيل ساعات التشغيل (بالدقائق)", keyboardType = KeyboardType.Number)
            if (vm.buttonAllowed("تسجيل استهلاك الوقود أو الطاقة")) {
                when (energy) {
                    EnergyType.SOLAR -> AppTextField(solar, { solar = it }, "قراءة الألواح / الإشعاع الشمسي")
                    EnergyType.DIESEL -> {
                        AppTextField(fuel, { fuel = it }, "استهلاك الوقود (لتر)", keyboardType = KeyboardType.Decimal)
                        AppTextField(generatorHours, { generatorHours = it }, "ساعات عمل المولد", keyboardType = KeyboardType.Number)
                    }
                    EnergyType.GRID -> AppTextField(kwh, { kwh = it }, "استهلاك الكهرباء (kWh)", keyboardType = KeyboardType.Decimal)
                    EnergyType.HYBRID -> {
                        AppTextField(solar, { solar = it }, "قراءة الألواح / الإشعاع الشمسي")
                        AppTextField(fuel, { fuel = it }, "استهلاك الوقود (لتر)", keyboardType = KeyboardType.Decimal)
                        AppTextField(kwh, { kwh = it }, "استهلاك الكهرباء (kWh)", keyboardType = KeyboardType.Decimal)
                        AppTextField(generatorHours, { generatorHours = it }, "ساعات عمل المولد", keyboardType = KeyboardType.Number)
                    }
                }
            }
            AppTextField(note, { note = it }, "ملاحظات التشغيل", maxLines = 2, singleLine = false)
            PrimaryButton("إيقاف العملية وحفظ الجلسة", {
                val e = vm.completePumping(session.id, qty, meterAfter, duration, fuel, kwh, solar,
                    generatorHours, stopReason, note)
                if (e != null) msg = e else {
                    msg = null; qty = ""; meterBefore = ""; meterAfter = ""; note = ""; stopReason = ""
                    duration = ""; fuel = ""; kwh = ""; solar = ""; generatorHours = ""
                    vm.showToast("سُجّلت الكمية المنفذة والمتبقية والقراءات")
                }
            }, modifier = Modifier.testTag("btn_complete_pumping"), icon = Icons.Default.Check)
        }

        // مسار الجلسة الواحدة (بدء + إنهاء في خطوة واحدة) للتوافق مع التشغيل السريع
        if (running.isEmpty() && vm.buttonAllowed("تسجيل الكمية المضخوخة") && pumpable.isNotEmpty()) AppCard {
            SectionTitle("تسجيل جلسة ضخ كاملة", Icons.Default.WaterDrop)
            DropdownPicker("السند", pumpable.map { it.id to "${it.number} · متبقي ${it.pumpRemaining}" }, voucherId, { voucherId = it })
            AppTextField(qty, { qty = it }, "الكمية المنفذة", keyboardType = KeyboardType.Number)
            AppTextField(meterBefore, { meterBefore = it }, "قراءة العداد قبل")
            AppTextField(meterAfter, { meterAfter = it }, "قراءة العداد بعد")
            when (energy) {
                EnergyType.SOLAR -> AppTextField(solar, { solar = it }, "قراءة الألواح / الإشعاع")
                EnergyType.DIESEL -> AppTextField(fuel, { fuel = it }, "استهلاك الوقود (لتر)", keyboardType = KeyboardType.Decimal)
                EnergyType.GRID -> AppTextField(kwh, { kwh = it }, "استهلاك الكهرباء (kWh)", keyboardType = KeyboardType.Decimal)
                EnergyType.HYBRID -> DropdownPicker("مصدر الطاقة", listOf("شمسي", "ديزل / مولد", "كهرباء عمومية").map { it to it }, energySource, { energySource = it })
            }
            AppTextField(duration, { duration = it }, "ساعات التشغيل (بالدقائق)", keyboardType = KeyboardType.Number)
            AppTextField(stopReason, { stopReason = it }, "سبب التوقف / ملاحظات")
            PrimaryButton("تسجيل الكمية المضخوخة", {
                val e = vm.addPumpingSession(voucherId ?: "", qty, meterBefore, meterAfter, note,
                    duration, fuel, kwh, solar, generatorHours, energySource, stopReason)
                if (e != null) msg = e else {
                    msg = null; qty = ""; meterBefore = ""; meterAfter = ""; note = ""; stopReason = ""
                    vm.showToast("سُجّلت الجلسة وارتبطت بالسند")
                }
            }, icon = Icons.Default.Check, enabled = voucherId != null)
            Text("الكمية المتبقية لا تُعتبر منفذة، ولا يُغلق السند عند الضخ الجزئي، ولا يمكن تجاوز المتبقي دون تصحيح موثق.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        AppCard {
            SectionTitle("حالة المعدات والأعطال والصيانة", Icons.Default.Build)
            if (vm.buttonAllowed("تسجيل حالة المعدات")) {
                AppTextField(eqName, { eqName = it }, "اسم المعدة / المضخة / المحرك")
                ChipSelector(listOf("تعمل", "تحت الصيانة", "معطلة"), eqStatus, { eqStatus = it })
                AppTextField(eqNote, { eqNote = it }, "ملاحظة الحالة")
                SecondaryButton("تسجيل حالة المعدات", {
                    val e = vm.setEquipmentStatus(eqName, eqStatus, eqNote)
                    if (e != null) msg = e else { msg = null; eqName = ""; eqNote = ""; vm.showToast("سُجّلت الحالة") }
                }, icon = Icons.Default.Build)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.buttonAllowed("الإبلاغ عن عطل")) Button(onClick = { faultText = ""; showFault = true }, modifier = Modifier.weight(1f)) { Text("الإبلاغ عن عطل") }
                if (vm.buttonAllowed("طلب صيانة")) Button(onClick = { faultText = ""; showMaintenance = true }, modifier = Modifier.weight(1f)) { Text("طلب صيانة") }
            }
            vm.equipmentStatuses().sortedByDescending { it.createdAt }.take(5).forEach { InfoRow(it.name, "${it.status} · ${formatTime(it.createdAt)}") }
            vm.maintenanceRecords().sortedByDescending { it.createdAt }.take(5).forEach { InfoRow(it.kind, it.description) }
        }

        AppCard {
            SectionTitle("سجل التشغيل والقراءات (${s.pumpingSessions.count { it.wellId == vm.wellId }})", Icons.Default.History)
            s.pumpingSessions.filter { it.wellId == vm.wellId }.sortedByDescending { it.createdAt }.take(12).forEach { ps ->
                val v = s.vouchers.firstOrNull { it.id == ps.voucherId }
                AppCard {
                    InfoRow("جلسة ${ps.seq} · ${v?.number ?: "-"}", "${ps.qty} ${v?.unit ?: ""} · ${ps.statusLabelAr()}")
                    InfoRow("القراءة قبل / بعد", "${ps.meterBefore.ifBlank { "-" }} / ${ps.meterAfter.ifBlank { "-" }}")
                    InfoRow("المصدر / ساعات التشغيل", "${ps.energy.label()} · ${ps.durationMinutes} دقيقة")
                    if (ps.energy == EnergyType.DIESEL || ps.energy == EnergyType.HYBRID) InfoRow("الوقود / ساعات المولد", "${formatMoney(ps.fuelLiters)} لتر · ${ps.generatorHours}")
                    if (ps.energy == EnergyType.GRID || ps.energy == EnergyType.HYBRID) InfoRow("الكهرباء", "${formatMoney(ps.energyKwh)} kWh")
                    if (ps.energy == EnergyType.SOLAR || ps.energy == EnergyType.HYBRID) InfoRow("قراءة الألواح", ps.solarReading.ifBlank { "-" })
                    InfoRow("المنفّذ / الدور", "${ps.operatorName} · ${ps.operatorRole?.label() ?: "-"}")
                    InfoRow("البدء / الانتهاء", "${formatTime(ps.startTime)} / ${if (ps.endTime > 0L) formatTime(ps.endTime) else "-"}")
                    if (ps.pausedAt > 0L || ps.resumedAt > 0L) {
                        InfoRow("توقف مؤقت / استئناف", "${if (ps.pausedAt > 0L) formatTime(ps.pausedAt) else "-"} / ${if (ps.resumedAt > 0L) formatTime(ps.resumedAt) else "-"}")
                    }
                    if (ps.stopReason.isNotBlank()) InfoRow("سبب التوقف", ps.stopReason)
                    if (ps.note.isNotBlank()) InfoRow("ملاحظات", ps.note)
                }
            }
        }

        AppCard {
            SectionTitle("تقارير التشغيل والإشعارات الفنية", Icons.Default.Summarize)
            if (vm.buttonAllowed("إرسال تقرير التشغيل")) PrimaryButton("إرسال تقرير التشغيل", {
                val e = vm.submitOperationReport(todayOnly(nowMillis()))
                if (e != null) msg = e else vm.showToast("أُرسل تقرير التشغيل المحسوب من الجلسات")
            }, icon = Icons.Default.Send)
            vm.operationReports().sortedByDescending { it.createdAt }.take(3).forEach { r ->
                InfoRow(r.period, "${r.sessions} جلسة · ${r.totalQty} وحدة · ${r.totalMinutes} دقيقة")
            }
            val techNotes = vm.notifications().take(4)
            techNotes.forEach { n -> InfoRow(n.title, n.body) }
            SecondaryButton("مركز الإشعارات", { onNavigate(Routes.NOTIFICATIONS) }, icon = Icons.Default.Notifications)
        }

        SectionTitle("عمليات ضخ مقفلة (${locked.size})", Icons.Default.Lock)
        locked.forEach { v ->
            AppCard { InfoRow(v.number, "منفذ ${v.pumpedQty} / ${v.requestedQty}"); StatusChip("معتمدة — لا يمكن التحكم بها", Success) }
        }
    }

    if (showFault) AlertDialog(onDismissRequest = { showFault = false }, title = { Text("الإبلاغ عن عطل") }, text = {
        AppTextField(faultText, { faultText = it }, "وصف العطل", maxLines = 3, singleLine = false)
    }, confirmButton = {
        Button(onClick = { val e = vm.reportFault(faultText); if (e != null) msg = e else { showFault = false; vm.showToast("سُجّل البلاغ") } }) { Text("إرسال") }
    }, dismissButton = { TextButton(onClick = { showFault = false }) { Text("إلغاء") } })
    if (showMaintenance) AlertDialog(onDismissRequest = { showMaintenance = false }, title = { Text("طلب صيانة") }, text = {
        AppTextField(faultText, { faultText = it }, "وصف طلب الصيانة", maxLines = 3, singleLine = false)
    }, confirmButton = {
        Button(onClick = { val e = vm.requestMaintenance(faultText); if (e != null) msg = e else { showMaintenance = false; vm.showToast("سُجّل الطلب") } }) { Text("إرسال") }
    }, dismissButton = { TextButton(onClick = { showMaintenance = false }) { Text("إلغاء") } })
    if (remainingFor != null) AlertDialog(onDismissRequest = { remainingFor = null }, title = { Text("تسجيل الكمية المتبقية") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val v = vm.voucher(remainingFor!!)
            Text("المتبقي ${v?.pumpRemaining ?: 0} ${v?.unit ?: ""} — تُسجّل كمتبقية ولا تُعتبر منفذة.")
            AppTextField(remainingNote, { remainingNote = it }, "ملاحظة")
        }
    }, confirmButton = {
        Button(onClick = { val e = vm.recordRemaining(remainingFor!!, remainingNote)
            if (e != null) msg = e else { remainingFor = null; vm.showToast("سُجّل المتبقي") } }) { Text("حفظ") }
    }, dismissButton = { TextButton(onClick = { remainingFor = null }) { Text("إلغاء") } })
}

/* ========================== التسليم والتحصيل ============================== */
@Composable
fun DeliveryScreen(vm: AppViewModel, onNavigate: (String) -> Unit = {}) {
    val s by vm.state.collectAsState()
    var voucherId by remember { mutableStateOf<String?>(null) }
    var qty by remember { mutableStateOf("") }
    var pauseReason by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val candidates = vm.readyForDeliveryVouchers().filter { !vm.isConsolidatedIncrease(it) }
    val active = vm.activeDistributionSession()
    val activeVoucher = active?.let { session -> s.vouchers.firstOrNull { v -> v.id == session.voucherId && v.wellId == session.wellId } }
    val isDistributor = vm.role == Role.DISTRIBUTOR
    val canOperate = isDistributor && vm.allowed(Res.DELIVERY, Cap.CREATE)

    FormScreen("التوزيع والتسليم", "الموزّع يستلم المياه المضخوخة من المشغّل ويوزعها على المستفيدين حسب سنداتهم") {
        AppCard {
            SectionTitle("ملخص خزان الموزّع", Icons.Default.WaterDrop)
            InfoRow("البئر", vm.currentWell?.name ?: "-")
            InfoRow("إجمالي المضخوخ", candidates.sumOf { it.pumpedQty }.toString())
            val progressByVoucher = s.deliveries.filter { it.wellId == vm.wellId && it.status in setOf("RUNNING", "PAUSED") }.groupBy { it.voucherId }
            InfoRow("إجمالي الموزّع", candidates.sumOf { it.deliveredQty + progressByVoucher[it.id].orEmpty().sumOf { d -> d.qty } }.toString())
            InfoRow("المتاح من ضخ المشغّل", candidates.sumOf { (it.pumpedQty - it.deliveredQty - progressByVoucher[it.id].orEmpty().sumOf { d -> d.qty }).coerceAtLeast(0) }.toString())
            InfoRow("المتبقي للمستفيدين", candidates.sumOf { (it.requestedQty - it.deliveredQty - progressByVoucher[it.id].orEmpty().sumOf { d -> d.qty }).coerceAtLeast(0) }.toString())
        }

        if (active != null && activeVoucher != null) {
            AppCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SectionTitle("جلسة توزيع مفتوحة", Icons.Default.LocalShipping)
                    StatusChip(if (active.status == "PAUSED") "متوقف مؤقتاً" else "جارٍ التوزيع",
                        if (active.status == "PAUSED") Warning else Success)
                }
                InfoRow("رقم الجلسة / السند", "${active.number} / ${activeVoucher.number}")
                InfoRow("المستفيد", activeVoucher.beneficiaryName)
                InfoRow("الموزّع", active.responsible)
                LaunchedEffect(active.id, active.qty) { qty = active.qty.takeIf { it > 0 }?.toString().orEmpty() }
                InfoRow("وقت البدء", if (active.startedAt > 0) formatTime(active.startedAt) else "-")
                InfoRow("الكمية المحفوظة في الجلسة", active.qty.toString() + " " + activeVoucher.unit)
                if (active.pausedAt > 0) InfoRow("آخر إيقاف مؤقت", formatTime(active.pausedAt))
                if (active.resumedAt > 0) InfoRow("آخر استئناف", formatTime(active.resumedAt))
                if (active.note.isNotBlank()) Text(active.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                InfoRow("المتاح بعد الكمية المحفوظة", "${(activeVoucher.pumpedQty - activeVoucher.deliveredQty - active.qty).coerceAtLeast(0)} ${activeVoucher.unit}")
                AppTextField(qty, { qty = it }, "إجمالي الكمية الموزعة في هذه الجلسة حتى الآن", keyboardType = KeyboardType.Number)
                AppTextField(note, { note = it }, "ملاحظات التوزيع", maxLines = 2, singleLine = false)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (active.status == "RUNNING") {
                        SecondaryButton("إيقاف مؤقت", {
                            val e = vm.pauseDistribution(active.id, qty, pauseReason.ifBlank { "إيقاف مؤقت" })
                            if (e != null) msg = e else { msg = null; vm.showToast("تم حفظ الإيقاف المؤقت ووقته") }
                        }, modifier = Modifier.weight(1f), icon = Icons.Default.Pause)
                    } else {
                        PrimaryButton("استئناف التوزيع", {
                            val e = vm.resumeDistribution(active.id)
                            if (e != null) msg = e else { msg = null; vm.showToast("تم استئناف التوزيع") }
                        }, modifier = Modifier.weight(1f), icon = Icons.Default.PlayArrow)
                    }
                    PrimaryButton("إنهاء وحفظ", {
                        val e = vm.completeDistribution(active.id, qty, note)
                        if (e != null) msg = e else {
                            msg = null; qty = ""; note = ""; pauseReason = ""
                            vm.showToast("تم حفظ كمية التسليم والمتبقي ووقت الانتهاء")
                        }
                    }, modifier = Modifier.weight(1f), icon = Icons.Default.Check)
                }
                AppTextField(pauseReason, { pauseReason = it }, "سبب الإيقاف المؤقت (اختياري)")
                Text("عند الإيقاف المؤقت تُحفظ الكمية الحالية ووقت الإيقاف. عند الاستئناف أدخل الإجمالي التراكمي لهذه الجلسة، ثم أنهِها لحساب المتبقي.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            AppCard {
                SectionTitle("اختيار مستفيد لبدء التوزيع", Icons.Default.Person)
                val ready = candidates.filter { it.pumpedQty > it.deliveredQty }
                if (ready.isEmpty()) EmptyState("لا توجد مياه مضخوخة متاحة للتوزيع حالياً. بانتظار تسجيل المشغّل للضخ.", Icons.Default.HourglassEmpty)
                else {
                    DropdownPicker("السند / المستفيد", ready.map {
                        it.id to "${it.number} · ${it.beneficiaryName} · متاح ${it.pumpedQty - it.deliveredQty} ${it.unit}"
                    }, voucherId, { voucherId = it })
                    val selected = ready.firstOrNull { it.id == voucherId }
                    if (selected != null) {
                        InfoRow("المطلوب / المضخوخ", "${selected.requestedQty} / ${selected.pumpedQty} ${selected.unit}")
                        InfoRow("الموزّع سابقاً / المتبقي", "${selected.deliveredQty} / ${(selected.requestedQty - selected.deliveredQty).coerceAtLeast(0)} ${selected.unit}")
                    }
                    if (canOperate) PrimaryButton("بدء التوزيع", {
                        val e = vm.startDistribution(voucherId ?: "")
                        if (e != null) msg = e else { msg = null; qty = ""; note = ""; vm.showToast("بدأت جلسة التوزيع وحُفظ وقت البدء") }
                    }, enabled = voucherId != null, icon = Icons.Default.PlayArrow)
                }
            }
        }

        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

        AppCard {
            SectionTitle("كشف المستفيدين وحالة التوزيع", Icons.Default.Assessment)
            if (candidates.isEmpty()) EmptyState("لا توجد سندات معتمدة لهذا البئر.")
            candidates.sortedBy { it.beneficiaryName }.forEach { v ->
                val ben = s.beneficiaries.firstOrNull { it.id == v.beneficiaryId && it.wellId == v.wellId }
                val phone = ben?.phone?.takeIf { it.isNotBlank() }
                    ?: s.users.firstOrNull { it.id == ben?.userId }?.phone.orEmpty()
                val activeForVoucher = s.deliveries.filter { it.voucherId == v.id && it.wellId == v.wellId && it.status in setOf("RUNNING", "PAUSED") }
                val inProgressQty = activeForVoucher.sumOf { it.qty }
                val deliveredToDate = v.deliveredQty + inProgressQty
                val remaining = (v.requestedQty - deliveredToDate).coerceAtLeast(0)
                val available = (v.pumpedQty - deliveredToDate).coerceAtLeast(0)
                val status = when {
                    remaining == 0 -> "اكتملت العملية"
                    activeForVoucher.any { it.status == "PAUSED" } -> "متوقف مؤقتاً"
                    activeForVoucher.any { it.status == "RUNNING" } -> "جارٍ التوزيع"
                    deliveredToDate > 0 -> "توزيع جزئي"
                    available > 0 -> "جاهز للتوزيع"
                    else -> "بانتظار ضخ المشغّل"
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                InfoRow("${v.number} · ${v.beneficiaryName}", status)
                InfoRow("الهاتف", phone.ifBlank { "-" })
                InfoRow("المطلوب / المستلم / المتبقي", "${v.requestedQty} / ${deliveredToDate} / ${remaining} ${v.unit}")
                InfoRow("المضخوخ / المتاح بالخزان", "${v.pumpedQty} / ${available} ${v.unit}")
            }
        }

        AppCard {
            SectionTitle("سجل جلسات ودفعات التوزيع", Icons.Default.History)
            val records = s.deliveries.filter { it.wellId == vm.wellId }.sortedByDescending { maxOf(it.startedAt, it.deliveredAt) }
            if (records.isEmpty()) EmptyState("لا توجد جلسات توزيع مسجلة.")
            records.forEach { d ->
                val v = s.vouchers.firstOrNull { it.id == d.voucherId && it.wellId == d.wellId }
                val ben = s.beneficiaries.firstOrNull { it.id == v?.beneficiaryId && it.wellId == d.wellId }
                val inProgressQty = s.deliveries.filter { it.voucherId == d.voucherId && it.wellId == d.wellId && it.status in setOf("RUNNING", "PAUSED") }.sumOf { it.qty }
                val remaining = ((v?.requestedQty ?: 0) - (v?.deliveredQty ?: 0) - inProgressQty).coerceAtLeast(0)
                val stateLabel = when (d.status) {
                    "RUNNING" -> "جارٍ التوزيع"
                    "PAUSED" -> "متوقف مؤقتاً"
                    "PARTIAL" -> "توزيع جزئي"
                    else -> "مكتمل"
                }
                InfoRow("${d.number} · ${v?.beneficiaryName ?: "-"}", stateLabel)
                InfoRow("الكمية الموزعة / المتبقية", "${d.qty} / ${remaining} ${v?.unit ?: ""}")
                InfoRow("الموزّع", d.responsible)
                InfoRow("البدء / الانتهاء", "${if (d.startedAt > 0) formatTime(d.startedAt) else "-"} / ${if (d.endedAt > 0) formatTime(d.endedAt) else "-"}")
                if (d.pausedAt > 0) InfoRow("الإيقاف / الاستئناف", "${formatTime(d.pausedAt)} / ${if (d.resumedAt > 0) formatTime(d.resumedAt) else "-"}")
                InfoRow("الهاتف", ben?.phone?.ifBlank { "-" } ?: "-")
                if (d.note.isNotBlank()) Text(d.note, style = MaterialTheme.typography.bodySmall)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        if (vm.canNavigate(Routes.AUDIT)) SecondaryButton("التقارير التشغيلية", { onNavigate(Routes.AUDIT) }, icon = Icons.Default.Summarize)
    }
}
