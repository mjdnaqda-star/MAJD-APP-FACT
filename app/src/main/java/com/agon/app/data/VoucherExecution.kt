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
    action: String, now: Long, detail: String,
    previousStatus: String = "", newStatus: String = "",
    deviceId: String = "", sessionId: String = ""
) = AuditEntry(
    eid(), actorId, actorName, action, v.type.label(), v.id, v.wellId, now,
    "${v.number} · $detail", actorRole?.name, "نجاح",
    previousStatus = previousStatus, newStatus = newStatus,
    deviceId = deviceId, sessionId = sessionId
)

object VoucherExecution {

    fun keyFor(voucherId: String) = VOUCHER_EXEC_PREFIX + voucherId
    fun increaseLinkKey(increaseVoucherId: String) = "increase-link:$increaseVoucherId"

    /**
     * ربط سند الزيادة المعتمد بالسند الأصلي وتحديث كمياته وأرصدته تلقائياً (once-only).
     */
    fun propagateIncreaseToBase(
        state: AppState,
        inc: Voucher,
        actorId: String,
        actorName: String,
        actorRole: Role?,
        now: Long
    ): AppState {
        val baseId = inc.linkedVoucherId ?: return state
        if (inc.type != VoucherType.INCREASE) return state
        val linkKey = increaseLinkKey(inc.id)
        if (state.executedTransactionIds.contains(linkKey)) return state
        val base = state.vouchers.firstOrNull { it.id == baseId && it.wellId == inc.wellId } ?: return state
        if (base.type.category() != VoucherCategory.WATER_SALE) return state
        if (base.status !in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)) return state

