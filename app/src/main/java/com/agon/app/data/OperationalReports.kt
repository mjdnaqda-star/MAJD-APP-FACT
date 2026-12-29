package com.agon.app.data

import java.time.LocalDate
import java.time.YearMonth

enum class OperationalReportKind(val title: String) {
    ALL_VOUCHERS("سجل جميع السندات"),
    BENEFICIARIES("كشف حساب المستفيدين"),
    FINANCE("التقرير المالي"),
    PUMPING("تقرير الضخ والتشغيل"),
    DELIVERY("تقرير التوزيع والتسليم"),
    USERS("تقرير المستخدمين والموظفين"),
    EXPENSES_PURCHASES("المصروفات والمشتريات"),
    INVENTORY("المخزون والجرد"),
    MAINTENANCE("الصيانة والأعطال"),
    AUDIT("التدقيق والرقابة"),
    ANNUAL_CLOSING("الجرد والحساب الختامي"),
    ALL_OPERATIONS("تقرير جميع عمليات النظام")
}

data class OperationalReport(
    val kind: OperationalReportKind,
    val period: String,
    val lines: List<String>,
    val totalIncome: Long = 0L,
    val totalExpense: Long = 0L,
    val totalDue: Long = 0L,
    val waterRequested: Long = 0L,
    val waterPumped: Long = 0L,
    val waterDelivered: Long = 0L,
    val closingBalance: Long = 0L,
    val waterRemaining: Long = 0L,
    val note: String = ""
)

object OperationalReports {
    private fun inPeriod(at: Long, period: String) = FinancialReports.matchesPeriod(at, period)
    private fun date(at: Long) = todayOnly(at)
    private fun money(amount: Long, currency: Currency) = moneyWithCurrency(amount, currency)

    private fun cashIn(kind: PaymentKind) =
        kind == PaymentKind.INITIAL || kind == PaymentKind.REMAINING || kind == PaymentKind.COLLECTION

    private fun cashOut(kind: PaymentKind) =
        kind == PaymentKind.PURCHASE || kind == PaymentKind.SUPPLIER ||
            kind == PaymentKind.EXPENSE || kind == PaymentKind.DEPOSIT

    private fun periodEnd(period: String): String? {
        val p = period.trim()
        if (p.isBlank()) return todayOnly(nowMillis())
        if (p.contains("..")) return p.substringAfter("..").trim().takeIf { it.length == 10 }
        return when (p.length) {
            10 -> p
            7 -> runCatching { YearMonth.parse(p).atEndOfMonth().toString() }.getOrNull()
            4 -> "${p}-12-31"
            else -> null
        }
    }

