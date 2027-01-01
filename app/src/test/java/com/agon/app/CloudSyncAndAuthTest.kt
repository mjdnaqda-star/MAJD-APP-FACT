package com.agon.app

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.agon.app.data.*
import com.agon.app.data.cloud.CloudPhase
import com.agon.app.data.cloud.CloudSyncEngine
import com.agon.app.data.cloud.cloudCollections
import com.agon.app.data.cloud.cloudDocId
import com.agon.app.data.local.WaterDatabase
import com.agon.app.data.local.waterPreferencesDataStore
import com.agon.app.ui.screens.CloudSignedOutForm
import com.agon.app.ui.screens.CloudWorkspaceForm
import com.agon.app.ui.theme.AgonAppTheme
import com.agon.app.viewmodel.AppViewModel
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class CloudSyncAndAuthTest {

    @get:Rule
    val composeRule = createComposeRule()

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

    private fun advanceUi() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.mainClock.advanceTimeBy(80L)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun firebaseConfigTargetsExpectedProjectAndApplicationId() {
        assertEquals("com.aistudio.watersystem.mjdwtr", BuildConfig.APPLICATION_ID)
        val candidates = listOf(
            File("app/google-services.json"),
            File("google-services.json")
        )
        val gsFile = candidates.firstOrNull { it.exists() }
        org.junit.Assume.assumeNotNull("google-services.json غير مدمج في المستودع العام ويُحقن عبر أسرار CI", gsFile)
        val raw = gsFile!!.readText()
        assertTrue(raw.contains("\"project_id\": \"water-management-mizan-2026\""))
        assertTrue(raw.contains("\"package_name\": \"com.aistudio.watersystem.mjdwtr\""))
    }

    @Test
    fun workspaceIdSanitizationValidationAndGenerationFollowRulesContract() {
        // Bidi marks + Arabic-Indic digits + Unicode dash + lowercase
        val dirtyId = "\u200F ws–a1b2c3\u200E١٢٣٤ "
        val cleanId = CloudSyncEngine.sanitizeWorkspaceId(dirtyId)
        assertEquals("WS-A1B2C31234", cleanId)
        assertTrue(CloudSyncEngine.isValidWorkspaceId(cleanId))

        assertFalse(CloudSyncEngine.isValidWorkspaceId(""))
        assertFalse(CloudSyncEngine.isValidWorkspaceId("ws-ab12cd34"))
        assertFalse(CloudSyncEngine.isValidWorkspaceId("WS-123"))
        assertFalse(CloudSyncEngine.isValidWorkspaceId("INVALID-123456"))

        val generated = (1..20).map { CloudSyncEngine.generateWorkspaceId() }.toSet()
        assertEquals(20, generated.size)
        generated.forEach { id ->
            assertTrue("Generated ID must satisfy rules regex: $id", CloudSyncEngine.isValidWorkspaceId(id))
        }

        assertNull(CloudSyncEngine.validateWorkspaceName("   \t  "))
        assertEquals("منظومة 12", CloudSyncEngine.validateWorkspaceName(" منظومة ١٢ "))
        assertEquals(120, CloudSyncEngine.validateWorkspaceName("أ".repeat(200))?.length)
    }

    @Test
    fun firebaseAuthAndFirestoreErrorsMapToClearArabicMessages() {
        val opNotAllowed = FirebaseAuthException("ERROR_OPERATION_NOT_ALLOWED", "disabled")
        val opMsg = CloudSyncEngine.mapAuthError(opNotAllowed)
        assertTrue(opMsg.contains("Email/Password"))

        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthException("ERROR_INVALID_EMAIL", "bad"))
                .contains("صيغة البريد")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthException("ERROR_USER_DISABLED", "disabled"))
                .contains("معطّل")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthException("ERROR_TOO_MANY_REQUESTS", "throttle"))
                .contains("محاولات كثيرة")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthWeakPasswordException("ERROR_WEAK_PASSWORD", "weak", null))
                .contains("6 أحرف")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthUserCollisionException("ERROR_EMAIL_ALREADY_IN_USE", "exists"))
                .contains("مسجل مسبقاً")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseAuthInvalidCredentialsException("ERROR_WRONG_PASSWORD", "bad"))
                .contains("غير صحيحة")
        )
        assertTrue(
            CloudSyncEngine.mapAuthError(FirebaseNetworkException("offline"))
                .contains("الإنترنت")
        )

        val denied = FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
        assertTrue(CloudSyncEngine.mapFirestoreError(denied).contains("قواعد الأمان"))
        assertTrue(CloudSyncEngine.mapFirestoreError(denied).contains("firestore.rules"))
    }

    @Test
    fun developerLocalLoginRemainsCompletelyIndependentFromCloudAuth() {
        val dbName = "test_dev_cloud_sep_${UUID.randomUUID()}.db"
        val db = WaterDatabase.buildDiskDatabase(context, dbName)
        createdDbs += dbName to db
        val repo = AppRepository(context, db)
        runBlocking {
            repo.load()
            repo.mutate { seededTestState() }
        }
        val vm = AppViewModel(app, repo)

        // Cloud is not signed in / not initialized against server, yet local developer login succeeds immediately
        assertTrue(
            vm.cloudStatus.value.phase in setOf(CloudPhase.NOT_CONFIGURED, CloudPhase.SIGNED_OUT)
        )
        val devErr = vm.login(BuildConfig.DEV_LOGIN, "Wm#2026Dev")
        assertNull(devErr)
        assertEquals(Role.DEVELOPER, vm.session?.role)
        assertEquals("DEV", vm.session?.userId)
        assertNull(vm.session?.activeWellId)
        vm.logout()

        // Local manager Room login is also unaffected by cloud status
        val mgrErr = vm.login("0500000001", "123456")
        assertNull(mgrErr)
        assertEquals(Role.MANAGER, vm.session?.role)
        assertEquals("U-MGR", vm.session?.userId)
    }

    @Test(timeout = 25_000)
    fun createWorkspaceModeAndJoinWorkspaceModeAreCompletelySeparatedWithoutErrorLeak() {
        composeRule.mainClock.autoAdvance = false
        var createdOrgName: String? = null
        var joinedWsId: String? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AgonAppTheme(darkTheme = false) {
                    CloudWorkspaceForm(
                        email = "owner@water.sys",
                        busy = false,
                        onCreate = { name, cb ->
                            createdOrgName = name
                            cb(null)
                        },
                        onJoin = { id, cb ->
                            joinedWsId = id
                            cb("معرّف مساحة العمل غير صالح")
                        },
                        onSignOut = {}
                    )
                }
            }
        }
        advanceUi()

        // 1) Initial mode = Create Workspace: Join input & invalid-ID error must NOT exist
        composeRule.onNodeWithTag("input_cloud_org_name").assertIsDisplayed()
        composeRule.onAllNodesWithTag("input_cloud_join_ws_id").assertCountEquals(0)
        composeRule.onAllNodesWithTag("cloud_join_error").assertCountEquals(0)
        composeRule.onAllNodesWithTag("cloud_create_error").assertCountEquals(0)
        composeRule.onAllNodesWithText("معرّف مساحة العمل غير صالح", substring = true).assertCountEquals(0)
        composeRule.onNodeWithTag("btn_cloud_create_workspace").assertIsNotEnabled()

        // 2) Entering org name enables Create button and calls onCreate only
        composeRule.onNodeWithTag("input_cloud_org_name").performTextInput("منظومة ميزان الرئيسية")
        advanceUi()
        composeRule.onNodeWithTag("btn_cloud_create_workspace").assertIsEnabled().performClick()
        advanceUi()
        assertEquals("منظومة ميزان الرئيسية", createdOrgName)
        assertNull(joinedWsId)

        // 3) Switching to Join mode hides org name and shows WS ID field (disabled while blank)
        composeRule.onNodeWithText("الانضمام لمساحة عمل").performClick()
        advanceUi()
        composeRule.onAllNodesWithTag("input_cloud_org_name").assertCountEquals(0)
        composeRule.onNodeWithTag("input_cloud_join_ws_id").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_cloud_join_workspace").assertIsNotEnabled()

        // 4) Entering invalid ID enables Join button and surfaces join error inside Join section only
        composeRule.onNodeWithTag("input_cloud_join_ws_id").performTextInput("BAD-ID")
        advanceUi()
        composeRule.onNodeWithTag("btn_cloud_join_workspace").assertIsEnabled().performClick()
        advanceUi()
        assertEquals("BAD-ID", joinedWsId)
        composeRule.onNodeWithTag("cloud_join_error").assertIsDisplayed()

        // 5) Editing join input clears join error immediately
        composeRule.onNodeWithTag("input_cloud_join_ws_id").performTextInput("1")
        advanceUi()
        composeRule.onAllNodesWithTag("cloud_join_error").assertCountEquals(0)

        // 6) Trigger error again then switch back to Create tab -> old Join error must be cleared & never shown in Create
        composeRule.onNodeWithTag("btn_cloud_join_workspace").performClick()
        advanceUi()
        composeRule.onNodeWithTag("cloud_join_error").assertIsDisplayed()

        composeRule.onNodeWithText("إنشاء مساحة عمل جديدة").performClick()
        advanceUi()
        composeRule.onNodeWithTag("input_cloud_org_name").assertIsDisplayed()
        composeRule.onAllNodesWithTag("cloud_join_error").assertCountEquals(0)
        composeRule.onAllNodesWithText("معرّف مساحة العمل غير صالح", substring = true).assertCountEquals(0)
    }

    @Test(timeout = 25_000)
    fun signedOutFormDisplaysConfiguredProjectId() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AgonAppTheme(darkTheme = false) {
                    CloudSignedOutForm(
                        busy = false,
                        projectId = "water-management-mizan-2026",
                        onSignIn = { _, _, cb -> cb(null) },
                        onRegister = { _, _, cb -> cb(null) }
                    )
                }
            }
        }
        advanceUi()

        composeRule.onNodeWithText("water-management-mizan-2026").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_cloud_sign_in").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_cloud_register").assertIsDisplayed()
    }

    private fun newRepo(tag: String): AppRepository {
        val dbName = "test_sync_${tag}_${UUID.randomUUID()}.db"
        val db = WaterDatabase.buildDiskDatabase(context, dbName)
        createdDbs += dbName to db
        return AppRepository(context, db).also { runBlocking { it.load() } }
    }

    @Test(timeout = 30_000)
    fun allThirtyEightAppStateCollectionsRoundTripSyncToDeviceBRoomAndSurviveReload() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
        val repoA = newRepo("devA")
        val repoB = newRepo("devB")

        val base = seededTestState()
        val fullStateA = base.copy(
            invitations = listOf(
                Invitation("INV-1", "INV-STF-TEST1", "0501112233", Role.ACCOUNTANT, ORG_ID, WELL_ID, InviteType.STAFF, InviteStatus.PENDING, 10L, Long.MAX_VALUE, "U-MGR", "مدير الاختبار")
            ),
            trustedDevices = listOf(
                TrustedDevice("TD-1", "U-TRS", "DEV-A", "Phone A", boundAt = 10L)
            ),
            deviceChangeRequests = listOf(
                DeviceChangeRequest("DCR-1", "U-TRS", "أمين الصندوق", WELL_ID, "DEV-A", "DEV-B", "Phone B", "تغيير هاتف", createdAt = 11L)
            ),
            beneficiaryRegistrations = listOf(
                BeneficiaryRegistrationRequest("REG-1", WELL_ID, "طالب تسجيل", "0509998877", STAFF_PASSWORD_HASH, createdAt = 12L)
            ),
            suppliers = listOf(Supplier("SUP-1", WELL_ID, "مورد الديزل", "0501231231")),
            inventoryItems = listOf(InventoryItem("ITM-1", WELL_ID, "ديزل", "لتر", 500, 100, "المستودع 1")),
            vouchers = listOf(
                Voucher(
                    id = "V-100", number = "W-001-WATER-000001", wellId = WELL_ID, orgId = ORG_ID,
                    type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
                    amount = 100_000L, paidAmount = 50_000L, currency = Currency.YER,
                    paymentMethod = PaymentMethod.PARTIAL, requestedQty = 1, unit = "خزان",
                    priceSnapshot = 100_000L, energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
                    status = VoucherStatus.APPROVED, createdBy = "U-TRS", createdByName = "أمين الصندوق",
                    createdAt = 20L
                )
            ),
            payments = listOf(
                Payment("PAY-100", "PAY-000001", WELL_ID, voucherId = "V-100", beneficiaryId = "B-BEN", amount = 50_000L, currency = Currency.YER, method = PaymentMethod.CASH, kind = PaymentKind.COLLECTION, beforeApproval = false, createdBy = "U-TRS", createdByName = "أمين الصندوق", createdAt = 21L, note = "تحصيل")
            ),
            waterRequests = listOf(
                WaterOrderRequest("WR-1", "WR-001", WELL_ID, ORG_ID, "B-BEN", "U-BEN", "مستفيد الاختبار", createdAt = 22L)
            ),
            pumpingSessions = listOf(
                PumpingSession("PS-1", "V-100", WELL_ID, 1, 1, EnergyType.DIESEL, 23L, 24L, "موظف التشغيل", operatorId = "U-OPR")
            ),
            deliveries = listOf(
                Delivery("DEL-1", "DEL-000001", "V-100", WELL_ID, 1, "الموزع", 24L)
            ),
            meterReadings = listOf(
                MeterReading("MR-1", WELL_ID, "V-100", "100", "110", "U-OPR", "موظف التشغيل", 25L)
            ),
            expenses = listOf(
                Expense("EXP-1", "EXP-000001", WELL_ID, "وقود", 15_000L, Currency.YER, "شراء ديزل", PaymentMethod.CASH, createdBy = "U-TRS", createdByName = "أمين الصندوق", createdAt = 26L)
            ),
            purchases = listOf(
                Purchase("PUR-1", "PUR-000001", WELL_ID, "SUP-1", "مورد الديزل", "وقود", 100, "لتر", 200L, 20_000L, Currency.YER, PaymentMethod.CASH, createdBy = "U-ACC", createdByName = "محاسب الاختبار", createdAt = 27L)
            ),
            stockMovements = listOf(
                StockMovement("STK-1", WELL_ID, "ITM-1", "ديزل", 100, "PURCHASE", "PUR-1", 28L, "إدخال")
            ),
            shifts = listOf(
                Shift("SHF-1", WELL_ID, "U-TRS", 29L, openingBalance = 10_000L)
            ),
            deposits = listOf(
                DepositRecord("DEP-1", WELL_ID, 40_000L, Currency.YER, "بنك الكريمي", "U-TRS", "أمين الصندوق", 30L)
            ),
            accountingEntries = listOf(
                AccountingEntry("AE-1", WELL_ID, "قيد تحصيل", 50_000L, Currency.YER, "الصندوق", "تحصيل سند", "U-ACC", "محاسب الاختبار", 31L, refVoucherId = "V-100")
            ),
            invoices = listOf(
                Invoice("INV-DOC-1", WELL_ID, "INV-0001", "مستفيد الاختبار", 100_000L, Currency.YER, "فاتورة مياه", "U-ACC", "محاسب الاختبار", 32L)
            ),
            statements = listOf(
                FinancialStatement("ST-1", WELL_ID, StatementType.MONTHLY_REVENUE_EXPENSE, "2026-12", listOf("إيرادات"), 50_000L, 15_000L, 35_000L, "U-ACC", "محاسب الاختبار", 33L)
            ),
            supplyOrders = listOf(
                SupplyOrder("SO-1", WELL_ID, "SO-0001", 20_000L, Currency.YER, "توريد ديزل", "U-MGR", "مدير الاختبار", 34L)
            ),
            pettyCashFunds = listOf(
                PettyCashFund("PCF-1", WELL_ID, 50_000L, 50_000L, 45_000L, "APPROVED", createdBy = "U-MGR", createdByName = "مدير الاختبار", createdAt = 35L)
            ),
            pettyCashRequests = listOf(
                PettyCashRequest("PCR-1", WELL_ID, "PCF-1", 5_000L, "صيانة عاجلة", "ATT-1", "U-OPR", "موظف التشغيل", 36L)
            ),
            pettyCashMovements = listOf(
                PettyCashMovement("PCM-1", WELL_ID, "PCF-1", "صرف", 5_000L, "شراء قطعة", "ATT-1", "U-OPR", "موظف التشغيل", 37L)
            ),
            maintenanceRecords = listOf(
                MaintenanceRecord("MNT-1", WELL_ID, "تغيير زيت", "صيانة دورية", "U-OPR", "موظف التشغيل", 38L)
            ),
            equipmentStatuses = listOf(
                EquipmentStatus("EQ-1", WELL_ID, "المضخة الرئيسية", "تعمل بكفاءة", "سليمة", "U-OPR", "موظف التشغيل", 39L)
            ),
            operationReports = listOf(
                OperationReport("OR-1", WELL_ID, "2026-12-17", listOf("تقرير تشغيل يومي"), 1, 1, 30L, "U-OPR", "موظف التشغيل", 40L)
            ),
            auditNotes = listOf(
                AuditNote("AN-1", WELL_ID, "ملاحظة رقابية", "متابعة", "لا توجد ملاحظات", "U-AUD", "المدقق", 41L, refId = "V-100")
            ),
            auditReports = listOf(
                AuditReport("AR-1", WELL_ID, "تقرير تدقيق", "2026-12", listOf("سليم"), 1, 0, "U-AUD", "المدقق", 42L)
            ),
            notifications = listOf(
                AppNotification("N-1", WELL_ID, listOf(Role.TREASURER.name), "سند جديد", "جاهز", 43L)
            ),
            audit = listOf(
                AuditEntry("A-1", "U-TRS", "أمين الصندوق", "تحصيل", "سند", "V-100", WELL_ID, 44L)
            ),
            executedTransactionIds = listOf("TX-V-100", "TX-PAY-100"),
            counters = mapOf("$WELL_ID|WATER" to 1L)
        )

        repoA.mutate { fullStateA }
        val deltas = cloudCollections.mapNotNull { it.changes(initialState(), repoA.state.value, json) }
        assertEquals("يجب تغطية كل المجموعات الـ 38 في المزامنة السحابية", 38, cloudCollections.size)
        assertEquals("يجب أن تنتج فروقات لكل الـ 38 مجموعة عند امتلائها", 38, deltas.size)

        // التحقق من عدم تسريب أي passwordHash أو sessionId أو isDeveloper:true إلى السحابة
        val usersDelta = deltas.first { it.name == "users" }
        assertTrue(usersDelta.upserts.values.all { it.wellId == "*" })
        assertTrue(usersDelta.upserts.values.none { it.json.contains(STAFF_PASSWORD_HASH) })
        assertTrue(usersDelta.upserts.values.none { it.json.contains("\"isDeveloper\":true") })
        val regDelta = deltas.first { it.name == "beneficiaryRegistrations" }
        assertTrue(regDelta.upserts.values.all { it.wellId == WELL_ID })
        assertTrue(regDelta.upserts.values.none { it.json.contains(STAFF_PASSWORD_HASH) })

        // المحاكاة الحرفية لتطبيق CloudSyncEngine على الجهاز الثاني (Room B)
        val ok = repoB.applyRemote { st ->
            deltas.fold(st) { acc, d ->
                val col = cloudCollections.first { it.name == d.name }
                col.applyRemote(acc, d.upserts.mapValues { it.value.json }, d.deletes.toSet(), json)
            }
        }
        assertTrue("تطبيق المزامنة السحابية على Room الجهاز الثاني يجب أن ينجح", ok)

        // إعادة تحميل الجهاز الثاني من SQLite مباشرة للتأكد من الحفظ الدائم في Room
        runBlocking { repoB.reloadFromDatabase() }
        val b = repoB.state.value
        assertEquals(1, b.organizations.size)
        assertEquals(1, b.wells.size)
        assertEquals(8, b.users.size)
        assertTrue("يجب ألا تنتقل بصمات كلمات المرور عبر المزامنة السحابية", b.users.all { it.passwordHash.isEmpty() })
        assertEquals(8, b.memberships.size)
        assertEquals(1, b.vouchers.size)
        assertEquals(1, b.payments.size)
        assertEquals(1, b.expenses.size)
        assertEquals(1, b.accountingEntries.size)
        assertEquals(1, b.pumpingSessions.size)
        assertEquals(1, b.deliveries.size)
        assertEquals(1, b.waterRequests.size)
        assertEquals(2, b.executedTransactionIds.size)
        assertEquals(1L, b.counters["$WELL_ID|WATER"])
    }

    @Test(timeout = 30_000)
    fun reSyncingVouchersPaymentsAndExpensesDoesNotCreateDuplicates() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
        val repoA = newRepo("dedupA")
        val repoB = newRepo("dedupB")
        repoA.mutate { seededTestState() }
        val vmA = AppViewModel(app, repoA)

        // تنفيذ عمليات مالية حقيقية على الجهاز A (سند مياه + تحصيل نقدي + مصروف)
        assertNull(vmA.login("0500000003", "123456")) // أمين الصندوق
        val voucherRes = vmA.createAndApproveWaterVoucher(
            type = VoucherType.WATER,
            beneficiaryId = "B-BEN",
            beneficiaryName = "مستفيد الاختبار",
            method = PaymentMethod.DEFERRED,
            qtyText = "2"
        )
        assertTrue(voucherRes.isSuccess)
        val createdVoucher = voucherRes.getOrThrow()
        assertNull(vmA.recordPayment(createdVoucher.id, "B-BEN", null, null, null, "500", "دفعة أولى"))
        vmA.logout()
        assertNull(vmA.login("0500000001", "123456")) // المدير ينشئ سند صرف (مصروف)
        assertNull(vmA.createExpense("وقود", "120", "شراء ديزل للمضخة", PaymentMethod.CASH))
        val disbVoucherId = repoA.state.value.vouchers.last { it.type == VoucherType.DISBURSEMENT }.id
        vmA.logout()
        assertNull(vmA.login("0500000002", "123456")) // المحاسب يعتمد سند الصرف فينتج سجل Expense حقيقي
        assertNull(vmA.approveVoucher(disbVoucherId))

        val stateA = repoA.state.value
        assertTrue(stateA.vouchers.isNotEmpty())
        assertTrue(stateA.payments.isNotEmpty())
        assertTrue(stateA.expenses.isNotEmpty())
        val deltas = cloudCollections.mapNotNull { it.changes(initialState(), stateA, json) }

        // التحقق من ثبات معرّف المستند في Firestore (لا يتولد UUID عشوائي عند إعادة الرفع)
        assertEquals(createdVoucher.id, cloudDocId(createdVoucher.id))

        // إعادة تطبيق نفس اللقطات السحابية 3 مرات متتالية على الجهاز B
        repeat(3) {
            assertTrue(
                repoB.applyRemote { st ->
                    deltas.fold(st) { acc, d ->
                        val col = cloudCollections.first { it.name == d.name }
                        col.applyRemote(acc, d.upserts.mapValues { it.value.json }, d.deletes.toSet(), json)
                    }
                }
            )
        }

        runBlocking { repoB.reloadFromDatabase() }
        val stateB = repoB.state.value
        assertEquals(stateA.vouchers.size, stateB.vouchers.size)
        assertEquals(stateA.payments.size, stateB.payments.size)
        assertEquals(stateA.expenses.size, stateB.expenses.size)
        assertEquals(stateA.accountingEntries.size, stateB.accountingEntries.size)
        assertEquals(stateA.audit.size, stateB.audit.size)
        assertEquals(stateA.counters, stateB.counters)
        assertEquals(stateA.executedTransactionIds.toSet(), stateB.executedTransactionIds.toSet())
    }

    @Test(timeout = 30_000)
    fun wellDataAndRolePermissionsRemainIsolatedBetweenUsersAfterSync() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
        val wellBId = "W-002"
        val base = seededTestState()
        val wellB = Well(
            id = wellBId, orgId = ORG_ID, name = "البئر الثاني", code = "W-002",
            energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
            currency = Currency.YER, pricePerUnit = 80_000L, unitName = "خزان", createdAt = 2L
        )
        val userWellB = User("U-TRS-B", "أمين صندوق البئر الثاني", "0500000099", "0500000099", STAFF_PASSWORD_HASH, createdAt = 2L)
        val memWellB = Membership("M-TRS-B", "U-TRS-B", ORG_ID, wellBId, Role.TREASURER, createdAt = 2L)
        val benWellB = Beneficiary("B-BEN-2", wellBId, "مستفيد البئر الثاني", "0500000098", createdAt = 2L)
        val voucherA = Voucher(
            id = "V-WELL-A", number = "W-001-WATER-000001", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 100_000L, paidAmount = 0L, currency = Currency.YER,
            paymentMethod = PaymentMethod.DEFERRED, requestedQty = 1, unit = "خزان",
            priceSnapshot = 100_000L, energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED, createdBy = "U-TRS", createdByName = "أمين الصندوق", createdAt = 10L
        )
        val voucherB = Voucher(
            id = "V-WELL-B", number = "W-002-WATER-000001", wellId = wellBId, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN-2", beneficiaryName = "مستفيد البئر الثاني",
            amount = 80_000L, paidAmount = 0L, currency = Currency.YER,
            paymentMethod = PaymentMethod.DEFERRED, requestedQty = 1, unit = "خزان",
            priceSnapshot = 80_000L, energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED, createdBy = "U-TRS-B", createdByName = "أمين صندوق البئر الثاني", createdAt = 11L
        )
        val multiWellState = base.copy(
            wells = base.wells + wellB,
            users = base.users + userWellB,
            memberships = base.memberships + memWellB,
            beneficiaries = base.beneficiaries + benWellB,
            vouchers = listOf(voucherA, voucherB)
        )

        val repoB = newRepo("isolationB")
        val deltas = cloudCollections.mapNotNull { it.changes(initialState(), multiWellState, json) }
        assertTrue(
            repoB.applyRemote { st ->
                deltas.fold(st) { acc, d ->
                    cloudCollections.first { it.name == d.name }.applyRemote(
                        acc, d.upserts.mapValues { it.value.json }, d.deletes.toSet(), json
                    )
                }
            }
        )

        // التحقق من أن المزامنة السحابية لم تنقل أي passwordHash؛ ثم تهيئة اعتماد الدخول المحلي على الجهاز B
        assertTrue(repoB.state.value.users.all { it.passwordHash.isEmpty() })
        repoB.mutate { st ->
            st.copy(users = st.users.map { if (it.id == "U-TRS") it.copy(passwordHash = STAFF_PASSWORD_HASH) else it })
        }

        val vmB = AppViewModel(app, repoB)
        assertNull(vmB.login("0500000003", "123456")) // أمين صندوق البئر W-001 فقط
        assertEquals(WELL_ID, vmB.wellId)

        // يرى سندات ومستفيدي البئر W-001 فقط
        assertEquals(listOf("V-WELL-A"), vmB.visibleVouchers().map { it.id })
        assertEquals(listOf("B-BEN"), vmB.beneficiaries().map { it.id })

        // يُرفض التبديل إلى البئر W-002 أو أي إجراء عليه
        assertNotNull(vmB.selectWell(wellBId))
        assertEquals(WELL_ID, vmB.wellId)
        val crossWellCheck = CentralPermissions.require(
            repoB.state.value, repoB.state.value.actor(), Res.WATER_VOUCHER, Cap.APPROVE, wellBId
        )
        assertTrue(crossWellCheck is PolicyResult.Denied)
    }

    @Test(timeout = 30_000)
    fun cloudSerializationStripsSecretsAndPreservesLocalCredentialsOnRemoteMerge() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
        val localState = seededTestState().copy(
            users = seededTestState().users + User(
                id = "U-LOCAL-DEV",
                name = "مستخدم محلي",
                phone = "0508887766",
                loginId = "local@water.sys",
                passwordHash = STAFF_PASSWORD_HASH,
                isDeveloper = true,
                createdAt = 50L
            ),
            audit = listOf(
                AuditEntry(
                    id = "AUD-SEC-1", actorId = "U-TRS", actorName = "أمين الصندوق",
                    action = "دخول", entity = "جلسة", entityId = "U-TRS",
                    wellId = WELL_ID, at = 51L, sessionId = "SID-SENSITIVE-TOKEN"
                )
            )
        )

        val deltas = cloudCollections.mapNotNull { it.changes(initialState(), localState, json) }
        val usersDelta = deltas.first { it.name == "users" }
        val devRecord = usersDelta.upserts.getValue("U-LOCAL-DEV")
        assertEquals("*", devRecord.wellId)
        assertFalse(devRecord.json.contains(STAFF_PASSWORD_HASH))
        assertFalse(devRecord.json.contains("\"isDeveloper\":true"))
        assertTrue(devRecord.json.contains("\"passwordHash\":\"\""))

        val auditDelta = deltas.first { it.name == "audit" }
        val auditRecord = auditDelta.upserts.getValue("AUD-SEC-1")
        assertEquals(WELL_ID, auditRecord.wellId)
        assertFalse(auditRecord.json.contains("SID-SENSITIVE-TOKEN"))
        assertTrue(auditRecord.json.contains("\"sessionId\":\"\""))

        // دمج تحديث سحابي للمستخدم (مثلاً تغيير الاسم من جهاز آخر) يجب أن يحافظ على passwordHash المحلي
        val updatedRemoteJson = devRecord.json.replace("مستخدم محلي", "مستخدم محدّث سحابياً")
        val usersCol = cloudCollections.first { it.name == "users" }
        val mergedState = usersCol.applyRemote(
            localState,
            mapOf("U-LOCAL-DEV" to updatedRemoteJson),
            emptySet(),
            json
        )
        val mergedUser = mergedState.users.first { it.id == "U-LOCAL-DEV" }
        assertEquals("مستخدم محدّث سحابياً", mergedUser.name)
        assertEquals(STAFF_PASSWORD_HASH, mergedUser.passwordHash)
        assertTrue(mergedUser.isDeveloper)
    }

    @Test(timeout = 30_000)
    fun concurrentOfflineVouchersAndRequestsFromTwoDevicesSyncWithoutNumberCollisionOrDuplicates() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
        val secPrefs = context.getSharedPreferences("water_device_identity", Context.MODE_PRIVATE)

        // جهاز A برمز جهاز ثابت
        secPrefs.edit().putString("install_device_token", "DEVT-PHONE-AAAA1111").commit()
        val repoA = newRepo("concA")
        repoA.mutate { seededTestState() }
        val vmA = AppViewModel(app, repoA)
        assertNull(vmA.login("0500000003", "123456"))
        val resA = vmA.createAndApproveWaterVoucher(VoucherType.WATER, "B-BEN", "مستفيد الاختبار", PaymentMethod.DEFERRED, "1")
        assertTrue(resA.isSuccess)
        val vA = resA.getOrThrow()
        assertNull(vmA.recordPayment(vA.id, "B-BEN", null, null, null, "250", "دفعة جهاز A"))
        vmA.logout()
        assertNull(vmA.login("0500000008", "123456"))
        val reqOutA = BeneficiaryExecution.createWaterOrderRequest(
            state = repoA.state.value,
            actor = repoA.state.value.actor(),
            requestType = WaterRequestType.WATER,
            linkedVoucherId = null,
            qtyDecimalInput = "1",
            durationMinutes = 0L,
            liters = 0L,
            paymentMethod = PaymentMethod.DEFERRED,
            notes = "طلب جهاز A",
            now = nowMillis()
        ) as BeneficiaryOutcome.Success
        repoA.mutate { reqOutA.state }

        // جهاز B منفصل دون اتصال يبدأ من الحالة الابتدائية نفسها وبرمز جهاز مختلف
        secPrefs.edit().putString("install_device_token", "DEVT-PHONE-BBBB2222").commit()
        val repoB = newRepo("concB")
        repoB.mutate { seededTestState() }
        val vmB = AppViewModel(app, repoB)
        assertNull(vmB.login("0500000003", "123456"))
        val resB = vmB.createAndApproveWaterVoucher(VoucherType.WATER, "B-BEN", "مستفيد الاختبار", PaymentMethod.DEFERRED, "1")
        assertTrue(resB.isSuccess)
        val vB = resB.getOrThrow()
        assertNull(vmB.recordPayment(vB.id, "B-BEN", null, null, null, "300", "دفعة جهاز B"))
        vmB.logout()
        assertNull(vmB.login("0500000008", "123456"))
        val reqOutB = BeneficiaryExecution.createWaterOrderRequest(
            state = repoB.state.value,
            actor = repoB.state.value.actor(),
            requestType = WaterRequestType.WATER,
            linkedVoucherId = null,
            qtyDecimalInput = "2",
            durationMinutes = 0L,
            liters = 0L,
            paymentMethod = PaymentMethod.DEFERRED,
            notes = "طلب جهاز B",
            now = nowMillis()
        ) as BeneficiaryOutcome.Success
        repoB.mutate { reqOutB.state }

        // أرقام السندات والطلبات يجب أن تكون مختلفة تماماً بين الجهازين رغم عملهما دون اتصال ومن العداد 0
        assertNotEquals("رقم سند الجهاز A و B يجب أن يختلفا", vA.number, vB.number)
        val reqA = repoA.state.value.waterRequests.single()
        val reqB = repoB.state.value.waterRequests.single()
        assertNotEquals("رقم طلب الجهاز A و B يجب أن يختلفا", reqA.requestNumber, reqB.requestNumber)

        val base = seededTestState()
        val deltasA = cloudCollections.mapNotNull { it.changes(base, repoA.state.value, json) }
        val deltasB = cloudCollections.mapNotNull { it.changes(base, repoB.state.value, json) }

        // مزامنة الجهاز A -> B ثم B -> A داخل Room SQLite الحقيقية
        assertTrue(
            repoB.applyRemote { st ->
                deltasA.fold(st) { acc, d ->
                    cloudCollections.first { it.name == d.name }.applyRemote(
                        acc, d.upserts.mapValues { it.value.json }, d.deletes.toSet(), json
                    )
                }
            }
        )
        assertTrue(
            repoA.applyRemote { st ->
                deltasB.fold(st) { acc, d ->
                    cloudCollections.first { it.name == d.name }.applyRemote(
                        acc, d.upserts.mapValues { it.value.json }, d.deletes.toSet(), json
                    )
                }
            }
        )

        runBlocking {
            repoA.reloadFromDatabase()
            repoB.reloadFromDatabase()
        }

        // كلا الجهازين يملكان نفس مجموع السندات والمدفوعات والطلبات بلا أي تعارض UNIQUE أو فقدان أو تكرار
        assertEquals(2, repoA.state.value.vouchers.size)
        assertEquals(2, repoB.state.value.vouchers.size)
        assertEquals(2, repoA.state.value.payments.size)
        assertEquals(2, repoB.state.value.payments.size)
        assertEquals(2, repoA.state.value.waterRequests.size)
        assertEquals(2, repoB.state.value.waterRequests.size)
        assertEquals(
            repoA.state.value.vouchers.map { it.number }.toSet(),
            repoB.state.value.vouchers.map { it.number }.toSet()
        )
    }

    @Test
    fun destructiveResetAndBackupRestoreNotifyCloudCommitObserver() {
        val repo = newRepo("reset_observer")
        repo.mutate { seededTestState() }
        val backup = repo.snapshot()
        var observed = 0
        repo.commitObserver = { _, _ -> observed++ }

        repo.purge { state -> state.copy(vouchers = emptyList(), payments = emptyList()) }
        assertEquals("حذف بيانات الأعمال يجب أن يصل إلى مراقب المزامنة", 1, observed)

        assertTrue(repo.restore(backup))
        assertEquals("استعادة النسخة يجب أن تصل إلى مراقب المزامنة", 2, observed)
    }

    @Test(timeout = 20_000)
    fun outboxPersistsPendingOperationsAcrossSyncEngineRestart() {
        context.getSharedPreferences("cloud_sync_state", Context.MODE_PRIVATE).edit().clear().commit()
        val repo = newRepo("outbox")
        repo.mutate { seededTestState() }

        val engine1 = CloudSyncEngine(context, repo) { "DEV-OUTBOX-1" }
        engine1.attachWorkspaceForTest("WS-OUTBOX01")
        engine1.bindRepositoryObserver()

        val vm = AppViewModel(app, repo)
        assertNull(vm.login("0500000003", "123456"))
        val res = vm.createAndApproveWaterVoucher(VoucherType.WATER, "B-BEN", "مستفيد الاختبار", PaymentMethod.CASH, "1")
        assertTrue(res.isSuccess)
        val createdVoucherId = res.getOrThrow().id
        engine1.flushWorkerForTest()

        val pendingBeforeRestart = engine1.pendingDirtyKeysSnapshot()
        assertTrue("يجب تسجيل السند في صندوق الصادر قبل الإغلاق", pendingBeforeRestart.any { it.endsWith(createdVoucherId) })
        assertTrue(engine1.status.value.pendingLocalChanges > 0)
        engine1.shutdown()

        // محاكاة إعادة تشغيل التطبيق بإنشاء CloudSyncEngine جديد على نفس Context
        val engine2 = CloudSyncEngine(context, repo) { "DEV-OUTBOX-1" }
        val pendingAfterRestart = engine2.pendingDirtyKeysSnapshot()
        assertEquals(pendingBeforeRestart, pendingAfterRestart)
        assertTrue(pendingAfterRestart.any { it.endsWith(createdVoucherId) })
        engine2.shutdown()
    }

    @Test
    fun cloudRoleWriteMatrixMatchesOperationalBoundaries() {
        assertTrue(CloudSyncEngine.roleCanWriteCollection("OWNER", "organizations"))
        assertTrue(CloudSyncEngine.roleCanWriteCollection("OWNER", "payments"))
        assertTrue(CloudSyncEngine.roleCanWriteCollection("TREASURER", "vouchers"))
        assertTrue(CloudSyncEngine.roleCanWriteCollection("TREASURER", "payments"))
        assertFalse(CloudSyncEngine.roleCanWriteCollection("TREASURER", "deliveries"))
        assertFalse(CloudSyncEngine.roleCanWriteCollection("TREASURER", "wells"))
        assertTrue(CloudSyncEngine.roleCanWriteCollection("DISTRIBUTOR", "deliveries"))
        assertFalse(CloudSyncEngine.roleCanWriteCollection("DISTRIBUTOR", "payments"))
        assertTrue(CloudSyncEngine.roleCanWriteCollection("AUDITOR", "auditNotes"))
        assertFalse(CloudSyncEngine.roleCanWriteCollection("AUDITOR", "vouchers"))
        assertFalse(CloudSyncEngine.roleCanWriteCollection("AUDITOR", "payments"))
        assertTrue(CloudSyncEngine.roleCanWriteCollection("BENEFICIARY", "waterRequests"))
        assertFalse(CloudSyncEngine.roleCanWriteCollection("BENEFICIARY", "vouchers"))
    }

    @Test
    fun inviteLinksParseDirectUrlsAppSchemeSharedMessagesAndCodesAccurately() {
        val url = InviteLinks.buildInviteUrl("INV-12345678")
        assertEquals("https://water-management-mizan-2026.web.app/invite?id=INV-12345678", url)
        val appUrl = InviteLinks.buildAppSchemeUrl("INV-12345678")
        assertEquals("watermizan://invite?id=INV-12345678", appUrl)

        val parsedUrl = InviteLinks.parseInviteTokenFromInput(url)
        assertEquals("INV-12345678", parsedUrl.inviteId)
        assertEquals("", parsedUrl.code)

        val parsedScheme = InviteLinks.parseInviteTokenFromInput(appUrl)
        assertEquals("INV-12345678", parsedScheme.inviteId)

        val parsedSharedText = InviteLinks.parseInviteTokenFromInput(
            "دعوة انضمام\nرمز الدعوة: INV-MGR-ABCD1234\nالرابط المباشر: $url"
        )
        assertEquals("INV-12345678", parsedSharedText.inviteId)
        assertEquals("INV-MGR-ABCD1234", parsedSharedText.code)

        val parsedRawCode = InviteLinks.parseInviteTokenFromInput("\u200F inv-stf-xy12zw34 ")
        assertNull(parsedRawCode.inviteId)
        assertEquals("INV-STF-XY12ZW34", parsedRawCode.code)

        val hash1 = InviteLinks.codeHash("inv-mgr-abcd1234")
        val hash2 = InviteLinks.codeHash("INV-MGR-ABCD1234")
        assertEquals(64, hash1.length)
        assertEquals(hash1, hash2)
        assertTrue(InviteLinks.phoneHashes("0500000001").isNotEmpty())
    }

    @Test
    fun cloudConflictResolutionProtectsExecutedVouchersTerminalInvitesAndWorkspaceIds() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
        val base = seededTestState()

        val localAudit = VoucherAudit(
            action = VoucherAction.EXECUTED,
            actorId = "U-TRS",
            actorName = "أمين الصندوق",
            actorRole = Role.TREASURER,
            at = 50L,
            status = VoucherStatus.EXECUTED,
            effectAmount = 100_000L,
            detail = "تأكيد محلي"
        )
        val remoteAudit = VoucherAudit(
            action = VoucherAction.APPROVED,
            actorId = "U-MGR",
            actorName = "المدير",
            actorRole = Role.MANAGER,
            at = 20L,
            status = VoucherStatus.APPROVED,
            effectAmount = 40_000L,
            detail = "اعتماد سحابي سابق"
        )
        val localExecutedVoucher = Voucher(
            id = "V-EXEC-1", number = "W-001-WATER-000010", wellId = WELL_ID, orgId = ORG_ID,
            type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
            amount = 100_000L, paidAmount = 100_000L, currency = Currency.YER,
            paymentMethod = PaymentMethod.CASH, requestedQty = 2, unit = "خزان",
            priceSnapshot = 50_000L, energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.EXECUTED, createdBy = "U-TRS", createdByName = "أمين الصندوق",
            createdAt = 10L, pumpedQty = 2, deliveredQty = 2, receivedQty = 2,
            auditTrail = listOf(localAudit)
        )
        val staleRemoteVoucher = localExecutedVoucher.copy(
            status = VoucherStatus.APPROVED,
            paidAmount = 40_000L,
            pumpedQty = 1,
            deliveredQty = 0,
            receivedQty = 0,
            auditTrail = listOf(remoteAudit)
        )

        val acceptedInvite = Invitation(
            id = "INV-TERM-1", code = "INV-MGR-TERM1", phone = "0500000001",
            role = Role.MANAGER, orgId = ORG_ID, wellId = WELL_ID,
            type = InviteType.EXISTING_WELL, status = InviteStatus.ACCEPTED,
            createdAt = 10L, expiresAt = Long.MAX_VALUE, createdBy = "DEV",
            createdByName = "المطوّر", usedAt = 50L, workspaceId = "WS-12345678",
            acceptedByUid = "uid_mgr", acceptedAt = 50L
        )
        val staleRemoteInvite = acceptedInvite.copy(
            status = InviteStatus.PENDING,
            usedAt = null,
            acceptedByUid = "",
            acceptedAt = null
        )

        val localState = base.copy(
            organizations = listOf(base.organizations.first().copy(workspaceId = "WS-12345678")),
            vouchers = listOf(localExecutedVoucher),
            invitations = listOf(acceptedInvite)
        )

        val vouchersCol = cloudCollections.first { it.name == "vouchers" }
        val afterVoucherMerge = vouchersCol.applyRemote(
            localState,
            mapOf("V-EXEC-1" to json.encodeToString(Voucher.serializer(), staleRemoteVoucher)),
            emptySet(),
            json
        )
        val mergedV = afterVoucherMerge.vouchers.single()
        assertEquals(VoucherStatus.EXECUTED, mergedV.status)
        assertEquals(100_000L, mergedV.paidAmount)
        assertEquals(2, mergedV.pumpedQty)
        assertEquals(2, mergedV.deliveredQty)
        assertEquals(2, mergedV.receivedQty)
        assertTrue(mergedV.auditTrail.any { it.detail == "تأكيد محلي" })
        assertTrue(mergedV.auditTrail.any { it.detail == "اعتماد سحابي سابق" })

        val invCol = cloudCollections.first { it.name == "invitations" }
        val afterInviteMerge = invCol.applyRemote(
            afterVoucherMerge,
            mapOf("INV-TERM-1" to json.encodeToString(Invitation.serializer(), staleRemoteInvite)),
            emptySet(),
            json
        )
        val mergedInv = afterInviteMerge.invitations.single()
        assertEquals(InviteStatus.ACCEPTED, mergedInv.status)
        assertEquals("uid_mgr", mergedInv.acceptedByUid)

        val orgCol = cloudCollections.first { it.name == "organizations" }
        val afterOrgMerge = orgCol.applyRemote(
            afterInviteMerge,
            mapOf(ORG_ID to json.encodeToString(Organization.serializer(), base.organizations.first().copy(workspaceId = ""))),
            emptySet(),
            json
        )
        assertEquals("WS-12345678", afterOrgMerge.organizations.single().workspaceId)
    }

    @Test(timeout = 30_000)
    fun fullThreeDeviceDeveloperManagerStaffInviteAndSyncFlowPreservesWellIsolation() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
        val secPrefs = context.getSharedPreferences("water_device_identity", Context.MODE_PRIVATE)

        // Device 1: Developer creates Org + Well 1 + Well 2 + Manager Invite
        secPrefs.edit().putString("install_device_token", "DEVT-DEV-0001").commit()
        val devRepo = newRepo("flowDev")
        val vmDev = AppViewModel(app, devRepo)
        assertNull(vmDev.login(BuildConfig.DEV_LOGIN, "Wm#2026Dev"))
        assertNull(vmDev.createOrganization("مؤسسة النهضة", "NAHDA"))
        val org = devRepo.state.value.organizations.single().copy(workspaceId = "WS-NAHDA2026")
        devRepo.mutate { st -> st.copy(organizations = listOf(org)) }

        assertNull(
            vmDev.createWell(
                "بئر الخير 1", "W1", org.id, "الشرق", "أحمد", "0551112233",
                EnergyType.SOLAR, SaleMethod.QUANTITY, Currency.YER, "1000", "خزان"
            )
        )
        assertNull(
            vmDev.createWell(
                "بئر الأمل 2", "W2", org.id, "الغرب", "سامي", "0559998877",
                EnergyType.DIESEL, SaleMethod.QUANTITY, Currency.YER, "1200", "خزان"
            )
        )
        val well1 = devRepo.state.value.wells.first { it.code == "W1" }
        val well2 = devRepo.state.value.wells.first { it.code == "W2" }

        assertNull(
            vmDev.createManagerInvite(
                orgId = org.id,
                wellId = well1.id,
                phone = "0551112233",
                allowCreateWell = false,
                managerName = "أحمد المدير",
                allowedPermissions = listOf(Perm.MANAGE_INVITES, Perm.VIEW_INVITES, Perm.CANCEL_INVITE, Perm.MANAGE_BENEFICIARIES)
            )
        )
        val mgrInv = devRepo.state.value.invitations.single()
        assertEquals("WS-NAHDA2026", mgrInv.workspaceId)
        assertTrue(mgrInv.inviteLink.contains(mgrInv.id))

        // Device 2: Manager opens direct link on a clean device, accepts invite via server-verified path
        secPrefs.edit().putString("install_device_token", "DEVT-MGR-0002").commit()
        val mgrRepo = newRepo("flowMgr")
        val vmMgr = AppViewModel(app, mgrRepo)
        vmMgr.handleIncomingInviteUri(mgrInv.inviteLink)
        assertEquals(mgrInv.inviteLink, vmMgr.pendingInviteToken.value)

        assertNull(
            mgrRepo.executeInvite(key = "invite-accept:${mgrInv.id}") { st ->
                InviteExecution.acceptRemoteVerifiedInvite(
                    state = st,
                    remoteInvite = mgrInv.copy(status = InviteStatus.ACCEPTED, acceptedByUid = "uid_mgr"),
                    orgSeed = org,
                    wellSeed = well1,
                    phoneRaw = "0551112233",
                    name = "أحمد المدير",
                    password = "mgrPass123",
                    userId = "U-MGR-NEW",
                    membershipId = "M-MGR-NEW",
                    notificationId = "N-MGR-NEW",
                    deviceId = vmMgr.currentDeviceId,
                    deviceLabel = "Phone Manager",
                    now = nowMillis(),
                    auditId = "A-MGR-NEW",
                    acceptedByUid = "uid_mgr"
                )
            }
        )
        vmMgr.clearPendingInviteToken()
        assertNull(vmMgr.login("0551112233", "mgrPass123"))
        assertEquals(Role.MANAGER, vmMgr.role)
        assertEquals(well1.id, vmMgr.wellId)
        // Cross-well isolation: Well 2 is NOT accessible to Manager scoped to Well 1
        assertNotNull(vmMgr.selectWell(well2.id))

        // Manager creates Staff (Treasurer) Invite + Beneficiary in Well 1
        assertNull(vmMgr.addBeneficiary("سالم العميل", "0554445566", "الحارة 1", ""))
        assertNull(vmMgr.createStaffInvite("0557776655", Role.TREASURER, "خالد أمين الصندوق", well1.id))
        val staffInv = mgrRepo.state.value.invitations.first { it.role == Role.TREASURER }
        assertEquals("WS-NAHDA2026", staffInv.workspaceId)

        // Device 3: Staff accepts invite on a third clean device, logs in, issues Voucher + Payment
        secPrefs.edit().putString("install_device_token", "DEVT-STF-0003").commit()
        val stfRepo = newRepo("flowStaff")
        val vmStf = AppViewModel(app, stfRepo)
        assertNull(
            stfRepo.executeInvite(key = "invite-accept:${staffInv.id}") { st ->
                InviteExecution.acceptRemoteVerifiedInvite(
                    state = st,
                    remoteInvite = staffInv.copy(status = InviteStatus.ACCEPTED, acceptedByUid = "uid_stf"),
                    orgSeed = org,
                    wellSeed = well1,
                    phoneRaw = "0557776655",
                    name = "خالد أمين الصندوق",
                    password = "stfPass123",
                    userId = "U-STF-NEW",
                    membershipId = "M-STF-NEW",
                    notificationId = "N-STF-NEW",
                    deviceId = vmStf.currentDeviceId,
                    deviceLabel = "Phone Staff",
                    now = nowMillis(),
                    auditId = "A-STF-NEW",
                    acceptedByUid = "uid_stf"
                )
            }
        )
        // Pull Well 1 + shared (*) records from Manager state (matching CloudSyncEngine query: wellId in [well1.id, *])
        val mgrDeltasW1 = cloudCollections.mapNotNull { col ->
            col.changes(initialState(), mgrRepo.state.value, json)?.let { d ->
                val filtered = d.upserts.filterValues { it.wellId == well1.id || it.wellId == "*" }
                if (filtered.isEmpty()) null else d.copy(upserts = filtered)
            }
        }
        val pulledToStaff = stfRepo.applyRemote { st ->
            mgrDeltasW1.fold(st) { acc, d ->
                cloudCollections.first { it.name == d.name }.applyRemote(
                    acc, d.upserts.mapValues { it.value.json }, emptySet(), json
                )
            }
        }
        assertTrue("stfRepo.applyRemote failed: ${stfRepo.lastStorageError.value}", pulledToStaff)
        assertNull(vmStf.login("0557776655", "stfPass123"))
        assertEquals(Role.TREASURER, vmStf.role)
        val ben = vmStf.beneficiaries().single()
        val voucherRes = vmStf.createAndApproveWaterVoucher(
            VoucherType.WATER, ben.id, ben.name, PaymentMethod.DEFERRED, "3"
        )
        assertTrue(voucherRes.isSuccess)
        val voucher = voucherRes.getOrThrow()
        assertNull(vmStf.recordPayment(voucher.id, ben.id, null, null, null, "1500", "تحصيل فوري"))

        // Sync Staff changes back to Manager Room -> verify zero duplicates & persisted across reload
        val stfDeltas = cloudCollections.mapNotNull { it.changes(initialState(), stfRepo.state.value, json) }
        val applied = mgrRepo.applyRemote { st ->
            stfDeltas.fold(st) { acc, d ->
                cloudCollections.first { it.name == d.name }.applyRemote(
                    acc, d.upserts.mapValues { it.value.json }, emptySet(), json
                )
            }
        }
        assertTrue("mgrRepo.applyRemote failed: ${mgrRepo.lastStorageError.value}", applied)
        runBlocking { mgrRepo.reloadFromDatabase() }
        assertEquals(1, mgrRepo.state.value.vouchers.size)
        assertEquals(voucher.number, mgrRepo.state.value.vouchers.single().number)
        assertEquals(150_000L, mgrRepo.state.value.vouchers.single().paidAmount)
        assertEquals(1, mgrRepo.state.value.payments.size)
    }
}
