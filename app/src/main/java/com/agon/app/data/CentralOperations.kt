package com.agon.app.data

/*
 * طبقة الربط المركزي للعمليات (Central Operations Linking Engine):
 * تُسقط حالة التطبيق الموحدة (AppState) إلى سجل عمليات مترابط بدون تكرار،
 * وتجيب عن الأسئلة الرقابية العشرة، وتطبّق عزل الأدوار والبئر والمستخدم.
 */

const val DEFAULT_OVERDUE_THRESHOLD_MS: Long = 24L * 60L * 60L * 1000L

enum class OperationStage(val labelAr: String) {
    NEW_REQUEST("طلب جديد"),
    UNDER_REVIEW("قيد المراجعة"),
    APPROVED("معتمد"),
    TRANSFERRED_TO_PUMPING("منتقل إلى الضخ والتوزيع"),
    PUMPING_ACTIVE("الضخ قيد التنفيذ"),
    PUMPING_PAUSED("الضخ متوقف مؤقتاً"),
    DELIVERING("قيد التوزيع والتسليم"),
    AWAITING_COLLECTION("بانتظار القبض والتحصيل"),
    EXPENSE_AWAITING_APPROVAL("مصروف بانتظار الاعتماد"),
    EXPENSE_AWAITING_DISBURSEMENT("مصروف معتمد بانتظار الصرف"),
    PURCHASE_AWAITING_APPROVAL("مشتريات بانتظار الاعتماد"),
    PURCHASE_AWAITING_RECEIPT("مشتريات بانتظار الاستلام"),
    COMPLETED("مكتمل"),
    REJECTED("مرفوض"),
    CANCELLED("ملغى")
}

enum class OperationFilter(val labelAr: String) {
    ALL("الكل"),
    NEW_REQUESTS("الطلبات الجديدة"),
    UNDER_REVIEW("قيد المراجعة"),
    APPROVED("المعتمدة"),
    TRANSFERRED_TO_PUMPING("المنتقلة إلى الضخ"),
    PUMPING_ACTIVE("الضخ الجاري"),
    PUMPING_PAUSED("الضخ المتوقف"),
    COMPLETED("المكتملة"),
    COLLECTION("القبض"),
    EXPENSES_AWAITING_APPROVAL("المصروفات بانتظار الاعتماد"),
    PURCHASES_AWAITING_APPROVAL("المشتريات بانتظار الاعتماد"),
    PURCHASES_AWAITING_RECEIPT("المشتريات بانتظار الاستلام"),
    OVERDUE("العمليات المتأخرة")
}

data class OperationTransition(
    val title: String,
    val actorId: String,
    val actorName: String,
    val actorRole: Role?,
    val at: Long,
    val fromStage: String,
    val toStage: String,
    val detail: String = "",
    val qtyBefore: Int? = null,
    val qtyAfter: Int? = null,
    val amountBefore: Long? = null,
    val amountAfter: Long? = null
)

data class CentralOperation(
    val operationId: String,
    val operationType: String,
    val orgId: String,
    val wellId: String,
    val createdBy: String,
    val createdByName: String,
    val creatorRole: Role?,
    val reviewedBy: String?,
    val reviewedByName: String,
    val approvedBy: String?,
    val approvedByName: String,
    val coApprovedBy: String?,
    val coApprovedByName: String,
    val executorIds: List<String>,
    val executorNames: List<String>,
    val receivedById: String?,
    val receivedByName: String,
    val beneficiaryId: String?,
    val beneficiaryName: String,
    val beneficiaryUserId: String?,
    val voucherId: String?,
    val voucherNumber: String,
    val linkedVoucherId: String?,
    val requestId: String?,
    val statusLabel: String,
    val stage: OperationStage,
    val createdAt: Long,
    val approvedAt: Long,
    val executedAt: Long,
    val lastActivityAt: Long,
    val isOverdue: Boolean,
    val isConsolidated: Boolean,
    val originalQty: Int,
    val executedQty: Int,
    val remainingQty: Int,
    val deliveredQty: Int,
    val unit: String,
    val amount: Long,
    val paidAmount: Long,
    val remainingAmount: Long,
    val currency: Currency,
    val nextResponsibleRole: Role?,
    val isPurchase: Boolean = false,
    val isExpense: Boolean = false,
    val isWaterSale: Boolean = false,
    val isDeviceOrRegistration: Boolean = false,
    val hasCollectionActivity: Boolean = false,
    val transitions: List<OperationTransition> = emptyList(),
    val assignedOperatorId: String? = null
) {
    fun involvesUser(userId: String): Boolean =
        userId.isNotBlank() && (
            createdBy == userId ||
                reviewedBy == userId ||
                approvedBy == userId ||
                coApprovedBy == userId ||
                receivedById == userId ||
                beneficiaryUserId == userId ||
                userId in executorIds ||
                transitions.any { it.actorId == userId }
            )

    fun isAwaitingActor(state: AppState, userId: String, role: Role?): Boolean {
        if (role == null || userId.isBlank()) return false
        if (stage in setOf(OperationStage.COMPLETED, OperationStage.REJECTED, OperationStage.CANCELLED)) return false
        if (role == Role.BENEFICIARY) {
            return nextResponsibleRole == Role.BENEFICIARY && (beneficiaryUserId == userId || createdBy == userId)
        }
        if (role == Role.OPERATOR && assignedOperatorId != null && assignedOperatorId != userId) {
            return false
        }
        if (stage == OperationStage.EXPENSE_AWAITING_APPROVAL || stage == OperationStage.PURCHASE_AWAITING_APPROVAL) {
            if (voucherId != null) {
                val v = state.vouchers.firstOrNull { it.id == voucherId }
                if (v != null && v.status == VoucherStatus.APPROVED && v.coApproverId == null) {
                    if (v.createdBy == userId || v.approverId == userId) return false
                    return role == Role.MANAGER || role == Role.ACCOUNTANT
                }
            }
        }
        return when {
            nextResponsibleRole == role -> true
            role == Role.DISTRIBUTOR && isWaterSale && !isConsolidated &&
                (executedQty > deliveredQty ||
                    (stage in setOf(OperationStage.TRANSFERRED_TO_PUMPING, OperationStage.PUMPING_ACTIVE, OperationStage.PUMPING_PAUSED) &&
                        remainingQty > 0 && assignedOperatorId == null)) -> true
            role == Role.TREASURER && isWaterSale && !isConsolidated && remainingAmount > 0L &&
                approvedAt > 0L -> true
            role == Role.TREASURER && isPurchase && stage == OperationStage.PURCHASE_AWAITING_RECEIPT &&
                voucherId != null && !state.executedTransactionIds.contains(VoucherExecution.disburseKey(voucherId)) -> true
            else -> false
        }
    }
}

