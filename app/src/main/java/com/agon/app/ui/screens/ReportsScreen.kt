package com.agon.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
    val availableTypes = remember(vm.role) {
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
    val type = selectedType.takeIf { it in availableTypes } ?: availableTypes.first()
    val report = remember(state, vm.wellId, type, period) {
        FinancialReports.build(state, vm.wellId, type, period.trim())
    }
    val audit = remember(state, vm.wellId, period) {
        AuditReports.build(state, vm.wellId, period.trim())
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
        AppCard {
            SectionTitle("تقارير السندات", Icons.Default.Receipt)
            Text("سجل مرتب حسب تاريخ الإنشاء ورقم السند، مع تقرير شامل أو مشاركة كل سند منفرداً.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DropdownPicker("تصنيف السندات", voucherTypes, voucherFilter, { voucherFilter = it; expandedVoucherId = null })
            InfoRow("عدد السندات", filteredVouchers.size.toString())
            InfoRow("إجمالي القيمة", moneyWithCurrency(filteredVouchers.sumOf { it.amount }, vm.currentWell?.currency ?: Currency.YER))
            InfoRow("إجمالي المدفوع", moneyWithCurrency(filteredVouchers.sumOf { it.paidAmount }, vm.currentWell?.currency ?: Currency.YER))
            InfoRow("إجمالي المتبقي", moneyWithCurrency(filteredVouchers.sumOf { it.remaining }, vm.currentWell?.currency ?: Currency.YER))
            PrimaryButton("مشاركة التقرير الكامل للسندات", {
                val body = buildString {
                    appendLine("التقرير الشامل للسندات")
                    appendLine("البئر: $wellName")
                    appendLine("التصنيف: ${voucherTypes.first { it.first == voucherFilter }.second}")
                    appendLine("عدد السندات: ${filteredVouchers.size}")
                    appendLine()
                    filteredVouchers.forEachIndexed { index, voucher ->
                        appendLine("========== سند ${index + 1} ==========")
                        appendLine(voucherReportLine(voucher))
                        appendLine()
                    }
                }
                shareReport("التقرير الشامل للسندات - $wellName", body)
            }, icon = Icons.Default.FileDownload)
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
                        SecondaryButton("مشاركة هذا السند", {
                            shareReport("سند ${voucher.number} - $wellName", voucherReportLine(voucher))
                        }, modifier = Modifier.weight(1f), icon = Icons.Default.Share)
                    }
                }
            }
        }

        AppCard {
            SectionTitle("إعداد التقرير", Icons.Default.Assessment)
            InfoRow("البئر", wellName)
            DropdownPicker(
                "نوع التقرير",
                availableTypes.map { it.name to it.label() },
                type.name,
                { value -> selectedType = StatementType.valueOf(value) }
            )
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

        AppCard {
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

        AppCard {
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
