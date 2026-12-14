package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/**
 * اختبارات المرحلة الثانية — دورة اعتماد سند المياه وفصل التحصيل ومنع التعديل المباشر:
 * 1) أمين الصندوق ينشئ سند المياه ويعتمده بنفسه دون أي دور للمدير.
 * 2) إزالة اشتراط اعتماد المدير من السياسات والتنفيذ والمستودع وقوائم الاعتماد والواجهات.
 * 3) انتقال السند المعتمد مباشرة إلى قائمة السندات الجاهزة للضخ لدى موظف التشغيل.
 * 4) تسجيل هوية أمين الصندوق المعتمد وتاريخ الاعتماد في سجل التدقيق وسجل السند.
 * 5) الاعتماد لا ينشئ أي حركة نقدية ولا يزيد رصيد الصندوق (حتى للدفع النقدي).
 * 6) سند القبض مستقل تماماً ولا يسجّل إلا المبلغ المستلم فعلياً.
 * 7) منع التعديل أو الإلغاء المباشر على السند المعتمد، وتوثيق الزيادة وتسوية المتبقي كعمليات مستقلة.
 */
class Phase2WaterVoucherLifecycleTest {

    private val MGR = "U-MGR"
    private val ACC = "U-ACC"
    private val TRS = "U-TRS"
    private val OPR = "U-OPR"
    private val WID = WELL_ID