    fun build(state: AppState, wellId: String?, kind: OperationalReportKind, period: String): OperationalReport {
        val wid = wellId ?: return OperationalReport(kind, period, emptyList(), note = "اختر البئر أولاً")
        val well = state.wells.firstOrNull { it.id == wid }
        val currency = well?.currency ?: Currency.YER
        val beneficiaryRole = state.session?.role == Role.BENEFICIARY
        val ownBeneficiaryIds = if (beneficiaryRole) state.beneficiaries.filter { it.wellId == wid && it.userId == state.session?.userId }.map { it.id }.toSet() else emptySet()
        val vouchers = state.vouchers.filter { it.wellId == wid && inPeriod(it.createdAt, period) &&
            (!beneficiaryRole || (it.beneficiaryId != null && it.beneficiaryId in ownBeneficiaryIds)) }
        val payments = state.payments.filter { it.wellId == wid && inPeriod(it.createdAt, period) &&
            (!beneficiaryRole || it.beneficiaryId in ownBeneficiaryIds) }
        val expenses = state.expenses.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
        val purchases = state.purchases.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
        val sessions = state.pumpingSessions.filter { it.wellId == wid && inPeriod(if (it.createdAt > 0L) it.createdAt else it.startTime, period) }
        val deliveries = state.deliveries.filter { it.wellId == wid && it.deliveredAt > 0L && inPeriod(it.deliveredAt, period) }
        val activeDeliveryProgress = state.deliveries.filter {
            it.wellId == wid && it.status in setOf("RUNNING", "PAUSED") &&
                inPeriod(if (it.startedAt > 0L) it.startedAt else it.deliveredAt, period)
        }
        val beneficiaries = state.beneficiaries.filter { it.wellId == wid && !it.archived &&
            (!beneficiaryRole || it.id in ownBeneficiaryIds) }
        val wellMemberships = state.memberships.filter { it.wellId == wid && it.status == MembershipStatus.ACTIVE }
        val wellUsers = wellMemberships.filter { !beneficiaryRole || it.userId == state.session?.userId }.mapNotNull { membership ->
            state.users.firstOrNull { it.id == membership.userId }?.let { it to membership }
        }.distinctBy { it.first.id }
        val inc = payments.filter { cashIn(it.kind) }.sumOf { it.amount }
        val out = payments.filter { cashOut(it.kind) }.sumOf { it.amount }
        val due = vouchers.filter { it.type in setOf(VoucherType.WATER, VoucherType.INCREASE) &&
            it.status !in setOf(VoucherStatus.CANCELLED, VoucherStatus.REJECTED) &&
            !state.isConsolidatedIncrease(it) }.sumOf { it.remaining }
        val requested = vouchers.filter { it.type == VoucherType.WATER || it.type == VoucherType.INCREASE }.sumOf { it.requestedQty.toLong() }
        val pumped = sessions.sumOf { it.qty.toLong() }
        val delivered = deliveries.sumOf { it.qty.toLong() } + activeDeliveryProgress.sumOf { it.qty.toLong() }

        fun heading() = listOf(
            "البئر: ${well?.name ?: wid}",
            "الفترة: ${period.ifBlank { "كامل السجل" }}",
            "تاريخ إعداد التقرير: ${formatTime(nowMillis())}",
            "مصدر البيانات: السجلات المحلية المحفوظة والمتزامنة"
        )

        var computedClosingBalance = boxBalanceOf(state, wid)
        val rows = when (kind) {
            OperationalReportKind.ALL_VOUCHERS -> buildList {
                addAll(heading())
                add("عدد السندات: ${vouchers.size}")
                vouchers.sortedWith(compareByDescending<Voucher> { it.createdAt }.thenBy { it.number }).forEach { v ->
                    add("سند ${v.number} | ${v.type.label()} | ${v.beneficiaryName.ifBlank { "-" }} | القيمة ${money(v.amount, v.currency)} | المدفوع ${money(v.paidAmount, v.currency)} | المتبقي ${money(v.remaining, v.currency)} | ${v.status.label()} | ${date(v.createdAt)} | أنشأه ${v.createdByName} | اعتمد ${v.approverName.ifBlank { v.approvedBy.ifBlank { "-" } }}")
                }
            }
            OperationalReportKind.BENEFICIARIES -> buildList {
                addAll(heading())
                add("المستفيد | عدد السندات | الكمية المطلوبة | المضخوخ | المسلّم | إجمالي القيمة | المدفوع | المتبقي")
                beneficiaries.forEach { ben ->
                    val bs = vouchers.filter { it.beneficiaryId == ben.id && it.type in setOf(VoucherType.WATER, VoucherType.INCREASE) }
                    val qty = bs.sumOf { it.requestedQty.toLong() }
                    val bp = bs.sumOf { it.pumpedQty.toLong() }
                    val bd = bs.sumOf { it.deliveredQty.toLong() }
                    val total = bs.sumOf { (it.amount - it.discount).coerceAtLeast(0L) }
                    val paid = bs.sumOf { it.paidAmount }
                    val remaining = bs.sumOf { it.remaining }
                    add("${ben.name} | ${bs.size} | ${qty} ${well?.unitName ?: "وحدة"} | مضخوخ $bp | مسلّم $bd | متبقي مياه ${(qty - bd).coerceAtLeast(0)} | ${money(total, currency)} | ${money(paid, currency)} | ${money(remaining, currency)}")
                }
                add("دفعات مسجلة خلال الفترة:")
                payments.filter { it.beneficiaryId != null }.sortedByDescending { it.createdAt }.forEach { p ->
                    val name = beneficiaries.firstOrNull { it.id == p.beneficiaryId }?.name ?: "مستفيد غير موجود"
                    add("${date(p.createdAt)} | $name | ${money(p.amount, p.currency)} | ${p.kind.label()} | ${p.createdByName} | ${p.note}")
                }
                add("إجمالي المتبقي على المستفيدين ضمن سندات الفترة: ${money(due, currency)}")
            }
            OperationalReportKind.FINANCE -> buildList {
                addAll(heading())
                add("إجمالي المقبوضات الفعلية: ${money(inc, currency)}")
                add("إجمالي المدفوعات والمصروفات النقدية: ${money(out, currency)}")
                add("صافي حركة الفترة: ${money(inc - out, currency)}")
                add("رصيد الصندوق الحالي: ${money(boxBalanceOf(state, wid), currency)}")
                add("المتبقي على المستفيدين: ${money(due, currency)}")
                payments.sortedByDescending { it.createdAt }.forEach { p ->
                    add("${date(p.createdAt)} | ${p.number} | ${p.kind.label()} | ${money(p.amount, p.currency)} | ${p.createdByName} | ${p.note}")
                }
                state.accountingEntries.filter { it.wellId == wid && inPeriod(it.createdAt, period) }.forEach {
                    add("قيد دفتر: ${date(it.createdAt)} | ${it.kind} | ${it.account} | ${money(it.amount, it.currency)} | ${it.description}")
                }
            }
            OperationalReportKind.PUMPING -> buildList {
                addAll(heading())
                val pumpVoucherIds = sessions.map { it.voucherId }.toSet()
                val pumpVouchers = state.vouchers.filter {
                    it.wellId == wid && (inPeriod(it.createdAt, period) || it.id in pumpVoucherIds) &&
                        it.type in setOf(VoucherType.WATER, VoucherType.INCREASE) &&
                        it.status in setOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
                        !state.isConsolidatedIncrease(it)
                }.distinctBy { it.id }
                val requestedForPump = pumpVouchers.sumOf { it.requestedQty.toLong() }
                val pumpedForPump = pumpVouchers.sumOf { it.pumpedQty.toLong() }
                val remainingForPump = pumpVouchers.sumOf { it.pumpRemaining.toLong() }
                add("سندات التشغيل: ${pumpVouchers.size} | المطلوب رفعه للموزّعين: ${requestedForPump} | رفعه المشغّلون: ${pumpedForPump} | المتبقي للموزّعين: ${remainingForPump}")
                add("تفصيل كل سند: رقم السند | المستفيد | الهاتف | المطلوب رفعه | المرفوع فعلياً | المتبقي للموزّع | المشغّل | الحالة")
                pumpVouchers.sortedByDescending { it.createdAt }.forEach { v ->
                    val ben = state.beneficiaries.firstOrNull { it.id == v.beneficiaryId && it.wellId == wid }
                    val phone = ben?.phone?.takeIf { it.isNotBlank() }
                        ?: state.users.firstOrNull { it.id == ben?.userId }?.phone.orEmpty()
                    val voucherSessions = sessions.filter { it.voucherId == v.id }
                    val operator = v.assignedOperatorName.ifBlank {
                        voucherSessions.lastOrNull()?.operatorName.orEmpty()
                    }.ifBlank { voucherSessions.lastOrNull()?.operatorId.orEmpty() }.ifBlank { "غير مسند" }
                    val status = when {
                        v.pumpRemaining == 0 -> "اكتمل الرفع للموزّع"
                        v.pumpedQty > 0 -> "رفع جزئي"
                        else -> "بانتظار التشغيل"
                    }
                    add("${v.number} | ${v.beneficiaryName} | ${phone.ifBlank { "-" }} | ${v.requestedQty} ${v.unit} | ${v.pumpedQty} ${v.unit} | ${v.pumpRemaining} ${v.unit} | ${operator} | ${status}")
                }
                add("تفاصيل جلسات الضخ:")
                sessions.sortedByDescending { if (it.createdAt > 0L) it.createdAt else it.startTime }.forEach { ps ->
                    val v = state.vouchers.firstOrNull { it.id == ps.voucherId && it.wellId == wid }
                    add("${date(if (ps.createdAt > 0L) ps.createdAt else ps.startTime)} | معرّف الجلسة ${ps.id} | ${v?.number ?: ps.voucherId} | ${v?.beneficiaryName ?: "-"} | جلسة ${ps.seq} | الكمية ${ps.qty} | المشغّل ${ps.operatorName} | الحالة ${ps.statusLabelAr()} | المدة ${ps.durationMinutes} دقيقة | ${ps.note}")
                }
            }
            OperationalReportKind.DELIVERY -> buildList {
                addAll(heading())
                val deliveryVoucherIds = (deliveries.map { it.voucherId } + activeDeliveryProgress.map { it.voucherId }).toSet()
                val deliveryVouchers = state.vouchers.filter {
                    it.wellId == wid && (inPeriod(it.createdAt, period) || it.id in deliveryVoucherIds) &&
                        (!beneficiaryRole || (it.beneficiaryId != null && it.beneficiaryId in ownBeneficiaryIds)) &&
                        it.type in setOf(VoucherType.WATER, VoucherType.INCREASE) &&
                        it.status in setOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
                        !state.isConsolidatedIncrease(it)
                }.distinctBy { it.id }
                val requestedForDelivery = deliveryVouchers.sumOf { it.requestedQty.toLong() }
                val pumpedForDelivery = deliveryVouchers.sumOf { it.pumpedQty.toLong() }
                val deliveredForBeneficiaries = deliveryVouchers.sumOf { v ->
                    v.deliveredQty.toLong() + activeDeliveryProgress.filter { it.voucherId == v.id }.sumOf { it.qty.toLong() }
                }
                val remainingForBeneficiaries = deliveryVouchers.sumOf { v ->
                    (v.requestedQty - v.deliveredQty - activeDeliveryProgress.filter { it.voucherId == v.id }.sumOf { it.qty }).coerceAtLeast(0).toLong()
                }
                add("سندات التوزيع: ${deliveryVouchers.size} | المطلوب للمستفيدين: ${requestedForDelivery} | استلمه الموزّعون من المشغّلين: ${pumpedForDelivery} | وزّعوه فعلياً: ${deliveredForBeneficiaries} | المتبقي للمستفيدين: ${remainingForBeneficiaries}")
                add("كشف المستفيدين: رقم السند | اسم المستفيد | الهاتف | المطلوب | المستلم من المشغّل | الموزع للمستفيد | المتاح للتوزيع | المتبقي للمستفيد | حالة التوزيع")
                deliveryVouchers.sortedBy { it.beneficiaryName }.forEach { v ->
                    val ben = state.beneficiaries.firstOrNull { it.id == v.beneficiaryId && it.wellId == wid }
                    val phone = ben?.phone?.takeIf { it.isNotBlank() }
                        ?: state.users.firstOrNull { it.id == ben?.userId }?.phone.orEmpty()
                    val activeForVoucher = activeDeliveryProgress.filter { it.voucherId == v.id }
                    val inProgressQty = activeForVoucher.sumOf { it.qty }
                    val deliveredToDate = v.deliveredQty + inProgressQty
                    val available = (v.pumpedQty - deliveredToDate).coerceAtLeast(0)
                    val remaining = (v.requestedQty - deliveredToDate).coerceAtLeast(0)
                    val status = when {
                        remaining == 0 -> "اكتمل"
                        activeForVoucher.any { it.status == "PAUSED" } -> "متوقف مؤقتاً"
                        activeForVoucher.any { it.status == "RUNNING" } -> "جارٍ التوزيع"
                        deliveredToDate > 0 -> "توزيع جزئي"
                        available > 0 -> "جاهز للتوزيع"
                        else -> "بانتظار ضخ المشغّل"
                    }
                    add("${v.number} | ${v.beneficiaryName} | ${phone.ifBlank { "-" }} | ${v.requestedQty} ${v.unit} | ${v.pumpedQty} ${v.unit} | ${deliveredToDate} ${v.unit} | ${available} ${v.unit} | ${remaining} ${v.unit} | ${status}")
                }
                val activeDistributionSessions = activeDeliveryProgress
                add("جلسات التوزيع المفتوحة أو المتوقفة مؤقتاً: ${activeDistributionSessions.size}")
                activeDistributionSessions.sortedByDescending { it.startedAt }.forEach { d ->
                    val v = state.vouchers.firstOrNull { it.id == d.voucherId && it.wellId == wid }
                    val remaining = ((v?.requestedQty ?: 0) - (v?.deliveredQty ?: 0) - d.qty).coerceAtLeast(0)
                    add("جلسة ${d.number} | ${v?.beneficiaryName ?: "-"} | ${if (d.status == "PAUSED") "متوقف مؤقتاً" else "جارٍ التوزيع"} | الموزع حتى الآن ${d.qty} | المتبقي ${remaining} | بدأ ${date(d.startedAt)} ${formatTime(d.startedAt)} | توقف ${if (d.pausedAt > 0L) formatTime(d.pausedAt) else "-"} | استئناف ${if (d.resumedAt > 0L) formatTime(d.resumedAt) else "-"} | الموزّع ${d.responsible} | ${d.note}")
                }
                add("حركات التسليم المكتملة والمسجلة:")
                deliveries.sortedByDescending { it.deliveredAt }.forEach { d ->
                    val v = state.vouchers.firstOrNull { it.id == d.voucherId && it.wellId == wid }
                    val ben = state.beneficiaries.firstOrNull { it.id == v?.beneficiaryId && it.wellId == wid }
                    val phone = ben?.phone?.takeIf { it.isNotBlank() }
                        ?: state.users.firstOrNull { it.id == ben?.userId }?.phone.orEmpty()
                    val activeProgress = activeDeliveryProgress.filter { it.voucherId == d.voucherId }.sumOf { it.qty }
                    val remaining = ((v?.requestedQty ?: 0) - (v?.deliveredQty ?: 0) - activeProgress).coerceAtLeast(0)
                    add("${date(d.deliveredAt)} | ${d.number} | ${v?.number ?: d.voucherId} | ${ben?.name ?: v?.beneficiaryName ?: "-"} | ${phone.ifBlank { "-" }} | الكمية ${d.qty} | المتبقي ${remaining} | بدأ ${if (d.startedAt > 0L) formatTime(d.startedAt) else "-"} | توقف ${if (d.pausedAt > 0L) formatTime(d.pausedAt) else "-"} | استئناف ${if (d.resumedAt > 0L) formatTime(d.resumedAt) else "-"} | انتهى ${if (d.endedAt > 0L) formatTime(d.endedAt) else formatTime(d.deliveredAt)} | الحالة ${d.status} | الموزّع ${d.responsible} | ${d.note}")
                }
            }
            OperationalReportKind.USERS -> buildList {
                addAll(heading())
                add("عدد المستخدمين النشطين المرتبطين بالبئر: ${wellUsers.count { it.first.active }}")
                wellUsers.sortedBy { it.first.name }.forEach { (user, membership) ->
                    val actions = state.audit.filter { it.actorId == user.id && it.wellId == wid && inPeriod(it.at, period) }
                    add("${user.name} | ${membership.role.label()} | ${user.phone} | ${if (user.active) "نشط" else "موقوف"} | عمليات موثقة خلال الفترة: ${actions.size}")
                    actions.sortedByDescending { it.at }.forEach { a ->
                        add("  ${date(a.at)} | ${a.action} | ${a.entity} | ${a.result} | ${a.details}")
                    }
                }
            }
            OperationalReportKind.EXPENSES_PURCHASES -> buildList {
                addAll(heading())
                add("المصروفات: ${expenses.size} | الإجمالي ${money(expenses.sumOf { it.amount }, currency)} | المدفوع ${money(expenses.sumOf { it.paid }, currency)} | المتبقي ${money(expenses.sumOf { it.remaining }, currency)}")
                expenses.forEach { add("${date(it.createdAt)} | ${it.number} | ${it.category} | ${it.reason} | ${money(it.amount, it.currency)} | مدفوع ${money(it.paid, it.currency)} | متبقي ${money(it.remaining, it.currency)} | ${it.status.label()} | ${it.createdByName}") }
                add("المشتريات: ${purchases.size} | الإجمالي ${money(purchases.sumOf { it.amount }, currency)} | المدفوع ${money(purchases.sumOf { it.paid }, currency)} | المتبقي ${money(purchases.sumOf { it.remaining }, currency)}")
                purchases.forEach { add("${date(it.createdAt)} | ${it.number} | ${it.item} | المورد ${it.supplierName} | الكمية ${it.qty} | المستلم ${it.receivedQty} | ${money(it.amount, it.currency)} | متبقي ${money(it.remaining, it.currency)} | ${it.status.label()}") }
            }
            OperationalReportKind.INVENTORY -> buildList {
                addAll(heading())
                state.inventoryItems.filter { it.wellId == wid }.forEach { item ->
                    val moves = state.stockMovements.filter { it.wellId == wid && it.itemId == item.id && inPeriod(it.createdAt, period) }
                    add("${item.name} | الرصيد الحالي ${item.qty} ${item.unit} | حد الطلب ${item.minQty} | حركات الفترة ${moves.size} | صافي الحركة ${moves.sumOf { it.qtyDelta }}")
                }
                state.stockMovements.filter { it.wellId == wid && inPeriod(it.createdAt, period) }.sortedByDescending { it.createdAt }.forEach {
                    add("${date(it.createdAt)} | ${it.itemName} | ${if (it.qtyDelta > 0) "+" else ""}${it.qtyDelta} | ${it.refType} | ${it.note}")
                }
            }
            OperationalReportKind.MAINTENANCE -> buildList {
                addAll(heading())
                val records = state.maintenanceRecords.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                add("عدد بلاغات الصيانة: ${records.size}")
                records.sortedByDescending { it.createdAt }.forEach { add("${date(it.createdAt)} | ${it.kind} | ${it.description} | ${it.createdByName}") }
                state.equipmentStatuses.filter { it.wellId == wid && inPeriod(it.createdAt, period) }.forEach {
                    add("${date(it.createdAt)} | المعدة ${it.name} | الحالة ${it.status} | ${it.note} | ${it.createdByName}")
                }
            }
            OperationalReportKind.AUDIT -> buildList {
                addAll(heading())
                val events = state.audit.filter { (it.wellId == wid || it.wellId == null) && inPeriod(it.at, period) }
                val notes = state.auditNotes.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                add("الأحداث الموثقة: ${events.size} | المرفوضة: ${events.count { it.result == "مرفوض" }} | الملاحظات: ${notes.size}")
                events.sortedByDescending { it.at }.forEach { add("${date(it.at)} | ${it.actorName} | ${it.actorRole ?: "-"} | ${it.action} | ${it.entity} | ${it.result} | ${it.details}") }
                notes.sortedByDescending { it.createdAt }.forEach { add("${date(it.createdAt)} | ${it.kind} | ${it.title} | ${it.body} | ${it.createdByName} | ${it.recommendation}") }
            }
            OperationalReportKind.ANNUAL_CLOSING -> {
                val end = periodEnd(period)
                val allCash = state.payments.filter { it.wellId == wid }
                val afterEndNet = if (end == null) 0L else allCash.filter { date(it.createdAt) > end }
                    .sumOf { p -> when { cashIn(p.kind) -> p.amount; cashOut(p.kind) -> -p.amount; else -> 0L } }
                val current = boxBalanceOf(state, wid)
                val closing = current - afterEndNet
                val periodNet = inc - out
                val opening = closing - periodNet
                val cutoff = end ?: todayOnly(nowMillis())
                val vouchersAtCutoff = state.vouchers.filter { v ->
                    v.wellId == wid && date(v.createdAt) <= cutoff &&
                        v.type in setOf(VoucherType.WATER, VoucherType.INCREASE) &&
                        v.status !in setOf(VoucherStatus.CANCELLED, VoucherStatus.REJECTED) &&
                        !state.isConsolidatedIncrease(v)
                }
                fun remainingAtCutoff(v: Voucher): Long {
                    val collectedAfter = state.payments.filter { it.wellId == wid && it.voucherId == v.id &&
                        date(it.createdAt) > cutoff && cashIn(it.kind) }.sumOf { it.amount }
                    val paidAtCutoff = (v.paidAmount - collectedAfter).coerceAtLeast(0L)
                    return (v.amount - v.discount - paidAtCutoff).coerceAtLeast(0L)
                }
                val dueAtCutoff = vouchersAtCutoff.sumOf { remainingAtCutoff(it) }
                val requestedAtCutoff = vouchersAtCutoff.sumOf { it.requestedQty.toLong() }
                val pumpedAtCutoff = state.pumpingSessions.filter { it.wellId == wid &&
                    date(if (it.createdAt > 0L) it.createdAt else it.startTime) <= cutoff }.sumOf { it.qty.toLong() }
                val deliveredAtCutoff = state.deliveries.filter { it.wellId == wid && date(it.deliveredAt) <= cutoff }.sumOf { it.qty.toLong() }
                computedClosingBalance = closing
                buildList {
                    addAll(heading())
                    add("رصيد افتتاح الفترة المحسوب من حركة الصندوق: ${money(opening, currency)}")
                    add("إجمالي المقبوضات خلال الفترة: ${money(inc, currency)}")
                    add("إجمالي المصروفات والمدفوعات خلال الفترة: ${money(out, currency)}")
                    add("صافي حركة الفترة: ${money(periodNet, currency)}")
                    add("رصيد الإقفال في نهاية الفترة: ${money(closing, currency)}")
                    add("المستحقات غير المحصلة حتى تاريخ الإقفال: ${money(dueAtCutoff, currency)}")
                    add("عدد السندات خلال الفترة: ${vouchers.size} | جلسات الضخ خلال الفترة: ${sessions.size} | التسليمات خلال الفترة: ${deliveries.size}")
                    add("إجمالي المياه حتى تاريخ الإقفال — المطلوبة: $requestedAtCutoff | المضخوخة: $pumpedAtCutoff | المسلّمة: $deliveredAtCutoff | المتبقي للتسليم: ${(requestedAtCutoff - deliveredAtCutoff).coerceAtLeast(0)}")
                    add("تفصيل الأرصدة المتبقية حسب اسم المستفيد حتى تاريخ الإقفال:")
                    beneficiaries.forEach { ben ->
                        val remaining = vouchersAtCutoff.filter { it.beneficiaryId == ben.id }.sumOf { remainingAtCutoff(it) }
                        if (remaining > 0L) add("${ben.name} | المتبقي ${money(remaining, currency)}")
                    }
                    add("تنبيه محاسبي: رصيد الإقفال يعاد بناؤه من رصيد الصندوق الحالي وحركات القبض والصرف المسجلة بعد تاريخ الإقفال. أي حركة غير مسجلة لا تدخل في الحساب.")
                }
            }
            OperationalReportKind.ALL_OPERATIONS -> buildList {
                addAll(heading())
                val stock = state.stockMovements.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                val depositsInPeriod = state.deposits.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                val entriesInPeriod = state.accountingEntries.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                val invoicesInPeriod = state.invoices.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                val maintenanceInPeriod = state.maintenanceRecords.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                val meterInPeriod = state.meterReadings.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                val pettyInPeriod = state.pettyCashMovements.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                val shiftsInPeriod = state.shifts.filter { it.wellId == wid &&
                    (inPeriod(it.openedAt, period) || (it.closedAt > 0L && inPeriod(it.closedAt, period))) }
                val supplyInPeriod = state.supplyOrders.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                val requestsInPeriod = state.waterRequests.filter { it.wellId == wid && inPeriod(it.createdAt, period) }
                add("السندات: ${vouchers.size} | المدفوعات: ${payments.size} | جلسات الضخ: ${sessions.size} | التسليمات: ${deliveries.size}")
                add("المصروفات: ${expenses.size} | المشتريات: ${purchases.size} | حركات المخزون: ${stock.size}")
                add("الإيداعات: ${depositsInPeriod.size} | القيود المحاسبية: ${entriesInPeriod.size} | الفواتير: ${invoicesInPeriod.size}")
                add("الصيانة: ${maintenanceInPeriod.size} | قراءات العدادات: ${meterInPeriod.size} | حركات العهدة: ${pettyInPeriod.size}")
                add("الورديات: ${shiftsInPeriod.size} | أوامر التوريد: ${supplyInPeriod.size} | طلبات المياه: ${requestsInPeriod.size}")
                depositsInPeriod.forEach { add("${date(it.createdAt)} | إيداع ${money(it.amount, it.currency)} | ${it.createdByName} | إثبات ${it.proof}") }
                entriesInPeriod.forEach { add("${date(it.createdAt)} | قيد ${it.kind} | ${it.account} | ${money(it.amount, it.currency)} | ${it.createdByName}") }
                invoicesInPeriod.forEach { add("${date(it.createdAt)} | فاتورة ${it.number} | ${it.partyName} | ${money(it.amount, it.currency)} | ${it.createdByName}") }
                maintenanceInPeriod.forEach { add("${date(it.createdAt)} | صيانة ${it.kind} | ${it.description} | ${it.createdByName}") }
                meterInPeriod.forEach { add("${date(it.createdAt)} | قراءة عداد سند ${it.voucherId} | ${it.before} → ${it.after} | ${it.createdByName}") }
                pettyInPeriod.forEach { add("${date(it.createdAt)} | عهدة ${it.kind} | ${money(it.amount, currency)} | ${it.description} | ${it.createdByName}") }
                shiftsInPeriod.forEach { add("وردية ${it.id} | فتح ${date(it.openedAt)} | إغلاق ${if (it.closedAt > 0L) date(it.closedAt) else "مفتوحة"} | الرصيد المتوقع ${money(it.expectedBalance, currency)} | الفعلي ${money(it.actualBalance, currency)}") }
                supplyInPeriod.forEach { add("${date(it.createdAt)} | أمر توريد ${it.number} | ${money(it.amount, it.currency)} | ${it.status} | ${it.createdByName}") }
                requestsInPeriod.forEach { add("${date(it.createdAt)} | طلب مياه ${it.requestNumber} | ${it.requestType.label()} | ${it.status.label()} | ${it.beneficiaryName}") }
                state.audit.filter { (it.wellId == wid || it.wellId == null) && inPeriod(it.at, period) }
                    .sortedByDescending { it.at }.forEach { add("${date(it.at)} | ${it.actorName} | ${it.action} | ${it.entity} | ${it.details}") }
            }
        }
        return OperationalReport(kind, period, rows, inc, out, due, requested, pumped, delivered,
            computedClosingBalance, waterRemaining = (requested - delivered).coerceAtLeast(0), note = if (kind == OperationalReportKind.ANNUAL_CLOSING)
                "كشف جرد ختامي محسوب من السجل النقدي المتاح. راجع الحركات غير المسجلة قبل اعتماد الجرد."
            else if (rows.size <= 4) "لا توجد تفاصيل مسجلة ضمن الفترة المحددة." else "")
    }
}
