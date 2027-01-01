package com.agon.app.data

import java.util.UUID

/*
 * المرحلة الرابعة — سند القبض عند استلام المال فعلياً فقط.
 * تحويل خالص يُستخدم من AppViewModel.recordReceipt داخل معاملة ذرية،
 * وقابل للاختبار دون سياق أندرويد.
 */

sealed class ReceiptOutcome {
    data class Success(val state: AppState, val remaining: Long) : ReceiptOutcome()
    data class Denied(val reason: String) : ReceiptOutcome()



}

private fun rid() = "R-" + UUID.randomUUID().toString().take(10).uppercase()

object ReceiptExecution {

    fun receiptKey(receiptNo: String) = "receipt:$receiptNo"

    fun apply(
        state: AppState, wellId: String, actor: Actor,
        voucherId: String?, beneficiaryId: String?, amount: Long,
        receiptNo: String, now: Long
    ): ReceiptOutcome {
        if (amount <= 0) return ReceiptOutcome.Denied("أدخل المبلغ المستلم فعلياً")
        if (receiptNo.isBlank()) return ReceiptOutcome.Denied("رقم سند القبض إلزامي")
        val v = voucherId?.let { id -> state.vouchers.firstOrNull { it.id == id && it.wellId == wellId } }
        if (voucherId != null && v == null) return ReceiptOutcome.Denied("السند المرتبط غير موجود")
        if (v != null) {
            if (state.isConsolidatedIncrease(v))
                return ReceiptOutcome.Denied("الرصيد مُرحّل إلى السند الأصلي — سجّل التحصيل على السند الأصلي المرتبط")
            if (v.status !in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED))
                return ReceiptOutcome.Denied("التحصيل بموجب سند معتمد فقط")
            if (amount > v.remaining) return ReceiptOutcome.Denied("المبلغ أكبر من المتبقي على السند")
        }
        val key = receiptKey(receiptNo)
        if (state.executedTransactionIds.contains(key) ||
            state.payments.any { it.receiptNo == receiptNo && it.wellId == wellId })
            return ReceiptOutcome.Denied("رقم سند القبض مسجّل مسبقاً — يُمنع التكرار")

