package com.agon.app.data

/*
 * سياسات السندات — طبقة خالصة تُستخدم من المستودع والخدمات قبل كل عملية.
 * لا تعتمد على الواجهات، ولا يمكن تجاوزها بإخفاء الأزرار.
 */

fun VoucherType.category(): VoucherCategory = when (this) {
    VoucherType.WATER, VoucherType.INCREASE -> VoucherCategory.WATER_SALE
    else -> VoucherCategory.FINANCIAL_ADMIN
}

val waterVoucherTypes = listOf(VoucherType.WATER, VoucherType.INCREASE)
val financialVoucherTypes = listOf(
    VoucherType.DISBURSEMENT, VoucherType.PURCHASE, VoucherType.RECEIPT,
    VoucherType.SETTLEMENT, VoucherType.TRANSFER, VoucherType.DELIVERY
)

/** المعتمد الإلزامي: الطرف الآخر فقط، ولا يُشترط اعتماد الطرفين. */
fun requiredApproverRole(creatorRole: Role?): Role? = when (creatorRole) {
    Role.MANAGER -> Role.ACCOUNTANT
    Role.ACCOUNTANT -> Role.MANAGER
    else -> null
}

fun approverRoleFor(type: VoucherType, creatorRole: Role?): Role? =
    if (type.category() == VoucherCategory.WATER_SALE) Role.TREASURER
    else requiredApproverRole(creatorRole)

fun canCreateVoucher(role: Role?, type: VoucherType): Boolean = when (type.category()) {
    VoucherCategory.WATER_SALE -> role == Role.TREASURER // أمين الصندوق ينشئ سند المياه ويعتمده من نفس الصفحة
    VoucherCategory.FINANCIAL_ADMIN -> role == Role.MANAGER || role == Role.ACCOUNTANT
}

fun canManageWaterVoucher(role: Role?) = role == Role.TREASURER

fun canManageFinancialVoucher(role: Role?, creatorId: String?, actorId: String?): Boolean =
    (role == Role.MANAGER || role == Role.ACCOUNTANT) && creatorId != null && creatorId == actorId

sealed class PolicyResult {
    data class Allowed(val role: Role) : PolicyResult()
    data class Denied(val reason: String) : PolicyResult()
}

/** التحقق من هوية الممثل ومن عدم وجود صلاحيات متداخلة في نفس البئر. */
fun verifyActorIdentity(state: AppState, actorId: String, actorRole: Role?, wellId: String): PolicyResult {
    if (actorId.isBlank() || actorId == "DEV" || actorRole == null || actorRole == Role.DEVELOPER)
        return PolicyResult.Denied("هوية المستخدم غير موثقة لهذه العملية")
    val user = state.users.firstOrNull { it.id == actorId && it.active }
        ?: return PolicyResult.Denied("حساب المستخدم غير موجود أو موقوف")
    val rolesInWell = state.memberships.filter {
        it.userId == actorId && it.wellId == wellId && it.status == MembershipStatus.ACTIVE
    }.map { it.role }.toSet()
    if (rolesInWell.isEmpty()) return PolicyResult.Denied("لا توجد عضوية فعالة في هذا البئر")
    if (rolesInWell.size > 1) return PolicyResult.Denied("حساب بصلاحيات متداخلة — يُمنع الاعتماد")
    if (actorRole !in rolesInWell) return PolicyResult.Denied("الدور المُدعى لا يطابق العضوية الموثقة")
    return PolicyResult.Allowed(actorRole)
}

fun checkCreateVoucher(state: AppState, actorId: String, actorRole: Role?, wellId: String, type: VoucherType): PolicyResult {
    if (!canCreateVoucher(actorRole, type)) return when (type.category()) {
        VoucherCategory.WATER_SALE -> PolicyResult.Denied("إنشاء سندات بيع المياه والزيادات لأمين الصندوق فقط")
        VoucherCategory.FINANCIAL_ADMIN -> PolicyResult.Denied("إنشاء السندات المالية للمدير أو المحاسب فقط")
    }
    return verifyActorIdentity(state, actorId, actorRole, wellId)
}

/**
 * التحقق قبل كل اعتماد:
 * - سندات المياه: أمين الصندوق ينشئها ويعتمدها من الصفحة نفسها (بلا اشتراط اعتماد المدير).
 * - السندات المالية: فصل تام ومنع الاعتماد الذاتي ومنع تبديل الدور.
 */
