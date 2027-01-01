package com.agon.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.ui.theme.Success
import com.agon.app.ui.theme.Warning
import com.agon.app.viewmodel.AppViewModel

@Composable
private fun DatabaseTransferActions(vm: AppViewModel) {
    if (vm.role == null) return
    val context = LocalContext.current
    var pendingImport by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val result = runCatching {
                val snapshot = vm.exportDatabaseSnapshot()
                    ?: error("تعذر تصدير بيانات الدور أو لا يوجد بئر نشط")
                context.contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(snapshot.toByteArray(Charsets.UTF_8))
                } ?: error("تعذر فتح الملف للكتابة")
            }
            vm.showToast(if (result.isSuccess) "تم تصدير قاعدة البيانات بنجاح" else "فشل التصدير: ${result.exceptionOrNull()?.message ?: "خطأ غير معروف"}")
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val result = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: error("تعذر قراءة الملف")
            }
            if (result.isSuccess) {
                pendingImport = result.getOrNull()
            } else {
                vm.showToast("تعذرت قراءة الملف: ${result.exceptionOrNull()?.message ?: "خطأ غير معروف"}")
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = { exportLauncher.launch("water_database_backup_${System.currentTimeMillis()}.json") },
            modifier = Modifier.weight(1f)
        ) {
            Icon(Icons.Default.FileDownload, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("تصدير قاعدة البيانات")
        }
        if (vm.role == Role.DEVELOPER || vm.role == Role.MANAGER) {
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("application/json", "text/json", "application/octet-stream")) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("استيراد قاعدة البيانات")
            }
        }
    }
    Text(
        "الاستيراد يستبدل بيانات التطبيق بالنسخة المختارة بعد التحقق، وينشئ نسخة رجوع تلقائية قبل الاستبدال.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (pendingImport != null) {
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("تأكيد استيراد قاعدة البيانات") },
            text = { Text("سيتم استبدال البيانات الحالية بمحتوى الملف، وسيُنشئ النظام نسخة رجوع تلقائية قبل الاستبدال. هل تريد المتابعة؟") },
            confirmButton = {
                TextButton(onClick = {
                    val raw = pendingImport
                    pendingImport = null
                    vm.showToast(vm.importDatabaseSnapshot(raw ?: "") ?: "تم استيراد قاعدة البيانات بنجاح")
                }) { Text("تأكيد الاستيراد") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun DeletedSettingsBin(vm: AppViewModel) {
    val state by vm.state.collectAsState()
    val items = state.deletedSettingItems
    AppCard {
        SectionTitle("سلة المحذوفات", Icons.Default.DeleteSweep)
        if (items.isEmpty()) Text("سلة المحذوفات فارغة.", style = MaterialTheme.typography.bodySmall)
        items.sortedByDescending { it.deletedAt }.forEach { item ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.value, style = MaterialTheme.typography.bodyMedium)
                    Text("${item.kind} · ${item.deletedBy} · ${formatTime(item.deletedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { vm.showToast(vm.restoreDeletedSettingItem(item.id) ?: "تمت استعادة العنصر") }) { Text("استعادة") }
            }
        }
    }
}

@Composable
fun DataSearchField(value: String, onValueChange: (String) -> Unit, placeholder: String = "ابحث في السجلات") {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth().testTag("field_global_data_search"),
        singleLine = true,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = "بحث") },
        trailingIcon = {
            if (value.isNotEmpty()) IconButton(onClick = { onValueChange("") }) {
                Icon(Icons.Default.Close, contentDescription = "مسح البحث")
            }
        },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search)
    )
}

