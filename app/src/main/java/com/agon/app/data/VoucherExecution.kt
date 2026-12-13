package com.agon.app.data

import java.util.UUID

/*
 * تنفيذ السند بعد الاعتماد — تحويل خالص واحد لحالة التطبيق يُطبّق داخل معاملة ذرية.
 * لا يحدث أي أثر مالي أو تشغيلي قبل نجاح checkApproval.
 */

const val VOUCHER_EXEC_PREFIX = "voucher-exec:"

sealed class ExecutionOutcome {
    data class Success(val state: AppState, val effectAmount: Long) : ExecutionOutcome()
    data class Denied(val reason: String) : ExecutionOutcome()
}

private fun eid() = "E-" + UUID.randomUUID().toString().take(10).uppercase()

/** قيمة الأثر المالي بإشارة: موجب للقبض، سالب للصرف. */
fun financialEffectOf(v: Voucher): Long = when (v.type) {
    // الصرف والمشتريات لا تُخصم عند الاعتماد: ينفّذها المحصّل بعده (المرحلة الثانية)
    VoucherType.DISBURSEMENT, VoucherType.PURCHASE -> 0L
    VoucherType.RECEIPT -> v.amount
    VoucherType.SETTLEMENT -> v.amount * (if (v.settlementDirection >= 0) 1L else -1L)
    VoucherType.TRANSFER -> 0L
    else -> 0L
}

/** رصيد الصندوق المحسوب من القيود الفعلية (تُستخدم من الـ ViewModel والاختبارات). */
fun boxBalanceOf(state: AppState, wellId: String?): Long {
    val approvedIds = state.vouchers.filter {
        it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
    }.map { it.id }.toSet()
    val ps = state.payments.filter { it.wellId == wellId }
    val income = ps.filter {
        (it.kind == PaymentKind.INITIAL || it.kind == PaymentKind.REMAINING || it.kind == PaymentKind.COLLECTION) &&
            (it.voucherId == null || it.voucherId in approvedIds)
    }.sumOf { it.amount }
    val outcome = ps.filter {
        it.kind == PaymentKind.EXPENSE || it.kind == PaymentKind.PURCHASE ||
            it.kind == PaymentKind.SUPPLIER || it.kind == PaymentKind.DEPOSIT
    }.sumOf { it.amount }
    return income - outcome
}

private fun auditEntry(
    v: Voucher, actorId: String, actorName: String, actorRole: Role?,
    action: String, now: Long, detail: String
) = AuditEntry(
    eid(), actorId, actorName, action, v.type.label(), v.id, v.wellId, now,
    "${v.number} · $detail", actorRole?.name, "نجاح"
)

object VoucherExecution {

    fun keyFor(voucherId: String) = VOUCHER_EXEC_PREFIX + voucherId