fun checkApproval(state: AppState, voucher: Voucher, actorId: String, actorRole: Role?): PolicyResult {
    if (voucher.status != VoucherStatus.PENDING)
        return PolicyResult.Denied("يمكن اعتماد سند بحالة انتظار الاعتماد فقط")
    if (voucher.executionId != null)
        return PolicyResult.Denied("هذا السند نُفّذ بالفعل ولا يمكن إعادة اعتماده")
    val identity = verifyActorIdentity(state, actorId, actorRole, voucher.wellId)
    if (identity is PolicyResult.Denied) return identity
    if (state.users.none { it.id == voucher.createdBy && it.active })
        return PolicyResult.Denied("هوية منشئ السند غير موثقة")
    val creatorRoles = state.memberships.filter {
        it.userId == voucher.createdBy && it.wellId == voucher.wellId && it.status == MembershipStatus.ACTIVE
    }.map { it.role }.toSet()
    if (voucher.creatorRole !in creatorRoles)
        return PolicyResult.Denied("دور منشئ السند لا يطابق عضويته الموثقة")

    if (voucher.type.category() == VoucherCategory.WATER_SALE) {
        if (actorRole != Role.TREASURER)
            return PolicyResult.Denied("اعتماد سند المياه لأمين الصندوق فقط")
        if (voucher.creatorRole != Role.TREASURER)
            return PolicyResult.Denied("سند المياه يجب أن يكون منشئه أمين الصندوق")
        return PolicyResult.Allowed(Role.TREASURER)
    }

    val expected = requiredApproverRole(voucher.creatorRole)
        ?: return PolicyResult.Denied("منشئ السند المالي غير مخوّل بالإنشاء")
    if (voucher.requiredApproverRole != null && voucher.requiredApproverRole != expected)
        return PolicyResult.Denied("جهة الاعتماد المحددة على السند غير مطابقة")
    if (actorId == voucher.createdBy)
        return PolicyResult.Denied("يُمنع منعاً باتاً اعتماد السند من الحساب نفسه الذي أنشأه")
    if (actorRole == voucher.creatorRole)
        return PolicyResult.Denied("يُمنع الاعتماد بنفس دور المنشئ حتى مع تبديل الحساب")
    if (actorRole != expected)
        return PolicyResult.Denied("المعتمد المطلوب هو ${expected.label()} فقط (اعتماد الطرف الآخر)")
    return PolicyResult.Allowed(expected)
}

/** هل سند الزيادة مُرحّل ومُدمج بالفعل في السند الأصلي لمنع احتسابه مرتين؟ */
fun AppState.isConsolidatedIncrease(v: Voucher): Boolean =
    v.type == VoucherType.INCREASE &&
        v.linkedVoucherId != null &&
        v.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
        executedTransactionIds.contains(VoucherExecution.increaseLinkKey(v.id)) &&
        vouchers.any { it.id == v.linkedVoucherId && it.wellId == v.wellId && it.type.category() == VoucherCategory.WATER_SALE }

fun beneficiaryForUser(state: AppState, userId: String?, wellId: String?): Beneficiary? {
    if (userId.isNullOrBlank()) return null
    val userPhone = state.users.firstOrNull { it.id == userId }?.phone.orEmpty()
    return state.beneficiaries.firstOrNull {
        it.wellId == wellId && !it.archived &&
            (it.userId == userId || (userPhone.isNotBlank() && it.phone == userPhone))
    }
}

/** السندات التي يُسمح بعرضها فعلياً لكل دور — تُطبّق في طبقة البيانات قبل الواجهة. */
fun vouchersVisibleTo(state: AppState, role: Role?, userId: String?, wellId: String?): List<Voucher> {
    val all = state.vouchers.filter { it.wellId == wellId }.distinctBy { it.id }
    return when (role) {
        Role.MANAGER, Role.AUDITOR, Role.TREASURER -> all
        Role.ACCOUNTANT -> all.filter {
            it.type.category() == VoucherCategory.FINANCIAL_ADMIN ||
                (it.type.category() == VoucherCategory.WATER_SALE &&
                    it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED))
        }
        Role.STOREKEEPER -> all.filter { it.type == VoucherType.PURCHASE }
        Role.OPERATOR -> all.filter {
            it.type.category() == VoucherCategory.WATER_SALE &&
                it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
                (it.assignedOperatorId == null || it.assignedOperatorId == userId)
        }
        Role.DISTRIBUTOR -> all.filter {
            it.type.category() == VoucherCategory.WATER_SALE &&
                it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
        }
        Role.BENEFICIARY -> {
            val ben = beneficiaryForUser(state, userId, wellId) ?: return emptyList()
            all.filter {
                it.type.category() == VoucherCategory.WATER_SALE && it.beneficiaryId == ben.id
            }
        }
        else -> emptyList()
    }
}