        val currency = state.wells.firstOrNull { it.id == wellId }?.currency ?: Currency.YER
        val opId = v?.operationId?.ifBlank { "OP-${v.id}" } ?: "OP-$receiptNo"
        val pay = Payment(rid(), receiptNo, wellId, voucherId = voucherId,
            beneficiaryId = beneficiaryId ?: v?.beneficiaryId, amount = amount, currency = currency,
            method = PaymentMethod.CASH, kind = PaymentKind.COLLECTION, beforeApproval = false,
            createdBy = actor.id, createdByName = actor.name, createdAt = now,
            note = "سند قبض رقم $receiptNo · استلام فعلي", receiptNo = receiptNo, operationId = opId)
        val remaining = v?.let { it.remaining - amount } ?: 0L
        val vouchers = if (v != null) state.vouchers.map {
            if (it.id == v.id) it.copy(paidAmount = it.paidAmount + amount,
                auditTrail = it.auditTrail + VoucherAudit(VoucherAction.COLLECTED, actor.id, actor.name,
                    actor.role, now, it.status, amount,
                    "قبض ${if (amount < it.remaining) "جزئي" else "كامل"} · إيصال $receiptNo")) else it
        } else state.vouchers
        val next = state.copy(
            payments = state.payments + pay, vouchers = vouchers,
            executedTransactionIds = state.executedTransactionIds + key,
            audit = state.audit + AuditEntry(rid(), actor.id, actor.name, "تسجيل قبض فعلي",
                "سند قبض", receiptNo, wellId, now,
                "المقبوض ${formatMoney(amount)} · المتبقي ${formatMoney(remaining)}",
                actor.role?.name, "نجاح")
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "Payment", pay.id, "RECEIPT", wellId, now,
                    state.session?.deviceId.orEmpty(), key
                )
            )
        }
        return ReceiptOutcome.Success(next, remaining)
    }

    /** تحصيل دفعة واحدة على عدة سندات للمستفيد نفسه داخل التزام واحد. */
    fun applyAcrossBeneficiary(
        state: AppState, wellId: String, actor: Actor, beneficiaryId: String,
        amount: Long, receiptNo: String, now: Long
    ): ReceiptOutcome {
        val normalizedReceipt = receiptNo.trim()
        if (amount <= 0L) return ReceiptOutcome.Denied("أدخل مبلغ التحصيل الفعلي")
        if (normalizedReceipt.isBlank()) return ReceiptOutcome.Denied("رقم إيصال التحصيل إلزامي")
        val beneficiary = state.beneficiaries.firstOrNull {
            it.id == beneficiaryId && it.wellId == wellId && !it.archived
        } ?: return ReceiptOutcome.Denied("المستفيد غير موجود في البئر الحالي")
        val key = receiptKey(normalizedReceipt)
        if (key in state.executedTransactionIds ||
            state.payments.any { it.wellId == wellId && it.receiptNo.equals(normalizedReceipt, true) }) {
            return ReceiptOutcome.Denied("رقم إيصال التحصيل مستخدم مسبقاً")
        }
        val debts = state.vouchers.filter { v ->
            v.wellId == wellId && v.beneficiaryId == beneficiaryId &&
                v.type.category() == VoucherCategory.WATER_SALE &&
                v.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
                v.remaining > 0L && !state.isConsolidatedIncrease(v)
        }.sortedWith(compareBy<Voucher> { it.createdAt }.thenBy { it.number })
        val totalDue = debts.sumOf { it.remaining }
        if (debts.isEmpty() || totalDue <= 0L) return ReceiptOutcome.Denied("لا توجد سندات معتمدة عليها مديونية لهذا المستفيد")
        if (amount > totalDue) return ReceiptOutcome.Denied("مبلغ التحصيل أكبر من إجمالي المديونية المتبقية")
        var left = amount
        val allocations = mutableListOf<Pair<String, Long>>()
        debts.forEach { voucher ->
            if (left > 0L) {
                val part = minOf(left, voucher.remaining)
                if (part > 0L) allocations += voucher.id to part
                left -= part
            }
        }
        if (left != 0L || allocations.sumOf { it.second } != amount) {
            return ReceiptOutcome.Denied("تعذر توزيع المبلغ بالكامل — أعد تحميل الأرصدة قبل الاعتماد")
        }
        val allocationByVoucher = allocations.toMap()
        val updatedVouchers = state.vouchers.map { voucher ->
            val part = allocationByVoucher[voucher.id] ?: return@map voucher
            voucher.copy(
                paidAmount = voucher.paidAmount + part,
                auditTrail = voucher.auditTrail + VoucherAudit(
                    VoucherAction.COLLECTED, actor.id, actor.name, actor.role, now,
                    voucher.status, part,
                    "تحصيل مجمّع · إيصال " + normalizedReceipt + " · المستفيد " + beneficiary.name
                )
            )
        }
        val currency = state.wells.firstOrNull { it.id == wellId }?.currency ?: Currency.YER
        val details = allocations.joinToString("؛ ") { allocation ->
            val voucher = debts.first { it.id == allocation.first }
            voucher.number + ": " + formatMoney(allocation.second)
        }
        val payment = Payment(
            id = rid(), number = normalizedReceipt, wellId = wellId,
            beneficiaryId = beneficiaryId, amount = amount, currency = currency,
            method = PaymentMethod.CASH, kind = PaymentKind.COLLECTION,
            beforeApproval = false, createdBy = actor.id, createdByName = actor.name,
            createdAt = now, note = "تحصيل مديونية " + beneficiary.name + " · توزيع: " + details,
            receiptNo = normalizedReceipt, operationId = "OP-COL-" + normalizedReceipt
        )
        val next = state.copy(
            vouchers = updatedVouchers,
            payments = state.payments + payment,
            executedTransactionIds = state.executedTransactionIds + key,
            audit = state.audit + AuditEntry(
                rid(), actor.id, actor.name, "تحصيل مديونية مستفيد",
                "إيصال قبض مجمّع", normalizedReceipt, wellId, now,
                "المستفيد " + beneficiary.name + " · المحصّل " + formatMoney(amount) + " · " + details,
                actor.role?.name, "نجاح"
            )
        ).let { st ->
            st.copy(syncQueue = BeneficiaryExecution.appendSyncItem(
                st, "Payment", payment.id, "RECEIPT_ALLOCATION", wellId, now,
                state.session?.deviceId.orEmpty(), key
            ))
        }
        return ReceiptOutcome.Success(next, totalDue - amount)
    }

}
