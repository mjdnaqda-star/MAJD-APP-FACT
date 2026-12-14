package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

class WaterIncreaseAutoWorkflowTest {

    private fun pendingWater(
        id: String,
        wellId: String = WELL_ID,
        type: VoucherType = VoucherType.WATER,
        amount: Long = 200_000L,
        qty: Int = 2,
        linkedVoucherId: String? = null,
        now: Long = 1_710_000_000_000L
    ) = Voucher(
        id = id,
        number = "$wellId-${type.name}-$id",
        wellId = wellId,
        orgId = ORG_ID,
        type = type,
        beneficiaryId = "BEN-1",
        beneficiaryName = "مستفيد تجريبي",
        amount = amount,
        paidAmount = 0L,
        discount = 0L,
        currency = Currency.YER,
        paymentMethod = PaymentMethod.CASH,
        requestedQty = qty,
        unit = "خزان",
        priceSnapshot = 100_000L,
        energy = EnergyType.DIESEL,
        saleMethod = SaleMethod.QUANTITY,
        status = VoucherStatus.PENDING,
        createdBy = "U-TRS",
        createdByName = "أمين الصندوق",
        createdAt = now,
        wellName = "البئر الرئيسي",
        wellCode = wellId,
        managerName = "مدير الاختبار",
        linkedVoucherId = linkedVoucherId,
        creatorRole = Role.TREASURER,
        requiredApproverRole = Role.TREASURER
    )

    @Test
    fun approvingWaterVoucherAppearsImmediatelyToDistributorWithoutManagerAssignment() {
        val now = 1_710_000_100_000L
        val draft = pendingWater("WV-AUTO-1", now = now)
        val base = seededTestState().copy(vouchers = listOf(draft))

        val outcome = VoucherExecution.apply(base, draft.id, "U-TRS", "أمين الصندوق", Role.TREASURER, now + 1000L)
        assertTrue(outcome is ExecutionOutcome.Success)
        val approvedState = (outcome as ExecutionOutcome.Success).state

        val approved = approvedState.vouchers.single()
        assertEquals(VoucherStatus.APPROVED, approved.status)
        // لا يُنشأ إسناد وهمي باسم المدير
        assertNull(approved.assignedOperatorId)
        assertTrue(approved.assignedOperatorName.isBlank())

        // يظهر تلقائياً في صفحة الموزع دون إسناد مدير ودون ضخ مسبق
        val distVisible = vouchersVisibleTo(approvedState, Role.DISTRIBUTOR, "U-DST", WELL_ID)
        val distReady = readyForDeliveryVouchersFor(approvedState, Role.DISTRIBUTOR, "U-DST", WELL_ID)
        assertEquals(listOf(draft.id), distVisible.map { it.id })
        assertEquals(listOf(draft.id), distReady.map { it.id })

        // ويظهر تلقائياً للتشغيل والحسابات وفق صلاحيات كل دور
        assertEquals(listOf(draft.id), pumpableVouchersFor(approvedState, Role.OPERATOR, "U-OPR", WELL_ID).map { it.id })
        assertEquals(listOf(draft.id), vouchersVisibleTo(approvedState, Role.ACCOUNTANT, "U-ACC", WELL_ID).map { it.id })

        // سجل التدقيق يسجل هوية أمين الصندوق وتاريخ الاعتماد
        val audit = approvedState.audit.last()
        assertEquals("U-TRS", audit.actorId)
        assertTrue(audit.details.contains("تاريخ الاعتماد"))
    }

