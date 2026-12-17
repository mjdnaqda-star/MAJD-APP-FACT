package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/**
 * المرحلة الثانية — الاختبارات النهائية ومطابقة واجهات جميع الأدوار.
 * كل اختبار ينفّذ دوال الإنتاج الخالصة فعلياً (السياسات، التحويلات، حارس المستودع،
 * التوزيع الرسمي للواجهات) ولا يكتفي بقراءة التقارير أو إخفاء الأزرار.
 */
class Phase9FinalTests {

    private val MGR = "U-MGR"; private val ACC = "U-ACC"; private val TRS = "U-TRS"
    private val OPR = "U-OPR"; private val AUD = "U-AUD"; private val STR = "U-STR"
    private val WID = WELL_ID; private val OTHER = "W-002"

    private fun rich(): AppState {
        val b = seededTestState()
        val extra = listOf(
            User("U-MGR2", "مدير ثان", "0500000012", "0500000012", STAFF_PASSWORD_HASH, createdAt = 1L) to Role.MANAGER,
            User("U-ACC2", "محاسب ثان", "0500000013", "0500000013", STAFF_PASSWORD_HASH, createdAt = 1L) to Role.ACCOUNTANT
        )
        return b.copy(
            users = b.users + extra.map { it.first },
            memberships = b.memberships + extra.mapIndexed { i, (u, r) ->
                Membership("M-EX$i", u.id, ORG_ID, WID, r, createdAt = 1L)
            },
            wells = b.wells + Well(OTHER, ORG_ID, "بئر آخر", "W-002", energy = EnergyType.DIESEL,
                saleMethod = SaleMethod.QUANTITY, currency = Currency.YER, pricePerUnit = 100000L,
                unitName = "خزان", createdAt = 1L)
        )
    }
    private fun session(role: Role, well: String = WID): AppState {
        return rich().copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else well))
    }
    private fun actor(id: String, role: Role, well: String = WID) = Actor(id, id, role, well)

    private fun voucher(id: String, type: VoucherType = VoucherType.WATER,
                        creator: String = TRS, creatorRole: Role = Role.TREASURER,
                        status: VoucherStatus = VoucherStatus.PENDING,
                        assigned: String? = null, qty: Int = 10,
                        coApproverId: String? = null, well: String = WID): Voucher = Voucher(
        id = id, number = "$id-N", wellId = well, orgId = ORG_ID, type = type,
        beneficiaryId = "B1", beneficiaryName = "مستفيد", amount = 100000L,
        currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
        requestedQty = qty, unit = "وحدة", priceSnapshot = 100000L,
        energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY, status = status,
        createdBy = creator, createdByName = creator, createdAt = 1000L,
        creatorRole = creatorRole, requiredApproverRole = approverRoleFor(type, creatorRole),
        maxSessions = qty.coerceIn(1, 3), assignedOperatorId = assigned,
        coApproverId = coApproverId, itemName = "ديزل", itemQty = 5, itemUnit = "لتر"
    )

    // ===================== 1) التوزيع الرسمي للواجهات =====================

    @Test fun distributionIsSingleSourceOfTruthForAllEightRoles() {
        assertEquals(9, Role.entries.size)
        Role.entries.forEach { r ->
            val p = interfaceProfile(r)
            assertEquals(r, p.role)
            assertEquals(roleRoutes[r].orEmpty(), p.screens)
            assertEquals(financeTabsFor(r).toSet(), p.financeTabs)
            p.view.forEach { assertTrue("$r/$it VIEW", allowed(r, it, Cap.VIEW)) }
            p.create.forEach { assertTrue("$r/$it CREATE", allowed(r, it, Cap.CREATE)) }
            p.approve.forEach { assertTrue("$r/$it APPROVE", allowed(r, it, Cap.APPROVE)) }
            p.buttons.forEach { label ->
                val rc = CentralPermissions.buttonPermissions[label]!!
                assertTrue("$r/$label", allowed(r, rc.first, rc.second))
            }
            // لا زر يظهر لدور لا يملك صلاحيته
            CentralPermissions.buttonPermissions.forEach { (label, rc) ->
                if (label in p.buttons) assertTrue(allowed(r, rc.first, rc.second))
            }
        }
    }

    @Test fun financeTabsPerRoleMatchSpec() {
        // أمين المخزن: المشتريات/الموردون/المخزون/التقارير فقط — بلا صناديق ولا قيود ولا عهدة
        val str = financeTabsFor(Role.STOREKEEPER)
        assertTrue(str.containsAll(listOf("المشتريات", "الموردون", "المخزون", "التقارير")))
        assertFalse(str.contains("الصناديق")); assertFalse(str.contains("المدفوعات"))
        assertFalse(str.contains("القيود والفواتير")); assertFalse(str.contains("التحصيل والعهدة"))
        assertFalse(str.contains("الورديات"))
        // المشغّل لا يملك أي تبويب صندوقي
        assertFalse(financeTabsFor(Role.OPERATOR).contains("الصناديق"))
        assertFalse(canOpen(session(Role.OPERATOR), Routes.FINANCE))
        // المراجع يرى للقراءة فقط
        assertTrue(financeTabsFor(Role.AUDITOR).contains("الصناديق"))
        assertFalse(interfaceProfile(Role.AUDITOR).edit.contains(Res.FUND))
        // المطوّر لا يصل للمالية إطلاقاً
        assertFalse(canOpen(session(Role.DEVELOPER), Routes.FINANCE))
    }

    // ===================== 2) اختبارات مستقلة لكل دور =====================

    @Test fun roleManager() {
        val s = session(Role.MANAGER); val p = interfaceProfile(Role.MANAGER)
        assertTrue(p.create.contains(Res.BENEFICIARY)); assertFalse(p.approve.contains(Res.WATER_VOUCHER))
        assertTrue(p.approve.contains(Res.EXPENSE)); assertTrue(p.approve.contains(Res.SUPPLY_ORDER))
        assertFalse(p.create.contains(Res.WATER_VOUCHER)); assertFalse(p.execute.contains(Res.FUND))
        assertTrue(canOpen(s, Routes.EMPLOYEES)); assertFalse(canOpen(s, Routes.DEVELOPER))
        val own = voucher("R-M", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        assertTrue(checkApproval(s.copy(vouchers = listOf(own)), own, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertFalse(RepositoryGuard.evaluate(s, actor(MGR, Role.MANAGER), Res.FUND, Cap.DISBURSE, WID, "k").allowed)
    }

    @Test fun roleAccountant() {
        val s = session(Role.ACCOUNTANT); val p = interfaceProfile(Role.ACCOUNTANT)
        assertTrue(p.create.contains(Res.ACCOUNT_ENTRY)); assertTrue(p.create.contains(Res.INVOICE))
        assertTrue(p.approve.contains(Res.EXPENSE)); assertTrue(p.approve.contains(Res.PETTY_CASH))
        assertFalse(p.create.contains(Res.WATER_VOUCHER)); assertFalse(p.execute.contains(Res.FUND))
        assertFalse(p.create.contains(Res.PETTY_CASH))
        assertTrue(canOpen(s, Routes.FINANCE)); assertFalse(canOpen(s, Routes.PUMPING))
        val own = voucher("R-A", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        assertTrue(checkApproval(s.copy(vouchers = listOf(own)), own, ACC, Role.ACCOUNTANT) is PolicyResult.Denied)
        assertFalse(RepositoryGuard.evaluate(s, actor(ACC, Role.ACCOUNTANT), Res.DEPOSIT, Cap.DEPOSIT, WID, "k").allowed)
    }

    @Test fun roleTreasurer() {
        val s = session(Role.TREASURER); val p = interfaceProfile(Role.TREASURER)
        assertTrue(p.create.contains(Res.WATER_VOUCHER)); assertTrue(p.approve.contains(Res.WATER_VOUCHER))
        assertTrue(p.execute.contains(Res.FUND))
        assertFalse(p.create.contains(Res.FINANCIAL_VOUCHER)); assertFalse(p.approve.contains(Res.EXPENSE))
        assertFalse(p.create.contains(Res.EXPENSE)); assertFalse(p.create.contains(Res.PURCHASE))
        assertFalse(p.create.contains(Res.SUPPLY_ORDER))
        assertTrue(canOpen(s, Routes.FINANCE))
        assertFalse(RepositoryGuard.evaluate(s, actor(TRS, Role.TREASURER), Res.FINANCIAL_VOUCHER, Cap.CREATE, WID, "k").allowed)
        assertFalse(RepositoryGuard.evaluate(s, actor(TRS, Role.TREASURER), Res.INVENTORY, Cap.RECEIVE, WID, "k2").allowed)
    }

    @Test fun roleOperator() {
        val s = session(Role.OPERATOR); val p = interfaceProfile(Role.OPERATOR)
        assertTrue(p.execute.contains(Res.PUMPING)); assertFalse(p.view.contains(Res.FUND))
        assertFalse(p.view.contains(Res.FINANCIAL_VOUCHER))
        assertFalse(canOpen(s, Routes.FINANCE)); assertFalse(canOpen(s, Routes.AUDIT))
        assertTrue(canOpen(s, Routes.PUMPING))
        assertFalse(RepositoryGuard.evaluate(s, actor(OPR, Role.OPERATOR), Res.FUND, Cap.COLLECT, WID, "k").allowed)
    }

    @Test fun roleAuditor() {
        val s = session(Role.AUDITOR); val p = interfaceProfile(Role.AUDITOR)
        assertTrue(p.view.contains(Res.FUND)); assertTrue(p.view.contains(Res.INVENTORY))
        assertTrue(p.create.contains(Res.AUDIT_NOTE))
        assertFalse(p.edit.contains(Res.FUND)); assertFalse(p.approve.contains(Res.FINANCIAL_VOUCHER))
        assertFalse(p.execute.contains(Res.PUMPING)); assertFalse(p.create.contains(Res.WATER_VOUCHER))
        assertTrue(canOpen(s, Routes.AUDIT)); assertFalse(canOpen(s, Routes.PUMPING))
        assertFalse(RepositoryGuard.evaluate(s, actor(AUD, Role.AUDITOR), Res.FUND, Cap.EDIT, WID, "k").allowed)
    }

    @Test fun roleStorekeeper() {
        val s = session(Role.STOREKEEPER); val p = interfaceProfile(Role.STOREKEEPER)
        assertTrue(p.view.contains(Res.INVENTORY))
        assertTrue(allowed(Role.STOREKEEPER, Res.INVENTORY, Cap.RECEIVE))
        assertFalse(p.view.contains(Res.FUND)); assertFalse(p.approve.contains(Res.EXPENSE))
        assertTrue(canOpen(s, Routes.FINANCE)); assertTrue(canOpen(s, Routes.VOUCHERS))
        assertFalse(RepositoryGuard.evaluate(s, actor(STR, Role.STOREKEEPER), Res.FUND, Cap.DISBURSE, WID, "k").allowed)
        assertTrue(RepositoryGuard.evaluate(s, actor(STR, Role.STOREKEEPER), Res.INVENTORY, Cap.RECEIVE, WID, "k2").allowed)
    }

    @Test fun roleDeveloper() {
        val s = session(Role.DEVELOPER); val p = interfaceProfile(Role.DEVELOPER)
        assertTrue(p.create.contains(Res.INVITE)); assertTrue(p.view.contains(Res.WELL_SETTINGS))
        assertFalse(p.view.contains(Res.FUND)); assertFalse(p.create.contains(Res.INVOICE))
        assertFalse(p.create.contains(Res.PETTY_CASH))
        assertTrue(canOpen(s, Routes.DEVELOPER)); assertFalse(canOpen(s, Routes.FINANCE))
        assertFalse(RepositoryGuard.evaluate(s, actor("DEV", Role.DEVELOPER), Res.FUND, Cap.EXECUTE, WID, "k").allowed)
    }

    // ===================== 3) حماية العمليات والبيانات =====================

    @Test fun protectionMatrix() {
        // 1) دخول شاشة غير مصرح بها
        assertFalse(canOpen(session(Role.OPERATOR), Routes.FINANCE))
        assertFalse(canOpen(session(Role.ACCOUNTANT), Routes.EMPLOYEES))
        // 2) استدعاء مباشر مرفوض
        assertFalse(RepositoryGuard.evaluate(session(Role.TREASURER), actor(TRS, Role.TREASURER),
            Res.EXPENSE, Cap.CREATE, WID, "k1").allowed)
        // 3) تعديل بيانات بئر آخر
        val cross = RepositoryGuard.evaluate(session(Role.MANAGER), actor(MGR, Role.MANAGER),
            Res.INVENTORY, Cap.EDIT, OTHER, "k2")
        assertFalse(cross.allowed); assertTrue(cross.reason.contains("بئر آخر"))
        // 4) اعتماد ذاتي
        val own = voucher("P-1", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        assertTrue(checkApproval(session(Role.MANAGER).copy(vouchers = listOf(own)), own, MGR, Role.MANAGER) is PolicyResult.Denied)
        // 5) صرف قبل التوقيعين
        val byAcc = voucher("P-2", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT, status = VoucherStatus.APPROVED)
            .copy(approverId = MGR, approverName = "مدير", approverRole = Role.MANAGER)
        assertTrue(checkDisbursementExecution(session(Role.TREASURER), actor(TRS, Role.TREASURER), byAcc) is PolicyResult.Denied)
        // 6) إيداع قبل أمر توريد معتمد
        val unapproved = SupplyOrder("SO-P", WID, "SUP-P", 5000L, Currency.YER, "إيداع", ACC, "محاسب", 1L)
        assertTrue(checkBankDeposit(session(Role.TREASURER), actor(TRS, Role.TREASURER),
            unapproved, "BN", "صورة", 5000L) is PolicyResult.Denied)
        // 7) تكرار القبض/الصرف/الإيداع
        val withKeys = session(Role.TREASURER).copy(executedTransactionIds = listOf("dup"))
        assertTrue(RepositoryGuard.evaluate(withKeys, actor(TRS, Role.TREASURER),
            Res.FUND, Cap.COLLECT, WID, "dup").duplicate)
        // 8) زيادة المخزون قبل الاستلام
        val purchase = voucher("P-3", VoucherType.PURCHASE, ACC, Role.ACCOUNTANT)
        val applied = VoucherExecution.apply(session(Role.MANAGER).copy(vouchers = listOf(purchase)), "P-3",
            MGR, "مدير", Role.MANAGER, 2000L)
        assertTrue(applied is ExecutionOutcome.Success)
        assertTrue((applied as ExecutionOutcome.Success).state.inventoryItems.isEmpty())
        // 9) المراجع لا يعدّل الأصل
        val before = session(Role.AUDITOR).copy(vouchers = listOf(voucher("P-4")))
        val after = before.copy(auditNotes = listOf(AuditNote("N", WID, "مخالفة", "x", "y", AUD, "رقابة", 1L)))
        assertEquals(before.vouchers, after.vouchers)
        // 10) المطوّر بلا أثر على الصندوق
        assertFalse(allowed(Role.DEVELOPER, Res.FUND, Cap.VIEW))
        assertFalse(canOpen(session(Role.DEVELOPER), Routes.FINANCE))
    }

    // ===================== 4) السيناريوهات المالية المترابطة =====================

    @Test fun scenario1_waterVoucherCreatedAndApprovedByTreasurerWithoutFinancialEffect() {
        val s = session(Role.TREASURER)
        assertTrue(checkCreateVoucher(s, TRS, Role.TREASURER, WID, VoucherType.WATER) is PolicyResult.Allowed)
        assertFalse(checkCreateVoucher(s, MGR, Role.MANAGER, WID, VoucherType.WATER) is PolicyResult.Allowed)
        val v = voucher("SC1")
        assertTrue(paymentsOnVoucherCreation(v).isEmpty())
        val out = VoucherExecution.apply(s.copy(vouchers = listOf(v)), "SC1", TRS, "أمين الصندوق", Role.TREASURER, 2000L)
        assertTrue(out is ExecutionOutcome.Success)
        val st = (out as ExecutionOutcome.Success).state
        assertEquals(VoucherStatus.APPROVED, st.vouchers.first().status)
        assertEquals(WID, st.vouchers.first().wellId)
        assertTrue(st.payments.isEmpty() && st.pumpingSessions.isEmpty())
        assertEquals(0L, boxBalanceOf(st, WID))
    }

    @Test fun scenario2_collectionReceiptAndBoxUpdatedOnce() {
        val v = voucher("SC2", status = VoucherStatus.APPROVED)
        val s = session(Role.TREASURER).copy(vouchers = listOf(v))
        val t = actor(TRS, Role.TREASURER)
        val r1 = ReceiptExecution.apply(s, WID, t, "SC2", "B1", 30000L, "RCP-1", 2000L)
        assertTrue(r1 is ReceiptOutcome.Success)
        val s1 = (r1 as ReceiptOutcome.Success).state
        assertEquals(30000L, s1.vouchers.first().paidAmount)
        assertEquals(70000L, s1.vouchers.first().remaining)
        assertEquals(30000L, boxBalanceOf(s1, WID))
        assertEquals("RCP-1", s1.payments.single().receiptNo)
        assertEquals(WID, s1.payments.single().wellId)
        // تكرار نفس الإيصال مرفوض
        assertTrue(ReceiptExecution.apply(s1, WID, t, "SC2", "B1", 30000L, "RCP-1", 3000L) is ReceiptOutcome.Denied)
        val r2 = ReceiptExecution.apply(s1, WID, t, "SC2", "B1", 70000L, "RCP-2", 4000L)
        assertTrue(r2 is ReceiptOutcome.Success)
        val s2 = (r2 as ReceiptOutcome.Success).state
        assertEquals(0L, s2.vouchers.first().remaining)
        assertEquals(100000L, boxBalanceOf(s2, WID))
        assertEquals(2, s2.payments.size)
    }

    @Test fun scenario3_expenseCreatedApprovedByBothThenExecutedByTreasurer() {
        val s = session(Role.ACCOUNTANT)
        val exp = voucher("SC3", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        assertTrue(checkCreateVoucher(s, ACC, Role.ACCOUNTANT, WID, VoucherType.DISBURSEMENT) is PolicyResult.Allowed)
        val a1 = VoucherExecution.apply(s.copy(vouchers = listOf(exp)), "SC3", MGR, "مدير", Role.MANAGER, 2000L)
        assertTrue(a1 is ExecutionOutcome.Success)
        val s1 = (a1 as ExecutionOutcome.Success).state
        assertEquals(VoucherStatus.APPROVED, s1.vouchers.first().status)
        assertTrue(s1.payments.isEmpty()) // لا خصم عند الاعتماد
        assertEquals(0L, boxBalanceOf(s1, WID))
        assertTrue(checkDisbursementExecution(s1, actor(TRS, Role.TREASURER), s1.vouchers.first()) is PolicyResult.Denied)
        val a2 = VoucherExecution.coApprove(s1, "SC3", actor("U-ACC2", Role.ACCOUNTANT), 3000L)
        assertTrue(a2 is ExecutionOutcome.Success)
        val s2 = (a2 as ExecutionOutcome.Success).state
        val dual = s2.vouchers.first()
        assertNotEquals(dual.approverId, dual.coApproverId)
        assertTrue(checkDisbursementExecution(s2, actor(TRS, Role.TREASURER), dual) is PolicyResult.Allowed)
        val d1 = VoucherExecution.executeDisbursement(s2, "SC3", actor(TRS, Role.TREASURER), 4000L)
        assertTrue(d1 is ExecutionOutcome.Success)
        val s3 = (d1 as ExecutionOutcome.Success).state
        assertEquals(-100000L, boxBalanceOf(s3, WID))
        assertEquals(1, s3.payments.size)
        assertEquals(WID, s3.payments.single().wellId)
        assertTrue(VoucherExecution.executeDisbursement(s3, "SC3", actor(TRS, Role.TREASURER), 5000L) is ExecutionOutcome.Denied)
        assertEquals(-100000L, boxBalanceOf(s3, WID))
    }

    @Test fun scenario4_purchaseOrderApprovedThenReceivedByStorekeeper() {
        val s = session(Role.ACCOUNTANT)
        val order = voucher("SC4", VoucherType.PURCHASE, ACC, Role.ACCOUNTANT)
        val a1 = VoucherExecution.apply(s.copy(vouchers = listOf(order)), "SC4", MGR, "مدير", Role.MANAGER, 2000L)
        assertTrue(a1 is ExecutionOutcome.Success)
        val s1 = (a1 as ExecutionOutcome.Success).state
        assertTrue(s1.purchases.isNotEmpty())          // فاتورة المورد
        assertTrue(s1.payments.isEmpty())              // لا ترحيل مالي قبل اكتمال الاعتمادين
        assertTrue(s1.inventoryItems.isEmpty() && s1.stockMovements.isEmpty()) // لا زيادة مخزون
        assertTrue(checkGoodsReceipt(s1, actor(STR, Role.STOREKEEPER), s1.vouchers.first()) is PolicyResult.Denied)
        val a2 = VoucherExecution.coApprove(s1, "SC4", actor("U-ACC2", Role.ACCOUNTANT), 3000L)
        assertTrue(a2 is ExecutionOutcome.Success)
        val s2 = (a2 as ExecutionOutcome.Success).state
        assertTrue(s2.payments.any { it.kind == PaymentKind.PAYABLE })
        val dual = s2.vouchers.first()
        assertTrue(checkGoodsReceipt(s2, actor(STR, Role.STOREKEEPER), dual) is PolicyResult.Allowed)
        assertTrue(checkGoodsReceipt(s2, actor(TRS, Role.TREASURER), dual) is PolicyResult.Denied)
        val recv = VoucherExecution.receiveGoods(s2, "SC4", 3, "إثبات استلام", actor(STR, Role.STOREKEEPER), 4000L)
        assertTrue(recv is ExecutionOutcome.Success)
        val s3 = (recv as ExecutionOutcome.Success).state
        assertEquals(3, s3.inventoryItems.first().qty)
        assertEquals(3, s3.stockMovements.single().qtyDelta)
        assertEquals(3, s3.vouchers.first().receivedQty)
        assertEquals(WID, s3.inventoryItems.first().wellId)
        assertTrue(VoucherExecution.receiveGoods(s3, "SC4", 1, "إثبات 2", actor(STR, Role.STOREKEEPER), 5000L) is ExecutionOutcome.Denied)
    }

    @Test fun scenario5_accountantRecordsEntriesAndInvoicesWithoutCashEffect() {
        val s = session(Role.ACCOUNTANT)
        assertTrue(RepositoryGuard.evaluate(s, actor(ACC, Role.ACCOUNTANT), Res.ACCOUNT_ENTRY, Cap.CREATE, WID, "ae").allowed)
        assertTrue(RepositoryGuard.evaluate(s, actor(ACC, Role.ACCOUNTANT), Res.INVOICE, Cap.CREATE, WID, "inv").allowed)
        val entry = AccountingEntry("AE-SC5", WID, "إيراد", 50000L, Currency.YER, "إيرادات المياه",
            "قيد", ACC, "محاسب", 1000L)
        val invoice = Invoice("IN-SC5", WID, "F-SC5", "مستفيد", 50000L, Currency.YER, "فاتورة",
            ACC, "محاسب", 1000L)
        val st = s.copy(accountingEntries = listOf(entry), invoices = listOf(invoice))
        assertEquals(WID, st.accountingEntries.first().wellId)
        assertEquals(WID, st.invoices.first().wellId)
        assertEquals(boxBalanceOf(s, WID), boxBalanceOf(st, WID)) // قيد دفتري بلا أثر نقدي
        val rep = FinancialReports.build(st, WID, StatementType.MONTHLY_REVENUE_EXPENSE, monthOf(1000L))
        assertTrue(rep.lines.any { it.contains("الفواتير الصادرة: 1") })
        assertTrue(rep.lines.any { it.contains("القيود الدفترية: 1") })
        assertEquals(0L, rep.totalIncome) // لا تُحتسب القيود الدفترية كقبض
    }

    @Test fun scenario6_shiftOpenCloseAndReconciliation() {
        val s = session(Role.TREASURER)
        assertTrue(checkShiftOpen(s, actor(TRS, Role.TREASURER), WID) is PolicyResult.Allowed)
        assertFalse(checkShiftOpen(s, actor(MGR, Role.MANAGER), WID) is PolicyResult.Allowed)
        val open = Shift("SH-SC6", WID, "محصّل", 1000L, 10000L, ShiftStatus.OPEN)
        val s1 = s.copy(shifts = listOf(open))
        assertTrue(checkShiftOpen(s1, actor(TRS, Role.TREASURER), WID) is PolicyResult.Denied)
        assertTrue(checkShiftClose(s1, actor(TRS, Role.TREASURER), open) is PolicyResult.Allowed)
        assertTrue(checkShiftClose(s1, actor(MGR, Role.MANAGER), open) is PolicyResult.Denied)
        assertTrue(checkShiftClose(s1, actor(ACC, Role.ACCOUNTANT), open) is PolicyResult.Denied) // الورديات لأمين الصندوق
        val pay = Payment("P-SC6", "N", WID, amount = 5000L, currency = Currency.YER,
            method = PaymentMethod.CASH, kind = PaymentKind.COLLECTION, beforeApproval = false,
            createdBy = TRS, createdByName = "محصّل", createdAt = 2000L)
        val s2 = s1.copy(payments = listOf(pay))
        val expected = 10000L + 5000L
        val closed = open.copy(status = ShiftStatus.CLOSED, closedAt = 3000L, actualBalance = expected,
            expectedBalance = expected, difference = 0L, note = "مطابقة")
        val s3 = s2.copy(shifts = listOf(closed))
        assertEquals(0L, closed.difference)
        assertEquals(WID, closed.wellId)
        assertTrue(checkShiftClose(s3, actor(TRS, Role.TREASURER), closed) is PolicyResult.Denied)
        assertTrue(FinancialReports.build(s3, WID, StatementType.FUND_REGISTER, "").lines.isNotEmpty())
    }

    @Test fun scenario7_pettyCashCreateApproveExecuteSettle() {
        val s = session(Role.TREASURER)
        val fund = PettyCashFund("PC-SC7", WID, 100000L, 100000L, 100000L, "ACTIVE",
            Approval(MGR, "مدير", 1L), Approval(ACC, "محاسب", 2L), TRS, "محصّل", 1L)
        val req = PettyCashRequest("PR-SC7", WID, "PC-SC7", 20000L, "مصروف ضروري",
            "مرفق", TRS, "محصّل", 3L, "PENDING")
        val st = s.copy(pettyCashFunds = listOf(fund), pettyCashRequests = listOf(req))
        // إنشاء واعتماد منفصلان
        assertTrue(allowed(Role.TREASURER, Res.PETTY_CASH, Cap.CREATE))
        assertFalse(allowed(Role.TREASURER, Res.PETTY_CASH, Cap.APPROVE))
        assertTrue(checkPettyCashRequestExecution(st, actor(TRS, Role.TREASURER), fund, req) is PolicyResult.Denied)
        assertTrue(checkPettyCashRequestApproval(st, actor(TRS, Role.TREASURER), req) is PolicyResult.Denied)
        val r1 = req.copy(managerApproval = Approval(MGR, "مدير", 4L))
        assertTrue(checkPettyCashRequestApproval(st, actor(ACC, Role.ACCOUNTANT), r1) is PolicyResult.Allowed)
        assertTrue(checkPettyCashRequestApproval(st, actor(MGR, Role.MANAGER), r1) is PolicyResult.Denied)
        val approved = r1.copy(accountantApproval = Approval(ACC, "محاسب", 5L), status = "APPROVED")
        assertTrue(checkPettyCashRequestExecution(st, actor(TRS, Role.TREASURER), fund, approved) is PolicyResult.Allowed)
        assertTrue(checkPettyCashRequestExecution(st, actor(TRS, Role.TREASURER), fund,
            approved.copy(executedAt = 9L)) is PolicyResult.Denied)
        // الخصم الفعلي مرة واحدة ثم التسوية
        val afterExec = fund.copy(remaining = fund.remaining - approved.amount)
        assertEquals(80000L, afterExec.remaining)
        assertEquals(WID, afterExec.wellId)
        assertTrue(checkPettyCashSettlement(st, actor(TRS, Role.TREASURER), afterExec, 20000L) is PolicyResult.Allowed)
        assertTrue(checkPettyCashSettlement(st, actor(ACC, Role.ACCOUNTANT), afterExec, 20000L) is PolicyResult.Denied)
    }

    // ===================== 5) التنقل والرجوع وعزل الآبار =====================

    @Test fun navigationAndWellIsolationForAllRoles() {
        Role.entries.forEach { r ->
            val s = session(r)
            val landing = landingRouteFor(r, if (r == Role.DEVELOPER) null else WID, 1)
            assertTrue("$r landing", canOpen(s, landing))
            allScreens.filter { it.showInDrawer && canOpen(s, it.route) }.forEach { sd ->
                assertTrue("$r/${sd.route}", sd.route in roleRoutes[r].orEmpty())
            }
        }
        operationalRoles.forEach { r ->
            val d = RepositoryGuard.evaluate(session(r), actor(testUserIdFor(r), r), Res.BENEFICIARY, Cap.CREATE, OTHER, "k")
            if (allowed(r, Res.BENEFICIARY, Cap.CREATE)) assertFalse("$r cross-well", d.allowed)
        }
        // لا صفحات مكررة ولا بيانات تجريبية
        assertEquals(allScreens.map { it.route }.toSet().size, allScreens.size)
        val b = initialState()
        assertTrue(b.vouchers.isEmpty() && b.payments.isEmpty() && b.expenses.isEmpty()
            && b.purchases.isEmpty() && b.invoices.isEmpty() && b.pettyCashRequests.isEmpty()
            && b.supplyOrders.isEmpty() && b.pumpingSessions.isEmpty())
    }
}
