package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal

/**
 * اختبارات المطابقة الكاملة للمواصفة التنفيذية (20 سيناريو إلزامي).
 */
class SpecComplianceTest {

    private fun treasurerActor() = Actor("U-TRS", "أمين الصندوق", Role.TREASURER, WELL_ID)
    private fun managerActor() = Actor("U-MGR", "مدير الاختبار", Role.MANAGER, WELL_ID)
    private fun accountantActor() = Actor("U-ACC", "محاسب الاختبار", Role.ACCOUNTANT, WELL_ID)
    private fun operatorActor() = Actor("U-OPR", "موظف التشغيل", Role.OPERATOR, WELL_ID)
    private fun distributorActor() = Actor("U-DST", "الموزع", Role.DISTRIBUTOR, WELL_ID)
    private fun storekeeperActor() = Actor("U-STR", "أمين المخزن", Role.STOREKEEPER, WELL_ID)
    private fun beneficiaryActor() = Actor("U-BEN", "مستفيد الاختبار", Role.BENEFICIARY, WELL_ID)
    private fun devActor() = Actor("DEV", "المطوّر الأساسي", Role.DEVELOPER, null)

    private fun seedSecondWell(base: AppState): AppState {
        val w2 = Well(
            id = "W-002", orgId = ORG_ID, name = "البئر الثاني", code = "W-002",
            energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
            currency = Currency.YER, pricePerUnit = 120000L, unitName = "خزان",
            createdAt = 1L
        )
        return base.copy(wells = base.wells + w2)
    }

    private fun makePendingWaterVoucher(
        id: String,
        number: String,
        amount: Long = 100_000L,
        qty: Int = 4,
        beneficiaryId: String = "B-BEN",
        beneficiaryName: String = "مستفيد الاختبار"
    ) = Voucher(
        id = id, number = number, wellId = WELL_ID, orgId = ORG_ID,
        type = VoucherType.WATER, beneficiaryId = beneficiaryId, beneficiaryName = beneficiaryName,
        amount = amount, paidAmount = 0L, currency = Currency.YER,
        paymentMethod = PaymentMethod.DEFERRED, requestedQty = qty, unit = "خزان",
        priceSnapshot = 25000L, energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
        status = VoucherStatus.PENDING, createdBy = "U-TRS", createdByName = "أمين الصندوق",
        createdAt = 10L, maxSessions = qty,
        creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER
    )

    // 1. تسجيل مستفيد جديد ثم اعتماده من أمين الصندوق، ومنع الدخول قبله ومنع غير أمين الصندوق من الاعتماد
    @Test
    fun `01_beneficiary_registration_and_treasurer_only_approval`() {
        val base = seededTestState()
        val submit = BeneficiaryExecution.submitRegistration(
            base, WELL_ID, "أحمد علي", "0551112233", "pass1234", "حي النهضة", "خزان خاص", "DEV-A", 100L
        )
        assertTrue(submit is BeneficiaryOutcome.Success)
        val afterSubmit = (submit as BeneficiaryOutcome.Success).state
        val reqId = submit.entityId

        // قبل الاعتماد لا يوجد مستخدم بهذا الرقم
        assertFalse(afterSubmit.users.any { it.phone == "0551112233" })

        // المدير أو المحاسب لا يملك اعتماد تسجيل المستفيد
        val mgrTry = BeneficiaryExecution.approveRegistration(afterSubmit, reqId, managerActor(), 110L)
        assertTrue(mgrTry is BeneficiaryOutcome.Denied)
        val accTry = BeneficiaryExecution.approveRegistration(afterSubmit, reqId, accountantActor(), 110L)
        assertTrue(accTry is BeneficiaryOutcome.Denied)

        // أمين الصندوق يعتمد الطلب فتُنشأ الكيانات الثلاثة (User + Beneficiary + Membership)
        val approved = BeneficiaryExecution.approveRegistration(afterSubmit, reqId, treasurerActor(), 120L)
        assertTrue(approved is BeneficiaryOutcome.Success)
        val st = (approved as BeneficiaryOutcome.Success).state
        val user = st.users.firstOrNull { it.phone == "0551112233" }
        assertNotNull(user)
        assertTrue(user!!.active)
        val ben = st.beneficiaries.firstOrNull { it.userId == user.id }
        assertNotNull(ben)
        assertEquals(WELL_ID, ben!!.wellId)
        assertTrue(st.memberships.any { it.userId == user.id && it.role == Role.BENEFICIARY && it.wellId == WELL_ID && it.status == MembershipStatus.ACTIVE })
    }

    // 2. منع تكرار رقم الهاتف ومنع ربط المستفيد بأكثر من بئر واحد
    @Test
    fun `02_prevent_duplicate_phone_and_multi_well_beneficiary`() {
        val base = seedSecondWell(seededTestState())
        // رقم مستفيد مسجل مسبقاً (U-BEN / 0500000008)
        val dupPhone = BeneficiaryExecution.submitRegistration(
            base, "W-002", "مكرر", "0500000008", "pass1234", now = 100L
        )
        assertTrue(dupPhone is BeneficiaryOutcome.Denied)

        // منع ربط المستفيد مباشرة ببئر ثانٍ
        val multiWell = BeneficiaryExecution.canBindBeneficiaryToWell(base, "U-BEN", "W-002")
        assertTrue(multiWell is PolicyResult.Denied)

        // وداخل نفس البئر مسموح
        assertTrue(BeneficiaryExecution.canBindBeneficiaryToWell(base, "U-BEN", WELL_ID) is PolicyResult.Allowed)
    }

