package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/**
 * المرحلة الأولى (التدقيق الشامل وتصحيح صلاحيات جميع الأدوار).
 * يختبر التصحيحات فعلياً على السياسات والتحويلات الخالصة التي يستدعيها منطق الأعمال والمستودع،
 * لا على إخفاء الأزرار فقط.
 */
class Phase8RoleCorrectionTest {

    private val WID = WELL_ID
    private val OTHER = "W-002"

    private fun state(role: Role): AppState = seededTestState().copy(
        session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WID)
    )
    private fun actor(role: Role) = Actor(testUserIdFor(role), "مستخدم", role, WID)

    private fun voucher(id: String, type: VoucherType = VoucherType.WATER,
                        creator: String = "U-TRS", creatorRole: Role = Role.TREASURER,
                        status: VoucherStatus = VoucherStatus.PENDING,
                        well: String = WID, coApproverId: String? = null): Voucher = Voucher(
        id = id, number = "$id-N", wellId = well, orgId = ORG_ID, type = type,
        beneficiaryId = "B1", beneficiaryName = "مستفيد", amount = 100000L,
        currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
        requestedQty = 10, unit = "وحدة", priceSnapshot = 100000L,
        energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY, status = status,
        createdBy = creator, createdByName = creator, createdAt = 1000L,
        creatorRole = creatorRole, requiredApproverRole = approverRoleFor(type, creatorRole),
        maxSessions = 3, coApproverId = coApproverId,
        itemName = "ديزل", itemQty = 5, itemUnit = "لتر"
    )

    // ===== 1) الأدوار التشغيلية السبعة + نظافة البداية =====

    @Test fun sevenOperationalRolesAndCleanInitialState() {
        assertEquals(7, operationalRoles.size)
        assertTrue(operationalRoles.contains(Role.STOREKEEPER))
        assertTrue(operationalRoles.contains(Role.DISTRIBUTOR))
        assertEquals("أمين المخزن", Role.STOREKEEPER.label())
        assertEquals("لوحة المخزن", Role.STOREKEEPER.boardTitle())
        assertEquals("الموزع", Role.DISTRIBUTOR.label())
        assertEquals("لوحة التوزيع", Role.DISTRIBUTOR.boardTitle())
        assertEquals(operationalRoles.toSet(), Role.entries.toSet() - Role.DEVELOPER - Role.BENEFICIARY)
        // البداية الإنتاجية خالية من أي بيانات تجريبية أو حسابات وهمية
        val clean = initialState()
        assertTrue(clean.organizations.isEmpty() && clean.wells.isEmpty())
        assertTrue(clean.users.isEmpty() && clean.memberships.isEmpty())
        assertTrue(clean.vouchers.isEmpty() && clean.payments.isEmpty())
    }

    @Test fun storekeeperOnlyReceivesAndManagesInventory() {
        val r = Role.STOREKEEPER
        assertTrue(allowed(r, Res.INVENTORY, Cap.VIEW))
        assertTrue(allowed(r, Res.INVENTORY, Cap.RECEIVE))
        assertTrue(allowed(r, Res.INVENTORY, Cap.CREATE))
        assertTrue(allowed(r, Res.INVENTORY, Cap.EDIT))
        assertTrue(allowed(r, Res.PURCHASE, Cap.RECEIVE))
        assertFalse(allowed(r, Res.FUND, Cap.VIEW))
        assertFalse(allowed(r, Res.FUND, Cap.COLLECT))
        assertFalse(allowed(r, Res.FUND, Cap.DISBURSE))
        assertFalse(allowed(r, Res.FINANCIAL_VOUCHER, Cap.APPROVE))
        assertFalse(allowed(r, Res.EXPENSE, Cap.APPROVE))
        assertFalse(allowed(r, Res.PETTY_CASH, Cap.VIEW))
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(r, Res.DEPOSIT, Cap.DEPOSIT))
    }

    @Test fun storekeeperReceiptIsGuardedAtRepositoryLayer() {
        val s = state(Role.STOREKEEPER)
        assertTrue(RepositoryGuard.evaluate(s, actor(Role.STOREKEEPER), Res.INVENTORY, Cap.RECEIVE, WID, "k").allowed)
        assertFalse(RepositoryGuard.evaluate(s, actor(Role.STOREKEEPER), Res.FUND, Cap.DISBURSE, WID, "k2").allowed)
        assertFalse(RepositoryGuard.evaluate(s, actor(Role.STOREKEEPER), Res.INVENTORY, Cap.RECEIVE, OTHER, "k3").allowed)
        // الوصول للواجهة المالية متاح للمخزن عبر قدرة VIEW على المخزون فقط
        assertTrue(canOpen(s, Routes.FINANCE))
        assertFalse(canOpen(s, Routes.PUMPING))
    }

    // ===== 2) تصحيح المدير =====

    @Test fun managerCorrections() {
        val r = Role.MANAGER
        assertTrue(allowed(r, Res.WELL_SETTINGS, Cap.EDIT))
        assertTrue(allowed(r, Res.EMPLOYEE, Cap.MANAGE_USERS))
        assertTrue(allowed(r, Res.BENEFICIARY, Cap.CREATE))
        assertFalse("اعتماد تغيير الجهاز لأمين الصندوق فقط", allowed(r, Res.DEVICE_ACCESS, Cap.APPROVE))
        assertFalse("رفض تغيير الجهاز لأمين الصندوق فقط", allowed(r, Res.DEVICE_ACCESS, Cap.REJECT))
        // سند المياه يُعتمد من أمين الصندوق مباشرة، والمدير لا ينشئ ولا يعتمد سند المياه
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.APPROVE))
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.CREATE))
        assertTrue(allowed(r, Res.WATER_VOUCHER, Cap.VIEW))
        assertFalse(allowed(r, Res.FUND, Cap.COLLECT))
        assertFalse(allowed(r, Res.FUND, Cap.DISBURSE))
        assertFalse(allowed(r, Res.FUND, Cap.EXECUTE))
        assertTrue(allowed(r, Res.EXPENSE, Cap.APPROVE))
        assertTrue(allowed(r, Res.PURCHASE, Cap.APPROVE))
        // لا اعتماد ذاتي
        val own = voucher("M1", VoucherType.DISBURSEMENT, "U-MGR", Role.MANAGER)
        assertTrue(checkApproval(state(r).copy(vouchers = listOf(own)), own, "U-MGR", Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(state(r).copy(vouchers = listOf(own)), own, "U-ACC", Role.ACCOUNTANT) is PolicyResult.Allowed)
    }

    // ===== 3) تصحيح المحاسب =====

    @Test fun accountantCorrections() {
        val r = Role.ACCOUNTANT
        assertTrue(allowed(r, Res.ACCOUNT_ENTRY, Cap.CREATE))
        assertTrue(allowed(r, Res.INVOICE, Cap.CREATE))
        assertTrue(allowed(r, Res.REPORT, Cap.PRINT))
        assertTrue(allowed(r, Res.SUPPLY_ORDER, Cap.CREATE))
        assertTrue(allowed(r, Res.DEPOSIT, Cap.RECONCILE))
        assertTrue(allowed(r, Res.EXPENSE, Cap.APPROVE))
        assertTrue(allowed(r, Res.PURCHASE, Cap.APPROVE))
        assertFalse(allowed(r, Res.FUND, Cap.COLLECT))
        assertFalse(allowed(r, Res.FUND, Cap.DISBURSE))
        assertFalse(allowed(r, Res.DEPOSIT, Cap.DEPOSIT))
        assertFalse(allowed(r, Res.PETTY_CASH, Cap.CREATE))
        assertFalse(allowed(r, Res.PETTY_CASH, Cap.EXECUTE))
        assertFalse(allowed(r, Res.PETTY_CASH, Cap.EDIT))
        assertTrue(allowed(r, Res.PETTY_CASH, Cap.APPROVE))
        assertTrue(allowed(r, Res.PETTY_CASH, Cap.RECONCILE))
        val own = voucher("A1", VoucherType.DISBURSEMENT, "U-ACC", Role.ACCOUNTANT)
        assertTrue(checkApproval(state(r).copy(vouchers = listOf(own)), own, "U-ACC", Role.ACCOUNTANT) is PolicyResult.Denied)
    }

    // ===== 4) تصحيح أمين الصندوق =====

    @Test fun treasurerCorrections() {
        val r = Role.TREASURER
        assertTrue(allowed(r, Res.WATER_VOUCHER, Cap.CREATE))
        assertTrue(allowed(r, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(allowed(r, Res.WATER_VOUCHER, Cap.EXPORT))
        assertTrue(allowed(r, Res.WATER_VOUCHER, Cap.PRINT))
        assertTrue("أمين الصندوق هو المعتمد لتغيير الجهاز", allowed(r, Res.DEVICE_ACCESS, Cap.APPROVE))
        assertTrue("أمين الصندوق يستطيع رفض طلب تغيير الجهاز", allowed(r, Res.DEVICE_ACCESS, Cap.REJECT))
        assertTrue(allowed(r, Res.FUND, Cap.COLLECT))
        assertTrue(allowed(r, Res.FUND, Cap.DISBURSE))
        assertTrue(allowed(r, Res.DEPOSIT, Cap.DEPOSIT))
        assertTrue(allowed(r, Res.FUND, Cap.RECONCILE))
        assertTrue(allowed(r, Res.PETTY_CASH, Cap.CREATE))
        assertTrue(allowed(r, Res.PETTY_CASH, Cap.EXECUTE))
        // CREATE غير الصحيحة على السندات المالية أُزيلت
        assertFalse(allowed(r, Res.FINANCIAL_VOUCHER, Cap.CREATE))
        assertFalse(allowed(r, Res.EXPENSE, Cap.CREATE))
        assertFalse(allowed(r, Res.PURCHASE, Cap.CREATE))
        assertFalse(allowed(r, Res.FINANCIAL_VOUCHER, Cap.APPROVE))
        assertFalse(allowed(r, Res.EXPENSE, Cap.APPROVE))
        assertFalse(allowed(r, Res.PETTY_CASH, Cap.APPROVE))
        assertFalse(allowed(r, Res.INVENTORY, Cap.RECEIVE))
        assertFalse(canCreateVoucher(r, VoucherType.DISBURSEMENT))
        assertTrue(canCreateVoucher(r, VoucherType.WATER))
        // المستودع يرفض إنشاء طلب مالي من أمين الصندوق
        assertFalse(RepositoryGuard.evaluate(state(r), actor(r), Res.FINANCIAL_VOUCHER, Cap.CREATE, WID, "k").allowed)
    }

    @Test fun treasurerCannotExecuteUnapprovedDisbursement() {
        val s = state(Role.TREASURER)
        val pending = voucher("T1", VoucherType.DISBURSEMENT, "U-ACC", Role.ACCOUNTANT)
        assertTrue(checkDisbursementExecution(s, actor(Role.TREASURER), pending) is PolicyResult.Denied)
    }

    // ===== 5) المشغّل والموزع والمراجع والمطوّر =====

    @Test fun operatorDistributorAuditorDeveloperCorrections() {
        val op = Role.OPERATOR
        assertTrue(allowed(op, Res.PUMPING, Cap.EXECUTE))
        assertFalse(allowed(op, Res.FUND, Cap.VIEW))
        assertFalse(allowed(op, Res.FINANCIAL_VOUCHER, Cap.VIEW))
        assertFalse(canOpen(state(op), Routes.FINANCE))
        val dst = Role.DISTRIBUTOR
        assertFalse(allowed(dst, Res.PUMPING, Cap.CREATE))
        assertFalse(allowed(dst, Res.PUMPING, Cap.EXECUTE))
        assertFalse(canOpen(state(dst), Routes.PUMPING))
        assertTrue(allowed(dst, Res.DELIVERY, Cap.CREATE))
        assertTrue(allowed(dst, Res.DELIVERY, Cap.EXECUTE))
        assertFalse(allowed(dst, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(dst, Res.FUND, Cap.COLLECT))
        val au = Role.AUDITOR
        assertTrue(allowed(au, Res.FUND, Cap.VIEW))
        assertTrue(allowed(au, Res.AUDIT_NOTE, Cap.AUDIT))
        assertFalse(allowed(au, Res.FUND, Cap.EDIT))
        assertFalse(allowed(au, Res.INVENTORY, Cap.RECEIVE))
        val dev = Role.DEVELOPER
        assertTrue(allowed(dev, Res.INVITE, Cap.CREATE))
        assertTrue(allowed(dev, Res.INVITE, Cap.MANAGE_USERS))
        assertTrue(allowed(dev, Res.EMPLOYEE, Cap.MANAGE_USERS))
        assertTrue(allowed(dev, Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS))
        assertFalse("المطور لا يعتمد تغيير أجهزة الموظفين", allowed(dev, Res.DEVICE_ACCESS, Cap.APPROVE))
        assertFalse("المطور لا يرفض تغيير أجهزة الموظفين", allowed(dev, Res.DEVICE_ACCESS, Cap.REJECT))
        assertFalse(allowed(dev, Res.FUND, Cap.VIEW))
        assertFalse(allowed(dev, Res.INVOICE, Cap.CREATE))
        assertFalse(allowed(dev, Res.PETTY_CASH, Cap.CREATE))
        assertFalse(allowed(dev, Res.SUPPLY_ORDER, Cap.CREATE))
    }

    // ===== 6) العهدة: فصل الإنشاء والاعتماد والصرف والتسوية =====

    @Test fun pettyCashSeparationAndDualSignature() {
        val fund = PettyCashFund("PC1", WID, 100000L, 100000L, 100000L, "ACTIVE",
            Approval("U-MGR", "مدير", 1L), Approval("U-ACC", "محاسب", 2L),
            "U-TRS", "محصّل", 1L)
        val req = PettyCashRequest("R1", WID, "PC1", 20000L, "مصروف ضروري",
            "مرفق-1", "U-TRS", "محصّل", 3L, "PENDING")
        val s = state(Role.TREASURER).copy(pettyCashFunds = listOf(fund), pettyCashRequests = listOf(req))
        // لا تنفيذ قبل التوقيعين
        assertTrue(checkPettyCashRequestExecution(s, actor(Role.TREASURER), fund, req) is PolicyResult.Denied)
        // المنشئ لا يوقّع
        assertTrue(checkPettyCashRequestApproval(s, actor(Role.TREASURER), req) is PolicyResult.Denied)
        // توقيع المدير ثم المحاسب بحسابين مستقلين
        assertTrue(checkPettyCashRequestApproval(s, actor(Role.MANAGER), req) is PolicyResult.Allowed)
        val afterMgr = req.copy(managerApproval = Approval("U-MGR", "مدير", 4L))
        assertTrue(checkPettyCashRequestApproval(s, actor(Role.ACCOUNTANT), afterMgr) is PolicyResult.Allowed)
        assertTrue(checkPettyCashRequestApproval(s, actor(Role.MANAGER), afterMgr) is PolicyResult.Denied)
        val approved = afterMgr.copy(accountantApproval = Approval("U-ACC", "محاسب", 5L), status = "APPROVED")
        assertTrue(checkPettyCashRequestExecution(s, actor(Role.TREASURER), fund, approved) is PolicyResult.Allowed)
        // توقيعان من حساب واحد مرفوض
        val sameUser = approved.copy(accountantApproval = Approval("U-MGR", "مدير", 5L))
        assertTrue(checkPettyCashRequestExecution(s, actor(Role.TREASURER), fund, sameUser) is PolicyResult.Denied)
        // تكرار التنفيذ مرفوض
        assertTrue(checkPettyCashRequestExecution(s, actor(Role.TREASURER), fund,
            approved.copy(executedAt = 9L)) is PolicyResult.Denied)
        // المحاسب لا ينشئ ولا يصرف ولا يسوّي العهدة
        assertFalse(allowed(Role.ACCOUNTANT, Res.PETTY_CASH, Cap.CREATE))
        assertFalse(allowed(Role.ACCOUNTANT, Res.PETTY_CASH, Cap.EXECUTE))
        assertFalse(allowed(Role.ACCOUNTANT, Res.PETTY_CASH, Cap.EDIT))
    }

    @Test fun settlementIsSeparateFromExpenseExecution() {
        val fund = PettyCashFund("PC2", WID, 100000L, 100000L, 80000L, "ACTIVE",
            Approval("U-MGR", "مدير", 1L), Approval("U-ACC", "محاسب", 2L),
            "U-TRS", "محصّل", 1L)
        val s = state(Role.TREASURER).copy(pettyCashFunds = listOf(fund))
        assertTrue(checkPettyCashSettlement(s, actor(Role.TREASURER), fund, 10000L) is PolicyResult.Allowed)
        assertTrue(checkPettyCashSettlement(s, actor(Role.TREASURER), fund, 50000L) is PolicyResult.Denied)
        assertTrue(checkPettyCashSettlement(s, actor(Role.ACCOUNTANT), fund, 1000L) is PolicyResult.Denied)
    }

    // ===== 7) المشتريات: الفاتورة لا تزيد المخزون =====

    @Test fun purchaseRequestInvoiceDisbursementAndReceiptAreSeparate() {
        val s = state(Role.ACCOUNTANT).let { st ->
            st.copy(
                users = st.users + User("U-ACC2", "محاسب ثان", "0500000013", "0500000013",
                    STAFF_PASSWORD_HASH, createdAt = 1L),
                memberships = st.memberships + Membership("M-ACC2", "U-ACC2", ORG_ID, WID,
                    Role.ACCOUNTANT, createdAt = 1L)
            )
        }
        val order = voucher("P1", VoucherType.PURCHASE, "U-ACC", Role.ACCOUNTANT,
            status = VoucherStatus.PENDING)
        val approved = VoucherExecution.apply(s.copy(vouchers = listOf(order)), "P1",
            "U-MGR", "مدير", Role.MANAGER, 2000L)
        // الحالة: الفاتورة/أمر الشراء لا يُضيف مخزوناً
        assertTrue(approved is ExecutionOutcome.Success)
        val st = (approved as ExecutionOutcome.Success).state
        assertTrue(st.purchases.isNotEmpty()) // فاتورة المورد مسجّلة
        assertTrue(st.inventoryItems.isEmpty() && st.stockMovements.isEmpty()) // بلا أثر مخزني
        assertTrue(st.payments.isEmpty()) // عدم ترحيل قيد الاستحقاق المالي قبل اكتمال الموافقات
        val coApproved = VoucherExecution.coApprove(st, "P1", Actor("U-ACC2", "محاسب ثان", Role.ACCOUNTANT, WID), 2500L)
        assertTrue(coApproved is ExecutionOutcome.Success)
        val dualState = (coApproved as ExecutionOutcome.Success).state
        assertTrue(dualState.payments.any { it.kind == PaymentKind.PAYABLE })
        // الاستلام الفعلي لأمين المخزن فقط، وبعد التوقيعين
        val dual = dualState.vouchers.first()
        assertTrue(checkGoodsReceipt(dualState, actor(Role.STOREKEEPER), dual) is PolicyResult.Allowed)
        assertTrue(checkGoodsReceipt(dualState, actor(Role.TREASURER), dual) is PolicyResult.Denied)
        assertTrue(checkGoodsReceipt(st, actor(Role.STOREKEEPER), st.vouchers.first()) is PolicyResult.Denied)
    }

    // ===== 8) قواعد عامة =====

    @Test fun noSelfApprovalNoDualApprovalBypassNoCrossWell() {
        val s = state(Role.MANAGER)
        val byManager = voucher("G1", VoucherType.DISBURSEMENT, "U-MGR", Role.MANAGER)
        val byAccountant = voucher("G2", VoucherType.DISBURSEMENT, "U-ACC", Role.ACCOUNTANT)
        val st = s.copy(vouchers = listOf(byManager, byAccountant))
        assertTrue(checkApproval(st, byManager, "U-MGR", Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(st, byAccountant, "U-ACC", Role.ACCOUNTANT) is PolicyResult.Denied)
        assertTrue(checkApproval(st, byManager, "U-ACC", Role.ACCOUNTANT) is PolicyResult.Allowed)
        // لا تجاوز الاعتماد المزدوج
        val approved = byAccountant.copy(status = VoucherStatus.APPROVED, approverId = "U-MGR",
            approverName = "مدير", approverRole = Role.MANAGER)
        assertTrue(checkDisbursementExecution(st, actor(Role.TREASURER), approved) is PolicyResult.Denied)
        assertTrue(checkDisbursementExecution(st, actor(Role.TREASURER),
            approved.copy(coApproverId = "U-ACC2")) is PolicyResult.Allowed)
        // عزل الآبار لكل الأدوار
        operationalRoles.forEach { r ->
            val d = RepositoryGuard.evaluate(state(r), actor(r), Res.BENEFICIARY, Cap.CREATE, OTHER, "k")
            assertFalse("$r", d.allowed)
        }
        // لا حذف نهائي للسجلات المنفّذة
        val executed = voucher("G3", VoucherType.DISBURSEMENT, "U-ACC", Role.ACCOUNTANT,
            status = VoucherStatus.EXECUTED).copy(effectAmount = -100000L)
        val withExec = s.copy(vouchers = listOf(executed))
        assertFalse(financialRecordsPreserved(withExec, s))
        assertTrue(financialRecordsPreserved(s, s))
    }

    @Test fun everyScreenStillHasExplicitViewCapability() {
        allScreens.forEach { sd ->
            assertTrue(sd.route, CentralPermissions.screenViewResources(sd.route).isNotEmpty())
        }
        roleRoutes.values.flatten().toSet().forEach { assertNotNull(screenDef(it)) }
        operationalRoles.forEach { r -> assertNotNull(roleRoutes[r]) }
    }
}
