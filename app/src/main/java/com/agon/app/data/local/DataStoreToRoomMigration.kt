package com.agon.app.data.local

import androidx.room.withTransaction
import com.agon.app.data.AppState
import com.agon.app.data.defaultFeatures
import com.agon.app.data.nowMillis
import kotlinx.serialization.json.Json

sealed interface MigrationOutcome {
    data object AlreadyMigrated : MigrationOutcome
    data object NoLegacyData : MigrationOutcome
    data class Migrated(val summary: MigrationVerificationSummary) : MigrationOutcome
    data class Failed(val reason: String, val error: Throwable? = null) : MigrationOutcome
}

data class MigrationVerificationSummary(
    val organizations: Int,
    val wells: Int,
    val users: Int,
    val memberships: Int,
    val invitations: Int,
    val beneficiaries: Int,
    val vouchers: Int,
    val payments: Int,
    val pumpingSessions: Int,
    val deliveries: Int,
    val expenses: Int,
    val purchases: Int,
    val suppliers: Int,
    val inventoryItems: Int,
    val stockMovements: Int,
    val auditEntries: Int,
    val syncQueueItems: Int
)

/**
 * ترحيل آمن ومنظّم من DataStore JSON القديم إلى قاعدة بيانات Room / SQLite:
 * 1. يفحص البيانات القديمة قبل أي تعديل.
 * 2. يرحّل كل السجلات داخل معاملة SQLite ذرية واحدة.
 * 3. يتحقق من تطابق أعداد السجلات في Room قبل مسح بيانات DataStore التشغيلية القديمة.
 * 4. إذا فشل الترحيل أو التحقق، تتراجع المعاملة وتبقى البيانات القديمة سليمة دون فقدان.
 */