    @Test
    fun approvingIncreaseVoucherUpdatesOriginalVoucherAndReflectsEverywhereAutomatically() {
        val now = 1_710_000_200_000L
        val baseDraft = pendingWater("WV-BASE-1", amount = 200_000L, qty = 2, now = now)
        val s0 = seededTestState().copy(vouchers = listOf(baseDraft))
        var s = (VoucherExecution.apply(s0, baseDraft.id, "U-TRS", "أمين الصندوق", Role.TREASURER, now + 100L)
            as ExecutionOutcome.Success).state

        // ضخ وتسليم وتحصيل السند الأصلي ليغلق بالكامل قبل الزيادة
        val oprActor = Actor("U-OPR", "موظف التشغيل", Role.OPERATOR, WELL_ID)
        val dstActor = Actor("U-DST", "الموزع", Role.DISTRIBUTOR, WELL_ID)
        val trsActor = Actor("U-TRS", "أمين الصندوق", Role.TREASURER, WELL_ID)

        s = (PumpingExecution.record(s, oprActor, s.vouchers.single(), 2, PumpingTechnical(), now + 200L) as PumpingOutcome.Success).state
        s = (ReceiptExecution.apply(s, WELL_ID, trsActor, baseDraft.id, "BEN-1", 200_000L, "RCP-101", now + 300L) as ReceiptOutcome.Success).state
        s = (DeliveryExecution.apply(s, dstActor, baseDraft.id, 2, "الموزع", "دفعة أولى", "D-1", "DLV-1", now + 400L) as DeliveryOutcome.Success).state
        assertEquals(VoucherStatus.CLOSED, s.vouchers.single().status)

        // إنشاء واعتماد سند زيادة مرتبط بالسند الأصلي
        val incDraft = pendingWater(
            id = "WV-INC-1",
            type = VoucherType.INCREASE,
            amount = 100_000L,
            qty = 1,
            linkedVoucherId = baseDraft.id,
            now = now + 500L
        )
        val incOut = VoucherExecution.apply(
            s.copy(vouchers = s.vouchers + incDraft),
            incDraft.id, "U-TRS", "أمين الصندوق", Role.TREASURER, now + 600L
        )
        assertTrue(incOut is ExecutionOutcome.Success)
        val afterInc = (incOut as ExecutionOutcome.Success).state

        val updatedBase = afterInc.vouchers.first { it.id == baseDraft.id }
        val approvedInc = afterInc.vouchers.first { it.id == incDraft.id }

        // السند الأصلي يتحدث تلقائياً ويُعاد فتحه للضخ والتوزيع والتحصيل
        assertEquals(VoucherStatus.APPROVED, updatedBase.status)
        assertFalse(updatedBase.pumpingLocked)
        assertEquals(3, updatedBase.requestedQty)
        assertEquals(2, updatedBase.pumpedQty)
        assertEquals(1, updatedBase.pumpRemaining)
        assertEquals(2, updatedBase.deliveredQty)
        assertEquals(300_000L, updatedBase.amount)
        assertEquals(200_000L, updatedBase.paidAmount)
        assertEquals(100_000L, updatedBase.remaining)
        assertNull(approvedInc.assignedOperatorId)

        // يظهر أثر الزيادة في التشغيل والتوزيع والحسابات دون تكرار السند المدمج
        assertTrue(afterInc.isConsolidatedIncrease(approvedInc))
        assertEquals(listOf(baseDraft.id), pumpableVouchersFor(afterInc, Role.OPERATOR, "U-OPR", WELL_ID).map { it.id })
        assertEquals(listOf(baseDraft.id), readyForDeliveryVouchersFor(afterInc, Role.DISTRIBUTOR, "U-DST", WELL_ID).map { it.id })
        val accVisible = vouchersVisibleTo(afterInc, Role.ACCOUNTANT, "U-ACC", WELL_ID)
        assertTrue(accVisible.any { it.id == baseDraft.id })
        assertTrue(accVisible.any { it.id == incDraft.id })

        // سجل التدقيق يوثق الربط بالسند الأصلي وهوية أمين الصندوق وتاريخ الاعتماد
        assertTrue(afterInc.audit.any {
            it.entityId == incDraft.id && it.actorId == "U-TRS" &&
                it.details.contains(baseDraft.number) && it.details.contains(baseDraft.id)
        })
        assertTrue(updatedBase.auditTrail.any {
            it.detail.contains(incDraft.number) && it.detail.contains(incDraft.id)
        })

        // منع التكرار عند إعادة التنفيذ أو إعادة الترحيل
        assertTrue(VoucherExecution.apply(afterInc, incDraft.id, "U-TRS", "أمين الصندوق", Role.TREASURER, now + 700L) is ExecutionOutcome.Denied)
        val idempotent = VoucherExecution.propagateIncreaseToBase(afterInc, approvedInc, "U-TRS", "أمين الصندوق", Role.TREASURER, now + 800L)
        assertEquals(3, idempotent.vouchers.first { it.id == baseDraft.id }.requestedQty)
        assertEquals(300_000L, idempotent.vouchers.first { it.id == baseDraft.id }.amount)
    }

