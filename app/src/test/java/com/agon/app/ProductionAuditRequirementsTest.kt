package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/**
 * اختبارات تدقيق الإنتاج الشاملة لكل مراحل الأمر الهندسي:
 * 1) نظافة الحالة الابتدائية من أي بيانات تجريبية.
 * 2) صلاحيات المطوّر المركزيّة ودعوات المديرين (إنشاء/إلغاء/إعادة إصدار).
 * 3) دورة أمين الصندوق لإنشاء واعتماد سند المياه من نفس الصفحة دون تحصيل تلقائي.
 * 4) الضخ والتوزيع متعدد الدفعات لدور Operator و Distributor.
 * 5) العزل التام بين المؤسسات والآبار.
 * 6) تعطيل الصفحات لكل دور على مستوى الواجهة والخدمات والمستودع.
 * 7) وثيقة السند المعتمد ورمز QR.
 */
class ProductionAuditRequirementsTest {

    @Test
    fun phase9_initialStateHasZeroDemoData() {
        val clean = initialState()
        assertTrue(clean.organizations.isEmpty())
        assertTrue(clean.wells.isEmpty())
        assertTrue(clean.users.isEmpty())
        assertTrue(clean.memberships.isEmpty())
        assertTrue(clean.invitations.isEmpty())
        assertTrue(clean.beneficiaries.isEmpty())
        assertTrue(clean.vouchers.isEmpty())
        assertTrue(clean.payments.isEmpty())
        assertTrue(clean.pumpingSessions.isEmpty())
        assertTrue(clean.deliveries.isEmpty())
    }

