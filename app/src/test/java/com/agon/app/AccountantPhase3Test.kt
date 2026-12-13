package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/** المرحلة الثالثة — صلاحيات المحاسب / المسؤول المالي. */
class AccountantPhase3Test {

    private val MGR = "U-MGR"; private val ACC = "U-ACC"; private val TRS = "U-TRS"
    private val OPR = "U-OPR"; private val WID = WELL_ID
    private fun base() = seededTestState()
    private fun stateFor(role: Role): AppState =
        base().copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WID))
    private fun actor(id: String, role: Role) = Actor(id, id, role, WID)

    private fun doc(id: String, type: VoucherType, creatorId: String, creatorRole: Role,
                    status: VoucherStatus = VoucherStatus.PENDING,
                    coApproverId: String? = null): Voucher = Voucher(
        id = id, number = "$id-N", wellId = WID, orgId = ORG_ID, type = type,
        beneficiaryId = null, beneficiaryName = "طرف", amount = 50000L,
        currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
        energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY, status = status,
        createdBy = creatorId, createdByName = creatorId, createdAt = 1000L,
        creatorRole = creatorRole, requiredApproverRole = approverRoleFor(type, creatorRole),
        coApproverId = coApproverId, itemQty = 5, itemUnit = "لتر", itemName = "ديزل"
    )

    // ---------- 1) الواجهات والحدود ----------

    @Test fun accountantScreensAndOnlyThem() {
        val s = stateFor(Role.ACCOUNTANT)
        val menu = allScreens.filter { it.showInDrawer && canOpen(s, it.route) }.map { it.route }
        listOf(Routes.DASHBOARD, Routes.FINANCE, Routes.VOUCHERS, Routes.AUDIT,
            Routes.NOTIFICATIONS, Routes.ASSISTANT, Routes.SETTINGS).forEach { assertTrue(it in menu) }
        listOf(Routes.BENEFICIARIES, Routes.PUMPING, Routes.EMPLOYEES, Routes.INVITES,
            Routes.BENEFICIARIES, Routes.WELLS, Routes.MAINTENANCE, Routes.DEVELOPER).forEach {
            assertFalse("$it يجب ألا يظهر", it in menu)
        }
    }

    @Test fun accountantLimitsAreEnforcedInMatrixAndBusinessLogic() {
        val r = Role.ACCOUNTANT; val s = stateFor(r)
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.CREATE))          // لا سند مياه
        assertFalse(allowed(r, Res.FUND, Cap.COLLECT))                   // لا قبض نقدي
        assertFalse(allowed(r, Res.FUND, Cap.DISBURSE))                  // لا صرف نقدي
        assertFalse(allowed(r, Res.FUND, Cap.EXECUTE))
        assertFalse(allowed(r, Res.PUMPING, Cap.EXECUTE))                 // لا ضخ
        assertFalse(allowed(r, Res.WELL_SETTINGS, Cap.EDIT))              // لا تغيير أسعار البئر
        assertFalse(allowed(r, Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS))
        assertFalse(allowed(r, Res.DEPOSIT, Cap.DEPOSIT))                 // لا تنفيذ إيداع
        assertFalse(allowed(r, Res.FINANCIAL_VOUCHER, Cap.EXECUTE))
        assertTrue(allowed(r, Res.ACCOUNT_ENTRY, Cap.CREATE))
        assertTrue(allowed(r, Res.INVOICE, Cap.CREATE))
        assertTrue(allowed(r, Res.STATEMENT, Cap.CREATE))
        assertTrue(allowed(r, Res.FUND, Cap.RECONCILE))
        assertTrue(allowed(r, Res.REPORT, Cap.PRINT))
        assertTrue(allowed(r, Res.DEPOSIT, Cap.SUBMIT))                   // يُعد أمر التوريد فقط
        assertTrue(CentralPermissions.require(s, s.actor(), Res.FUND, Cap.DISBURSE) is PolicyResult.Denied)
        assertTrue(CentralPermissions.require(s, s.actor(), Res.DEPOSIT, Cap.DEPOSIT) is PolicyResult.Denied)
    }

    @Test fun accountantButtonsHaveExplicitPermissions() {
        listOf("إضافة قيد محاسبي", "تسجيل إيراد محاسبي", "تسجيل مصروف محاسبي",
            "إنشاء أمر توريد", "إنشاء أمر صرف", "إعداد كشف مالي", "مراجعة سند",
            "مطابقة رصيد", "عرض حركة الصندوق", "عرض حركة المخزون", "إصدار فاتورة",
            "إرفاق مستند", "طباعة التقرير", "إعداد وتصدير التقرير المالي",
            "إرسال طلب اعتماد", "اعتماد أو رفض طلب المدير").forEach {
            assertTrue("زر بلا صلاحية: $it", CentralPermissions.buttonPermissions.containsKey(it))
        }
        val s = stateFor(Role.ACCOUNTANT)
        assertTrue(CentralPermissions.buttonAllowed(s, "إنشاء أمر توريد"))
        assertTrue(CentralPermissions.buttonAllowed(s, "إصدار فاتورة"))
        assertFalse(CentralPermissions.buttonAllowed(s, "حفظ السند وتسجيل الدفعة قبل الاعتماد"))
        assertFalse(CentralPermissions.buttonAllowed(s, "تسجيل الإيداع مع الإثبات"))
    }

    // ---------- 2) الأوامر والاعتمادات ----------

    @Test fun accountantCreatesOrdersAndTheyGoToManager() {
        val s = base()
        assertTrue(checkCreateVoucher(s, ACC, Role.ACCOUNTANT, WID, VoucherType.DISBURSEMENT) is PolicyResult.Allowed)
        assertTrue(checkCreateVoucher(s, ACC, Role.ACCOUNTANT, WID, VoucherType.PURCHASE) is PolicyResult.Allowed)
        assertEquals(Role.MANAGER, requiredApproverRole(Role.ACCOUNTANT))
        assertEquals(Role.MANAGER, approverRoleFor(VoucherType.DISBURSEMENT, Role.ACCOUNTANT))
        assertEquals(Role.ACCOUNTANT, approverRoleFor(VoucherType.DISBURSEMENT, Role.MANAGER))
    }

    @Test fun selfApprovalIsRejectedInBothDirections() {
        val s = base()
        val byAccountant = doc("A1", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        val byManager = doc("A2", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        val sv = s.copy(vouchers = listOf(byAccountant, byManager))
        assertTrue(checkApproval(sv, byAccountant, ACC, Role.ACCOUNTANT) is PolicyResult.Denied)
        assertTrue(checkApproval(sv, byAccountant, MGR, Role.MANAGER) is PolicyResult.Allowed)
        assertTrue(checkApproval(sv, byManager, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(sv, byManager, ACC, Role.ACCOUNTANT) is PolicyResult.Allowed)
    }

    @Test fun creatingAnOrderDoesNotDisburseCashAndNeedsBothSignatures() {
        val s = base()
        val created = doc("A3", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        assertEquals(0L, boxBalanceOf(s.copy(vouchers = listOf(created)), WID))
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), created) is PolicyResult.Denied)
        val approved = doc("A4", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT, VoucherStatus.APPROVED)
            .copy(approverId = MGR, approverName = "مدير", approverRole = Role.MANAGER)
        assertTrue("التوقيع الثاني غائب", checkDisbursementExecution(s, actor(TRS, Role.TREASURER), approved) is PolicyResult.Denied)
        val dual = approved.copy(coApproverId = "U-ACC2", coApproverName = "محاسب ثان", coApproverRole = Role.ACCOUNTANT)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), dual) is PolicyResult.Allowed)
    }

    @Test fun dualSignaturesAreRecordedSeparatelyBeforeExecution() {
        val u2 = User("U-ACC2", "محاسب ثان", "0500000013", "0500000013", STAFF_PASSWORD_HASH, createdAt = 1L)
        val m2 = Membership("M-ACC2", "U-ACC2", ORG_ID, WID, Role.ACCOUNTANT, createdAt = 1L)
        val v = doc("A5", VoucherType.PURCHASE, ACC, Role.ACCOUNTANT, VoucherStatus.APPROVED)
            .copy(approverId = MGR, approverName = "مدير", approverRole = Role.MANAGER)
        val s = base().copy(vouchers = listOf(v), users = base().users + u2, memberships = base().memberships + m2)
        assertTrue(checkCoApproval(s, actor("U-ACC2", Role.ACCOUNTANT), v) is PolicyResult.Allowed)
        assertTrue(checkCoApproval(s, actor(MGR, Role.MANAGER), v) is PolicyResult.Denied)
        assertTrue(checkCoApproval(s, actor(ACC, Role.ACCOUNTANT), v) is PolicyResult.Denied)
        val out = VoucherExecution.coApprove(s, "A5", actor("U-ACC2", Role.ACCOUNTANT), 4000L)
        assertTrue(out is ExecutionOutcome.Success)
        val nv = (out as ExecutionOutcome.Success).state.vouchers.first()
        assertEquals(MGR, nv.approverId); assertEquals("U-ACC2", nv.coApproverId)
        assertNotEquals(nv.approverId, nv.coApproverId)
        assertTrue(nv.auditTrail.any { it.detail.contains("التوقيع الثاني") })
        assertTrue(checkGoodsReceipt((out.state), actor("U-STR", Role.STOREKEEPER), nv) is PolicyResult.Allowed)
    }

    @Test fun accountantCannotExecuteDepositOnlyTreasurerCan() {
        val s = stateFor(Role.ACCOUNTANT)
        assertTrue(CentralPermissions.require(s, s.actor(), Res.DEPOSIT, Cap.DEPOSIT) is PolicyResult.Denied)
        assertTrue(CentralPermissions.require(stateFor(Role.TREASURER), actor(TRS, Role.TREASURER),
            Res.DEPOSIT, Cap.DEPOSIT) is PolicyResult.Allowed)
        assertFalse(allowed(Role.ACCOUNTANT, Res.DEPOSIT, Cap.DEPOSIT))
        assertTrue(allowed(Role.TREASURER, Res.DEPOSIT, Cap.DEPOSIT))
    }

    @Test fun executedFinancialOperationCannotBeModifiedWithoutCorrection() {
        val executed = doc("A6", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT,
            VoucherStatus.EXECUTED, coApproverId = "U-ACC2")
        assertTrue(checkApproval(base(), executed, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertFalse(allowed(Role.ACCOUNTANT, Res.FINANCIAL_VOUCHER, Cap.EXECUTE))
        assertFalse(financialRecordsPreserved(base().copy(vouchers = listOf(executed)), base().copy(vouchers = emptyList())))
    }

    // ---------- 3) التقارير والنماذج (أرقام فعلية فقط) ----------

    @Test fun allTrainingReportTypesExistAndPayrollIsHonestlyUnavailable() {
        assertEquals(14, StatementType.entries.size)
        assertFalse(StatementType.PAYROLL.available())
        assertTrue(StatementType.entries.filter { it.available() }.size == 13)
        val s = base()
        StatementType.entries.forEach { t ->
            val d = FinancialReports.build(s, WID, t, "2026-01-01")
            assertEquals(t, d.type)
            assertEquals(!t.available(), !d.available)
            if (!d.available) assertTrue(d.note.contains("لا توجد وحدة رواتب"))
        }
    }

    @Test fun reportsAreComputedFromRealRecordsNotFakeNumbers() {
        val p1 = Payment("P1", "N1", WID, amount = 120000L, currency = Currency.YER,
            method = PaymentMethod.CASH, kind = PaymentKind.COLLECTION, beforeApproval = false,
            createdBy = TRS, createdByName = "محصّل", createdAt = 1000L)
        val p2 = Payment("P2", "N2", WID, amount = 30000L, currency = Currency.YER,
            method = PaymentMethod.CASH, kind = PaymentKind.EXPENSE, beforeApproval = false,
            createdBy = TRS, createdByName = "محصّل", createdAt = 2000L)
        val s = base().copy(payments = listOf(p1, p2))
        val day = todayOnly(1000L)
        val daily = FinancialReports.build(s, WID, StatementType.DAILY_REVENUE, day)
        assertEquals(120000L, daily.totalIncome)
        assertEquals(1, daily.lines.size)
        val monthly = FinancialReports.build(s, WID, StatementType.MONTHLY_REVENUE_EXPENSE, monthOf(1000L))
        assertEquals(120000L, monthly.totalIncome)
        assertEquals(30000L, monthly.totalExpense)
        assertEquals(90000L, monthly.surplus)
        assertTrue(monthly.lines.any { it.contains("الفائض") })
        val fund = FinancialReports.build(s, WID, StatementType.FUND_REGISTER, "")
        assertEquals(2, fund.lines.size)
        val empty = FinancialReports.build(base(), WID, StatementType.DAILY_REVENUE, day)
        assertEquals(0L, empty.totalIncome)
        assertTrue(empty.lines.isEmpty())
        assertTrue(empty.note.contains("لا مقبوضات"))
    }

    @Test fun accountingEntriesAndInvoicesAreBookkeepingOnlyNoBoxEffect() {
        val before = base()
        val entry = AccountingEntry("AE1", WID, "إيراد", 50000L, Currency.YER, "إيرادات المياه",
            "قيد دفتري", ACC, "محاسب", 1000L)
        val invoice = Invoice("IN1", WID, "F-1", "مستفيد", 50000L, Currency.YER,
            "فاتورة", ACC, "محاسب", 1000L)
        val after = before.copy(accountingEntries = listOf(entry), invoices = listOf(invoice))
        assertEquals(boxBalanceOf(before, WID), boxBalanceOf(after, WID))
        assertEquals(0L, FinancialReports.build(after, WID, StatementType.DAILY_REVENUE, todayOnly(1000L)).totalIncome)
    }

    @Test fun statementsSnapshotIsPersistedWithRealTotals() {
        val s = base().copy(payments = listOf(Payment("P1", "N1", WID, amount = 70000L,
            currency = Currency.YER, method = PaymentMethod.CASH, kind = PaymentKind.COLLECTION,
            beforeApproval = false, createdBy = TRS, createdByName = "محصّل", createdAt = 1000L)))
        val d = FinancialReports.build(s, WID, StatementType.MONTHLY_REVENUE_EXPENSE, monthOf(1000L))
        val st = FinancialStatement("ST1", WID, StatementType.MONTHLY_REVENUE_EXPENSE, monthOf(1000L),
            d.lines, d.totalIncome, d.totalExpense, d.surplus, ACC, "محاسب", 2000L)
        assertEquals(70000L, st.totalIncome)
        assertEquals(70000L, st.surplus)
        assertEquals(d.lines, st.lines)
    }
}
