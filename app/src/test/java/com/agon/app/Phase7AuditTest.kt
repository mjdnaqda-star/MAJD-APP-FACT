package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/**
 * المرحلة السابعة — تدقيق الصلاحيات ومطابقتها مع ملف التدريب.
 * اختبارات منفصلة لكل دور + السيناريوهات العشرة الإلزامية + عزل البيانات + الأزرار + التنقل.
 * تُختبر السياسات والتحويلات الخالصة التي يستدعيها منطق الأعمال والمستودع فعلياً.
 */
class Phase7AuditTest {

    private val MGR = "U-MGR"; private val ACC = "U-ACC"; private val TRS = "U-TRS"
    private val OPR = "U-OPR"; private val AUD = "U-AUD"; private val WID = WELL_ID
    private val OTHER = "W-002"

    private fun rich(): AppState {
        val b = seededTestState()
        val extra = listOf(
            User("U-MGR2", "مدير ثان", "0500000012", "0500000012", STAFF_PASSWORD_HASH, createdAt = 1L) to Role.MANAGER,
            User("U-ACC2", "محاسب ثان", "0500000013", "0500000013", STAFF_PASSWORD_HASH, createdAt = 1L) to Role.ACCOUNTANT
        )
        return b.copy(
            users = b.users + extra.map { it.first },
            memberships = b.memberships + extra.mapIndexed { i, (u, r) ->
                Membership("M-X$i", u.id, ORG_ID, WID, r, createdAt = 1L)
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
                        assigned: String? = null, well: String = WID,
                        coApproverId: String? = null, qty: Int = 100): Voucher = Voucher(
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

    // ===================== السيناريوهات العشرة الإلزامية =====================

    @Test fun s01_treasurerCreatesAndApprovesWaterVoucherFromSameFlow() {
        val s = rich()
        assertTrue(checkCreateVoucher(s, TRS, Role.TREASURER, WID, VoucherType.WATER) is PolicyResult.Allowed)
        val v = voucher("S1")
        assertTrue(paymentsOnVoucherCreation(v).isEmpty())
        assertTrue(checkApproval(s.copy(vouchers = listOf(v)), v, MGR, Role.MANAGER) is PolicyResult.Denied)
        val out = VoucherExecution.apply(s.copy(vouchers = listOf(v)), "S1", TRS, "أمين الصندوق", Role.TREASURER, 2000L)
        assertTrue(out is ExecutionOutcome.Success)
        val next = (out as ExecutionOutcome.Success).state
        assertEquals(VoucherStatus.APPROVED, next.vouchers.first().status)
        assertEquals(Role.TREASURER, next.vouchers.first().approverRole)
        assertTrue(next.vouchers.first().auditTrail.any { it.action == VoucherAction.APPROVED })
    }

    @Test fun s02_managerCannotCreateWaterVoucher() {
        assertFalse(canCreateVoucher(Role.MANAGER, VoucherType.WATER))
        assertTrue(checkCreateVoucher(rich(), MGR, Role.MANAGER, WID, VoucherType.WATER) is PolicyResult.Denied)
        assertTrue(!RepositoryGuard.evaluate(session(Role.MANAGER), actor(MGR, Role.MANAGER),
            Res.WATER_VOUCHER, Cap.CREATE, WID, "k").allowed)
        assertFalse(CentralPermissions.buttonAllowed(session(Role.MANAGER), "إنشاء سند مياه"))
        assertTrue(CentralPermissions.buttonAllowed(session(Role.TREASURER), "إنشاء سند مياه"))
    }

    @Test fun s03_expenseCreatorCannotApproveOwnExpense() {
        val s = rich()
        val byManager = voucher("S3M", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        val byAccountant = voucher("S3A", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        val st = s.copy(vouchers = listOf(byManager, byAccountant))
        assertTrue(checkApproval(st, byManager, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(st, byAccountant, ACC, Role.ACCOUNTANT) is PolicyResult.Denied)
        assertTrue(checkApproval(st, byManager, ACC, Role.ACCOUNTANT) is PolicyResult.Allowed)
        assertTrue(checkApproval(st, byAccountant, MGR, Role.MANAGER) is PolicyResult.Allowed)
    }

    @Test fun s04_disbursementAndSupplyOrdersNeedBothSignatures() {
        val s = rich()
        val approved = voucher("S4", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT,
            status = VoucherStatus.APPROVED).copy(approverId = MGR, approverName = "مدير",
            approverRole = Role.MANAGER)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), approved) is PolicyResult.Denied)
        val co = VoucherExecution.coApprove(s.copy(vouchers = listOf(approved)), "S4",
            actor("U-ACC2", Role.ACCOUNTANT), 4000L)
        assertTrue(co is ExecutionOutcome.Success)
        val dual = (co as ExecutionOutcome.Success).state.vouchers.first()
        assertNotEquals(dual.approverId, dual.coApproverId)
        assertTrue(checkDisbursementExecution(co.state, actor(TRS, Role.TREASURER), dual) is PolicyResult.Allowed)
        val purchase = dual.copy(type = VoucherType.PURCHASE)
        assertTrue(checkGoodsReceipt(co.state, actor("U-STR", Role.STOREKEEPER),
            purchase.copy(coApproverId = null)) is PolicyResult.Denied)
        assertTrue(checkGoodsReceipt(co.state, actor("U-STR", Role.STOREKEEPER), purchase) is PolicyResult.Allowed)
        // الفاتورة/أمر الشراء لا يُضيف مخزوناً: الاستلام الفعلي فقط
        assertTrue(co.state.inventoryItems.isEmpty() && co.state.stockMovements.isEmpty())
        val recv = VoucherExecution.receiveGoods(co.state.copy(vouchers = listOf(purchase)), "S4",
            3, "إثبات استلام", actor("U-STR", Role.STOREKEEPER), 5000L)
        assertTrue(recv is ExecutionOutcome.Success)
        assertEquals(3, (recv as ExecutionOutcome.Success).state.inventoryItems.first().qty)
    }

    @Test fun s05_treasurerCannotExecuteUnapprovedOperation() {
        val s = rich()
        val pending = voucher("S5", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), pending) is PolicyResult.Denied)
        val order = SupplyOrder("SO5", WID, "SUP-5", 5000L, Currency.YER, "إيداع", ACC, "محاسب", 1L)
        assertTrue(checkBankDeposit(s.copy(supplyOrders = listOf(order)), actor(TRS, Role.TREASURER),
            order.copy(status = "EXECUTED"), "BN", "صورة", 5000L) is PolicyResult.Denied)
        assertFalse(allowed(Role.TREASURER, Res.EXPENSE, Cap.CREATE))
    }

    @Test fun s06_accountantCanRecordAndReviewEntriesAndInvoices() {
        val s = session(Role.ACCOUNTANT)
        assertTrue(RepositoryGuard.evaluate(s, actor(ACC, Role.ACCOUNTANT), Res.ACCOUNT_ENTRY, Cap.CREATE, WID, "ae").allowed)
        assertTrue(RepositoryGuard.evaluate(s, actor(ACC, Role.ACCOUNTANT), Res.INVOICE, Cap.CREATE, WID, "inv").allowed)
        assertTrue(RepositoryGuard.evaluate(s, actor(ACC, Role.ACCOUNTANT), Res.STATEMENT, Cap.PRINT, WID, "pr").allowed)
        val entry = AccountingEntry("AE1", WID, "إيراد", 50000L, Currency.YER, "إيرادات المياه",
            "قيد", ACC, "محاسب", 1000L)
        val invoice = Invoice("IN1", WID, "F-1", "مستفيد", 50000L, Currency.YER, "فاتورة",
            ACC, "محاسب", 1000L)
        val st = rich().copy(accountingEntries = listOf(entry), invoices = listOf(invoice))
        assertEquals(WID, st.accountingEntries.first().wellId)
        assertEquals(WID, st.invoices.first().wellId)
        assertEquals(boxBalanceOf(rich(), WID), boxBalanceOf(st, WID)) // قيد دفتري بلا أثر نقدي
        assertTrue(FinancialReports.build(st, WID, StatementType.MONTHLY_REVENUE_EXPENSE, monthOf(1000L))
            .lines.any { it.contains("الفواتير الصادرة: 1") })
        assertFalse(RepositoryGuard.evaluate(s, actor(ACC, Role.ACCOUNTANT), Res.WATER_VOUCHER, Cap.CREATE, WID, "w").allowed)
    }

    @Test fun s07_auditorReadsAndAuditsWithoutChangingOriginals() {
        val s = session(Role.AUDITOR)
        val mutating = listOf(Cap.CREATE, Cap.EDIT, Cap.DELETE, Cap.ARCHIVE, Cap.SUBMIT,
            Cap.APPROVE, Cap.REJECT, Cap.EXECUTE, Cap.COLLECT, Cap.DISBURSE, Cap.RECEIVE, Cap.DEPOSIT)
        listOf(Res.WATER_VOUCHER, Res.FINANCIAL_VOUCHER, Res.FUND, Res.EXPENSE, Res.PURCHASE,
            Res.INVENTORY, Res.PUMPING, Res.WELL_SETTINGS, Res.ACCOUNT_ENTRY).forEach { res ->
            mutating.forEach { cap ->
                assertFalse("$cap/$res", allowed(Role.AUDITOR, res, cap))
                assertFalse("$cap/$res repo", RepositoryGuard.evaluate(s, actor(AUD, Role.AUDITOR), res, cap, WID, "k").allowed)
            }
        }
        assertTrue(allowed(Role.AUDITOR, Res.AUDIT_NOTE, Cap.AUDIT))
        val before = rich().copy(vouchers = listOf(voucher("A7", status = VoucherStatus.APPROVED)))
        val after = before.copy(auditNotes = listOf(AuditNote("N1", WID, "مخالفة", "ملاحظة", "نص",
            AUD, "رقابة", 1L)))
        assertEquals(before.vouchers, after.vouchers)
        assertEquals(before.payments, after.payments)
        assertEquals(boxBalanceOf(before, WID), boxBalanceOf(after, WID))
        assertEquals(1, AuditReports.build(after, WID, "").violations)
    }

    @Test fun s08_operatorCannotReachFinancialOperations() {
        val s = session(Role.OPERATOR)
        assertFalse(canOpen(s, Routes.FINANCE))
        assertFalse(allowed(Role.OPERATOR, Res.FUND, Cap.VIEW))
        listOf("إنشاء سند مياه", "تسجيل قبض", "إنشاء أمر صرف", "اعتماد أو رفض طلب المدير").forEach {
            assertFalse(CentralPermissions.buttonAllowed(s, it))
        }
        assertTrue(allowed(Role.OPERATOR, Res.PUMPING, Cap.EXECUTE))
        assertTrue(!RepositoryGuard.evaluate(s, actor(OPR, Role.OPERATOR), Res.FUND, Cap.COLLECT, WID, "k").allowed)
    }

    @Test fun s09_noCrossWellAccessForAnyUser() {
        listOf(Role.MANAGER, Role.ACCOUNTANT, Role.TREASURER, Role.OPERATOR, Role.AUDITOR).forEach { r ->
            val s = session(r)
            val id = when (r) {
                Role.MANAGER -> MGR; Role.ACCOUNTANT -> ACC; Role.TREASURER -> TRS
                Role.OPERATOR -> OPR; else -> AUD
            }
            val d = RepositoryGuard.evaluate(s, actor(id, r), Res.BENEFICIARY, Cap.CREATE, OTHER, "k")
            assertFalse("$r cross-well", d.allowed)
            assertTrue(d.reason.contains("بئر آخر"))
        }
        val foreign = voucher("X9", well = OTHER)
        assertTrue(vouchersVisibleTo(rich().copy(vouchers = listOf(foreign)), Role.MANAGER, MGR, WID).isEmpty())
        // الإصلاح التشخيصي لا يلمس بئراً آخر ولا سجلاً منفّذاً
        val localPending = voucher("L9", well = WID, status = VoucherStatus.PENDING).copy(pumpedQty = 999)
        val foreignV = voucher("F9", well = OTHER, status = VoucherStatus.PENDING).copy(pumpedQty = 999)
        val executed = voucher("E9", well = WID, status = VoucherStatus.EXECUTED).copy(paidAmount = 999999L)
        val st = rich().copy(vouchers = listOf(localPending, foreignV, executed))
        val fixed = DiagnosticsFix.apply(st, WID, nowMillis(), AuditEntry("A", "U-MGR", "مدير",
            "إصلاح", "نظام", "-", WID, 1L))
        assertEquals(100, fixed.vouchers.first { it.id == "L9" }.pumpedQty)
        assertEquals(999, fixed.vouchers.first { it.id == "F9" }.pumpedQty)
        assertEquals(999999L, fixed.vouchers.first { it.id == "E9" }.paidAmount)
    }

    @Test fun s10_noDuplicateCollectionOrDisbursementOnRetry() {
        val s = rich()
        val v = voucher("S10", status = VoucherStatus.APPROVED)
        val t = actor(TRS, Role.TREASURER)
        val r1 = ReceiptExecution.apply(s.copy(vouchers = listOf(v)), WID, t, "S10", "B1", 10000L, "RCP-X", 1L)
        assertTrue(r1 is ReceiptOutcome.Success)
        val again = ReceiptExecution.apply((r1 as ReceiptOutcome.Success).state, WID, t, "S10", "B1",
            10000L, "RCP-X", 2L)
        assertTrue(again is ReceiptOutcome.Denied)
        assertEquals(1, r1.state.payments.size)
        assertEquals("RCP-X", r1.state.payments.first().receiptNo)
        assertTrue(r1.state.executedTransactionIds.contains(ReceiptExecution.receiptKey("RCP-X")))
        val d = voucher("D10", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT,
            status = VoucherStatus.APPROVED, coApproverId = "U-ACC2").copy(approverId = MGR,
            approverName = "مدير", approverRole = Role.MANAGER)
        val d1 = VoucherExecution.executeDisbursement(s.copy(vouchers = listOf(d)), "D10", t, 1L)
        assertTrue(d1 is ExecutionOutcome.Success)
        assertTrue(VoucherExecution.executeDisbursement((d1 as ExecutionOutcome.Success).state, "D10", t, 2L)
            is ExecutionOutcome.Denied)
    }

    // ===================== اختبارات منفصلة لكل دور =====================

    @Test fun roleManagerAudit() {
        val s = session(Role.MANAGER)
        val menu = allScreens.filter { it.showInDrawer && canOpen(s, it.route) }.map { it.route }
        assertTrue(Routes.DASHBOARD in menu && Routes.EMPLOYEES in menu && Routes.FINANCE in menu)
        assertFalse(Routes.DEVELOPER in menu)
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(Role.MANAGER, Res.FUND, Cap.COLLECT))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(allowed(Role.MANAGER, Res.EXPENSE, Cap.APPROVE))
        assertTrue(allowed(Role.MANAGER, Res.TASK, Cap.ASSIGN))
        assertTrue(DiagnosticsFix.guardFor(s, actor(MGR, Role.MANAGER), WID) is PolicyResult.Allowed)
    }

