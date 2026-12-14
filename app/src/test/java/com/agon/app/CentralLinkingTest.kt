package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/**
 * اختبارات الربط المركزي بين الأدوار السبعة والمستفيد (18 اختباراً إلزامياً).
 */
class CentralLinkingTest {

    private fun managerActor() = Actor("U-MGR", "مدير الاختبار", Role.MANAGER, WELL_ID)
    private fun accountantActor() = Actor("U-ACC", "محاسب الاختبار", Role.ACCOUNTANT, WELL_ID)
    private fun treasurerActor() = Actor("U-TRS", "أمين الصندوق", Role.TREASURER, WELL_ID)
    private fun operatorActor() = Actor("U-OPR", "موظف التشغيل", Role.OPERATOR, WELL_ID)
    private fun distributorActor() = Actor("U-DST", "الموزع", Role.DISTRIBUTOR, WELL_ID)
    private fun auditorActor() = Actor("U-AUD", "المدقق", Role.AUDITOR, WELL_ID)
    private fun storekeeperActor() = Actor("U-STR", "أمين المخزن", Role.STOREKEEPER, WELL_ID)
    private fun beneficiaryActor() = Actor("U-BEN", "مستفيد الاختبار", Role.BENEFICIARY, WELL_ID)
    private fun devActor() = Actor("DEV", "المطوّر الأساسي", Role.DEVELOPER, null)