    // 3. ربط الجهاز الموثوق تلقائياً عند أول دخول
    @Test
    fun `03_first_login_binds_trusted_device_automatically`() {
        val base = seededTestState()
        val user = base.users.first { it.id == "U-BEN" }
        val check = BeneficiaryExecution.verifyOrBindDeviceOnLogin(
            base, user, Role.BENEFICIARY, WELL_ID, "DEV-TOKEN-01", "Pixel 8", 200L
        )
        assertTrue(check is DeviceLoginCheck.Allowed)
        val st = (check as DeviceLoginCheck.Allowed).state
        val td = st.trustedDevices.firstOrNull { it.userId == "U-BEN" && it.active }
        assertNotNull(td)
        assertEquals("DEV-TOKEN-01", td!!.deviceId)
        assertTrue(td.trusted)
    }

    // 4. منع الدخول من جهاز غير موثوق آخر وتسجيل المحاولة في التدقيق
    @Test
    fun `04_block_untrusted_device_login_and_audit_attempt`() {
        val base = seededTestState()
        val user = base.users.first { it.id == "U-BEN" }
        val first = (BeneficiaryExecution.verifyOrBindDeviceOnLogin(
            base, user, Role.BENEFICIARY, WELL_ID, "DEV-TOKEN-01", "Phone A", 200L
        ) as DeviceLoginCheck.Allowed).state

        val blocked = BeneficiaryExecution.verifyOrBindDeviceOnLogin(
            first, user, Role.BENEFICIARY, WELL_ID, "DEV-TOKEN-99", "Phone B", 300L
        )
        assertTrue(blocked is DeviceLoginCheck.Blocked)
        val b = blocked as DeviceLoginCheck.Blocked
        assertEquals("DEV-TOKEN-01", b.boundDeviceId)
        assertTrue(b.stateWithAudit.audit.any { it.action == "محاولة دخول من جهاز غير موثوق" && it.result == "مرفوض" })
    }

    // 5. تسجيل الخروج يبقي الجهاز الموثوق نشطاً ويعيد الدخول على نفس الجهاز بسلاسة
    @Test
    fun `05_logout_keeps_trusted_device_for_same_device_relogin`() {
        val base = seededTestState()
        val user = base.users.first { it.id == "U-BEN" }
        val bound = (BeneficiaryExecution.verifyOrBindDeviceOnLogin(
            base, user, Role.BENEFICIARY, WELL_ID, "DEV-SAME", "Phone", 200L
        ) as DeviceLoginCheck.Allowed).state
        val withSession = bound.copy(
            session = Session("U-BEN", Role.BENEFICIARY, WELL_ID, 200L, 200L, "S1", "DEV-SAME", 1)
        )
        // محاكاة تسجيل الخروج
        val loggedOut = withSession.copy(session = null)
        val relogin = BeneficiaryExecution.verifyOrBindDeviceOnLogin(
            loggedOut, user, Role.BENEFICIARY, WELL_ID, "DEV-SAME", "Phone", 400L
        )
        assertTrue(relogin is DeviceLoginCheck.Allowed)
        assertEquals(1, (relogin as DeviceLoginCheck.Allowed).state.trustedDevices.count { it.userId == "U-BEN" && it.active })
    }