/* =============================== الرئيسية ================================== */
@Composable
private fun QuickGrid(vm: AppViewModel, onNavigate: (String) -> Unit, items: List<Triple<String, String, ImageVector>>) {
    val allowed = items.filter { vm.canNavigate(it.second) }
    if (allowed.isEmpty()) return
    SectionTitle("واجهاتي", Icons.Default.Bolt)
    allowed.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { (title, route, icon) ->
                Card(modifier = Modifier.weight(1f).height(84.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    onClick = { onNavigate(route) }) {
                    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
                        Text(title, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

private fun dashboardRouteForStat(title: String): String = when (title) {
    "المؤسسات", "الآبار" -> Routes.WELLS
    "الحسابات" -> Routes.EMPLOYEES
    "الدعوات" -> Routes.INVITES
    "السندات", "بانتظار الاعتماد", "السندات المعتمدة", "السندات الجاهزة", "السندات المائية" -> Routes.VOUCHERS
    "التحصيل", "الديون", "الإيرادات", "المصروفات", "مستحقات الموردين", "المقبوضات", "عدد الدفعات", "المتبقي غير المحصّل" -> Routes.FINANCE
    "عمليات التسليم", "دفعات التوزيع", "الكمية المسلّمة", "السندات المتاحة" -> Routes.DELIVERY
    "جلسات الضخ", "الكمية المضخوخة", "الكمية الجاهزة للضخ" -> Routes.PUMPING
    "أصناف المخزون" -> Routes.FINANCE
    else -> Routes.OPERATIONS_HUB
}

@Composable
private fun StatRow(
    vm: AppViewModel,
    onNavigate: (String) -> Unit,
    a: Triple<String, String, ImageVector>,
    b: Triple<String, String, ImageVector>
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val routeA = dashboardRouteForStat(a.first)
        val routeB = dashboardRouteForStat(b.first)
        StatCard(a.first, a.second, a.third, Modifier.weight(1f), onClick = { if (vm.canNavigate(routeA)) onNavigate(routeA) })
        StatCard(b.first, b.second, b.third, Modifier.weight(1f), onClick = { if (vm.canNavigate(routeB)) onNavigate(routeB) })
    }
}

/** الرئيسية الحالية أصبحت لوحة الدخول المكيّفة بالدور — شاشة واحدة بلا نسخ مكررة. */
@Composable
fun DashboardScreen(vm: AppViewModel, onNavigate: (String) -> Unit) {
    val s by vm.state.collectAsState()
    val sum = vm.summary()
    val well = vm.currentWell
    val currency = well?.currency ?: Currency.YER
    FormScreen(if (vm.role == Role.DEVELOPER) "الرئيسية" else vm.boardTitle(), "${vm.role?.label() ?: ""} · ${well?.name ?: "المنصة"}") {
        when (vm.role) {
            Role.MANAGER -> {
                AppCard {
                    SectionTitle("ملخص البئر", Icons.Default.Dashboard)
                    InfoRow("البئر", well?.name ?: "-")
                    InfoRow("المدير الثابت", well?.managerName ?: "-")
                    InfoRow("نوع الطاقة", well?.energy?.label() ?: "-")
                    InfoRow("طريقة البيع", well?.saleMethod?.label() ?: "-")
                    InfoRow("العملة", currency.code())
                }
                StatRow(vm, onNavigate, Triple("السندات", sum.vouchers.toString(), Icons.Default.Receipt),
                    Triple("بانتظار الاعتماد", sum.pending.toString(), Icons.Default.FactCheck))
                StatRow(vm, onNavigate, Triple("التحصيل", formatMoney(sum.income), Icons.Default.Paid),
                    Triple("الديون", formatMoney(sum.dues), Icons.Default.TrendingUp))
                QuickGrid(vm, onNavigate, listOf(
                    Triple("متابعة العمليات", Routes.OPERATIONS_HUB, Icons.Default.Timeline),
                    Triple("المستفيدون", Routes.BENEFICIARIES, Icons.Default.People),
                    Triple("السندات المائية", Routes.VOUCHERS, Icons.Default.Receipt),
                    Triple("التشغيل والمتابعة", Routes.PUMPING, Icons.Default.WaterDrop),
                    Triple("الموظفون والدعوات", Routes.EMPLOYEES, Icons.Default.Engineering),
                    Triple("الدعوات", Routes.INVITES, Icons.Default.QrCode),
                    Triple("المصروفات والمشتريات", Routes.FINANCE, Icons.Default.AccountBalanceWallet),
                    Triple("مراجعة الصندوق", Routes.FINANCE, Icons.Default.Paid),
                    Triple("التسليم والتحصيل", Routes.DELIVERY, Icons.Default.LocalShipping),
                    Triple("الشكاوى والملاحظات", Routes.NOTIFICATIONS, Icons.Default.Notifications),
                    Triple("التقارير", Routes.AUDIT, Icons.Default.Summarize),
                    Triple("الصيانة", Routes.MAINTENANCE, Icons.Default.Build),
                    Triple("الإعدادات", Routes.SETTINGS, Icons.Default.Settings)))
                SectionTitle("طلبات بانتظار اعتمادي", Icons.Default.FactCheck)
                val approvals = vm.pendingManagerApprovals()
                if (approvals.isEmpty()) EmptyState("لا توجد طلبات بانتظار اعتمادك.", Icons.Default.FactCheck)
                approvals.take(5).forEach { v ->
                    AppCard {
                        InfoRow(v.number, v.type.label())
                        InfoRow("المنشئ / الدور", "${v.createdByName} · ${v.creatorRole?.label() ?: "-"}")
                        InfoRow("المبلغ / الغرض", "${formatMoney(v.amount)} · ${v.notes.ifBlank { "-" }}")
                        InfoRow("المرفقات", if (v.attachments.isEmpty()) "لا توجد" else v.attachments.joinToString("، "))
                        SecondaryButton("مراجعة الطلب", { vm.selectVoucher(v.id); onNavigate(Routes.VOUCHER_DETAIL) }, icon = Icons.Default.Visibility)
                        if (vm.canApproveVoucher(v)) PrimaryButton(vm.approvalLabel(v),
                            { vm.showToast(vm.approveVoucher(v.id) ?: "تم الاعتماد") }, icon = Icons.Default.Check)
                    }
                }
                AppCard {
                    SectionTitle("سجل الموافقات والرفض", Icons.Default.History)
                    InfoRow("أحداث مسجلة", vm.auditEntries().size.toString())
                    SecondaryButton("الاطلاع على سجل الإجراءات", { onNavigate(Routes.AUDIT) }, icon = Icons.Default.History)
                }
                DeviceChangeRequestsSection(vm)
                SectionTitle("آخر السندات", Icons.Default.ListAlt)
                val recent = vm.visibleVouchers().sortedByDescending { it.createdAt }.take(4)
                if (recent.isEmpty()) EmptyState("لا توجد سندات مسجلة في هذا البئر حالياً.")
                else recent.forEach { v ->
                    AppCard {
                        InfoRow(v.number, v.status.label())
                        InfoRow("المستفيد", v.beneficiaryName)
                        InfoRow("المبلغ", moneyWithCurrency(v.amount, v.currency))
                        InfoRow("المتبقي", moneyWithCurrency(v.remaining, v.currency))
                        SecondaryButton("التفاصيل", { vm.selectVoucher(v.id); onNavigate(Routes.VOUCHER_DETAIL) }, icon = Icons.Default.ArrowForward)
                    }
                }
            }
            Role.ACCOUNTANT -> {
                val waterDocs = vm.waterVouchers()
                val waterReceivables = waterDocs.filterNot { vm.isConsolidatedIncrease(it) }.sumOf { it.remaining }
                AppCard {
                    SectionTitle("الحسابات والإيرادات", Icons.Default.AccountBalanceWallet)
                    InfoRow("رصيد الصندوق", moneyWithCurrency(vm.boxBalance(), currency))
                    InfoRow("سندات المياه والزيادات المعتمدة", waterDocs.size.toString())
                    InfoRow("مستحقات مياه غير محصّلة", moneyWithCurrency(waterReceivables, currency))
                    InfoRow("العملة المعتمدة", currency.code())
                }
                StatRow(vm, onNavigate, Triple("الإيرادات", formatMoney(sum.income), Icons.Default.Paid),
                    Triple("الديون", formatMoney(sum.dues), Icons.Default.TrendingUp))
                StatRow(vm, onNavigate, Triple("المصروفات", formatMoney(sum.expenses), Icons.Default.Receipt),
                    Triple("مستحقات الموردين", formatMoney(sum.purchaseDue), Icons.Default.Factory))
                QuickGrid(vm, onNavigate, listOf(
                    Triple("متابعة العمليات", Routes.OPERATIONS_HUB, Icons.Default.Timeline),
                    Triple("الحسابات والصندوق", Routes.FINANCE, Icons.Default.AccountBalanceWallet),
                    Triple("المصروفات والمشتريات", Routes.FINANCE, Icons.Default.ShoppingCart),
                    Triple("سندات المياه والمالية", Routes.VOUCHERS, Icons.Default.Receipt),
                    Triple("التقارير المالية", Routes.AUDIT, Icons.Default.Summarize),
                    Triple("الإشعارات", Routes.NOTIFICATIONS, Icons.Default.Notifications),
                    Triple("الإعدادات", Routes.SETTINGS, Icons.Default.Settings)))
                SectionTitle("أحدث السندات المالية وسندات المياه المعتمدة", Icons.Default.FactCheck)
                val docs = vm.visibleVouchers().sortedByDescending { it.createdAt }.take(5)
                if (docs.isEmpty()) EmptyState("لا توجد سندات معتمدة أو مالية مسجلة.")
                docs.forEach { v -> AppCard {
                    InfoRow(v.number, v.status.label())
                    val detailLabel = if (v.type.category() == VoucherCategory.WATER_SALE) {
                        val net = (v.amount - v.discount).coerceAtLeast(0L)
                        "${v.type.label()} · صافي ${formatMoney(net)} · محصّل ${formatMoney(v.paidAmount)} · متبقي ${formatMoney(v.remaining)}"
                    } else {
                        "${v.type.label()} · ${formatMoney(v.effectAmount)}"
                    }
                    InfoRow("النوع / الأثر", detailLabel)
                    SecondaryButton("التفاصيل", { vm.selectVoucher(v.id); onNavigate(Routes.VOUCHER_DETAIL) }, icon = Icons.Default.ArrowForward)
                } }
            }
            Role.TREASURER -> {
                AppCard {
                    SectionTitle("لوحة الصندوق وسندات المياه", Icons.Default.AccountBalanceWallet)
                    InfoRow("رصيد الصندوق", moneyWithCurrency(vm.boxBalance(), currency))
                    InfoRow("سندات مياه معتمدة", s.vouchers.count { it.wellId == vm.wellId && it.type.category() == VoucherCategory.WATER_SALE && it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) }.toString())
                    InfoRow("سندات صرف معتمدة", s.vouchers.count { it.wellId == vm.wellId && it.type == VoucherType.DISBURSEMENT && it.status == VoucherStatus.EXECUTED }.toString())
                }
                StatRow(vm, onNavigate, Triple("المقبوضات", formatMoney(sum.income), Icons.Default.Paid),
                    Triple("عدد الدفعات", sum.payments.toString(), Icons.Default.Receipt))
                StatRow(vm, onNavigate, Triple("المتبقي غير المحصّل", formatMoney(sum.dues), Icons.Default.TrendingUp),
                    Triple("عمليات التسليم", sum.delivered.toString(), Icons.Default.LocalShipping))
                QuickGrid(vm, onNavigate, listOf(
                    Triple("متابعة العمليات", Routes.OPERATIONS_HUB, Icons.Default.Timeline),
                    Triple("إنشاء واعتماد سند مياه", Routes.VOUCHERS, Icons.Default.Receipt),
                    Triple("القبض والتحصيل", Routes.FINANCE, Icons.Default.Paid),
                    Triple("تنفيذ الصرف المعتمد", Routes.FINANCE, Icons.Default.ShoppingCart),
                    Triple("التوزيع والتسليم", Routes.DELIVERY, Icons.Default.LocalShipping),
                    Triple("مطابقة الصندوق", Routes.FINANCE, Icons.Default.AccountBalanceWallet),
                    Triple("ملفي وحساباتي", Routes.MY_PROFILE, Icons.Default.AccountCircle),
                    Triple("الإعدادات", Routes.SETTINGS, Icons.Default.Settings)))
                TreasurerRegistrationsAndRequestsSection(vm, currency)
                DeviceChangeRequestsSection(vm)
                SectionTitle("سجل عمليات الصندوق", Icons.Default.History)
                val pays = s.payments.filter { it.wellId == vm.wellId }.sortedByDescending { it.createdAt }.take(4)
                if (pays.isEmpty()) EmptyState("لا توجد حركات صندوق مسجلة.")
                pays.forEach { p -> AppCard {
                    InfoRow(p.kind.label(), moneyWithCurrency(p.amount, p.currency))
                    InfoRow("المرجع / الوقت", "${p.number} · ${formatTime(p.createdAt)}")
                } }
            }
            Role.OPERATOR -> {
                val ready = vm.pumpableVouchers()
                val sessions = s.pumpingSessions.filter { it.wellId == vm.wellId }
                val remaining = ready.sumOf { it.pumpRemaining }
                val hours = sessions.sumOf { (it.endTime - it.startTime).coerceAtLeast(0L) } / 3600000.0
                AppCard {
                    SectionTitle("السندات الجاهزة للضخ", Icons.Default.Assignment)
                    InfoRow("سندات معتمدة متاحة", ready.size.toString())
                    InfoRow("الكمية المتبقية للضخ", remaining.toString())
                    InfoRow("ساعات التشغيل المسجلة", String.format(java.util.Locale.US, "%.2f", hours))
                }
                StatRow(vm, onNavigate, Triple("جلسات الضخ", sessions.size.toString(), Icons.Default.WaterDrop),
                    Triple("الكمية المضخوخة", sum.pumped.toString(), Icons.Default.Inventory))
                QuickGrid(vm, onNavigate, listOf(
                    Triple("متابعة العمليات", Routes.OPERATIONS_HUB, Icons.Default.Timeline),
                    Triple("تسجيل الضخ الفعلي", Routes.PUMPING, Icons.Default.PlayArrow),
                    Triple("السندات المعتمدة", Routes.VOUCHERS, Icons.Default.Receipt),
                    Triple("الأعطال والصيانة", Routes.MAINTENANCE, Icons.Default.Build),
                    Triple("الإشعارات", Routes.NOTIFICATIONS, Icons.Default.Notifications),
                    Triple("الإعدادات", Routes.SETTINGS, Icons.Default.Settings)))
                SectionTitle("السندات المعتمدة اللازمة للتشغيل", Icons.Default.ListAlt)
                if (ready.isEmpty()) EmptyState("لا توجد سندات معتمدة جاهزة للضخ حالياً.")
                ready.forEach { v -> AppCard {
                    InfoRow(v.number, v.status.label())
                    InfoRow("المستفيد", v.beneficiaryName)
                    InfoRow("المطلوب / المنفذ / المتبقي", "${v.requestedQty} / ${v.pumpedQty} / ${v.pumpRemaining} ${v.unit}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("التفاصيل", { vm.selectVoucher(v.id); onNavigate(Routes.VOUCHER_DETAIL) }, modifier = Modifier.weight(1f), icon = Icons.Default.ArrowForward)
                        Button(onClick = { onNavigate(Routes.PUMPING) }, modifier = Modifier.weight(1f)) { Text("بدء الضخ") }
                    }
                } }
                SectionTitle("ساعات التشغيل والقراءات", Icons.Default.History)
                if (sessions.isEmpty()) EmptyState("لا توجد قراءات مسجلة.")
                sessions.sortedByDescending { it.createdAt }.take(4).forEach { ps -> AppCard {
                    InfoRow("جلسة ${ps.seq}", "${ps.qty} وحدة · ${ps.energy.label()}")
                    InfoRow("القراءة قبل / بعد", "${ps.meterBefore.ifBlank { "-" }} / ${ps.meterAfter.ifBlank { "-" }}")
                    InfoRow("الوقت", formatTime(ps.createdAt))
                } }
                AppCard {
                    SectionTitle("التقرير التشغيلي", Icons.Default.Summarize)
                    InfoRow("إجمالي المضخوخ", sum.pumped.toString())
                    InfoRow("إجمالي المسلّم", sum.delivered.toString())
                    InfoRow("جلسات الضخ", sessions.size.toString())
                }
            }
            Role.DISTRIBUTOR -> {
                val readyDelivery = vm.readyForDeliveryVouchers()
                val readyPump = vm.pumpableVouchers()
                val wellDeliveries = s.deliveries.filter { it.wellId == vm.wellId }
                val readyNowCount = readyDelivery.count { it.pumpedQty > it.deliveredQty }
                val waitingPumpCount = readyDelivery.count { it.pumpedQty <= it.deliveredQty }
                AppCard {
                    SectionTitle("لوحة التوزيع والضخ", Icons.Default.LocalShipping)
                    InfoRow("البئر", well?.name ?: "-")
                    InfoRow("سندات جاهزة للضخ", readyPump.size.toString())
                    InfoRow("سندات معتمدة للتوزيع", readyDelivery.size.toString())
                    InfoRow("جاهز للتسليم الفعلي / بانتظار الضخ", "$readyNowCount / $waitingPumpCount")
                    InfoRow("المضخوخ المتاح للتسليم", readyDelivery.sumOf { (it.pumpedQty - it.deliveredQty).coerceAtLeast(0) }.toString())
                }
                StatRow(vm, onNavigate, Triple("دفعات التوزيع", wellDeliveries.size.toString(), Icons.Default.LocalShipping),
                    Triple("المسلّم", sum.delivered.toString(), Icons.Default.Inventory))
                QuickGrid(vm, onNavigate, listOf(
                    Triple("متابعة العمليات", Routes.OPERATIONS_HUB, Icons.Default.Timeline),
                    Triple("الضخ", Routes.PUMPING, Icons.Default.WaterDrop),
                    Triple("التوزيع والتسليم", Routes.DELIVERY, Icons.Default.LocalShipping),
                    Triple("سندات المياه", Routes.VOUCHERS, Icons.Default.Receipt),
                    Triple("الإشعارات", Routes.NOTIFICATIONS, Icons.Default.Notifications),
                    Triple("الإعدادات", Routes.SETTINGS, Icons.Default.Settings)))
                SectionTitle("سندات معتمدة جاهزة للضخ والتوزيع", Icons.Default.ListAlt)
                if (readyDelivery.isEmpty()) EmptyState("لا توجد سندات معتمدة للتشغيل والتوزيع في هذا البئر حالياً.")
                readyDelivery.take(6).forEach { v ->
                    val canDeliverNow = v.pumpedQty > v.deliveredQty
                    val canPumpNow = vm.allowed(Res.PUMPING, Cap.EXECUTE, v.wellId) &&
                        v.status == VoucherStatus.APPROVED && !v.pumpingLocked && v.pumpRemaining > 0
                    val incs = vm.linkedIncreasesFor(v.id)
                    AppCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(v.number, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            StatusChip(if (canDeliverNow) "جاهز للتسليم الفعلي" else "معتمد · بانتظار الضخ", if (canDeliverNow) Success else Warning)
                        }
                        InfoRow("المستفيد", v.beneficiaryName)
                        InfoRow("المطلوب / المضخوخ / المسلّم", "${v.requestedQty} / ${v.pumpedQty} / ${v.deliveredQty} ${v.unit}")
                        if (incs.isNotEmpty()) {
                            InfoRow("الزيادات المدمجة", incs.joinToString("، ") { "${it.number} (+${it.requestedQty})" })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton("التفاصيل", { vm.selectVoucher(v.id); onNavigate(Routes.VOUCHER_DETAIL) }, modifier = Modifier.weight(1f), icon = Icons.Default.Visibility)
                            if (canPumpNow) {
                                Button(
                                    onClick = { vm.selectPumpingVoucher(v.id); onNavigate(Routes.PUMPING) },
                                    modifier = Modifier.weight(1f).testTag("btn_dist_pump_${v.id}")
                                ) { Text("الضخ") }
                            }
                            Button(onClick = { onNavigate(Routes.DELIVERY) }, modifier = Modifier.weight(1f)) { Text("التوزيع") }
                        }
                    }
                }
            }
            Role.AUDITOR -> {
                AppCard {
                    SectionTitle("لوحة الرقابة", Icons.Default.FactCheck)
                    InfoRow("رصيد الصندوق", moneyWithCurrency(vm.boxBalance(), currency))
                    InfoRow("أحداث سجل التدقيق", vm.auditEntries().size.toString())
                }
                StatRow(vm, onNavigate, Triple("السندات", sum.vouchers.toString(), Icons.Default.Receipt),
                    Triple("الإيرادات", formatMoney(sum.income), Icons.Default.Paid))
                StatRow(vm, onNavigate, Triple("المصروفات", formatMoney(sum.expenses), Icons.Default.ShoppingCart),
                    Triple("أصناف المخزون", vm.inventoryItems().size.toString(), Icons.Default.Inventory))
                QuickGrid(vm, onNavigate, listOf(
                    Triple("متابعة العمليات", Routes.OPERATIONS_HUB, Icons.Default.Timeline),
                    Triple("عرض السندات وسجلها", Routes.VOUCHERS, Icons.Default.Receipt),
                    Triple("مراجعة الصندوق والحسابات", Routes.FINANCE, Icons.Default.AccountBalanceWallet),
                    Triple("المخزون والجرد", Routes.FINANCE, Icons.Default.Inventory),
                    Triple("التقارير الرقابية", Routes.AUDIT, Icons.Default.Summarize),
                    Triple("الملاحظات والمخالفات", Routes.NOTIFICATIONS, Icons.Default.Notifications),
                    Triple("الإعدادات", Routes.SETTINGS, Icons.Default.Settings)))
                SectionTitle("التقارير الرقابية", Icons.Default.History)
                vm.auditEntries().take(4).forEach { a -> AppCard {
                    InfoRow(a.action, formatTime(a.at))
                    InfoRow("المستخدم / الكيان", "${a.actorName} · ${a.entity}")
                } }
            }
            Role.STOREKEEPER -> {
                AppCard {
                    SectionTitle("لوحة المخزن", Icons.Default.Inventory)
                    InfoRow("البئر", well?.name ?: "-")
                    InfoRow("أصناف المخزون", vm.inventoryItems().size.toString())
                    InfoRow("حركات المخزون", vm.stockMovements().size.toString())
                    InfoRow("سندات مشتريات بانتظار الاستلام", vm.visibleVouchers().count {
                        it.type == VoucherType.PURCHASE && it.status == VoucherStatus.APPROVED && it.receivedQty == 0
                    }.toString())
                }
                QuickGrid(vm, onNavigate, listOf(
                    Triple("متابعة العمليات", Routes.OPERATIONS_HUB, Icons.Default.Timeline),
                    Triple("المخزون والاستلام", Routes.FINANCE, Icons.Default.Inventory),
                    Triple("سندات المشتريات", Routes.VOUCHERS, Icons.Default.Receipt),
                    Triple("الإشعارات", Routes.NOTIFICATIONS, Icons.Default.Notifications),
                    Triple("الإعدادات", Routes.SETTINGS, Icons.Default.Settings)))
                SectionTitle("حركة المخزون الأخيرة", Icons.Default.History)
                vm.stockMovements().take(5).forEach { m ->
                    AppCard {
                        InfoRow("${m.itemName} · ${formatTime(m.createdAt)}", "${if (m.qtyDelta > 0) "+" else ""}${m.qtyDelta}")
                        InfoRow("المرجع", m.refType)
                    }
                }
                if (vm.stockMovements().isEmpty()) EmptyState("لا توجد حركات مخزون مسجلة.", Icons.Default.Inventory)
            }
            Role.BENEFICIARY -> {
                BeneficiaryPortalContent(vm, onNavigate)
            }
            Role.DEVELOPER -> {
                StatRow(vm, onNavigate, Triple("المؤسسات", s.organizations.size.toString(), Icons.Default.Business),
                    Triple("الآبار", s.wells.size.toString(), Icons.Default.WaterDrop))
                StatRow(vm, onNavigate, Triple("الحسابات", s.users.size.toString(), Icons.Default.People),
                    Triple("الدعوات", s.invitations.size.toString(), Icons.Default.QrCode))
                QuickGrid(vm, onNavigate, listOf(
                    Triple("لوحة المطوّر", Routes.DEVELOPER, Icons.Default.AdminPanelSettings),
                    Triple("الآبار والإعداد", Routes.WELLS, Icons.Default.WaterDrop),
                    Triple("الدعوات", Routes.INVITES, Icons.Default.QrCode),
                    Triple("سجل التدقيق", Routes.AUDIT, Icons.Default.History),
                    Triple("ملفي وحساباتي", Routes.MY_PROFILE, Icons.Default.AccountCircle),
                    Triple("الإعدادات", Routes.SETTINGS, Icons.Default.Settings)))
                DeviceChangeRequestsSection(vm)
            }
            else -> EmptyState("لا توجد لوحة مخصصة لهذا الحساب.")
        }
    }
}

@Composable
private fun DeviceChangeRequestsSection(vm: AppViewModel) {
    val reqs = vm.pendingDeviceChangeRequests()
    var rejectForId by remember { mutableStateOf<String?>(null) }
    var rejectNote by remember { mutableStateOf("") }
    if (reqs.isEmpty()) return
    SectionTitle("طلبات تغيير الجهاز (${reqs.size})", Icons.Default.PhoneAndroid)
    val st by vm.state.collectAsState()
    reqs.forEach { req ->
        val roleLabel = st.memberships.firstOrNull { it.userId == req.userId && (req.wellId.isBlank() || it.wellId == req.wellId) }?.role?.label() ?: "مستخدم"
        AppCard(modifier = Modifier.testTag("card_device_req_${req.id}")) {
            InfoRow("المستخدم", "${req.userName} ($roleLabel)")
            InfoRow("السبب", req.reason)
            InfoRow("الجهاز الجديد", "${req.newDeviceLabel} (${req.newDeviceId.take(10)}…)")
            InfoRow("تاريخ الطلب", formatTime(req.createdAt))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        vm.showToast(vm.reviewDeviceChangeRequest(req.id, true, "تمت الموافقة") ?: "تم اعتماد الجهاز الجديد وإبطال القديم")
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("اعتماد الجهاز") }
                OutlinedButton(
                    onClick = { rejectForId = req.id; rejectNote = "" },
                    modifier = Modifier.weight(1f)
                ) { Text("رفض") }
            }
        }
    }
    if (rejectForId != null) {
        AlertDialog(
            onDismissRequest = { rejectForId = null },
            title = { Text("رفض طلب تغيير الجهاز") },
            text = { AppTextField(rejectNote, { rejectNote = it }, "سبب الرفض") },
            confirmButton = {
                Button(onClick = {
                    val err = vm.reviewDeviceChangeRequest(rejectForId!!, false, rejectNote)
                    vm.showToast(err ?: "تم رفض طلب تغيير الجهاز")
                    if (err == null) rejectForId = null
                }) { Text("تأكيد الرفض") }
            },
            dismissButton = { TextButton(onClick = { rejectForId = null }) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun TreasurerRegistrationsAndRequestsSection(vm: AppViewModel, currency: Currency) {
    val pendingRegs = vm.pendingBeneficiaryRegistrations()
    val pendingReqs = vm.pendingWaterRequests()
    var rejectRegId by remember { mutableStateOf<String?>(null) }
    var rejectRegReason by remember { mutableStateOf("") }
    var reviewReqAction by remember { mutableStateOf<Pair<String, WaterRequestStatus>?>(null) }
    var reviewReqReason by remember { mutableStateOf("") }

    SectionTitle("طلبات تسجيل المستفيدين الجدد (${pendingRegs.size})", Icons.Default.PersonAdd)
    if (pendingRegs.isEmpty()) {
        EmptyState("لا توجد طلبات تسجيل مستفيدين بانتظار الاعتماد.", Icons.Default.PersonAdd)
    } else {
        pendingRegs.forEach { reg ->
            AppCard(modifier = Modifier.testTag("card_reg_${reg.id}")) {
                InfoRow("المتقدم", reg.name)
                InfoRow("الهاتف", reg.phone)
                if (reg.address.isNotBlank()) InfoRow("العنوان", reg.address)
                InfoRow("تاريخ الطلب", formatTime(reg.createdAt))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.showToast(vm.approveBeneficiaryRegistration(reg.id) ?: "تم اعتماد المستفيد وتفعيل دخوله") },
                        modifier = Modifier.weight(1f)
                    ) { Text("اعتماد") }
                    OutlinedButton(
                        onClick = { rejectRegId = reg.id; rejectRegReason = "" },
                        modifier = Modifier.weight(1f)
                    ) { Text("رفض") }
                }
            }
        }
    }

    SectionTitle("طلبات المياه والزيادة من المستفيدين (${pendingReqs.size})", Icons.Default.WaterDrop)
    if (pendingReqs.isEmpty()) {
        EmptyState("لا توجد طلبات مياه أو زيادة بانتظار المراجعة.", Icons.Default.WaterDrop)
    } else {
        pendingReqs.forEach { req ->
            AppCard(modifier = Modifier.testTag("card_water_req_${req.id}")) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${req.requestNumber} · ${req.requestType.label()}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    StatusChip(req.status.label(), Warning)
                }
                InfoRow("المستفيد", req.beneficiaryName)
                InfoRow("الكمية / المدة", "${req.requestedQtyDecimal} ${req.unit} · ${req.durationMinutes} د")
                InfoRow("القيمة المحسوبة آلياً", moneyWithCurrency(req.calculatedAmount, currency))
                InfoRow("طريقة الدفع المقترحة", req.paymentMethod.label())
                if (req.notes.isNotBlank()) InfoRow("ملاحظات", req.notes)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            vm.showToast(vm.approveBeneficiaryWaterRequest(req.id) ?: "تم اعتماد الطلب وتوليد السند تلقائياً")
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("اعتماد وتوليد السند") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { reviewReqAction = req.id to WaterRequestStatus.RETURNED_FOR_EDIT; reviewReqReason = "" },
                        modifier = Modifier.weight(1f)
                    ) { Text("إرجاع للتعديل") }
                    OutlinedButton(
                        onClick = { reviewReqAction = req.id to WaterRequestStatus.REJECTED; reviewReqReason = "" },
                        modifier = Modifier.weight(1f)
                    ) { Text("رفض") }
                }
            }
        }
    }

    if (rejectRegId != null) {
        AlertDialog(
            onDismissRequest = { rejectRegId = null },
            title = { Text("رفض طلب تسجيل المستفيد") },
            text = { AppTextField(rejectRegReason, { rejectRegReason = it }, "سبب الرفض (إلزامي)") },
            confirmButton = {
                Button(onClick = {
                    val e = vm.rejectBeneficiaryRegistration(rejectRegId!!, rejectRegReason)
                    vm.showToast(e ?: "تم رفض طلب التسجيل")
                    if (e == null) rejectRegId = null
                }) { Text("تأكيد الرفض") }
            },
            dismissButton = { TextButton(onClick = { rejectRegId = null }) { Text("إلغاء") } }
        )
    }

    if (reviewReqAction != null) {
        val (reqId, action) = reviewReqAction!!
        AlertDialog(
            onDismissRequest = { reviewReqAction = null },
            title = { Text(if (action == WaterRequestStatus.REJECTED) "رفض طلب المياه" else "إرجاع الطلب للتعديل") },
            text = { AppTextField(reviewReqReason, { reviewReqReason = it }, "الملاحظة / السبب (إلزامي)", maxLines = 3, singleLine = false) },
            confirmButton = {
                Button(onClick = {
                    val e = vm.reviewBeneficiaryWaterRequest(reqId, action, reviewReqReason)
                    vm.showToast(e ?: "تم تحديث حالة الطلب")
                    if (e == null) reviewReqAction = null
                }) { Text("تأكيد") }
            },
            dismissButton = { TextButton(onClick = { reviewReqAction = null }) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun BeneficiaryPortalContent(vm: AppViewModel, onNavigate: (String) -> Unit) {
    val s by vm.state.collectAsState()
    val well = vm.currentWell
    val currency = well?.currency ?: Currency.YER
    val stmt = remember(s, vm.session?.userId, vm.wellId) { vm.myProfileStatement() }
    val myReqs = vm.myWaterRequests()
    val myVouchers = vm.visibleVouchers().sortedByDescending { it.createdAt }
    val approvedWaterVouchers = myVouchers.filter {
        it.type == VoucherType.WATER &&
            it.status in setOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
    }

    var reqType by remember { mutableStateOf(WaterRequestType.WATER) }
    var linkedVoucherId by remember { mutableStateOf<String?>(null) }
    var qtyText by remember { mutableStateOf("1") }
    var minsText by remember { mutableStateOf("0") }
    var litersText by remember { mutableStateOf("0") }
    var method by remember { mutableStateOf(PaymentMethod.CASH) }
    var notes by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }

    var editingReq by remember { mutableStateOf<WaterOrderRequest?>(null) }
    var editQty by remember { mutableStateOf("") }
    var editMins by remember { mutableStateOf("") }
    var editLiters by remember { mutableStateOf("") }
    var editMethod by remember { mutableStateOf(PaymentMethod.CASH) }
    var editNotes by remember { mutableStateOf("") }

    AppCard {
        SectionTitle("البئر والتسعيرة المعتمدة", Icons.Default.WaterDrop)
        InfoRow("البئر المرتبط", well?.let { "${it.name} (${it.code})" } ?: "-")
        InfoRow("طريقة البيع", well?.saleMethod?.label() ?: "-")
        InfoRow("سعر الوحدة", "${formatMoney(well?.pricePerUnit ?: 0L)} / ${well?.unitName ?: "وحدة"} ${currency.code()}")
        if ((well?.timePricePerUnit ?: 0L) > 0L) {
            InfoRow("سعر الساعة", "${formatMoney(well?.timePricePerUnit ?: 0L)} / ساعة ${currency.code()}")
        }
        InfoRow("معاملات التحويل", "60 دقيقة = 1 ساعة · 1 وحدة = ${well?.conversionFactor ?: 1000} لتر")
    }

    AppCard {
        SectionTitle("ملخص حسابي السريع", Icons.Default.AccountBalanceWallet)
        InfoRow("إجمالي السندات المعتمدة", moneyWithCurrency(stmt.totalBilled, currency))
        InfoRow("المدفوع فعلياً", moneyWithCurrency(stmt.totalPaid, currency), valueColor = Success)
        InfoRow("المتبقي / المديونية", moneyWithCurrency(stmt.totalRemaining, currency), valueColor = if (stmt.totalRemaining > 0) Warning else Success)
        SecondaryButton("فتح ملفي وكشف حسابي وسجل نشاطي", { onNavigate(Routes.MY_PROFILE) }, icon = Icons.Default.AccountCircle)
    }

    QuickGrid(vm, onNavigate, listOf(
        Triple("متابعة العمليات", Routes.OPERATIONS_HUB, Icons.Default.Timeline),
        Triple("ملفي وحساباتي", Routes.MY_PROFILE, Icons.Default.AccountCircle),
        Triple("سنداتي", Routes.VOUCHERS, Icons.Default.Receipt),
        Triple("الإشعارات", Routes.NOTIFICATIONS, Icons.Default.Notifications),
        Triple("الإعدادات", Routes.SETTINGS, Icons.Default.Settings)
    ))

    AppCard(modifier = Modifier.testTag("card_beneficiary_new_request")) {
        SectionTitle("تقديم طلب مياه أو طلب زيادة", Icons.Default.Add)
        ChipSelector(
            WaterRequestType.entries.map { it.label() },
            reqType.label(),
            { lbl ->
                reqType = WaterRequestType.entries.first { it.label() == lbl }
                if (reqType == WaterRequestType.WATER) linkedVoucherId = null
            }
        )
        if (reqType == WaterRequestType.INCREASE) {
            if (approvedWaterVouchers.isEmpty()) {
                Text("يلزم وجود سند مياه معتمد خاص بك أولاً لتقديم طلب زيادة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            } else {
                DropdownPicker(
                    "السند الأصلي المطلوب زيادته",
                    approvedWaterVouchers.map { it.id to "${it.number} · ${it.requestedQty} ${it.unit}" },
                    linkedVoucherId,
                    { linkedVoucherId = it }
                )
            }
        }
        AppTextField(qtyText, { qtyText = it }, "الكمية المطلوبة (يدعم الكسور مثل 0.5)", icon = Icons.Default.Inventory, keyboardType = KeyboardType.Decimal)
        AppTextField(minsText, { minsText = it }, "المدة بالدقائق (اختياري — 60 د = ساعة)", icon = Icons.Default.Timer, keyboardType = KeyboardType.Number)
        AppTextField(litersText, { litersText = it }, "الكمية باللتر (اختياري — 1000 لتر = وحدة)", icon = Icons.Default.WaterDrop, keyboardType = KeyboardType.Number)
        ChipSelector(PaymentMethod.entries.map { it.label() }, method.label(), { lbl -> method = PaymentMethod.entries.first { it.label() == lbl } })
        AppTextField(notes, { notes = it }, "ملاحظات الطلب", maxLines = 2, singleLine = false)
        val previewTotal = vm.calculateWaterOrderExact(well, qtyText, minsText, litersText)
        InfoRow("الإجمالي المحسوب آلياً (غير قابل للتعديل)", moneyWithCurrency(previewTotal, currency), valueColor = MaterialTheme.colorScheme.primary)
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(
                "إرسال الطلب لأمين الصندوق",
                {
                    val e = vm.submitBeneficiaryWaterRequest(reqType, linkedVoucherId, qtyText, minsText, litersText, method, notes, saveAsDraft = false)
                    if (e != null) msg = e else {
                        msg = null; notes = ""; qtyText = "1"; minsText = "0"; litersText = "0"
                        vm.showToast("تم إرسال الطلب إلى أمين الصندوق")
                    }
                },
                modifier = Modifier.weight(1f).testTag("btn_ben_submit_request"),
                icon = Icons.Default.Send
            )
        }
        SecondaryButton(
            "حفظ كمسودة للتعديل لاحقاً",
            {
                val e = vm.submitBeneficiaryWaterRequest(reqType, linkedVoucherId, qtyText, minsText, litersText, method, notes, saveAsDraft = true)
                if (e != null) msg = e else {
                    msg = null; notes = ""
                    vm.showToast("تم حفظ المسودة")
                }
            },
            icon = Icons.Default.Edit
        )
    }

    SectionTitle("طلباتي (${myReqs.size})", Icons.Default.Assignment)
    if (myReqs.isEmpty()) {
        EmptyState("لم تقدّم أي طلبات بعد.", Icons.Default.Assignment)
    } else {
        myReqs.forEach { req ->
            val canEditOrCancel = req.status in setOf(
                WaterRequestStatus.DRAFT,
                WaterRequestStatus.SUBMITTED,
                WaterRequestStatus.UNDER_REVIEW,
                WaterRequestStatus.RETURNED_FOR_EDIT
            )
            AppCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${req.requestNumber} · ${req.requestType.label()}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    StatusChip(req.status.label(), when (req.status) {
                        WaterRequestStatus.APPROVED -> Success
                        WaterRequestStatus.REJECTED, WaterRequestStatus.CANCELLED_BEFORE_APPROVAL -> MaterialTheme.colorScheme.error
                        else -> Warning
                    })
                }
                InfoRow("الكمية / المدة", "${req.requestedQtyDecimal} ${req.unit} · ${req.durationMinutes} د")
                InfoRow("الإجمالي المحسوب", moneyWithCurrency(req.calculatedAmount, currency))
                if (req.returnOrRejectReason.isNotBlank()) InfoRow("ملاحظة / سبب", req.returnOrRejectReason)
                if (req.generatedVoucherId != null) {
                    SecondaryButton("عرض السند المولّد", { vm.selectVoucher(req.generatedVoucherId); onNavigate(Routes.VOUCHER_DETAIL) }, icon = Icons.Default.Receipt)
                }
                if (canEditOrCancel) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                editingReq = req
                                editQty = req.requestedQtyDecimal
                                editMins = req.durationMinutes.toString()
                                editLiters = req.requestedLiters.toString()
                                editMethod = req.paymentMethod
                                editNotes = req.notes
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("تعديل") }
                        OutlinedButton(
                            onClick = {
                                vm.showToast(vm.cancelBeneficiaryWaterRequest(req.id) ?: "تم إلغاء الطلب قبل الاعتماد")
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("إلغاء قبل الاعتماد") }
                    }
                }
            }
        }
    }

    SectionTitle("سنداتي وموقفي التنفيذي (${myVouchers.size})", Icons.Default.Receipt)
    if (myVouchers.isEmpty()) {
        EmptyState("لا توجد سندات صادرة لحسابك بعد.", Icons.Default.Receipt)
    } else {
        myVouchers.forEach { v ->
            val vSessions = s.pumpingSessions.filter { it.voucherId == v.id && it.wellId == v.wellId }
            val pumpState = v.pumpingWorkStatus(
                hasRunningSession = vSessions.any { it.status == "RUNNING" },
                hasPausedSession = vSessions.any { it.status == "PAUSED" }
            )
            AppCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(v.number, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    StatusChip(v.status.label(), Success)
                }
                InfoRow("حالة الضخ / التوزيع", "$pumpState · ${v.deliveryWorkStatus()}")
                InfoRow("المبلغ / المدفوع / المتبقي", "${formatMoney(v.amount)} / ${formatMoney(v.paidAmount)} / ${formatMoney(v.remaining)}")
                SecondaryButton("تفاصيل السند والطباعة", { vm.selectVoucher(v.id); onNavigate(Routes.VOUCHER_DETAIL) }, icon = Icons.Default.Visibility)
            }
        }
    }

    if (editingReq != null) {
        val req = editingReq!!
        AlertDialog(
            onDismissRequest = { editingReq = null },
            title = { Text("تعديل الطلب قبل الاعتماد (${req.requestNumber})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTextField(editQty, { editQty = it }, "الكمية (يدعم الكسور)", keyboardType = KeyboardType.Decimal)
                    AppTextField(editMins, { editMins = it }, "المدة بالدقائق", keyboardType = KeyboardType.Number)
                    AppTextField(editLiters, { editLiters = it }, "اللترات", keyboardType = KeyboardType.Number)
                    ChipSelector(PaymentMethod.entries.map { it.label() }, editMethod.label(), { l -> editMethod = PaymentMethod.entries.first { it.label() == l } })
                    AppTextField(editNotes, { editNotes = it }, "ملاحظات")
                    InfoRow("الإجمالي المحدّث", moneyWithCurrency(vm.calculateWaterOrderExact(well, editQty, editMins, editLiters), currency))
                }
            },
            confirmButton = {
                Button(onClick = {
                    val e = vm.editBeneficiaryWaterRequest(req.id, editQty, editMins, editLiters, editMethod, editNotes, submitNow = true)
                    vm.showToast(e ?: "تم تعديل الطلب وإعادة إرساله")
                    if (e == null) editingReq = null
                }) { Text("حفظ التعديل") }
            },
            dismissButton = { TextButton(onClick = { editingReq = null }) { Text("إلغاء") } }
        )
    }
}