    /**
     * يُعيد حالة جديدة كاملة؛ المستودع يلتزم بها ذرياً once-only عبر executedTransactionIds.
     */
    fun apply(
        state: AppState, voucherId: String,
        actorId: String, actorName: String, actorRole: Role?, now: Long
    ): ExecutionOutcome {
        val v = state.vouchers.firstOrNull { it.id == voucherId }
            ?: return ExecutionOutcome.Denied("السند غير موجود")
        val check = checkApproval(state, v, actorId, actorRole)
        if (check is PolicyResult.Denied) return ExecutionOutcome.Denied(check.reason)
        val key = keyFor(v.id)
        if (state.executedTransactionIds.contains(key))
            return ExecutionOutcome.Denied("منع التكرار: هذا السند نُفّذ بمعرّف سابق")

        val executionId = "EX-" + v.id
        val effect = financialEffectOf(v)
        val isWater = v.type.category() == VoucherCategory.WATER_SALE
        val awaitsTreasurer = v.type == VoucherType.DISBURSEMENT || v.type == VoucherType.PURCHASE
        val newStatus = if (isWater || awaitsTreasurer) VoucherStatus.APPROVED else VoucherStatus.EXECUTED

        val newPayments = mutableListOf<Payment>()
        var expenses = state.expenses
        var purchases = state.purchases
        var inventoryItems = state.inventoryItems
        var stockMovements = state.stockMovements

        fun payment(kind: PaymentKind, amount: Long, note: String, supplierId: String? = null, beneficiaryId: String? = null) =
            Payment(eid(), eid(), v.wellId, voucherId = v.id, supplierId = supplierId,
                beneficiaryId = beneficiaryId, amount = amount, currency = v.currency,
                method = v.paymentMethod, kind = kind, beforeApproval = false,
                createdBy = actorId, createdByName = actorName, createdAt = now,
                note = "$note · $executionId")

        when (v.type) {
            VoucherType.DISBURSEMENT -> {
                // لا خصم قبل الاعتماد ولا عنده: المحصّل ينفّذ الصرف بعد الاعتماد إن كانت نقدية
                expenses = expenses + Expense(
                    eid(), v.number, v.wellId, v.notes.ifBlank { "سند صرف" }, v.amount, v.currency,
                    v.notes, v.paymentMethod, 0L, DocStatus.APPROVED,
                    Approval(v.createdBy, v.createdByName, v.createdAt),
                    Approval(actorId, actorName, now),
                    v.createdBy, v.createdByName, v.createdAt, voucherId = v.id
                )
            }
            VoucherType.PURCHASE -> {
                // لا يُضاف المخزون هنا: يحتاج إثبات استلام فعلي من المحصّل (receiveGoods)
                newPayments += payment(PaymentKind.PAYABLE, v.amount,
                    "فاتورة ${v.invoiceNumber.ifBlank { v.number }} · ${v.supplierName}", supplierId = v.supplierId)
                purchases = purchases + Purchase(
                    eid(), v.number, v.wellId, v.supplierId, v.supplierName, v.itemName,
                    v.itemQty, v.itemUnit, if (v.itemQty > 0) v.amount / v.itemQty else v.amount,
                    v.amount, v.currency, v.paymentMethod, 0L, DocStatus.APPROVED,
                    Approval(v.createdBy, v.createdByName, v.createdAt),
                    Approval(actorId, actorName, now),
                    0, v.createdBy, v.createdByName, v.createdAt,
                    voucherId = v.id, note = "فاتورة ${v.invoiceNumber}"
                )
            }
            VoucherType.RECEIPT ->
                newPayments += payment(PaymentKind.COLLECTION, v.amount, "تحصيل سند قبض ${v.number}", beneficiaryId = v.beneficiaryId)
            VoucherType.SETTLEMENT ->
                newPayments += payment(
                    if (v.settlementDirection >= 0) PaymentKind.COLLECTION else PaymentKind.EXPENSE,
                    v.amount, "تسوية ${v.number}", supplierId = v.supplierId,
                    beneficiaryId = v.beneficiaryId
                )
            VoucherType.TRANSFER -> {
                newPayments += payment(PaymentKind.EXPENSE, v.amount, "خصم من الصندوق المصدر ${v.number}")
                newPayments += payment(PaymentKind.COLLECTION, v.amount, "إضافة للصندوق الوجهة ${v.number}")
            }
            else -> Unit // سندات المياه والزيادات والتسليم: تفعيل تشغيلي بلا أثر مالي
        }

        val approvalDetail = if (isWater) {
            "اعتماد أمين الصندوق: $actorName ($actorId) · تاريخ الاعتماد: ${formatTime(now)} · بلا تحصيل نقدي"
        } else {
            "اعتماد الطرف المخول: $actorName ($actorId) · ${formatTime(now)}"
        }
        val trail = v.auditTrail +
            VoucherAudit(VoucherAction.APPROVED, actorId, actorName, actorRole, now, newStatus, effect, approvalDetail) +
            VoucherAudit(VoucherAction.EXECUTED, actorId, actorName, actorRole, now, newStatus, effect,
                when {
                    isWater -> "تفعيل السند للضخ"
                    awaitsTreasurer -> "اعتماد بانتظار تنفيذ المحصّل / إثبات الاستلام"
                    else -> "تنفيذ الأثر المالي/التشغيلي"
                })
        val updated = v.copy(
            status = newStatus, approverId = actorId, approverName = actorName, approverRole = actorRole,
            approvedBy = actorName, approvedAt = now, executionId = executionId, executedAt = now,
            effectAmount = effect, auditTrail = trail
        )
        val next = state.copy(
            vouchers = state.vouchers.map { if (it.id == v.id) updated else it },
            payments = state.payments + newPayments,
            expenses = expenses, purchases = purchases,
            inventoryItems = inventoryItems, stockMovements = stockMovements,
            executedTransactionIds = state.executedTransactionIds + key,
            audit = state.audit + auditEntry(
                v, actorId, actorName, actorRole, "اعتماد وتنفيذ سند", now,
                "المنشئ ${v.createdByName} · المعتمد $actorName ($actorId) · تاريخ الاعتماد ${formatTime(now)} · الأثر ${formatMoney(effect)}"
            ),
            notifications = state.notifications + AppNotification(
                eid(), v.wellId,
                if (isWater) listOf(Role.OPERATOR.name, Role.MANAGER.name)
                else listOf(Role.MANAGER.name, Role.ACCOUNTANT.name, Role.OPERATOR.name),
                if (isWater) "سند مياه معتمد جاهز للضخ" else "اعتماد وتنفيذ سند",
                "${v.number} · ${v.type.label()}", now, refId = v.id
            )
        )
        return ExecutionOutcome.Success(next, effect)
    }

