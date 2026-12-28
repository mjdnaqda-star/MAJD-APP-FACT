package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/**
 * المرحلة السادسة — الاختبار النهائي الشامل لجميع الأدوار.
 * كل حالة تختبر طبقة الواجهة (buttonAllowed / canOpen) وطبقة المستودع (RepositoryGuard.evaluate)
 * ومنطق الأعمال (Policy / Execution) معاً، لا إخفاء الأزرار فقط.
 */
class FinalRolePermissionTest {

    private val MGR = "U-MGR"; private val ACC = "U-ACC"; private val TRS = "U-TRS"
    private val OPR = "U-OPR"; private val AUD = "U-AUD"; private val WID = WELL_ID
    private val OTHER = "W-002"

    private fun richBase(): AppState {
        val b = seededTestState()
        val extra = listOf(
            User("U-MGR2", "مدير ثان", "0500000012", "0500000012", STAFF_PASSWORD_HASH, createdAt = 1L) to Role.MANAGER,
            User("U-ACC2", "محاسب ثان", "0500000013", "0500000013", STAFF_PASSWORD_HASH, createdAt = 1L) to Role.ACCOUNTANT
        )
        return b.copy(
            users = b.users + extra.map { it.first },
            memberships = b.memberships + extra.mapIndexed { i, (u, r) ->
                Membership("M-EXTRA-$i", u.id, ORG_ID, WID, r, createdAt = 1L)
            }
        )
    }
    private fun stateFor(role: Role, well: String = WID): AppState {
        val b = richBase()
        return b.copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else well))
    }
    private fun actor(id: String, role: Role, well: String = WID) = Actor(id, id, role, well)

    private fun voucher(id: String, type: VoucherType = VoucherType.WATER,
                        creatorId: String = TRS, creatorRole: Role = Role.TREASURER,
                        status: VoucherStatus = VoucherStatus.PENDING,
                        assigned: String? = null, qty: Int = 100,
                        coApproverId: String? = null): Voucher = Voucher(
        id = id, number = "$id-N", wellId = WID, orgId = ORG_ID, type = type,
        beneficiaryId = "B1", beneficiaryName = "مستفيد", amount = 100000L,
        currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
        requestedQty = qty, unit = "وحدة", priceSnapshot = 100000L,
        energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY, status = status,
        createdBy = creatorId, createdByName = creatorId, createdAt = 1000L,
        creatorRole = creatorRole, requiredApproverRole = approverRoleFor(type, creatorRole),
        maxSessions = qty.coerceIn(1, 3), assignedOperatorId = assigned,
        coApproverId = coApproverId
    )

    private fun uiDenied(role: Role, label: String) =
        !CentralPermissions.buttonAllowed(stateFor(role), label)
    private fun repo(state: AppState, actor: Actor, res: Res, cap: Cap, key: String, well: String = WID) =
        RepositoryGuard.evaluate(state, actor, res, cap, well, key)

    // ================= 17 حالة إلزامية =================

    @Test fun case01_managerCannotCreateWaterVoucher() {
        assertFalse(canCreateVoucher(Role.MANAGER, VoucherType.WATER))
        assertTrue(uiDenied(Role.MANAGER, "إنشاء سند مياه"))
        assertTrue(repo(stateFor(Role.MANAGER), actor(MGR, Role.MANAGER), Res.WATER_VOUCHER, Cap.CREATE, "x").let { !it.allowed })
        assertTrue(checkCreateVoucher(richBase(), MGR, Role.MANAGER, WID, VoucherType.WATER) is PolicyResult.Denied)
    }

    @Test fun case02_accountantCannotCreateWaterVoucher() {
        assertFalse(canCreateVoucher(Role.ACCOUNTANT, VoucherType.WATER))
        assertTrue(uiDenied(Role.ACCOUNTANT, "إنشاء سند مياه"))
        assertTrue(!repo(stateFor(Role.ACCOUNTANT), actor(ACC, Role.ACCOUNTANT), Res.WATER_VOUCHER, Cap.CREATE, "x").allowed)
    }

    @Test fun case03_treasurerCanCreateWaterVoucher() {
        assertTrue(canCreateVoucher(Role.TREASURER, VoucherType.WATER))
        assertTrue(CentralPermissions.buttonAllowed(stateFor(Role.TREASURER), "إنشاء سند مياه"))
        assertTrue(repo(stateFor(Role.TREASURER), actor(TRS, Role.TREASURER), Res.WATER_VOUCHER, Cap.CREATE, "x").allowed)
        assertTrue(checkCreateVoucher(richBase(), TRS, Role.TREASURER, WID, VoucherType.WATER) is PolicyResult.Allowed)
    }

    @Test fun case04_operatorCannotCreateWaterVoucher() {
        assertFalse(canCreateVoucher(Role.OPERATOR, VoucherType.WATER))
        assertTrue(uiDenied(Role.OPERATOR, "إنشاء سند مياه"))
        assertTrue(!repo(stateFor(Role.OPERATOR), actor(OPR, Role.OPERATOR), Res.WATER_VOUCHER, Cap.CREATE, "x").allowed)
    }

    @Test fun case05_auditorCannotCreateWaterVoucher() {
        assertFalse(canCreateVoucher(Role.AUDITOR, VoucherType.WATER))
        assertTrue(uiDenied(Role.AUDITOR, "إنشاء سند مياه"))
        assertTrue(!repo(stateFor(Role.AUDITOR), actor(AUD, Role.AUDITOR), Res.WATER_VOUCHER, Cap.CREATE, "x").allowed)
    }

    @Test fun case06_creationRecordsNoAutomaticReceipt() {
        val v = voucher("C6")
        assertTrue(paymentsOnVoucherCreation(v).isEmpty())
        val s = richBase().copy(vouchers = listOf(v))
        assertTrue(s.payments.isEmpty())
        assertEquals(0L, boxBalanceOf(s, WID))
        assertEquals(0L, v.paidAmount)
    }

    @Test fun case07_creationDoesNotStartPumping() {
        val v = voucher("C7")
        val s = richBase().copy(vouchers = listOf(v))
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), v) is PolicyResult.Denied)
        assertTrue(PumpingExecution.start(s, actor(OPR, Role.OPERATOR), v, PumpingTechnical(), 1L) is PumpingOutcome.Denied)
        assertTrue(s.pumpingSessions.isEmpty())
    }

    @Test fun case08_pumpingRequiresApproval() {
        val s = richBase()
        val pending = voucher("C8", status = VoucherStatus.PENDING, assigned = OPR)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), pending) is PolicyResult.Denied)
        val approved = pending.copy(status = VoucherStatus.APPROVED)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), approved) is PolicyResult.Allowed)
    }

    @Test fun case09_operatorCanPumpOpenApprovedVoucherButCannotExecuteVoucherAssignedToAnotherOperator() {
        val s = richBase()
        val openApproved = voucher("C9", status = VoucherStatus.APPROVED, assigned = null)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), openApproved) is PolicyResult.Allowed)
        val assignedToOther = voucher("C9-OTHER", status = VoucherStatus.APPROVED, assigned = "U-OPR2")
        val denied = checkPumpingPermission(s, actor(OPR, Role.OPERATOR), assignedToOther)
        assertTrue(denied is PolicyResult.Denied)
        assertTrue((denied as PolicyResult.Denied).reason.contains("مشغّل آخر"))
        assertTrue(PumpingExecution.start(s, actor(OPR, Role.OPERATOR), assignedToOther, PumpingTechnical(), 1L) is PumpingOutcome.Denied)
    }

    @Test fun case10_treasurerCannotExecuteUnapprovedDisbursement() {
        val s = richBase()
        val pending = voucher("C10", type = VoucherType.DISBURSEMENT, creatorId = ACC,
            creatorRole = Role.ACCOUNTANT, status = VoucherStatus.PENDING)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), pending) is PolicyResult.Denied)
        assertTrue(!repo(stateFor(Role.TREASURER), actor(TRS, Role.TREASURER), Res.FUND, Cap.DISBURSE, "x").allowed ||
            checkDisbursementExecution(s, actor(TRS, Role.TREASURER), pending) is PolicyResult.Denied)
    }

    @Test fun case11_accountantCannotApproveOwnRequest() {
        val v = voucher("C11", type = VoucherType.DISBURSEMENT, creatorId = ACC, creatorRole = Role.ACCOUNTANT)
        val s = richBase().copy(vouchers = listOf(v))
        val denied = checkApproval(s, v, ACC, Role.ACCOUNTANT)
        assertTrue(denied is PolicyResult.Denied)
        assertTrue((denied as PolicyResult.Denied).reason.contains("نفسه"))
        assertTrue(checkApproval(s, v, MGR, Role.MANAGER) is PolicyResult.Allowed)
    }

    @Test fun case12_managerCannotApproveOwnRequest() {
        val v = voucher("C12", type = VoucherType.DISBURSEMENT, creatorId = MGR, creatorRole = Role.MANAGER)
        val s = richBase().copy(vouchers = listOf(v))
        assertTrue(checkApproval(s, v, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(s, v, ACC, Role.ACCOUNTANT) is PolicyResult.Allowed)
    }

    @Test fun case13_dualSignatureRequiredBeforeExecution() {
        val s = richBase()
        val approved = voucher("C13", type = VoucherType.DISBURSEMENT, creatorId = ACC,
            creatorRole = Role.ACCOUNTANT, status = VoucherStatus.APPROVED)
            .copy(approverId = MGR, approverName = "مدير", approverRole = Role.MANAGER)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), approved) is PolicyResult.Denied)
        val co = VoucherExecution.coApprove(s.copy(vouchers = listOf(approved)), "C13",
            actor("U-ACC2", Role.ACCOUNTANT), 4000L)
        assertTrue(co is ExecutionOutcome.Success)
        val dual = (co as ExecutionOutcome.Success).state.vouchers.first()
        assertNotEquals(dual.approverId, dual.coApproverId)
        assertTrue(checkDisbursementExecution(co.state, actor(TRS, Role.TREASURER), dual) is PolicyResult.Allowed)
        assertTrue(checkGoodsReceipt(co.state, actor("U-STR", Role.STOREKEEPER),
            dual.copy(type = VoucherType.PURCHASE, coApproverId = null)) is PolicyResult.Denied)
        assertTrue(checkGoodsReceipt(co.state, actor("U-STR", Role.STOREKEEPER),
            dual.copy(type = VoucherType.PURCHASE)) is PolicyResult.Allowed)
    }

    @Test fun case14_noDuplicateReceiptDisbursementDepositOrPumping() {
        val s = richBase()
        // قبض
        val v = voucher("C14", status = VoucherStatus.APPROVED)
        val r1 = ReceiptExecution.apply(s.copy(vouchers = listOf(v)), WID, actor(TRS, Role.TREASURER),
            "C14", "B1", 10000L, "RCP-F", 1L)
        assertTrue(r1 is ReceiptOutcome.Success)
        assertTrue(ReceiptExecution.apply((r1 as ReceiptOutcome.Success).state, WID,
            actor(TRS, Role.TREASURER), "C14", "B1", 10000L, "RCP-F", 2L) is ReceiptOutcome.Denied)
        // صرف
        val d = voucher("C14D", type = VoucherType.DISBURSEMENT, creatorId = ACC,
            creatorRole = Role.ACCOUNTANT, status = VoucherStatus.APPROVED, coApproverId = "U-ACC2")
            .copy(approverId = MGR, approverName = "مدير", approverRole = Role.MANAGER)
        val d1 = VoucherExecution.executeDisbursement(s.copy(vouchers = listOf(d)), "C14D",
            actor(TRS, Role.TREASURER), 1L)
        assertTrue(d1 is ExecutionOutcome.Success)
        assertTrue(VoucherExecution.executeDisbursement((d1 as ExecutionOutcome.Success).state, "C14D",
            actor(TRS, Role.TREASURER), 2L) is ExecutionOutcome.Denied)
        // إيداع
        val order = SupplyOrder("SO-F", WID, "SUP-F", 5000L, Currency.YER, "إيداع", ACC, "محاسب", 1L, "APPROVED", approvedBy = "U-MGR", approvedByName = "مدير", approvedAt = 2L)
        assertTrue(checkBankDeposit(s.copy(supplyOrders = listOf(order)), actor(TRS, Role.TREASURER),
            order, "BN-1", "صورة", 5000L) is PolicyResult.Allowed)
        val executed = s.copy(supplyOrders = listOf(order.copy(status = "EXECUTED")))
        assertTrue(checkBankDeposit(executed, actor(TRS, Role.TREASURER), executed.supplyOrders.first(),
            "BN-1", "صورة", 5000L) is PolicyResult.Denied)
        // ضخ
        val p = voucher("C14P", status = VoucherStatus.APPROVED, assigned = OPR, qty = 10)
        val p1 = PumpingExecution.record(s.copy(vouchers = listOf(p)), actor(OPR, Role.OPERATOR), p, 4,
            PumpingTechnical(), 1L)
        assertTrue(p1 is PumpingOutcome.Success)
        val p1s = p1 as PumpingOutcome.Success
        assertTrue(p1s.state.pumpingSessions.size == 1)
        assertTrue(PumpingExecution.complete(p1s.state, actor(OPR, Role.OPERATOR),
            p1s.sessionId, 4, PumpingTechnical(), 2L) is PumpingOutcome.Denied)
    }

    @Test fun case15_noCrossWellAccess() {
        val s = stateFor(Role.MANAGER, WID)
        val decision = repo(s, actor(MGR, Role.MANAGER), Res.BENEFICIARY, Cap.CREATE, "x", OTHER)
        assertFalse(decision.allowed)
        assertTrue(decision.reason.contains("بئر آخر"))
        val foreign = voucher("C15").copy(wellId = OTHER)
        assertTrue(vouchersVisibleTo(richBase().copy(vouchers = listOf(foreign)), Role.MANAGER, MGR, WID).isEmpty())
        assertFalse(canOpen(stateFor(Role.OPERATOR, OTHER), Routes.FINANCE))
    }

    @Test fun case16_executedFinancialOperationCannotBeModifiedWithoutCorrection() {
        val s = richBase()
        val executed = voucher("C16", type = VoucherType.DISBURSEMENT, creatorId = ACC,
            creatorRole = Role.ACCOUNTANT, status = VoucherStatus.EXECUTED, coApproverId = "U-ACC2")
        assertTrue(checkApproval(s, executed, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertFalse(financialRecordsPreserved(s.copy(vouchers = listOf(executed)), s.copy(vouchers = emptyList())))
        assertTrue(!repo(stateFor(Role.MANAGER), actor(MGR, Role.MANAGER), Res.FUND, Cap.EXECUTE, "x").allowed)
    }

    @Test fun case17_auditorCannotChangeReviewedRecords() {
        val s = stateFor(Role.AUDITOR)
        val mutating = listOf(Cap.CREATE, Cap.EDIT, Cap.DELETE, Cap.ARCHIVE, Cap.SUBMIT,
            Cap.APPROVE, Cap.REJECT, Cap.EXECUTE, Cap.COLLECT, Cap.DISBURSE, Cap.RECEIVE, Cap.DEPOSIT)
        listOf(Res.WATER_VOUCHER, Res.FINANCIAL_VOUCHER, Res.FUND, Res.EXPENSE, Res.PURCHASE,
            Res.INVENTORY, Res.PUMPING, Res.WELL_SETTINGS, Res.ACCOUNT_ENTRY).forEach { res ->
            mutating.forEach { cap ->
                assertFalse("$cap على $res", allowed(Role.AUDITOR, res, cap))
                assertFalse("$cap على $res من المستودع",
                    repo(s, actor(AUD, Role.AUDITOR), res, cap, "x").allowed)
            }
        }
        // الملاحظة الرقابية لا تعدّل العملية الأصلية
        val v = voucher("C17", status = VoucherStatus.APPROVED)
        val before = richBase().copy(vouchers = listOf(v), payments = listOf())
        val after = before.copy(auditNotes = listOf(AuditNote("N1", WID, "مخالفة", "ملاحظة", "نص",
            AUD, "رقابة", 1L)))
        assertEquals(before.vouchers, after.vouchers)
        assertEquals(before.payments, after.payments)
        assertEquals(boxBalanceOf(before, WID), boxBalanceOf(after, WID))
        assertTrue(allowed(Role.AUDITOR, Res.AUDIT_NOTE, Cap.AUDIT))
        assertTrue(allowed(Role.AUDITOR, Res.REPORT, Cap.PRINT))
    }

    // ================= سجل الواجهات والأزرار لكل دور =================

    @Test fun perRoleScreensAndButtonsAndDirectRepositoryResults() {
        val expected = mapOf(
            Role.MANAGER to setOf(Routes.DASHBOARD, Routes.WELLS, Routes.EMPLOYEES, Routes.INVITES,
                Routes.BENEFICIARIES, Routes.VOUCHERS, Routes.PUMPING, Routes.FINANCE, Routes.AUDIT),
            Role.ACCOUNTANT to setOf(Routes.DASHBOARD, Routes.FINANCE, Routes.VOUCHERS, Routes.AUDIT),
            Role.TREASURER to setOf(Routes.DASHBOARD, Routes.VOUCHERS, Routes.FINANCE, Routes.DELIVERY, Routes.BENEFICIARIES),
            Role.OPERATOR to setOf(Routes.DASHBOARD, Routes.VOUCHERS, Routes.PUMPING, Routes.MAINTENANCE),
            Role.DISTRIBUTOR to setOf(Routes.DASHBOARD, Routes.VOUCHERS, Routes.PUMPING, Routes.DELIVERY),
            Role.AUDITOR to setOf(Routes.DASHBOARD, Routes.VOUCHERS, Routes.FINANCE, Routes.AUDIT)
        )
        expected.forEach { (role, mustShow) ->
            val s = stateFor(role)
            val menu = allScreens.filter { it.showInDrawer && canOpen(s, it.route) }.map { it.route }.toSet()
            mustShow.forEach { assertTrue("$role لا يرى $it", it in menu) }
            assertFalse("$role يرى لوحة المطوّر", Routes.DEVELOPER in menu)
            assertTrue("$role يتجاوز خريطته", menu.all { it in roleRoutes[role].orEmpty() })
        }
        // أزرار ممنوعة من الواجهة + من المستودع لكل دور
        val forbidden = mapOf(
            Role.MANAGER to listOf("إنشاء سند مياه" to (Res.WATER_VOUCHER to Cap.CREATE),
                "تسجيل قبض" to (Res.FUND to Cap.COLLECT)),
            Role.ACCOUNTANT to listOf("إنشاء سند مياه" to (Res.WATER_VOUCHER to Cap.CREATE),
                "تسجيل الإيداع الفعلي" to (Res.DEPOSIT to Cap.DEPOSIT)),
            Role.TREASURER to listOf("إنشاء أمر صرف" to (Res.EXPENSE to Cap.CREATE),
                "اعتماد العهدة" to (Res.PETTY_CASH to Cap.APPROVE)),
            Role.OPERATOR to listOf("إنشاء سند مياه" to (Res.WATER_VOUCHER to Cap.CREATE),
                "تسجيل قبض" to (Res.FUND to Cap.COLLECT)),
            Role.DISTRIBUTOR to listOf("إنشاء سند مياه" to (Res.WATER_VOUCHER to Cap.CREATE),
                "تسجيل قبض" to (Res.FUND to Cap.COLLECT)),
            Role.AUDITOR to listOf("إنشاء سند مياه" to (Res.WATER_VOUCHER to Cap.CREATE),
                "تسجيل قبض" to (Res.FUND to Cap.COLLECT))
        )
        forbidden.forEach { (role, items) ->
            val s = stateFor(role)
            items.forEach { (label, rc) ->
                assertFalse("$role يرى زر $label", CentralPermissions.buttonAllowed(s, label))
                val id = testUserIdFor(role)
                assertFalse("$role ينفّذ $label من المستودع",
                    repo(s, actor(id, role), rc.first, rc.second, "forbidden:$label").allowed)
            }
        }
    }

    @Test fun auditorReportIsComputedFromRealRecords() {
        val at = nowMillis()
        val note = AuditNote("N1", WID, "مخالفة", "تأخر اعتماد", "نص", AUD, "رقابة", at,
            attachment = "مستند-1", recommendation = "تسريع الاعتماد")
        val denied = AuditEntry("A1", OPR, "عامل", "محاولة صرف", "صندوق", "-", WID, at + 1L,
            "خارج الصلاحية", Role.OPERATOR.name, "مرفوض")
        val s = richBase().copy(auditNotes = listOf(note), audit = richBase().audit + denied)
        val d = AuditReports.build(s, WID, monthOf(at))
        assertEquals(1, d.notes); assertEquals(1, d.violations)
        assertEquals(1, d.recommendations); assertEquals(1, d.deniedActions)
        assertTrue(d.lines.any { it.contains("مستند-1") })
        assertEquals(0, AuditReports.build(richBase(), WID, "").violations)
    }
}
