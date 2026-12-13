package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/** المرحلة الثانية — اختبارات الصلاحيات الدقيقة بخمسة حسابات مستقلة. */
class Phase2PermissionsTest {

    private val MGR = "U-MGR"; private val ACC = "U-ACC"; private val TRS = "U-TRS"
    private val OPR = "U-OPR"; private val AUD = "U-AUD"; private val WID = WELL_ID
    private val OTHER_WELL = "W-002"

    private fun stateFor(role: Role): AppState {
        val base = seededTestState()
        return base.copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WID))
    }
    private fun actorOf(role: Role) = stateFor(role).actor()
    private fun actor(id: String, role: Role, well: String = WID) = Actor(id, id, role, well)

    private fun doc(id: String, type: VoucherType, creatorId: String, creatorRole: Role,
                    status: VoucherStatus = VoucherStatus.PENDING, assigned: String? = null,
                    method: PaymentMethod = PaymentMethod.CASH, well: String = WID,
                    coApproverId: String? = null): Voucher = Voucher(
        id = id, number = "$id-N", wellId = well, orgId = ORG_ID, type = type,
        beneficiaryId = null, beneficiaryName = "طرف", amount = 50000L,
        currency = Currency.YER, paymentMethod = method, energy = EnergyType.DIESEL,
        saleMethod = SaleMethod.QUANTITY, status = status, createdBy = creatorId,
        createdByName = creatorId, createdAt = 1000L, creatorRole = creatorRole,
        requiredApproverRole = approverRoleFor(type, creatorRole),
        assignedOperatorId = assigned, itemName = "ديزل", itemQty = 5, itemUnit = "لتر",
        coApproverId = coApproverId
    )

    // ---------- 1) لوحة الدخول والواجهات ----------

    @Test fun eachRoleOpensItsOwnBoardAndOnlyItsScreens() {
        val expected = mapOf(
            Role.MANAGER to "لوحة الإدارة", Role.ACCOUNTANT to "لوحة المحاسبة",
            Role.TREASURER to "لوحة الصندوق", Role.OPERATOR to "لوحة التشغيل",
            Role.DISTRIBUTOR to "لوحة التوزيع",
            Role.AUDITOR to "لوحة التدقيق والرقابة",
            Role.STOREKEEPER to "لوحة المخزن"
        )
        expected.forEach { (role, title) ->
            assertEquals(title, role.boardTitle())
            assertEquals(Routes.DASHBOARD, landingRouteFor(role, WID, 1))
            val s = stateFor(role)
            val menu = allScreens.filter { it.showInDrawer && canOpen(s, it.route) }.map { it.route }
            assertTrue("$role لا يرى لوحته", Routes.DASHBOARD in menu)
            assertTrue("$role يرى واجهات أدوار أخرى", menu.all { it in roleRoutes[role].orEmpty() })
        }
        assertEquals(7, operationalRoles.size)
    }

    @Test fun forbiddenScreensRejectedEvenByDirectRoute() {
        assertFalse(canOpen(stateFor(Role.OPERATOR), Routes.FINANCE))
        assertFalse(canOpen(stateFor(Role.OPERATOR), Routes.EMPLOYEES))
        assertFalse(canOpen(stateFor(Role.ACCOUNTANT), Routes.PUMPING))
        assertFalse(canOpen(stateFor(Role.ACCOUNTANT), Routes.BENEFICIARIES))
        assertFalse(canOpen(stateFor(Role.TREASURER), Routes.INVITES))
        assertFalse(canOpen(stateFor(Role.AUDITOR), Routes.MAINTENANCE))
        operationalRoles.forEach { assertFalse(canOpen(stateFor(it), Routes.DEVELOPER)) }
    }

    // ---------- 2) مصفوفة الصلاحيات الدقيقة ----------

    @Test fun managerCapabilitiesMatchPhaseTwo() {
        val r = Role.MANAGER
        assertTrue(allowed(r, Res.BENEFICIARY, Cap.CREATE))
        assertTrue(allowed(r, Res.BENEFICIARY, Cap.EDIT))
        assertTrue(allowed(r, Res.BENEFICIARY, Cap.ARCHIVE))
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(allowed(r, Res.TASK, Cap.CREATE))          // إسناد المهام
        assertFalse(allowed(r, Res.PUMPING, Cap.EXECUTE))      // دون تزوير سجلات المشغّل
        assertFalse(allowed(r, Res.FUND, Cap.COLLECT))         // لا قبض بصفته أمين الصندوق
        assertFalse(allowed(r, Res.FUND, Cap.DISBURSE))
        assertTrue(allowed(r, Res.FUND, Cap.VIEW))
        assertTrue(allowed(r, Res.EMPLOYEE, Cap.EDIT))
        assertTrue(allowed(r, Res.INVITE, Cap.CREATE))
    }

    @Test fun accountantCapabilitiesMatchPhaseTwo() {
        val r = Role.ACCOUNTANT
        assertTrue(allowed(r, Res.ACCOUNT_ENTRY, Cap.CREATE))
        assertTrue(allowed(r, Res.ACCOUNT_ENTRY, Cap.EDIT))
        assertFalse(allowed(r, Res.FUND, Cap.EDIT))           // مطابقة فقط عبر RECONCILE، بلا تعديل الصندوق
        assertTrue(allowed(r, Res.FUND, Cap.RECONCILE))
        assertTrue(allowed(r, Res.REPORT, Cap.EXPORT))         // إعداد وتصدير وطباعة
        assertTrue(allowed(r, Res.EXPENSE, Cap.APPROVE))       // اعتماد طلبات المدير فقط
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.APPROVE))
        assertFalse(allowed(r, Res.PUMPING, Cap.EXECUTE))
        assertFalse(allowed(r, Res.FUND, Cap.COLLECT))
        assertFalse(allowed(r, Res.FUND, Cap.DISBURSE))
    }

    @Test fun treasurerCapabilitiesMatchPhaseTwo() {
        val r = Role.TREASURER
        assertTrue(allowed(r, Res.FUND, Cap.COLLECT))
        assertTrue(allowed(r, Res.FUND, Cap.DISBURSE))
        assertTrue(allowed(r, Res.DEPOSIT, Cap.CREATE))
        assertFalse(allowed(r, Res.INVENTORY, Cap.RECEIVE)) // الاستلام الفعلي لأمين المخزن
        assertTrue(allowed(Role.STOREKEEPER, Res.INVENTORY, Cap.RECEIVE))
        assertFalse(allowed(r, Res.EXPENSE, Cap.APPROVE))
        assertFalse(allowed(r, Res.PURCHASE, Cap.APPROVE))
        assertFalse(allowed(r, Res.ACCOUNT_ENTRY, Cap.EDIT))
        assertTrue(allowed(r, Res.WATER_VOUCHER, Cap.CREATE))
        assertTrue(allowed(r, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(allowed(r, Res.WATER_VOUCHER, Cap.EXPORT))
        assertTrue(allowed(r, Res.WATER_VOUCHER, Cap.PRINT))
    }

    @Test fun operatorCapabilitiesMatchPhaseTwo() {
        val r = Role.OPERATOR
        assertTrue(allowed(r, Res.PUMPING, Cap.EXECUTE))
        assertTrue(allowed(r, Res.MAINTENANCE, Cap.CREATE))
        assertTrue(allowed(r, Res.TASK, Cap.VIEW))
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.EDIT))
        assertFalse(allowed(r, Res.FUND, Cap.VIEW))
        assertFalse(allowed(r, Res.ACCOUNT_ENTRY, Cap.CREATE))
        assertFalse(allowed(r, Res.FINANCIAL_VOUCHER, Cap.CREATE))
    }

    @Test fun auditorIsReadOnlyExceptAuditNotes() {
        val r = Role.AUDITOR
        Res.entries.forEach { res ->
            assertTrue("$res يجب أن يكون قابلاً للعرض", allowed(r, res, Cap.VIEW))
        }
        assertTrue(allowed(r, Res.AUDIT_NOTE, Cap.CREATE))
        assertTrue(allowed(r, Res.REPORT, Cap.EXPORT))
        listOf(Cap.CREATE, Cap.EDIT, Cap.ARCHIVE, Cap.APPROVE, Cap.REJECT, Cap.EXECUTE,
            Cap.COLLECT, Cap.DISBURSE, Cap.RECEIVE).forEach { cap ->
            assertFalse("الرقابة لا تملك $cap على السندات", allowed(r, Res.FINANCIAL_VOUCHER, cap))
            assertFalse("الرقابة لا تملك $cap على الصندوق", allowed(r, Res.FUND, cap))
        }
    }

    // ---------- 3) رفض العمليات من منطق الأعمال ----------

    @Test fun businessLogicRejectsUnauthorizedOperations() {
        val s = stateFor(Role.ACCOUNTANT)
        assertTrue(requireCapability(s, actorOf(Role.ACCOUNTANT), Res.WATER_VOUCHER, Cap.CREATE) is PolicyResult.Denied)
        assertTrue(requireCapability(s, actorOf(Role.ACCOUNTANT), Res.PUMPING, Cap.EXECUTE) is PolicyResult.Denied)
        assertTrue(requireCapability(s, actorOf(Role.ACCOUNTANT), Res.FUND, Cap.DISBURSE) is PolicyResult.Denied)
        assertTrue(requireCapability(s, actorOf(Role.AUDITOR), Res.FUND, Cap.EDIT) is PolicyResult.Denied)
        assertTrue(requireCapability(s, actorOf(Role.MANAGER), Res.FUND, Cap.COLLECT) is PolicyResult.Denied)
    }

    @Test fun selfApprovalIsRejectedForBothDirections() {
        val byManager = doc("S1", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        val byAccountant = doc("S2", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT)
        val s = seededTestState().copy(vouchers = listOf(byManager, byAccountant))
        assertTrue(checkApproval(s, byManager, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(s, byAccountant, ACC, Role.ACCOUNTANT) is PolicyResult.Denied)
        assertTrue(checkApproval(s, byManager, ACC, Role.ACCOUNTANT) is PolicyResult.Allowed)
        assertTrue(checkApproval(s, byAccountant, MGR, Role.MANAGER) is PolicyResult.Allowed)
        assertFalse(allowed(Role.MANAGER, Res.FUND, Cap.DISBURSE))
    }

    @Test fun operatorCannotPumpUnapprovedOrAssignedToAnotherOperator() {
        val s = seededTestState()
        val unapproved = doc("P1", VoucherType.WATER, TRS, Role.TREASURER,
            status = VoucherStatus.PENDING, assigned = OPR)
        val assignedToOther = doc("P2", VoucherType.WATER, TRS, Role.TREASURER,
            status = VoucherStatus.APPROVED, assigned = "U-OPR2")
        val financial = doc("P3", VoucherType.DISBURSEMENT, MGR, Role.MANAGER,
            status = VoucherStatus.APPROVED, assigned = OPR)
        val good = doc("P4", VoucherType.WATER, TRS, Role.TREASURER,
            status = VoucherStatus.APPROVED, assigned = OPR)
        val openGood = doc("P5", VoucherType.WATER, TRS, Role.TREASURER,
            status = VoucherStatus.APPROVED, assigned = null)
        listOf(unapproved, assignedToOther, financial).forEach {
            assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), it) is PolicyResult.Denied)
        }
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), good) is PolicyResult.Allowed)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), openGood) is PolicyResult.Allowed)
        assertTrue(checkPumpingPermission(s, actor(MGR, Role.MANAGER), good) is PolicyResult.Denied)
    }

    @Test fun treasurerCannotDisburseWithoutApprovedCashVoucher() {
        val s = seededTestState()
        val pending = doc("D1", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        val deferred = doc("D2", VoucherType.DISBURSEMENT, MGR, Role.MANAGER,
            status = VoucherStatus.APPROVED, method = PaymentMethod.DEFERRED)
        val approvedCash = doc("D3", VoucherType.DISBURSEMENT, MGR, Role.MANAGER,
            status = VoucherStatus.APPROVED, coApproverId = "U-MGR2")
        val noSecondSignature = doc("D4", VoucherType.DISBURSEMENT, MGR, Role.MANAGER,
            status = VoucherStatus.APPROVED)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), pending) is PolicyResult.Denied)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), deferred) is PolicyResult.Denied)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), noSecondSignature) is PolicyResult.Denied)
        assertTrue(checkDisbursementExecution(s, actor(TRS, Role.TREASURER), approvedCash) is PolicyResult.Allowed)
        assertTrue(checkDisbursementExecution(s, actor(MGR, Role.MANAGER), approvedCash) is PolicyResult.Denied)
        assertTrue(checkDisbursementExecution(s, actor(AUD, Role.AUDITOR), approvedCash) is PolicyResult.Denied)
    }

    @Test fun auditorCannotModifyOriginalRecords() {
        val s = stateFor(Role.AUDITOR)
        listOf(Res.WATER_VOUCHER, Res.FINANCIAL_VOUCHER, Res.EXPENSE, Res.PURCHASE,
            Res.INVENTORY, Res.FUND, Res.ACCOUNT_ENTRY, Res.BENEFICIARY, Res.EMPLOYEE).forEach { res ->
            assertFalse(requireCapability(s, actorOf(Role.AUDITOR), res, Cap.EDIT) is PolicyResult.Allowed)
            assertFalse(requireCapability(s, actorOf(Role.AUDITOR), res, Cap.CREATE) is PolicyResult.Allowed)
        }
        assertTrue(requireCapability(s, actorOf(Role.AUDITOR), Res.AUDIT_NOTE, Cap.CREATE) is PolicyResult.Allowed)
    }

    // ---------- 4) عزل الآبار ----------

    @Test fun crossWellAccessIsRejected() {
        val other = Well(OTHER_WELL, ORG_ID, "بئر آخر", "W-002", energy = EnergyType.DIESEL,
            saleMethod = SaleMethod.QUANTITY, currency = Currency.YER, pricePerUnit = 100000L,
            unitName = "خزان", createdAt = 1L)
        val s = seededTestState().copy(wells = seededTestState().wells + other)
        val foreignVoucher = doc("X1", VoucherType.WATER, MGR, Role.MANAGER, well = OTHER_WELL)
        val check = requireCapability(s, actor(MGR, Role.MANAGER, WID), Res.WATER_VOUCHER, Cap.VIEW, OTHER_WELL)
        assertTrue(check is PolicyResult.Denied)
        assertTrue((check as PolicyResult.Denied).reason.contains("بئر آخر"))
        assertTrue("سند البئر الآخر يجب ألا يظهر",
            vouchersVisibleTo(s.copy(vouchers = listOf(foreignVoucher)), Role.MANAGER, MGR, WID).isEmpty())
    }

    // ---------- 5) سجل التدقيق ----------

    @Test fun auditEntryCarriesUserRoleTimeAndResult() {
        val e = AuditEntry("A1", MGR, "مدير", "اعتماد", "سند", "V1", WID, 1234L, "تفاصيل",
            Role.MANAGER.name, "مرفوض")
        assertEquals(Role.MANAGER.name, e.actorRole)
        assertEquals("مرفوض", e.result)
        assertEquals(1234L, e.at)
        assertEquals("capabilityReport يغطي الأدوار التشغيلية السبعة", 7,
            capabilityReport().map { it.substringBefore(" |") }.distinct().size)
    }
}