    @Test fun roleAccountantAudit() {
        val s = session(Role.ACCOUNTANT)
        val menu = allScreens.filter { it.showInDrawer && canOpen(s, it.route) }.map { it.route }
        assertTrue(Routes.FINANCE in menu && Routes.AUDIT in menu)
        assertFalse(Routes.PUMPING in menu && Routes.EMPLOYEES in menu)
        assertTrue(allowed(Role.ACCOUNTANT, Res.ACCOUNT_ENTRY, Cap.CREATE))
        assertFalse(allowed(Role.ACCOUNTANT, Res.DEPOSIT, Cap.DEPOSIT))
        assertFalse(allowed(Role.ACCOUNTANT, Res.WELL_SETTINGS, Cap.EDIT))
        assertTrue(DiagnosticsFix.guardFor(s, actor(ACC, Role.ACCOUNTANT), WID) is PolicyResult.Denied)
    }

    @Test fun roleTreasurerAudit() {
        val s = session(Role.TREASURER)
        assertTrue(canOpen(s, Routes.VOUCHERS) && canOpen(s, Routes.FINANCE))
        assertTrue(allowed(Role.TREASURER, Res.WATER_VOUCHER, Cap.CREATE))
        assertTrue(allowed(Role.TREASURER, Res.DEPOSIT, Cap.DEPOSIT))
        assertFalse(allowed(Role.TREASURER, Res.EXPENSE, Cap.CREATE))
        assertFalse(allowed(Role.TREASURER, Res.FINANCIAL_VOUCHER, Cap.APPROVE))
        assertTrue(DiagnosticsFix.guardFor(s, actor(TRS, Role.TREASURER), WID) is PolicyResult.Denied)
    }