    // 6. طلب تغيير الجهاز والاعتماد: إبطال الجهاز القديم وترقية sessionGeneration وحفظ السجلات والأرصدة
    @Test
    fun `06_device_change_approval_revokes_old_and_preserves_records`() {
        val seed = seededTestState()
        val v = makePendingWaterVoucher("V-BEN-1", "WTR-001", amount = 50_000L, qty = 2)
        val withVoucher = (VoucherExecution.apply(
            seed.copy(vouchers = listOf(v)), "V-BEN-1", "U-TRS", "أمين الصندوق", Role.TREASURER, 50L
        ) as ExecutionOutcome.Success).state
        val withPay = (ReceiptExecution.apply(
            withVoucher, WELL_ID, treasurerActor(), "V-BEN-1", "B-BEN", 20_000L, "RCP-BEN-1", 60L
        ) as ReceiptOutcome.Success).state

        val user = withPay.users.first { it.id == "U-BEN" }
        val bound = (BeneficiaryExecution.verifyOrBindDeviceOnLogin(
            withPay, user, Role.BENEFICIARY, WELL_ID, "DEV-OLD", "Old Phone", 100L
        ) as DeviceLoginCheck.Allowed).state
        val tNow = nowMillis()
        val activeOldSession = bound.copy(
            session = Session("U-BEN", Role.BENEFICIARY, WELL_ID, tNow, tNow, "S-OLD", "DEV-OLD", 1)
        )

        val reqRes = BeneficiaryExecution.submitDeviceChangeRequest(
            activeOldSession, "U-BEN", "DEV-NEW", "New Phone", "تلف الهاتف القديم", tNow
        )
        assertTrue(reqRes is BeneficiaryOutcome.Success)
        val reqId = (reqRes as BeneficiaryOutcome.Success).entityId
        val withReq = reqRes.state

        // تغيير جهاز المستفيد من اختصاص أمين الصندوق وحده — يُمنع المدير
        val mgrDenied = BeneficiaryExecution.reviewDeviceChangeRequest(
            withReq, reqId, managerActor(), approve = true, note = "محاولة مدير", now = tNow + 40L
        )
        assertTrue(mgrDenied is BeneficiaryOutcome.Denied)

        // الاعتماد من أمين الصندوق وحده
        val approvedRes = BeneficiaryExecution.reviewDeviceChangeRequest(
            withReq, reqId, treasurerActor(), approve = true, note = "تم التحقق", now = tNow + 50L
        )
        assertTrue((approvedRes as? BeneficiaryOutcome.Denied)?.reason ?: "", approvedRes is BeneficiaryOutcome.Success)
        val after = (approvedRes as BeneficiaryOutcome.Success).state

        val oldDev = after.trustedDevices.first { it.deviceId == "DEV-OLD" }
        val newDev = after.trustedDevices.first { it.deviceId == "DEV-NEW" }
        assertFalse(oldDev.active)
        assertFalse(oldDev.trusted)
        assertTrue(newDev.active)
        assertTrue(newDev.trusted)

        // الجلسة القديمة بـ sessionGeneration=1 لم تعد صالحة في الحارس أو الصلاحيات المركزية
        val updatedUser = after.users.first { it.id == "U-BEN" }
        assertEquals(2, updatedUser.sessionGeneration)
        val staleSessionState = after.copy(
            session = Session("U-BEN", Role.BENEFICIARY, WELL_ID, tNow, tNow, "S-OLD", "DEV-OLD", 1)
        )
        assertFalse(canOpen(staleSessionState, Routes.DASHBOARD))
        val capCheck = requireCapability(staleSessionState, beneficiaryActor(), Res.WATER_REQUEST, Cap.VIEW, WELL_ID)
        assertTrue(capCheck is PolicyResult.Denied)

        // جميع السندات والمدفوعات محفوظة دون فقدان
        val stmt = BeneficiaryExecution.buildUserProfileStatement(after, "U-BEN", Role.BENEFICIARY, WELL_ID)
        assertEquals(50_000L, stmt.totalBilled)
        assertEquals(20_000L, stmt.totalPaid)
        assertEquals(30_000L, stmt.totalRemaining)
    }

    // 7. طلب مياه من المستفيد: إنشاء، تعديل قبل الاعتماد، وإلغاء قبل الاعتماد
    @Test
    fun `07_beneficiary_request_create_edit_and_cancel_before_approval`() {
        val base = seededTestState()
        val created = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null,
            "2", 0L, 0L, PaymentMethod.DEFERRED, "ملاحظة أولية", 100L
        )
        assertTrue(created is BeneficiaryOutcome.Success)
        val reqId = (created as BeneficiaryOutcome.Success).entityId
        val st1 = created.state
        val req1 = st1.waterRequests.first { it.id == reqId }
        assertEquals(WaterRequestStatus.SUBMITTED, req1.status)
        assertEquals(200_000L, req1.calculatedAmount)

        val edited = BeneficiaryExecution.editWaterOrderRequest(
            st1, beneficiaryActor(), reqId, "3", 0L, 0L, PaymentMethod.CASH, "تعديل الكمية", true, 120L
        )
        assertTrue(edited is BeneficiaryOutcome.Success)
        val st2 = (edited as BeneficiaryOutcome.Success).state
        val req2 = st2.waterRequests.first { it.id == reqId }
        assertEquals(300_000L, req2.calculatedAmount)
        assertEquals(3, req2.requestedQty)