    @Test
    fun phase1_developerPermissionsAndManagerInviteAccess() {
        val devState = seededTestState().copy(session = Session("DEV", Role.DEVELOPER, null))
        val devActor = devState.actor()

        // جميع الصلاحيات الإدارية المطلوبة للمطور موجودة في Perm
        val expectedDevPerms = listOf(
            Perm.MANAGE_USERS_INVITES,
            Perm.CREATE_MANAGER_INVITE,
            Perm.VIEW_INVITES,
            Perm.CANCEL_INVITE,
            Perm.MANAGE_APP_PAGES,
            Perm.MANAGE_SYSTEM_SETTINGS,
            Perm.VIEW_SECURITY_AUDIT
        )
        expectedDevPerms.forEach { p ->
            assertTrue("المطور يفتقر إلى $p", hasPerm(devState, p))
        }

        // التحقق من عدم ظهور خطأ "لا تملك صلاحية إدارة المستخدمين والدعوات" للمطوّر
        assertTrue(requireCapability(devState, devActor, Res.INVITE, Cap.MANAGE_USERS) is PolicyResult.Allowed)
        assertTrue(requireCapability(devState, devActor, Res.INVITE, Cap.CREATE) is PolicyResult.Allowed)
        assertTrue(requireCapability(devState, devActor, Res.INVITE, Cap.VIEW) is PolicyResult.Allowed)
        assertTrue(requireCapability(devState, devActor, Res.INVITE, Cap.ARCHIVE) is PolicyResult.Allowed)
        assertTrue(requireCapability(devState, devActor, Res.INVITE, Cap.REJECT) is PolicyResult.Allowed)
        assertTrue(RepositoryGuard.evaluate(devState, devActor, Res.INVITE, Cap.MANAGE_USERS, null, "inv-mgr-1").allowed)

        // المطوّر منفصل عن التشغيل والمالية
        assertFalse(allowed(Role.DEVELOPER, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(Role.DEVELOPER, Res.FUND, Cap.COLLECT))
        assertTrue(requireCapability(devState, devActor, Res.FUND, Cap.COLLECT, WELL_ID) is PolicyResult.Denied)

        // المدير لا يمتلك صلاحية إنشاء دعوة مدير (CREATE_MANAGER_INVITE)
        val mgrState = seededTestState().copy(session = Session("U-MGR", Role.MANAGER, WELL_ID))
        assertFalse(hasPerm(mgrState, Perm.CREATE_MANAGER_INVITE))
        assertFalse(hasPerm(mgrState, Perm.MANAGE_APP_PAGES))
    }

    @Test
    fun phase2_treasurerWaterVoucherWorkflowAndSeparationFromCollection() {
        val trsState = seededTestState().copy(session = Session("U-TRS", Role.TREASURER, WELL_ID))
        val trsActor = trsState.actor()

        // الصلاحيات الخمس المطلوبة لسندات المياه عند أمين الصندوق
        listOf(
            Perm.CREATE_WATER_VOUCHER,
            Perm.VIEW_WATER_VOUCHERS,
            Perm.APPROVE_WATER_VOUCHER,
            Perm.SHARE_WATER_VOUCHER,
            Perm.PRINT_WATER_VOUCHER
        ).forEach { p ->
            assertTrue("أمين الصندوق يفتقر إلى $p", hasPerm(trsState, p))
        }

        // إنشاء واعتماد السند مباشرة بحالة APPROVED دون أي تحصيل تلقائي
        val draft = Voucher(
            id = "VW-100",
            number = "W-001-WATER-000100",
            wellId = WELL_ID,
            orgId = ORG_ID,
            type = VoucherType.WATER,
            beneficiaryId = "BEN-1",
            beneficiaryName = "مزرعة الأمل",
            amount = 200000L,
            currency = Currency.YER,
            paymentMethod = PaymentMethod.CASH,
            requestedQty = 2,
            unit = "خزان",
            priceSnapshot = 100000L,
            energy = EnergyType.DIESEL,
            saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.PENDING,
            createdBy = "U-TRS",
            createdByName = "أمين الصندوق",
            createdAt = 1000L,
            creatorRole = Role.TREASURER,
            requiredApproverRole = Role.TREASURER,
            auditTrail = listOf(
                VoucherAudit(VoucherAction.CREATED, "U-TRS", "أمين الصندوق", Role.TREASURER, 1000L, VoucherStatus.PENDING)
            )
        )
        assertTrue(paymentsOnVoucherCreation(draft).isEmpty())

        val approvedOutcome = VoucherExecution.apply(
            trsState.copy(vouchers = listOf(draft)),
            "VW-100",
            "U-TRS",
            "أمين الصندوق",
            Role.TREASURER,
            2000L
        )
        assertTrue(approvedOutcome is ExecutionOutcome.Success)
        val afterApprove = (approvedOutcome as ExecutionOutcome.Success).state
        val approvedVoucher = afterApprove.vouchers.single()
        assertEquals(VoucherStatus.APPROVED, approvedVoucher.status)
        assertEquals(0L, approvedVoucher.paidAmount)
        assertEquals(200000L, approvedVoucher.remaining)
        assertTrue(afterApprove.payments.isEmpty())
        assertEquals(0L, boxBalanceOf(afterApprove, WELL_ID))

        // السند المعتمد يظهر مباشرة لموظف التشغيل دون اشتراط موافقة المدير
        val visibleToOperator = vouchersVisibleTo(afterApprove, Role.OPERATOR, "U-OPR", WELL_ID)
        assertEquals(listOf("VW-100"), visibleToOperator.map { it.id })

        // تسجيل قبض منفصل (جزئي ثم إغلاق المتبقي) مع منع التجاوز
        assertTrue(ReceiptExecution.apply(afterApprove, WELL_ID, trsActor, "VW-100", "BEN-1", 250000L, "RCP-BAD", 3000L) is ReceiptOutcome.Denied)
        val rec1 = ReceiptExecution.apply(afterApprove, WELL_ID, trsActor, "VW-100", "BEN-1", 80000L, "RCP-100", 3000L)
        assertTrue(rec1 is ReceiptOutcome.Success)
        val sRec1 = (rec1 as ReceiptOutcome.Success).state
        assertEquals(80000L, sRec1.vouchers.single().paidAmount)
        assertEquals(120000L, sRec1.vouchers.single().remaining)
        assertEquals(80000L, boxBalanceOf(sRec1, WELL_ID))
    }

    @Test
    fun phase4_crossOrgAndCrossWellIsolation() {
        val base = seededTestState()
        val org2 = Organization("ORG-002", "مؤسسة ثانية", "ORG2", createdAt = 1L)
        val well2 = Well("W-002", "ORG-002", "بئر ثانية", "W-002", createdAt = 1L)
        val foreignVoucher = Voucher(
            id = "V-ORG2", number = "W-002-WATER-000001", wellId = "W-002", orgId = "ORG-002",
            type = VoucherType.WATER, beneficiaryId = "BEN-2", beneficiaryName = "مستفيد 2", amount = 50000L,
            currency = Currency.YER, paymentMethod = PaymentMethod.CASH, energy = EnergyType.SOLAR,
            saleMethod = SaleMethod.QUANTITY, status = VoucherStatus.APPROVED,
            createdBy = "U-TRS", createdByName = "أمين الصندوق", createdAt = 1L,
            creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER
        )
        val s = base.copy(
            organizations = base.organizations + org2,
            wells = base.wells + well2,
            vouchers = listOf(foreignVoucher),
            session = Session("U-MGR", Role.MANAGER, WELL_ID)
        )
        assertTrue(vouchersVisibleTo(s, Role.MANAGER, "U-MGR", WELL_ID).isEmpty())
        assertTrue(requireCapability(s, s.actor(), Res.WATER_VOUCHER, Cap.VIEW, "W-002") is PolicyResult.Denied)
        assertFalse(RepositoryGuard.evaluate(s, s.actor(), Res.BENEFICIARY, Cap.CREATE, "W-002", "cross").allowed)
    }

    @Test
    fun phase5_distributorRoleAndMultiBatchPumpingAndDelivery() {
        val base = seededTestState()
        val waterVoucher = Voucher(
            id = "V-DIST-1", number = "W-001-WATER-000009", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "BEN-1", beneficiaryName = "مستفيد",
            amount = 100000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            requestedQty = 10, unit = "خزان", priceSnapshot = 10000L,
            energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED, createdBy = "U-TRS", createdByName = "أمين الصندوق",
            createdAt = 1L, creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER
        )
        val oprActor = Actor("U-OPR", "موظف التشغيل", Role.OPERATOR, WELL_ID)
        // ضخ الدفعة الأولى (6 من أصل 10)
        val p1 = PumpingExecution.record(base.copy(vouchers = listOf(waterVoucher)), oprActor, waterVoucher, 6, PumpingTechnical(), 1000L)
        assertTrue(p1 is PumpingOutcome.Success)
        val afterPump1 = (p1 as PumpingOutcome.Success).state
        assertEquals(6, afterPump1.vouchers.single().pumpedQty)
        assertEquals(4, afterPump1.vouchers.single().pumpRemaining)
        assertFalse(afterPump1.vouchers.single().pumpingLocked)

        // ضخ الدفعة الثانية (4 المتبقية)
        val p2 = PumpingExecution.record(afterPump1, oprActor, afterPump1.vouchers.single(), 4, PumpingTechnical(), 2000L)
        assertTrue(p2 is PumpingOutcome.Success)
        val afterPump2 = (p2 as PumpingOutcome.Success).state
        assertEquals(10, afterPump2.vouchers.single().pumpedQty)
        assertEquals(0, afterPump2.vouchers.single().pumpRemaining)
        assertTrue(afterPump2.vouchers.single().pumpingLocked)

        // الموزع يرى سندات المياه المعتمدة في البئر فقط ولا يعدل السند أو ينشئ سندات مياه
        val distState = afterPump2.copy(session = Session("U-DST", Role.DISTRIBUTOR, WELL_ID))
        assertEquals(listOf("V-DIST-1"), vouchersVisibleTo(distState, Role.DISTRIBUTOR, "U-DST", WELL_ID).map { it.id })
        assertTrue(allowed(Role.DISTRIBUTOR, Res.DELIVERY, Cap.CREATE))
        assertTrue(allowed(Role.DISTRIBUTOR, Res.DELIVERY, Cap.EXECUTE))
        assertFalse(allowed(Role.DISTRIBUTOR, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(Role.DISTRIBUTOR, Res.WATER_VOUCHER, Cap.EDIT))
        assertFalse(allowed(Role.DISTRIBUTOR, Res.FUND, Cap.COLLECT))
    }

    @Test
    fun phase6_perRolePageDisableBlocksBothUiAndRepository() {
        val base = seededTestState()
        val disabledDelivery = base.copy(
            roleFeatures = base.roleFeatures + (Role.DISTRIBUTOR.name to (base.roleFeatures[Role.DISTRIBUTOR.name].orEmpty() + (Routes.DELIVERY to false))),
            session = Session("U-DST", Role.DISTRIBUTOR, WELL_ID)
        )
        assertFalse(isPageEnabled(disabledDelivery, Role.DISTRIBUTOR, Routes.DELIVERY))
        assertFalse(canOpen(disabledDelivery, Routes.DELIVERY))
        val repoCheck = RepositoryGuard.evaluate(disabledDelivery, disabledDelivery.actor(), Res.DELIVERY, Cap.EXECUTE, WELL_ID, "del-1")
        assertFalse(repoCheck.allowed)
        assertTrue(repoCheck.reason.contains("تعطيل"))

        // تعطيل الصفحة عن الموزع لا يعطلها عن أمين الصندوق
        val trsSameState = disabledDelivery.copy(session = Session("U-TRS", Role.TREASURER, WELL_ID))
        assertTrue(isPageEnabled(trsSameState, Role.TREASURER, Routes.DELIVERY))
        assertTrue(canOpen(trsSameState, Routes.DELIVERY))
    }

    @Test
    fun phase2_voucherDocumentAndQrMatrixContainRequiredFields() {
        val s = seededTestState()
        val voucher = Voucher(
            id = "V-PDF-1", number = "W-001-WATER-000077", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B1", beneficiaryName = "عبدالله صالح",
            amount = 150000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            requestedQty = 3, unit = "خزان", priceSnapshot = 50000L,
            energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED, createdBy = "U-TRS", createdByName = "أمين الصندوق",
            createdAt = 1000L, approvedBy = "أمين الصندوق", approverId = "U-TRS", approverName = "أمين الصندوق", approvedAt = 2000L,
            creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER
        )
        val data = VoucherDocumentData.from(s, voucher)
        assertEquals("مؤسسة اختبار المياه", data.orgName)
        assertEquals("البئر الرئيسي", data.wellName)
        assertEquals("W-001", data.wellCode)
        assertEquals("W-001-WATER-000077", data.voucherNumber)
        assertEquals("عبدالله صالح", data.beneficiaryName)
        assertEquals("أمين الصندوق", data.treasurerName)
        assertEquals("معتمد", data.approvalStatusLabel)
        assertTrue(data.verificationPayload.contains("W-001-WATER-000077"))

        val qr = QrMatrix.encode(data.verificationPayload)
        assertTrue(qr.size >= 21)
    }
}