    /**
     * التوقيع الثاني المستقل لطلبات الصرف/التوريد: يُسجّل منفصلاً عن التوقيع الأول،
     * ولا يُسمح بالتنفيذ قبله. لا يغيّر المبلغ أو المستفيد.
     */
    fun coApprove(state: AppState, voucherId: String, actor: Actor, now: Long): ExecutionOutcome {
        val v = state.vouchers.firstOrNull { it.id == voucherId }
            ?: return ExecutionOutcome.Denied("السند غير موجود")
        val check = checkCoApproval(state, actor, v)
        if (check is PolicyResult.Denied) return ExecutionOutcome.Denied(check.reason)
        val updated = v.copy(
            coApproverId = actor.id, coApproverName = actor.name,
            coApproverRole = actor.role, coApprovedAt = now,
            auditTrail = v.auditTrail + VoucherAudit(VoucherAction.APPROVED, actor.id, actor.name,
                actor.role, now, v.status, 0L, "التوقيع الثاني المستقل")
        )
        val next = state.copy(
            vouchers = state.vouchers.map { if (it.id == v.id) updated else it },
            audit = state.audit + AuditEntry(eid(), actor.id, actor.name, "التوقيع الثاني",
                v.type.label(), v.id, v.wellId, now,
                "${v.number} · التوقيع الأول ${v.approverName} · الثاني ${actor.name}",
                actor.role?.name, "نجاح")
        )
        return ExecutionOutcome.Success(next, 0L)
    }

    fun disburseKey(voucherId: String) = "disburse-exec:" + voucherId
    fun receiveKey(voucherId: String) = "receive-exec:" + voucherId

