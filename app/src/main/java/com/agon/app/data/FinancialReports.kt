package com.agon.app.data

/*
 * النماذج والكشوف المالية — كل رقم محسوب من سجلات AppState الفعلية.
 * لا توجد قيم ثابتة أو أرقام وهمية؛ النماذج غير المتاحة تُعلن صراحةً.
 */

data class ReportData(
    val type: StatementType, val period: String, val available: Boolean = true,
    val lines: List<String> = emptyList(),
    val totalIncome: Long = 0L, val totalExpense: Long = 0L,
    val surplus: Long = 0L, val note: String = ""
)

object FinancialReports {

    /** يقبل يوماً YYYY-MM-DD أو شهراً YYYY-MM أو سنة YYYY أو نطاقاً شاملاً YYYY-MM-DD..YYYY-MM-DD. */
    fun matchesPeriod(ts: Long, period: String): Boolean {
        val value = period.trim()
        if (value.isBlank()) return true
        val day = todayOnly(ts)
        val range = value.split("..")
        if (range.size == 2) {
            val start = range[0].trim()
            val end = range[1].trim()
            if (start.length != 10 || end.length != 10 || start > end) return false
            return day >= start && day <= end
        }
        return when (value.length) {
            10 -> day == value
            7 -> monthOf(ts) == value
            4 -> yearOf(ts) == value
            else -> false
        }
    }

    private fun inPeriod(ts: Long, type: StatementType, period: String): Boolean {
        val value = period.trim()
        if (value.contains("..")) return matchesPeriod(ts, value)
        return when (type) {
            StatementType.DAILY_REVENUE, StatementType.DAILY_EXPENSES -> todayOnly(ts) == value
            StatementType.MONTHLY_REVENUE_EXPENSE, StatementType.MONTHLY_EXPENSES -> monthOf(ts) == value
            StatementType.ANNUAL_ACCOUNT, StatementType.ANNUAL_EXPENSES -> yearOf(ts) == value
            else -> matchesPeriod(ts, value)
        }
    }