class DataStoreToRoomMigration(
    private val db: WaterDatabase,
    private val prefsRepo: PreferencesRepository,
    private val stateStore: RoomStateStore,
    private val preWriteCheckHook: (() -> Unit)? = null
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun migrateIfNeeded(): MigrationOutcome {
        val raw = prefsRepo.readLegacyAppStateRaw()
        if (prefsRepo.isMigratedToRoom() && raw.isNullOrBlank()) {
            return MigrationOutcome.AlreadyMigrated
        }
        if (raw.isNullOrBlank()) {
            return MigrationOutcome.NoLegacyData
        }

        val legacy = runCatching { json.decodeFromString<AppState>(raw) }.getOrElse { err ->
            return MigrationOutcome.Failed("تعذر قراءة بيانات DataStore القديمة قبل الترحيل: ${err.message}", err)
        }

        val outcome = runCatching {
            db.withTransaction {
                // إذا كان Room يحتوي بيانات مسبقاً ولم يكتمل علامة الترحيل، نعيد الترحيل بأمان فقط عندما يكون Room فارغاً أو بتفريغ ذري مطابق للقديم
                stateStore.persistState(previous = null, next = legacy, resetMode = true)
                preWriteCheckHook?.invoke()
                verifyMigratedCounts(legacy)
            }
        }.getOrElse { err ->
            return MigrationOutcome.Failed("فشل الترحيل إلى Room مع تراجع ذري للحفاظ على البيانات: ${err.message}", err)
        }

        val appPrefs = AppPreferences(
            schemaVersion = legacy.schemaVersion,
            session = legacy.session,
            features = defaultFeatures() + legacy.features,
            roleFeatures = legacy.roleFeatures,
            settings = legacy.settings,
            isRemoteSyncConfigured = legacy.isRemoteSyncConfigured
        )

        // لا تُحذف البيانات القديمة من DataStore إلا بعد نجاح الإدراج والتحقق
        prefsRepo.markMigratedAndClearLegacy(nowMillis(), appPrefs)
        return MigrationOutcome.Migrated(outcome)
    }

    private suspend fun verifyMigratedCounts(legacy: AppState): MigrationVerificationSummary {
        fun checkCount(name: String, expected: Int, actual: Int) {
            if (expected != actual) {
                throw IllegalStateException("عدم تطابق عدد السجلات في جدول $name: المتوقع $expected والفعلي $actual")
            }
        }

        val orgCount = db.organizationDao().count()
        val wellCount = db.wellDao().count()
        val userCount = db.userDao().count()
        val membershipCount = db.membershipDao().count()
        val inviteCount = db.invitationDao().count()
        val benCount = db.beneficiaryDao().count()
        val voucherCount = db.voucherDao().count()
        val paymentCount = db.paymentDao().count()
        val pumpingCount = db.pumpingSessionDao().count()
        val deliveryCount = db.deliveryDao().count()
        val expenseCount = db.expenseDao().count()
        val purchaseCount = db.purchaseDao().count()
        val supplierCount = db.supplierDao().count()
        val invCount = db.inventoryItemDao().count()
        val stockCount = db.stockMovementDao().count()
        val auditCount = db.auditEntryDao().count()
        val syncCount = db.syncQueueDao().count()

        checkCount("organizations", legacy.organizations.distinctBy { it.id }.size, orgCount)
        checkCount("wells", legacy.wells.distinctBy { it.id }.size, wellCount)
        checkCount("users", legacy.users.distinctBy { it.id }.size, userCount)
        checkCount("memberships", legacy.memberships.distinctBy { it.id }.size, membershipCount)
        checkCount("invitations", legacy.invitations.distinctBy { it.id }.size, inviteCount)
        checkCount("beneficiaries", legacy.beneficiaries.distinctBy { it.id }.size, benCount)
        checkCount("vouchers", legacy.vouchers.distinctBy { it.id }.size, voucherCount)
        checkCount("payments", legacy.payments.distinctBy { it.id }.size, paymentCount)
        checkCount("pumping_sessions", legacy.pumpingSessions.distinctBy { it.id }.size, pumpingCount)
        checkCount("deliveries", legacy.deliveries.distinctBy { it.id }.size, deliveryCount)
        checkCount("expenses", legacy.expenses.distinctBy { it.id }.size, expenseCount)
        checkCount("purchases", legacy.purchases.distinctBy { it.id }.size, purchaseCount)
        checkCount("suppliers", legacy.suppliers.distinctBy { it.id }.size, supplierCount)
        checkCount("inventory_items", legacy.inventoryItems.distinctBy { it.id }.size, invCount)
        checkCount("stock_movements", legacy.stockMovements.distinctBy { it.id }.size, stockCount)
        checkCount("audit_entries", legacy.audit.distinctBy { it.id }.size, auditCount)
        checkCount("sync_queue", legacy.syncQueue.distinctBy { it.id }.size, syncCount)
        checkCount("executed_transactions", legacy.executedTransactionIds.distinct().size, db.executedTransactionDao().count())
        checkCount("counters", legacy.counters.size, db.counterDao().count())
        checkCount("water_order_requests", legacy.waterRequests.distinctBy { it.id }.size, db.waterOrderRequestDao().count())
        checkCount("beneficiary_registrations", legacy.beneficiaryRegistrations.distinctBy { it.id }.size, db.beneficiaryRegistrationDao().count())
        checkCount("trusted_devices", legacy.trustedDevices.distinctBy { it.id }.size, db.trustedDeviceDao().count())
        checkCount("device_change_requests", legacy.deviceChangeRequests.distinctBy { it.id }.size, db.deviceChangeRequestDao().count())
        checkCount("petty_cash_funds", legacy.pettyCashFunds.distinctBy { it.id }.size, db.pettyCashFundDao().count())
        checkCount("petty_cash_requests", legacy.pettyCashRequests.distinctBy { it.id }.size, db.pettyCashRequestDao().count())
        checkCount("petty_cash_movements", legacy.pettyCashMovements.distinctBy { it.id }.size, db.pettyCashMovementDao().count())
        checkCount("deposits", legacy.deposits.distinctBy { it.id }.size, db.depositRecordDao().count())
        checkCount("supply_orders", legacy.supplyOrders.distinctBy { it.id }.size, db.supplyOrderDao().count())
        checkCount("accounting_entries", legacy.accountingEntries.distinctBy { it.id }.size, db.accountingEntryDao().count())
        checkCount("invoices", legacy.invoices.distinctBy { it.id }.size, db.invoiceDao().count())
        checkCount("financial_statements", legacy.statements.distinctBy { it.id }.size, db.financialStatementDao().count())
        checkCount("shifts", legacy.shifts.distinctBy { it.id }.size, db.shiftDao().count())
        checkCount("notifications", legacy.notifications.distinctBy { it.id }.size, db.notificationDao().count())
        checkCount("audit_notes", legacy.auditNotes.distinctBy { it.id }.size, db.auditNoteDao().count())
        checkCount("audit_reports", legacy.auditReports.distinctBy { it.id }.size, db.auditReportDao().count())
        checkCount("maintenance_records", legacy.maintenanceRecords.distinctBy { it.id }.size, db.maintenanceRecordDao().count())
        checkCount("meter_readings", legacy.meterReadings.distinctBy { it.id }.size, db.meterReadingDao().count())
        checkCount("equipment_statuses", legacy.equipmentStatuses.distinctBy { it.id }.size, db.equipmentStatusDao().count())
        checkCount("operation_reports", legacy.operationReports.distinctBy { it.id }.size, db.operationReportDao().count())
        checkCount("backups", legacy.backups.distinctBy { it.id }.size, db.backupSnapshotDao().count())
        checkCount("drafts", legacy.drafts.size, db.draftDao().count())

        return MigrationVerificationSummary(
            organizations = orgCount,
            wells = wellCount,
            users = userCount,
            memberships = membershipCount,
            invitations = inviteCount,
            beneficiaries = benCount,
            vouchers = voucherCount,
            payments = paymentCount,
            pumpingSessions = pumpingCount,
            deliveries = deliveryCount,
            expenses = expenseCount,
            purchases = purchaseCount,
            suppliers = supplierCount,
            inventoryItems = invCount,
            stockMovements = stockCount,
            auditEntries = auditCount,
            syncQueueItems = syncCount
        )
    }
}