    /**
     * تنفيذ الصرف بعد الاعتماد — المحصّل فقط، نقدي فقط، مرة واحدة، دون تغيير المبلغ أو المستفيد.
     */
    fun executeDisbursement(
        state: AppState, voucherId: String, actor: Actor, now: Long
    ): ExecutionOutcome {
        val v = state.vouchers.firstOrNull { it.id == voucherId }
            ?: return ExecutionOutcome.Denied("السند غير موجود")
        val check = checkDisbursementExecution(state, actor, v)
        if (check is PolicyResult.Denied) return ExecutionOutcome.Denied(check.reason)
        val key = disburseKey(v.id)
        val executionId = "DIS-" + v.id
        val pay = Payment(eid(), eid(), v.wellId, voucherId = v.id, beneficiaryId = v.beneficiaryId,
            supplierId = v.supplierId, amount = v.amount, currency = v.currency,
            method = PaymentMethod.CASH, kind = PaymentKind.EXPENSE, beforeApproval = false,
            createdBy = actor.id, createdByName = actor.name, createdAt = now,
            note = "تنفيذ صرف ${v.number} · $executionId")
        val updated = v.copy(status = VoucherStatus.EXECUTED, effectAmount = -v.amount,
            executedAt = now, executionId = v.executionId ?: executionId,
            auditTrail = v.auditTrail + VoucherAudit(VoucherAction.EXECUTED, actor.id, actor.name,
                actor.role, now, VoucherStatus.EXECUTED, -v.amount, "صرف نقدي من المحصّل"))
        val next = state.copy(
            vouchers = state.vouchers.map { if (it.id == v.id) updated else it },
            payments = state.payments + pay,
            expenses = state.expenses.map { if (it.voucherId == v.id) it.copy(paid = v.amount, status = DocStatus.EXECUTED) else it },
            purchases = state.purchases.map { if (it.voucherId == v.id) it.copy(paid = v.amount, status = DocStatus.EXECUTED) else it },
            executedTransactionIds = state.executedTransactionIds + key,
            audit = state.audit + AuditEntry(eid(), actor.id, actor.name, "تنفيذ صرف", v.type.label(),
                v.id, v.wellId, now, "${v.number} · ${formatMoney(v.amount)}", actor.role?.name, "نجاح")
        )
        return ExecutionOutcome.Success(next, -v.amount)
    }

    /**
     * إثبات الاستلام الفعلي — المحصّل فقط، بعد الاعتماد، بإثبات، مرة واحدة.
     * المخزون لا يتغير إلا هنا.
     */
    fun receiveGoods(
        state: AppState, voucherId: String, qty: Int, proof: String, actor: Actor, now: Long
    ): ExecutionOutcome {
        val v = state.vouchers.firstOrNull { it.id == voucherId }
            ?: return ExecutionOutcome.Denied("السند غير موجود")
        val check = checkGoodsReceipt(state, actor, v)
        if (check is PolicyResult.Denied) return ExecutionOutcome.Denied(check.reason)
        if (qty <= 0 || qty > v.itemQty) return ExecutionOutcome.Denied("الكمية المستلمة غير صحيحة")
        if (proof.isBlank()) return ExecutionOutcome.Denied("إثبات الاستلام إلزامي")
        val key = receiveKey(v.id)
        val name = v.itemName.ifBlank { "صنف مشتريات" }
        val existing = state.inventoryItems.firstOrNull { it.wellId == v.wellId && it.name == name }
        val itemId = existing?.id ?: eid()
        val items = if (existing != null)
            state.inventoryItems.map { if (it.id == itemId) it.copy(qty = it.qty + qty) else it }
        else state.inventoryItems + InventoryItem(itemId, v.wellId, name, v.itemUnit, qty, 0, "المخزن الرئيسي")
        val movement = StockMovement(eid(), v.wellId, itemId, name, qty, "استلام فعلي",
            v.id, now, "إثبات: $proof · ${v.number}")
        val updated = v.copy(receivedQty = qty,
            auditTrail = v.auditTrail + VoucherAudit(VoucherAction.EXECUTED, actor.id, actor.name,
                actor.role, now, v.status, 0L, "استلام فعلي $qty ${v.itemUnit} · إثبات $proof"))
        val next = state.copy(
            vouchers = state.vouchers.map { if (it.id == v.id) updated else it },
            inventoryItems = items, stockMovements = state.stockMovements + movement,
            purchases = state.purchases.map { if (it.voucherId == v.id) it.copy(receivedQty = qty) else it },
            executedTransactionIds = state.executedTransactionIds + key,
            audit = state.audit + AuditEntry(eid(), actor.id, actor.name, "إثبات استلام", v.type.label(),
                v.id, v.wellId, now, "$qty ${v.itemUnit} · $proof", actor.role?.name, "نجاح")
        )
        return ExecutionOutcome.Success(next, 0L)
    }
}