    @Test fun roleOperatorAudit() {
        val s = session(Role.OPERATOR)
        assertTrue(canOpen(s, Routes.PUMPING) && canOpen(s, Routes.MAINTENANCE))
        assertFalse(canOpen(s, Routes.FINANCE))
        assertTrue(DiagnosticsFix.guardFor(s, actor(OPR, Role.OPERATOR), WID) is PolicyResult.Denied)
    }

    @Test fun roleAuditorAudit() {
        val s = session(Role.AUDITOR)
        assertTrue(canOpen(s, Routes.AUDIT) && canOpen(s, Routes.FINANCE))
        assertFalse(canOpen(s, Routes.PUMPING))
        assertTrue(allowed(Role.AUDITOR, Res.REPORT, Cap.PRINT))
        assertTrue(DiagnosticsFix.guardFor(s, actor(AUD, Role.AUDITOR), WID) is PolicyResult.Denied)
    }

    @Test fun roleDeveloperAudit() {
        val s = session(Role.DEVELOPER)
        assertTrue(canOpen(s, Routes.DEVELOPER))
        assertFalse(canOpen(s, Routes.FINANCE))
        assertFalse(canOpen(s, Routes.VOUCHERS))
        assertFalse(allowed(Role.DEVELOPER, Res.WATER_VOUCHER, Cap.CREATE))
    }