        val newRequestedQty = base.requestedQty + inc.requestedQty
        val newAmount = base.amount + inc.amount
        val newDiscount = base.discount + inc.discount
        val newPumpRemaining = (newRequestedQty - base.pumpedQty).coerceAtLeast(0)
        val newRemaining = (newAmount - newDiscount - base.paidAmount).coerceAtLeast(0L)
        val reopen = base.status == VoucherStatus.CLOSED && (newPumpRemaining > 0 || newRemaining > 0L)
        val newBaseStatus = if (reopen) VoucherStatus.APPROVED else base.status
        val netInc = (inc.amount - inc.discount).coerceAtLeast(0L)
        val baseDetail = "تحديث تلقائي بسند الزيادة المعتمد ${inc.number} (${inc.id}) · +${inc.requestedQty} ${inc.unit} · +${moneyWithCurrency(netInc, inc.currency)} · المعتمد: $actorName ($actorId) · ${formatTime(now)}"
        val updatedBase = base.copy(
            requestedQty = newRequestedQty,
            amount = newAmount,
            discount = newDiscount,
            maxSessions = (base.maxSessions + inc.requestedQty).coerceIn(1, 9999),
            pumpingLocked = newPumpRemaining == 0,
            status = newBaseStatus,
            auditTrail = base.auditTrail + VoucherAudit(
                VoucherAction.APPROVED, actorId, actorName, actorRole, now, newBaseStatus, 0L, baseDetail
            )
        )
        return state.copy(
            vouchers = state.vouchers.map { if (it.id == base.id) updatedBase else it }.distinctBy { it.id },
            executedTransactionIds = state.executedTransactionIds + linkKey
        )
    }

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

        val linkedBase = if (v.type == VoucherType.INCREASE && v.linkedVoucherId != null) {
            val base = state.vouchers.firstOrNull { it.id == v.linkedVoucherId && it.wellId == v.wellId }
                ?: return ExecutionOutcome.Denied("السند الأصلي المرتبط بسند الزيادة غير موجود في هذا البئر")
            if (base.type.category() != VoucherCategory.WATER_SALE ||
                base.status !in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
            ) {
                return ExecutionOutcome.Denied("السند الأصلي المرتبط بسند الزيادة غير معتمد")
            }
            if (state.isConsolidatedIncrease(base)) {
                return ExecutionOutcome.Denied("لا يمكن ربط سند زيادة بسند زيادة مُرحّل — اربطه بالسند الأصلي")
            }
            base
        } else null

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

        val opId = v.operationId.ifBlank { "OP-${v.id}" }
        fun payment(kind: PaymentKind, amount: Long, note: String, supplierId: String? = null, beneficiaryId: String? = null) =
            Payment(eid(), eid(), v.wellId, voucherId = v.id, supplierId = supplierId,
                beneficiaryId = beneficiaryId, amount = amount, currency = v.currency,
                method = v.paymentMethod, kind = kind, beforeApproval = false,
                createdBy = actorId, createdByName = actorName, createdAt = now,
                note = "$note · $executionId", operationId = opId)

        when (v.type) {
            VoucherType.DISBURSEMENT -> {
                // التوقيع الأول لا يكمل الاعتماد المزدوج ولا ينتج أثراً مالياً حتى التوقيع الثاني المستقل
                val firstStatus = if (actorRole == Role.ACCOUNTANT) DocStatus.WAITING_MANAGER else DocStatus.WAITING_ACCOUNTANT
                expenses = expenses + Expense(
                    eid(), v.number, v.wellId, v.notes.ifBlank { "سند صرف" }, v.amount, v.currency,
                    v.notes, v.paymentMethod, 0L, firstStatus,
                    if (actorRole == Role.MANAGER) Approval(actorId, actorName, now) else null,
                    if (actorRole == Role.ACCOUNTANT) Approval(actorId, actorName, now) else null,
                    v.createdBy, v.createdByName, v.createdAt, voucherId = v.id
                )
            }
            VoucherType.PURCHASE -> {
                // لا قيد مالي (PAYABLE) ولا إضافة مخزون قبل اكتمال الاعتماد المزدوج وإثبات الاستلام
                val firstStatus = if (actorRole == Role.ACCOUNTANT) DocStatus.WAITING_MANAGER else DocStatus.WAITING_ACCOUNTANT
                purchases = purchases + Purchase(
                    eid(), v.number, v.wellId, v.supplierId, v.supplierName, v.itemName,
                    v.itemQty, v.itemUnit, if (v.itemQty > 0) v.amount / v.itemQty else v.amount,
                    v.amount, v.currency, v.paymentMethod, 0L, firstStatus,
                    if (actorRole == Role.MANAGER) Approval(actorId, actorName, now) else null,
                    if (actorRole == Role.ACCOUNTANT) Approval(actorId, actorName, now) else null,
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

        val baseRef = linkedBase?.let { " · مرجع السند الأصلي: ${it.number} (${it.id})" } ?: ""
        val approvalDetail = if (isWater) {
            "اعتماد أمين الصندوق: $actorName ($actorId) · تاريخ الاعتماد: ${formatTime(now)}$baseRef · بلا تحصيل نقدي"
        } else {
            "اعتماد الطرف المخول: $actorName ($actorId) · ${formatTime(now)}"
        }
        val trail = v.auditTrail +
            VoucherAudit(VoucherAction.APPROVED, actorId, actorName, actorRole, now, newStatus, effect, approvalDetail) +
            VoucherAudit(VoucherAction.EXECUTED, actorId, actorName, actorRole, now, newStatus, effect,
                when {
                    isWater && linkedBase != null -> "ربط وتحديث السند الأصلي ${linkedBase.number} وإتاحة الزيادة للتشغيل والتوزيع والحسابات"
                    isWater -> "تفعيل السند مباشرة للتشغيل والتوزيع والحسابات (دون إسناد مدير)"
                    awaitsTreasurer -> "اعتماد بانتظار تنفيذ المحصّل / إثبات الاستلام"
                    else -> "تنفيذ الأثر المالي/التشغيلي"
                })
        val updated = v.copy(
            status = newStatus, approverId = actorId, approverName = actorName, approverRole = actorRole,
            approvedBy = actorName, approvedAt = now, executionId = executionId, executedAt = now,
            effectAmount = effect, operationId = opId, auditTrail = trail
        )
        val sess = state.session
        val rawNext = state.copy(
            vouchers = state.vouchers.map { if (it.id == v.id) updated else it }.distinctBy { it.id },
            payments = state.payments + newPayments,
            expenses = expenses, purchases = purchases,
            inventoryItems = inventoryItems, stockMovements = stockMovements,
            executedTransactionIds = state.executedTransactionIds + key,
            audit = state.audit + auditEntry(
                v, actorId, actorName, actorRole,
                if (linkedBase != null) "اعتماد سند زيادة وربطه بالأصل" else "اعتماد وتنفيذ سند",
                now,
                "المنشئ ${v.createdByName} · المعتمد $actorName ($actorId) · تاريخ الاعتماد ${formatTime(now)}$baseRef · الأثر ${formatMoney(effect)}",
                previousStatus = v.status.label(),
                newStatus = newStatus.label(),
                deviceId = sess?.deviceId.orEmpty(),
                sessionId = sess?.sessionId.orEmpty()
            ),
            notifications = state.notifications + AppNotification(
                eid(), v.wellId,
                if (isWater) listOf(Role.OPERATOR.name, Role.DISTRIBUTOR.name, Role.ACCOUNTANT.name, Role.MANAGER.name, Role.BENEFICIARY.name)
                else listOf(Role.MANAGER.name, Role.ACCOUNTANT.name, Role.OPERATOR.name),
                when {
                    linkedBase != null -> "اعتماد سند زيادة وتحديث ${linkedBase.number}"
                    isWater -> "سند مياه معتمد جاهز للتشغيل والتوزيع"
                    else -> "اعتماد وتنفيذ سند"
                },
                "${v.number} · ${v.type.label()}$baseRef", now, refId = linkedBase?.id ?: v.id
            )
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "Voucher", updated.id, "APPROVE", updated.wellId, now,
                    sess?.deviceId.orEmpty(), key
                )
            )
        }
        val next = propagateIncreaseToBase(rawNext, updated, actorId, actorName, actorRole, now)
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
        val secondApproval = Approval(actor.id, actor.name, now)
        val opId = v.operationId.ifBlank { "OP-${v.id}" }
        val extraPayments = if (v.type == VoucherType.PURCHASE &&
            state.payments.none { it.voucherId == v.id && it.kind == PaymentKind.PAYABLE }
        ) {
            listOf(
                Payment(
                    eid(), eid(), v.wellId, voucherId = v.id, supplierId = v.supplierId,
                    amount = v.amount, currency = v.currency, method = v.paymentMethod,
                    kind = PaymentKind.PAYABLE, beforeApproval = false,
                    createdBy = actor.id, createdByName = actor.name, createdAt = now,
                    note = "فاتورة ${v.invoiceNumber.ifBlank { v.number }} · ${v.supplierName} · ${v.executionId ?: "EX-${v.id}"}",
                    operationId = opId
                )
            )
        } else emptyList()
        val updated = v.copy(
            coApproverId = actor.id, coApproverName = actor.name,
            coApproverRole = actor.role, coApprovedAt = now,
            auditTrail = v.auditTrail + VoucherAudit(VoucherAction.APPROVED, actor.id, actor.name,
                actor.role, now, v.status, 0L, "التوقيع الثاني المستقل")
        )
        val next = state.copy(
            vouchers = state.vouchers.map { if (it.id == v.id) updated else it },
            payments = state.payments + extraPayments,
            expenses = state.expenses.map { e ->
                if (e.voucherId == v.id) e.copy(
                    status = DocStatus.APPROVED,
                    managerApproval = e.managerApproval ?: if (actor.role == Role.MANAGER) secondApproval else e.managerApproval,
                    accountantApproval = e.accountantApproval ?: if (actor.role == Role.ACCOUNTANT) secondApproval else e.accountantApproval
                ) else e
            },
            purchases = state.purchases.map { p ->
                if (p.voucherId == v.id) p.copy(
                    status = DocStatus.APPROVED,
                    managerApproval = p.managerApproval ?: if (actor.role == Role.MANAGER) secondApproval else p.managerApproval,
                    accountantApproval = p.accountantApproval ?: if (actor.role == Role.ACCOUNTANT) secondApproval else p.accountantApproval
                ) else p
            },
            audit = state.audit + AuditEntry(eid(), actor.id, actor.name, "التوقيع الثاني",
                v.type.label(), v.id, v.wellId, now,
                "${v.number} · التوقيع الأول ${v.approverName} · الثاني ${actor.name}",
                actor.role?.name, "نجاح")
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "Voucher", v.id, "CO_APPROVE", v.wellId, now,
                    state.session?.deviceId.orEmpty(), "co-approve:${v.id}"
                )
            )
        }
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
        val opId = v.operationId.ifBlank { "OP-${v.id}" }
        val pay = Payment(eid(), eid(), v.wellId, voucherId = v.id, beneficiaryId = v.beneficiaryId,
            supplierId = v.supplierId, amount = v.amount, currency = v.currency,
            method = PaymentMethod.CASH, kind = PaymentKind.EXPENSE, beforeApproval = false,
            createdBy = actor.id, createdByName = actor.name, createdAt = now,
            note = "تنفيذ صرف ${v.number} · $executionId", operationId = opId)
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
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "Voucher", v.id, "DISBURSE", v.wellId, now,
                    state.session?.deviceId.orEmpty(), key
                )
            )
        }
        return ExecutionOutcome.Success(next, -v.amount)
    }

    /**
     * إثبات الاستلام الفعلي — أمين المخزن فقط، بعد الاعتماد المزدوج، بإثبات، مرة واحدة.
     * المخزون لا يزيد إلا بالكمية المقبولة فعلياً (qty)؛ والمرفوض والتالف يُسجّلان للتدقيق دون إدخالهما للمخزون.
     */
    fun receiveGoods(
        state: AppState,
        voucherId: String,
        qty: Int,
        proof: String,
        actor: Actor,
        now: Long,
        rejectedQty: Int = 0,
        damagedQty: Int = 0,
        shortageNote: String = ""
    ): ExecutionOutcome {
        val v = state.vouchers.firstOrNull { it.id == voucherId }
            ?: return ExecutionOutcome.Denied("السند غير موجود")
        val check = checkGoodsReceipt(state, actor, v)
        if (check is PolicyResult.Denied) return ExecutionOutcome.Denied(check.reason)
        if (qty < 0 || rejectedQty < 0 || damagedQty < 0)
            return ExecutionOutcome.Denied("الكميات المستلمة والمرفوضة والتالفة لا تقبل قيماً سالبة")
        val accountedTotal = qty + rejectedQty + damagedQty
        if (accountedTotal <= 0 || accountedTotal > v.itemQty)
            return ExecutionOutcome.Denied("مجموع الكميات المقبولة والمرفوضة والتالفة ($accountedTotal) يتجاوز المطلوب (${v.itemQty})")
        if (proof.isBlank()) return ExecutionOutcome.Denied("إثبات الاستلام إلزامي")
        val shortage = (v.itemQty - accountedTotal).coerceAtLeast(0)
        val key = receiveKey(v.id)
        val name = v.itemName.ifBlank { "صنف مشتريات" }
        val existing = state.inventoryItems.firstOrNull { it.wellId == v.wellId && it.name == name }
        val itemId = existing?.id ?: eid()
        val items = if (qty > 0) {
            if (existing != null)
                state.inventoryItems.map { if (it.id == itemId) it.copy(qty = it.qty + qty) else it }
            else state.inventoryItems + InventoryItem(itemId, v.wellId, name, v.itemUnit, qty, 0, "المخزن الرئيسي")
        } else state.inventoryItems
        val detailNote = buildString {
            append("إثبات: $proof · ${v.number} · مقبول $qty")
            if (rejectedQty > 0) append(" · مرفوض $rejectedQty")
            if (damagedQty > 0) append(" · تالف $damagedQty")
            if (shortage > 0) append(" · عجز $shortage")
            if (shortageNote.isNotBlank()) append(" (${shortageNote.trim()})")
        }
        val movements = if (qty > 0) {
            state.stockMovements + StockMovement(eid(), v.wellId, itemId, name, qty, "استلام فعلي", v.id, now, detailNote)
        } else state.stockMovements
        val updated = v.copy(
            receivedQty = qty,
            rejectedQty = rejectedQty,
            damagedQty = damagedQty,
            shortageNote = shortageNote.trim(),
            auditTrail = v.auditTrail + VoucherAudit(
                VoucherAction.EXECUTED, actor.id, actor.name, actor.role, now, v.status, 0L,
                "استلام مخزني: مقبول $qty · مرفوض $rejectedQty · تالف $damagedQty · عجز $shortage · إثبات $proof"
            )
        )
        val sess = state.session
        val next = state.copy(
            vouchers = state.vouchers.map { if (it.id == v.id) updated else it },
            inventoryItems = items,
            stockMovements = movements,
            purchases = state.purchases.map {
                if (it.voucherId == v.id) it.copy(
                    receivedQty = qty,
                    rejectedQty = rejectedQty,
                    damagedQty = damagedQty,
                    shortageNote = shortageNote.trim()
                ) else it
            },
            executedTransactionIds = state.executedTransactionIds + key,
            audit = state.audit + AuditEntry(
                eid(), actor.id, actor.name, "إثبات استلام", v.type.label(),
                v.id, v.wellId, now, "$qty ${v.itemUnit} مقبول · مرفوض $rejectedQty · تالف $damagedQty · $proof",
                actor.role?.name, "نجاح",
                previousStatus = v.status.label(), newStatus = "تم الاستلام المخزني",
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "Voucher", v.id, "RECEIVE_GOODS", v.wellId, now,
                    sess?.deviceId.orEmpty(), key
                )
            )
        }
        return ExecutionOutcome.Success(next, 0L)
    }
}