/** السندات الجاهزة للضخ لدى التشغيل — مع استبعاد سندات الزيادة المُرحّلة للأصل منعاً للتكرار. */
fun pumpableVouchersFor(state: AppState, role: Role?, userId: String?, wellId: String?): List<Voucher> {
    // لا تُعرض قائمة الضخ ولا بياناتها إلا لموظف التشغيل؛ الموزّع يتعامل مع التسليم فقط.
    if (role != Role.OPERATOR) return emptyList()
    return vouchersVisibleTo(state, role, userId, wellId).filter {
        it.type.category() == VoucherCategory.WATER_SALE &&
            it.status == VoucherStatus.APPROVED &&
            !it.pumpingLocked &&
            it.pumpRemaining > 0 &&
            !state.isConsolidatedIncrease(it) &&
            (role != Role.OPERATOR || it.assignedOperatorId == null || it.assignedOperatorId == userId)
    }.distinctBy { it.id }
}

/** السندات الجاهزة للتوزيع فور اعتماد أمين الصندوق — دون انتظار إسناد المدير ودون افتراض وقوع الضخ/التسليم. */
fun readyForDeliveryVouchersFor(state: AppState, role: Role?, userId: String?, wellId: String?): List<Voucher> =
    vouchersVisibleTo(state, role, userId, wellId).filter {
        it.type.category() == VoucherCategory.WATER_SALE &&
            it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) &&
            !state.isConsolidatedIncrease(it) &&
            (it.requestedQty > it.deliveredQty || it.pumpedQty > it.deliveredQty)
    }.distinctBy { it.id }

/** رفض طلب من المعتمد المخول فقط، بسبب إلزامي، ودون اعتماد ذاتي. */
fun checkReject(state: AppState, voucher: Voucher, actor: Actor): PolicyResult {
    if (voucher.status != VoucherStatus.PENDING)
        return PolicyResult.Denied("الرفض متاح للطلب المعلق قبل الاعتماد فقط؛ السند المعتمد يحتاج تصحيحاً موثقاً")
    if (voucher.executionId != null)
        return PolicyResult.Denied("لا يُرفض سند منفذ")
    val expected = approverRoleFor(voucher.type, voucher.creatorRole)
        ?: return PolicyResult.Denied("لا يوجد معتمد محدد لهذا السند")
    val cap = requireCapability(state, actor,
        if (voucher.type.category() == VoucherCategory.WATER_SALE) Res.WATER_VOUCHER else Res.FINANCIAL_VOUCHER,
        Cap.REJECT, voucher.wellId)
    if (cap is PolicyResult.Denied) return cap
    if (actor.id == voucher.createdBy) return PolicyResult.Denied("يُمنع رفض الطلب الذي أنشأه المستخدم نفسه")
    if (actor.role != expected) return PolicyResult.Denied("الرفض من ${expected.label()} فقط")
    return PolicyResult.Allowed(actor.role!!)
}

/** تسجيل أي تعديل أو إلغاء أو إسناد في سجل تدقيق السند (دالة خالصة قابلة للاختبار). */
fun recordVoucherChange(
    voucher: Voucher, action: VoucherAction, actorId: String, actorName: String,
    actorRole: Role?, now: Long, status: VoucherStatus, detail: String
): Voucher = voucher.copy(
    status = status,
    auditTrail = voucher.auditTrail + VoucherAudit(action, actorId, actorName, actorRole, now, status, 0L, detail)
)

/**
 * المرحلة الثانية: منع التعديل المباشر على السند المعتمد/المنفذ/المغلق من جميع الأدوار.
 * أي زيادة أو تسوية بعد الاعتماد تتم عبر مستند مستقل موثق (سند زيادة أو سند قبض).
 */
