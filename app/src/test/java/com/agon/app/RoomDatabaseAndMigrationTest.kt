package com.agon.app

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.datastore.preferences.core.edit
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.agon.app.data.AppNotification
import com.agon.app.data.AppRepository
import com.agon.app.data.AppSettings
import com.agon.app.data.AppState
import com.agon.app.data.Beneficiary
import com.agon.app.data.Currency
import com.agon.app.data.Delivery
import com.agon.app.data.DocStatus
import com.agon.app.data.EnergyType
import com.agon.app.data.Expense
import com.agon.app.data.InventoryItem
import com.agon.app.data.Membership
import com.agon.app.data.Organization
import com.agon.app.data.Payment
import com.agon.app.data.PaymentKind
import com.agon.app.data.PaymentMethod
import com.agon.app.data.PumpingSession
import com.agon.app.data.Purchase
import com.agon.app.data.Role
import com.agon.app.data.SaleMethod
import com.agon.app.data.Session
import com.agon.app.data.StockMovement
import com.agon.app.data.Supplier
import com.agon.app.data.SyncItemStatus
import com.agon.app.data.SyncQueueItem
import com.agon.app.data.ThemeMode
import com.agon.app.data.User
import com.agon.app.data.Voucher
import com.agon.app.data.VoucherStatus
import com.agon.app.data.VoucherType
import com.agon.app.data.Well
import com.agon.app.data.local.DataStoreToRoomMigration
import com.agon.app.data.local.ExecutedTransactionEntity
import com.agon.app.data.local.MigrationOutcome
import com.agon.app.data.local.PreferencesRepository
import com.agon.app.data.local.RoomStateStore
import com.agon.app.data.local.WaterDatabase
import com.agon.app.data.local.toDomain
import com.agon.app.data.local.toEntity
import com.agon.app.data.local.waterPreferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomDatabaseAndMigrationTest {

    private lateinit var context: Context
    private val createdDbs = mutableListOf<Pair<String, WaterDatabase>>()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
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

    private fun openDiskDb(name: String = "test_water_${UUID.randomUUID()}.db"): Pair<String, WaterDatabase> {
        val db = WaterDatabase.buildDiskDatabase(context, name)
        createdDbs += name to db
        return name to db
    }

    private fun sampleOrg() = Organization("ORG-1", "مؤسسة المياه الحديثة", "ORG01", 1000L, true)
    private fun sampleWell(orgId: String = "ORG-1") = Well(
        id = "W-1", orgId = orgId, name = "بئر الفجر", code = "WELL-01",
        energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
        currency = Currency.YER, pricePerUnit = 150000L, unitName = "خزان", createdAt = 1000L
    )
    private fun sampleUser(id: String = "U-1", phone: String = "777000111") = User(
        id = id, name = "أمين الصندوق", phone = phone, loginId = phone,
        passwordHash = STAFF_PASSWORD_HASH, active = true, createdAt = 1000L
    )
    private fun sampleBeneficiary(id: String = "B-1", wellId: String = "W-1") = Beneficiary(
        id = id, wellId = wellId, name = "سالم محمد", phone = "777111222", createdAt = 1000L
    )
    private fun sampleVoucher(
        id: String = "V-1",
        number: String = "WELL-01-WATER-000001",
        wellId: String = "W-1",
        orgId: String = "ORG-1",
        beneficiaryId: String? = "B-1"
    ) = Voucher(
        id = id, number = number, wellId = wellId, orgId = orgId,
        type = VoucherType.WATER, beneficiaryId = beneficiaryId, beneficiaryName = "سالم محمد",
        amount = 300000L, paidAmount = 0L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
        requestedQty = 2, unit = "خزان", priceSnapshot = 150000L,
        energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
        status = VoucherStatus.APPROVED, createdBy = "U-1", createdByName = "أمين الصندوق",
        createdAt = 2000L, approvedBy = "أمين الصندوق", approvedAt = 2000L
    )

    @Test
    fun `database creation creates all tables and enforces foreign keys`() { runBlocking {
        val (_, db) = openDiskDb()

        // التأكد من إنشاء جميع جداول Room (41 جدولاً) وتفعيل المفاتيح الخارجية
        val openHelper = db.openHelper.writableDatabase
        val fkCursor = openHelper.query("PRAGMA foreign_keys")
        assertTrue(fkCursor.moveToFirst())
        assertEquals(1, fkCursor.getInt(0))
        fkCursor.close()

        val tableNames = mutableSetOf<String>()
        val tablesCursor = openHelper.query("SELECT name FROM sqlite_master WHERE type='table'")
        while (tablesCursor.moveToNext()) {
            tableNames += tablesCursor.getString(0)
        }
        tablesCursor.close()

        val expectedTables = listOf(
            "organizations", "wells", "users", "memberships", "invitations",
            "beneficiaries", "beneficiary_registrations", "trusted_devices", "device_change_requests",
            "water_order_requests", "vouchers", "pumping_sessions", "deliveries", "meter_readings",
            "equipment_statuses", "operation_reports", "maintenance_records", "shifts",
            "suppliers", "inventory_items", "stock_movements", "expenses", "purchases",
            "supply_orders", "deposits", "payments", "accounting_entries", "invoices",
            "financial_statements", "petty_cash_funds", "petty_cash_requests", "petty_cash_movements",
            "notifications", "audit_entries", "audit_notes", "audit_reports",
            "executed_transactions", "counters", "sync_queue", "backups", "drafts"
        )
        expectedTables.forEach { table ->
            assertTrue("Missing Room table: $table", table in tableNames)
        }

        // خرق المفتاح الخارجي: بئر مرتبط بمؤسسة غير موجودة يجب أن يُرفض على مستوى SQLite
        val fkWellFailed = runCatching {
            db.wellDao().insertStrict(sampleWell(orgId = "ORG-MISSING").toEntity())
        }.exceptionOrNull()
        assertTrue("Expected SQLiteConstraintException for missing orgId", fkWellFailed is SQLiteConstraintException)

        // خرق المفتاح الخارجي: سند مرتبط ببئر غير موجود يجب أن يُرفض
        db.organizationDao().insertStrict(sampleOrg().toEntity())
        val fkVoucherFailed = runCatching {
            db.voucherDao().insertStrict(sampleVoucher(wellId = "W-MISSING", beneficiaryId = null).toEntity())
        }.exceptionOrNull()
        assertTrue("Expected SQLiteConstraintException for missing wellId", fkVoucherFailed is SQLiteConstraintException)
    } }

    @Test
    fun `crud operations work cleanly via Room DAOs and reactive Flows`() { runBlocking {
        val (_, db) = openDiskDb()
        db.organizationDao().insertStrict(sampleOrg().toEntity())
        db.wellDao().insertStrict(sampleWell().toEntity())
        db.beneficiaryDao().insertStrict(sampleBeneficiary().toEntity())

        val voucher = sampleVoucher()
        db.voucherDao().insertStrict(voucher.toEntity())

        val loadedList = db.voucherDao().observeByWell("W-1").first()
        assertEquals(1, loadedList.size)
        assertEquals("WELL-01-WATER-000001", loadedList.first().number)
        assertEquals(0, loadedList.first().pumpedQty)

        // تحديث
        db.voucherDao().update(voucher.copy(pumpedQty = 2, status = VoucherStatus.EXECUTED).toEntity())
        val updated = db.voucherDao().getById("V-1")?.toDomain()
        assertNotNull(updated)
        assertEquals(2, updated!!.pumpedQty)
        assertEquals(VoucherStatus.EXECUTED, updated.status)

        // حذف
        db.voucherDao().deleteByIds(listOf("V-1"))
        assertEquals(0, db.voucherDao().count())
    } }

    @Test
    fun `operational financial data and settings persist across database close and reopen`() { runBlocking {
        val (dbName, db1) = openDiskDb()
        val repo1 = AppRepository(context, db1)
        repo1.load()

        // حفظ السجلات التشغيلية والمالية عبر AppRepository في Room + الإعدادات في DataStore
        repo1.mutate { st ->
            val org = sampleOrg()
            val well = sampleWell()
            val user = sampleUser()
            val ben = sampleBeneficiary()
            val sup = Supplier("SUP-1", "W-1", "مورد الديزل", "777888999", createdAt = 1000L)
            val item = InventoryItem("INV-I1", "W-1", "ديزل", "لتر", 500, 100, "الخزان الرئيسي")
            val move = StockMovement("SM-1", "W-1", "INV-I1", "ديزل", 500, "جرد", "INV-I1", 1000L)
            val voucher = sampleVoucher()
            val payment = Payment(
                id = "PAY-1", number = "REC-001", wellId = "W-1", voucherId = "V-1",
                beneficiaryId = "B-1", amount = 150000L, currency = Currency.YER,
                method = PaymentMethod.CASH, kind = PaymentKind.COLLECTION, beforeApproval = false,
                createdBy = "U-1", createdByName = "أمين الصندوق", createdAt = 2500L,
                receiptNo = "REC-001", operationId = "OP-V-1"
            )
            val pump = PumpingSession(
                id = "PS-1", voucherId = "V-1", wellId = "W-1", seq = 1, qty = 2,
                energy = EnergyType.SOLAR, startTime = 3000L, endTime = 3600L,
                operatorName = "مشغّل", createdAt = 3600L
            )
            val deliv = Delivery(
                "DLV-1", "WELL-01-DLV-000001", "V-1", "W-1", 0, "موزع", 0L,
                status = "PAUSED", startedAt = 3500L, pausedAt = 3900L, distributorId = "U-DST"
            )
            val exp = Expense(
                id = "EXP-1", number = "WELL-01-DIS-000001", wellId = "W-1", category = "وقود",
                amount = 50000L, currency = Currency.YER, reason = "تشغيل",
                paymentMethod = PaymentMethod.CASH, paid = 50000L, status = DocStatus.EXECUTED,
                createdBy = "U-1", createdByName = "أمين الصندوق", createdAt = 4100L, voucherId = "V-1"
            )
            val pur = Purchase(
                id = "PUR-1", number = "WELL-01-PUR-000001", wellId = "W-1", supplierId = "SUP-1",
                supplierName = "مورد الديزل", item = "ديزل", qty = 100, unit = "لتر",
                unitPrice = 1000L, amount = 100000L, currency = Currency.YER,
                paymentMethod = PaymentMethod.CASH, status = DocStatus.APPROVED,
                createdBy = "U-1", createdByName = "أمين الصندوق", createdAt = 4200L
            )
            val sync = SyncQueueItem(
                id = "SQ-1", entityType = "Voucher", entityId = "V-1", action = "APPROVE",
                wellId = "W-1", createdAt = 2000L, status = SyncItemStatus.LOCAL_SAVED,
                transactionKey = "voucher:V-1"
            )
            st.copy(
                organizations = listOf(org),
                wells = listOf(well),
                users = listOf(user),
                memberships = listOf(Membership("M-1", "U-1", "ORG-1", "W-1", Role.TREASURER, createdAt = 1000L)),
                beneficiaries = listOf(ben),
                suppliers = listOf(sup),
                inventoryItems = listOf(item),
                stockMovements = listOf(move),
                vouchers = listOf(voucher.copy(paidAmount = 150000L, pumpedQty = 2, deliveredQty = 2)),
                payments = listOf(payment),
                pumpingSessions = listOf(pump),
                deliveries = listOf(deliv),
                expenses = listOf(exp),
                purchases = listOf(pur),
                syncQueue = listOf(sync),
                counters = mapOf("WELL-01|WATER" to 1L),
                settings = st.settings.copy(themeMode = ThemeMode.DARK, sessionTimeoutMinutes = 45),
                session = Session("U-1", Role.TREASURER, "W-1", loginAt = System.currentTimeMillis(), lastActiveAt = System.currentTimeMillis())
            )
        }
        assertNull(repo1.lastStorageError.value)
        db1.close()

        // إعادة فتح قاعدة البيانات من القرص لمحاكاة إعادة تشغيل التطبيق
        val db2 = WaterDatabase.buildDiskDatabase(context, dbName)
        createdDbs += dbName to db2
        val repo2 = AppRepository(context, db2)
        repo2.load()

        val reloaded = repo2.state.value
        assertEquals(1, reloaded.organizations.size)
        assertEquals(1, reloaded.wells.size)
        assertEquals(1, reloaded.users.size)
        assertEquals(1, reloaded.beneficiaries.size)
        assertEquals(1, reloaded.vouchers.size)
        assertEquals(150000L, reloaded.vouchers.first().paidAmount)
        assertEquals(1, reloaded.payments.size)
        assertEquals("REC-001", reloaded.payments.first().receiptNo)
        assertEquals(1, reloaded.pumpingSessions.size)
        assertEquals(1, reloaded.deliveries.size)
        assertEquals("PAUSED", reloaded.deliveries.first().status)
        assertEquals(3500L, reloaded.deliveries.first().startedAt)
        assertEquals(3900L, reloaded.deliveries.first().pausedAt)
        assertEquals("U-DST", reloaded.deliveries.first().distributorId)
        assertEquals(1, reloaded.expenses.size)
        assertEquals(1, reloaded.purchases.size)
        assertEquals(1, reloaded.suppliers.size)
        assertEquals(1, reloaded.inventoryItems.size)
        assertEquals(1, reloaded.stockMovements.size)
        assertEquals(1, reloaded.syncQueue.size)
        assertEquals(1L, reloaded.counters["WELL-01|WATER"])
        assertEquals(ThemeMode.DARK, reloaded.settings.themeMode)
        assertEquals(45, reloaded.settings.sessionTimeoutMinutes)
        assertEquals("U-1", reloaded.session?.userId)

        // التحقق أن DataStore لا يحتوي مفتاح app_state القديم بل التفضيلات فقط
        assertNull(repo2.preferencesRepository.readLegacyAppStateRaw())
    } }

    @Test
    fun `prevents duplicate vouchers receipts and executed transaction keys at SQLite level`() { runBlocking {
        val (_, db) = openDiskDb()
        val repo = AppRepository(context, db)
        repo.load()

        repo.mutate { st ->
            st.copy(
                organizations = listOf(sampleOrg()),
                wells = listOf(sampleWell()),
                beneficiaries = listOf(sampleBeneficiary()),
                vouchers = listOf(sampleVoucher(id = "V-1", number = "W1-V001"))
            )
        }

        // 1. منع تكرار رقم السند في نفس البئر
        val dupVoucherAttempt = repo.mutate { st ->
            st.copy(vouchers = st.vouchers + sampleVoucher(id = "V-2", number = "W1-V001"))
        }
        assertEquals(1, dupVoucherAttempt.vouchers.size)
        assertNotNull(repo.lastStorageError.value)

        // 2. منع تكرار رقم الإيصال غير الفارغ في نفس البئر، مع السماح بإيداعات/دفعات بلا receiptNo
        val p1 = Payment(
            id = "P-1", number = "PAY-1", wellId = "W-1", voucherId = "V-1",
            amount = 50000L, currency = Currency.YER, method = PaymentMethod.CASH,
            kind = PaymentKind.COLLECTION, beforeApproval = false,
            createdBy = "U-1", createdByName = "أمين", createdAt = 1000L, receiptNo = "RCPT-77"
        )
        val pNonReceipt1 = p1.copy(id = "P-NR1", number = "PAY-2", kind = PaymentKind.EXPENSE, receiptNo = "")
        val pNonReceipt2 = p1.copy(id = "P-NR2", number = "PAY-3", kind = PaymentKind.EXPENSE, receiptNo = "")
        val afterValidPayments = repo.mutate { st ->
            st.copy(payments = listOf(p1, pNonReceipt1, pNonReceipt2))
        }
        assertEquals(3, afterValidPayments.payments.size)

        val dupReceiptState = repo.mutate { st ->
            st.copy(payments = st.payments + p1.copy(id = "P-DUP", number = "PAY-4", receiptNo = "RCPT-77"))
        }
        assertEquals(3, dupReceiptState.payments.size)
        assertNotNull(repo.lastStorageError.value)

        // 3. منع تكرار مفتاح المعاملة المنفذة
        assertTrue(repo.transact("exec-key-1") { it })
        assertFalse(repo.transact("exec-key-1") { it })
        val directDupKeyErr = runCatching {
            db.executedTransactionDao().insertStrict(ExecutedTransactionEntity("exec-key-1"))
        }.exceptionOrNull()
        assertTrue(directDupKeyErr is SQLiteConstraintException)
    } }

    @Test
    fun `atomic financial transaction rolls back completely on failure`() { runBlocking {
        val (_, db) = openDiskDb()
        val repo = AppRepository(context, db)
        repo.load()

        repo.mutate { st ->
            st.copy(
                organizations = listOf(sampleOrg()),
                wells = listOf(sampleWell()),
                beneficiaries = listOf(sampleBeneficiary()),
                vouchers = listOf(sampleVoucher(id = "V-BASE", number = "W1-BASE")),
                payments = listOf(
                    Payment(
                        id = "P-EXISTING", number = "PAY-1", wellId = "W-1", voucherId = "V-BASE",
                        amount = 100000L, currency = Currency.YER, method = PaymentMethod.CASH,
                        kind = PaymentKind.COLLECTION, beforeApproval = false,
                        createdBy = "U-1", createdByName = "أمين", createdAt = 1000L,
                        receiptNo = "R-UNIQUE-1"
                    )
                )
            )
        }

        // الحالة 1: محاولة معاملة ذرية تحتوي سنداً جديداً وإيصالاً مكرراً -> يجب أن يتراجع SQLite عن السند والإيصال والمفتاح معاً
        val txOk = repo.transact("tx-should-rollback") { st ->
            val newVoucher = sampleVoucher(id = "V-NEW", number = "W1-NEW")
            val dupPayment = Payment(
                id = "P-FAIL", number = "PAY-2", wellId = "W-1", voucherId = "V-NEW",
                amount = 100000L, currency = Currency.YER, method = PaymentMethod.CASH,
                kind = PaymentKind.COLLECTION, beforeApproval = false,
                createdBy = "U-1", createdByName = "أمين", createdAt = 2000L,
                receiptNo = "R-UNIQUE-1" // تكرار متعمد لإفشال المعاملة
            )
            st.copy(
                vouchers = st.vouchers + newVoucher,
                payments = st.payments + dupPayment
            )
        }
        assertFalse(txOk)
        assertEquals(1, db.voucherDao().count())
        assertEquals(1, db.paymentDao().count())
        assertFalse(db.executedTransactionDao().exists("tx-should-rollback"))
        assertEquals(1, repo.state.value.vouchers.size)

        // الحالة 2: تراجع مباشر داخل Room withTransaction عند رمي استثناء بعد إدراج جزئي
        val caught = runCatching {
            db.withTransaction {
                db.voucherDao().insertStrict(sampleVoucher(id = "V-PARTIAL", number = "W1-PARTIAL").toEntity())
                throw IllegalStateException("فشل محاكى أثناء الترحيل المالي")
            }
        }.exceptionOrNull()
        assertNotNull(caught)
        assertNull(db.voucherDao().getById("V-PARTIAL"))
        assertEquals(1, db.voucherDao().count())
    } }

    @Test
    fun `safe migration preserves legacy data on failure and migrates cleanly without loss`() { runBlocking {
        val (_, db) = openDiskDb()
        val prefsRepo = PreferencesRepository(context)
        val stateStore = RoomStateStore(db)

        val legacyState = seededTestState().copy(
            vouchers = listOf(
                Voucher(
                    id = "V-LEG-1", number = "W-001-WATER-000001", wellId = WELL_ID, orgId = ORG_ID,
                    type = VoucherType.WATER, beneficiaryId = "B-BEN", beneficiaryName = "مستفيد الاختبار",
                    amount = 200000L, paidAmount = 100000L, currency = Currency.YER, paymentMethod = PaymentMethod.PARTIAL,
                    requestedQty = 2, unit = "خزان", priceSnapshot = 100000L,
                    energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
                    status = VoucherStatus.APPROVED, createdBy = "U-TRS", createdByName = "أمين الصندوق", createdAt = 5000L
                )
            ),
            payments = listOf(
                Payment(
                    id = "P-LEG-1", number = "R-100", wellId = WELL_ID, voucherId = "V-LEG-1",
                    beneficiaryId = "B-BEN", amount = 100000L, currency = Currency.YER,
                    method = PaymentMethod.CASH, kind = PaymentKind.COLLECTION, beforeApproval = false,
                    createdBy = "U-TRS", createdByName = "أمين الصندوق", createdAt = 5100L, receiptNo = "R-100"
                )
            ),
            notifications = listOf(
                AppNotification("N-1", WELL_ID, listOf(Role.OPERATOR.name), "سند جديد", "تفاصيل", 5200L)
            ),
            syncQueue = listOf(
                SyncQueueItem("SQ-LEG-1", "Voucher", "V-LEG-1", "APPROVE", WELL_ID, 5000L, SyncItemStatus.LOCAL_SAVED)
            ),
            executedTransactionIds = listOf("voucher:V-LEG-1"),
            counters = mapOf("W-001|WATER" to 1L),
            settings = AppSettings(themeMode = ThemeMode.LIGHT, sessionTimeoutMinutes = 60),
            session = Session("U-TRS", Role.TREASURER, WELL_ID, loginAt = System.currentTimeMillis(), lastActiveAt = System.currentTimeMillis())
        )
        val legacyRaw = json.encodeToString(AppState.serializer(), legacyState)

        // كتابة حالة DataStore القديمة
        context.waterPreferencesDataStore.edit { prefs ->
            prefs[PreferencesRepository.Keys.LEGACY_APP_STATE] = legacyRaw
        }

        // 1. محاكاة فشل أثناء الترحيل: يجب تراجع Room بالكامل وبقاء app_state في DataStore كما هو دون مسح
        val failingMigration = DataStoreToRoomMigration(db, prefsRepo, stateStore) {
            throw IllegalStateException("خطأ تحقّق محاكى أثناء الترحيل")
        }
        val failedOutcome = failingMigration.migrateIfNeeded()
        assertTrue(failedOutcome is MigrationOutcome.Failed)
        assertEquals(0, db.organizationDao().count())
        assertEquals(0, db.voucherDao().count())
        assertFalse(prefsRepo.isMigratedToRoom())
        assertEquals(legacyRaw, prefsRepo.readLegacyAppStateRaw())

        // 2. تشغيل الترحيل الفعلي عبر AppRepository.load()
        val repo = AppRepository(context, db)
        repo.load()

        assertTrue(repo.lastMigrationOutcome.value is MigrationOutcome.Migrated)
        assertTrue(prefsRepo.isMigratedToRoom())
        // بعد التحقق فقط يتم مسح app_state من DataStore
        assertNull(prefsRepo.readLegacyAppStateRaw())

        // التحقق من عدم فقدان أي بيانات تشغيلية أو مالية أو تفضيلات
        assertEquals(1, db.organizationDao().count())
        assertEquals(1, db.wellDao().count())
        assertEquals(8, db.userDao().count())
        assertEquals(8, db.membershipDao().count())
        assertEquals(1, db.beneficiaryDao().count())
        assertEquals(1, db.voucherDao().count())
        assertEquals(1, db.paymentDao().count())
        assertEquals(1, db.notificationDao().count())
        assertEquals(1, db.syncQueueDao().count())
        assertTrue(db.executedTransactionDao().exists("voucher:V-LEG-1"))

        val migratedState = repo.state.value
        assertEquals(ThemeMode.LIGHT, migratedState.settings.themeMode)
        assertEquals(60, migratedState.settings.sessionTimeoutMinutes)
        assertEquals("U-TRS", migratedState.session?.userId)
        assertEquals(100000L, migratedState.vouchers.first().paidAmount)
        assertEquals("R-100", migratedState.payments.first().receiptNo)

        // التحقق من تدفق SyncQueueRepository في Room للعمل بدون إنترنت
        val pendingSync = repo.syncQueueRepository.observePending().first()
        assertEquals(1, pendingSync.size)
        assertEquals("SQ-LEG-1", pendingSync.first().id)

        // التحقق من أن استدعاء load() مرة ثانية لا يعيد الترحيل ولا يمس البيانات
        repo.load()
        assertEquals(MigrationOutcome.AlreadyMigrated, repo.lastMigrationOutcome.value)
        assertEquals(1, repo.state.value.vouchers.size)
    } }

    @Test
    fun `migration 2 to 3 alters tables non-destructively and preserves all existing rows`() { runBlocking {
        // Generate exact baseline table & index DDL from Room so all 41 tables, FKs, and indices match v2
        val (_, refDb) = openDiskDb()
        val refWritable = refDb.openHelper.writableDatabase
        val ddlStatements = mutableListOf<String>()
        val cursor = refWritable.query(
            "SELECT type, name, sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name NOT LIKE 'android_%' ORDER BY CASE WHEN type='table' THEN 0 ELSE 1 END"
        )
        while (cursor.moveToNext()) {
            val tableName = cursor.getString(1)
            var sql = cursor.getString(2)
            if (tableName == "organizations") {
                sql = sql.replace(", `workspaceId` TEXT NOT NULL", "")
            } else if (tableName == "invitations") {
                sql = sql
                    .replace(", `workspaceId` TEXT NOT NULL", "")
                    .replace(", `inviteLink` TEXT NOT NULL", "")
                    .replace(", `codeHash` TEXT NOT NULL", "")
                    .replace(", `acceptedByUid` TEXT NOT NULL", "")
                    .replace(", `acceptedAt` INTEGER", "")
                    .replace(", `failedAttempts` INTEGER NOT NULL", "")
            } else if (tableName == "deliveries") {
                // The reference database is generated from the current v4 schema.
                // Recreate the historical v2 deliveries table so MIGRATION_3_4
                // can add these columns instead of failing with duplicate-column errors.
                sql = sql
                    .replace(", `status` TEXT NOT NULL", "")
                    .replace(", `startedAt` INTEGER NOT NULL", "")
                    .replace(", `pausedAt` INTEGER NOT NULL", "")
                    .replace(", `resumedAt` INTEGER NOT NULL", "")
                    .replace(", `endedAt` INTEGER NOT NULL", "")
                    .replace(", `distributorId` TEXT NOT NULL", "")
            } else if (tableName == "sync_queue") {
                sql = sql
                    .replace(", `collectionName` TEXT NOT NULL", "")
                    .replace(", `attempts` INTEGER NOT NULL", "")
                    .replace(", `lastError` TEXT NOT NULL", "")
                    .replace(", `updatedAt` INTEGER NOT NULL", "")
            }
            ddlStatements += sql
        }
        cursor.close()
        refDb.close()

        val dbName = "test_mig_v2_v3_${UUID.randomUUID()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqlite = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        ddlStatements.forEach { sqlite.execSQL(it) }

        // Keep the legacy v2 fixture deterministic even if Room's generated DDL query
        // omits the parent table from sqlite_master on a fresh Robolectric database.
        val hasOrganizations = sqlite.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='organizations'", null
        ).use { it.moveToFirst() }
        if (!hasOrganizations) {
            sqlite.execSQL(
                "CREATE TABLE organizations (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, code TEXT NOT NULL, createdAt INTEGER NOT NULL, active INTEGER NOT NULL)"
            )
            sqlite.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS index_organizations_code ON organizations (code)"
            )
        }

        fun ensureLegacyTable(table: String, createSql: String) {
            val exists = sqlite.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)
            ).use { it.moveToFirst() }
            if (!exists) sqlite.execSQL(createSql)
        }
        ensureLegacyTable(
            "invitations",
            """CREATE TABLE invitations (
                id TEXT NOT NULL PRIMARY KEY, code TEXT NOT NULL, phone TEXT NOT NULL,
                role TEXT NOT NULL, orgId TEXT NOT NULL, wellId TEXT, type TEXT NOT NULL,
                status TEXT NOT NULL, createdAt INTEGER NOT NULL, expiresAt INTEGER NOT NULL,
                createdBy TEXT NOT NULL, createdByName TEXT NOT NULL, usedAt INTEGER,
                attempts TEXT NOT NULL, targetName TEXT NOT NULL, reissuedFromId TEXT,
                allowedPermissions TEXT NOT NULL
            )"""
        )
        ensureLegacyTable(
            "sync_queue",
            """CREATE TABLE sync_queue (
                id TEXT NOT NULL PRIMARY KEY, entityType TEXT NOT NULL, entityId TEXT NOT NULL,
                action TEXT NOT NULL, wellId TEXT, createdAt INTEGER NOT NULL, status TEXT NOT NULL,
                deviceId TEXT NOT NULL, transactionKey TEXT NOT NULL
            )"""
        )

        // Seed rows in v2 schema using explicit column names
        sqlite.execSQL(
            "INSERT INTO organizations (id, name, code, createdAt, active) VALUES ('ORG-V2', 'مؤسسة قديمة', 'ORGV2', 1000, 1)"
        )
        sqlite.execSQL(
            "INSERT INTO invitations (id, code, phone, role, orgId, wellId, type, status, createdAt, expiresAt, createdBy, createdByName, usedAt, attempts, targetName, reissuedFromId, allowedPermissions) VALUES ('INV-V2', 'INV-MGR-V2OLD', '0501234567', 'MANAGER', 'ORG-V2', NULL, 'EXISTING_WELL', 'PENDING', 1000, 999999999, 'DEV', 'المطوّر', NULL, '[]', 'مدير قديم', NULL, '[]')"
        )
        sqlite.execSQL(
            "INSERT INTO sync_queue (id, entityType, entityId, action, wellId, createdAt, status, deviceId, transactionKey) VALUES ('SQ-V2', 'Organization', 'ORG-V2', 'UPSERT', NULL, 1000, 'LOCAL_SAVED', 'DEV-1', 'k1')"
        )
        sqlite.version = 2
        sqlite.close()

        // Open with Room v3 and verify MIGRATION_2_3 ran cleanly without losing data
        val (_, dbV3) = openDiskDb(dbName)
        val org = dbV3.organizationDao().getAll().first { it.id == "ORG-V2" }.toDomain()
        assertEquals("مؤسسة قديمة", org.name)
        assertEquals("", org.workspaceId)

        val inv = dbV3.invitationDao().getAll().first { it.id == "INV-V2" }.toDomain()
        assertEquals("INV-MGR-V2OLD", inv.code)
        assertEquals("", inv.inviteLink)
        assertEquals("", inv.codeHash)
        assertEquals(0, inv.failedAttempts)

        val sq = dbV3.syncQueueDao().getAll().first { it.id == "SQ-V2" }.toDomain()
        assertEquals(SyncItemStatus.LOCAL_SAVED, sq.status)
        assertEquals("", sq.collectionName)
        assertEquals(0, sq.attempts)
    } }
}