sealed class DeliveryOutcome {
    data class Success(val state: AppState, val deliveryId: String) : DeliveryOutcome()
    data class Denied(val reason: String) : DeliveryOutcome()
}

/** تنفيذ دفعة تسليم فعلية من الموزع المخوّل — فقط بعد الضخ الفعلي وبمعرّف يمنع التكرار. */
object DeliveryExecution {
    fun deliveryKey(deliveryNo: String) = "delivery:$deliveryNo"

    fun apply(
        state: AppState,
        actor: Actor,
        voucherId: String,
        qty: Int,
        responsible: String,
        note: String,
        deliveryId: String,
        deliveryNo: String,
        now: Long
    ): DeliveryOutcome {
        val v = state.vouchers.firstOrNull { it.id == voucherId }
            ?: return DeliveryOutcome.Denied("السند غير موجود")
        if (actor.role != Role.DISTRIBUTOR)
            return DeliveryOutcome.Denied("تسجيل تسليم المياه من صلاحية الموزّع المرتبط بالبئر فقط")
        val cap = requireCapability(state, actor, Res.DELIVERY, Cap.CREATE, v.wellId)
        if (cap is PolicyResult.Denied) return DeliveryOutcome.Denied(cap.reason)
        if (state.isConsolidatedIncrease(v))
            return DeliveryOutcome.Denied("الكمية مُرحّلة إلى السند الأصلي — سجّل التسليم على السند الأصلي المرتبط")
        if (v.status !in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED))
            return DeliveryOutcome.Denied("التسليم للسند المعتمد فقط")
        if (qty <= 0) return DeliveryOutcome.Denied("الكمية يجب أن تكون أكبر من صفر")
        val availableToDeliver = v.pumpedQty - v.deliveredQty
        if (v.pumpedQty <= 0 || availableToDeliver <= 0)
            return DeliveryOutcome.Denied("لا يمكن تسجيل تسليم فعلي قبل ضخ الكمية — المضخوخ المتاح 0 ${v.unit}")
        if (qty > availableToDeliver)
            return DeliveryOutcome.Denied("لا يمكن تسليم أكثر من الكمية المضخوخة المتبقية ($availableToDeliver)")
        val key = deliveryKey(deliveryNo)
        if (state.executedTransactionIds.contains(key))
            return DeliveryOutcome.Denied("تم تسجيل دفعة التسليم هذه مسبقاً — يُمنع التكرار")