data class UserOperationsSummary(
    val createdByMe: List<CentralOperation> = emptyList(),
    val executedByMe: List<CentralOperation> = emptyList(),
    val approvedByMe: List<CentralOperation> = emptyList(),
    val participatedIn: List<CentralOperation> = emptyList(),
    val awaitingMyAction: List<CentralOperation> = emptyList(),
    val completed: List<CentralOperation> = emptyList()
)

object CentralOperations {

    private fun isTerminal(stage: OperationStage): Boolean =
        stage in setOf(OperationStage.COMPLETED, OperationStage.REJECTED, OperationStage.CANCELLED)

    private fun computeOverdue(stage: OperationStage, lastAt: Long, now: Long, thresholdMs: Long): Boolean {
        if (isTerminal(stage) || lastAt <= 0L || now <= lastAt) return false
        return (now - lastAt) > thresholdMs
    }

    fun buildAllWellOperations(
        state: AppState,
        wellId: String,
        now: Long = nowMillis(),
        overdueThresholdMs: Long = DEFAULT_OVERDUE_THRESHOLD_MS
    ): List<CentralOperation> {
        val well = state.wells.firstOrNull { it.id == wellId }
        val currency = well?.currency ?: Currency.YER
        val orgId = well?.orgId ?: ""
        val result = mutableListOf<CentralOperation>()
        val absorbedRequestIds = mutableSetOf<String>()
        val absorbedExpenseIds = mutableSetOf<String>()
        val absorbedPurchaseIds = mutableSetOf<String>()

        val wellVouchers = state.vouchers.filter { it.wellId == wellId }.distinctBy { it.id }

        // 1) جميع السندات (المياه + الزيادات + المالية والمشتريات والصرف والقبض)
        wellVouchers.forEach { v ->
            val opId = v.operationId.ifBlank { "OP-${v.id}" }
            val linkedReq = state.waterRequests.firstOrNull {
                it.wellId == wellId && (it.generatedVoucherId == v.id || (v.requestId != null && it.id == v.requestId))
            }
            if (linkedReq != null) absorbedRequestIds += linkedReq.id

            val linkedExp = state.expenses.firstOrNull { it.wellId == wellId && it.voucherId == v.id }
            if (linkedExp != null) absorbedExpenseIds += linkedExp.id

            val linkedPur = state.purchases.firstOrNull { it.wellId == wellId && it.voucherId == v.id }
            if (linkedPur != null) absorbedPurchaseIds += linkedPur.id

            val ben = v.beneficiaryId?.let { bid -> state.beneficiaries.firstOrNull { it.id == bid } }
            val benUserId = ben?.userId ?: linkedReq?.beneficiaryUserId

            val sessions = state.pumpingSessions
                .filter { it.wellId == wellId && it.voucherId == v.id }
                .sortedBy { it.createdAt }
            val deliveries = state.deliveries
                .filter { it.wellId == wellId && it.voucherId == v.id }
                .sortedBy { it.deliveredAt }
            val payments = state.payments
                .filter { it.wellId == wellId && it.voucherId == v.id }
                .sortedBy { it.createdAt }
            val deliveryAudits = state.audit
                .filter { it.wellId == wellId && it.entityId == v.id && it.action == "تسليم دفعة" }
            val receiptAudit = state.audit
                .filter { it.wellId == wellId && it.entityId == v.id && it.action == "إثبات استلام" }
                .lastOrNull()

            val transitions = mutableListOf<OperationTransition>()

            if (linkedReq != null) {
                transitions += OperationTransition(
                    title = "إنشاء طلب مستفيد (${linkedReq.requestNumber})",
                    actorId = linkedReq.beneficiaryUserId,
                    actorName = linkedReq.beneficiaryName,
                    actorRole = Role.BENEFICIARY,
                    at = linkedReq.createdAt,
                    fromStage = OperationStage.NEW_REQUEST.labelAr,
                    toStage = OperationStage.UNDER_REVIEW.labelAr,
                    detail = "${linkedReq.requestType.label()} · ${linkedReq.requestedQtyDecimal} ${linkedReq.unit}",
                    qtyBefore = 0,
                    qtyAfter = linkedReq.requestedQty,
                    amountBefore = 0L,
                    amountAfter = linkedReq.calculatedAmount
                )
            }

            var runningPumped = 0
            v.auditTrail.forEach { entry ->
                val title = when (entry.action) {
                    VoucherAction.CREATED -> "إنشاء ${v.type.label()}"
                    VoucherAction.MODIFIED -> "تعديل ${v.type.label()}"
                    VoucherAction.APPROVED -> "اعتماد ${v.type.label()}"
                    VoucherAction.EXECUTED -> "تنفيذ / حركة تشغيلية"
                    VoucherAction.CANCELLED -> if (v.status == VoucherStatus.REJECTED) "رفض" else "إلغاء"
                    VoucherAction.ASSIGNED -> "إسناد مشغّل"
                    VoucherAction.REVIEWED -> "مراجعة"
                    VoucherAction.COLLECTED -> "تحصيل وقبض فعلي"
                    VoucherAction.DEPOSITED -> "إيداع بنكي"
                    VoucherAction.REMAINING -> "توثيق الكمية المتبقية"
                }
                transitions += OperationTransition(
                    title = title,
                    actorId = entry.actorId,
                    actorName = entry.actorName,
                    actorRole = entry.actorRole,
                    at = entry.at,
                    fromStage = v.status.label(),
                    toStage = entry.status.label(),
                    detail = entry.detail,
                    amountAfter = if (entry.effectAmount != 0L) entry.effectAmount else null
                )
            }

            // إدراج جلسات الضخ الدقيقة مع الكمية قبل/بعد إذا لم تكن مفصلة
            sessions.forEach { ps ->
                val beforeQ = runningPumped
                runningPumped = (runningPumped + ps.qty).coerceAtMost(v.requestedQty)
                val psStatusLabel = when (ps.status) {
                    "RUNNING" -> "ضخ قيد التشغيل"
                    "PAUSED" -> "إيقاف مؤقت للضخ"
                    "COMPLETED" -> "اكتمال جلسة ضخ"
                    else -> "إنهاء جلسة ضخ جزئي"
                }
                transitions += OperationTransition(
                    title = "$psStatusLabel (جلسة ${ps.seq})",
                    actorId = ps.operatorId.ifBlank { v.assignedOperatorId.orEmpty() },
                    actorName = ps.operatorName,
                    actorRole = ps.operatorRole ?: Role.OPERATOR,
                    at = if (ps.endTime > 0L) ps.endTime else ps.startTime,
                    fromStage = "مضخوخ $beforeQ",
                    toStage = "مضخوخ $runningPumped / ${v.requestedQty}",
                    detail = buildString {
                        append("المنفذ ${ps.qty} ${v.unit} · المتبقي ${(v.requestedQty - runningPumped).coerceAtLeast(0)}")
                        if (ps.stopReason.isNotBlank()) append(" · السبب: ${ps.stopReason}")
                    },
                    qtyBefore = beforeQ,
                    qtyAfter = runningPumped
                )
            }

            var runningDelivered = 0
            deliveries.forEachIndexed { idx, d ->
                val beforeD = runningDelivered
                runningDelivered += d.qty
                val auditActor = deliveryAudits.getOrNull(idx)
                transitions += OperationTransition(
                    title = "تسليم دفعة (${d.number})",
                    actorId = auditActor?.actorId ?: "",
                    actorName = d.responsible,
                    actorRole = Role.DISTRIBUTOR,
                    at = d.deliveredAt,
                    fromStage = "مسلّم $beforeD",
                    toStage = "مسلّم $runningDelivered",
                    detail = "${d.qty} ${v.unit}${if (d.note.isNotBlank()) " · ${d.note}" else ""}",
                    qtyBefore = beforeD,
                    qtyAfter = runningDelivered
                )
            }

            val isWater = v.type.category() == VoucherCategory.WATER_SALE
            val isConsolidated = state.isConsolidatedIncrease(v)
            val isPurchase = v.type == VoucherType.PURCHASE
            val isExpense = v.type == VoucherType.DISBURSEMENT
            val hasRunning = sessions.any { it.status == "RUNNING" }
            val hasPaused = sessions.any { it.status == "PAUSED" }
            val disbursed = state.executedTransactionIds.contains(VoucherExecution.disburseKey(v.id))
            val goodsReceived = state.executedTransactionIds.contains(VoucherExecution.receiveKey(v.id)) || v.receivedQty > 0

            val stage = when {
                v.status == VoucherStatus.CANCELLED -> OperationStage.CANCELLED
                v.status == VoucherStatus.REJECTED -> OperationStage.REJECTED
                isWater -> {
                    val baseClosed = isConsolidated && v.linkedVoucherId?.let { bid ->
                        state.vouchers.firstOrNull { it.id == bid }?.status == VoucherStatus.CLOSED
                    } == true
                    when {
                        v.status == VoucherStatus.PENDING -> OperationStage.UNDER_REVIEW
                        v.status == VoucherStatus.CLOSED || baseClosed -> OperationStage.COMPLETED
                        isConsolidated -> OperationStage.TRANSFERRED_TO_PUMPING
                        (v.pumpingLocked || v.pumpedQty >= v.requestedQty) &&
                            v.deliveredQty >= v.requestedQty && v.remaining == 0L -> OperationStage.COMPLETED
                        hasRunning -> OperationStage.PUMPING_ACTIVE
                        hasPaused -> OperationStage.PUMPING_PAUSED
                        v.pumpedQty > 0 && v.pumpRemaining > 0 -> OperationStage.PUMPING_ACTIVE
                        v.pumpedQty >= v.requestedQty && v.deliveredQty < v.requestedQty -> OperationStage.DELIVERING
                        v.pumpedQty >= v.requestedQty && v.deliveredQty >= v.requestedQty && v.remaining > 0L ->
                            OperationStage.AWAITING_COLLECTION
                        else -> OperationStage.TRANSFERRED_TO_PUMPING
                    }
                }
                isExpense -> when {
                    v.status == VoucherStatus.PENDING -> OperationStage.EXPENSE_AWAITING_APPROVAL
                    v.status == VoucherStatus.APPROVED && v.coApproverId == null -> OperationStage.EXPENSE_AWAITING_APPROVAL
                    v.status == VoucherStatus.APPROVED && v.paymentMethod == PaymentMethod.CASH && !disbursed ->
                        OperationStage.EXPENSE_AWAITING_DISBURSEMENT
                    else -> OperationStage.COMPLETED
                }
                isPurchase -> when {
                    v.status == VoucherStatus.PENDING -> OperationStage.PURCHASE_AWAITING_APPROVAL
                    v.status == VoucherStatus.APPROVED && v.coApproverId == null -> OperationStage.PURCHASE_AWAITING_APPROVAL
                    v.status == VoucherStatus.APPROVED && !goodsReceived -> OperationStage.PURCHASE_AWAITING_RECEIPT
                    v.status == VoucherStatus.APPROVED && v.paymentMethod == PaymentMethod.CASH && !disbursed ->
                        OperationStage.EXPENSE_AWAITING_DISBURSEMENT
                    else -> OperationStage.COMPLETED
                }
                else -> when (v.status) {
                    VoucherStatus.PENDING -> OperationStage.UNDER_REVIEW
                    VoucherStatus.APPROVED -> OperationStage.APPROVED
                    VoucherStatus.EXECUTED, VoucherStatus.CLOSED -> OperationStage.COMPLETED
                    VoucherStatus.REJECTED -> OperationStage.REJECTED
                    VoucherStatus.CANCELLED -> OperationStage.CANCELLED
                }
            }

            val nextRole: Role? = when (stage) {
                OperationStage.REJECTED, OperationStage.CANCELLED, OperationStage.COMPLETED -> null
                OperationStage.UNDER_REVIEW -> v.requiredApproverRole ?: approverRoleFor(v.type, v.creatorRole)
                OperationStage.TRANSFERRED_TO_PUMPING, OperationStage.PUMPING_ACTIVE, OperationStage.PUMPING_PAUSED ->
                    sessions.lastOrNull()?.operatorRole ?: Role.OPERATOR
                OperationStage.DELIVERING -> Role.DISTRIBUTOR
                OperationStage.AWAITING_COLLECTION -> Role.TREASURER
                OperationStage.EXPENSE_AWAITING_APPROVAL, OperationStage.PURCHASE_AWAITING_APPROVAL -> {
                    if (v.status == VoucherStatus.PENDING) {
                        v.requiredApproverRole ?: approverRoleFor(v.type, v.creatorRole)
                    } else {
                        if (v.approverRole == Role.MANAGER) Role.ACCOUNTANT else Role.MANAGER
                    }
                }
                OperationStage.EXPENSE_AWAITING_DISBURSEMENT -> Role.TREASURER
                OperationStage.PURCHASE_AWAITING_RECEIPT -> Role.STOREKEEPER
                OperationStage.APPROVED -> if (isWater) Role.OPERATOR else null
                OperationStage.NEW_REQUEST -> Role.TREASURER
            }

            val creatorId = linkedReq?.beneficiaryUserId ?: v.createdBy
            val creatorName = linkedReq?.beneficiaryName ?: v.createdByName
            val creatorRole = if (linkedReq != null) Role.BENEFICIARY else v.creatorRole

            val executorIds = buildList {
                sessions.forEach { if (it.operatorId.isNotBlank()) add(it.operatorId) }
                deliveryAudits.forEach { if (it.actorId.isNotBlank()) add(it.actorId) }
                payments.filter {
                    it.kind in setOf(PaymentKind.COLLECTION, PaymentKind.INITIAL, PaymentKind.REMAINING, PaymentKind.EXPENSE, PaymentKind.PURCHASE)
                }.forEach { if (it.createdBy.isNotBlank()) add(it.createdBy) }
                if (receiptAudit != null && receiptAudit.actorId.isNotBlank()) add(receiptAudit.actorId)
            }.distinct()

            val executorNames = buildList {
                sessions.forEach { if (it.operatorName.isNotBlank()) add(it.operatorName) }
                deliveries.forEach { if (it.responsible.isNotBlank()) add(it.responsible) }
                payments.forEach { if (it.createdByName.isNotBlank()) add(it.createdByName) }
                if (receiptAudit != null && receiptAudit.actorName.isNotBlank()) add(receiptAudit.actorName)
            }.distinct()

            val lastAt = listOfNotNull(
                v.createdAt,
                v.approvedAt.takeIf { it > 0L },
                v.coApprovedAt.takeIf { it > 0L },
                v.executedAt.takeIf { it > 0L },
                transitions.maxOfOrNull { it.at }
            ).maxOrNull() ?: v.createdAt

            val statusLabel = when {
                isWater && isConsolidated -> "مُرحّل للسند الأصلي · متاح للضخ"
                isWater -> v.pumpingWorkStatus(hasRunning, hasPaused)
                else -> stage.labelAr
            }

            val hasCollection = v.type == VoucherType.RECEIPT ||
                payments.any { it.kind in setOf(PaymentKind.COLLECTION, PaymentKind.INITIAL, PaymentKind.REMAINING) } ||
                (isWater && !isConsolidated && v.approvedAt > 0L && v.remaining > 0L)

            result += CentralOperation(
                operationId = opId,
                operationType = v.type.label(),
                orgId = v.orgId.ifBlank { orgId },
                wellId = v.wellId,
                createdBy = creatorId,
                createdByName = creatorName,
                creatorRole = creatorRole,
                reviewedBy = linkedReq?.reviewedBy ?: v.approverId,
                reviewedByName = linkedReq?.reviewedByName?.ifBlank { v.approverName } ?: v.approverName,
                approvedBy = v.approverId ?: v.approvedBy.takeIf { it.isNotBlank() },
                approvedByName = v.approverName.ifBlank { v.approvedBy },
                coApprovedBy = v.coApproverId,
                coApprovedByName = v.coApproverName,
                executorIds = executorIds,
                executorNames = executorNames,
                receivedById = receiptAudit?.actorId,
                receivedByName = receiptAudit?.actorName.orEmpty(),
                beneficiaryId = v.beneficiaryId,
                beneficiaryName = v.beneficiaryName,
                beneficiaryUserId = benUserId,
                voucherId = v.id,
                voucherNumber = v.number,
                linkedVoucherId = v.linkedVoucherId,
                requestId = linkedReq?.id ?: v.requestId,
                statusLabel = statusLabel,
                stage = stage,
                createdAt = linkedReq?.createdAt ?: v.createdAt,
                approvedAt = v.approvedAt,
                executedAt = sessions.lastOrNull()?.endTime?.takeIf { it > 0L }
                    ?: payments.lastOrNull()?.createdAt
                    ?: v.executedAt,
                lastActivityAt = lastAt,
                isOverdue = computeOverdue(stage, lastAt, now, overdueThresholdMs),
                isConsolidated = isConsolidated,
                originalQty = v.requestedQty,
                executedQty = v.pumpedQty,
                remainingQty = v.pumpRemaining,
                deliveredQty = v.deliveredQty,
                unit = v.unit.ifBlank { well?.unitName ?: "وحدة" },
                amount = (v.amount - v.discount).coerceAtLeast(0L),
                paidAmount = v.paidAmount,
                remainingAmount = v.remaining,
                currency = v.currency,
                nextResponsibleRole = nextRole,
                isPurchase = isPurchase,
                isExpense = isExpense,
                isWaterSale = isWater,
                hasCollectionActivity = hasCollection,
                transitions = transitions.sortedBy { it.at }.distinctBy { "${it.title}:${it.at}:${it.actorId}" },
                assignedOperatorId = v.assignedOperatorId
            )
        }

        // 2) طلبات المياه/الزيادة غير المحولة بعد إلى سندات
        state.waterRequests.filter { it.wellId == wellId && it.id !in absorbedRequestIds }.forEach { req ->
            val opId = req.operationId.ifBlank { "OP-${req.id}" }
            val stage = when (req.status) {
                WaterRequestStatus.DRAFT, WaterRequestStatus.SUBMITTED -> OperationStage.NEW_REQUEST
                WaterRequestStatus.UNDER_REVIEW, WaterRequestStatus.RETURNED_FOR_EDIT -> OperationStage.UNDER_REVIEW
                WaterRequestStatus.APPROVED -> OperationStage.APPROVED
                WaterRequestStatus.REJECTED -> OperationStage.REJECTED
                WaterRequestStatus.CANCELLED_BEFORE_APPROVAL -> OperationStage.CANCELLED
            }
            val nextRole = when (req.status) {
                WaterRequestStatus.DRAFT, WaterRequestStatus.RETURNED_FOR_EDIT -> Role.BENEFICIARY
                WaterRequestStatus.SUBMITTED, WaterRequestStatus.UNDER_REVIEW -> Role.TREASURER
                else -> null
            }
            val transitions = mutableListOf(
                OperationTransition(
                    title = "تقديم ${req.requestType.label()}",
                    actorId = req.beneficiaryUserId,
                    actorName = req.beneficiaryName,
                    actorRole = Role.BENEFICIARY,
                    at = req.createdAt,
                    fromStage = OperationStage.NEW_REQUEST.labelAr,
                    toStage = req.status.label(),
                    detail = "${req.requestedQtyDecimal} ${req.unit} · ${moneyWithCurrency(req.calculatedAmount, req.currency)}",
                    qtyAfter = req.requestedQty,
                    amountAfter = req.calculatedAmount
                )
            )
            if (req.reviewedBy != null) {
                transitions += OperationTransition(
                    title = "مراجعة أمين الصندوق",
                    actorId = req.reviewedBy,
                    actorName = req.reviewedByName,
                    actorRole = Role.TREASURER,
                    at = req.reviewedAt,
                    fromStage = OperationStage.UNDER_REVIEW.labelAr,
                    toStage = req.status.label(),
                    detail = req.returnOrRejectReason
                )
            }
            val lastAt = maxOf(req.createdAt, req.updatedAt, req.reviewedAt)
            result += CentralOperation(
                operationId = opId,
                operationType = req.requestType.label(),
                orgId = req.orgId.ifBlank { orgId },
                wellId = req.wellId,
                createdBy = req.beneficiaryUserId,
                createdByName = req.beneficiaryName,
                creatorRole = Role.BENEFICIARY,
                reviewedBy = req.reviewedBy,
                reviewedByName = req.reviewedByName,
                approvedBy = null,
                approvedByName = "",
                coApprovedBy = null,
                coApprovedByName = "",
                executorIds = emptyList(),
                executorNames = emptyList(),
                receivedById = null,
                receivedByName = "",
                beneficiaryId = req.beneficiaryId,
                beneficiaryName = req.beneficiaryName,
                beneficiaryUserId = req.beneficiaryUserId,
                voucherId = null,
                voucherNumber = req.requestNumber,
                linkedVoucherId = req.linkedVoucherId,
                requestId = req.id,
                statusLabel = req.status.label(),
                stage = stage,
                createdAt = req.createdAt,
                approvedAt = 0L,
                executedAt = 0L,
                lastActivityAt = lastAt,
                isOverdue = computeOverdue(stage, lastAt, now, overdueThresholdMs),
                isConsolidated = false,
                originalQty = req.requestedQty,
                executedQty = 0,
                remainingQty = req.requestedQty,
                deliveredQty = 0,
                unit = req.unit.ifBlank { well?.unitName ?: "وحدة" },
                amount = req.calculatedAmount,
                paidAmount = 0L,
                remainingAmount = req.calculatedAmount,
                currency = req.currency,
                nextResponsibleRole = nextRole,
                isWaterSale = true,
                transitions = transitions
            )
        }

        // 3) المصروفات غير المرتبطة بسندات
        state.expenses.filter { it.wellId == wellId && it.id !in absorbedExpenseIds }.forEach { e ->
            val stage = when (e.status) {
                DocStatus.DRAFT -> OperationStage.NEW_REQUEST
                DocStatus.WAITING_MANAGER, DocStatus.WAITING_ACCOUNTANT -> OperationStage.EXPENSE_AWAITING_APPROVAL
                DocStatus.APPROVED -> if (e.remaining > 0) OperationStage.EXPENSE_AWAITING_DISBURSEMENT else OperationStage.COMPLETED
                DocStatus.EXECUTED -> OperationStage.COMPLETED
                DocStatus.REJECTED -> OperationStage.REJECTED
                DocStatus.CANCELLED -> OperationStage.CANCELLED
            }
            val nextRole = when (e.status) {
                DocStatus.WAITING_MANAGER -> Role.MANAGER
                DocStatus.WAITING_ACCOUNTANT -> Role.ACCOUNTANT
                DocStatus.APPROVED -> Role.TREASURER
                else -> null
            }
            result += CentralOperation(
                operationId = "OP-${e.id}",
                operationType = "مصروف تشغيلي",
                orgId = orgId,
                wellId = e.wellId,
                createdBy = e.createdBy,
                createdByName = e.createdByName,
                creatorRole = null,
                reviewedBy = e.managerApproval?.userId,
                reviewedByName = e.managerApproval?.userName.orEmpty(),
                approvedBy = e.managerApproval?.userId,
                approvedByName = e.managerApproval?.userName.orEmpty(),
                coApprovedBy = e.accountantApproval?.userId,
                coApprovedByName = e.accountantApproval?.userName.orEmpty(),
                executorIds = emptyList(),
                executorNames = emptyList(),
                receivedById = null,
                receivedByName = "",
                beneficiaryId = null,
                beneficiaryName = e.category,
                beneficiaryUserId = null,
                voucherId = e.voucherId,
                voucherNumber = e.number,
                linkedVoucherId = null,
                requestId = null,
                statusLabel = stage.labelAr,
                stage = stage,
                createdAt = e.createdAt,
                approvedAt = e.accountantApproval?.at ?: e.managerApproval?.at ?: 0L,
                executedAt = 0L,
                lastActivityAt = maxOf(e.createdAt, e.accountantApproval?.at ?: 0L, e.managerApproval?.at ?: 0L),
                isOverdue = computeOverdue(stage, e.createdAt, now, overdueThresholdMs),
                isConsolidated = false,
                originalQty = 1,
                executedQty = if (stage == OperationStage.COMPLETED) 1 else 0,
                remainingQty = if (stage == OperationStage.COMPLETED) 0 else 1,
                deliveredQty = 0,
                unit = "عملية",
                amount = e.amount,
                paidAmount = e.paid,
                remainingAmount = e.remaining,
                currency = e.currency,
                nextResponsibleRole = nextRole,
                isExpense = true
            )
        }

        // 4) المشتريات غير المرتبطة بسندات
        state.purchases.filter { it.wellId == wellId && it.id !in absorbedPurchaseIds }.forEach { p ->
            val stage = when (p.status) {
                DocStatus.DRAFT -> OperationStage.NEW_REQUEST
                DocStatus.WAITING_MANAGER, DocStatus.WAITING_ACCOUNTANT -> OperationStage.PURCHASE_AWAITING_APPROVAL
                DocStatus.APPROVED -> if (p.receivedQty < p.qty) OperationStage.PURCHASE_AWAITING_RECEIPT else OperationStage.COMPLETED
                DocStatus.EXECUTED -> OperationStage.COMPLETED
                DocStatus.REJECTED -> OperationStage.REJECTED
                DocStatus.CANCELLED -> OperationStage.CANCELLED
            }
            val nextRole = when (p.status) {
                DocStatus.WAITING_MANAGER -> Role.MANAGER
                DocStatus.WAITING_ACCOUNTANT -> Role.ACCOUNTANT
                DocStatus.APPROVED -> Role.STOREKEEPER
                else -> null
            }
            result += CentralOperation(
                operationId = "OP-${p.id}",
                operationType = "طلب مشتريات",
                orgId = orgId,
                wellId = p.wellId,
                createdBy = p.createdBy,
                createdByName = p.createdByName,
                creatorRole = null,
                reviewedBy = p.managerApproval?.userId,
                reviewedByName = p.managerApproval?.userName.orEmpty(),
                approvedBy = p.managerApproval?.userId,
                approvedByName = p.managerApproval?.userName.orEmpty(),
                coApprovedBy = p.accountantApproval?.userId,
                coApprovedByName = p.accountantApproval?.userName.orEmpty(),
                executorIds = emptyList(),
                executorNames = emptyList(),
                receivedById = null,
                receivedByName = "",
                beneficiaryId = null,
                beneficiaryName = "${p.item} · ${p.supplierName}",
                beneficiaryUserId = null,
                voucherId = p.voucherId,
                voucherNumber = p.number,
                linkedVoucherId = null,
                requestId = null,
                statusLabel = stage.labelAr,
                stage = stage,
                createdAt = p.createdAt,
                approvedAt = p.accountantApproval?.at ?: p.managerApproval?.at ?: 0L,
                executedAt = 0L,
                lastActivityAt = maxOf(p.createdAt, p.accountantApproval?.at ?: 0L, p.managerApproval?.at ?: 0L),
                isOverdue = computeOverdue(stage, p.createdAt, now, overdueThresholdMs),
                isConsolidated = false,
                originalQty = p.qty,
                executedQty = p.receivedQty,
                remainingQty = (p.qty - p.receivedQty).coerceAtLeast(0),
                deliveredQty = p.receivedQty,
                unit = p.unit,
                amount = p.amount,
                paidAmount = p.paid,
                remainingAmount = p.remaining,
                currency = p.currency,
                nextResponsibleRole = nextRole,
                isPurchase = true
            )
        }

        // 5) مقبوضات أو إيداعات مستقلة غير مرتبطة بسند محدد
        state.payments.filter {
            it.wellId == wellId && it.voucherId == null && it.expenseId == null && it.purchaseId == null
        }.forEach { pay ->
            val opId = pay.operationId.ifBlank { "OP-${pay.id}" }
            result += CentralOperation(
                operationId = opId,
                operationType = pay.kind.label(),
                orgId = orgId,
                wellId = pay.wellId,
                createdBy = pay.createdBy,
                createdByName = pay.createdByName,
                creatorRole = Role.TREASURER,
                reviewedBy = null,
                reviewedByName = "",
                approvedBy = pay.createdBy,
                approvedByName = pay.createdByName,
                coApprovedBy = null,
                coApprovedByName = "",
                executorIds = listOf(pay.createdBy),
                executorNames = listOf(pay.createdByName),
                receivedById = null,
                receivedByName = "",
                beneficiaryId = pay.beneficiaryId,
                beneficiaryName = pay.note.ifBlank { pay.kind.label() },
                beneficiaryUserId = pay.beneficiaryId?.let { bid -> state.beneficiaries.firstOrNull { it.id == bid }?.userId },
                voucherId = null,
                voucherNumber = pay.receiptNo.ifBlank { pay.number },
                linkedVoucherId = null,
                requestId = null,
                statusLabel = "مقبوض / منجز",
                stage = OperationStage.COMPLETED,
                createdAt = pay.createdAt,
                approvedAt = pay.createdAt,
                executedAt = pay.createdAt,
                lastActivityAt = pay.createdAt,
                isOverdue = false,
                isConsolidated = false,
                originalQty = 1,
                executedQty = 1,
                remainingQty = 0,
                deliveredQty = 1,
                unit = "إيصال",
                amount = pay.amount,
                paidAmount = pay.amount,
                remainingAmount = 0L,
                currency = pay.currency,
                nextResponsibleRole = null,
                hasCollectionActivity = pay.kind in setOf(PaymentKind.COLLECTION, PaymentKind.INITIAL, PaymentKind.REMAINING)
            )
        }

        // 6) طلبات تسجيل المستفيدين وطلبات تغيير الجهاز الموثوق
        state.beneficiaryRegistrations.filter { it.wellId == wellId }.forEach { reg ->
            val stage = when (reg.status) {
                RegistrationStatus.PENDING_APPROVAL -> OperationStage.NEW_REQUEST
                RegistrationStatus.APPROVED -> OperationStage.COMPLETED
                RegistrationStatus.REJECTED -> OperationStage.REJECTED
            }
            val benUser = reg.createdUserId ?: state.users.firstOrNull { it.phone == reg.phone }?.id
            val lastAt = maxOf(reg.createdAt, reg.reviewedAt)
            result += CentralOperation(
                operationId = "OP-${reg.id}",
                operationType = "تسجيل مستفيد جديد",
                orgId = orgId,
                wellId = reg.wellId,
                createdBy = benUser ?: reg.id,
                createdByName = reg.name,
                creatorRole = Role.BENEFICIARY,
                reviewedBy = reg.reviewedBy,
                reviewedByName = reg.reviewedByName,
                approvedBy = if (reg.status == RegistrationStatus.APPROVED) reg.reviewedBy else null,
                approvedByName = if (reg.status == RegistrationStatus.APPROVED) reg.reviewedByName else "",
                coApprovedBy = null,
                coApprovedByName = "",
                executorIds = emptyList(),
                executorNames = emptyList(),
                receivedById = null,
                receivedByName = "",
                beneficiaryId = reg.createdBeneficiaryId,
                beneficiaryName = "${reg.name} (${reg.phone})",
                beneficiaryUserId = benUser,
                voucherId = null,
                voucherNumber = reg.id,
                linkedVoucherId = null,
                requestId = reg.id,
                statusLabel = reg.status.label(),
                stage = stage,
                createdAt = reg.createdAt,
                approvedAt = if (reg.status == RegistrationStatus.APPROVED) reg.reviewedAt else 0L,
                executedAt = 0L,
                lastActivityAt = lastAt,
                isOverdue = computeOverdue(stage, lastAt, now, overdueThresholdMs),
                isConsolidated = false,
                originalQty = 1,
                executedQty = if (stage == OperationStage.COMPLETED) 1 else 0,
                remainingQty = if (stage == OperationStage.COMPLETED) 0 else 1,
                deliveredQty = 0,
                unit = "طلب",
                amount = 0L,
                paidAmount = 0L,
                remainingAmount = 0L,
                currency = currency,
                nextResponsibleRole = if (stage == OperationStage.NEW_REQUEST) Role.TREASURER else null,
                isDeviceOrRegistration = true
            )
        }

        state.deviceChangeRequests.filter { it.wellId == wellId }.forEach { req ->
            val targetIsBen = state.memberships.any {
                it.userId == req.userId && it.wellId == wellId && it.role == Role.BENEFICIARY && it.status == MembershipStatus.ACTIVE
            }
            val stage = when (req.status) {
                DeviceRequestStatus.PENDING -> OperationStage.NEW_REQUEST
                DeviceRequestStatus.APPROVED -> OperationStage.COMPLETED
                DeviceRequestStatus.REJECTED -> OperationStage.REJECTED
            }
            val lastAt = maxOf(req.createdAt, req.reviewedAt)
            result += CentralOperation(
                operationId = "OP-${req.id}",
                operationType = "طلب تغيير جهاز موثوق",
                orgId = orgId,
                wellId = req.wellId,
                createdBy = req.userId,
                createdByName = req.userName,
                creatorRole = if (targetIsBen) Role.BENEFICIARY else null,
                reviewedBy = req.reviewedBy,
                reviewedByName = req.reviewedByName,
                approvedBy = if (req.status == DeviceRequestStatus.APPROVED) req.reviewedBy else null,
                approvedByName = if (req.status == DeviceRequestStatus.APPROVED) req.reviewedByName else "",
                coApprovedBy = null,
                coApprovedByName = "",
                executorIds = emptyList(),
                executorNames = emptyList(),
                receivedById = null,
                receivedByName = "",
                beneficiaryId = if (targetIsBen) beneficiaryForUser(state, req.userId, wellId)?.id else null,
                beneficiaryName = req.userName,
                beneficiaryUserId = if (targetIsBen) req.userId else null,
                voucherId = null,
                voucherNumber = req.id,
                linkedVoucherId = null,
                requestId = req.id,
                statusLabel = req.status.label(),
                stage = stage,
                createdAt = req.createdAt,
                approvedAt = if (req.status == DeviceRequestStatus.APPROVED) req.reviewedAt else 0L,
                executedAt = 0L,
                lastActivityAt = lastAt,
                isOverdue = computeOverdue(stage, lastAt, now, overdueThresholdMs),
                isConsolidated = false,
                originalQty = 1,
                executedQty = if (stage == OperationStage.COMPLETED) 1 else 0,
                remainingQty = if (stage == OperationStage.COMPLETED) 0 else 1,
                deliveredQty = 0,
                unit = "جهاز",
                amount = 0L,
                paidAmount = 0L,
                remainingAmount = 0L,
                currency = currency,
                nextResponsibleRole = if (stage == OperationStage.NEW_REQUEST) {
                    if (targetIsBen) Role.TREASURER else Role.MANAGER
                } else null,
                isDeviceOrRegistration = true
            )
        }

        // منع التكرار: كل operationId يظهر مرة واحدة فقط
        return result
            .distinctBy { it.operationId }
            .sortedByDescending { it.lastActivityAt }
    }