    // ===================== الأزرار / التنقل / طبقة البيانات =====================

    @Test fun everyScreenHasExplicitViewCapabilityAndRoutesAreValid() {
        val screens: List<ScreenDef> = allScreens
        screens.forEach { s ->
            assertTrue("${s.route} بلا قدرة VIEW", CentralPermissions.screenViewResources(s.route).isNotEmpty())
        }
        roleRoutes.values.flatten().toSet().forEach { r ->
            assertNotNull("مسار غير معرّف: $r", screenDef(r))
        }
    }

    @Test fun actionButtonsAreRegisteredAndGuarded() {
        val labels = listOf("إنشاء سند مياه", "تسجيل قبض", "إصدار إيصال قبض", "اعتماد", "رفض الطلب مع السبب",
            "تنفيذ الصرف المعتمد (المحصّل)", "إثبات الاستلام الفعلي وإضافة المخزون", "تسجيل الإيداع الفعلي",
            "إعداد تقرير رقابي", "طباعة التقرير", "تصدير التقرير", "إصلاح", "فحص", "تسوية العهدة",
            "مطابقة رصيد", "إغلاق ومطابقة", "إضافة قيد محاسبي")
        labels.forEach { l ->
            assertTrue("زر غير مسجّل: $l", CentralPermissions.buttonPermissions.containsKey(l))
        }
        assertEquals(Res.WELL_SETTINGS to Cap.MANAGE_SETTINGS, CentralPermissions.buttonPermissions["إصلاح"])
        assertEquals(Res.WATER_VOUCHER to Cap.CREATE, CentralPermissions.buttonPermissions["إنشاء سند مياه"])
        assertFalse(CentralPermissions.buttonPermissions.containsKey("حفظ السند وتسجيل الدفعة قبل الاعتماد"))
    }