    @Test
    fun appearingInAccountingRecordsNoAutomaticCashCollection() {
        val now = 1_710_000_300_000L
        val baseDraft = pendingWater("WV-ACC-1", amount = 200_000L, qty = 2, now = now)
        val s0 = seededTestState().copy(vouchers = listOf(baseDraft))
        val s1 = (VoucherExecution.apply(s0, baseDraft.id, "U-TRS", "أمين الصندوق", Role.TREASURER, now + 100L)
            as ExecutionOutcome.Success).state

        val incDraft = pendingWater("WV-ACC-INC", type = VoucherType.INCREASE, amount = 100_000L, qty = 1, linkedVoucherId = baseDraft.id, now = now + 200L)
        val s2 = (VoucherExecution.apply(s1.copy(vouchers = s1.vouchers + incDraft), incDraft.id, "U-TRS", "أمين الصندوق", Role.TREASURER, now + 300L)
            as ExecutionOutcome.Success).state

        // ظهور السند في الحسابات والتقارير لا يسجل أي تحصيل نقدي تلقائي
        val accVisible = vouchersVisibleTo(s2, Role.ACCOUNTANT, "U-ACC", WELL_ID)
        assertEquals(2, accVisible.size)
        assertEquals(0, s2.payments.size)
        assertEquals(0L, boxBalanceOf(s2, WELL_ID))
        assertEquals(0L, s2.vouchers.first { it.id == baseDraft.id }.paidAmount)
        assertEquals(300_000L, s2.vouchers.first { it.id == baseDraft.id }.remaining)

        val report = FinancialReports.build(s2, WELL_ID, StatementType.MONTHLY_REVENUE_EXPENSE, todayOnly(now + 300L))
        assertTrue(report.available)
        assertEquals(0L, report.totalIncome)
        assertTrue(report.lines.any { it.contains("300") || it.contains("متبقي غير محصّل") })

        // منع تحصيل مكرر على سند الزيادة المُرحّل مباشرة
        val trsActor = Actor("U-TRS", "أمين الصندوق", Role.TREASURER, WELL_ID)
        val dupReceipt = ReceiptExecution.apply(s2, WELL_ID, trsActor, incDraft.id, "BEN-1", 100_000L, "RCP-DUP", now + 400L)
        assertTrue(dupReceipt is ReceiptOutcome.Denied)
    }