    fun matchesFilter(op: CentralOperation, filter: OperationFilter): Boolean = when (filter) {
        OperationFilter.ALL -> true
        OperationFilter.NEW_REQUESTS -> op.stage == OperationStage.NEW_REQUEST
        OperationFilter.UNDER_REVIEW -> op.stage in setOf(
            OperationStage.UNDER_REVIEW,
            OperationStage.EXPENSE_AWAITING_APPROVAL,
            OperationStage.PURCHASE_AWAITING_APPROVAL
        )
        OperationFilter.APPROVED -> op.approvedAt > 0L && op.stage !in setOf(OperationStage.REJECTED, OperationStage.CANCELLED)
        OperationFilter.TRANSFERRED_TO_PUMPING -> op.isWaterSale && op.approvedAt > 0L &&
            op.stage == OperationStage.TRANSFERRED_TO_PUMPING
        OperationFilter.PUMPING_ACTIVE -> op.stage == OperationStage.PUMPING_ACTIVE
        OperationFilter.PUMPING_PAUSED -> op.stage == OperationStage.PUMPING_PAUSED
        OperationFilter.COMPLETED -> op.stage == OperationStage.COMPLETED
        OperationFilter.COLLECTION -> op.hasCollectionActivity
        OperationFilter.EXPENSES_AWAITING_APPROVAL -> op.stage == OperationStage.EXPENSE_AWAITING_APPROVAL
        OperationFilter.PURCHASES_AWAITING_APPROVAL -> op.stage == OperationStage.PURCHASE_AWAITING_APPROVAL
        OperationFilter.PURCHASES_AWAITING_RECEIPT -> op.stage == OperationStage.PURCHASE_AWAITING_RECEIPT
        OperationFilter.OVERDUE -> op.isOverdue
    }