    @Test fun navigationLandsOnRoleBoardNotRandomHome() {
        operationalRoles.forEach { r ->
            assertEquals(Routes.DASHBOARD, landingRouteFor(r, WID, 1))
            assertTrue(canOpen(session(r), landingRouteFor(r, WID, 1)))
        }
        assertEquals(Routes.DEVELOPER, landingRouteFor(Role.DEVELOPER, null, 0))
        assertEquals(Routes.WELL_PICKER, landingRouteFor(Role.MANAGER, null, 2))
        assertEquals(Routes.NO_MEMBERSHIP, landingRouteFor(Role.MANAGER, null, 0))
    }

    @Test fun dataLayerRoundTripAndNoDemoData() {
        val b = initialState()
        assertTrue(b.vouchers.isEmpty() && b.payments.isEmpty() && b.beneficiaries.isEmpty())
        assertTrue(b.invoices.isEmpty() && b.accountingEntries.isEmpty() && b.deposits.isEmpty())
        assertTrue(b.pettyCashFunds.isEmpty() && b.pumpingSessions.isEmpty() && b.supplyOrders.isEmpty())
        assertTrue(b.auditReports.isEmpty() && b.operationReports.isEmpty() && b.statements.isEmpty())
        // كل الكيانات تحمل wellId
        val entityFields = listOf("vouchers", "payments", "pumpingSessions", "deliveries", "expenses",
            "purchases", "suppliers", "inventoryItems", "stockMovements", "shifts", "auditNotes",
            "maintenanceRecords", "deposits", "accountingEntries", "invoices", "statements",
            "supplyOrders", "pettyCashFunds", "pettyCashMovements", "meterReadings",
            "equipmentStatuses", "operationReports", "auditReports")
        val model = AppState::class.java
        entityFields.forEach { f -> assertNotNull("حقل ناقص: $f", model.getDeclaredMethod("get" + f.replaceFirstChar { it.uppercase() })) }
    }