        val d = Delivery(
            id = deliveryId, number = deliveryNo, voucherId = voucherId, wellId = v.wellId,
            qty = qty, responsible = responsible.ifBlank { actor.name }, deliveredAt = now, note = note,
            status = "COMPLETED", startedAt = now, endedAt = now, distributorId = actor.id
        )
        val newDelivered = v.deliveredQty + qty
        val canClose = newDelivered >= v.requestedQty && v.remaining == 0L && v.pumpingLocked
        val nextStatus = if (canClose) VoucherStatus.CLOSED else v.status
        val next = state.copy(
            deliveries = state.deliveries + d,
            executedTransactionIds = state.executedTransactionIds + key,
            vouchers = state.vouchers.map {
                if (it.id == voucherId) it.copy(
                    deliveredQty = newDelivered,
                    status = nextStatus,
                    auditTrail = it.auditTrail + VoucherAudit(
                        VoucherAction.EXECUTED, actor.id, actor.name, actor.role, now, nextStatus, 0L,
                        "تسليم دفعة $qty ${v.unit} · المتبقي للتسليم ${(v.pumpedQty - newDelivered).coerceAtLeast(0)}"
                    )
                ) else it
            },
            audit = state.audit + AuditEntry(
                eid(), actor.id, actor.name, "تسليم دفعة", "سند", voucherId, v.wellId, now,
                "$deliveryNo · $qty ${v.unit}", actor.role?.name, "نجاح"
            )
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "Delivery", deliveryId, "CREATE", v.wellId, now,
                    state.session?.deviceId.orEmpty(), key
                )
            )
        }
        return DeliveryOutcome.Success(next, deliveryId)
    }
}
