package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/** المرحلة الرابعة — صلاحيات المحصّل / أمين الصندوق. */
class TreasurerPhase4Test {

    private val MGR = "U-MGR"; private val ACC = "U-ACC"; private val TRS = "U-TRS"
    private val OPR = "U-OPR"; private val WID = WELL_ID
    private fun base() = seededTestState()
    private fun stateFor(role: Role): AppState =
        base().copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WID))
    private fun actor(id: String, role: Role) = Actor(id, id, role, WID)

    private fun doc(id: String, type: VoucherType, creatorId: String, creatorRole: Role,
                    status: VoucherStatus = VoucherStatus.PENDING,
                    coApproverId: String? = null, amount: Long = 100000L): Voucher = Voucher(
        id = id, number = "$id-N", wellId = WID, orgId = ORG_ID, type = type,
        beneficiaryId = "B1", beneficiaryName = "مستفيد", amount = amount,
        currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
        energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY, status = status,
        createdBy = creatorId, createdByName = creatorId, createdAt = 1000L,
        creatorRole = creatorRole, requiredApproverRole = approverRoleFor(type, creatorRole),
        coApproverId = coApproverId, itemQty = 5, itemUnit = "لتر", itemName = "ديزل"
    )

    // ---------- 1) إنشاء سند المياه: حصري للمحصّل ----------

    @Test fun treasurerAloneCanCreateWaterVoucher() {
        val s = base()
        assertTrue(checkCreateVoucher(s, TRS, Role.TREASURER, WID, VoucherType.WATER) is PolicyResult.Allowed)
        listOf(Role.MANAGER, Role.ACCOUNTANT, Role.OPERATOR, Role.DISTRIBUTOR, Role.AUDITOR, Role.DEVELOPER).forEach { r ->
            assertFalse("$r لا ينشئ سند المياه", canCreateVoucher(r, VoucherType.WATER))
            assertFalse(CentralPermissions.buttonAllowed(stateFor(r), "إنشاء سند مياه"))
        }
        assertTrue(CentralPermissions.buttonAllowed(stateFor(Role.TREASURER), "إنشاء سند مياه"))
        assertTrue(CentralPermissions.buttonAllowed(stateFor(Role.TREASURER), "حفظ واعتماد السند"))
        assertTrue(allowed(Role.TREASURER, Res.WATER_VOUCHER, Cap.CREATE))
        assertTrue(allowed(Role.TREASURER, Res.WATER_VOUCHER, Cap.APPROVE))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.CREATE))
    }

    @Test fun creationCreatesNoReceiptNoPumpingNoBoxChange() {
        val v = doc("W1", VoucherType.WATER, TRS, Role.TREASURER)
        assertTrue("إنشاء السند لا يُنشئ أي حركة مالية", paymentsOnVoucherCreation(v).isEmpty())
        val s = base().copy(vouchers = listOf(v))
        assertTrue(s.payments.isEmpty())
        assertEquals(0L, boxBalanceOf(s, WID))
        assertEquals(VoucherStatus.PENDING, v.status)
        assertNotNull(v.number); assertNotNull(v.createdBy)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), v) is PolicyResult.Denied)
        // بعد الاعتماد يصبح متاحاً للمشغّل المفتوح أو المعيّن، وممنوعاً عن مشغّل آخر
        val approved = v.copy(status = VoucherStatus.APPROVED)
        assertTrue(checkPumpingPermission(s.copy(vouchers = listOf(approved)), actor(OPR, Role.OPERATOR), approved) is PolicyResult.Allowed)
        val assignedOther = approved.copy(assignedOperatorId = "U-OPR2")
        assertTrue(checkPumpingPermission(s.copy(vouchers = listOf(assignedOther)), actor(OPR, Role.OPERATOR), assignedOther) is PolicyResult.Denied)
        val assigned = approved.copy(assignedOperatorId = OPR)
        assertTrue(checkPumpingPermission(s.copy(vouchers = listOf(assigned)), actor(OPR, Role.OPERATOR), assigned) is PolicyResult.Allowed)
    }

    // ---------- 2) سند القبض: جزئي / كامل / منع التكرار ----------

    @Test fun partialAndFullReceiptUpdateDebtAndBox() {
        val v = doc("W2", VoucherType.WATER, TRS, Role.TREASURER, VoucherStatus.APPROVED)
        var s = base().copy(vouchers = listOf(v))
        val a = actor(TRS, Role.TREASURER)
        val partial = ReceiptExecution.apply(s, WID, a, "W2", "B1", 30000L, "RCP-1", 2000L)
        assertTrue(partial is ReceiptOutcome.Success)
        s = (partial as ReceiptOutcome.Success).state
        assertEquals(30000L, s.vouchers.first().paidAmount)
        assertEquals(70000L, s.vouchers.first().remaining)
        assertEquals(30000L, boxBalanceOf(s, WID))
        assertEquals(1, s.payments.size)
        assertEquals(PaymentKind.COLLECTION, s.payments.first().kind)
        assertEquals("RCP-1", s.payments.first().receiptNo)

        val full = ReceiptExecution.apply(s, WID, a, "W2", "B1", 70000L, "RCP-2", 3000L)
        assertTrue(full is ReceiptOutcome.Success)
        s = (full as ReceiptOutcome.Success).state
        assertEquals(100000L, s.vouchers.first().paidAmount)
        assertEquals(0L, s.vouchers.first().remaining)
        assertEquals(100000L, boxBalanceOf(s, WID))
        assertEquals(2, s.payments.size)
        assertTrue(s.vouchers.first().auditTrail.any { it.action == VoucherAction.COLLECTED })
    }

    @Test fun duplicateAndInvalidReceiptsAreRejected() {
        val v = doc("W3", VoucherType.WATER, TRS, Role.TREASURER, VoucherStatus.APPROVED)
        val s = base().copy(vouchers = listOf(v))
        val a = actor(TRS, Role.TREASURER)
        assertTrue(ReceiptExecution.apply(s, WID, a, "W3", "B1", 0L, "R0", 1L) is ReceiptOutcome.Denied)
        assertTrue(ReceiptExecution.apply(s, WID, a, "W3", "B1", 50000L, "", 1L) is ReceiptOutcome.Denied)
        assertTrue(ReceiptExecution.apply(s, WID, a, "W3", "B1", 150000L, "R1", 1L) is ReceiptOutcome.Denied)
        val pending = base().copy(vouchers = listOf(v.copy(status = VoucherStatus.PENDING)))
        assertTrue(ReceiptExecution.apply(pending, WID, a, "W3", "B1", 1000L, "R2", 1L) is ReceiptOutcome.Denied)
        val first = ReceiptExecution.apply(s, WID, a, "W3", "B1", 50000L, "RCP-DUP", 1L)
        assertTrue(first is ReceiptOutcome.Success)
        val again = ReceiptExecution.apply((first as ReceiptOutcome.Success).state, WID, a, "W3", "B1", 50000L, "RCP-DUP", 2L)
        assertTrue(again is ReceiptOutcome.Denied)
        assertTrue(((again as ReceiptOutcome.Denied).reason).contains("مسبقاً"))
        assertEquals(1, first.state.payments.size)
    }


    @Test fun oneBeneficiaryReceiptAllocatesAcrossOldestOutstandingVouchersAtomically() {
        val first = doc("DEBT-1", VoucherType.WATER, TRS, Role.TREASURER,
            VoucherStatus.APPROVED, amount = 100000L).copy(createdAt = 100L, beneficiaryId = "B-BEN")
        val second = doc("DEBT-2", VoucherType.WATER, TRS, Role.TREASURER,
            VoucherStatus.APPROVED, amount = 80000L).copy(createdAt = 200L, beneficiaryId = "B-BEN")
        val s = base().copy(vouchers = listOf(first, second))
        val result = ReceiptExecution.applyAcrossBeneficiary(
            s, WID, actor(TRS, Role.TREASURER), "B-BEN", 150000L, "COL-150", 300L
        )
        assertTrue(result is ReceiptOutcome.Success)
        val next = (result as ReceiptOutcome.Success).state
        assertEquals(100000L, next.vouchers.first { it.id == first.id }.paidAmount)
        assertEquals(50000L, next.vouchers.first { it.id == second.id }.paidAmount)
        assertEquals(30000L, next.vouchers.first { it.id == second.id }.remaining)
        assertEquals(1, next.payments.size)
        assertEquals(150000L, next.payments.single().amount)
        assertEquals("B-BEN", next.payments.single().beneficiaryId)
        assertTrue(next.payments.single().note.contains(first.number))
        assertTrue(next.payments.single().note.contains(second.number))
        assertEquals(150000L, boxBalanceOf(next, WID))
        assertTrue(next.executedTransactionIds.contains(ReceiptExecution.receiptKey("COL-150")))
    }

    @Test fun beneficiaryCollectionRejectsOverpaymentAndDuplicateReceipt() {
        val first = doc("DEBT-3", VoucherType.WATER, TRS, Role.TREASURER,
            VoucherStatus.APPROVED, amount = 40000L).copy(beneficiaryId = "B-BEN")
        val s = base().copy(vouchers = listOf(first))
        val a = actor(TRS, Role.TREASURER)
        assertTrue(ReceiptExecution.applyAcrossBeneficiary(
            s, WID, a, "B-BEN", 50000L, "COL-OVER", 1L
        ) is ReceiptOutcome.Denied)
        val accepted = ReceiptExecution.applyAcrossBeneficiary(
            s, WID, a, "B-BEN", 20000L, "COL-ONCE", 2L
        )
        assertTrue(accepted is ReceiptOutcome.Success)
        val duplicate = ReceiptExecution.applyAcrossBeneficiary(
            (accepted as ReceiptOutcome.Success).state, WID, a, "B-BEN", 10000L, "COL-ONCE", 3L
        )
        assertTrue(duplicate is ReceiptOutcome.Denied)
        assertEquals(1, accepted.state.payments.size)
        assertEquals(20000L, accepted.state.vouchers.single().paidAmount)
    }

    // ---------- 3) سند الصرف: بعد الموافقات ومرة واحدة ----------

    @Test fun disbursementOnlyAfterBothSignaturesAndOnce() {
        val s = base()
        val pending = doc("D1", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), pending) is PolicyResult.Denied)
        val approved = pending.copy(status = VoucherStatus.APPROVED, approverId = MGR,
            approverName = "مدير", approverRole = Role.MANAGER)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), approved) is PolicyResult.Denied)
        val dual = approved.copy(coApproverId = "U-ACC2", coApproverName = "محاسب ثان")
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), dual) is PolicyResult.Allowed)
        assertTrue(checkDisbursementExecution(s, actor(MGR, Role.MANAGER), dual) is PolicyResult.Denied)
        val out = VoucherExecution.executeDisbursement(s.copy(vouchers = listOf(dual)), "D1",
            actor(TRS, Role.TREASURER), 4000L)
        assertTrue(out is ExecutionOutcome.Success)
        val next = (out as ExecutionOutcome.Success).state
        assertEquals(1, next.payments.size)
        assertEquals(-100000L, boxBalanceOf(next, WID))
        assertTrue(VoucherExecution.executeDisbursement(next, "D1", actor(TRS, Role.TREASURER), 5000L)
            is ExecutionOutcome.Denied)
    }

    @Test fun treasurerCannotCreateFreeDisbursement() {
        assertFalse(allowed(Role.TREASURER, Res.EXPENSE, Cap.CREATE))
        assertTrue(checkCreateVoucher(base(), TRS, Role.TREASURER, WID, VoucherType.DISBURSEMENT) is PolicyResult.Denied)
        assertFalse(CentralPermissions.buttonAllowed(stateFor(Role.TREASURER), "إنشاء أمر صرف"))
    }

    // ---------- 4) الإيداع البنكي بعد حدوثه فعلياً ----------

    @Test fun bankDepositOnlyAfterActualOccurrenceAndByTreasurer() {
        val order = SupplyOrder("SO1", WID, "SUP-1", 80000L, Currency.YER, "إيداع تحصيل",
            ACC, "محاسب", 1000L, "APPROVED", approvedBy = "U-MGR", approvedByName = "مدير", approvedAt = 1001L)
        val s = base().copy(supplyOrders = listOf(order))
        val t = actor(TRS, Role.TREASURER)
        assertTrue(checkBankDeposit(s, t, order, "", "صورة", 80000L) is PolicyResult.Denied)
        assertTrue(checkBankDeposit(s, t, order, "BN-1", "", 80000L) is PolicyResult.Denied)
        assertTrue(checkBankDeposit(s, t, order, "BN-1", "صورة", 70000L) is PolicyResult.Denied)
        assertTrue(checkBankDeposit(s, actor(ACC, Role.ACCOUNTANT), order, "BN-1", "صورة", 80000L) is PolicyResult.Denied)
        assertTrue(checkBankDeposit(s, t, order, "BN-1", "صورة", 80000L) is PolicyResult.Allowed)
        val executed = s.copy(supplyOrders = listOf(order.copy(status = "EXECUTED")))
        assertTrue(checkBankDeposit(executed, t, executed.supplyOrders.first(), "BN-1", "صورة", 80000L) is PolicyResult.Denied)
        assertFalse(allowed(Role.ACCOUNTANT, Res.DEPOSIT, Cap.DEPOSIT))
        assertTrue(allowed(Role.TREASURER, Res.DEPOSIT, Cap.DEPOSIT))
    }

    // ---------- 5) العهدة النقدية ----------

    @Test fun pettyCashCeilingAndDocumentedExpenses() {
        val fund = PettyCashFund("PC1", WID, 100000L, 100000L, 60000L, "ACTIVE",
            Approval(MGR, "مدير", 1L), Approval(ACC, "محاسب", 2L), TRS, "محصّل", 1L)
        val s = base().copy(pettyCashFunds = listOf(fund))
        val t = actor(TRS, Role.TREASURER)
        assertTrue(checkPettyCashExpense(s, t, fund, 150000L, "مصروف", "مرفق") is PolicyResult.Denied)
        assertTrue(checkPettyCashExpense(s, t, fund, 70000L, "مصروف", "مرفق") is PolicyResult.Denied)
        assertTrue(checkPettyCashExpense(s, t, fund, 10000L, "مصروف", "") is PolicyResult.Denied)
        val inactive = s.copy(pettyCashFunds = listOf(fund.copy(status = "PENDING")))
        assertTrue(checkPettyCashExpense(inactive, t, inactive.pettyCashFunds.first(), 10000L, "مصروف", "مرفق") is PolicyResult.Denied)
        assertTrue(checkPettyCashExpense(s, t, fund, 10000L, "مصروف", "مرفق") is PolicyResult.Allowed)
        assertTrue(checkPettyCashSettlement(s, t, fund, 50000L) is PolicyResult.Denied) // 60k+50k > 100k
        assertTrue(checkPettyCashSettlement(s, t, fund, 30000L) is PolicyResult.Allowed)
    }

    // ---------- 6) الواجهات والأزرار وقراءة العدادات ----------

    @Test fun treasurerScreensAndButtons() {
        val s = stateFor(Role.TREASURER)
        val menu = allScreens.filter { it.showInDrawer && canOpen(s, it.route) }.map { it.route }
        listOf(Routes.DASHBOARD, Routes.VOUCHERS, Routes.FINANCE, Routes.DELIVERY,
            Routes.NOTIFICATIONS, Routes.SETTINGS).forEach { assertTrue(it in menu) }
        assertFalse(Routes.DEVELOPER in menu)
        listOf("إنشاء سند مياه", "تسجيل قبض", "عرض أمر التوريد", "تسجيل الإيداع الفعلي",
            "تأكيد المبلغ المودع", "عرض حالة المطابقة", "إنشاء عهدة نقدية",
            "تسجيل مصروف عهدة", "تسوية العهدة", "تسجيل قراءة العداد").forEach {
            assertTrue("زر بلا صلاحية: $it", CentralPermissions.buttonPermissions.containsKey(it))
            assertTrue("المحصّل لا يملك $it", CentralPermissions.buttonAllowed(s, it))
        }
        assertFalse(CentralPermissions.buttonAllowed(s, "إنشاء أمر توريد"))
        assertFalse(CentralPermissions.buttonAllowed(s, "اعتماد العهدة"))
    }

    @Test fun meterReadingOnlyForAssignedCollector() {
        val s = base()
        val v = doc("W4", VoucherType.WATER, TRS, Role.TREASURER, VoucherStatus.APPROVED)
        assertTrue(checkMeterReading(s, actor(TRS, Role.TREASURER), v) is PolicyResult.Denied)
        val assigned = v.copy(assignedCollectorId = TRS)
        assertTrue(checkMeterReading(s, actor(TRS, Role.TREASURER), assigned) is PolicyResult.Allowed)
        assertTrue(checkMeterReading(s, actor(OPR, Role.OPERATOR), assigned) is PolicyResult.Denied)
    }

    @Test fun dailyCollectionReportUsesRealReceiptsOnly() {
        val v = doc("W5", VoucherType.WATER, TRS, Role.TREASURER, VoucherStatus.APPROVED)
        val out = ReceiptExecution.apply(base().copy(vouchers = listOf(v)), WID,
            actor(TRS, Role.TREASURER), "W5", "B1", 25000L, "RCP-D", 1000L)
        assertTrue(out is ReceiptOutcome.Success)
        val s = (out as ReceiptOutcome.Success).state
        val d = FinancialReports.build(s, WID, StatementType.DAILY_REVENUE, todayOnly(1000L))
        assertEquals(25000L, d.totalIncome)
        assertEquals(1, d.lines.size)
        assertEquals(0L, FinancialReports.build(base(), WID, StatementType.DAILY_REVENUE, todayOnly(1000L)).totalIncome)
    }
}