fun checkModifyVoucher(state: AppState, voucher: Voucher, actor: Actor): PolicyResult {
    if (voucher.status != VoucherStatus.PENDING) {
        return PolicyResult.Denied("يُمنع التعديل المباشر على السند بعد اعتماده أو تنفيذه — أنشئ سند زيادة أو تسوية موثقة مستقلة")
    }
    if (voucher.executionId != null) {
        return PolicyResult.Denied("يُمنع التعديل المباشر على سند منفذ")
    }
    val isWater = voucher.type.category() == VoucherCategory.WATER_SALE
    val cap = requireCapability(
        state, actor,
        if (isWater) Res.WATER_VOUCHER else Res.FINANCIAL_VOUCHER,
        Cap.EDIT, voucher.wellId
    )
    if (cap is PolicyResult.Denied) return cap
    val allowedOwner = if (isWater) canManageWaterVoucher(actor.role)
    else canManageFinancialVoucher(actor.role, voucher.createdBy, actor.id)
    if (!allowedOwner) return PolicyResult.Denied("تعديل السند المعلق لمنشئه المخول فقط")
    return PolicyResult.Allowed(actor.role!!)
}

/** منع الإلغاء المباشر بعد الاعتماد أو بعد بدء الضخ الفعلي. */
fun checkCancelVoucher(state: AppState, voucher: Voucher, actor: Actor): PolicyResult {
    if (voucher.status == VoucherStatus.CANCELLED) {
        return PolicyResult.Denied("السند ملغى بالفعل")
    }
    if (voucher.status != VoucherStatus.PENDING) {
        return PolicyResult.Denied("يُمنع إلغاء السند المعتمد أو المنفذ مباشرة — استخدم تسوية موثقة مستقلة")
    }
    if (voucher.executionId != null) {
        return PolicyResult.Denied("لا يمكن إلغاء سند منفذ — استخدم تسوية موثقة")
    }
    val isWater = voucher.type.category() == VoucherCategory.WATER_SALE
    if (isWater && voucher.pumpedQty > 0) {
        return PolicyResult.Denied("لا يمكن إلغاء سند بدأ ضخه فعلياً")
    }
    val cap = requireCapability(
        state, actor,
        if (isWater) Res.WATER_VOUCHER else Res.FINANCIAL_VOUCHER,
        Cap.ARCHIVE, voucher.wellId
    )
    if (cap is PolicyResult.Denied) return cap
    val allowedOwner = if (isWater) canManageWaterVoucher(actor.role)
    else canManageFinancialVoucher(actor.role, voucher.createdBy, actor.id)
    if (!allowedOwner) return PolicyResult.Denied("إلغاء السند لمنشئه المخول فقط")
    return PolicyResult.Allowed(actor.role!!)
}

/** التحقق من إصدار سند زيادة موثق ومستقل مرتبط بسند مياه معتمد دون المساس بأصل السند. */
fun checkIncreaseVoucher(
    state: AppState,
    baseVoucher: Voucher,
    actor: Actor,
    additionalQty: Int,
    reason: String
): PolicyResult {
    if (baseVoucher.type.category() != VoucherCategory.WATER_SALE) {
        return PolicyResult.Denied("سند الزيادة الموثق يُصدر لسندات بيع المياه فقط")
    }
    if (state.isConsolidatedIncrease(baseVoucher)) {
        return PolicyResult.Denied("لا يمكن ربط سند زيادة بسند زيادة مُرحّل — اربطه بالسند الأصلي")
    }
    if (baseVoucher.status !in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)) {
        return PolicyResult.Denied("سند الزيادة المستقل يتطلب وجود سند مياه معتمد")
    }
    if (additionalQty !in 1..9999) {
        return PolicyResult.Denied("الكمية الإضافية يجب أن تكون بين 1 و 9999")
    }
    if (reason.isBlank()) {
        return PolicyResult.Denied("سبب الزيادة الموثقة إلزامي")
    }
    val createCap = requireCapability(state, actor, Res.WATER_VOUCHER, Cap.CREATE, baseVoucher.wellId)
    if (createCap is PolicyResult.Denied) return createCap
    val approveCap = requireCapability(state, actor, Res.WATER_VOUCHER, Cap.APPROVE, baseVoucher.wellId)
    if (approveCap is PolicyResult.Denied) return approveCap
    return PolicyResult.Allowed(actor.role!!)
}

/**
 * المرحلة الرابعة: إنشاء سند المياه لا يُنشئ أي حركة مالية.
 * تُستدعى من AppViewModel.createVoucher لضمان عدم تسجيل قبض تلقائي.
 */