/* ============================ لوحة المطوّر ================================ */
@Composable
fun DeveloperScreen(vm: AppViewModel, onNavigate: (String) -> Unit) {
    val s by vm.state.collectAsState()
    var orgName by remember { mutableStateOf("") }
    var orgCode by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    FormScreen("لوحة المطوّر وإدارة المنصة", "إدارة النظام العام دون صلاحيات مالية تشغيلية تلقائية على الآبار") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("المؤسسات", s.organizations.size.toString(), Icons.Default.Business, Modifier.weight(1f), onClick = { if (vm.canNavigate(Routes.WELLS)) onNavigate(Routes.WELLS) })
            StatCard("الآبار", s.wells.size.toString(), Icons.Default.WaterDrop, Modifier.weight(1f), onClick = { if (vm.canNavigate(Routes.WELLS)) onNavigate(Routes.WELLS) })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("الحسابات", s.users.size.toString(), Icons.Default.People, Modifier.weight(1f), onClick = { if (vm.canNavigate(Routes.EMPLOYEES)) onNavigate(Routes.EMPLOYEES) })
            StatCard("الدعوات", s.invitations.size.toString(), Icons.Default.QrCode, Modifier.weight(1f), onClick = { if (vm.canNavigate(Routes.INVITES)) onNavigate(Routes.INVITES) })
        }
        val focusManager = LocalFocusManager.current
        AppCard {
            SectionTitle("إدارة المؤسسات", Icons.Default.Business)
            AppTextField(orgName, { orgName = it }, "اسم المؤسسة / الجمعية", icon = Icons.Default.Business, imeAction = ImeAction.Next, onImeAction = { focusManager.moveFocus(FocusDirection.Down) })
            AppTextField(orgCode, { orgCode = it }, "رمز المؤسسة (اختياري)", icon = Icons.Default.Key, imeAction = ImeAction.Done, onImeAction = { focusManager.clearFocus() }, autoCorrect = false)
            if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (!vm.buttonAllowed("إنشاء مؤسسة")) {
                Text("لا تملك صلاحية إنشاء مؤسسة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            } else PrimaryButton("إنشاء مؤسسة", {
                val e = vm.createOrganization(orgName, orgCode)
                if (e != null) msg = e else { msg = "تم إنشاء المؤسسة"; orgName = ""; orgCode = "" }
            }, icon = Icons.Default.Add)
            s.organizations.forEach { org ->
                InfoRow(org.code, "${org.name}${if (org.workspaceId.isNotBlank()) " · ${org.workspaceId}" else ""}")
            }
        }
        val cloudStatus by vm.cloudStatus.collectAsState()
        val inviteSyncErr by vm.cloudInviteSyncError.collectAsState()
        LaunchedEffect(inviteSyncErr) {
            inviteSyncErr?.let { err ->
                vm.showToast(err)
                vm.clearCloudInviteSyncError()
            }
        }
        AppCard {
            var hostingBusy by remember { mutableStateOf(false) }
            var hostingMsg by remember { mutableStateOf<String?>(null) }
            SectionTitle("الاستضافة السحابية ومساحة العمل التلقائية", Icons.Default.CloudDone)
            Text(
                "عند تسجيل دخولك السحابي وإنشاء المؤسسة والبئر، يتم تأسيس مساحة العمل وربطها بالاستضافة تلقائياً دون إدخال أي معرّف يدوياً.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (s.organizations.isEmpty()) {
                Text("أنشئ مؤسسة أولاً لتأسيس مساحة العمل المرتبطة بها.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                s.organizations.forEach { org ->
                    val wsLabel = org.workspaceId.ifBlank { cloudStatus.workspaceId ?: "غير مربوطة بعد" }
                    InfoRow("مساحة عمل (${org.name})", wsLabel)
                }
                PrimaryButton(
                    text = if (hostingBusy) "جارٍ تأسيس/ربط الاستضافة..." else "تفعيل / ربط الاستضافة تلقائياً للمؤسسة",
                    onClick = {
                        hostingBusy = true
                        hostingMsg = null
                        vm.cloudEnsureDeveloperHosting(s.organizations.firstOrNull()?.id) { err ->
                            hostingBusy = false
                            hostingMsg = err ?: "تم ربط المؤسسة والآبار بمساحة العمل السحابية بنجاح"
                            vm.showToast(if (err == null) hostingMsg else "تعذر ربط الاستضافة — راجع التفاصيل في بطاقة الاستضافة")
                        }
                    },
                    modifier = Modifier.testTag("btn_dev_auto_hosting"),
                    enabled = !hostingBusy,
                    icon = Icons.Default.CloudUpload
                )
            }
            if (cloudStatus.workspaceId != null) {
                SecondaryButton(
                    text = "فحص الاتصال الفعلي بخادم Firestore",
                    onClick = {
                        hostingBusy = true
                        vm.cloudVerifyConnectivity { err ->
                            hostingBusy = false
                            hostingMsg = err ?: "الخادم متصل ويعمل بنجاح"
                            vm.showToast(hostingMsg)
                        }
                    },
                    modifier = Modifier.testTag("btn_dev_verify_server"),
                    enabled = !hostingBusy,
                    icon = Icons.Default.VerifiedUser
                )
            }
            hostingMsg?.let {
                Text(
                    it,
                    color = if (it.startsWith("تم") || it.startsWith("الخادم")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (vm.role == Role.DEVELOPER) CloudSyncCard(vm)
        AppCard {
            SectionTitle("إدارة المنصة", Icons.Default.AdminPanelSettings)
            PrimaryButton("الآبار وإعداداتها", { onNavigate(Routes.WELLS) }, icon = Icons.Default.WaterDrop)
            PrimaryButton("إدارة دعوات المديرين", { onNavigate(Routes.INVITES) }, icon = Icons.Default.QrCode)
            PrimaryButton("سجل التدقيق", { onNavigate(Routes.AUDIT) }, icon = Icons.Default.History)
            PrimaryButton("الإعدادات وإعادة الضبط", { onNavigate(Routes.SETTINGS) }, icon = Icons.Default.Settings)
        }
        DeviceChangeRequestsSection(vm)
        var selectedRole by remember { mutableStateOf(Role.TREASURER) }
        AppCard {
            SectionTitle("التحكم في صفحات التطبيق حسب الدور", Icons.Default.AdminPanelSettings)
            Text("اختر الدور لتفعيل أو تعطيل صفحاته المسموحة. التعطيل يمنع الوصول من القائمة والمنطق الداخلي فوراً.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DropdownPicker("الدور المستهدف", (operationalRoles + Role.BENEFICIARY).map { it to it.label() }, selectedRole, { selectedRole = it })
            val roleMap = s.roleFeatures[selectedRole.name].orEmpty()
            val roleAllowedRoutes = roleRoutes[selectedRole].orEmpty()
            allScreens.filter { it.showInDrawer && it.route in roleAllowedRoutes }.forEach { def ->
                val enabledForRole = (s.features[def.route] != false) && (roleMap[def.route] != false)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(def.title, style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = enabledForRole, onCheckedChange = {
                        vm.toggleRoleFeature(selectedRole, def.route, it)?.let { err -> vm.showToast(err) }
                    })
                }
            }
        }
        AppCard {
            SectionTitle("التحكم العام في الواجهات على مستوى المنصة", Icons.Default.Settings)
            Text("التعطيل يخفي الواجهة لجميع الأدوار ويمنع الوصول المباشر دون حذف البيانات.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            allScreens.filter { it.showInDrawer }.forEach { def ->
                val lockCore = def.route in setOf(Routes.DEVELOPER, Routes.SETTINGS, Routes.AUDIT, Routes.INVITES)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(def.title, style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = s.features[def.route] != false,
                        enabled = !lockCore,
                        onCheckedChange = { vm.toggleFeature(def.route, it) }
                    )
                }
            }
        }
        AppCard {
            SectionTitle("النسخ الاحتياطي", Icons.Default.Backup)
            Text("تُنشأ نسخة رجوع تلقائية قبل أي إعادة ضبط أو استعادة، ويمكنك أخذ نسخة يدوية في أي وقت.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.settings.lastBackupAt > 0L) InfoRow("آخر نسخة", formatTime(s.settings.lastBackupAt))
            PrimaryButton("إنشاء نسخة احتياطية الآن", { vm.showToast(vm.createManualBackup() ?: "تم إنشاء النسخة الاحتياطية بنجاح") }, icon = Icons.Default.Backup)
            s.backups.forEach { b ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${formatTime(b.at)} · ${b.actorName}", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.showToast(vm.restoreBackup(b.id) ?: "تمت الاستعادة") }) { Text("استعادة") }
                }
            }
            if (s.backups.isEmpty()) Text("لا توجد نسخ رجوع بعد.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DeletedSettingsBin(vm)
            DatabaseTransferActions(vm)
        }
    }
}

/* =============================== الدعوات ================================== */
@Composable
fun InvitesScreen(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    val isDev = vm.role == Role.DEVELOPER
    var targetName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var orgId by remember { mutableStateOf(s.organizations.firstOrNull()?.id ?: "") }
    val orgWells = s.wells.filter { it.orgId == orgId }
    var wellId by remember { mutableStateOf(vm.wellId ?: orgWells.firstOrNull()?.id ?: "") }
    var allowCreate by remember { mutableStateOf(false) }
    var staffRole by remember { mutableStateOf(Role.ACCOUNTANT) }
    var selectedPerms by remember { mutableStateOf(managerAssignablePermissions.toSet()) }
    var msg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(s.organizations.size) {
        if (orgId.isBlank() || s.organizations.none { it.id == orgId }) {
            orgId = s.organizations.firstOrNull()?.id ?: ""
        }
    }
    LaunchedEffect(orgId, orgWells.size) {
        if (isDev && orgWells.none { it.id == wellId }) {
            wellId = orgWells.firstOrNull()?.id ?: ""
        }
    }

    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
    val context = LocalContext.current
    val cloudStatus by vm.cloudStatus.collectAsState()
    val cloudInviteErr by vm.cloudInviteSyncError.collectAsState()
    LaunchedEffect(cloudInviteErr) {
        cloudInviteErr?.let { err ->
            vm.showToast(err)
            vm.clearCloudInviteSyncError()
        }
    }

    val visible = s.invitations.filter {
        isDev || (vm.role == Role.MANAGER && it.wellId == vm.wellId && it.role != Role.MANAGER && it.role != Role.DEVELOPER)
    }
    val canCreate = if (isDev) vm.canCreateManagerInvite() else vm.canCreateStaffInvite()
    val denialReason = vm.inviteFormDenialReason()

    FormScreen("إدارة الدعوات", "واجهة محصورة بحسابي المطوّر والمدير فقط — التحقق من الرمز والهاتف والصلاحية") {
        val inviteFocusManager = LocalFocusManager.current
        AppCard {
            SectionTitle(if (isDev) "إنشاء دعوة مدير" else "إنشاء دعوة موظف إلى بئرك", Icons.Default.QrCode)
            AppTextField(targetName, { targetName = it }, if (isDev) "اسم المدير المدعو" else "اسم الموظف المدعو", icon = Icons.Default.Person, imeAction = ImeAction.Next, onImeAction = { inviteFocusManager.moveFocus(FocusDirection.Down) })
            AppTextField(phone, { phone = it }, "رقم هاتف المدعو (مطابقة إلزامية)", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done, onImeAction = { inviteFocusManager.clearFocus() }, autoCorrect = false)
            if (isDev) {
                if (s.organizations.isEmpty()) {
                    Text("أنشئ مؤسسة أولاً من لوحة المطوّر قبل إنشاء دعوة مدير.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } else {
                    DropdownPicker("المؤسسة", s.organizations.map { it.id to it.name }, orgId, { orgId = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = allowCreate, onCheckedChange = { allowCreate = it })
                    Text("تفويض إنشاء بئر داخل المؤسسة", style = MaterialTheme.typography.bodyMedium)
                }
                if (!allowCreate) {
                    if (orgWells.isEmpty()) {
                        Text("لا توجد آبار في هذه المؤسسة بعد — أنشئ بئراً أو فعّل خيار التفويض.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    } else {
                        DropdownPicker("البئر الذي سيديره", orgWells.map { it.id to "${it.name} (${it.code})" }, wellId, { wellId = it })
                    }
                }
                SectionTitle("الصلاحيات المسموحة للمدير (${selectedPerms.size})", Icons.Default.Security)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { selectedPerms = managerAssignablePermissions.toSet() }) { Text("تحديد الكل") }
                    TextButton(onClick = {
                        selectedPerms = setOf(Perm.MANAGE_WELLS, Perm.MANAGE_INVITES, Perm.VIEW_INVITES, Perm.CANCEL_INVITE, Perm.MANAGE_BENEFICIARIES)
                    }) { Text("الصلاحيات الأساسية") }
                }
                managerAssignablePermissions.forEach { perm ->
                    val checked = perm in selectedPerms
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(perm.label(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Checkbox(checked = checked, onCheckedChange = { on ->
                            selectedPerms = if (on) selectedPerms + perm else selectedPerms - perm
                        })
                    }
                }
            } else {
                DropdownPicker("الدور", operationalRoles.filter { it != Role.MANAGER }.map { it to it.label() }, staffRole, { staffRole = it })
                InfoRow("البئر", vm.currentWell?.let { "${it.name} (${it.code})" } ?: "-")
            }
            if (cloudStatus.workspaceId == null) {
                Text(
                    "ملاحظة: الجهاز غير مربوط بمساحة عمل سحابية حالياً؛ ستُحفظ الدعوة محلياً ولن تصل لهاتف آخر إلا بعد ربط الاستضافة السحابية.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Warning
                )
            }
            if (msg != null) Text(msg ?: "", color = if (msg!!.startsWith("تم")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (!canCreate) {
                Text(denialReason ?: "لا تملك صلاحية إنشاء الدعوات.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            } else PrimaryButton(if (isDev) "إنشاء دعوة مدير" else "إنشاء دعوة فريدة", {
                val e = if (isDev) vm.createManagerInvite(orgId, if (allowCreate) null else wellId, phone, allowCreate, targetName, selectedPerms.toList())
                else vm.createStaffInvite(phone, staffRole, targetName, vm.wellId)
                if (e != null) msg = e else {
                    msg = if (cloudStatus.workspaceId != null) {
                        "تم إنشاء الدعوة ورفعها للخادم — شارك الرمز أو الرابط المباشر مع المدعو"
                    } else {
                        "تم إنشاء الدعوة محلياً — انسخ الرمز أو فعّل الاستضافة السحابية لمشاركتها عبر الأجهزة"
                    }
                    phone = ""
                    targetName = ""
                }
            }, icon = Icons.Default.Send)
        }
        SectionTitle("الدعوات (${visible.size})", Icons.Default.ListAlt)
        if (visible.isEmpty()) EmptyState("لا توجد دعوات في نطاق صلاحيتك.", Icons.Default.QrCode)
        visible.sortedByDescending { it.createdAt }.forEach { inv ->
            val directLink = inv.inviteLink.ifBlank { InviteLinks.buildInviteUrl(inv.id) }
            val orgName = s.organizations.firstOrNull { it.id == inv.orgId }?.name ?: "-"
            val wellLabel = s.wells.firstOrNull { it.id == inv.wellId }?.name ?: "تفويض إنشاء"
            AppCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    SelectionContainer {
                        Text(inv.code, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    StatusChip(inv.status.label(), when (inv.status) {
                        InviteStatus.PENDING -> Warning
                        InviteStatus.ACCEPTED -> Success
                        else -> MaterialTheme.colorScheme.error
                    })
                }
                if (inv.targetName.isNotBlank()) InfoRow("الاسم", inv.targetName)
                InfoRow("الهاتف", inv.phone)
                InfoRow("الدور", inv.role.label())
                InfoRow("النوع", inv.type.label())
                InfoRow("البئر / المؤسسة", "$wellLabel / $orgName")
                Text("الرابط المباشر للدعوة:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer {
                    Text(directLink, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (inv.workspaceId.isNotBlank()) {
                    InfoRow("مساحة العمل السحابية", inv.workspaceId)
                }
                if (inv.role == Role.MANAGER) {
                    val permsText = if (inv.allowedPermissions.isEmpty()) "القياسية للمدير"
                    else "${inv.allowedPermissions.size} صلاحيات: " + inv.allowedPermissions.take(3).mapNotNull { runCatching { Perm.valueOf(it).label() }.getOrNull() }.joinToString("، ")
                    InfoRow("الصلاحيات المسموحة", permsText)
                }
                InfoRow("تنتهي في", formatTime(inv.expiresAt))
                InfoRow("محاولات", inv.attempts.size.toString())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(
                        "نسخ الرمز",
                        {
                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(inv.code))
                            vm.showToast("تم نسخ رمز الدعوة: ${inv.code}")
                        },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.ContentCopy
                    )
                    SecondaryButton(
                        "نسخ الرابط",
                        {
                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(directLink))
                            vm.showToast("تم نسخ رابط الدعوة المباشر")
                        },
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.Link
                    )
                }
                PrimaryButton(
                    "مشاركة الدعوة (الرمز والرابط)",
                    {
                        val shareText = buildString {
                            appendLine("دعوة انضمام إلى منظومة إدارة المياه ($orgName)")
                            appendLine("الدور: ${inv.role.label()} · البئر: $wellLabel")
                            appendLine("رمز الدعوة: ${inv.code}")
                            appendLine("الرابط المباشر: $directLink")
                            append("الفتح داخل التطبيق: ${InviteLinks.buildAppSchemeUrl(inv.id)}")
                        }
                        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, shareText)
                        }
                        context.startActivity(android.content.Intent.createChooser(intent, "مشاركة الدعوة"))
                    },
                    icon = Icons.Default.Share
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (inv.status == InviteStatus.PENDING && vm.canCancelInvite(inv)) {
                        SecondaryButton("إلغاء الدعوة", { vm.showToast(vm.cancelInvite(inv.id) ?: "تم الإلغاء") }, modifier = Modifier.weight(1f), icon = Icons.Default.Cancel)
                    }
                    if (inv.status != InviteStatus.ACCEPTED && vm.canReissueInvite(inv)) {
                        SecondaryButton("إعادة إصدار الدعوة", { vm.showToast(vm.reissueInvite(inv.id) ?: "تمت إعادة إصدار الدعوة برمز جديد") }, modifier = Modifier.weight(1f), icon = Icons.Default.Refresh)
                    }
                }
            }
        }
    }
}

/* ============================ الآبار والإعداد ============================== */
@Composable
fun WellsScreen(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var orgId by remember { mutableStateOf(s.organizations.firstOrNull()?.id ?: "") }
    var location by remember { mutableStateOf("") }
    var managerName by remember { mutableStateOf("") }
    var managerPhone by remember { mutableStateOf("") }
    var energy by remember { mutableStateOf(EnergyType.DIESEL) }
    var sale by remember { mutableStateOf(SaleMethod.QUANTITY) }
    var currency by remember { mutableStateOf(Currency.YER) }
    var price by remember { mutableStateOf("1000") }
    var timePrice by remember { mutableStateOf("0") }
    var unit by remember { mutableStateOf("خزان") }
    var msg by remember { mutableStateOf<String?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editWell by remember { mutableStateOf<Well?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    val wells = (if (vm.role == Role.DEVELOPER) s.wells else s.wells.filter { w -> s.memberships.any { it.userId == vm.session?.userId && it.wellId == w.id } })
        .filter { w -> searchQuery.isBlank() || listOf(w.name, w.code, w.location, w.managerName, w.managerPhone).any { it.contains(searchQuery.trim(), true) } }
    FormScreen(
        "الآبار وإعداد المنظومة",
        "كل بئر وحدة تشغيلية ومالية مستقلة — عزل تام للبيانات",
        fab = {
            if (vm.buttonAllowed("حفظ البئر واعتماده")) FloatingActionButton(
                onClick = { msg = null; showAddDialog = true },
                containerColor = MaterialTheme.colorScheme.primary
            ) { Icon(Icons.Default.Add, contentDescription = "إضافة بئر") }
        }
    ) {
        DataSearchField(searchQuery, { searchQuery = it }, "ابحث باسم البئر أو الرمز أو الموقع أو المدير")
        SectionTitle("الآبار (${wells.size})", Icons.Default.WaterDrop)
        wells.forEach { w ->
            AppCard {
                SectionTitle(w.name, Icons.Default.WaterDrop)
                InfoRow("الرمز", w.code)
                InfoRow("المدير الثابت", w.managerName)
                InfoRow("الطاقة / البيع", "${w.energy.label()} · ${w.saleMethod.label()}")
                InfoRow("سعر الوحدة", "${formatMoney(w.pricePerUnit)} / ${w.unitName} ${w.currency.code()}")
                if (w.timePricePerUnit > 0L) {
                    InfoRow("سعر الساعة", "${formatMoney(w.timePricePerUnit)} / ساعة ${w.currency.code()}")
                }
                SecondaryButton("تعديل الإعدادات والبيانات الثابتة", { editWell = w }, icon = Icons.Default.Edit)
            }
        }
    }
    if (showAddDialog) AlertDialog(
        onDismissRequest = { showAddDialog = false },
        title = { Text("إنشاء بئر / اعتماد إنشائه") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppTextField(name, { name = it }, "اسم البئر", icon = Icons.Default.WaterDrop)
                AppTextField(code, { code = it }, "رمز البئر", icon = Icons.Default.Key)
                DropdownPicker("المؤسسة", s.organizations.map { it.id to it.name }, orgId, { orgId = it })
                AppTextField(location, { location = it }, "الموقع", icon = Icons.Default.Place)
                AppTextField(managerName, { managerName = it }, "اسم المدير الثابت", icon = Icons.Default.Person)
                AppTextField(managerPhone, { managerPhone = it }, "هاتف المدير", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
                DropdownPicker("نوع الطاقة", EnergyType.entries.map { it to it.label() }, energy, { energy = it })
                DropdownPicker("طريقة البيع", SaleMethod.entries.map { it to it.label() }, sale, { sale = it })
                DropdownPicker("العملة", Currency.entries.map { it to it.code() }, currency, { currency = it })
                AppTextField(price, { price = it }, "سعر الوحدة (بالكمية)", icon = Icons.Default.Paid, keyboardType = KeyboardType.Decimal)
                AppTextField(timePrice, { timePrice = it }, "سعر الساعة (للبيع بالوقت أو المختلط)", icon = Icons.Default.Timer, keyboardType = KeyboardType.Decimal)
                AppTextField(unit, { unit = it }, "وحدة الكمية", icon = Icons.Default.Inventory)
                Text("القاعدة المعتمدة: 60 دقيقة = 1 ساعة، و1 وحدة = 1000 لتر.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                val e = vm.createWell(name, code, orgId, location, managerName, managerPhone, energy, sale, currency, price, unit, timePrice)
                if (e != null) msg = e else {
                    msg = null; name = ""; code = ""; timePrice = "0"
                    showAddDialog = false
                    vm.showToast("تم اعتماد البئر وظهر مباشرة في القائمة")
                }
            }, enabled = s.organizations.isNotEmpty()) { Text("حفظ البئر واعتماده") }
        },
        dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("إلغاء") } }
    )
    if (editWell != null) WellEditDialog(vm, editWell!!) { editWell = null }
}
@Composable
private fun WellEditDialog(vm: AppViewModel, well: Well, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(well.name) }
    var managerName by remember { mutableStateOf(well.managerName) }
    var managerPhone by remember { mutableStateOf(well.managerPhone) }
    var location by remember { mutableStateOf(well.location) }
    var energy by remember { mutableStateOf(well.energy) }
    var sale by remember { mutableStateOf(well.saleMethod) }
    var currency by remember { mutableStateOf(well.currency) }
    var price by remember { mutableStateOf(formatMoney(well.pricePerUnit)) }
    var timePrice by remember { mutableStateOf(formatMoney(well.timePricePerUnit)) }
    var unit by remember { mutableStateOf(well.unitName) }
    var msg by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("تعديل بيانات البئر الثابتة") }, text = {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppTextField(name, { name = it }, "اسم البئر")
            AppTextField(managerName, { managerName = it }, "المدير الثابت")
            AppTextField(managerPhone, { managerPhone = it }, "هاتف المدير", keyboardType = KeyboardType.Phone)
            AppTextField(location, { location = it }, "الموقع")
            DropdownPicker("الطاقة", EnergyType.entries.map { it to it.label() }, energy, { energy = it })
            DropdownPicker("البيع", SaleMethod.entries.map { it to it.label() }, sale, { sale = it })
            DropdownPicker("العملة", Currency.entries.map { it to it.code() }, currency, { currency = it })
            AppTextField(price, { price = it }, "سعر الوحدة", keyboardType = KeyboardType.Decimal)
            AppTextField(timePrice, { timePrice = it }, "سعر الساعة (للزمني/المختلط)", keyboardType = KeyboardType.Decimal)
            AppTextField(unit, { unit = it }, "الوحدة")
            if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = {
        Button(onClick = {
            val updated = well.copy(name = name, managerName = managerName, managerPhone = managerPhone,
                location = location, energy = energy, saleMethod = sale, currency = currency,
                pricePerUnit = parseMoney(price), timePricePerUnit = parseMoney(timePrice), unitName = unit)
            val e = vm.updateWell(updated)
            if (e != null) msg = e else { vm.showToast("تم حفظ بيانات البئر والمدير"); onDismiss() }
        }) { Text("حفظ") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}

/* ============================== المستفيدون ================================ */
@Composable
fun BeneficiariesScreen(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    val list = vm.beneficiaries().filter { b -> query.isBlank() || listOf(b.name, b.phone, b.address, b.notes).any { it.contains(query.trim(), true) } }
    FormScreen(
        "المستفيدون",
        "بيانات مرتبطة بالبئر الحالي فقط",
        fab = {
            if (vm.allowed(Res.BENEFICIARY, Cap.CREATE)) FloatingActionButton(
                onClick = { msg = null; showAddDialog = true },
                containerColor = MaterialTheme.colorScheme.primary
            ) { Icon(Icons.Default.Add, contentDescription = "إضافة مستفيد") }
        }
    ) {
        DataSearchField(query, { query = it }, "ابحث بالاسم أو الهاتف أو العنوان")
        if (list.isEmpty()) EmptyState("لا يوجد مستفيدون مطابقون.", Icons.Default.People)
        list.forEach { b ->
            val bs = s.vouchers.filter { it.beneficiaryId == b.id && it.wellId == vm.wellId }
            val due = bs.sumOf { it.remaining }
            AppCard {
                SectionTitle(b.name, Icons.Default.Person)
                InfoRow("الهاتف", b.phone.ifBlank { "-" })
                InfoRow("السندات", bs.size.toString())
                InfoRow("المتبقي / الدين", moneyWithCurrency(due, vm.currentWell?.currency ?: Currency.YER))
                if (vm.allowed(Res.BENEFICIARY, Cap.ARCHIVE)) SecondaryButton("أرشفة المستفيد", { vm.showToast(vm.archiveBeneficiary(b.id) ?: "تمت الأرشفة") }, icon = Icons.Default.Archive)
            }
        }
    }
    if (showAddDialog) AlertDialog(
        onDismissRequest = { showAddDialog = false },
        title = { Text("إضافة مستفيد") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppTextField(name, { name = it }, "الاسم", icon = Icons.Default.Person)
                AppTextField(phone, { phone = it }, "الهاتف", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
                AppTextField(address, { address = it }, "العنوان", icon = Icons.Default.Place)
                AppTextField(notes, { notes = it }, "ملاحظات")
                if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = {
                val e = vm.addBeneficiary(name, phone, address, notes)
                if (e != null) msg = e else {
                    name = ""; phone = ""; address = ""; notes = ""; msg = null
                    showAddDialog = false
                    vm.showToast("تم الحفظ وظهور المستفيد في القائمة")
                }
            }) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("إلغاء") } }
    )
}
/* ========================= الموظفون والصلاحيات ============================ */
@Composable
fun EmployeesScreen(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    val members = vm.members().filter { m ->
        val u = s.users.firstOrNull { it.id == m.userId }
        searchQuery.isBlank() || listOf(u?.name.orEmpty(), u?.phone.orEmpty(), m.role.label(), m.status.name, m.userId).any { it.contains(searchQuery.trim(), true) }
    }
    FormScreen("الموظفون والصلاحيات", "فصل الدور عن العضوية وعن صالحية العرض والتنفيذ والاعتماد") {
        DataSearchField(searchQuery, { searchQuery = it }, "ابحث باسم الموظف أو الهاتف أو الدور")
        AppCard {
            SectionTitle("ضابط الفصل", Icons.Default.Security)
            Text("لا يُدمج المحاسب مع أمين الصندوق، ولجنة الرقابة جهة رقابية فقط، ولا يمكن ترقية أي حساب إلى مطوّر.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        members.forEach { m ->
            val u = s.users.firstOrNull { it.id == m.userId }
            AppCard {
                SectionTitle(u?.name ?: m.userId, Icons.Default.Person)
                InfoRow("الهاتف", u?.phone ?: "-")
                InfoRow("الدور", m.role.label())
                InfoRow("الحالة", if (m.status == MembershipStatus.ACTIVE) "فعالة" else "موقوفة")
                DropdownPicker("تغيير الدور", operationalRoles.map { it to it.label() }, m.role, { vm.showToast(vm.changeMemberRole(m.id, it) ?: "تم تغيير الدور") })
                SecondaryButton(if (m.status == MembershipStatus.ACTIVE) "إيقاف العضوية" else "تفعيل العضوية",
                    { vm.showToast(vm.setMemberActive(m.id, m.status != MembershipStatus.ACTIVE) ?: "تم التحديث") },
                    icon = if (m.status == MembershipStatus.ACTIVE) Icons.Default.Cancel else Icons.Default.Check)
            }
        }
        AppCard {
            SectionTitle("إرسال دعوة موظف", Icons.Default.QrCode)
            Text("يتم ذلك من واجهة الدعوات المخصصة للمدير.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/* =============================== الإشعارات ================================ */
@Composable
fun NotificationsScreen(vm: AppViewModel) {
    var searchQuery by remember { mutableStateOf("") }
    val list = vm.notifications().filter { n -> searchQuery.isBlank() || listOf(n.title, n.body).any { it.contains(searchQuery.trim(), true) } }
    FormScreen("مركز الإشعارات", "إشعارات مصفّاة حسب الدور والبئر — لا تُعرض البيانات المالية لغير المخول") {
        DataSearchField(searchQuery, { searchQuery = it }, "ابحث في عنوان الإشعار أو محتواه")
        if (list.isEmpty()) EmptyState("لا توجد إشعارات.", Icons.Default.Notifications)
        list.forEach { n ->
            val read = vm.session?.userId in n.readBy
            AppCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(n.title, style = MaterialTheme.typography.titleMedium, color = if (read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                    if (!read) StatusChip("جديد", Warning)
                }
                Text(n.body, style = MaterialTheme.typography.bodyMedium)
                InfoRow("الوقت", formatTime(n.createdAt))
                if (!read) TextButton(onClick = { vm.markNotificationRead(n.id) }) { Text("تحديد كمقروء") }
            }
        }
    }
}

/* ============================== سجل التدقيق ============================== */
@Composable
fun AuditScreen(vm: AppViewModel) {
    val list = vm.auditEntries()
    var kind by remember { mutableStateOf("ملاحظة") }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var evidence by remember { mutableStateOf("") }
    var recommendation by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("الكل") }
    var reportTitle by remember { mutableStateOf("") }
    var reportPeriod by remember { mutableStateOf(todayOnly(nowMillis())) }
    var msg by remember { mutableStateOf<String?>(null) }
    var evidenceFor by remember { mutableStateOf<String?>(null) }
    var evidenceText by remember { mutableStateOf("") }
    var detailFor by remember { mutableStateOf<String?>(null) }
    var showDocuments by remember { mutableStateOf(false) }
    var showTrail by remember { mutableStateOf<String?>(null) }
    FormScreen("لوحة الرقابة والتفتيش", "مراجعة مستقلة للقراءة فقط — الملاحظة لا تعدّل العملية الأصلية ولا تلغيها") {
        if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

        AppCard {
            SectionTitle("بحث وتصفية", Icons.Default.Search)
            AppTextField(query, { query = it }, "بحث في الملاحظات والسجلات", icon = Icons.Default.Search)
            ChipSelector(listOf("الكل", "ملاحظة", "مخالفة", "توصية", "تقرير رقابي"), filter, { filter = it })
        }

        if (vm.buttonAllowed("تسجيل ملاحظة رقابية") || vm.buttonAllowed("تسجيل مخالفة") || vm.buttonAllowed("رفع توصية")) AppCard {
            SectionTitle("تسجيل ملاحظة / مخالفة / توصية", Icons.Default.FactCheck)
            ChipSelector(listOf("ملاحظة", "مخالفة", "تقرير رقابي", "توصية"), kind, { kind = it })
            AppTextField(title, { title = it }, "العنوان")
            AppTextField(body, { body = it }, "التفاصيل", maxLines = 3, singleLine = false)
            AppTextField(evidence, { evidence = it }, "إرفاق دليل أو مستند (وصف/رقم)")
            if (kind == "توصية") AppTextField(recommendation, { recommendation = it }, "نص التوصية")
            val label = when (kind) {
                "مخالفة" -> "تسجيل مخالفة"
                "توصية" -> "رفع توصية"
                else -> "تسجيل ملاحظة رقابية"
            }
            if (vm.buttonAllowed(label)) PrimaryButton(label, {
                val e = vm.addAuditNote(kind, title, body, "", evidence, recommendation)
                if (e != null) msg = e else { msg = null; title = ""; body = ""; evidence = ""; recommendation = ""; vm.showToast("سُجّلت دون تعديل أي سجل أصلي") }
            }, icon = Icons.Default.Add)
        }

        AppCard {
            SectionTitle("الملاحظات والمخالفات (${vm.auditNotes().size})", Icons.Default.ListAlt)
            val shown = vm.searchAuditNotes(query).filter { filter == "الكل" || it.kind == filter }
            if (shown.isEmpty()) EmptyState("لا توجد ملاحظات مطابقة.", Icons.Default.FactCheck)
            shown.take(20).forEach { n ->
                AppCard {
                    InfoRow("${n.kind} · ${n.title}", formatTime(n.createdAt))
                    InfoRow("الدليل / المستند", n.attachment.ifBlank { "-" })
                    if (n.recommendation.isNotBlank()) InfoRow("التوصية", n.recommendation)
                    Text(n.body, style = MaterialTheme.typography.bodySmall)
                    if (vm.buttonAllowed("إرفاق دليل أو مستند")) SecondaryButton("إرفاق دليل أو مستند", {
                        evidenceFor = n.id; evidenceText = n.attachment
                    }, icon = Icons.Default.AttachFile)
                }
            }
        }

        if (vm.buttonAllowed("إعداد تقرير رقابي")) AppCard {
            SectionTitle("إعداد تقرير رقابي", Icons.Default.Summarize)
            AppTextField(reportTitle, { reportTitle = it }, "عنوان التقرير")
            AppTextField(reportPeriod, { reportPeriod = it }, "الفترة")
            PrimaryButton("إعداد تقرير رقابي", {
                val e = vm.prepareAuditReport(reportTitle, reportPeriod)
                if (e != null) msg = e else { msg = null; reportTitle = ""; vm.showToast("أُعدّ التقرير من السجلات الفعلية") }
            }, icon = Icons.Default.Summarize)
            vm.auditReports().sortedByDescending { it.createdAt }.forEach { r ->
                AppCard {
                    InfoRow(r.title, r.period)
                    InfoRow("ملاحظات / مخالفات", "${r.notes} / ${r.violations}")
                    r.lines.take(6).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (vm.buttonAllowed("تصدير التقرير")) Button(onClick = { vm.showToast(vm.exportAuditReport(r.id) ?: "تعذر التصدير") }, modifier = Modifier.weight(1f)) { Text("تصدير التقرير") }
                        if (vm.buttonAllowed("طباعة التقرير")) Button(onClick = { vm.showToast(vm.printAuditReport(r.id) ?: "تعذرت الطباعة") }, modifier = Modifier.weight(1f)) { Text("طباعة التقرير") }
                    }
                }
            }
        }

        AppCard {
            SectionTitle("متابعة السندات ومراجعة الإيرادات والمصروفات", Icons.Default.Receipt)
            InfoRow("السندات", vm.reviewVouchers().size.toString())
            InfoRow("حركات الصندوق", vm.reviewPayments().size.toString())
            InfoRow("رصيد الصندوق", moneyWithCurrency(vm.boxBalance(), vm.currentWell?.currency ?: Currency.YER))
            if (vm.buttonAllowed("عرض")) SecondaryButton(if (showDocuments) "إخفاء المستندات" else "عرض المستندات", { showDocuments = !showDocuments }, icon = Icons.Default.Folder)
            if (showDocuments) vm.reviewVouchers().take(8).forEach { v ->
                AppCard {
                    InfoRow(v.number, v.status.label())
                    InfoRow("المرفقات", if (v.attachments.isEmpty()) "لا توجد" else v.attachments.joinToString("، "))
                    if (vm.buttonAllowed("عرض التفاصيل")) SecondaryButton("عرض التفاصيل", { detailFor = v.id }, icon = Icons.Default.Visibility)
                    if (vm.buttonAllowed("عرض سجل التعديلات")) SecondaryButton("عرض سجل التعديلات", { showTrail = v.id }, icon = Icons.Default.History)
                }
            }
        }

        AppCard {
            SectionTitle("مراجعة الصندوق والمخزون والمشتريات وسجلات التشغيل", Icons.Default.FactCheck)
            InfoRow("حركات المخزون", vm.reviewInventory().size.toString())
            InfoRow("جلسات الضخ", vm.reviewPumping().size.toString())
            InfoRow("أوامر التوريد", vm.supplyOrders().size.toString())
            InfoRow("المستخدمون المرتبطون بالبئر", vm.reviewUsers().size.toString())
            vm.reviewPumping().sortedByDescending { it.createdAt }.take(5).forEach { ps ->
                InfoRow("جلسة ${ps.seq} · ${ps.energy.label()}", "${ps.qty} · ${ps.status} · ${formatTime(ps.createdAt)}")
            }
        }

        AppCard {
            SectionTitle("سجل المستخدمين والإجراءات (${list.size})", Icons.Default.History)
            if (list.isEmpty()) EmptyState("لا توجد أحداث مسجلة.", Icons.Default.History)
            list.take(60).forEach { a ->
                AppCard {
                    InfoRow(a.action, formatTime(a.at))
                    InfoRow("المستخدم / الدور", "${a.actorName} · ${a.actorRole?.let { runCatching { Role.valueOf(it).label() }.getOrDefault(it) } ?: "-"}")
                    InfoRow("النتيجة", a.result)
                    InfoRow("الكيان", "${a.entity} · ${a.entityId}")
                    if (a.details.isNotBlank()) Text(a.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("سجل التدقيق غير قابل للحذف أو التعديل من واجهات الرقابة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (evidenceFor != null) AlertDialog(onDismissRequest = { evidenceFor = null },
        title = { Text("إرفاق دليل أو مستند") }, text = {
            AppTextField(evidenceText, { evidenceText = it }, "وصف/رقم الدليل")
        }, confirmButton = {
            Button(onClick = { val e = vm.attachEvidence(evidenceFor!!, evidenceText)
                if (e != null) msg = e else { evidenceFor = null; vm.showToast("أُرفق الدليل") } }) { Text("حفظ") }
        }, dismissButton = { TextButton(onClick = { evidenceFor = null }) { Text("إلغاء") } })
    if (detailFor != null) {
        val v = vm.reviewVouchers().firstOrNull { it.id == detailFor }
        AlertDialog(onDismissRequest = { detailFor = null }, title = { Text("عرض التفاصيل") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (v == null) Text("السند غير موجود") else {
                    InfoRow("الرقم / النوع", "${v.number} · ${v.type.label()}")
                    InfoRow("المنشئ / المعتمد", "${v.createdByName} · ${v.approverName.ifBlank { "-" }}")
                    InfoRow("المبلغ / الأثر", "${formatMoney(v.amount)} / ${formatMoney(v.effectAmount)}")
                    InfoRow("الحالة", v.status.label())
                    InfoRow("المرفقات", if (v.attachments.isEmpty()) "لا توجد" else v.attachments.joinToString("، "))
                }
            }
        }, confirmButton = { Button(onClick = { detailFor = null }) { Text("إغلاق") } })
    }
    if (showTrail != null) {
        val v = vm.reviewVouchers().firstOrNull { it.id == showTrail }
        AlertDialog(onDismissRequest = { showTrail = null }, title = { Text("عرض سجل التعديلات") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (v == null || v.auditTrail.isEmpty()) Text("لا توجد أحداث مسجلة.")
                else v.auditTrail.forEach { InfoRow("${it.action.label()} · ${formatTime(it.at)}", it.actorName) }
            }
        }, confirmButton = { Button(onClick = { showTrail = null }) { Text("إغلاق") } })
    }
}

/* ================================ المساعد ================================= */
@Composable
fun AssistantScreen(vm: AppViewModel, onNavigate: (String) -> Unit) {
    var ben by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var qty by remember { mutableStateOf("1") }
    var preview by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    FormScreen("المساعد", "إنشاء مسودة عملية بمعاينة وتأكيد يدوي صريح — دون تنفيذ تلقائي") {
        AppCard {
            SectionTitle("إجراءات سريعة حسب صلاحيتك", Icons.Default.Bolt)
            if (vm.buttonAllowed("سند مياه جديد")) PrimaryButton("سند مياه جديد", { onNavigate(Routes.VOUCHERS) }, icon = Icons.Default.Receipt)
            if (vm.buttonAllowed("المالية والمدفوعات")) PrimaryButton("المالية والمدفوعات", { onNavigate(Routes.FINANCE) }, icon = Icons.Default.AccountBalanceWallet)
            if (vm.buttonAllowed("تسجيل ضخ")) PrimaryButton("تسجيل ضخ", { onNavigate(Routes.PUMPING) }, icon = Icons.Default.WaterDrop)
        }
        AppCard {
            SectionTitle("مسودة سند مياه", Icons.Default.SmartToy)
            Text("يُنشئ المساعد مسودة فقط؛ لا يُنفذ أي قيد أو عملية قبل مراجعتك وتأكيدك.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AppTextField(ben, { ben = it }, "اسم المستفيد", icon = Icons.Default.Person)
            AppTextField(amount, { amount = it }, "المبلغ", icon = Icons.Default.Paid, keyboardType = KeyboardType.Decimal)
            AppTextField(qty, { qty = it }, "الكمية", icon = Icons.Default.Inventory, keyboardType = KeyboardType.Number)
            if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (!vm.buttonAllowed("معاينة المسودة")) {
                Text("لا تملك صلاحية إنشاء سند مياه.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            } else PrimaryButton("معاينة المسودة", { if (ben.isBlank() || parseMoney(amount) <= 0) msg = "أكمل الحقول بشكل صحيح" else { msg = null; preview = true } }, icon = Icons.Default.Visibility)
        }
        AppCard {
            SectionTitle("حدود تقنية معلنة", Icons.Default.Info)
            Text("الإدخال النصي يعمل محليًا. التعرف على الصوت العربي وقراءة المستندات بالكاميرا يحتاجان محركًا خارجيًا واختبارًا ميدانيًا، ولم يُدعَّ تنفيذهما.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (preview) ConfirmDialog(
        title = "معاينة وتأكيد يدوي",
        message = "سند مياه للمستفيد «$ben» بمبلغ ${formatMoney(parseMoney(amount))} وكمية $qty. سيُحفظ السند ويُعتمد من أمين الصندوق مباشرة دون تحصيل نقدي تلقائي. هل تؤكد التنفيذ؟",
        confirmLabel = "حفظ واعتماد السند",
        onConfirm = {
            val res = vm.createAndApproveWaterVoucher(VoucherType.WATER, null, ben, PaymentMethod.CASH, qty, notes = "مسودة مؤكدة من المساعد")
            preview = false
            res.onSuccess {
                vm.showToast("تم حفظ واعتماد السند ${it.number}")
                onNavigate(Routes.VOUCHERS)
            }.onFailure { err ->
                vm.showToast(err.message ?: "تعذّر إنشاء السند")
            }
        },
        onDismiss = { preview = false }
    )
}

/* ================================ الصيانة ================================= */
@Composable
fun MaintenanceScreen(vm: AppViewModel) {
    var type by remember { mutableStateOf(vm.state.value.settings.maintenanceTypes.firstOrNull() ?: "صيانة") }
    var desc by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val records = vm.maintenanceRecords()
    FormScreen("الصيانة", "تسجيل الأعطال والاحتياجات والتقارير الفنية — بلا أثر مالي أو مخزني") {
        if (vm.allowed(Res.MAINTENANCE, Cap.CREATE)) AppCard {
            SectionTitle("تسجيل بلاغ عطل / احتياج صيانة", Icons.Default.Build)
            DropdownPicker("النوع", vm.state.value.settings.maintenanceTypes.map { it to it }, type, { type = it })
            AppTextField(desc, { desc = it }, "وصف العطل أو الاحتياج / التقرير الفني", maxLines = 3, singleLine = false)
            if (msg != null) Text(msg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            PrimaryButton("حفظ البلاغ الفني", {
                val e = vm.recordFault(type, desc)
                if (e != null) msg = e else { msg = null; desc = ""; vm.showToast("سُجّل البلاغ في سجل التدقيق") }
            }, icon = Icons.Default.Send)
        } else AppCard {
            SectionTitle("متابعة الصيانة", Icons.Default.Build)
            Text("دورك يسمح بعرض ومتابعة البلاغات الفنية دون إنشائها.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SectionTitle("البلاغات الفنية (${records.size})", Icons.Default.History)
        if (records.isEmpty()) EmptyState("لا توجد بلاغات صيانة مسجلة.", Icons.Default.Build)
        records.sortedByDescending { it.createdAt }.forEach { r ->
            AppCard {
                InfoRow(r.kind, formatTime(r.createdAt))
                InfoRow("المشغّل", r.createdByName)
                Text(r.description, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/* ================================ الإعدادات =============================== */
@Composable
fun SettingsScreen(vm: AppViewModel, onLoggedOut: () -> Unit) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    val well = vm.currentWell
    var managerName by remember(well?.id) { mutableStateOf(well?.managerName ?: "") }
    var managerPhone by remember(well?.id) { mutableStateOf(well?.managerPhone ?: "") }
    var price by remember(well?.id) { mutableStateOf(formatMoney(well?.pricePerUnit ?: 0L)) }
    var timePrice by remember(well?.id) { mutableStateOf(formatMoney(well?.timePricePerUnit ?: 0L)) }
    var unit by remember(well?.id) { mutableStateOf(well?.unitName ?: "") }
    var energy by remember(well?.id) { mutableStateOf(well?.energy ?: EnergyType.DIESEL) }
    var sale by remember(well?.id) { mutableStateOf(well?.saleMethod ?: SaleMethod.QUANTITY) }
    var currency by remember(well?.id) { mutableStateOf(well?.currency ?: Currency.YER) }
    var showDeviceReqDialog by remember { mutableStateOf(false) }
    var deviceReqReason by remember { mutableStateOf("") }
    var newItem by remember { mutableStateOf("") }
    var listKind by remember { mutableStateOf("quantity") }
    var showReset by remember { mutableStateOf(false) }
    var resetText by remember { mutableStateOf("") }
    var showPurgeData by remember { mutableStateOf(false) }
    var purgeText by remember { mutableStateOf("") }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var oldPass by remember { mutableStateOf("") }
    var newPass by remember { mutableStateOf("") }
    var showPhoneDialog by remember { mutableStateOf(false) }
    var newPhone by remember { mutableStateOf("") }
    var phonePass by remember { mutableStateOf("") }
    var showPrintersDialog by remember { mutableStateOf(false) }
    var pairedPrinters by remember { mutableStateOf<List<BtPrinterDevice>>(emptyList()) }
    var btError by remember { mutableStateOf<String?>(null) }
    var roleForPages by remember { mutableStateOf(Role.TREASURER) }
    val diag by vm.diagnostics.collectAsState()

    val btPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            VoucherDocumentManager.listPairedPrinters(context)
                .onSuccess { pairedPrinters = it; btError = null; showPrintersDialog = true }
                .onFailure { btError = it.message; showPrintersDialog = true }
        } else {
            vm.showToast("لم تُمنح صلاحية البلوتوث — لا يمكن قراءة الطابعات المقترنة")
        }
    }

    FormScreen("الإعدادات العامة", "المظهر، الأمان، الحساب، الطباعة، إعدادات البئر، والنسخ الاحتياطي") {
        AppCard {
            SectionTitle("المظهر", Icons.Default.Palette)
            ChipSelector(ThemeMode.entries.map { it.label() }, s.settings.themeMode.label(), { label ->
                val mode = ThemeMode.entries.first { it.label() == label }
                vm.updateThemeMode(mode)
            })
        }

        AppCard {
            SectionTitle("الأمان والجلسة", Icons.Default.Security)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("تفعيل قفل البصمة / قفل الجهاز", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = s.settings.biometricEnabled, onCheckedChange = { vm.setBiometricEnabled(it) })
            }
            if (vm.role == Role.DEVELOPER || vm.can(Perm.MANAGE_SYSTEM_SETTINGS) || vm.can(Perm.MANAGE_SETTINGS)) {
                DropdownPicker(
                    "مهلة انتهاء الجلسة",
                    listOf(5, 15, 30, 60, 120).map { it to "$it دقيقة" },
                    s.settings.sessionTimeoutMinutes,
                    { vm.setSessionTimeoutMinutes(it) }
                )
            } else {
                InfoRow("مهلة الجلسة الحالية", "${s.settings.sessionTimeoutMinutes} دقيقة")
            }
            if (vm.role != Role.DEVELOPER) {
                val devices = vm.trustedDevicesForUser()
                val devReqs = vm.deviceChangeRequestsForUser()
                InfoRow("معرّف هذا الجهاز", "${vm.currentDeviceId.take(12)}… (${vm.currentDeviceLabel})")
                InfoRow("الأجهزة الموثوقة النشطة", devices.count { it.active && it.trusted }.toString())
                if (devReqs.isNotEmpty()) {
                    InfoRow("آخر طلب تغيير جهاز", "${devReqs.first().status.label()} · ${formatTime(devReqs.first().createdAt)}")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("تغيير كلمة المرور", { oldPass = ""; newPass = ""; showPasswordDialog = true }, modifier = Modifier.weight(1f), icon = Icons.Default.Lock)
                    SecondaryButton("تعديل رقم الهاتف", { newPhone = vm.currentUser?.phone ?: ""; phonePass = ""; showPhoneDialog = true }, modifier = Modifier.weight(1f), icon = Icons.Default.Phone)
                }
                if (vm.allowed(Res.DEVICE_ACCESS, Cap.CREATE)) {
                    SecondaryButton("تقديم طلب تغيير الجهاز الموثوق", { deviceReqReason = ""; showDeviceReqDialog = true }, icon = Icons.Default.PhoneAndroid)
                }
            }
        }

        AppCard {
            SectionTitle("إعدادات الطباعة والطابعة", Icons.Default.Print)
            DropdownPicker(
                "حجم الورق الافتراضي",
                PaperSize.entries.map { it to it.label() },
                s.settings.preferredPaperSize,
                { vm.updatePrintSettings(it, it != PaperSize.A4 || s.settings.thermalPrintEnabled, s.settings.pairedPrinterName, s.settings.pairedPrinterAddress) }
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("تفعيل نمط الطباعة الحرارية", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = s.settings.thermalPrintEnabled, onCheckedChange = {
                    vm.updatePrintSettings(s.settings.preferredPaperSize, it, s.settings.pairedPrinterName, s.settings.pairedPrinterAddress)
                })
            }
            InfoRow("الطابعة المختارة", s.settings.pairedPrinterName.ifBlank { "طابعة النظام الافتراضية (PDF/Print)" })
            if (s.settings.pairedPrinterAddress.isNotBlank()) InfoRow("عنوان MAC", s.settings.pairedPrinterAddress)
            SecondaryButton("البحث عن طابعة Bluetooth متوافقة", {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                ) {
                    btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                } else {
                    VoucherDocumentManager.listPairedPrinters(context)
                        .onSuccess { pairedPrinters = it; btError = null; showPrintersDialog = true }
                        .onFailure { btError = it.message; showPrintersDialog = true }
                }
            }, icon = Icons.Default.Bluetooth)
        }

        if (well != null && vm.allowed(Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS)) {
            AppCard {
                SectionTitle("البيانات الثابتة للبئر والمدير", Icons.Default.WaterDrop)
                Text("تُحفظ تلقائيًا في كل سند ولا تُطلب إعادة إدخالها.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                InfoRow("البئر", "${well.name} (${well.code})")
                AppTextField(managerName, { managerName = it }, "اسم المدير الثابت", icon = Icons.Default.Person)
                AppTextField(managerPhone, { managerPhone = it }, "هاتف المدير", icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
                DropdownPicker("نوع الطاقة", EnergyType.entries.map { it to it.label() }, energy, { energy = it })
                DropdownPicker("طريقة البيع", SaleMethod.entries.map { it to it.label() }, sale, { sale = it })
                DropdownPicker("العملة", Currency.entries.map { it to it.code() }, currency, { currency = it })
                AppTextField(price, { price = it }, "سعر الوحدة", icon = Icons.Default.Paid, keyboardType = KeyboardType.Decimal)
                AppTextField(timePrice, { timePrice = it }, "سعر الساعة (للبيع بالوقت/المختلط)", icon = Icons.Default.Timer, keyboardType = KeyboardType.Decimal)
                AppTextField(unit, { unit = it }, "وحدة الكمية", icon = Icons.Default.Inventory)
                PrimaryButton("حفظ إعدادات البئر", {
                    val e = vm.updateWell(well.copy(managerName = managerName, managerPhone = managerPhone,
                        energy = energy, saleMethod = sale, currency = currency,
                        pricePerUnit = parseMoney(price), timePricePerUnit = parseMoney(timePrice), unitName = unit))
                    vm.showToast(e ?: "تم حفظ البيانات الثابتة")
                }, icon = Icons.Default.Check)
            }
        }
        AppCard {
            SectionTitle("القوائم الديناميكية", Icons.Default.ListAlt)
            DropdownPicker("نوع القائمة", listOf("quantity" to "وحدات الكمية", "expense" to "أنواع المصروفات", "maintenance" to "تصنيفات الصيانة", "time" to "وحدات الوقت"), listKind, { listKind = it })
            val current = when (listKind) {
                "time" -> s.settings.timeUnits
                "expense" -> s.settings.expenseTypes
                "maintenance" -> s.settings.maintenanceTypes
                else -> s.settings.quantityUnits
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppTextField(newItem, { newItem = it }, "عنصر جديد", modifier = Modifier.weight(1f))
                Button(onClick = { vm.showToast(vm.addListItem(listKind, newItem) ?: "تمت الإضافة"); newItem = "" }) { Text("إضافة") }
            }
            current.forEach { v ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(v, style = MaterialTheme.typography.bodyMedium)
                    IconButton(onClick = { vm.removeListItem(listKind, v) }) { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) }
                }
            }
        }
        if (vm.role == Role.DEVELOPER) {
            AppCard {
                SectionTitle("تفعيل وتعطيل صفحات كل دور", Icons.Default.AdminPanelSettings)
                DropdownPicker("الدور", (operationalRoles + Role.BENEFICIARY).map { it to it.label() }, roleForPages, { roleForPages = it })
                val rMap = s.roleFeatures[roleForPages.name].orEmpty()
                val allowedRoutes = roleRoutes[roleForPages].orEmpty()
                allScreens.filter { it.showInDrawer && it.route in allowedRoutes }.forEach { def ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(def.title, style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = (s.features[def.route] != false) && (rMap[def.route] != false), onCheckedChange = {
                            vm.toggleRoleFeature(roleForPages, def.route, it)?.let { err -> vm.showToast(err) }
                        })
                    }
                }
            }
        }
        if (vm.role == Role.DEVELOPER) CloudSyncCard(vm)
        AppCard {
            val queue = vm.syncQueueItems()
            val cloud by vm.cloudStatus.collectAsState()
            val actuallySynced = cloud.phase == com.agon.app.data.cloud.CloudPhase.ONLINE &&
                cloud.pendingLocalChanges == 0 && cloud.failedLocalChanges == 0 && cloud.pendingBatches == 0
            SectionTitle("التخزين المحلي وقائمة المزامنة (Offline-First)", Icons.Default.Sync)
            val modeLabel = when {
                cloud.failedLocalChanges > 0 -> "مربوط بـ Firebase (فشل ${cloud.failedLocalChanges} عملية)"
                cloud.phase == com.agon.app.data.cloud.CloudPhase.ONLINE && cloud.pendingLocalChanges > 0 ->
                    "مربوط بـ Firebase (بانتظار رفع ${cloud.pendingLocalChanges} تعديل)"
                actuallySynced -> "متصل بـ Firebase Firestore (متزامن)"
                cloud.phase == com.agon.app.data.cloud.CloudPhase.CONNECTING -> "جارٍ الاتصال بـ Firebase Firestore..."
                cloud.phase == com.agon.app.data.cloud.CloudPhase.ERROR -> "مربوط بـ Firebase Firestore (متوقف بسبب خطأ)"
                cloud.phase in setOf(
                    com.agon.app.data.cloud.CloudPhase.SIGNED_OUT,
                    com.agon.app.data.cloud.CloudPhase.NEEDS_VERIFICATION,
                    com.agon.app.data.cloud.CloudPhase.NO_WORKSPACE
                ) -> "Firebase مهيأ (بانتظار إكمال ربط الحساب/المساحة)"
                else -> "تخزين محلي فقط (Firebase غير مهيأ)"
            }
            val actualStatus = when {
                actuallySynced -> "تم تأكيد مزامنة السجلات مع الخادم، وكل تعديل جديد يُحفظ محلياً أولاً"
                cloud.phase == com.agon.app.data.cloud.CloudPhase.NOT_CONFIGURED -> "جميع التعديلات محفوظة محلياً بأمان ولا تُدّعى مزامنة سحابية قبل التهيئة"
                else -> "جميع التعديلات محفوظة محلياً بأمان في صندوق الصادر وستُرفع عند اكتمال الاتصال وتأكيد الخادم"
            }
            InfoRow("وضع التشغيل الحالي", modeLabel)
            InfoRow("عمليات في قائمة الانتظار", queue.size.toString())
            InfoRow("الحالة الفعلية", actualStatus)
            queue.take(5).forEach { q ->
                InfoRow("${q.entityType} · ${q.action}", "${q.status.label()} · ${formatTime(q.createdAt)}")
            }
        }
        AppCard {
            SectionTitle("فحص النظام وإصلاح التعارضات", Icons.Default.FactCheck)
            Text("الفحص مقصور على البئر الحالي، والإصلاح محكوم بصلاحية إدارة الإعدادات ولا يمس السجلات المنفّذة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.runDiagnostics() }, modifier = Modifier.weight(1f)) { Text("فحص") }
                if (vm.allowed(Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS)) Button(onClick = { vm.showToast(vm.fixDiagnostics() ?: "تم الإصلاح ضمن البئر الحالي") }, modifier = Modifier.weight(1f)) { Text("إصلاح") }
            }
            diag.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (vm.role == Role.DEVELOPER) {
            AppCard {
                SectionTitle("النسخ الاحتياطي وإدارة البيانات", Icons.Default.Backup)
                InfoRow("آلية التخزين", "محلي مشفّر عبر Jetpack DataStore (يعمل بدون إنترنت)")
                InfoRow("آخر نسخة احتياطية", if (s.settings.lastBackupAt > 0L) formatTime(s.settings.lastBackupAt) else "لم تُنشأ بعد")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("نسخ احتياطي تلقائي قبل العمليات الحساسة", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = s.settings.autoBackupEnabled, onCheckedChange = { vm.setAutoBackupEnabled(it) })
                }
                PrimaryButton("إنشاء نسخة احتياطية فورية", { vm.showToast(vm.createManualBackup() ?: "تم إنشاء النسخة الاحتياطية") }, icon = Icons.Default.Backup)
                s.backups.forEach { b ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${formatTime(b.at)} · ${b.actorName}", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { vm.showToast(vm.restoreBackup(b.id) ?: "تمت الاستعادة") }) { Text("استعادة") }
                    }
                }
                DeletedSettingsBin(vm)
                DatabaseTransferActions(vm)
                SecondaryButton("حذف بيانات الأعمال فقط", { purgeText = ""; showPurgeData = true }, icon = Icons.Default.DeleteSweep)
                SecondaryButton("إعادة ضبط كاملة للمنصة", { resetText = ""; showReset = true }, icon = Icons.Default.Delete)
            }
        }
        AppCard {
            SectionTitle("الجلسة", Icons.Default.Logout)
            InfoRow("المستخدم", vm.actorName)
            InfoRow("الدور", vm.role?.label() ?: "-")
            SecondaryButton("تسجيل الخروج", { vm.logout(); onLoggedOut() }, icon = Icons.Default.Logout)
        }
    }

    if (showDeviceReqDialog) AlertDialog(
        onDismissRequest = { showDeviceReqDialog = false },
        title = { Text("طلب تغيير الجهاز الموثوق") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("عند اعتماد الطلب يتم إبطال الجهاز السابق تلقائياً مع حفظ كل السجلات.", style = MaterialTheme.typography.bodySmall)
                AppTextField(deviceReqReason, { deviceReqReason = it }, "سبب تغيير الجهاز", maxLines = 3, singleLine = false)
            }
        },
        confirmButton = {
            Button(onClick = {
                val e = vm.submitDeviceChangeRequest(deviceReqReason)
                vm.showToast(e ?: "تم إرسال طلب تغيير الجهاز")
                if (e == null) showDeviceReqDialog = false
            }) { Text("إرسال") }
        },
        dismissButton = { TextButton(onClick = { showDeviceReqDialog = false }) { Text("إلغاء") } }
    )

    if (showPasswordDialog) {
        val passFocus = LocalFocusManager.current
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text("تغيير كلمة المرور") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTextField(oldPass, { oldPass = it }, "كلمة المرور الحالية", password = true, imeAction = ImeAction.Next, onImeAction = { passFocus.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                    AppTextField(newPass, { newPass = it }, "كلمة المرور الجديدة (6 أحرف+)", password = true, imeAction = ImeAction.Done, onImeAction = { passFocus.clearFocus() }, autoCorrect = false)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val e = vm.changePassword(oldPass, newPass)
                    if (e != null) vm.showToast(e) else { showPasswordDialog = false; vm.showToast("تم تغيير كلمة المرور") }
                }) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showPasswordDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showPhoneDialog) {
        val phoneFocus = LocalFocusManager.current
        AlertDialog(
            onDismissRequest = { showPhoneDialog = false },
            title = { Text("تعديل رقم الهاتف") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTextField(newPhone, { newPhone = it }, "رقم الهاتف الجديد", keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next, onImeAction = { phoneFocus.moveFocus(FocusDirection.Down) }, autoCorrect = false)
                    AppTextField(phonePass, { phonePass = it }, "كلمة المرور الحالية للتأكيد", password = true, imeAction = ImeAction.Done, onImeAction = { phoneFocus.clearFocus() }, autoCorrect = false)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val e = vm.updatePhoneNumber(newPhone, phonePass)
                    if (e != null) vm.showToast(e) else { showPhoneDialog = false; vm.showToast("تم تحديث رقم الهاتف") }
                }) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showPhoneDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showPrintersDialog) AlertDialog(
        onDismissRequest = { showPrintersDialog = false },
        title = { Text("طابعات Bluetooth المقترنة") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (btError != null) {
                    Text(btError ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } else if (pairedPrinters.isEmpty()) {
                    Text("لا توجد أجهزة مقترنة. قم بإقران الطابعة الحرارية من إعدادات البلوتوث في الهاتف أولاً.", style = MaterialTheme.typography.bodySmall)
                } else {
                    pairedPrinters.forEach { dev ->
                        AppCard {
                            InfoRow(dev.name, dev.address)
                            StatusChip(dev.compatibilityReason, if (dev.compatible) Success else MaterialTheme.colorScheme.error)
                            if (dev.compatible) {
                                Button(onClick = {
                                    vm.updatePrintSettings(s.settings.preferredPaperSize, true, dev.name, dev.address)
                                    showPrintersDialog = false
                                    vm.showToast("تم تعيين الطابعة: ${dev.name}")
                                }) { Text("اختيار هذه الطابعة") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showPrintersDialog = false }) { Text("إغلاق") } }
    )

    if (showPurgeData) AlertDialog(
        onDismissRequest = { showPurgeData = false }, title = { Text("حذف بيانات الأعمال فقط") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("سيتم حذف المؤسسات والآبار والسندات والحسابات مع الاحتفاظ بالإعدادات وإنشاء نسخة احتياطية. اكتب «حذف بيانات الأعمال» للتأكيد.")
                AppTextField(purgeText, { purgeText = it }, "كلمة التأكيد")
            }
        },
        confirmButton = {
            Button(onClick = {
                val e = vm.deleteBusinessData(purgeText)
                if (e != null) vm.showToast(e) else { showPurgeData = false; vm.showToast("تم حذف بيانات الأعمال وحفظ نسخة احتياطية") }
            }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("تأكيد الحذف") }
        },
        dismissButton = { TextButton(onClick = { showPurgeData = false }) { Text("إلغاء") } }
    )

    if (showReset) AlertDialog(
        onDismissRequest = { showReset = false }, title = { Text("تأكيد إعادة الضبط الكاملة") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("سيتم حذف جميع البيانات وإنشاء نسخة رجوع. اكتب «إعادة ضبط» للتأكيد.")
                AppTextField(resetText, { resetText = it }, "كلمة التأكيد")
            }
        },
        confirmButton = {
            Button(onClick = {
                val e = vm.resetAll(resetText)
                if (e != null) vm.showToast(e) else { showReset = false; onLoggedOut() }
            }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("تنفيذ إعادة الضبط") }
        },
        dismissButton = { TextButton(onClick = { showReset = false }) { Text("إلغاء") } }
    )
}