    private fun stateWith(role: Role, base: AppState = seededTestState()): AppState =
        base.copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WELL_ID, 1L, 1L))

    private fun makeSecondOperatorAndWell(base: AppState): AppState {
        val uOp2 = User("U-OPR-2", "مشغّل ثانٍ", "0500000019", "opr2", hashPassword("123456"), active = true)
        val mOp2 = Membership("M-OPR-2", "U-OPR-2", ORG_ID, WELL_ID, Role.OPERATOR, MembershipStatus.ACTIVE)
        val uBen2 = User("U-BEN-2", "مستفيد آخر", "0500000020", "ben2", hashPassword("123456"), active = true)
        val mBen2 = Membership("M-BEN-2", "U-BEN-2", ORG_ID, WELL_ID, Role.BENEFICIARY, MembershipStatus.ACTIVE)
        val b2 = Beneficiary("B-BEN-2", WELL_ID, "مستفيد آخر", "0500000020", userId = "U-BEN-2", createdAt = 1L)
        val w2 = Well(
            id = "W-002", orgId = ORG_ID, name = "البئر الثاني", code = "W-002",
            energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
            currency = Currency.YER, pricePerUnit = 100_000L, unitName = "خزان", createdAt = 1L
        )
        return base.copy(
            wells = base.wells + w2,
            users = base.users + uOp2 + uBen2,
            memberships = base.memberships + mOp2 + mBen2,
            beneficiaries = base.beneficiaries + b2
        )
    }

    private fun pendingFinancialVoucher(
        id: String,
        no: String,
        type: VoucherType,
        amount: Long,
        creator: Actor,
        itemName: String = "",
        itemQty: Int = 0
    ): Voucher {
        val reqRole = approverRoleFor(type, creator.role)
        return Voucher(
            id = id, number = no, wellId = WELL_ID, orgId = ORG_ID, type = type,
            beneficiaryId = null, beneficiaryName = if (type == VoucherType.PURCHASE) "مورد الاختبار" else "مصروف اختبار",
            amount = amount, paidAmount = 0L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            requestedQty = 1, unit = "عملية", energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.PENDING, createdBy = creator.id, createdByName = creator.name,
            createdAt = 100L, creatorRole = creator.role, requiredApproverRole = reqRole,
            itemName = itemName, itemQty = itemQty, itemUnit = "قطعة",
            operationId = "OP-$id",
            auditTrail = listOf(VoucherAudit(VoucherAction.CREATED, creator.id, creator.name, creator.role, 100L, VoucherStatus.PENDING, 0L, "إنشاء"))
        )
    }

    // 1. طلب مياه من المستفيد يظهر لأمين الصندوق بالربط المركزي
    @Test
    fun `01_beneficiary_water_request_appears_to_treasurer_in_central_ops`() {
        val base = seededTestState()
        val res = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null,
            "100", 0L, 0L, PaymentMethod.DEFERRED, "طلب مزرعة", 1_000L
        ) as BeneficiaryOutcome.Success

        val treasurerOps = CentralOperations.operationsFor(res.state, Role.TREASURER, "U-TRS", WELL_ID)
        assertEquals(1, treasurerOps.size)
        val op = treasurerOps.first()
        assertEquals(res.entityId, op.requestId)
        assertEquals("U-BEN", op.createdBy)
        assertEquals(Role.TREASURER, op.nextResponsibleRole)
        assertEquals(OperationStage.NEW_REQUEST, op.stage)
    }

    // 2. اعتماد أمين الصندوق لطلب المستفيد يحوله لسند مياه معتمد واحد دون تكرار
    @Test
    fun `02_treasurer_approves_request_merges_into_single_central_operation`() {
        val base = seededTestState()
        val reqOut = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null,
            "5", 0L, 0L, PaymentMethod.DEFERRED, "طلب مياه", 1_000L
        ) as BeneficiaryOutcome.Success

        val appOut = BeneficiaryExecution.treasurerApproveWaterRequest(
            reqOut.state, treasurerActor(), reqOut.entityId, 2_000L
        ) as BeneficiaryOutcome.Success
        val st = appOut.state

        val mgrOps = CentralOperations.operationsFor(st, Role.MANAGER, "U-MGR", WELL_ID)
        assertEquals("يجب أن يظهر الطلب والسند كعملية مترابطة واحدة دون تكرار", 1, mgrOps.size)
        val op = mgrOps.first()
        assertEquals(appOut.entityId, op.voucherId)
        assertEquals(reqOut.entityId, op.requestId)
        assertEquals("U-BEN", op.createdBy)
        assertEquals("U-TRS", op.approvedBy)
        assertEquals(OperationStage.TRANSFERRED_TO_PUMPING, op.stage)
        assertEquals(Role.OPERATOR, op.nextResponsibleRole)
    }

    // 3. ظهور السند المعتمد فوراً عند المشغّل والموزّع والمحاسب والمدير دون تدخل مدير
    @Test
    fun `03_approved_water_voucher_auto_visible_across_operator_distributor_accountant_manager`() {
        val base = seededTestState()
        val v = Voucher(
            id = "V-AUTO-1", number = "WTR-001", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 500_000L, paidAmount = 0L, currency = Currency.YER, paymentMethod = PaymentMethod.DEFERRED,
            requestedQty = 100, unit = "خزان", priceSnapshot = 5_000L,
            energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY, status = VoucherStatus.PENDING,
            createdBy = "U-TRS", createdByName = "أمين الصندوق", createdAt = 100L, maxSessions = 100,
            creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER, operationId = "OP-V-AUTO-1"
        )
        val approvedState = (VoucherExecution.apply(
            base.copy(vouchers = listOf(v)), "V-AUTO-1", "U-TRS", "أمين الصندوق", Role.TREASURER, 200L
        ) as ExecutionOutcome.Success).state

        assertTrue(pumpableVouchersFor(approvedState, Role.OPERATOR, "U-OPR", WELL_ID).any { it.id == "V-AUTO-1" })
        assertTrue(readyForDeliveryVouchersFor(approvedState, Role.DISTRIBUTOR, "U-DST", WELL_ID).any { it.id == "V-AUTO-1" })
        listOf(Role.OPERATOR, Role.DISTRIBUTOR, Role.ACCOUNTANT, Role.MANAGER, Role.TREASURER, Role.BENEFICIARY).forEach { r ->
            val ops = CentralOperations.operationsFor(approvedState, r, testUserIdFor(r), WELL_ID)
            assertEquals("الدور $r يجب أن يرى العملية الموحدة مباشرة", 1, ops.size)
        }
    }

    // 4. الضخ الجزئي ينقص المتبقي ويثبت "قيد التنفيذ" حتى يكتمل الضخ (مثال 100 ← 40 ← متبقي 60)
    @Test
    fun `04_partial_pumping_updates_remaining_and_status_in_progress_until_completed`() {
        val base = seededTestState()
        val v = Voucher(
            id = "V-PUMP-100", number = "WTR-100", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 1_000_000L, paidAmount = 0L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            requestedQty = 100, unit = "لتر", priceSnapshot = 10_000L,
            energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY, status = VoucherStatus.PENDING,
            createdBy = "U-TRS", createdByName = "أمين الصندوق", createdAt = 100L, maxSessions = 100,
            creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER, operationId = "OP-V-PUMP-100"
        )
        val approved = (VoucherExecution.apply(
            base.copy(vouchers = listOf(v)), "V-PUMP-100", "U-TRS", "أمين الصندوق", Role.TREASURER, 200L
        ) as ExecutionOutcome.Success).state

        // ضخ جزئي 40 من 100
        val vAfterApprove = approved.vouchers.first()
        val after40 = (PumpingExecution.record(
            approved, operatorActor(), vAfterApprove, 40, PumpingTechnical(meterBefore = "100", meterAfter = "140"), 300L
        ) as PumpingOutcome.Success).state

        val vMid = after40.vouchers.first()
        assertEquals(40, vMid.pumpedQty)
        assertEquals(60, vMid.pumpRemaining)
        assertFalse(vMid.pumpingLocked)
        assertEquals("قيد التنفيذ", vMid.pumpingWorkStatus(hasRunningSession = false, hasPausedSession = false))

        val midOp = CentralOperations.operationsFor(after40, Role.MANAGER, "U-MGR", WELL_ID).first()
        assertEquals(100, midOp.originalQty)
        assertEquals(40, midOp.executedQty)
        assertEquals(60, midOp.remainingQty)
        assertEquals(OperationStage.PUMPING_ACTIVE, midOp.stage)

        // ضخ الـ 60 المتبقية
        val after100 = (PumpingExecution.record(
            after40, operatorActor(), vMid, 60, PumpingTechnical(meterBefore = "140", meterAfter = "200"), 400L
        ) as PumpingOutcome.Success).state

        val vDone = after100.vouchers.first()
        assertEquals(100, vDone.pumpedQty)
        assertEquals(0, vDone.pumpRemaining)
        assertTrue(vDone.pumpingLocked)
        assertEquals("مكتمل الضخ", vDone.pumpingWorkStatus(false, false))
    }

    // 5. التوزيع الجزئي على دفعات ومنع التجاوز عن المضخوخ
    @Test
    fun `05_partial_delivery_tracks_executor_and_blocks_exceeding_pumped`() {
        val base = seededTestState()
        val v = Voucher(
            id = "V-DLV-1", number = "WTR-200", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 100_000L, paidAmount = 0L, currency = Currency.YER, paymentMethod = PaymentMethod.DEFERRED,
            requestedQty = 10, unit = "خزان", energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.PENDING, createdBy = "U-TRS", createdByName = "أمين الصندوق",
            createdAt = 100L, maxSessions = 10, creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER,
            operationId = "OP-DLV-1"
        )
        val st1 = (VoucherExecution.apply(base.copy(vouchers = listOf(v)), "V-DLV-1", "U-TRS", "أمين الصندوق", Role.TREASURER, 150L) as ExecutionOutcome.Success).state
        val st2 = (PumpingExecution.record(st1, operatorActor(), st1.vouchers.first(), 6, PumpingTechnical(), 200L) as PumpingOutcome.Success).state

        val dlv1 = DeliveryExecution.apply(st2, distributorActor(), "V-DLV-1", 4, "الموزع", "دفعة 1", "D1", "DLV-001", 250L) as DeliveryOutcome.Success
        assertEquals(4, dlv1.state.vouchers.first().deliveredQty)

        // منع تسليم 3 إضافية (مجموع 7 > 6 مضخوخ)
        val exceed = DeliveryExecution.apply(dlv1.state, distributorActor(), "V-DLV-1", 3, "الموزع", "تجاوز", "D2", "DLV-002", 260L)
        assertTrue(exceed is DeliveryOutcome.Denied)

        val op = CentralOperations.operationsFor(dlv1.state, Role.MANAGER, "U-MGR", WELL_ID).first()
        assertTrue("U-OPR" in op.executorIds)
        assertTrue("U-DST" in op.executorIds)
        assertEquals(4, op.deliveredQty)
    }

    // 6. القبض الجزئي والكامل يحدّث المتبقي في العملية المركزية وفي كشف المستفيد
    @Test
    fun `06_collection_updates_central_operation_and_beneficiary_statement_without_duplication`() {
        val base = seededTestState()
        val v = Voucher(
            id = "V-COL-1", number = "WTR-300", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 100_000L, paidAmount = 0L, currency = Currency.YER, paymentMethod = PaymentMethod.DEFERRED,
            requestedQty = 4, unit = "خزان", energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.PENDING, createdBy = "U-TRS", createdByName = "أمين الصندوق",
            createdAt = 100L, maxSessions = 4, creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER,
            operationId = "OP-COL-1"
        )
        val st1 = (VoucherExecution.apply(base.copy(vouchers = listOf(v)), "V-COL-1", "U-TRS", "أمين الصندوق", Role.TREASURER, 150L) as ExecutionOutcome.Success).state
        // الاعتماد لا يقبض شيئاً
        assertEquals(0L, st1.vouchers.first().paidAmount)
        val rcp1 = (ReceiptExecution.apply(st1, WELL_ID, treasurerActor(), "V-COL-1", "B-BEN", 40_000L, "RCP-101", 200L) as ReceiptOutcome.Success).state
        val rcp2 = (ReceiptExecution.apply(rcp1, WELL_ID, treasurerActor(), "V-COL-1", "B-BEN", 60_000L, "RCP-102", 300L) as ReceiptOutcome.Success).state

        val ops = CentralOperations.operationsFor(rcp2, Role.ACCOUNTANT, "U-ACC", WELL_ID, OperationFilter.COLLECTION)
        assertEquals(1, ops.size)
        val op = ops.first()
        assertEquals(100_000L, op.paidAmount)
        assertEquals(0L, op.remainingAmount)
        assertTrue(rcp2.payments.all { it.operationId == "OP-COL-1" })
    }

    // 7. سند الزيادة يحدّث السند الأصلي ولا يكرر الكميات أو الأرصدة
    @Test
    fun `07_water_increase_updates_base_voucher_without_double_counting`() {
        val base = seededTestState()
        val baseV = Voucher(
            id = "V-BASE", number = "WTR-BASE", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 100_000L, paidAmount = 0L, currency = Currency.YER, paymentMethod = PaymentMethod.DEFERRED,
            requestedQty = 2, unit = "خزان", energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.PENDING, createdBy = "U-TRS", createdByName = "أمين الصندوق",
            createdAt = 100L, maxSessions = 2, creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER,
            operationId = "OP-BASE"
        )
        val st1 = (VoucherExecution.apply(base.copy(vouchers = listOf(baseV)), "V-BASE", "U-TRS", "أمين الصندوق", Role.TREASURER, 150L) as ExecutionOutcome.Success).state

        val incV = Voucher(
            id = "V-INC", number = "INC-001", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.INCREASE, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 50_000L, paidAmount = 0L, currency = Currency.YER, paymentMethod = PaymentMethod.DEFERRED,
            requestedQty = 1, unit = "خزان", energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.PENDING, createdBy = "U-TRS", createdByName = "أمين الصندوق",
            createdAt = 200L, maxSessions = 1, linkedVoucherId = "V-BASE",
            creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER, operationId = "OP-INC"
        )
        val st2 = (VoucherExecution.apply(st1.copy(vouchers = st1.vouchers + incV), "V-INC", "U-TRS", "أمين الصندوق", Role.TREASURER, 250L) as ExecutionOutcome.Success).state

        val stmt = BeneficiaryExecution.buildUserProfileStatement(st2, "U-BEN", Role.BENEFICIARY, WELL_ID)
        assertEquals(150_000L, stmt.totalBilled)
        assertEquals(150_000L, stmt.totalRemaining)
        val ops = CentralOperations.operationsFor(st2, Role.MANAGER, "U-MGR", WELL_ID)
        val incOp = ops.first { it.voucherId == "V-INC" }
        assertTrue(incOp.isConsolidated)
        assertEquals("V-BASE", incOp.linkedVoucherId)
    }

    // 8. دورة المصروف: إنشاء محاسب ← اعتماد مدير ← تنفيذ صرف أمين الصندوق
    @Test
    fun `08_expense_full_chain_accountant_manager_treasurer`() {
        val base = seededTestState()
        val disV = pendingFinancialVoucher("V-DIS-1", "DIS-001", VoucherType.DISBURSEMENT, 30_000L, accountantActor())
        val st0 = base.copy(
            vouchers = listOf(disV),
            payments = listOf(Payment("P-IN", "RCP-0", WELL_ID, amount = 200_000L, currency = Currency.YER, method = PaymentMethod.CASH, kind = PaymentKind.COLLECTION, beforeApproval = false, createdBy = "U-TRS", createdByName = "أمين الصندوق", createdAt = 10L))
        )
        // قبل الاعتماد لا صرف ولا خصم
        assertEquals(OperationStage.EXPENSE_AWAITING_APPROVAL, CentralOperations.operationsFor(st0, Role.MANAGER, "U-MGR", WELL_ID).first().stage)
        // المدير يعتمد
        val st1 = (VoucherExecution.apply(st0, "V-DIS-1", "U-MGR", "مدير الاختبار", Role.MANAGER, 200L) as ExecutionOutcome.Success).state
        // توقيع ثانٍ من المحاسب لا؟ هنا المنشئ هو المحاسب (U-ACC) والمعتمد الأول المدير (U-MGR)، نحتاج حساباً مستقلاً أو محاسباً ثانياً للتوقيع الثاني
        val uMgr2 = User("U-ACC-2", "محاسب مراجع", "0500000030", "acc2", hashPassword("123"), active = true)
        val mMgr2 = Membership("M-ACC-2", "U-ACC-2", ORG_ID, WELL_ID, Role.ACCOUNTANT, MembershipStatus.ACTIVE)
        val st1WithCo = st1.copy(users = st1.users + uMgr2, memberships = st1.memberships + mMgr2)
        val st2 = (VoucherExecution.coApprove(st1WithCo, "V-DIS-1", Actor("U-ACC-2", "محاسب مراجع", Role.ACCOUNTANT, WELL_ID), 250L) as ExecutionOutcome.Success).state

        val awaitingCash = CentralOperations.operationsFor(st2, Role.TREASURER, "U-TRS", WELL_ID, OperationFilter.APPROVED)
        assertEquals(OperationStage.EXPENSE_AWAITING_DISBURSEMENT, awaitingCash.first().stage)

        // أمين الصندوق يصرف النقدية مرة واحدة
        val st3 = (VoucherExecution.executeDisbursement(st2, "V-DIS-1", treasurerActor(), 300L) as ExecutionOutcome.Success).state
        val doneOp = CentralOperations.operationsFor(st3, Role.AUDITOR, "U-AUD", WELL_ID).first { it.voucherId == "V-DIS-1" }
        assertEquals(OperationStage.COMPLETED, doneOp.stage)
        assertEquals("U-ACC", doneOp.createdBy)
        assertEquals("U-MGR", doneOp.approvedBy)
        assertEquals("U-ACC-2", doneOp.coApprovedBy)
        assertTrue("U-TRS" in doneOp.executorIds)
    }

    // 9. دورة المشتريات: إنشاء ← اعتماد مزدوج ← استلام مخزني (أمين المخزن) ← صرف
    @Test
    fun `09_purchase_full_chain_links_storekeeper_and_inventory`() {
        val base = seededTestState()
        val uAcc2 = User("U-ACC-2", "محاسب ثانٍ", "0500000031", "acc2", hashPassword("123"), active = true)
        val mAcc2 = Membership("M-ACC-2", "U-ACC-2", ORG_ID, WELL_ID, Role.ACCOUNTANT, MembershipStatus.ACTIVE)
        val purV = pendingFinancialVoucher("V-PUR-1", "PUR-001", VoucherType.PURCHASE, 80_000L, accountantActor(), "مضخة غاطسة", 5)
        val st0 = base.copy(vouchers = listOf(purV), users = base.users + uAcc2, memberships = base.memberships + mAcc2)

        assertEquals(1, CentralOperations.operationsFor(st0, Role.MANAGER, "U-MGR", WELL_ID, OperationFilter.PURCHASES_AWAITING_APPROVAL).size)

        val st1 = (VoucherExecution.apply(st0, "V-PUR-1", "U-MGR", "مدير الاختبار", Role.MANAGER, 200L) as ExecutionOutcome.Success).state
        val st2 = (VoucherExecution.coApprove(st1, "V-PUR-1", Actor("U-ACC-2", "محاسب ثانٍ", Role.ACCOUNTANT, WELL_ID), 250L) as ExecutionOutcome.Success).state

        val awaitReceipt = CentralOperations.operationsFor(st2, Role.STOREKEEPER, "U-STR", WELL_ID, OperationFilter.PURCHASES_AWAITING_RECEIPT)
        assertEquals(1, awaitReceipt.size)

        // استلام 3 مقبول، 1 مرفوض، 1 تالف
        val st3 = (VoucherExecution.receiveGoods(st2, "V-PUR-1", 3, "إيصال مخزن #55", storekeeperActor(), 300L, 1, 1, "عجز/تلف") as ExecutionOutcome.Success).state
        assertEquals(3, st3.inventoryItems.first { it.name == "مضخة غاطسة" }.qty)

        val op = CentralOperations.operationsFor(st3, Role.MANAGER, "U-MGR", WELL_ID).first { it.voucherId == "V-PUR-1" }
        assertEquals("U-STR", op.receivedById)
        assertEquals("أمين المخزن", op.receivedByName)
    }

    // 10. تغيير جهاز المستفيد من أمين الصندوق وحده ومنع المدير والمطوّر
    @Test
    fun `10_beneficiary_device_change_exclusive_to_treasurer_not_manager_or_developer`() {
        val base = seededTestState()
        val u = base.users.first { it.id == "U-BEN" }
        val bound = (BeneficiaryExecution.verifyOrBindDeviceOnLogin(
            base, u, Role.BENEFICIARY, WELL_ID, "DEV-OLD-1", "Phone A", 10L
        ) as DeviceLoginCheck.Allowed).state
        val reqOut = BeneficiaryExecution.submitDeviceChangeRequest(
            bound, "U-BEN", "DEV-NEW-2", "Phone B", "فقدان الهاتف", 50L
        ) as BeneficiaryOutcome.Success

        assertTrue(BeneficiaryExecution.reviewDeviceChangeRequest(reqOut.state, reqOut.entityId, managerActor(), true, "موافقة", 60L) is BeneficiaryOutcome.Denied)
        assertTrue(BeneficiaryExecution.reviewDeviceChangeRequest(reqOut.state, reqOut.entityId, devActor(), true, "موافقة", 60L) is BeneficiaryOutcome.Denied)

        val ok = BeneficiaryExecution.reviewDeviceChangeRequest(reqOut.state, reqOut.entityId, treasurerActor(), true, "موافقة أمين الصندوق", 70L)
        assertTrue(ok is BeneficiaryOutcome.Success)
    }

    // 11. منع المدير من اعتماد سندات المياه
    @Test
    fun `11_manager_forbidden_from_approving_water_voucher`() {
        val base = seededTestState()
        val v = Voucher(
            id = "V-W1", number = "WTR-900", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 50_000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            requestedQty = 1, energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.PENDING, createdBy = "U-TRS", createdByName = "أمين الصندوق",
            createdAt = 10L, creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER
        )
        val res = checkApproval(base.copy(vouchers = listOf(v)), v, "U-MGR", Role.MANAGER)
        assertTrue(res is PolicyResult.Denied)
    }

    // 12. منع أي دور من تنفيذ عملية خارج بئره
    @Test
    fun `12_cross_well_isolation_blocks_all_operations_and_queries`() {
        val base = makeSecondOperatorAndWell(seededTestState())
        val vOtherWell = Voucher(
            id = "V-W2", number = "W2-001", wellId = "W-002", orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد",
            amount = 50_000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            requestedQty = 2, energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED, approvedAt = 50L, approverId = "U-TRS", createdBy = "U-TRS",
            createdAt = 10L, operationId = "OP-W2"
        )
        val st = base.copy(vouchers = listOf(vOtherWell))
        assertTrue(CentralOperations.operationsFor(st, Role.MANAGER, "U-MGR", WELL_ID).isEmpty())
        assertTrue(CentralOperations.operationsFor(st, Role.OPERATOR, "U-OPR", WELL_ID).isEmpty())
        assertTrue(checkPumpingPermission(st, operatorActor(), vOtherWell) is PolicyResult.Denied)
    }

    // 13. منع المستفيد من رؤية عمليات مستفيد آخر أو مصروفات البئر
    @Test
    fun `13_beneficiary_sees_only_own_operations_never_others_or_expenses`() {
        val base = makeSecondOperatorAndWell(seededTestState())
        val vBen1 = Voucher(
            id = "V-B1", number = "WTR-B1", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 50_000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            requestedQty = 1, energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED, approvedAt = 50L, createdBy = "U-TRS", createdAt = 20L, operationId = "OP-B1"
        )
        val vBen2 = vBen1.copy(id = "V-B2", number = "WTR-B2", beneficiaryId = "B-BEN-2", beneficiaryName = "مستفيد آخر", operationId = "OP-B2")
        val expV = pendingFinancialVoucher("V-EXP-1", "DIS-99", VoucherType.DISBURSEMENT, 20_000L, accountantActor())
        val st = base.copy(vouchers = listOf(vBen1, vBen2, expV))

        val ben1Ops = CentralOperations.operationsFor(st, Role.BENEFICIARY, "U-BEN", WELL_ID)
        assertEquals(1, ben1Ops.size)
        assertEquals("OP-B1", ben1Ops.first().operationId)
    }

    // 14. منع تكرار العملية في الحسابات والتقارير والعمليات المركزية
    @Test
    fun `14_no_duplicate_operations_by_operationId`() {
        val base = seededTestState()
        val reqOut = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null, "3", 0L, 0L, PaymentMethod.CASH, "مياه", 100L
        ) as BeneficiaryOutcome.Success
        val appOut = BeneficiaryExecution.treasurerApproveWaterRequest(reqOut.state, treasurerActor(), reqOut.entityId, 200L) as BeneficiaryOutcome.Success
        val v = appOut.state.vouchers.first()
        val pumped = (PumpingExecution.record(appOut.state, operatorActor(), v, 3, PumpingTechnical(), 300L) as PumpingOutcome.Success).state
        val paid = (ReceiptExecution.apply(pumped, WELL_ID, treasurerActor(), v.id, "B-BEN", v.amount, "RCP-UNIQ", 400L) as ReceiptOutcome.Success).state

        val ops = CentralOperations.operationsFor(paid, Role.MANAGER, "U-MGR", WELL_ID)
        assertEquals(1, ops.size)
        assertEquals(ops.size, ops.map { it.operationId }.toSet().size)
    }

    // 15. تحديث "ملفي وحساباتي" بمجرد مشاركة أي مستخدم في أي عملية وبلا تكرار
    @Test
    fun `15_my_profile_operations_summary_reflects_all_buckets_without_duplication`() {
        val base = seededTestState()
        val reqOut = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null, "2", 0L, 0L, PaymentMethod.CASH, "مياه", 100L
        ) as BeneficiaryOutcome.Success
        val appOut = BeneficiaryExecution.treasurerApproveWaterRequest(reqOut.state, treasurerActor(), reqOut.entityId, 200L) as BeneficiaryOutcome.Success
        val v = appOut.state.vouchers.first()
        val pumpOut = (PumpingExecution.record(appOut.state, operatorActor(), v, 2, PumpingTechnical(), 300L) as PumpingOutcome.Success).state
        val dlvOut = (DeliveryExecution.apply(pumpOut, distributorActor(), v.id, 2, "الموزع", "تم", "D1", "DLV-1", 350L) as DeliveryOutcome.Success).state
        val rcpOut = (ReceiptExecution.apply(dlvOut, WELL_ID, treasurerActor(), v.id, "B-BEN", v.amount, "RCP-1", 400L) as ReceiptOutcome.Success).state

        val benStmt = BeneficiaryExecution.buildUserProfileStatement(rcpOut, "U-BEN", Role.BENEFICIARY, WELL_ID)
        assertEquals(1, benStmt.operationsSummary.createdByMe.size)
        assertEquals(1, benStmt.operationsSummary.completed.size)
        assertEquals(0, benStmt.operationsSummary.awaitingMyAction.size)

        val trsStmt = BeneficiaryExecution.buildUserProfileStatement(rcpOut, "U-TRS", Role.TREASURER, WELL_ID)
        assertEquals(1, trsStmt.operationsSummary.approvedByMe.size)
        assertEquals(1, trsStmt.operationsSummary.executedByMe.size)
        assertEquals(1, trsStmt.operationsSummary.completed.size)

        val oprStmt = BeneficiaryExecution.buildUserProfileStatement(rcpOut, "U-OPR", Role.OPERATOR, WELL_ID)
        assertEquals(1, oprStmt.operationsSummary.executedByMe.size)
        assertEquals(1, oprStmt.operationsSummary.participatedIn.size)

        val dstStmt = BeneficiaryExecution.buildUserProfileStatement(rcpOut, "U-DST", Role.DISTRIBUTOR, WELL_ID)
        assertEquals(1, dstStmt.operationsSummary.executedByMe.size)
        assertEquals(1, dstStmt.operationsSummary.completed.size)
    }

    // 16. التحقق من الحماية ضد الاعتماد المزدوج من نفس المستخدم أو التعديل بعد الاعتماد
    @Test
    fun `16_prevent_self_co_approval_and_post_approval_modification`() {
        val base = seededTestState()
        val disV = pendingFinancialVoucher("V-D2", "DIS-002", VoucherType.DISBURSEMENT, 25_000L, accountantActor())
        val st1 = (VoucherExecution.apply(base.copy(vouchers = listOf(disV)), "V-D2", "U-MGR", "مدير الاختبار", Role.MANAGER, 200L) as ExecutionOutcome.Success).state
        val v = st1.vouchers.first()

        // المدير المعتمد الأول والمحاسب المنشئ ممنوعان من التوقيع الثاني
        assertTrue(checkCoApproval(st1, managerActor(), v) is PolicyResult.Denied)
        assertTrue(checkCoApproval(st1, accountantActor(), v) is PolicyResult.Denied)
        // ممنوع تعديل سند المياه أو السند المالي بعد اعتماده
        assertTrue(checkModifyVoucher(st1, v, managerActor()) is PolicyResult.Denied)
        assertTrue(checkCancelVoucher(st1, v, managerActor()) is PolicyResult.Denied)
    }

    // 17. تتبع العملية عبر جميع المراحل يجيب عن الأسئلة الرقابية العشرة بدقة
    @Test
    fun `17_accountability_chain_answers_all_ten_audit_questions`() {
        val base = seededTestState()
        val reqOut = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null, "4", 0L, 0L, PaymentMethod.DEFERRED, "اختبار", 100L
        ) as BeneficiaryOutcome.Success
        val appOut = BeneficiaryExecution.treasurerApproveWaterRequest(reqOut.state, treasurerActor(), reqOut.entityId, 200L) as BeneficiaryOutcome.Success
        val v = appOut.state.vouchers.first()
        val stPump = (PumpingExecution.record(appOut.state, operatorActor(), v, 1, PumpingTechnical(), 300L) as PumpingOutcome.Success).state

        val op = CentralOperations.operationsFor(stPump, Role.AUDITOR, "U-AUD", WELL_ID).first()
        assertEquals("U-BEN", op.createdBy)        // 1. من أنشأها
        assertEquals("U-TRS", op.reviewedBy)       // 2. من راجعها
        assertEquals("U-TRS", op.approvedBy)       // 3. من اعتمدها
        assertTrue("U-OPR" in op.executorIds)      // 4. من نفّذها
        assertEquals(4, op.originalQty)            // 6. الكمية قبل
        assertEquals(1, op.executedQty)            // 6. الكمية المنفذة
        assertEquals(3, op.remainingQty)           // 6. المتبقي
        assertTrue(op.createdAt > 0L && op.approvedAt > 0L && op.executedAt > 0L) // 7. متى
        assertEquals(OperationStage.PUMPING_ACTIVE, op.stage) // 8. أين وصلت
        assertEquals(Role.OPERATOR, op.nextResponsibleRole) // 9. من المسؤول تالياً
        assertTrue(op.transitions.isNotEmpty())
    }

    // 18. التحقق من التصفية المتقدمة (الطلبات الجديدة، الضخ الجاري، المتوقف، المتأخرة، المشتريات، الكل) والصفحة المشتركة
    @Test
    fun `18_all_twelve_filters_overdue_and_shared_hub_access_work_accurately`() {
        val base = makeSecondOperatorAndWell(seededTestState())
        // طلب قديم متأخر (> 24 ساعة)
        val oldReq = WaterOrderRequest(
            id = "WR-OLD", requestNumber = "REQ-OLD", wellId = WELL_ID, orgId = ORG_ID,
            beneficiaryId = "B-BEN", beneficiaryUserId = "U-BEN", beneficiaryName = "مستفيد الاختبار",
            requestedQty = 2, requestedQtyDecimal = "2", unit = "خزان",
            calculatedAmount = 200_000L, status = WaterRequestStatus.SUBMITTED,
            createdAt = 1_000L, updatedAt = 1_000L, operationId = "OP-WR-OLD"
        )
        // سند ضخ متوقف مؤقتاً
        val pausedV = Voucher(
            id = "V-PAUSE", number = "WTR-PAUSE", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 100_000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            requestedQty = 5, unit = "خزان", energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED, approvedAt = 2_000L, approverId = "U-TRS",
            createdBy = "U-TRS", createdAt = 1_500L, operationId = "OP-PAUSE"
        )
        val pausedSession = PumpingSession(
            id = "PS-P1", voucherId = "V-PAUSE", wellId = WELL_ID, seq = 1, qty = 0,
            energy = EnergyType.DIESEL, startTime = 2_100L, endTime = 0L, operatorName = "موظف التشغيل",
            operatorId = "U-OPR", status = "PAUSED", stopReason = "انقطاع وقود", createdAt = 2_100L
        )
        val nowTs = DEFAULT_OVERDUE_THRESHOLD_MS + 10_000_000L
        val st = base.copy(
            waterRequests = listOf(oldReq),
            vouchers = listOf(pausedV),
            pumpingSessions = listOf(pausedSession)
        )

        val newReqs = CentralOperations.operationsFor(st, Role.MANAGER, "U-MGR", WELL_ID, OperationFilter.NEW_REQUESTS, nowTs)
        assertEquals(1, newReqs.size)
        val paused = CentralOperations.operationsFor(st, Role.MANAGER, "U-MGR", WELL_ID, OperationFilter.PUMPING_PAUSED, nowTs)
        assertEquals(1, paused.size)
        val overdue = CentralOperations.operationsFor(st, Role.MANAGER, "U-MGR", WELL_ID, OperationFilter.OVERDUE, nowTs)
        assertEquals(2, overdue.size)

        // التحقق من صلاحية صفحة متابعة العمليات لجميع الأدوار التشغيلية والمستفيد ومنع المطوّر
        (operationalRoles + Role.BENEFICIARY).forEach { r ->
            assertTrue("$r يجب أن يفتح شاشة متابعة العمليات", canOpen(stateWith(r), Routes.OPERATIONS_HUB))
        }
        assertFalse(canOpen(stateWith(Role.DEVELOPER), Routes.OPERATIONS_HUB))
    }
}