    @Test
    fun noExecutedPumpingOrDeliveryBeforeActualExecution() {
        val now = 1_710_000_400_000L
        val draft = pendingWater("WV-NOPUMP-1", amount = 200_000L, qty = 2, now = now)
        val s0 = seededTestState().copy(vouchers = listOf(draft))
        val s1 = (VoucherExecution.apply(s0, draft.id, "U-TRS", "أمين الصندوق", Role.TREASURER, now + 100L)
            as ExecutionOutcome.Success).state

        val v = s1.vouchers.single()
        assertEquals(0, v.pumpedQty)
        assertEquals(0, v.deliveredQty)
        assertTrue(s1.pumpingSessions.isEmpty())
        assertTrue(s1.deliveries.isEmpty())
        // يظهر للموزع للتجهيز، ولكن محاولة تسجيل تسليم فعلي قبل الضخ تُرفض
        assertEquals(listOf(draft.id), readyForDeliveryVouchersFor(s1, Role.DISTRIBUTOR, "U-DST", WELL_ID).map { it.id })
        val dstActor = Actor("U-DST", "الموزع", Role.DISTRIBUTOR, WELL_ID)
        val earlyDelivery = DeliveryExecution.apply(s1, dstActor, draft.id, 1, "الموزع", "محاولة قبل الضخ", "D-EARLY", "DLV-EARLY", now + 200L)
        assertTrue(earlyDelivery is DeliveryOutcome.Denied)

        // بعد الضخ الفعلي يمكن تسجيل التسليم، مع منع تكرار نفس رقم دفعة التسليم
        val oprActor = Actor("U-OPR", "موظف التشغيل", Role.OPERATOR, WELL_ID)
        val pumpedState = (PumpingExecution.record(s1, oprActor, v, 1, PumpingTechnical(), now + 300L) as PumpingOutcome.Success).state
        assertEquals(1, pumpedState.vouchers.single().pumpedQty)
        assertEquals(0, pumpedState.vouchers.single().deliveredQty)

        val delOk = DeliveryExecution.apply(pumpedState, dstActor, draft.id, 1, "الموزع", "تسليم فعلي", "D-1", "DLV-1", now + 400L)
        assertTrue(delOk is DeliveryOutcome.Success)
        val deliveredState = (delOk as DeliveryOutcome.Success).state
        assertEquals(1, deliveredState.vouchers.single().deliveredQty)
        assertEquals(1, deliveredState.deliveries.size)

        val delDup = DeliveryExecution.apply(deliveredState, dstActor, draft.id, 1, "الموزع", "مكرر", "D-2", "DLV-1", now + 500L)
        assertTrue(delDup is DeliveryOutcome.Denied)
    }

    @Test
    fun distributorCannotViewOrDeliverVouchersOfAnotherWell() {
        val now = 1_710_000_500_000L
        val well2 = Well(
            id = "W-002", orgId = ORG_ID, name = "البئر الثاني", code = "W-002",
            energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
            currency = Currency.YER, pricePerUnit = 100_000L, unitName = "خزان", createdAt = 1L
        )
        val dst2User = User("U-DST-2", "موزع البئر الثاني", "0500000099", "0500000099", STAFF_PASSWORD_HASH, createdAt = 1L)
        val dst2Mem = Membership("M-DST-2", "U-DST-2", ORG_ID, "W-002", Role.DISTRIBUTOR, createdAt = 1L)
        val v1 = pendingWater("WV-W1", wellId = WELL_ID, now = now).copy(status = VoucherStatus.APPROVED, pumpedQty = 1)
        val v2 = pendingWater("WV-W2", wellId = "W-002", now = now).copy(status = VoucherStatus.APPROVED, pumpedQty = 1)

        val base = seededTestState()
        val s = base.copy(
            wells = base.wells + well2,
            users = base.users + dst2User,
            memberships = base.memberships + dst2Mem,
            vouchers = listOf(v1, v2)
        )

        assertEquals(listOf("WV-W1"), vouchersVisibleTo(s, Role.DISTRIBUTOR, "U-DST", WELL_ID).map { it.id })
        assertEquals(listOf("WV-W1"), readyForDeliveryVouchersFor(s, Role.DISTRIBUTOR, "U-DST", WELL_ID).map { it.id })
        assertEquals(listOf("WV-W2"), vouchersVisibleTo(s, Role.DISTRIBUTOR, "U-DST-2", "W-002").map { it.id })
        assertEquals(listOf("WV-W2"), readyForDeliveryVouchersFor(s, Role.DISTRIBUTOR, "U-DST-2", "W-002").map { it.id })

        // محاولة موزع البئر الأول تسليم سند البئر الثاني تُرفض في طبقة التنفيذ
        val crossDelivery = DeliveryExecution.apply(
            s, Actor("U-DST", "الموزع", Role.DISTRIBUTOR, WELL_ID),
            "WV-W2", 1, "الموزع", "تجاوز بئر", "D-CROSS", "DLV-CROSS", now + 100L
        )
        assertTrue(crossDelivery is DeliveryOutcome.Denied)
    }

