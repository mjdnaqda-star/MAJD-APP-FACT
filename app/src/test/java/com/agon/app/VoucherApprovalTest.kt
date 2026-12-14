package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/**
 * دورة السند: الإنشاء → الاعتماد المتبادل → تنفيذ المحصّل/الاستلام → الأرصدة.
 * تستخدم دوال الإنتاج نفسها (VoucherPolicy / VoucherExecution / PermissionMatrix).
 */
class VoucherApprovalTest {

    private val MGR = "U-MGR"
    private val ACC = "U-ACC"
    private val TRS = "U-TRS"
    private val OPR = "U-OPR"
    private val WID = WELL_ID

    private fun base() = seededTestState()
    private fun actor(id: String, role: Role) = Actor(id, id, role, WID)

    private fun doc(
        id: String, type: VoucherType, creatorId: String, creatorRole: Role,
        amount: Long = 100000L, method: PaymentMethod = PaymentMethod.CASH,
        receivedQty: Int = 0, itemQty: Int = 5, direction: Int = 1,
        assigned: String? = null, status: VoucherStatus = VoucherStatus.PENDING,
        coApproverId: String? = null
    ): Voucher = Voucher(
        id = id, number = "$WID-${type.name}-000001", wellId = WID, orgId = ORG_ID,
        type = type, beneficiaryId = null, beneficiaryName = "مستفيد", amount = amount,
        currency = Currency.YER, paymentMethod = method,
        energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY, status = status,
        createdBy = creatorId, createdByName = creatorId, createdAt = 1000L,
        creatorRole = creatorRole, requiredApproverRole = approverRoleFor(type, creatorRole),
        auditTrail = listOf(VoucherAudit(VoucherAction.CREATED, creatorId, creatorId, creatorRole, 1000L, VoucherStatus.PENDING)),
        assignedOperatorId = assigned, supplierId = "S1", supplierName = "مورد الوقود",
        itemName = "ديزل", itemQty = itemQty, itemUnit = "لتر", receivedQty = receivedQty,
        settlementDirection = direction, invoiceNumber = "INV-1",
        coApproverId = coApproverId
    )

    private fun stateWith(vararg vouchers: Voucher): AppState {
        val b = base()
        val u2 = User("U-MGR2", "مدير ثان", "0500000012", "0500000012", STAFF_PASSWORD_HASH, createdAt = 1L)
        val u3 = User("U-ACC2", "محاسب ثان", "0500000013", "0500000013", STAFF_PASSWORD_HASH, createdAt = 1L)
        val m2 = Membership("M-MGR2", "U-MGR2", ORG_ID, WID, Role.MANAGER, createdAt = 1L)
        val m3 = Membership("M-ACC2", "U-ACC2", ORG_ID, WID, Role.ACCOUNTANT, createdAt = 1L)
        return b.copy(vouchers = vouchers.toList(), users = b.users + u2 + u3,
            memberships = b.memberships + m2 + m3)
    }

    private fun coApprove(state: AppState, id: String, actorId: String, actorRole: Role, now: Long = 3500L): AppState {
        val out = VoucherExecution.coApprove(state, id, actor(actorId, actorRole), now)
        assertTrue("التوقيع الثاني يجب أن ينجح: $out", out is ExecutionOutcome.Success)
        return (out as ExecutionOutcome.Success).state
    }

    private fun execute(state: AppState, id: String, actorId: String, actorRole: Role, now: Long = 3000L): AppState {
        val out = VoucherExecution.apply(state, id, actorId, actorId, actorRole, now)
        assertTrue("التنفيذ يجب أن ينجح: $out", out is ExecutionOutcome.Success)
        return (out as ExecutionOutcome.Success).state
    }