    fun isVisibleToRole(
        state: AppState,
        op: CentralOperation,
        role: Role?,
        userId: String,
        wellId: String?
    ): Boolean {
        if (role == null || role == Role.DEVELOPER) return false
        if (wellId == null || op.wellId != wellId) return false
        return when (role) {
            Role.MANAGER -> true
            Role.AUDITOR -> true
            Role.ACCOUNTANT -> op.isExpense || op.isPurchase || op.hasCollectionActivity ||
                (op.isWaterSale && op.approvedAt > 0L) || (!op.isDeviceOrRegistration && !op.isWaterSale) ||
                op.createdBy == userId
            Role.TREASURER -> op.isWaterSale || op.hasCollectionActivity || op.isDeviceOrRegistration ||
                op.stage in setOf(
                    OperationStage.EXPENSE_AWAITING_DISBURSEMENT,
                    OperationStage.PURCHASE_AWAITING_RECEIPT,
                    OperationStage.COMPLETED
                ) && (op.isExpense || op.isPurchase || op.hasCollectionActivity) ||
                op.createdBy == userId
            Role.OPERATOR -> (op.isWaterSale && op.approvedAt > 0L &&
                (op.assignedOperatorId == null || op.assignedOperatorId == userId || userId in op.executorIds)) ||
                (op.createdBy == userId)
            Role.DISTRIBUTOR -> (op.isWaterSale && op.approvedAt > 0L) || (op.createdBy == userId)
            Role.STOREKEEPER -> op.isPurchase || (op.createdBy == userId)
            Role.BENEFICIARY -> {
                val ben = beneficiaryForUser(state, userId, wellId)
                op.beneficiaryUserId == userId || op.createdBy == userId ||
                    (ben != null && op.beneficiaryId == ben.id)
            }
            Role.DEVELOPER -> false
        }
    }

