package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/** المرحلة الثانية — صلاحيات المدير العام / مدير المشروع. */
class ManagerPhase2Test {

    private val MGR = "U-MGR"; private val ACC = "U-ACC"; private val TRS = "U-TRS"
    private val OPR = "U-OPR"; private val WID = WELL_ID

    private fun base() = seededTestState()
    private fun stateFor(role: Role): AppState =
        base().copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WID))
    private fun actor(id: String, role: Role) = Actor(id, id, role, WID)

    private fun voucher(id: String, type: VoucherType, creatorId: String, creatorRole: Role,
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

    // ---------- 1) الواجهات ----------

    @Test fun managerSeesOnlyHisScreens() {
        val s = stateFor(Role.MANAGER)
        val menu = allScreens.filter { it.showInDrawer && canOpen(s, it.route) }.map { it.route }
        listOf(Routes.DASHBOARD, Routes.WELLS, Routes.EMPLOYEES, Routes.INVITES,
            Routes.BENEFICIARIES, Routes.VOUCHERS, Routes.PUMPING, Routes.FINANCE,
            Routes.AUDIT, Routes.NOTIFICATIONS).forEach { assertTrue("$it مفقود", it in menu) }
        assertFalse(Routes.DEVELOPER in menu)
        assertEquals(roleRoutes[Role.MANAGER]!!.filter { r -> allScreens.first { it.route == r }.showInDrawer }.toSet(), menu.toSet())
    }

    @Test fun createWaterVoucherButtonIsHiddenFromManager() {
        val s = stateFor(Role.MANAGER)
        assertFalse(CentralPermissions.buttonAllowed(s, "إنشاء سند مياه"))
        assertFalse(CentralPermissions.buttonAllowed(s, "سند مياه جديد"))
        assertFalse(CentralPermissions.buttonAllowed(s, "معاينة المسودة"))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.EDIT))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.ARCHIVE))
        assertTrue(CentralPermissions.buttonAllowed(stateFor(Role.TREASURER), "إنشاء سند مياه"))
    }

    @Test fun managerIsNotMergedWithOtherRoles() {
        val r = Role.MANAGER
        assertFalse(allowed(r, Res.FUND, Cap.COLLECT))       // لا تحصيل نقدي
        assertFalse(allowed(r, Res.FUND, Cap.DISBURSE))      // لا صرف نقدي
        assertFalse(allowed(r, Res.FUND, Cap.EXECUTE))       // لا تغيير رصيد يدوي
        assertFalse(allowed(r, Res.FUND, Cap.RECONCILE))
        assertFalse(allowed(r, Res.PUMPING, Cap.EXECUTE))    // لا ضخ بدل المشغّل
        assertFalse(allowed(r, Res.ACCOUNT_ENTRY, Cap.CREATE)) // لا قيود محاسبية
        assertFalse(allowed(r, Res.ACCOUNT_ENTRY, Cap.EDIT))
        assertFalse(allowed(r, Res.FINANCIAL_VOUCHER, Cap.EXECUTE))
        assertTrue(allowed(r, Res.FUND, Cap.VIEW))
        assertTrue(allowed(r, Res.PUMPING, Cap.VIEW))
        assertTrue(allowed(r, Res.TASK, Cap.ASSIGN))
        assertTrue(allowed(r, Res.REPORT, Cap.EXPORT))
    }

    // ---------- 2) سند المياه ----------

    @Test fun onlyTreasurerCreatesAndApprovesWaterVoucher() {
        val s = base()
        assertTrue(checkCreateVoucher(s, TRS, Role.TREASURER, WID, VoucherType.WATER) is PolicyResult.Allowed)
        assertTrue(checkCreateVoucher(s, MGR, Role.MANAGER, WID, VoucherType.WATER) is PolicyResult.Denied)
        val v = voucher("W1", VoucherType.WATER, TRS, Role.TREASURER)
        val sv = s.copy(vouchers = listOf(v))
        assertTrue(checkApproval(sv, v, TRS, Role.TREASURER) is PolicyResult.Allowed)
        assertTrue(checkApproval(sv, v, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(sv, v, ACC, Role.ACCOUNTANT) is PolicyResult.Denied)
    }

    @Test fun pumpingDoesNotStartOnCreationOnlyAfterApproval() {
        val s = base()
        val created = voucher("W2", VoucherType.WATER, TRS, Role.TREASURER)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), created) is PolicyResult.Denied)
        val approved = created.copy(status = VoucherStatus.APPROVED)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), approved) is PolicyResult.Allowed)
        val assignedToOther = approved.copy(assignedOperatorId = "U-OPR2")
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), assignedToOther) is PolicyResult.Denied)
        val assigned = approved.copy(assignedOperatorId = OPR)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), assigned) is PolicyResult.Allowed)
        assertTrue(checkPumpingPermission(s, actor(MGR, Role.MANAGER), assigned) is PolicyResult.Denied)
    }

    @Test fun managerCannotModifyWaterVoucherFinancialDataAfterApproval() {
        val s = base()
        val approved = voucher("W3", VoucherType.WATER, TRS, Role.TREASURER, VoucherStatus.APPROVED)
        assertFalse(canManageWaterVoucher(Role.MANAGER))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.EDIT))
        assertTrue(checkApproval(s.copy(vouchers = listOf(approved)), approved, MGR, Role.MANAGER) is PolicyResult.Denied)
    }

    // ---------- 3) طلبات الاعتماد ----------

    @Test fun pendingFinancialApprovalsBelongingToManagerAppear() {
        val byAccountant = voucher("F1", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        val byTreasurer = voucher("W4", VoucherType.WATER, TRS, Role.TREASURER)
        val byManager = voucher("F2", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        val all = listOf(byAccountant, byTreasurer, byManager)
        val forManager = all.filter {
            it.status == VoucherStatus.PENDING && approverRoleFor(it.type, it.creatorRole) == Role.MANAGER
        }
        assertEquals(setOf("F1"), forManager.map { it.id }.toSet())
        assertFalse(forManager.any { it.createdBy == MGR })
    }

    @Test fun managerCannotApproveHisOwnRequest() {
        val v = voucher("F3", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        val s = base().copy(vouchers = listOf(v))
        val check = checkApproval(s, v, MGR, Role.MANAGER)
        assertTrue(check is PolicyResult.Denied)
        assertTrue((check as PolicyResult.Denied).reason.contains("نفسه"))
        assertTrue(checkApproval(s, v, ACC, Role.ACCOUNTANT) is PolicyResult.Allowed)
    }

    @Test fun managerRejectsWithReasonOnlyForOthersRequests() {
        val s = base()
        val byAccountant = voucher("F4", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        val own = voucher("F5", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        assertTrue(checkReject(s, byAccountant, actor(MGR, Role.MANAGER)) is PolicyResult.Allowed)
        assertTrue(checkReject(s, own, actor(MGR, Role.MANAGER)) is PolicyResult.Denied)
        assertTrue(checkReject(s, byAccountant, actor(OPR, Role.OPERATOR)) is PolicyResult.Denied)
    }

    @Test fun dualSignatureRequiredBeforeExecutionAndBothRecordedSeparately() {
        val s = base()
        val v = voucher("F6", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT, VoucherStatus.APPROVED)
            .copy(approverId = MGR, approverName = "مدير", approverRole = Role.MANAGER)
        // بدون التوقيع الثاني: التنفيذ مرفوض
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), v) is PolicyResult.Denied)
        // التوقيع الثاني يجب أن يكون حساباً مستقلاً بدور المنشئ (محاسب)
        val second = User("U-ACC2", "محاسب ثان", "0500000013", "0500000013", STAFF_PASSWORD_HASH, createdAt = 1L)
        val m2 = Membership("M-ACC2", "U-ACC2", ORG_ID, WID, Role.ACCOUNTANT, createdAt = 1L)
        val s2 = s.copy(vouchers = listOf(v), users = s.users + second, memberships = s.memberships + m2)
        assertTrue(checkCoApproval(s2, actor("U-ACC2", Role.ACCOUNTANT), v) is PolicyResult.Allowed)
        assertTrue(checkCoApproval(s2, actor(MGR, Role.MANAGER), v) is PolicyResult.Denied) // نفس المعتمد الأول
        assertTrue(checkCoApproval(s2, actor(ACC, Role.ACCOUNTANT), v) is PolicyResult.Denied) // نفس المنشئ
        val out = VoucherExecution.coApprove(s2, "F6", actor("U-ACC2", Role.ACCOUNTANT), 4000L)
        assertTrue(out is ExecutionOutcome.Success)
        val next = (out as ExecutionOutcome.Success).state
        val nv = next.vouchers.first()
        assertEquals("U-ACC2", nv.coApproverId)
        assertEquals(MGR, nv.approverId)
        assertTrue(nv.auditTrail.any { it.detail.contains("التوقيع الثاني") })
        assertTrue(checkDisbursementExecution(next, actor(TRS, Role.TREASURER), nv) is PolicyResult.Allowed)
        assertTrue(checkCoApproval(next, actor("U-ACC2", Role.ACCOUNTANT), nv) is PolicyResult.Denied)
    }

    @Test fun managerCannotCollectOrDisburseCash() {
        val s = stateFor(Role.MANAGER)
        val v = voucher("F7", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT, VoucherStatus.APPROVED,
            coApproverId = "U-ACC2")
        assertTrue(CentralPermissions.require(s, s.actor(), Res.FUND, Cap.COLLECT, WID) is PolicyResult.Denied)
        assertTrue(CentralPermissions.require(s, s.actor(), Res.FUND, Cap.DISBURSE, WID) is PolicyResult.Denied)
        assertTrue(checkDisbursementExecution(s, s.actor(), v) is PolicyResult.Denied)
        assertFalse(allowed(Role.MANAGER, Res.FINANCIAL_VOUCHER, Cap.EXECUTE))
    }

    @Test fun executedFinancialOperationCannotBeModifiedWithoutCorrection() {
        val executed = voucher("F8", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT,
            VoucherStatus.EXECUTED, coApproverId = "U-ACC2")
        assertTrue(checkApproval(base(), executed, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertFalse(allowed(Role.MANAGER, Res.FINANCIAL_VOUCHER, Cap.EXECUTE))
        assertFalse(financialRecordsPreserved(
            base().copy(vouchers = listOf(executed)),
            base().copy(vouchers = emptyList())))
    }

    @Test fun managerButtonsHaveExplicitPermissions() {
        listOf("مراجعة الطلب", "رفض الطلب مع السبب", "عرض سجل التعديلات",
            "عرض المرفقات", "عرض حالة التنفيذ", "التوقيع الثاني للاعتماد",
            "التفاصيل", "سجل التدقيق", "إدارة دعوات المديرين", "الإعدادات وإعادة الضبط")
            .forEach { assertTrue("زر بلا صلاحية: $it", CentralPermissions.buttonPermissions.containsKey(it)) }
    }
}