    @Test fun rejectOnlyPendingVoucherAndRejectedFilterExists() {
        val s = rich()
        val pending = voucher("R1", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        assertTrue(checkReject(s, pending, actor(MGR, Role.MANAGER)) is PolicyResult.Allowed)
        val approved = pending.copy(status = VoucherStatus.APPROVED)
        assertTrue(checkReject(s, approved, actor(MGR, Role.MANAGER)) is PolicyResult.Denied)
        assertEquals("مرفوض", VoucherStatus.REJECTED.label())
    }

    @Test fun repositoryGuardBlocksDuplicateKeyAndUnauthorized() {
        val s = session(Role.OPERATOR)
        assertTrue(RepositoryGuard.evaluate(s, actor(OPR, Role.OPERATOR), Res.PUMPING, Cap.EXECUTE, WID, "k").allowed)
        assertFalse(RepositoryGuard.evaluate(s, actor(OPR, Role.OPERATOR), Res.FUND, Cap.DISBURSE, WID, "k2").allowed)
        val withKey = s.copy(executedTransactionIds = listOf("dup"))
        val d = RepositoryGuard.evaluate(withKey, actor(OPR, Role.OPERATOR), Res.PUMPING, Cap.EXECUTE, WID, "dup")
        assertFalse(d.allowed); assertTrue(d.duplicate)
    }
}