    fun build(state: AppState, wellId: String?, type: StatementType, period: String): ReportData {
        if (!type.available()) return ReportData(type, period, available = false,
            note = "لا توجد وحدة رواتب في المشروع — لم يُنشأ كشف وهمي")
        val currency = state.wells.firstOrNull { it.id == wellId }?.currency ?: Currency.YER
        val payments = state.payments.filter { it.wellId == wellId }
        val vouchers = state.vouchers.filter { it.wellId == wellId }
        val entries = state.accountingEntries.filter { it.wellId == wellId }
        val invoices = state.invoices.filter { it.wellId == wellId }
        val deposits = state.deposits.filter { it.wellId == wellId }
        val movements = state.stockMovements.filter { it.wellId == wellId }
        val expenses = state.expenses.filter { it.wellId == wellId }
        val purchases = state.purchases.filter { it.wellId == wellId }

        fun money(v: Long) = moneyWithCurrency(v, currency)

        return when (type) {
            StatementType.DAILY_REVENUE -> {
                val rows = payments.filter { inPeriod(it.createdAt, type, period) &&
                    (it.kind == PaymentKind.INITIAL || it.kind == PaymentKind.REMAINING || it.kind == PaymentKind.COLLECTION) }
                    .map { "${todayOnly(it.createdAt)} · ${it.kind.label()} · ${money(it.amount)} · ${it.createdByName}" }
                val total = payments.filter { inPeriod(it.createdAt, type, period) &&
                    (it.kind == PaymentKind.INITIAL || it.kind == PaymentKind.REMAINING || it.kind == PaymentKind.COLLECTION) }
                    .sumOf { it.amount }
                ReportData(type, period, lines = rows, totalIncome = total, surplus = total,
                    note = if (rows.isEmpty()) "لا مقبوضات مسجلة في هذا اليوم" else "")
            }
            StatementType.DAILY_EXPENSES, StatementType.MONTHLY_EXPENSES, StatementType.ANNUAL_EXPENSES -> {
                val rows = payments.filter { inPeriod(it.createdAt, type, period) &&
                    (it.kind == PaymentKind.EXPENSE || it.kind == PaymentKind.PURCHASE || it.kind == PaymentKind.DEPOSIT) }
                    .map { "${todayOnly(it.createdAt)} · ${it.kind.label()} · ${money(it.amount)} · ${it.note}" }
                val total = payments.filter { inPeriod(it.createdAt, type, period) &&
                    (it.kind == PaymentKind.EXPENSE || it.kind == PaymentKind.PURCHASE || it.kind == PaymentKind.DEPOSIT) }
                    .sumOf { it.amount }
                ReportData(type, period, lines = rows, totalExpense = total, surplus = -total,
                    note = if (rows.isEmpty()) "لا مصروفات مسجلة في هذه الفترة" else "")
            }
            StatementType.MONTHLY_REVENUE_EXPENSE, StatementType.ANNUAL_ACCOUNT,
            StatementType.FINANCIAL_PERFORMANCE -> {
                val inc = payments.filter { inPeriod(it.createdAt, type, period) &&
                    (it.kind == PaymentKind.INITIAL || it.kind == PaymentKind.REMAINING || it.kind == PaymentKind.COLLECTION) }
                    .sumOf { it.amount }
                val out = payments.filter { inPeriod(it.createdAt, type, period) &&
                    (it.kind == PaymentKind.EXPENSE || it.kind == PaymentKind.PURCHASE || it.kind == PaymentKind.DEPOSIT) }
                    .sumOf { it.amount }
                val waterApproved = vouchers.filter {
                    it.type.category() == VoucherCategory.WATER_SALE &&
                        it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
                        inPeriod(it.createdAt, type, period)
                }
                val nonConsolidatedWater = waterApproved.filterNot { state.isConsolidatedIncrease(it) }
                val billedWater = nonConsolidatedWater.sumOf { (it.amount - it.discount).coerceAtLeast(0L) }
                val uncollectedWater = nonConsolidatedWater.sumOf { it.remaining }
                val rows = listOf(
                    "إجمالي الإيرادات: ${money(inc)}",
                    "إجمالي المصروفات: ${money(out)}",
                    "الفائض / العجز: ${money(inc - out)}",
                    "عدد السندات: ${vouchers.count { inPeriod(it.createdAt, type, period) }}",
                    "سندات المياه والزيادات المعتمدة: ${waterApproved.size} (قيمة ${money(billedWater)} · متبقي غير محصّل ${money(uncollectedWater)})",
                    "عدد القيود الدفترية: ${entries.count { inPeriod(it.createdAt, type, period) }}",
                    "الفواتير الصادرة: ${invoices.count { inPeriod(it.createdAt, type, period) }}"
                )
                ReportData(type, period, lines = rows, totalIncome = inc, totalExpense = out,
                    surplus = inc - out,
                    note = "محسوب من القيود الفعلية؛ ظهور سندات المياه المعتمدة لا يسجّل قبضاً نقدياً تلقائياً")
            }
            StatementType.RECEIPT_REGISTER -> {
                val rows = vouchers.filter { it.type == VoucherType.RECEIPT && inPeriod(it.createdAt, type, period) }
                    .map { "${it.number} · ${it.beneficiaryName} · ${money(it.amount)} · ${it.status.label()}" } +
                    payments.filter { it.kind == PaymentKind.COLLECTION && inPeriod(it.createdAt, type, period) }
                        .map { "${it.number} · ${it.kind.label()} · ${money(it.amount)} · ${it.createdByName}" }
                val total = rows.sumOf { 0L } + vouchers.filter { it.type == VoucherType.RECEIPT && inPeriod(it.createdAt, type, period) }.sumOf { it.amount }
                ReportData(type, period, lines = rows, totalIncome = total, surplus = total,
                    note = if (rows.isEmpty()) "لا سندات قبض مسجلة" else "")
            }
            StatementType.DISBURSEMENT_REGISTER -> {
                val rows = vouchers.filter { it.type == VoucherType.DISBURSEMENT && inPeriod(it.createdAt, type, period) }
                    .map { "${it.number} · ${it.notes.ifBlank { "-" }} · ${money(it.amount)} · ${it.status.label()} · التوقيع الثاني: ${it.coApproverName.ifBlank { "-" }}" }
                val total = vouchers.filter { it.type == VoucherType.DISBURSEMENT && inPeriod(it.createdAt, type, period) }.sumOf { it.amount }
                ReportData(type, period, lines = rows, totalExpense = total, surplus = -total,
                    note = if (rows.isEmpty()) "لا سندات صرف مسجلة" else "")
            }
            StatementType.FUND_REGISTER -> {
                val rows = payments.filter { inPeriod(it.createdAt, type, period) }
                    .sortedByDescending { it.createdAt }
                    .map { "${todayOnly(it.createdAt)} · ${it.kind.label()} · ${money(it.amount)} · ${it.createdByName} · ${it.note}" }
                ReportData(type, period, lines = rows,
                    totalIncome = payments.filter { inPeriod(it.createdAt, type, period) &&
                        (it.kind == PaymentKind.INITIAL || it.kind == PaymentKind.REMAINING || it.kind == PaymentKind.COLLECTION) }.sumOf { it.amount },
                    totalExpense = payments.filter { inPeriod(it.createdAt, type, period) &&
                        (it.kind == PaymentKind.EXPENSE || it.kind == PaymentKind.PURCHASE || it.kind == PaymentKind.DEPOSIT) }.sumOf { it.amount },
                    note = if (rows.isEmpty()) "لا حركات صندوق مسجلة" else "")
            }
            StatementType.FUND_BALANCE -> ReportData(type, period,
                lines = listOf("رصيد الصندوق الحالي: ${money(boxBalanceOf(state, wellId))}",
                    "عدد الحركات: ${payments.size}",
                    "عدد الإيداعات: ${deposits.size}"),
                totalIncome = 0L, totalExpense = 0L, surplus = boxBalanceOf(state, wellId))
            StatementType.BANK_DEPOSIT -> {
                val rows = deposits.filter { inPeriod(it.createdAt, type, period) }
                    .map { "${todayOnly(it.createdAt)} · ${money(it.amount)} · إثبات: ${it.proof} · ${it.createdByName}" }
                val total = deposits.filter { inPeriod(it.createdAt, type, period) }.sumOf { it.amount }
                ReportData(type, period, lines = rows, totalExpense = total, surplus = -total,
                    note = if (rows.isEmpty()) "لا إيداعات مسجلة — التنفيذ للمحصّل فقط" else "")
            }
            StatementType.STOCK_MOVEMENT -> {
                val rows = movements.filter { inPeriod(it.createdAt, type, period) }
                    .sortedByDescending { it.createdAt }
                    .map { "${todayOnly(it.createdAt)} · ${it.itemName} · ${if (it.qtyDelta > 0) "+" else ""}${it.qtyDelta} ${it.refType} · ${it.note}" }
                ReportData(type, period, lines = rows,
                    note = if (rows.isEmpty()) "لا حركات مخزون مسجلة" else "")
            }
            StatementType.PAYROLL -> ReportData(type, period, available = false,
                note = "لا توجد وحدة رواتب في المشروع")
        }
    }
}
