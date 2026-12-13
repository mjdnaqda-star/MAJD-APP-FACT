package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/** المرحلة الخامسة — صلاحيات المشغّل / العامل. */
class OperatorPhase5Test {

    private val MGR = "U-MGR"; private val ACC = "U-ACC"; private val TRS = "U-TRS"
    private val OPR = "U-OPR"; private val WID = WELL_ID
    private fun base() = seededTestState()
    private fun stateFor(role: Role): AppState =
        base().copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WID))
    private fun actor(id: String, role: Role) = Actor(id, id, role, WID)

    private fun voucher(id: String, qty: Int = 100, status: VoucherStatus = VoucherStatus.APPROVED,
                        assigned: String? = OPR, energy: EnergyType = EnergyType.DIESEL,
                        pumped: Int = 0, locked: Boolean = false): Voucher = Voucher(
        id = id, number = "$id-N", wellId = WID, orgId = ORG_ID,
        type = VoucherType.WATER, beneficiaryId = "B1", beneficiaryName = "مستفيد",
        amount = 100000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
        requestedQty = qty, unit = "وحدة", priceSnapshot = 100000L, energy = energy,
        saleMethod = SaleMethod.QUANTITY, status = status,
        createdBy = TRS, createdByName = "محصّل", createdAt = 1000L,
        creatorRole = Role.TREASURER, requiredApproverRole = Role.MANAGER,
        maxSessions = qty.coerceIn(1, 3), assignedOperatorId = assigned,
        pumpedQty = pumped, pumpingLocked = locked
    )

    // ---------- 1) لا اختلاط بالصلاحيات المالية ----------

    @Test fun operatorHasNoFinancialFunctions() {
        val r = Role.OPERATOR; val s = stateFor(r)
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.EDIT))
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.APPROVE))
        assertFalse(allowed(r, Res.WATER_VOUCHER, Cap.ARCHIVE))
        assertFalse(allowed(r, Res.FINANCIAL_VOUCHER, Cap.CREATE))
        assertFalse(allowed(r, Res.FINANCIAL_VOUCHER, Cap.APPROVE))
        assertFalse(allowed(r, Res.FUND, Cap.VIEW))
        assertFalse(allowed(r, Res.FUND, Cap.COLLECT))
        assertFalse(allowed(r, Res.FUND, Cap.DISBURSE))
        assertFalse(allowed(r, Res.FUND, Cap.EXECUTE))
        assertFalse(allowed(r, Res.WELL_SETTINGS, Cap.EDIT))
        assertFalse(allowed(r, Res.ACCOUNT_ENTRY, Cap.CREATE))
        assertFalse(allowed(r, Res.EXPENSE, Cap.APPROVE))
        assertFalse(allowed(r, Res.PURCHASE, Cap.APPROVE))
        assertFalse(canOpen(s, Routes.FINANCE))
        assertFalse(CentralPermissions.buttonAllowed(s, "إنشاء سند مياه"))
        assertFalse(CentralPermissions.buttonAllowed(s, "تسجيل قبض"))
        assertFalse(CentralPermissions.buttonAllowed(s, "إنشاء أمر صرف"))
        assertTrue(allowed(r, Res.PUMPING, Cap.EXECUTE))
        assertTrue(allowed(r, Res.MAINTENANCE, Cap.CREATE))
        assertTrue(allowed(r, Res.REPORT, Cap.SUBMIT))
        assertTrue(allowed(r, Res.EQUIPMENT, Cap.CREATE))
    }

    @Test fun operatorScreensAndButtons() {
        val s = stateFor(Role.OPERATOR)
        val menu = allScreens.filter { it.showInDrawer && canOpen(s, it.route) }.map { it.route }
        listOf(Routes.DASHBOARD, Routes.VOUCHERS, Routes.PUMPING, Routes.MAINTENANCE,
            Routes.NOTIFICATIONS, Routes.SETTINGS).forEach { assertTrue(it in menu) }
        assertFalse(Routes.FINANCE in menu); assertFalse(Routes.DEVELOPER in menu)
        listOf("عرض المهمة", "عرض السند المرتبط", "بدء عملية الضخ", "تسجيل قراءة عداد التشغيل",
            "تسجيل الكمية المضخوخة", "تسجيل الكمية المتبقية", "إيقاف العملية",
            "تسجيل سبب التوقف", "تسجيل ساعات التشغيل", "تسجيل استهلاك الوقود أو الطاقة",
            "إرسال تقرير التشغيل", "الإبلاغ عن عطل", "طلب صيانة", "تسجيل حالة المعدات").forEach {
            assertTrue("زر بلا صلاحية: $it", CentralPermissions.buttonPermissions.containsKey(it))
            assertTrue("المشغّل لا يملك $it", CentralPermissions.buttonAllowed(s, it))
        }
    }

    // ---------- 2) لا ضخ قبل الاعتماد والإسناد ----------

    @Test fun pumpingRequiresApprovalAndPermittedOperator() {
        val s = base()
        val created = voucher("V1", status = VoucherStatus.PENDING, assigned = null)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), created) is PolicyResult.Denied)
        assertTrue(PumpingExecution.start(s, actor(OPR, Role.OPERATOR), created,
            PumpingTechnical(), 2000L) is PumpingOutcome.Denied)
        val approvedOpen = created.copy(status = VoucherStatus.APPROVED)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), approvedOpen) is PolicyResult.Allowed)
        val assignedOther = approvedOpen.copy(assignedOperatorId = "U-OPR2")
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), assignedOther) is PolicyResult.Denied)
        val assigned = approvedOpen.copy(assignedOperatorId = OPR)
        assertTrue(checkPumpingPermission(s, actor(OPR, Role.OPERATOR), assigned) is PolicyResult.Allowed)
        assertTrue(checkPumpingPermission(s, actor(MGR, Role.MANAGER), assigned) is PolicyResult.Denied)
        assertTrue(checkPumpingPermission(s, actor(TRS, Role.TREASURER), assigned) is PolicyResult.Denied)
    }

    // ---------- 3) مثال 100 ← 50 ----------

    @Test fun hundredUnitsPumpedFiftyKeepsFiftyRemainingAndDoesNotCloseVoucher() {
        val v = voucher("V2", qty = 100, status = VoucherStatus.APPROVED, assigned = OPR)
        val s = base().copy(vouchers = listOf(v))
        val started = PumpingExecution.start(s, actor(OPR, Role.OPERATOR), v,
            PumpingTechnical(meterBefore = "1000", energySource = "ديزل / مولد"), 2000L)
        assertTrue(started is PumpingOutcome.Success)
        val st = (started as PumpingOutcome.Success).state
        assertTrue(st.pumpingSessions.first().status == "RUNNING")
        assertEquals(0, st.vouchers.first().pumpedQty)
        assertEquals(0L, boxBalanceOf(st, WID))

        val done = PumpingExecution.complete(st, actor(OPR, Role.OPERATOR), started.sessionId, 50,
            PumpingTechnical(meterAfter = "1050", stopReason = "توقف المولد",
                durationMinutes = 60L, fuelLiters = 12000L, generatorHours = 1L,
                note = "ضخ جزئي"), 5000L)
        assertTrue(done is PumpingOutcome.Success)
        val next = (done as PumpingOutcome.Success).state
        assertEquals(50, done.executed)
        assertEquals(50, done.remaining)
        val nv = next.vouchers.first()
        assertEquals(50, nv.pumpedQty)
        assertEquals(50, nv.pumpRemaining)
        assertEquals(VoucherStatus.APPROVED, nv.status) // لم يُغلق باعتباره مكتملاً
        assertFalse(nv.pumpingLocked)
        assertEquals(0L, boxBalanceOf(next, WID)) // لا أثر مالي
        val ps = next.pumpingSessions.first()
        assertEquals("1000", ps.meterBefore); assertEquals("1050", ps.meterAfter)
        assertEquals("توقف المولد", ps.stopReason)
        assertEquals(60L, ps.durationMinutes)
        assertEquals(12000L, ps.fuelLiters)
        assertEquals(5000L, ps.endTime)
        assertEquals("STOPPED", ps.status)
        assertTrue(nv.auditTrail.any { it.action == VoucherAction.EXECUTED && it.detail.contains("المتبقي 50") })
    }

    @Test fun fullQuantityLocksOperationButKeepsVoucherApproved() {
        val v = voucher("V3", qty = 100)
        val out = PumpingExecution.record(base().copy(vouchers = listOf(v)), actor(OPR, Role.OPERATOR),
            v, 100, PumpingTechnical(meterBefore = "0", meterAfter = "100"), 3000L)
        assertTrue(out is PumpingOutcome.Success)
        val next = (out as PumpingOutcome.Success).state
        assertEquals(0, out.remaining)
        assertTrue(next.vouchers.first().pumpingLocked)
        assertEquals("COMPLETED", next.pumpingSessions.first().status)
        assertEquals(VoucherStatus.APPROVED, next.vouchers.first().status)
    }

    @Test fun overPumpingAndDuplicateExecutionAreRejected() {
        val v = voucher("V4", qty = 100)
        val s = base().copy(vouchers = listOf(v))
        val started = PumpingExecution.start(s, actor(OPR, Role.OPERATOR), v, PumpingTechnical(), 2000L)
        assertTrue(started is PumpingOutcome.Success)
        val st = (started as PumpingOutcome.Success).state
        assertTrue(PumpingExecution.complete(st, actor(OPR, Role.OPERATOR), started.sessionId, 150,
            PumpingTechnical(), 3000L) is PumpingOutcome.Denied)
        assertTrue(PumpingExecution.start(st, actor(OPR, Role.OPERATOR), v, PumpingTechnical(), 2500L)
            is PumpingOutcome.Denied)
        val done = PumpingExecution.complete(st, actor(OPR, Role.OPERATOR), started.sessionId, 40,
            PumpingTechnical(), 3000L)
        assertTrue(done is PumpingOutcome.Success)
        val again = PumpingExecution.complete((done as PumpingOutcome.Success).state,
            actor(OPR, Role.OPERATOR), started.sessionId, 10, PumpingTechnical(), 4000L)
        assertTrue(again is PumpingOutcome.Denied)
        assertEquals(40, done.state.vouchers.first().pumpedQty)
    }

    // ---------- 4) ربط الجلسة بالسند وأنواع التشغيل ----------

    @Test fun sessionIsLinkedToCorrectVoucherAndOperator() {
        val a = voucher("V5", qty = 10, energy = EnergyType.SOLAR)
        val b = voucher("V6", qty = 20, energy = EnergyType.GRID)
        val s = base().copy(vouchers = listOf(a, b))
        val out = PumpingExecution.record(s, actor(OPR, Role.OPERATOR), a, 5,
            PumpingTechnical(solarReading = "850 W/m2"), 3000L)
        assertTrue(out is PumpingOutcome.Success)
        val next = (out as PumpingOutcome.Success).state
        val ps = next.pumpingSessions.single()
        assertEquals("V5", ps.voucherId)
        assertEquals(WID, ps.wellId)
        assertEquals(OPR, ps.operatorId)
        assertEquals(EnergyType.SOLAR, ps.energy)
        assertEquals("850 W/m2", ps.solarReading)
        assertEquals(5, next.vouchers.first { it.id == "V5" }.pumpedQty)
        assertEquals(0, next.vouchers.first { it.id == "V6" }.pumpedQty)
    }

    @Test fun energySpecificTechnicalFieldsArePreservedPerType() {
        val cases = listOf(
            EnergyType.SOLAR to PumpingTechnical(solarReading = "900 W/m2", durationMinutes = 30L),
            EnergyType.DIESEL to PumpingTechnical(fuelLiters = 5000L, generatorHours = 2L, durationMinutes = 90L),
            EnergyType.GRID to PumpingTechnical(energyKwh = 25000L, durationMinutes = 45L),
            EnergyType.HYBRID to PumpingTechnical(energySource = "شمسي", solarReading = "700",
                fuelLiters = 2000L, energyKwh = 5000L, generatorHours = 1L, durationMinutes = 60L)
        )
        cases.forEach { (energy, tech) ->
            val v = voucher("E-$energy", qty = 10, energy = energy)
            val out = PumpingExecution.record(base().copy(vouchers = listOf(v)),
                actor(OPR, Role.OPERATOR), v, 4, tech, 3000L)
            assertTrue("$energy", out is PumpingOutcome.Success)
            val ps = (out as PumpingOutcome.Success).state.pumpingSessions.single()
            assertEquals(energy, ps.energy)
            assertEquals(tech.solarReading, ps.solarReading)
            assertEquals(tech.fuelLiters, ps.fuelLiters)
            assertEquals(tech.energyKwh, ps.energyKwh)
            assertEquals(tech.generatorHours, ps.generatorHours)
            assertEquals(tech.durationMinutes, ps.durationMinutes)
            assertEquals(4, out.executed); assertEquals(6, out.remaining)
        }
    }

    @Test fun operationReportIsComputedFromRealSessions() {
        val v = voucher("V7", qty = 100)
        val out = PumpingExecution.record(base().copy(vouchers = listOf(v)),
            actor(OPR, Role.OPERATOR), v, 50,
            PumpingTechnical(durationMinutes = 60L, stopReason = "توقف"), 3000L)
        assertTrue(out is PumpingOutcome.Success)
        val s = (out as PumpingOutcome.Success).state
        val d = OperationReports.build(s, WID)
        assertEquals(1, d.sessions)
        assertEquals(50, d.totalQty)
        assertEquals(60L, d.totalMinutes)
        assertEquals(1, d.lines.size)
        assertTrue(d.lines.first().contains("المتبقي").not() || d.lines.first().contains("50"))
        val empty = OperationReports.build(base(), WID)
        assertEquals(0, empty.sessions); assertEquals(0, empty.totalQty); assertTrue(empty.lines.isEmpty())
    }
}
