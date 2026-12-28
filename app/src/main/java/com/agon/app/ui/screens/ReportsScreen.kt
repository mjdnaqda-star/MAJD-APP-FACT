package com.agon.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.agon.app.data.*
import com.agon.app.ui.components.*
import com.agon.app.viewmodel.AppViewModel

/**
 * التقارير المركزية: مشتقة مباشرة من حالة Room الحالية ومقيدة بصلاحية الشاشة والبئر النشط.
 * لا تنشئ أرقاماً أو سجلات افتراضية، وتتحدث تلقائياً عند تغير الحالة المحلية بعد المزامنة.
 */
@Composable
fun ReportsScreen(vm: AppViewModel) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var selectedReportSection by remember { mutableStateOf("VOUCHERS") }
    val availableTypes = remember(state, vm.role) {
        StatementType.entries.filter { it.available() && when (it) {
            StatementType.RECEIPT_REGISTER -> allowed(vm.role, Res.FUND, Cap.VIEW)
            StatementType.DISBURSEMENT_REGISTER -> allowed(vm.role, Res.FINANCIAL_VOUCHER, Cap.VIEW) || allowed(vm.role, Res.EXPENSE, Cap.VIEW)
            StatementType.FUND_REGISTER, StatementType.FUND_BALANCE, StatementType.BANK_DEPOSIT,
            StatementType.DAILY_REVENUE, StatementType.MONTHLY_REVENUE_EXPENSE, StatementType.ANNUAL_ACCOUNT,
            StatementType.DAILY_EXPENSES, StatementType.MONTHLY_EXPENSES, StatementType.ANNUAL_EXPENSES,
            StatementType.FINANCIAL_PERFORMANCE -> allowed(vm.role, Res.FUND, Cap.VIEW) ||
                (allowed(vm.role, Res.REPORT, Cap.VIEW) && vm.role in setOf(Role.DEVELOPER, Role.MANAGER, Role.ACCOUNTANT, Role.AUDITOR))
            StatementType.STOCK_MOVEMENT -> allowed(vm.role, Res.INVENTORY, Cap.VIEW)
            StatementType.PAYROLL -> false
        } }
    }
    var selectedType by remember { mutableStateOf(StatementType.FINANCIAL_PERFORMANCE) }
    var period by remember { mutableStateOf(monthOf(nowMillis())) }
    val type = selectedType.takeIf { it in availableTypes } ?: availableTypes.firstOrNull() ?: StatementType.PAYROLL
    val report = remember(state, vm.wellId, type, period) {
        FinancialReports.build(state, vm.wellId, type, period.trim())
    }
    val audit = remember(state, vm.wellId, period) {
        AuditReports.build(state, vm.wellId, period.trim())
    }
    val operationalKinds = remember(state, vm.role) {
        OperationalReportKind.entries.filter { kind ->
            when (kind) {
                OperationalReportKind.ALL_VOUCHERS -> hasPerm(state, Perm.VIEW_VOUCHERS) || hasPerm(state, Perm.VIEW_WATER_VOUCHERS)
                OperationalReportKind.BENEFICIARIES -> hasPerm(state, Perm.VIEW_BENEFICIARIES) || hasPerm(state, Perm.VIEW_OWN_STATEMENT)
                OperationalReportKind.FINANCE -> hasPerm(state, Perm.MANAGE_FINANCE)
                OperationalReportKind.PUMPING -> hasPerm(state, Perm.PUMP)
                OperationalReportKind.DELIVERY -> hasPerm(state, Perm.VIEW_DELIVERIES)
                OperationalReportKind.USERS -> hasPerm(state, Perm.MANAGE_EMPLOYEES)
                OperationalReportKind.EXPENSES_PURCHASES -> hasPerm(state, Perm.MANAGE_FINANCE)
                OperationalReportKind.INVENTORY -> hasPerm(state, Perm.MANAGE_INVENTORY)
                OperationalReportKind.MAINTENANCE -> hasPerm(state, Perm.MAINTENANCE)
                OperationalReportKind.AUDIT -> hasPerm(state, Perm.VIEW_AUDIT)
                OperationalReportKind.ANNUAL_CLOSING -> hasPerm(state, Perm.MANAGE_FINANCE) &&
                    vm.role in setOf(Role.MANAGER, Role.ACCOUNTANT, Role.TREASURER)
                OperationalReportKind.ALL_OPERATIONS -> hasPerm(state, Perm.MANAGE_FINANCE) &&
                    vm.role in setOf(Role.MANAGER, Role.ACCOUNTANT, Role.TREASURER)
            }
        }
    }
    var selectedOperationalKind by remember(vm.role) {
        mutableStateOf(if (vm.role == Role.BENEFICIARY) OperationalReportKind.BENEFICIARIES else OperationalReportKind.FINANCE)
    }
    val operationalKind = selectedOperationalKind.takeIf { it in operationalKinds }
        ?: operationalKinds.firstOrNull() ?: OperationalReportKind.AUDIT
    val operationalReport = remember(state, vm.wellId, operationalKind, period) {
        OperationalReports.build(state, vm.wellId, operationalKind, period.trim())
    }
    val wellName = state.wells.firstOrNull { it.id == vm.wellId }?.name ?: "البئر الحالي"
    val exportText = remember(report, audit, wellName, type, period) {
        buildString {
            appendLine("تقرير منظومة المياه")
            appendLine("البئر: $wellName")
            appendLine("نوع التقرير: ${type.label()}")
            appendLine("الفترة: ${period.ifBlank { "كامل السجل" }}")
            appendLine()
            report.lines.forEach { appendLine(it) }
            appendLine()
            appendLine("ملخص رقابي")
            audit.lines.forEach { appendLine(it) }
        }
    }

    val wellVouchers = remember(state, vm.wellId, period) {
        vm.visibleVouchers().filter { it.wellId == vm.wellId && FinancialReports.matchesPeriod(it.createdAt, period.trim()) }
            .sortedWith(compareByDescending<Voucher> { it.createdAt }.thenBy { it.number })
    }
    var voucherFilter by remember { mutableStateOf("ALL") }
    var expandedVoucherId by remember { mutableStateOf<String?>(null) }
    val voucherTypes = listOf("ALL" to "كل السندات", "WATER" to "سندات المياه", "INCREASE" to "سندات الزيادة",
        "RECEIPT" to "سندات القبض", "DISBURSEMENT" to "سندات الصرف", "PURCHASE" to "سندات المشتريات",
        "DELIVERY" to "سندات التسليم", "TRANSFER" to "سندات التحويل", "SETTLEMENT" to "سندات التسوية")
    val filteredVouchers = wellVouchers.filter { voucherFilter == "ALL" || it.type.name == voucherFilter }
    fun voucherReportLine(v: Voucher): String = listOf(
        "رقم السند: ${v.number}", "النوع: ${v.type}", "البئر: ${v.wellName.ifBlank { wellName }}",
        "المستفيد: ${v.beneficiaryName.ifBlank { "-" }}", "المبلغ: ${moneyWithCurrency(v.amount, v.currency)}",
        "المدفوع: ${moneyWithCurrency(v.paidAmount, v.currency)}", "الخصم: ${moneyWithCurrency(v.discount, v.currency)}",
        "المتبقي: ${moneyWithCurrency(v.remaining, v.currency)}", "الحالة: ${v.status.label()}",
        "طريقة الدفع: ${v.paymentMethod}", "أنشأه: ${v.createdByName}", "تاريخ الإنشاء: ${formatTime(v.createdAt)}",
        "اعتمد بواسطة: ${v.approverName.ifBlank { v.approvedBy.ifBlank { "-" } }}",
        "تاريخ الاعتماد: ${if (v.approvedAt > 0) formatTime(v.approvedAt) else "-"}",
        "الملاحظات: ${v.notes.ifBlank { "-" }}", "الكمية المطلوبة: ${v.requestedQty} ${v.unit}",
        "المضخوخ: ${v.pumpedQty}", "المسلّم: ${v.deliveredQty}",
        "رقم العملية: ${v.operationId.ifBlank { "-" }}", "المرفقات: ${v.attachments.joinToString("، ").ifBlank { "-" }}"
    ).joinToString("\n")
    fun shareReport(subject: String, body: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            this.type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        context.startActivity(Intent.createChooser(send, "مشاركة التقرير"))
    }

    FormScreen("التقارير", "تقارير فعلية تتحدث مع سجلات البئر وتخضع لصلاحية دورك") {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("VOUCHERS" to "السندات", "OPERATIONS" to "التشغيل", "FINANCIAL" to "المالية", "AUDIT" to "التدقيق")
            .filter { it.first != "AUDIT" || hasPerm(state, Perm.VIEW_AUDIT) }
            .forEach { (key, label) ->
                FilterChip(
                    selected = selectedReportSection == key,
                    onClick = { selectedReportSection = key },
                    label = { Text(label, maxLines = 1) }
                )
            }
    }
        if (selectedReportSection == "VOUCHERS") {
        AppCard {
            SectionTitle("تقارير السندات", Icons.Default.Receipt)
            Text("سجل مرتب حسب تاريخ الإنشاء ورقم السند، مع تقرير شامل أو مشاركة كل سند منفرداً.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                voucherTypes.forEach { (value, label) ->
                    FilterChip(selected = voucherFilter == value, onClick = { voucherFilter = value; expandedVoucherId = null }, label = { Text(label, maxLines = 1) })
                }
            }
            InfoRow("عدد السندات", filteredVouchers.size.toString())
            InfoRow("إجمالي القيمة", moneyWithCurrency(filteredVouchers.sumOf { it.amount }, vm.currentWell?.currency ?: Currency.YER))
            InfoRow("إجمالي المدفوع", moneyWithCurrency(filteredVouchers.sumOf { it.paidAmount }, vm.currentWell?.currency ?: Currency.YER))
            InfoRow("إجمالي المتبقي", moneyWithCurrency(filteredVouchers.sumOf { it.remaining }, vm.currentWell?.currency ?: Currency.YER))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("PDF شامل", {
                    val lines = buildList {
                        add("البئر: $wellName")
                        add("التصنيف: ${voucherTypes.first { it.first == voucherFilter }.second}")
                        add("عدد السندات: ${filteredVouchers.size}")
                        filteredVouchers.forEachIndexed { index, voucher ->
                            add("========== سند ${index + 1} ==========")
                            addAll(voucherReportLine(voucher).lines())
                        }
                    }
                    val pdf = ReportExportManager.createPdf(context, "تقرير_السندات_$wellName", lines)
                    VoucherDocumentManager.shareFile(context, pdf, "application/pdf", "مشاركة تقرير السندات")
                }, modifier = Modifier.weight(1f), icon = Icons.Default.PictureAsPdf)
                SecondaryButton("CSV شامل", {
                    val lines = filteredVouchers.flatMap { voucherReportLine(it).lines() }
                    val csv = ReportExportManager.createCsv(context, "تقرير_السندات_$wellName", lines)
                    VoucherDocumentManager.shareFile(context, csv, "text/csv", "مشاركة تقرير السندات")
                }, modifier = Modifier.weight(1f), icon = Icons.Default.TableView)
            }
            SecondaryButton("طباعة جميع السندات", {
                val lines = filteredVouchers.flatMapIndexed { index, voucher ->
                    listOf("========== سند ${index + 1} ==========") + voucherReportLine(voucher).lines()
                }
                val pdf = ReportExportManager.createPdf(context, "تقرير_السندات_$wellName", lines)
                runCatching { ReportExportManager.printPdf(context, "تقرير السندات", pdf) }
                    .onFailure { Toast.makeText(context, it.message ?: "تعذرت الطباعة", Toast.LENGTH_LONG).show() }
            }, icon = Icons.Default.Print)
            if (filteredVouchers.isEmpty()) EmptyState("لا توجد سندات ضمن هذا التصنيف.", Icons.Default.Receipt)
            filteredVouchers.forEachIndexed { index, voucher ->
                val expanded = expandedVoucherId == voucher.id
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InfoRow("${index + 1}. ${voucher.number} · ${voucher.type}", voucher.status.label())
                    InfoRow("المستفيد", voucher.beneficiaryName.ifBlank { "-" })
                    InfoRow("القيمة / المتبقي", "${moneyWithCurrency(voucher.amount, voucher.currency)} / ${moneyWithCurrency(voucher.remaining, voucher.currency)}")
                    InfoRow("التاريخ", formatTime(voucher.createdAt))
                    if (expanded) Text(voucherReportLine(voucher), style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton(if (expanded) "إخفاء التفاصيل" else "تفاصيل السند", {
                            expandedVoucherId = if (expanded) null else voucher.id
                        }, modifier = Modifier.weight(1f), icon = Icons.Default.ExpandMore)
                        SecondaryButton("PDF السند", {
                            val pdf = ReportExportManager.createPdf(context, "سند_${voucher.number}", voucherReportLine(voucher).lines())
                            VoucherDocumentManager.shareFile(context, pdf, "application/pdf", "مشاركة سند ${voucher.number}")
                        }, modifier = Modifier.weight(1f), icon = Icons.Default.PictureAsPdf)
                    }
                }
            }
        }


        }

        if (selectedReportSection == "OPERATIONS") {
        AppCard {
            SectionTitle("التقارير التشغيلية والختامية", Icons.Default.Analytics)
            Text("كل تقرير يُحسب من سجلات البئر الفعلية، ويُصفّى حسب تاريخ العملية، وتُتاح الأنواع التي يسمح بها دور المستخدم فقط.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (operationalKinds.isNotEmpty()) {
                Text("اختر نوع التقرير", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    operationalKinds.forEach { kind ->
                        FilterChip(
                            selected = operationalKind == kind,
                            onClick = { selectedOperationalKind = kind },
                            label = { Text(kind.title, maxLines = 1) },
                            leadingIcon = if (operationalKind == kind) ({ Icon(Icons.Default.Check, contentDescription = null) }) else null
                        )
                    }
                }
                InfoRow("عدد تفاصيل التقرير", operationalReport.lines.size.toString())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCard("المقبوض", formatMoney(operationalReport.totalIncome), Icons.Default.TrendingUp, Modifier.weight(1f))
                    StatCard("المصروف", formatMoney(operationalReport.totalExpense), Icons.Default.TrendingDown, Modifier.weight(1f))
                }
                InfoRow("المستحقات", formatMoney(operationalReport.totalDue))
                if (operationalKind == OperationalReportKind.PUMPING || operationalKind == OperationalReportKind.DELIVERY ||
                    operationalKind == OperationalReportKind.BENEFICIARIES || operationalKind == OperationalReportKind.ANNUAL_CLOSING) {
                    InfoRow("المياه المطلوبة", operationalReport.waterRequested.toString())
                    InfoRow("المياه المضخوخة", operationalReport.waterPumped.toString())
                    InfoRow("المياه المسلّمة", operationalReport.waterDelivered.toString())
                    InfoRow("المياه المتبقية للتسليم", operationalReport.waterRemaining.toString())
                }
                if (operationalKind == OperationalReportKind.ANNUAL_CLOSING) {
                    InfoRow("رصيد الإقفال", formatMoney(operationalReport.closingBalance))
                }
                if (operationalReport.lines.isEmpty()) EmptyState("لا توجد بيانات مسجلة ضمن الفترة المحددة.", Icons.Default.Inbox)
                operationalReport.lines.forEachIndexed { index, line ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("${index + 1}. $line", style = MaterialTheme.typography.bodySmall)
                }
                if (operationalReport.note.isNotBlank()) {
                    Text(operationalReport.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val title = "${operationalKind.title}_$wellName"
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("PDF", {
                        val pdf = ReportExportManager.createPdf(context, title, operationalReport.lines)
                        VoucherDocumentManager.shareFile(context, pdf, "application/pdf", "مشاركة التقرير PDF")
                    }, modifier = Modifier.weight(1f), icon = Icons.Default.PictureAsPdf)
                    SecondaryButton("CSV", {
                        val csv = ReportExportManager.createCsv(context, title, operationalReport.lines)
                        VoucherDocumentManager.shareFile(context, csv, "text/csv", "مشاركة التقرير CSV")
                    }, modifier = Modifier.weight(1f), icon = Icons.Default.TableView)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("حفظ PDF", {
                        val pdf = ReportExportManager.createPdf(context, title, operationalReport.lines)
                        VoucherDocumentManager.savePdfToDevice(context, pdf, "${title.replace(Regex("[^A-Za-z0-9_-]"), "_")}.pdf")
                            .onSuccess { Toast.makeText(context, "تم حفظ التقرير في التنزيلات", Toast.LENGTH_LONG).show() }
                            .onFailure { Toast.makeText(context, it.message ?: "تعذر حفظ التقرير", Toast.LENGTH_LONG).show() }
                    }, modifier = Modifier.weight(1f), icon = Icons.Default.SaveAlt)
                    SecondaryButton("طباعة", {
                        val pdf = ReportExportManager.createPdf(context, title, operationalReport.lines)
                        runCatching { ReportExportManager.printPdf(context, title, pdf) }
                            .onFailure { Toast.makeText(context, it.message ?: "تعذرت الطباعة", Toast.LENGTH_LONG).show() }
                    }, modifier = Modifier.weight(1f), icon = Icons.Default.Print)
                }
            } else {
                EmptyState("لا توجد تقارير متاحة لهذا الدور.", Icons.Default.Lock)
            }
        }


        }

        if (selectedReportSection == "FINANCIAL") {
        AppCard {
            SectionTitle("إعداد التقرير", Icons.Default.Assessment)
            InfoRow("البئر", wellName)
            if (availableTypes.isNotEmpty()) {
                Text("اختر نوع التقرير المالي", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    availableTypes.forEach { item ->
                        FilterChip(
                            selected = type == item,
                            onClick = { selectedType = item },
                            label = { Text(item.label(), maxLines = 1) },
                            leadingIcon = if (type == item) ({ Icon(Icons.Default.Check, contentDescription = null) }) else null
                        )
                    }
                }
            } else {
                EmptyState("لا توجد تقارير مالية متاحة لهذا الدور. استخدم كشف حساب المستفيد إذا كنت مستفيداً.", Icons.Default.Lock)
            }
            AppTextField(
                period,
                { period = it },
                "الفترة: يوم YYYY-MM-DD أو شهر YYYY-MM أو سنة YYYY أو نطاق YYYY-MM-DD..YYYY-MM-DD — فارغ = كامل السجل"
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("تحديث", { /* report is derived from the latest Room state */ }, modifier = Modifier.weight(1f), icon = Icons.Default.Refresh)
                PrimaryButton("مشاركة / تصدير", {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        this.type = "text/csv"
                        putExtra(Intent.EXTRA_SUBJECT, "تقرير ${type.label()} - $wellName")
                        putExtra(Intent.EXTRA_TEXT, exportText)
                    }
                    context.startActivity(Intent.createChooser(send, "مشاركة التقرير"))
                }, modifier = Modifier.weight(1f), icon = Icons.Default.FileDownload)
            }
        }


        }

        if (selectedReportSection == "FINANCIAL") {
        if (availableTypes.isNotEmpty()) AppCard {
            SectionTitle(type.label(), Icons.Default.Assessment)
            if (!report.available) {
                EmptyState(report.note, Icons.Default.Info)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCard("الإيرادات", formatMoney(report.totalIncome), Icons.Default.TrendingUp, Modifier.weight(1f))
                    StatCard("المصروفات", formatMoney(report.totalExpense), Icons.Default.TrendingDown, Modifier.weight(1f))
                }
                InfoRow("الفائض / العجز / الرصيد", formatMoney(report.surplus))
                if (report.lines.isEmpty()) EmptyState(report.note.ifBlank { "لا توجد سجلات في الفترة المحددة." }, Icons.Default.Inbox)
                report.lines.forEachIndexed { index, line ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("${index + 1}. $line", style = MaterialTheme.typography.bodyMedium)
                }
                if (report.note.isNotBlank()) {
                    Text(report.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }


        }

        if (selectedReportSection == "AUDIT") {
        if (hasPerm(state, Perm.VIEW_AUDIT)) AppCard {
            SectionTitle("ملخص التدقيق والمساءلة", Icons.Default.Policy)
            InfoRow("الملاحظات الرقابية", audit.notes.toString())
            InfoRow("المخالفات", audit.violations.toString())
            InfoRow("التوصيات", audit.recommendations.toString())
            InfoRow("الأحداث الموثقة", audit.lines.getOrNull(4)?.substringAfter(": ") ?: "0")
            InfoRow("محاولات مرفوضة", audit.deniedActions.toString())
            Text("تُعرض الأرقام من سجل التدقيق والملاحظات الفعلية للبئر، ولا تُنشأ بيانات افتراضية.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        }


    }
}