    @Test
    fun managerPermissionsAndExpensePurchaseApprovalPathsUnchanged() {
        val now = 1_710_000_600_000L
        val s0 = seededTestState()
        // صلاحيات المدير كما هي، ولا يملك إنشاء أو اعتماد سندات المياه
        assertTrue(allowed(Role.MANAGER, Res.EXPENSE, Cap.APPROVE))
        assertTrue(allowed(Role.MANAGER, Res.PURCHASE, Cap.APPROVE))
        assertTrue(allowed(Role.MANAGER, Res.TASK, Cap.ASSIGN))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(checkCreateVoucher(s0, "U-MGR", Role.MANAGER, WELL_ID, VoucherType.WATER) is PolicyResult.Denied)

        // دورة المصروفات والمشتريات: لا تزال تخضع للاعتماد المتبادل + التوقيع الثاني + التنفيذ المستقل
        val expenseDraft = Voucher(
            id = "FV-EXP-1", number = "W-001-DIS-1", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.DISBURSEMENT, beneficiaryId = null, beneficiaryName = "صيانة مولد",
            amount = 50_000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            requestedQty = 1, unit = "", priceSnapshot = 0L, energy = EnergyType.DIESEL,
            saleMethod = SaleMethod.QUANTITY, status = VoucherStatus.PENDING,
            createdBy = "U-MGR", createdByName = "مدير الاختبار", createdAt = now,
            creatorRole = Role.MANAGER, requiredApproverRole = Role.ACCOUNTANT
        )
        val purchaseDraft = Voucher(
            id = "FV-PUR-1", number = "W-001-PUR-1", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.PURCHASE, beneficiaryId = null, beneficiaryName = "مورد وقود",
            amount = 120_000L, currency = Currency.YER, paymentMethod = PaymentMethod.DEFERRED,
            requestedQty = 1, unit = "لتر", priceSnapshot = 0L, energy = EnergyType.DIESEL,
            saleMethod = SaleMethod.QUANTITY, status = VoucherStatus.PENDING,
            createdBy = "U-ACC", createdByName = "محاسب الاختبار", createdAt = now,
            creatorRole = Role.ACCOUNTANT, requiredApproverRole = Role.MANAGER,
            supplierName = "مورد وقود", itemName = "ديزل", itemQty = 100, itemUnit = "لتر"
        )
        val s1 = s0.copy(vouchers = listOf(expenseDraft, purchaseDraft))

        // المدير لا يعتمد ما أنشأه، والمحاسب هو من يعتمد المصروف الذي أنشأه المدير
        assertTrue(checkApproval(s1, expenseDraft, "U-MGR", Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(s1, expenseDraft, "U-TRS", Role.TREASURER) is PolicyResult.Denied)
        assertTrue(checkApproval(s1, expenseDraft, "U-ACC", Role.ACCOUNTANT) is PolicyResult.Allowed)

        // المحاسب لا يعتمد المشتريات التي أنشأها، والمدير هو من يعتمدها
        assertTrue(checkApproval(s1, purchaseDraft, "U-ACC", Role.ACCOUNTANT) is PolicyResult.Denied)
        assertTrue(checkApproval(s1, purchaseDraft, "U-TRS", Role.TREASURER) is PolicyResult.Denied)
        assertTrue(checkApproval(s1, purchaseDraft, "U-MGR", Role.MANAGER) is PolicyResult.Allowed)

        // تنفيذ الاعتماد المالي للمصروف لا يخصم الصندوق تلقائياً ويحتاج التوقيع الثاني ثم تنفيذ أمين الصندوق
        val s2 = (VoucherExecution.apply(s1, expenseDraft.id, "U-ACC", "محاسب الاختبار", Role.ACCOUNTANT, now + 100L)
            as ExecutionOutcome.Success).state
        assertEquals(0L, boxBalanceOf(s2, WELL_ID))
        assertTrue(VoucherExecution.executeDisbursement(s2, expenseDraft.id, Actor("U-TRS", "أمين الصندوق", Role.TREASURER, WELL_ID), now + 200L) is ExecutionOutcome.Denied)
    }
}