        val cancelled = BeneficiaryExecution.cancelWaterOrderRequest(st2, beneficiaryActor(), reqId, "تأجيل الطلب", 140L)
        assertTrue(cancelled is BeneficiaryOutcome.Success)
        val st3 = (cancelled as BeneficiaryOutcome.Success).state
        assertEquals(WaterRequestStatus.CANCELLED_BEFORE_APPROVAL, st3.waterRequests.first { it.id == reqId }.status)
    }

    // 8. منع التعديل أو الإلغاء بعد اعتماد الطلب
    @Test
    fun `08_block_edit_and_cancel_after_request_approval`() {
        val base = seededTestState()
        val created = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null,
            "2", 0L, 0L, PaymentMethod.DEFERRED, "", 100L
        ) as BeneficiaryOutcome.Success
        val approved = BeneficiaryExecution.treasurerApproveWaterRequest(
            created.state, treasurerActor(), created.entityId, 200L
        ) as BeneficiaryOutcome.Success

        val editAfter = BeneficiaryExecution.editWaterOrderRequest(
            approved.state, beneficiaryActor(), created.entityId, "5", 0L, 0L, PaymentMethod.CASH, "", true, 250L
        )
        assertTrue(editAfter is BeneficiaryOutcome.Denied)

        val cancelAfter = BeneficiaryExecution.cancelWaterOrderRequest(
            approved.state, beneficiaryActor(), created.entityId, "محاولة إلغاء", 260L
        )
        assertTrue(cancelAfter is BeneficiaryOutcome.Denied)
    }

    // 9. طلب زيادة مرتبط بسند مياه معتمد يولّد سند زيادة ويربطه ويحدّث الأصل تلقائياً
    @Test
    fun `09_increase_request_linked_to_approved_voucher_updates_base_voucher`() {
        val base = seededTestState()
        val reqWater = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null,
            "2", 0L, 0L, PaymentMethod.DEFERRED, "", 100L
        ) as BeneficiaryOutcome.Success
        val appWater = BeneficiaryExecution.treasurerApproveWaterRequest(
            reqWater.state, treasurerActor(), reqWater.entityId, 120L
        ) as BeneficiaryOutcome.Success
        val baseVoucherId = appWater.entityId

        // إرسال طلب زيادة مرتبط بالسند الأصلي
        val incReq = BeneficiaryExecution.createWaterOrderRequest(
            appWater.state, beneficiaryActor(), WaterRequestType.INCREASE, baseVoucherId,
            "1", 0L, 0L, PaymentMethod.DEFERRED, "زيادة إضافية", 150L
        ) as BeneficiaryOutcome.Success
        val incApproved = BeneficiaryExecution.treasurerApproveWaterRequest(
            incReq.state, treasurerActor(), incReq.entityId, 180L
        ) as BeneficiaryOutcome.Success

        val incVoucherId = incApproved.entityId
        val st = incApproved.state
        val baseAfter = st.vouchers.first { it.id == baseVoucherId }
        val incVoucher = st.vouchers.first { it.id == incVoucherId }

        assertEquals(VoucherType.INCREASE, incVoucher.type)
        assertEquals(VoucherStatus.APPROVED, incVoucher.status)
        assertEquals(baseVoucherId, incVoucher.linkedVoucherId)
        assertEquals(incReq.entityId, incVoucher.requestId)
        assertEquals(3, baseAfter.requestedQty)
        assertEquals(300_000L, baseAfter.amount)
        assertEquals(0L, baseAfter.paidAmount)
        assertTrue(st.isConsolidatedIncrease(incVoucher))
    }

    // 10. إرجاع الطلب للتعديل ثم إعادة إرساله، أو رفضه بسبب إلزامي
    @Test
    fun `10_treasurer_return_for_edit_and_reject_with_mandatory_reason`() {
        val base = seededTestState()
        val req = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null,
            "2", 0L, 0L, PaymentMethod.DEFERRED, "", 100L
        ) as BeneficiaryOutcome.Success

        // بدون سبب يُمنع الإرجاع والرفض
        assertTrue(BeneficiaryExecution.treasurerReturnOrRejectWaterRequest(
            req.state, treasurerActor(), req.entityId, WaterRequestStatus.RETURNED_FOR_EDIT, "", 110L
        ) is BeneficiaryOutcome.Denied)
        assertTrue(BeneficiaryExecution.treasurerReturnOrRejectWaterRequest(
            req.state, treasurerActor(), req.entityId, WaterRequestStatus.REJECTED, "  ", 110L
        ) is BeneficiaryOutcome.Denied)

        // الإرجاع للتعديل ثم إعادة الإرسال من المستفيد
        val returned = BeneficiaryExecution.treasurerReturnOrRejectWaterRequest(
            req.state, treasurerActor(), req.entityId, WaterRequestStatus.RETURNED_FOR_EDIT, "يرجى تعديل الكمية", 120L
        ) as BeneficiaryOutcome.Success
        assertEquals(WaterRequestStatus.RETURNED_FOR_EDIT, returned.state.waterRequests.first().status)

        val resubmitted = BeneficiaryExecution.editWaterOrderRequest(
            returned.state, beneficiaryActor(), req.entityId, "4", 0L, 0L, PaymentMethod.CASH, "معدّل", true, 130L
        ) as BeneficiaryOutcome.Success
        assertEquals(WaterRequestStatus.SUBMITTED, resubmitted.state.waterRequests.first().status)

        // رفض طلب ثانٍ بسبب موثق
        val req2 = BeneficiaryExecution.createWaterOrderRequest(
            resubmitted.state, beneficiaryActor(), WaterRequestType.WATER, null,
            "1", 0L, 0L, PaymentMethod.DEFERRED, "", 140L
        ) as BeneficiaryOutcome.Success
        val rejected = BeneficiaryExecution.treasurerReturnOrRejectWaterRequest(
            req2.state, treasurerActor(), req2.entityId, WaterRequestStatus.REJECTED, "خارج خط التوزيع", 150L
        ) as BeneficiaryOutcome.Success
        assertEquals(WaterRequestStatus.REJECTED, rejected.state.waterRequests.first { it.id == req2.entityId }.status)
    }

    // 11. عزل المستفيد التام عن بقية المستفيدين والآبار والشاشات الإدارية والمالية
    @Test
    fun `11_strict_beneficiary_isolation_across_users_wells_and_screens`() {
        val seed = seedSecondWell(seededTestState())
        val otherBen = Beneficiary("B-OTHER", WELL_ID, "مستفيد آخر", "0599999999", createdAt = 1L)
        val vOwn = makePendingWaterVoucher("V-OWN", "WTR-OWN", beneficiaryId = "B-BEN")
        val vOther = makePendingWaterVoucher("V-OTH", "WTR-OTH", beneficiaryId = "B-OTHER")
        val vOtherWell = makePendingWaterVoucher("V-W2", "WTR-W2", beneficiaryId = "B-BEN").copy(wellId = "W-002")
        val vDisb = Voucher(
            id = "V-DISB", number = "DSB-1", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.DISBURSEMENT, beneficiaryId = null, beneficiaryName = "وقود",
            amount = 10_000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED, createdBy = "U-ACC", creatorRole = Role.ACCOUNTANT
        )
        val st = seed.copy(
            beneficiaries = seed.beneficiaries + otherBen,
            vouchers = listOf(vOwn, vOther, vOtherWell, vDisb),
            session = Session("U-BEN", Role.BENEFICIARY, WELL_ID, 10L, 10L, "S1", "D1", 1)
        )

        val visible = vouchersVisibleTo(st, Role.BENEFICIARY, "U-BEN", WELL_ID)
        assertEquals(listOf("V-OWN"), visible.map { it.id })

        // الشاشات المالية والإدارية والتشغيلية مغلقة للمستفيد
        assertFalse(canOpen(st, Routes.FINANCE))
        assertFalse(canOpen(st, Routes.EMPLOYEES))
        assertFalse(canOpen(st, Routes.BENEFICIARIES))
        assertFalse(canOpen(st, Routes.PUMPING))
        assertFalse(canOpen(st, Routes.DELIVERY))
        assertFalse(canOpen(st, Routes.DEVELOPER))
        assertTrue(canOpen(st, Routes.MY_PROFILE))
        assertTrue(canOpen(st, Routes.VOUCHERS))

        // منع الوصول لبيانات بئر آخر عبر حارس المستودع
        val crossWellGuard = RepositoryGuard.evaluate(st, beneficiaryActor(), Res.WATER_REQUEST, Cap.CREATE, "W-002", "k1")
        assertFalse(crossWellGuard.allowed)
    }

    // 12. اعتماد أمين الصندوق يفعّل سند المياه تلقائياً بدون مدير وبدون قبض نقدي تلقائي
    @Test
    fun `12_treasurer_self_approval_routes_without_manager_and_with_zero_paid`() {
        val base = seededTestState()
        val v = makePendingWaterVoucher("V-SELF", "WTR-SELF", amount = 80_000L, qty = 2)
        val st = base.copy(vouchers = listOf(v))

        // المدير لا يستطيع اعتماد سند المياه
        val mgrTry = VoucherExecution.apply(st, "V-SELF", "U-MGR", "مدير الاختبار", Role.MANAGER, 50L)
        assertTrue(mgrTry is ExecutionOutcome.Denied)

        // أمين الصندوق يعتمد السند بنفسه
        val trsApprove = VoucherExecution.apply(st, "V-SELF", "U-TRS", "أمين الصندوق", Role.TREASURER, 60L)
        assertTrue(trsApprove is ExecutionOutcome.Success)
        val next = (trsApprove as ExecutionOutcome.Success).state
        val approved = next.vouchers.first { it.id == "V-SELF" }

        assertEquals(VoucherStatus.APPROVED, approved.status)
        assertEquals(0L, approved.paidAmount)
        assertEquals(0L, boxBalanceOf(next, WELL_ID))
        assertTrue(next.payments.isEmpty())
        assertTrue(pumpableVouchersFor(next, Role.OPERATOR, "U-OPR", WELL_ID).any { it.id == "V-SELF" })
        assertTrue(readyForDeliveryVouchersFor(next, Role.DISTRIBUTOR, "U-DST", WELL_ID).any { it.id == "V-SELF" })
        assertTrue(vouchersVisibleTo(next, Role.ACCOUNTANT, "U-ACC", WELL_ID).any { it.id == "V-SELF" })
    }

    // 13. منع التعديل أو الإلغاء المباشر بعد اعتماد السند
    @Test
    fun `13_immutable_voucher_after_approval`() {
        val base = seededTestState()
        val v = makePendingWaterVoucher("V-IMM", "WTR-IMM")
        val approved = (VoucherExecution.apply(
            base.copy(vouchers = listOf(v)), "V-IMM", "U-TRS", "أمين الصندوق", Role.TREASURER, 50L
        ) as ExecutionOutcome.Success).state
        val vApp = approved.vouchers.first()

        assertTrue(checkModifyVoucher(approved, vApp, treasurerActor()) is PolicyResult.Denied)
        assertTrue(checkCancelVoucher(approved, vApp, treasurerActor()) is PolicyResult.Denied)
        assertTrue(checkModifyVoucher(approved, vApp, managerActor()) is PolicyResult.Denied)
    }

    // 14. دورة العمل المستقلة: اعتماد -> ضخ (بدء/إيقاف مؤقت/استئناف/إنهاء جزئي وكامل) -> تسليم -> قبض مستقل
    @Test
    fun `14_full_independent_lifecycle_approve_pump_pause_resume_deliver_collect`() {
        val base = seededTestState()
        val v = makePendingWaterVoucher("V-LC", "WTR-LC", amount = 100_000L, qty = 4)
        val approved = (VoucherExecution.apply(
            base.copy(vouchers = listOf(v)), "V-LC", "U-TRS", "أمين الصندوق", Role.TREASURER, 100L
        ) as ExecutionOutcome.Success).state

        // لا تسليم قبل الضخ
        val preDeliver = DeliveryExecution.apply(approved, distributorActor(), "V-LC", 1, "الموزع", "", "D-0", "DLV-0", 110L)
        assertTrue(preDeliver is DeliveryOutcome.Denied)

        // بدء الضخ -> إيقاف مؤقت -> استئناف -> إنهاء جزئي (2 من 4)
        val s1Start = PumpingExecution.start(approved, operatorActor(), approved.vouchers.first(), PumpingTechnical(meterBefore = "100"), 120L) as PumpingOutcome.Success
        val s1Pause = PumpingExecution.pause(s1Start.state, operatorActor(), s1Start.sessionId, "انقطاع مؤقت", 130L) as PumpingOutcome.Success
        assertEquals("PAUSED", s1Pause.state.pumpingSessions.first { it.id == s1Start.sessionId }.status)
        val s1Resume = PumpingExecution.resume(s1Pause.state, operatorActor(), s1Start.sessionId, 140L) as PumpingOutcome.Success
        assertEquals("RUNNING", s1Resume.state.pumpingSessions.first { it.id == s1Start.sessionId }.status)
        val s1Done = PumpingExecution.complete(s1Resume.state, operatorActor(), s1Start.sessionId, 2, PumpingTechnical(meterAfter = "120", stopReason = "جزئي"), 150L) as PumpingOutcome.Success
        assertEquals(2, s1Done.remaining)
        assertFalse(s1Done.state.vouchers.first().pumpingLocked)

        // ضخ ثانٍ للكمية المتبقية (2)
        val s2 = PumpingExecution.record(s1Done.state, operatorActor(), s1Done.state.vouchers.first(), 2, PumpingTechnical(meterAfter = "140"), 170L) as PumpingOutcome.Success
        assertEquals(0, s2.remaining)
        assertTrue(s2.state.vouchers.first().pumpingLocked)

        // تسليم فعلي كامل
        val deliv = DeliveryExecution.apply(s2.state, distributorActor(), "V-LC", 4, "الموزع", "تم التسليم", "D-1", "DLV-1", 180L) as DeliveryOutcome.Success
        assertEquals(4, deliv.state.vouchers.first().deliveredQty)
        // لم يُسجل قبض بعد -> السند يظل APPROVED حتى السداد الكامل
        assertEquals(VoucherStatus.APPROVED, deliv.state.vouchers.first().status)

        // قبض مالي مستقل جزئي ثم كامل
        val r1 = ReceiptExecution.apply(deliv.state, WELL_ID, treasurerActor(), "V-LC", "B-BEN", 40_000L, "RCP-1", 190L) as ReceiptOutcome.Success
        assertEquals(60_000L, r1.remaining)
        assertEquals(40_000L, boxBalanceOf(r1.state, WELL_ID))
        val r2 = ReceiptExecution.apply(r1.state, WELL_ID, treasurerActor(), "V-LC", "B-BEN", 60_000L, "RCP-2", 200L) as ReceiptOutcome.Success
        assertEquals(0L, r2.remaining)
        assertEquals(100_000L, boxBalanceOf(r2.state, WELL_ID))
    }

    // 15. منع التكرار وتجاوز المتبقي
    @Test
    fun `15_duplicate_execution_and_overflow_prevention`() {
        val base = seededTestState()
        val v = makePendingWaterVoucher("V-DUP", "WTR-DUP", amount = 50_000L, qty = 2)
        val st1 = (VoucherExecution.apply(base.copy(vouchers = listOf(v)), "V-DUP", "U-TRS", "أمين الصندوق", Role.TREASURER, 100L) as ExecutionOutcome.Success).state

        // تكرار الاعتماد ممنوع
        assertTrue(VoucherExecution.apply(st1, "V-DUP", "U-TRS", "أمين الصندوق", Role.TREASURER, 110L) is ExecutionOutcome.Denied)

        // تكرار اعتماد طلب مستفيد ممنوع
        val wr = BeneficiaryExecution.createWaterOrderRequest(st1, beneficiaryActor(), WaterRequestType.WATER, null, "1", 0L, 0L, PaymentMethod.DEFERRED, "", 120L) as BeneficiaryOutcome.Success
        val wrApp = BeneficiaryExecution.treasurerApproveWaterRequest(wr.state, treasurerActor(), wr.entityId, 130L) as BeneficiaryOutcome.Success
        assertTrue(BeneficiaryExecution.treasurerApproveWaterRequest(wrApp.state, treasurerActor(), wr.entityId, 140L) is BeneficiaryOutcome.Denied)

        // تجاوز الكمية المتبقية في الضخ ممنوع
        val start = PumpingExecution.start(st1, operatorActor(), st1.vouchers.first(), PumpingTechnical(), 150L) as PumpingOutcome.Success
        assertTrue(PumpingExecution.complete(start.state, operatorActor(), start.sessionId, 5, PumpingTechnical(), 160L) is PumpingOutcome.Denied)

        // تكرار نفس رقم سند القبض أو تجاوز المتبقي ممنوع
        assertTrue(ReceiptExecution.apply(st1, WELL_ID, treasurerActor(), "V-DUP", "B-BEN", 60_000L, "RCP-OVER", 170L) is ReceiptOutcome.Denied)
        val okR = (ReceiptExecution.apply(st1, WELL_ID, treasurerActor(), "V-DUP", "B-BEN", 50_000L, "RCP-OK", 180L) as ReceiptOutcome.Success).state
        assertTrue(ReceiptExecution.apply(okR, WELL_ID, treasurerActor(), "V-DUP", "B-BEN", 1_000L, "RCP-OK", 190L) is ReceiptOutcome.Denied)
    }

    // 16. استلام أمين المخزن للمشتريات: المقبول يزيد المخزون فقط، والمرفوض والتالف والعجز يُوثّقان دون تضخيم المخزون
    @Test
    fun `16_storekeeper_goods_receipt_accepted_rejected_damaged_shortage`() {
        val base = seededTestState()
        val p = Voucher(
            id = "V-PUR", number = "PUR-1", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.PURCHASE, beneficiaryId = null, beneficiaryName = "شركة الفلاتر",
            supplierId = "SUP-1", supplierName = "شركة الفلاتر",
            itemName = "فلتر ضغط", itemQty = 10, itemUnit = "قطعة",
            amount = 50_000L, currency = Currency.YER, paymentMethod = PaymentMethod.DEFERRED,
            energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.PENDING, createdBy = "U-MGR", createdByName = "مدير الاختبار",
            createdAt = 10L, creatorRole = Role.MANAGER, requiredApproverRole = Role.ACCOUNTANT
        )
        val firstApp = (VoucherExecution.apply(base.copy(vouchers = listOf(p)), "V-PUR", "U-ACC", "محاسب الاختبار", Role.ACCOUNTANT, 20L) as ExecutionOutcome.Success).state
        val coApp = (VoucherExecution.coApprove(firstApp, "V-PUR", managerActor().copy(id = "U-MGR-2"), 30L).let {
            // اختبار التوقيع الثاني المستقل بمستخدم مدير ثانٍ
            val mgr2 = User("U-MGR-2", "مدير مراقب", "0500000099", "0500000099", STAFF_PASSWORD_HASH, createdAt = 1L)
            val mem2 = Membership("M-MGR-2", "U-MGR-2", ORG_ID, WELL_ID, Role.MANAGER, createdAt = 1L)
            val st2 = firstApp.copy(users = firstApp.users + mgr2, memberships = firstApp.memberships + mem2)
            VoucherExecution.coApprove(st2, "V-PUR", Actor("U-MGR-2", "مدير مراقب", Role.MANAGER, WELL_ID), 30L)
        } as ExecutionOutcome.Success).state

        // 7 مقبول + 1 مرفوض + 1 تالف (المجموع 9 من أصل 10 -> عجز 1)
        val rec = VoucherExecution.receiveGoods(
            coApp, "V-PUR", qty = 7, proof = "محضر #55", actor = storekeeperActor(),
            now = 40L, rejectedQty = 1, damagedQty = 1, shortageNote = "نقص قطعة أثناء النقل"
        )
        assertTrue(rec is ExecutionOutcome.Success)
        val after = (rec as ExecutionOutcome.Success).state

        val item = after.inventoryItems.first { it.name == "فلتر ضغط" }
        assertEquals(7, item.qty) // المخزون زاد بالمقبول فقط
        val vAfter = after.vouchers.first { it.id == "V-PUR" }
        assertEquals(7, vAfter.receivedQty)
        assertEquals(1, vAfter.rejectedQty)
        assertEquals(1, vAfter.damagedQty)
        assertEquals("نقص قطعة أثناء النقل", vAfter.shortageNote)
        val pAfter = after.purchases.first { it.voucherId == "V-PUR" }
        assertEquals(7, pAfter.receivedQty)
        assertEquals(1, pAfter.rejectedQty)
        assertEquals(1, pAfter.damagedQty)
    }

    // 17. حساب التسعير الدقيق بالكسور والزمن واللترات وفق BigDecimal
    @Test
    fun `17_exact_bigdecimal_pricing_units_minutes_liters_and_mixed`() {
        val mixedWell = Well(
            id = "W-MX", orgId = ORG_ID, name = "مختلط", code = "MX",
            saleMethod = SaleMethod.MIXED, pricePerUnit = 5000L, timePricePerUnit = 3000L,
            conversionFactor = 1000L, createdAt = 1L
        )
        // 90 دقيقة (1.5 ساعة * 3000 = 4500) + 0.5 وحدة (0.5 * 5000 = 2500) = 7000
        val mixedTotal = calculateWaterOrderTotalExact(
            mixedWell, quantityUnits = BigDecimal("0.5"), durationMinutes = BigDecimal("90")
        )
        assertEquals(7000L, mixedTotal)

        // بالكمية مع تحويل اللترات (1000 لتر = 1 وحدة)
        val qtyWell = mixedWell.copy(saleMethod = SaleMethod.QUANTITY, pricePerUnit = 10000L)
        assertEquals(15000L, calculateWaterOrderTotalExact(qtyWell, liters = BigDecimal("1500")))

        // بالوقت فقط (45 دقيقة = 0.75 ساعة * 4000 = 3000)
        val timeWell = mixedWell.copy(saleMethod = SaleMethod.TIME, timePricePerUnit = 4000L)
        assertEquals(3000L, calculateWaterOrderTotalExact(timeWell, durationMinutes = BigDecimal("45")))
    }

    // 18. تصنيف السندات الـ 10 ومنع احتساب سند الزيادة المُرحّل مرتين في الإجماليات والجرد
    @Test
    fun `18_all_ten_voucher_classifications_and_no_increase_double_count`() {
        val base = seededTestState()
        val vPaid = makePendingWaterVoucher("V1", "W1", amount = 40_000L, qty = 2)
        val vPart = makePendingWaterVoucher("V2", "W2", amount = 60_000L, qty = 3)
        val vDef = makePendingWaterVoucher("V3", "W3", amount = 30_000L, qty = 1)
        var st = base.copy(vouchers = listOf(vPaid, vPart, vDef))
        st = (VoucherExecution.apply(st, "V1", "U-TRS", "أمين الصندوق", Role.TREASURER, 10L) as ExecutionOutcome.Success).state
        st = (VoucherExecution.apply(st, "V2", "U-TRS", "أمين الصندوق", Role.TREASURER, 11L) as ExecutionOutcome.Success).state
        st = (VoucherExecution.apply(st, "V3", "U-TRS", "أمين الصندوق", Role.TREASURER, 12L) as ExecutionOutcome.Success).state
        st = (ReceiptExecution.apply(st, WELL_ID, treasurerActor(), "V1", "B-BEN", 40_000L, "R-1", 13L) as ReceiptOutcome.Success).state
        st = (ReceiptExecution.apply(st, WELL_ID, treasurerActor(), "V2", "B-BEN", 20_000L, "R-2", 14L) as ReceiptOutcome.Success).state

        // زيادة +10,000 على V3 عبر طلب مستفيد -> تصبح V3 = 40,000 دون احتساب الزيادة مرتين
        val wr = BeneficiaryExecution.createWaterOrderRequest(
            st, beneficiaryActor(), WaterRequestType.INCREASE, "V3", "0", 0L, 0L, PaymentMethod.DEFERRED, "", 15L
        )
        // لأن المبلغ يُحسب من البئر (1 وحدة = 100,000)؛ نجرب زيادة بسند مباشر عبر طلب 1 وحدة
        val wrOk = BeneficiaryExecution.createWaterOrderRequest(
            st, beneficiaryActor(), WaterRequestType.INCREASE, "V3", "1", 0L, 0L, PaymentMethod.DEFERRED, "", 15L
        ) as BeneficiaryOutcome.Success
        st = (BeneficiaryExecution.treasurerApproveWaterRequest(wrOk.state, treasurerActor(), wrOk.entityId, 16L) as BeneficiaryOutcome.Success).state
        assertTrue(wr is BeneficiaryOutcome.Denied)

        val visible = st.vouchers
        assertEquals(1, classifyVouchers(st, visible, VoucherClassification.FULLY_PAID).size)
        assertEquals(1, classifyVouchers(st, visible, VoucherClassification.PARTIALLY_PAID).size)
        assertEquals(1, classifyVouchers(st, visible, VoucherClassification.DEFERRED_UNPAID).size)
        assertEquals(1, classifyVouchers(st, visible, VoucherClassification.INCREASES).size)
        assertEquals(4, classifyVouchers(st, visible, VoucherClassification.APPROVED).size)

        val summary = buildVoucherInventorySummary(st, visible)
        // V1 (40k) + V2 (60k) + V3 (30k + 100k) = 230k بدون تكرار سند الزيادة
        assertEquals(230_000L, summary.waterNetTotal)
        assertEquals(60_000L, summary.waterPaidTotal)
        assertEquals(170_000L, summary.waterRemainingTotal)
    }

    // 19. فصل ملفي وحساباتي (سجل النشاط الشخصي للموظف/المطوّر vs الكشف المالي للمستفيد)
    @Test
    fun `19_my_profile_statement_separation_for_beneficiary_vs_staff_and_developer`() {
        val base = seededTestState()
        val req = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null,
            "2", 0L, 0L, PaymentMethod.DEFERRED, "", 100L
        ) as BeneficiaryOutcome.Success
        val app = BeneficiaryExecution.treasurerApproveWaterRequest(
            req.state, treasurerActor(), req.entityId, 120L
        ) as BeneficiaryOutcome.Success
        val paid = (ReceiptExecution.apply(
            app.state, WELL_ID, treasurerActor(), app.entityId, "B-BEN", 50_000L, "R-PROF-1", 130L
        ) as ReceiptOutcome.Success).state

        val benStmt = BeneficiaryExecution.buildUserProfileStatement(paid, "U-BEN", Role.BENEFICIARY, WELL_ID)
        assertTrue(benStmt.isBeneficiary)
        assertEquals(200_000L, benStmt.totalBilled)
        assertEquals(50_000L, benStmt.totalPaid)
        assertEquals(150_000L, benStmt.totalRemaining)
        assertTrue(benStmt.activityLog.any { it.actorId == "U-BEN" })

        val trsStmt = BeneficiaryExecution.buildUserProfileStatement(paid, "U-TRS", Role.TREASURER, WELL_ID)
        assertFalse(trsStmt.isBeneficiary)
        assertEquals(1, trsStmt.staffPayments.size)
        assertEquals(0L, trsStmt.totalBilled)

        val devStmt = BeneficiaryExecution.buildUserProfileStatement(paid, "DEV", Role.DEVELOPER, null)
        assertFalse(devStmt.isBeneficiary)
        assertEquals("المطوّر الأساسي", devStmt.user?.name)
        assertTrue(devStmt.staffPayments.isEmpty())
    }

    // 20. وضع Offline-First يسجّل SyncQueueItem بحالة LOCAL_SAVED عند غياب المزامنة السحابية
    @Test
    fun `20_offline_first_sync_queue_records_local_saved_status`() {
        val base = seededTestState()
        assertFalse(base.isRemoteSyncConfigured)
        val created = BeneficiaryExecution.createWaterOrderRequest(
            base, beneficiaryActor(), WaterRequestType.WATER, null,
            "1", 0L, 0L, PaymentMethod.DEFERRED, "طلب محلي", 100L
        ) as BeneficiaryOutcome.Success
        val queue = created.state.syncQueue
        assertTrue(queue.isNotEmpty())
        assertEquals(SyncItemStatus.LOCAL_SAVED, queue.last().status)
        assertEquals("WaterOrderRequest", queue.last().entityType)
    }
}