    private fun stateFor(role: Role, now: Long = nowMillis()): AppState =
        seededTestState().copy(
            session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WID, now, now)
        )

    private fun actor(id: String, role: Role) = Actor(id, id, role, WID)

    private fun pendingWaterVoucher(
        id: String = "WV-P2-1",
        type: VoucherType = VoucherType.WATER,
        method: PaymentMethod = PaymentMethod.CASH,
        amount: Long = 200_000L,
        qty: Int = 2,
        now: Long = 10_000L
    ) = Voucher(
        id = id,
        number = "$WID-${type.name}-000201",
        wellId = WID,
        orgId = ORG_ID,
        type = type,
        beneficiaryId = "BEN-1",
        beneficiaryName = "مستفيد المرحلة الثانية",
        amount = amount,
        paidAmount = 0L,
        currency = Currency.YER,
        paymentMethod = method,
        requestedQty = qty,
        unit = "خزان",
        priceSnapshot = 100_000L,
        energy = EnergyType.DIESEL,
        saleMethod = SaleMethod.QUANTITY,
        status = VoucherStatus.PENDING,
        createdBy = TRS,
        createdByName = "أمين الصندوق",
        createdAt = now,
        creatorRole = Role.TREASURER,
        requiredApproverRole = approverRoleFor(type, Role.TREASURER),
        auditTrail = listOf(
            VoucherAudit(VoucherAction.CREATED, TRS, "أمين الصندوق", Role.TREASURER, now, VoucherStatus.PENDING)
        )
    )

    @Test
    fun treasurerCreatesAndSelfApprovesWaterVoucherWithoutManagerAcrossAllLayers() {
        val now = nowMillis()
        val trsState = stateFor(Role.TREASURER, now)
        val trsActor = trsState.actor()

        // 1) التحقق من المصفوفة المركزية وبوابة المستودع
        assertEquals(Role.TREASURER, approverRoleFor(VoucherType.WATER, Role.TREASURER))
        assertEquals(Role.TREASURER, approverRoleFor(VoucherType.INCREASE, Role.TREASURER))
        assertTrue(allowed(Role.TREASURER, Res.WATER_VOUCHER, Cap.CREATE))
        assertTrue(allowed(Role.TREASURER, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(CentralPermissions.buttonAllowed(trsState, "حفظ واعتماد السند"))
        assertTrue(RepositoryGuard.evaluate(trsState, trsActor, Res.WATER_VOUCHER, Cap.CREATE, WID, "wv-create").allowed)
        assertTrue(RepositoryGuard.evaluate(trsState, trsActor, Res.WATER_VOUCHER, Cap.APPROVE, WID, "wv-approve").allowed)

        // 2) أمين الصندوق يعتمد نفس السند الذي أنشأه دون أي موافقة من المدير
        val draft = pendingWaterVoucher(now = now)
        val withDraft = trsState.copy(vouchers = listOf(draft))
        assertTrue(checkApproval(withDraft, draft, TRS, Role.TREASURER) is PolicyResult.Allowed)

        val approvalTime = now + 5_000L
        val out = VoucherExecution.apply(withDraft, draft.id, TRS, "أمين الصندوق", Role.TREASURER, approvalTime)
        assertTrue(out is ExecutionOutcome.Success)
        val approvedState = (out as ExecutionOutcome.Success).state
        val approved = approvedState.vouchers.single()

        assertEquals(VoucherStatus.APPROVED, approved.status)
        assertEquals(TRS, approved.approverId)
        assertEquals("أمين الصندوق", approved.approverName)
        assertEquals("أمين الصندوق", approved.approvedBy)
        assertEquals(Role.TREASURER, approved.approverRole)
        assertEquals(approvalTime, approved.approvedAt)

        // 3) المدير ممنوع من إنشاء أو اعتماد سند المياه، ولا يدخل قائمة اعتمادات المدير
        val mgrState = stateFor(Role.MANAGER, now)
        val mgrActor = mgrState.actor()
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(checkCreateVoucher(mgrState, MGR, Role.MANAGER, WID, VoucherType.WATER) is PolicyResult.Denied)
        assertTrue(checkApproval(withDraft, draft, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertFalse(RepositoryGuard.evaluate(mgrState, mgrActor, Res.WATER_VOUCHER, Cap.APPROVE, WID, "mgr-wv").allowed)
        assertTrue(
            listOf(draft).none {
                it.status == VoucherStatus.PENDING &&
                    it.type.category() != VoucherCategory.WATER_SALE &&
                    approverRoleFor(it.type, it.creatorRole) == Role.MANAGER
            }
        )
    }

    @Test
    fun approvedWaterVoucherMovesDirectlyToOperatorReadyToPumpQueue() {
        val now = nowMillis()
        val draft = pendingWaterVoucher(id = "WV-PUMP", now = now)
        val base = stateFor(Role.TREASURER, now).copy(vouchers = listOf(draft))

        // قبل الاعتماد لا يظهر للمشغل ولا يسمح بالضخ
        val oprActor = actor(OPR, Role.OPERATOR)
        assertTrue(vouchersVisibleTo(base, Role.OPERATOR, OPR, WID).isEmpty())
        assertTrue(checkPumpingPermission(base, oprActor, draft) is PolicyResult.Denied)

        // فور اعتماد أمين الصندوق ينتقل مباشرة لقائمة السندات الجاهزة للضخ
        val approvedState = (VoucherExecution.apply(base, draft.id, TRS, "أمين الصندوق", Role.TREASURER, now + 1000L)
            as ExecutionOutcome.Success).state
        val visible = vouchersVisibleTo(approvedState, Role.OPERATOR, OPR, WID)
        assertEquals(listOf("WV-PUMP"), visible.map { it.id })
        assertTrue(checkPumpingPermission(approvedState, oprActor, visible.single()) is PolicyResult.Allowed)
    }

    @Test
    fun approvalRecordsTreasurerIdentityAndDateInAuditTrailAndCreatesZeroCashMovement() {
        val now = nowMillis()
        val approvalAt = now + 2_500L
        val draft = pendingWaterVoucher(id = "WV-CASH", method = PaymentMethod.CASH, amount = 300_000L, qty = 3, now = now)
        assertTrue(paymentsOnVoucherCreation(draft).isEmpty())

        val initialState = stateFor(Role.TREASURER, now).copy(vouchers = listOf(draft))
        val out = VoucherExecution.apply(initialState, draft.id, TRS, "أمين الصندوق", Role.TREASURER, approvalAt)
        assertTrue(out is ExecutionOutcome.Success)
        val result = out as ExecutionOutcome.Success
        val next = result.state
        val approved = next.vouchers.single()

        // صفر حركة نقدية ورصيد الصندوق يبقى صفراً حتى مع طريقة الدفع النقدي
        assertEquals(0L, result.effectAmount)
        assertEquals(0L, approved.effectAmount)
        assertEquals(0L, approved.paidAmount)
        assertEquals(300_000L, approved.remaining)
        assertTrue(next.payments.isEmpty())
        assertEquals(0L, boxBalanceOf(next, WID))

        // تسجيل هوية أمين الصندوق وتاريخ الاعتماد في سجل السند وسجل التدقيق العام
        val voucherApprovalAudit = approved.auditTrail.firstOrNull { it.action == VoucherAction.APPROVED }
        assertNotNull(voucherApprovalAudit)
        assertEquals(TRS, voucherApprovalAudit!!.actorId)
        assertEquals("أمين الصندوق", voucherApprovalAudit.actorName)
        assertEquals(Role.TREASURER, voucherApprovalAudit.actorRole)
        assertEquals(approvalAt, voucherApprovalAudit.at)
        assertTrue(voucherApprovalAudit.detail.contains(TRS))

        val globalAudit = next.audit.last()
        assertEquals(TRS, globalAudit.actorId)
        assertEquals("أمين الصندوق", globalAudit.actorName)
        assertEquals(Role.TREASURER.name, globalAudit.actorRole)
        assertEquals(approvalAt, globalAudit.at)
        assertTrue(globalAudit.details.contains(TRS))
        assertTrue(globalAudit.details.contains(formatTime(approvalAt)))
    }

    @Test
    fun receiptIsIndependentAndRecordsActualCollectedAmountOnly() {
        val now = nowMillis()
        val trsState = stateFor(Role.TREASURER, now)
        val trsActor = trsState.actor()
        val draft = pendingWaterVoucher(id = "WV-RCP", method = PaymentMethod.CASH, amount = 250_000L, qty = 2, now = now)
        var s = (VoucherExecution.apply(trsState.copy(vouchers = listOf(draft)), draft.id, TRS, "أمين الصندوق", Role.TREASURER, now + 100L)
            as ExecutionOutcome.Success).state

        // قبل إصدار سند القبض، الصندوق صفر والمتبقي كامل المبلغ
        assertEquals(0L, boxBalanceOf(s, WID))
        assertEquals(250_000L, s.vouchers.single().remaining)

        // رفض التحصيل الوهمي (صفر أو سالب أو أكبر من المتبقي أو بدون رقم إيصال)
        assertTrue(ReceiptExecution.apply(s, WID, trsActor, draft.id, "BEN-1", 0L, "R-0", now + 200L) is ReceiptOutcome.Denied)
        assertTrue(ReceiptExecution.apply(s, WID, trsActor, draft.id, "BEN-1", -500L, "R-NEG", now + 200L) is ReceiptOutcome.Denied)
        assertTrue(ReceiptExecution.apply(s, WID, trsActor, draft.id, "BEN-1", 300_000L, "R-OVER", now + 200L) is ReceiptOutcome.Denied)
        assertTrue(ReceiptExecution.apply(s, WID, trsActor, draft.id, "BEN-1", 100_000L, "", now + 200L) is ReceiptOutcome.Denied)
        assertEquals(0, s.payments.size)

        // تحصيل فعلي جزئي 1000.00 ثم تسوية المتبقي 1500.00 عبر سندات قبض مستقلة
        val rec1 = ReceiptExecution.apply(s, WID, trsActor, draft.id, "BEN-1", 100_000L, "RCP-201", now + 300L)
        assertTrue(rec1 is ReceiptOutcome.Success)
        s = (rec1 as ReceiptOutcome.Success).state
        assertEquals(100_000L, s.vouchers.single().paidAmount)
        assertEquals(150_000L, s.vouchers.single().remaining)
        assertEquals(100_000L, boxBalanceOf(s, WID))
        assertEquals(1, s.payments.size)
        assertEquals(PaymentKind.COLLECTION, s.payments.single().kind)
        assertEquals(100_000L, s.payments.single().amount)

        val rec2 = ReceiptExecution.apply(s, WID, trsActor, draft.id, "BEN-1", 150_000L, "RCP-202", now + 400L)
        assertTrue(rec2 is ReceiptOutcome.Success)
        s = (rec2 as ReceiptOutcome.Success).state
        assertEquals(250_000L, s.vouchers.single().paidAmount)
        assertEquals(0L, s.vouchers.single().remaining)
        assertEquals(250_000L, boxBalanceOf(s, WID))
        assertEquals(2, s.payments.size)
    }

    @Test
    fun directModificationOfApprovedVoucherIsBlockedWhileDocumentedIncreaseIsIndependent() {
        val now = nowMillis()
        val trsState = stateFor(Role.TREASURER, now)
        val trsActor = trsState.actor()
        val mgrActor = actor(MGR, Role.MANAGER)

        val draft = pendingWaterVoucher(id = "WV-BASE", amount = 200_000L, qty = 2, now = now)
        val approvedState = (VoucherExecution.apply(trsState.copy(vouchers = listOf(draft)), draft.id, TRS, "أمين الصندوق", Role.TREASURER, now + 100L)
            as ExecutionOutcome.Success).state
        val approved = approvedState.vouchers.single()

        // 1) منع التعديل أو الإلغاء المباشر على السند المعتمد لكل من أمين الصندوق والمدير
        val trsModify = checkModifyVoucher(approvedState, approved, trsActor)
        val mgrModify = checkModifyVoucher(approvedState, approved, mgrActor)
        assertTrue(trsModify is PolicyResult.Denied)
        assertTrue(mgrModify is PolicyResult.Denied)
        assertTrue((trsModify as PolicyResult.Denied).reason.contains("يُمنع التعديل المباشر"))
        assertTrue(checkCancelVoucher(approvedState, approved, trsActor) is PolicyResult.Denied)
        assertTrue(checkCancelVoucher(approvedState, approved, mgrActor) is PolicyResult.Denied)

        // 2) التحقق من صلاحية إصدار سند زيادة موثق ومستقل مرتبط بالسند المعتمد
        assertTrue(checkIncreaseVoucher(approvedState, approved, trsActor, 0, "سبب") is PolicyResult.Denied)
        assertTrue(checkIncreaseVoucher(approvedState, approved, trsActor, 1, "") is PolicyResult.Denied)
        assertTrue(checkIncreaseVoucher(approvedState, approved, mgrActor, 1, "محاولة مدير") is PolicyResult.Denied)
        assertTrue(checkIncreaseVoucher(approvedState, approved, trsActor, 1, "طلب زيادة خزان إضافي") is PolicyResult.Allowed)

        // محاكاة إصدار واعتماد سند الزيادة المستقل دون تغيير السند الأصلي
        val incDraft = pendingWaterVoucher(id = "WV-INC", type = VoucherType.INCREASE, amount = 100_000L, qty = 1, now = now + 500L)
            .copy(linkedVoucherId = approved.id, notes = "زيادة موثقة على ${approved.number}: طلب زيادة خزان إضافي")
        val incApproved = (VoucherExecution.apply(
            approvedState.copy(vouchers = approvedState.vouchers + incDraft),
            incDraft.id, TRS, "أمين الصندوق", Role.TREASURER, now + 600L
        ) as ExecutionOutcome.Success).state

        val baseAfter = incApproved.vouchers.first { it.id == approved.id }
        val incAfter = incApproved.vouchers.first { it.id == incDraft.id }

        // اعتماد سند الزيادة المرتبط يحدّث السند الأصلي تلقائياً (الكمية والمبلغ والمتبقي) دون قبض تلقائي
        assertEquals(300_000L, baseAfter.amount)
        assertEquals(3, baseAfter.requestedQty)
        assertEquals(0L, baseAfter.paidAmount)
        assertEquals(300_000L, baseAfter.remaining)
        assertTrue(incApproved.isConsolidatedIncrease(incAfter))
        // سند الزيادة موثق ومربوط ومعتمد بلا تحصيل تلقائي
        assertEquals(approved.id, incAfter.linkedVoucherId)
        assertEquals(VoucherType.INCREASE, incAfter.type)
        assertEquals(VoucherStatus.APPROVED, incAfter.status)
        assertEquals(100_000L, incAfter.amount)
        assertEquals(0L, incAfter.paidAmount)
        assertEquals(0L, boxBalanceOf(incApproved, WID))
    }
}