fun paymentsOnVoucherCreation(voucher: Voucher): List<Payment> = emptyList()

data class VoucherInventorySummary(
    val totalCount: Int,
    val approvedCount: Int,
    val fullyPaidCount: Int,
    val partiallyPaidCount: Int,
    val deferredUnpaidCount: Int,
    val receiptVoucherCount: Int,
    val increaseCount: Int,
    val disbursementCount: Int,
    val purchaseCount: Int,
    val waterNetTotal: Long,
    val waterPaidTotal: Long,
    val waterRemainingTotal: Long,
    val disbursementTotal: Long,
    val purchaseTotal: Long
)

fun classifyVouchers(
    state: AppState,
    source: List<Voucher>,
    classification: VoucherClassification
): List<Voucher> {
    val activeStatuses = setOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
    return when (classification) {
        VoucherClassification.ALL, VoucherClassification.INVENTORY_BREAKDOWN -> source
        VoucherClassification.APPROVED -> source.filter { it.status in activeStatuses }
        VoucherClassification.FULLY_PAID -> source.filter { v ->
            !state.isConsolidatedIncrease(v) &&
                v.status != VoucherStatus.CANCELLED && v.status != VoucherStatus.REJECTED &&
                (v.amount - v.discount) > 0L && v.remaining == 0L && v.paidAmount >= (v.amount - v.discount)
        }
        VoucherClassification.PARTIALLY_PAID -> source.filter { v ->
            !state.isConsolidatedIncrease(v) &&
                v.status != VoucherStatus.CANCELLED && v.status != VoucherStatus.REJECTED &&
                v.paidAmount > 0L && v.remaining > 0L
        }
        VoucherClassification.DEFERRED_UNPAID -> source.filter { v ->
            !state.isConsolidatedIncrease(v) &&
                v.status != VoucherStatus.CANCELLED && v.status != VoucherStatus.REJECTED &&
                v.paidAmount == 0L && v.remaining > 0L
        }
        VoucherClassification.RECEIPTS -> source.filter { v ->
            v.type == VoucherType.RECEIPT || (!state.isConsolidatedIncrease(v) && v.paidAmount > 0L)
        }
        VoucherClassification.INCREASES -> source.filter { it.type == VoucherType.INCREASE }
        VoucherClassification.DISBURSEMENTS -> source.filter { it.type == VoucherType.DISBURSEMENT }
        VoucherClassification.PURCHASES -> source.filter { it.type == VoucherType.PURCHASE }
    }
}

fun buildVoucherInventorySummary(state: AppState, source: List<Voucher>): VoucherInventorySummary {
    val nonConsolidated = source.filterNot { state.isConsolidatedIncrease(it) }
    val validSales = nonConsolidated.filter {
        it.type.category() == VoucherCategory.WATER_SALE &&
            it.status in setOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
    }
    val validDisbursements = source.filter {
        it.type == VoucherType.DISBURSEMENT &&
            it.status in setOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
    }
    val validPurchases = source.filter {
        it.type == VoucherType.PURCHASE &&
            it.status in setOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
    }
    return VoucherInventorySummary(
        totalCount = source.size,
        approvedCount = classifyVouchers(state, source, VoucherClassification.APPROVED).size,
        fullyPaidCount = classifyVouchers(state, source, VoucherClassification.FULLY_PAID).size,
        partiallyPaidCount = classifyVouchers(state, source, VoucherClassification.PARTIALLY_PAID).size,
        deferredUnpaidCount = classifyVouchers(state, source, VoucherClassification.DEFERRED_UNPAID).size,
        receiptVoucherCount = classifyVouchers(state, source, VoucherClassification.RECEIPTS).size,
        increaseCount = classifyVouchers(state, source, VoucherClassification.INCREASES).size,
        disbursementCount = classifyVouchers(state, source, VoucherClassification.DISBURSEMENTS).size,
        purchaseCount = classifyVouchers(state, source, VoucherClassification.PURCHASES).size,
        waterNetTotal = validSales.sumOf { (it.amount - it.discount).coerceAtLeast(0L) },
        waterPaidTotal = validSales.sumOf { it.paidAmount },
        waterRemainingTotal = validSales.sumOf { it.remaining },
        disbursementTotal = validDisbursements.sumOf { it.amount },
        purchaseTotal = validPurchases.sumOf { it.amount }
    )
}