    fun operationsFor(
        state: AppState,
        role: Role?,
        userId: String,
        wellId: String?,
        filter: OperationFilter = OperationFilter.ALL,
        now: Long = nowMillis()
    ): List<CentralOperation> {
        if (wellId == null || role == null || role == Role.DEVELOPER) return emptyList()
        return buildAllWellOperations(state, wellId, now)
            .filter { isVisibleToRole(state, it, role, userId, wellId) }
            .filter { matchesFilter(it, filter) }
            .distinctBy { it.operationId }
    }

    fun userLinkedOperations(
        state: AppState,
        userId: String,
        role: Role?,
        wellId: String?,
        now: Long = nowMillis()
    ): UserOperationsSummary {
        if (wellId == null || userId.isBlank() || role == null || role == Role.DEVELOPER) {
            return UserOperationsSummary()
        }
        val scoped = operationsFor(state, role, userId, wellId, OperationFilter.ALL, now)
        val createdByMe = scoped.filter { it.createdBy == userId }.distinctBy { it.operationId }
        val executedByMe = scoped.filter { userId in it.executorIds || it.receivedById == userId }.distinctBy { it.operationId }
        val approvedByMe = scoped.filter {
            it.approvedBy == userId || it.coApprovedBy == userId || it.reviewedBy == userId
        }.distinctBy { it.operationId }
        val participatedIn = scoped.filter { it.involvesUser(userId) }.distinctBy { it.operationId }
        val awaitingMyAction = scoped.filter { it.isAwaitingActor(state, userId, role) }.distinctBy { it.operationId }
        val completed = scoped.filter {
            it.stage == OperationStage.COMPLETED && it.involvesUser(userId)
        }.distinctBy { it.operationId }

        return UserOperationsSummary(
            createdByMe = createdByMe,
            executedByMe = executedByMe,
            approvedByMe = approvedByMe,
            participatedIn = participatedIn,
            awaitingMyAction = awaitingMyAction,
            completed = completed
        )
    }
}
