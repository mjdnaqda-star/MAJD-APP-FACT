package com.agon.app

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.agon.app.data.*
import com.agon.app.data.local.PreferencesRepository
import com.agon.app.data.local.WaterDatabase
import com.agon.app.data.local.waterPreferencesDataStore
import com.agon.app.viewmodel.AppViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DistributorPumpingAndSessionTest {

    private lateinit var app: Application
    private lateinit var context: Context
    private val createdDbs = mutableListOf<Pair<String, WaterDatabase>>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app.applicationContext
        runBlocking { context.waterPreferencesDataStore.edit { it.clear() } }
    }

    @After
    fun tearDown() {
        createdDbs.forEach { (name, db) ->
            runCatching { db.close() }
            context.deleteDatabase(name)
        }
        createdDbs.clear()
        runBlocking { context.waterPreferencesDataStore.edit { it.clear() } }
    }

    private fun openDiskDb(name: String = "test_dist_${UUID.randomUUID()}.db"): Pair<String, WaterDatabase> {
        val db = WaterDatabase.buildDiskDatabase(context, name)
        createdDbs += name to db
        return name to db
    }

    private fun seedWithExtraWell(
        well1VoucherQty: Int = 10,
        voucherStatus: VoucherStatus = VoucherStatus.APPROVED,
        assignedOperatorId: String? = null,
        linkedVoucherId: String? = null,
        withTrustedDistributorDevice: Boolean = false
    ): AppState {
        val base = seededTestState()
        val well2 = Well(
            id = "W-002", orgId = ORG_ID, name = "البئر الثاني", code = "W-002",
            energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
            currency = Currency.YER, pricePerUnit = 100000L, unitName = "خزان",
            createdAt = 1L
        )
        val extraUser = User("U-DST2", "موزع آخر", "0500000099", "0500000099", STAFF_PASSWORD_HASH, createdAt = 1L)
        val extraMembership = Membership("M-DST2", "U-DST2", ORG_ID, "W-002", Role.DISTRIBUTOR, createdAt = 1L)
        val ben2 = Beneficiary("B-BEN2", "W-002", "مستفيد بئر 2", "0500000088", createdAt = 1L)

        val v1 = Voucher(
            id = "V-W1-1", number = "W-001-WATER-000001", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 100000L * well1VoucherQty, paidAmount = 0L, currency = Currency.YER,
            paymentMethod = PaymentMethod.DEFERRED, requestedQty = well1VoucherQty, unit = "خزان",
            priceSnapshot = 100000L, energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = voucherStatus, createdBy = "U-TRS", createdByName = "أمين الصندوق",
            createdAt = 2000L, approvedBy = if (voucherStatus == VoucherStatus.APPROVED) "أمين الصندوق" else "",
            approvedAt = if (voucherStatus == VoucherStatus.APPROVED) 2100L else 0L,
            creatorRole = Role.TREASURER, requiredApproverRole = Role.TREASURER,
            approverId = if (voucherStatus == VoucherStatus.APPROVED) "U-TRS" else null,
            approverName = if (voucherStatus == VoucherStatus.APPROVED) "أمين الصندوق" else "",
            approverRole = if (voucherStatus == VoucherStatus.APPROVED) Role.TREASURER else null,
            assignedOperatorId = assignedOperatorId,
            maxSessions = well1VoucherQty,
            linkedVoucherId = linkedVoucherId,
            operationId = "OP-V-W1-1"
        )
        val v2 = v1.copy(
            id = "V-W2-1", number = "W-002-WATER-000001", wellId = "W-002",
            beneficiaryId = "B-BEN2", beneficiaryName = "مستفيد بئر 2",
            status = VoucherStatus.APPROVED, assignedOperatorId = null,
            operationId = "OP-V-W2-1"
        )
        val devices = if (withTrustedDistributorDevice) {
            val deviceId = SecurityManager.getOrCreateDeviceToken(context)
            listOf(
                TrustedDevice(
                    id = "TD-DST", userId = "U-DST",
                    deviceId = deviceId, deviceLabel = "TestDevice",
                    trusted = true, boundAt = 100L, lastUsedAt = 100L, active = true
                )
            )
        } else emptyList()

        return base.copy(
            wells = base.wells + well2,
            users = base.users + extraUser,
            memberships = base.memberships + extraMembership,
            beneficiaries = base.beneficiaries + ben2,
            vouchers = listOf(v1, v2),
            trustedDevices = devices,
            counters = mapOf("W-001|WATER" to 1L, "W-002|WATER" to 1L)
        )
    }

    private fun newViewModelWith(initial: AppState, dbName: String = "test_vm_${UUID.randomUUID()}.db"): Triple<String, AppRepository, AppViewModel> {
        val (name, db) = openDiskDb(dbName)
        val repo = AppRepository(context, db)
        runBlocking {
            repo.load()
            repo.mutate { initial }
        }
        val vm = AppViewModel(app, repo)
        return Triple(name, repo, vm)
    }

    @Test
    fun scenario1_distributorCanOpenAndExecutePumpingWhileOperatorRemainsIntact() {
        val (_, repo, vm) = newViewModelWith(seedWithExtraWell())

        assertNull(vm.login("0500000007", "123456"))
        assertEquals(Role.DISTRIBUTOR, vm.role)
        assertTrue(vm.canNavigate(Routes.PUMPING))
        assertTrue(vm.buttonAllowed("الضخ"))
        assertTrue(vm.buttonAllowed("اختيار للضخ"))

        val pumpable = vm.pumpableVouchers()
        assertEquals(1, pumpable.size)
        assertEquals("V-W1-1", pumpable.first().id)

        vm.selectPumpingVoucher("V-W1-1")
        assertEquals("V-W1-1", vm.selectedPumpingVoucherId.value)

        assertNull(vm.startPumping("V-W1-1", "100", "ديزل"))
        val runningId = vm.runningSessionId.value!!
        assertNull(vm.completePumping(runningId, "10", "110", "25", "12", "0", "", "1", "", "تم الضخ عبر الموزع"))

        val sessions = repo.state.value.pumpingSessions
        assertEquals(1, sessions.size)
        val s = sessions.first()
        assertEquals("V-W1-1", s.voucherId)
        assertEquals(WELL_ID, s.wellId)
        assertEquals("OP-V-W1-1", s.operationId)
        assertEquals(Role.DISTRIBUTOR, s.operatorRole)
        assertEquals("مكتمل", s.statusLabelAr())

        // التأكد أن دور موظف التشغيل (Role.OPERATOR) بقي سليماً ويعمل بنفس الكفاءة
        vm.logout()
        assertNull(vm.login("0500000004", "123456"))
        assertEquals(Role.OPERATOR, vm.role)
        assertTrue(vm.canNavigate(Routes.PUMPING))
        val secondVoucher = seedWithExtraWell().vouchers.first().copy(id = "V-W1-OP", number = "W-001-WATER-000099", operationId = "OP-V-W1-OP")
        repo.mutate { it.copy(vouchers = it.vouchers + secondVoucher) }
        assertNull(vm.startPumping("V-W1-OP", "200", "طاقة شمسية"))
        val opSession = repo.state.value.pumpingSessions.last()
        assertEquals(Role.OPERATOR, opSession.operatorRole)
        assertEquals("V-W1-OP", opSession.voucherId)
    }

    @Test
    fun scenario2_distributorEnforcesWellApprovalAndZeroFinancialAdminIsolation() {
        val pendingState = seedWithExtraWell(voucherStatus = VoucherStatus.PENDING)
        val (_, _, vmPending) = newViewModelWith(pendingState)
        assertNull(vmPending.login("0500000007", "123456"))

        // 1. منع ضخ سند غير معتمد
        assertTrue(vmPending.pumpableVouchers().isEmpty())
        val pendingErr = vmPending.startPumping("V-W1-1", "10", "ديزل")
        assertNotNull(pendingErr)

        // 2. منع ضخ سند تابع لبئر آخر (W-002) من الواجهة وPolicy وRepository
        val foreignErr = vmPending.startPumping("V-W2-1", "10", "ديزل")
        assertNotNull(foreignErr)
        val actor = Actor("U-DST", "الموزع", Role.DISTRIBUTOR, WELL_ID)
        val foreignVoucher = pendingState.vouchers.first { it.id == "V-W2-1" }
        assertTrue(checkPumpingPermission(pendingState, actor, foreignVoucher) is PolicyResult.Denied)
        assertFalse(RepositoryGuard.evaluate(pendingState, actor, Res.PUMPING, Cap.EXECUTE, "W-002", "k-foreign").allowed)

        // 3. منع ضخ سند زيادة مدمج في السند الأصلي
        val incVoucher = pendingState.vouchers.first { it.id == "V-W1-1" }.copy(
            id = "V-W1-INC",
            number = "W-001-INC-000001",
            type = VoucherType.INCREASE,
            status = VoucherStatus.APPROVED,
            linkedVoucherId = "V-W1-1"
        )
        val incState = pendingState.copy(
            vouchers = pendingState.vouchers + incVoucher,
            executedTransactionIds = pendingState.executedTransactionIds + VoucherExecution.increaseLinkKey(incVoucher.id)
        )
        assertTrue(checkPumpingPermission(incState, actor, incVoucher) is PolicyResult.Denied)

        // 4. الموزع لا يملك أي صلاحية مالية أو إدارية
        val financialAdminResources = listOf(
            Res.FUND to Cap.COLLECT,
            Res.FUND to Cap.DISBURSE,
            Res.FINANCIAL_VOUCHER to Cap.CREATE,
            Res.FINANCIAL_VOUCHER to Cap.APPROVE,
            Res.EXPENSE to Cap.CREATE,
            Res.EXPENSE to Cap.APPROVE,
            Res.PURCHASE to Cap.CREATE,
            Res.WATER_VOUCHER to Cap.CREATE,
            Res.WATER_VOUCHER to Cap.APPROVE,
            Res.WELL_SETTINGS to Cap.CREATE,
            Res.EMPLOYEE to Cap.CREATE,
            Res.INVITE to Cap.CREATE
        )
        financialAdminResources.forEach { (res, cap) ->
            assertFalse("Distributor must NOT have $res/$cap", allowed(Role.DISTRIBUTOR, res, cap))
            assertFalse(
                "RepositoryGuard must deny Distributor $res/$cap",
                RepositoryGuard.evaluate(pendingState, actor, res, cap, WELL_ID, "deny:$res:$cap").allowed
            )
        }
    }

    @Test
    fun scenario3_partialPumpingPauseResumeTimestampsAndQtyValidation() {
        val (_, repo, vm) = newViewModelWith(seedWithExtraWell(well1VoucherQty = 10))
        assertNull(vm.login("0500000007", "123456"))

        // بدء الضخ -> قيد التنفيذ
        assertNull(vm.startPumping("V-W1-1", "100", "ديزل"))
        val sessionId = vm.runningSessionId.value!!
        var ps = repo.state.value.pumpingSessions.first { it.id == sessionId }
        assertEquals("RUNNING", ps.status)
        assertEquals("قيد التنفيذ", ps.statusLabelAr())
        assertTrue(ps.startTime > 0L)

        // إيقاف مؤقت -> متوقف مؤقتاً + تسجيل وقت التوقف
        assertNull(vm.pausePumping(sessionId, "انقطاع كهرباء"))
        ps = repo.state.value.pumpingSessions.first { it.id == sessionId }
        assertEquals("PAUSED", ps.status)
        assertEquals("متوقف مؤقتاً", ps.statusLabelAr())
        assertTrue(ps.pausedAt > 0L)
        assertEquals("انقطاع كهرباء", ps.stopReason)

        // استئناف -> قيد التنفيذ + تسجيل وقت الاستئناف
        assertNull(vm.resumePumping(sessionId))
        ps = repo.state.value.pumpingSessions.first { it.id == sessionId }
        assertEquals("RUNNING", ps.status)
        assertEquals("قيد التنفيذ", ps.statusLabelAr())
        assertTrue(ps.resumedAt > 0L)

        // رفض كمية 0 وكمية تتجاوز المتبقي (11 > 10)
        assertNotNull(vm.completePumping(sessionId, "0", "100", "10", "", "", "", "", "", ""))
        assertNotNull(vm.completePumping(sessionId, "11", "111", "10", "", "", "", "", "", ""))

        // تنفيذ جزئي 4 من 10 -> توقف جزئي، السند لا يُغلق وبقي 6
        assertNull(vm.completePumping(sessionId, "4", "104", "15", "5", "", "", "", "اكتفاء جزئي", ""))
        ps = repo.state.value.pumpingSessions.first { it.id == sessionId }
        assertEquals("STOPPED", ps.status)
        assertEquals("توقف جزئي", ps.statusLabelAr())
        assertTrue(ps.endTime > 0L)
        var v = repo.state.value.vouchers.first { it.id == "V-W1-1" }
        assertEquals(4, v.pumpedQty)
        assertEquals(6, v.pumpRemaining)
        assertFalse(v.pumpingLocked)

        // استكمال المتبقي (6) -> مكتمل وإغلاق الضخ فقط
        assertNull(vm.startPumping("V-W1-1", "104", "ديزل"))
        val session2Id = vm.runningSessionId.value!!
        assertNull(vm.completePumping(session2Id, "6", "110", "20", "7", "", "", "", "", "إتمام الكمية"))
        val ps2 = repo.state.value.pumpingSessions.first { it.id == session2Id }
        assertEquals("COMPLETED", ps2.status)
        assertEquals("مكتمل", ps2.statusLabelAr())
        v = repo.state.value.vouchers.first { it.id == "V-W1-1" }
        assertEquals(10, v.pumpedQty)
        assertEquals(0, v.pumpRemaining)
        assertTrue(v.pumpingLocked)
    }

    @Test
    fun scenario4_pumpingCreatesNoDuplicateVoucherNoCashImpactAndLinksDelivery() {
        val initial = seedWithExtraWell(well1VoucherQty = 8)
        val (_, repo, vm) = newViewModelWith(initial)
        assertNull(vm.login("0500000007", "123456"))

        val beforeVoucherCount = repo.state.value.vouchers.size
        val beforeBox = boxBalanceOf(repo.state.value, WELL_ID)

        // لا يمكن التسليم قبل الضخ
        assertNotNull(vm.addDelivery("V-W1-1", "4", "الموزع", "محاولة قبل الضخ"))

        // ضخ 5 وحدات
        assertNull(vm.startPumping("V-W1-1", "50", "ديزل"))
        val sid = vm.runningSessionId.value!!
        assertNull(vm.completePumping(sid, "5", "55", "10", "", "", "", "", "", ""))

        // لم يُنشأ أي سند مالي أو مائي مكرر ولم يتغير الصندوق أو paidAmount
        assertEquals(beforeVoucherCount, repo.state.value.vouchers.size)
        assertEquals(beforeBox, boxBalanceOf(repo.state.value, WELL_ID))
        assertEquals(0L, repo.state.value.vouchers.first { it.id == "V-W1-1" }.paidAmount)
        assertTrue(repo.state.value.payments.isEmpty())

        // التسليم يرتبط بالكمية المضخوخة والسند دون تكرار في طبقة الربط المركزي
        assertNull(vm.addDelivery("V-W1-1", "5", "الموزع", "تسليم كامل الدفعة الأولى"))
        val vAfter = repo.state.value.vouchers.first { it.id == "V-W1-1" }
        assertEquals(5, vAfter.deliveredQty)
        assertEquals(1, repo.state.value.deliveries.count { it.voucherId == "V-W1-1" })

        val ops = CentralOperations.buildAllWellOperations(repo.state.value, WELL_ID)
        assertEquals(1, ops.count { it.voucherId == "V-W1-1" })
        val op = ops.first { it.voucherId == "V-W1-1" }
        assertEquals("OP-V-W1-1", op.operationId)
        assertTrue("U-DST" in op.executorIds)
        assertEquals(5, op.executedQty)
        assertEquals(5, op.deliveredQty)
    }

    @Test
    fun scenario5_encryptedSessionAndPersistentAccountsAutoRestoreAcrossRestart() = runBlocking {
        val (dbName, db1) = openDiskDb()
        val repo1 = AppRepository(context, db1)
        repo1.load()
        repo1.mutate { seedWithExtraWell() }
        val vm1 = AppViewModel(app, repo1)

        assertNull(vm1.login("0500000007", "123456"))
        val activeSess = repo1.state.value.session
        assertNotNull(activeSess)

        // التحقق من تشفير الجلسة في DataStore وعدم وجود نص صريح
        val rawPrefs = context.waterPreferencesDataStore.data.first()
        val encPayload = rawPrefs[PreferencesRepository.Keys.ENCRYPTED_SESSION]
        assertNotNull(encPayload)
        assertTrue(encPayload!!.startsWith("AESGCM1:"))
        assertNull(rawPrefs[PreferencesRepository.Keys.SESSION])
        assertFalse(encPayload.contains("U-DST"))
        assertFalse(encPayload.contains(activeSess!!.sessionId))
        assertFalse(encPayload.contains(STAFF_PASSWORD_HASH))

        // محاكاة إغلاق التطبيق وإعادة فتحه بقاعدة بيانات جديدة من القرص
        db1.close()
        val db2 = WaterDatabase.buildDiskDatabase(context, dbName)
        createdDbs += dbName to db2
        val repo2 = AppRepository(context, db2)
        repo2.load()

        val restored = repo2.state.value
        assertNotNull("Session should auto-restore on restart", restored.session)
        assertEquals("U-DST", restored.session?.userId)
        assertEquals(Role.DISTRIBUTOR, restored.session?.role)
        assertEquals(WELL_ID, restored.session?.activeWellId)
        assertEquals(activeSess.sessionId, restored.session?.sessionId)
        assertEquals(9, restored.users.size)
        assertEquals(2, restored.wells.size)
    }

    @Test
    fun scenario6_expiredSessionClearsCleanlyAndAccountsStayStrictlyIsolated() = runBlocking {
        val (dbName, db1) = openDiskDb()
        val repo1 = AppRepository(context, db1)
        repo1.load()
        val oldTime = nowMillis() - (20 * 60_000L)
        repo1.mutate {
            seedWithExtraWell().copy(
                settings = AppSettings(sessionTimeoutMinutes = 5),
                session = Session(
                    userId = "U-DST", role = Role.DISTRIBUTOR, activeWellId = WELL_ID,
                    loginAt = oldTime, lastActiveAt = oldTime,
                    sessionId = "SID-EXPIRED", deviceId = SecurityManager.getOrCreateDeviceToken(context),
                    sessionGeneration = 1
                )
            )
        }
        db1.close()

        val db2 = WaterDatabase.buildDiskDatabase(context, dbName)
        createdDbs += dbName to db2
        val repo2 = AppRepository(context, db2)
        repo2.load()

        // الجلسة المنتهية تُمسح تلقائياً من الذاكرة وDataStore
        assertNull(repo2.state.value.session)
        val rawPrefs = context.waterPreferencesDataStore.data.first()
        assertNull(rawPrefs[PreferencesRepository.Keys.ENCRYPTED_SESSION])

        // عزل البيانات بين الحسابات والآبار عند الاستعادة
        val vmBen = AppViewModel(app, repo2)
        assertNull(vmBen.login("0500000008", "123456"))
        assertEquals(Role.BENEFICIARY, vmBen.role)
        val benVisible = vmBen.visibleVouchers()
        assertTrue(benVisible.all { it.wellId == WELL_ID && it.beneficiaryId == "B-BEN" })
        assertTrue(benVisible.none { it.wellId == "W-002" })
        assertFalse(vmBen.canNavigate(Routes.PUMPING))
    }

    @Test
    fun scenario7_accountRecoveryPreservesUserIdAndAllHistoricalRecordsWithoutDuplication() {
        val seeded = seedWithExtraWell(withTrustedDistributorDevice = true)
        val existingPump = PumpingSession(
            id = "PS-HIST", voucherId = "V-W1-1", wellId = WELL_ID, seq = 1, qty = 3,
            energy = EnergyType.DIESEL, startTime = 3000L, endTime = 3500L,
            operatorName = "الموزع", operatorId = "U-DST", operatorRole = Role.DISTRIBUTOR,
            status = "STOPPED", operationId = "OP-V-W1-1", createdAt = 3500L
        )
        val stateWithHistory = seeded.copy(pumpingSessions = listOf(existingPump))
        val (_, repo, vm) = newViewModelWith(stateWithHistory)

        val userCountBefore = repo.state.value.users.size
        val membershipCountBefore = repo.state.value.memberships.size
        val beneficiaryCountBefore = repo.state.value.beneficiaries.size
        val originalUserId = repo.state.value.users.first { it.phone == "0500000007" }.id

        // فشل مع رمز بئر خاطئ
        assertNotNull(vm.recoverPasswordOnTrustedDevice("0500000007", "WRONG-WELL", "NewPass99"))

        // فشل على جهاز غير موثوق (تبديل معرف الجهاز المسجل)
        repo.mutate { st ->
            st.copy(trustedDevices = st.trustedDevices.map { it.copy(deviceId = "DEVT-DIFFERENT") })
        }
        assertNotNull(vm.recoverPasswordOnTrustedDevice("0500000007", "W-001", "NewPass99"))
        assertTrue(repo.state.value.audit.any { it.action.contains("جهاز غير موثوق") && it.result == "مرفوض" })

        // إعادة ربط الجهاز الصحيح ونجاح الاستعادة
        val thisDevice = SecurityManager.getOrCreateDeviceToken(context)
        repo.mutate { st ->
            st.copy(trustedDevices = st.trustedDevices.map { it.copy(deviceId = thisDevice) })
        }
        assertNull(vm.recoverPasswordOnTrustedDevice("0500000007", "W-001", "NewPass99"))

        // التحقق من عدم تكرار المستخدم أو العضويات أو المستفيدين وحفظ جميع السجلات المرتبطة
        val after = repo.state.value
        assertEquals(userCountBefore, after.users.size)
        assertEquals(membershipCountBefore, after.memberships.size)
        assertEquals(beneficiaryCountBefore, after.beneficiaries.size)
        val recoveredUser = after.users.first { it.phone == "0500000007" }
        assertEquals(originalUserId, recoveredUser.id)
        assertEquals(1, after.pumpingSessions.size)
        assertEquals("U-DST", after.pumpingSessions.first().operatorId)

        // الدخول بكلمة المرور القديمة مرفوض والجديدة مقبول
        assertNotNull(vm.login("0500000007", "123456"))
        assertNull(vm.login("0500000007", "NewPass99"))
    }

    @Test
    fun scenario8_offlineSyncQueueAndSchemaV2PumpingColumnsPersistAcrossReopen() = runBlocking {
        val (dbName, db1) = openDiskDb()
        val repo1 = AppRepository(context, db1)
        repo1.load()
        repo1.mutate { seedWithExtraWell(well1VoucherQty = 6, withTrustedDistributorDevice = true) }
        val vm1 = AppViewModel(app, repo1)

        assertNull(vm1.login("0500000007", "123456"))
        assertNull(vm1.startPumping("V-W1-1", "10", "ديزل"))
        val sid = vm1.runningSessionId.value!!
        assertNull(vm1.pausePumping(sid, "توقف مؤقت"))
        assertNull(vm1.resumePumping(sid))
        assertNull(vm1.completePumping(sid, "6", "16", "12", "4", "", "", "", "", "مكتمل"))
        assertNull(vm1.addDelivery("V-W1-1", "6", "الموزع", "تسليم"))
        assertNull(vm1.recoverPasswordOnTrustedDevice("0500000007", "W-001", "SyncPass99"))

        val syncActions = repo1.state.value.syncQueue.map { "${it.entityType}:${it.action}" }
        assertTrue("PumpingSession:START" in syncActions)
        assertTrue("PumpingSession:PAUSE" in syncActions)
        assertTrue("PumpingSession:RESUME" in syncActions)
        assertTrue("PumpingSession:COMPLETE" in syncActions)
        assertTrue("Delivery:CREATE" in syncActions)
        assertTrue("User:RECOVER_PASSWORD" in syncActions)
        assertTrue(repo1.state.value.syncQueue.all { it.status == SyncItemStatus.LOCAL_SAVED })

        db1.close()
        val db2 = WaterDatabase.buildDiskDatabase(context, dbName)
        createdDbs += dbName to db2
        val repo2 = AppRepository(context, db2)
        repo2.load()

        val reopenedSession = repo2.state.value.pumpingSessions.first { it.id == sid }
        assertTrue(reopenedSession.pausedAt > 0L)
        assertTrue(reopenedSession.resumedAt > 0L)
        assertEquals(Role.DISTRIBUTOR, reopenedSession.operatorRole)
        assertEquals("OP-V-W1-1", reopenedSession.operationId)
        assertEquals(syncActions.size, repo2.state.value.syncQueue.size)
    }
}