    @Test fun waterVoucherCreationAndApprovalAreTreasurerOnly() {
        assertTrue(canCreateVoucher(Role.TREASURER, VoucherType.WATER))
        listOf(Role.MANAGER, Role.ACCOUNTANT, Role.OPERATOR, Role.DISTRIBUTOR, Role.AUDITOR, Role.DEVELOPER).forEach {
            assertFalse("غير أمين الصندوق لا ينشئ سند المياه: $it", canCreateVoucher(it, VoucherType.WATER))
        }
        assertTrue(checkCreateVoucher(base(), MGR, Role.MANAGER, WID, VoucherType.WATER) is PolicyResult.Denied)
        assertTrue(checkCreateVoucher(base(), ACC, Role.ACCOUNTANT, WID, VoucherType.WATER) is PolicyResult.Denied)
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.EDIT))
        assertFalse(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(allowed(Role.TREASURER, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(allowed(Role.MANAGER, Res.WATER_VOUCHER, Cap.VIEW))
    }

    @Test fun accountantAndManagerCannotApproveWaterVoucher() {
        val v = doc("W1", VoucherType.WATER, TRS, Role.TREASURER)
        val s = stateWith(v)
        assertTrue(checkApproval(s, v, ACC, Role.ACCOUNTANT) is PolicyResult.Denied)
        assertTrue(checkApproval(s, v, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertTrue(VoucherExecution.apply(s, "W1", ACC, "محاسب", Role.ACCOUNTANT, 3000L) is ExecutionOutcome.Denied)
        assertEquals(VoucherStatus.PENDING, s.vouchers.first().status)
    }

    @Test fun treasurerApprovalActivatesWaterVoucherWithoutFinancialEffect() {
        val next = execute(stateWith(doc("W2", VoucherType.WATER, TRS, Role.TREASURER)), "W2", TRS, Role.TREASURER)
        val nv = next.vouchers.first()
        assertEquals(VoucherStatus.APPROVED, nv.status)
        assertEquals(0L, nv.effectAmount)
        assertNotNull(nv.executionId)
        assertEquals(0, next.payments.size)
        assertEquals(0L, boxBalanceOf(next, WID))
    }

    @Test fun operatorSeesApprovedOpenOrAssignedWaterVouchersOnly() {
        val s = stateWith(
            doc("A", VoucherType.WATER, TRS, Role.TREASURER, assigned = OPR, status = VoucherStatus.APPROVED),
            doc("B", VoucherType.WATER, TRS, Role.TREASURER, assigned = null, status = VoucherStatus.APPROVED),
            doc("C", VoucherType.WATER, TRS, Role.TREASURER, assigned = OPR, status = VoucherStatus.PENDING),
            doc("D", VoucherType.DISBURSEMENT, MGR, Role.MANAGER, status = VoucherStatus.EXECUTED),
            doc("E", VoucherType.WATER, TRS, Role.TREASURER, assigned = "U-OPR2", status = VoucherStatus.APPROVED)
        )
        assertEquals(listOf("A", "B"), vouchersVisibleTo(s, Role.OPERATOR, OPR, WID).map { it.id })
        val accVisible = vouchersVisibleTo(s, Role.ACCOUNTANT, ACC, WID)
        assertEquals(listOf("A", "B", "D", "E"), accVisible.map { it.id })
        assertTrue(accVisible.none { it.type.category() == VoucherCategory.WATER_SALE && it.status == VoucherStatus.PENDING })
    }

    @Test fun managerCreatedFinancialVoucherRequiresAccountantOnly() {
        val v = doc("F1", VoucherType.DISBURSEMENT, MGR, Role.MANAGER, 50000L)
        val s = stateWith(v)
        assertEquals(Role.ACCOUNTANT, requiredApproverRole(v.creatorRole))
        assertTrue(checkApproval(s, v, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(s, v, ACC, Role.ACCOUNTANT) is PolicyResult.Allowed)
        val approved = execute(s, "F1", ACC, Role.ACCOUNTANT)
        assertEquals(VoucherStatus.APPROVED, approved.vouchers.first().status)
        assertEquals(0L, approved.vouchers.first().effectAmount)
        assertEquals(0, approved.payments.size)
        assertEquals(0L, boxBalanceOf(approved, WID)) // لا خصم قبل تنفيذ المحصّل
    }

    @Test fun accountantCreatedFinancialVoucherRequiresManagerOnly() {
        val v = doc("F2", VoucherType.DISBURSEMENT, ACC, Role.ACCOUNTANT, 70000L)
        val s = stateWith(v)
        assertTrue(checkApproval(s, v, ACC, Role.ACCOUNTANT) is PolicyResult.Denied)
        assertTrue(checkApproval(s, v, MGR, Role.MANAGER) is PolicyResult.Allowed)
        val approved = execute(s, "F2", MGR, Role.MANAGER)
        assertEquals(VoucherStatus.APPROVED, approved.vouchers.first().status)
        assertEquals(0L, boxBalanceOf(approved, WID))
    }

    @Test fun roleSwitchOrOverlappingMembershipCannotBypassSeparation() {
        val overlapping = base().let {
            it.copy(memberships = it.memberships + Membership("M-X", ACC, ORG_ID, WID, Role.MANAGER))
        }
        val v = doc("F3", VoucherType.DISBURSEMENT, MGR, Role.MANAGER)
        assertTrue((checkApproval(overlapping.copy(vouchers = listOf(v)), v, ACC, Role.MANAGER) as PolicyResult.Denied)
            .reason.contains("متداخلة"))
    }

    @Test fun noFinancialOrOperationalEffectBeforeApproval() {
        val s = stateWith(doc("F4", VoucherType.DISBURSEMENT, MGR, Role.MANAGER, 90000L))
        assertEquals(0, s.payments.size)
        assertEquals(0, s.expenses.size)
        assertEquals(0L, boxBalanceOf(s, WID))
        assertTrue(s.executedTransactionIds.isEmpty())
    }

    @Test fun treasurerExecutesApprovedCashDisbursementExactlyOnce() {
        val approved = coApprove(execute(stateWith(doc("F5", VoucherType.DISBURSEMENT, MGR, Role.MANAGER, 50000L)),
            "F5", ACC, Role.ACCOUNTANT), "F5", "U-MGR2", Role.MANAGER)
        val out = VoucherExecution.executeDisbursement(approved, "F5", actor(TRS, Role.TREASURER), 4000L)
        assertTrue("receiveGoods: $out", out is ExecutionOutcome.Success)
        val next = (out as ExecutionOutcome.Success).state
        assertEquals(VoucherStatus.EXECUTED, next.vouchers.first().status)
        assertEquals(-50000L, next.vouchers.first().effectAmount)
        assertEquals(1, next.payments.size)
        assertEquals(PaymentKind.EXPENSE, next.payments.first().kind)
        assertEquals(-50000L, boxBalanceOf(next, WID))
        assertTrue(next.executedTransactionIds.contains(VoucherExecution.disburseKey("F5")))
        // التكرار مرفوض
        assertTrue(VoucherExecution.executeDisbursement(next, "F5", actor(TRS, Role.TREASURER), 5000L)
            is ExecutionOutcome.Denied)
        assertEquals(1, next.payments.size)
    }

    @Test fun nonTreasurerCannotExecuteDisbursement() {
        val approved = execute(stateWith(doc("F6", VoucherType.DISBURSEMENT, MGR, Role.MANAGER, 50000L)),
            "F6", ACC, Role.ACCOUNTANT)
        listOf(Role.MANAGER, Role.ACCOUNTANT, Role.OPERATOR, Role.AUDITOR).forEach { r ->
            val id = when (r) { Role.MANAGER -> MGR; Role.ACCOUNTANT -> ACC; Role.OPERATOR -> OPR; else -> "U-AUD" }
            assertTrue("$r لا يجوز له الصرف",
                VoucherExecution.executeDisbursement(approved, "F6", actor(id, r), 4000L) is ExecutionOutcome.Denied)
        }
        assertEquals(0L, boxBalanceOf(approved, WID))
    }

    @Test fun inventoryOnlyChangesAfterProvenGoodsReceipt() {
        val v = doc("F7", VoucherType.PURCHASE, MGR, Role.MANAGER, 100000L,
            method = PaymentMethod.DEFERRED, itemQty = 5)
        val approved = coApprove(execute(stateWith(v), "F7", ACC, Role.ACCOUNTANT), "F7", "U-MGR2", Role.MANAGER)
        assertTrue(approved.inventoryItems.isEmpty())
        assertTrue(approved.stockMovements.isEmpty())
        assertEquals(0, approved.vouchers.first().receivedQty)
        assertEquals(1, approved.payments.size) // فاتورة فقط، بلا خصم صندوق
        assertEquals(0L, boxBalanceOf(approved, WID))

        val noProof = VoucherExecution.receiveGoods(approved, "F7", 3, "", actor("U-STR", Role.STOREKEEPER), 4000L)
        assertTrue(noProof is ExecutionOutcome.Denied)
        val wrongRole = VoucherExecution.receiveGoods(approved, "F7", 3, "إثبات-1", actor(MGR, Role.MANAGER), 4000L)
        assertTrue(wrongRole is ExecutionOutcome.Denied)

        val out = VoucherExecution.receiveGoods(approved, "F7", 3, "إثبات-1", actor("U-STR", Role.STOREKEEPER), 4000L)
        assertTrue("receiveGoods: $out", out is ExecutionOutcome.Success)
        val next = (out as ExecutionOutcome.Success).state
        assertEquals(3, next.inventoryItems.first().qty)
        assertEquals(3, next.stockMovements.first().qtyDelta)
        assertEquals(3, next.vouchers.first().receivedQty)
        assertTrue(VoucherExecution.receiveGoods(next, "F7", 3, "إثبات-2", actor("U-STR", Role.STOREKEEPER), 5000L)
            is ExecutionOutcome.Denied)
    }

    @Test fun cashPurchaseDeductsBoxOnlyOnTreasurerExecution() {
        val approved = coApprove(execute(stateWith(doc("F8", VoucherType.PURCHASE, MGR, Role.MANAGER, 100000L,
            method = PaymentMethod.CASH, itemQty = 5)), "F8", ACC, Role.ACCOUNTANT), "F8", "U-MGR2", Role.MANAGER)
        assertEquals(0L, boxBalanceOf(approved, WID))
        val out = VoucherExecution.executeDisbursement(approved, "F8", actor(TRS, Role.TREASURER), 4000L)
        assertTrue("receiveGoods: $out", out is ExecutionOutcome.Success)
        assertEquals(-100000L, boxBalanceOf((out as ExecutionOutcome.Success).state, WID))
    }

    @Test fun receiptAndSettlementUpdateBalances() {
        val receipt = doc("F9", VoucherType.RECEIPT, MGR, Role.MANAGER, 50000L)
        val settlement = doc("F10", VoucherType.SETTLEMENT, ACC, Role.ACCOUNTANT, 20000L, direction = -1)
        var s = stateWith(receipt, settlement)
        s = execute(s, "F9", ACC, Role.ACCOUNTANT)
        s = execute(s, "F10", MGR, Role.MANAGER)
        assertEquals(30000L, boxBalanceOf(s, WID))
        assertEquals(2, s.payments.size)
    }

    @Test fun auditTrailRecordsTypeCreatorApproverTimesStatusAndEffect() {
        val v = doc("F11", VoucherType.SETTLEMENT, MGR, Role.MANAGER, 40000L, direction = -1)
        val next = execute(stateWith(v), "F11", ACC, Role.ACCOUNTANT)
        val nv = next.vouchers.first()
        assertEquals(VoucherType.SETTLEMENT, nv.type)
        assertEquals(MGR, nv.createdBy); assertEquals(Role.MANAGER, nv.creatorRole)
        assertEquals(ACC, nv.approverId); assertEquals(Role.ACCOUNTANT, nv.approverRole)
        assertEquals(1000L, nv.createdAt); assertEquals(3000L, nv.approvedAt)
        assertEquals(VoucherStatus.EXECUTED, nv.status)
        assertEquals(-40000L, nv.effectAmount)
        assertEquals(listOf(VoucherAction.CREATED, VoucherAction.APPROVED, VoucherAction.EXECUTED),
            nv.auditTrail.map { it.action })
        assertTrue(next.audit.any { it.action.contains("اعتماد وتنفيذ سند") })
    }

    @Test fun modificationAndCancellationAreAuditedAndBlockApproval() {
        val v = doc("F12", VoucherType.DISBURSEMENT, MGR, Role.MANAGER, 40000L)
        val modified = recordVoucherChange(v, VoucherAction.MODIFIED, MGR, "مدير", Role.MANAGER,
            2000L, VoucherStatus.PENDING, "تعديل المبلغ")
        assertEquals(VoucherAction.MODIFIED, modified.auditTrail.last().action)
        val cancelled = recordVoucherChange(modified, VoucherAction.CANCELLED, MGR, "مدير", Role.MANAGER,
            2500L, VoucherStatus.CANCELLED, "إلغاء")
        assertEquals(3, cancelled.auditTrail.size)
        assertTrue(checkApproval(stateWith(cancelled), cancelled, ACC, Role.ACCOUNTANT) is PolicyResult.Denied)
    }

    @Test fun forgedCreatorIdentityIsRejectedBeforeApproval() {
        val v = doc("F13", VoucherType.DISBURSEMENT, "FORGED-USER", Role.MANAGER)
        assertTrue((checkApproval(stateWith(v), v, ACC, Role.ACCOUNTANT) as PolicyResult.Denied)
            .reason.contains("منشئ"))
    }

    @Test fun executionKeysAreUniquePerVoucher() {
        assertEquals("voucher-exec:F1", VoucherExecution.keyFor("F1"))
        assertNotEquals(VoucherExecution.keyFor("F1"), VoucherExecution.disburseKey("F1"))
        assertNotEquals(VoucherExecution.disburseKey("F1"), VoucherExecution.receiveKey("F1"))
    }
}
