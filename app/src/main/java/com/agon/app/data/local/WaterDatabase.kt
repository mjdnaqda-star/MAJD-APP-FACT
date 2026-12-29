package com.agon.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        OrganizationEntity::class,
        WellEntity::class,
        UserEntity::class,
        MembershipEntity::class,
        InvitationEntity::class,
        BeneficiaryEntity::class,
        BeneficiaryRegistrationEntity::class,
        TrustedDeviceEntity::class,
        DeviceChangeRequestEntity::class,
        WaterOrderRequestEntity::class,
        VoucherEntity::class,
        PumpingSessionEntity::class,
        DeliveryEntity::class,
        MeterReadingEntity::class,
        EquipmentStatusEntity::class,
        OperationReportEntity::class,
        MaintenanceRecordEntity::class,
        ShiftEntity::class,
        SupplierEntity::class,
        InventoryItemEntity::class,
        StockMovementEntity::class,
        ExpenseEntity::class,
        PurchaseEntity::class,
        SupplyOrderEntity::class,
        DepositRecordEntity::class,
        PaymentEntity::class,
        AccountingEntryEntity::class,
        InvoiceEntity::class,
        FinancialStatementEntity::class,
        PettyCashFundEntity::class,
        PettyCashRequestEntity::class,
        PettyCashMovementEntity::class,
        AppNotificationEntity::class,
        AuditEntryEntity::class,
        AuditNoteEntity::class,
        AuditReportEntity::class,
        ExecutedTransactionEntity::class,
        CounterEntity::class,
        SyncQueueEntity::class,
        BackupSnapshotEntity::class,
        DraftEntity::class
    ],
    version = 4,
    exportSchema = false
)
@TypeConverters(RoomConverters::class)
abstract class WaterDatabase : RoomDatabase() {
    abstract fun organizationDao(): OrganizationDao
    abstract fun wellDao(): WellDao
    abstract fun userDao(): UserDao
    abstract fun membershipDao(): MembershipDao
    abstract fun invitationDao(): InvitationDao
    abstract fun beneficiaryDao(): BeneficiaryDao
    abstract fun beneficiaryRegistrationDao(): BeneficiaryRegistrationDao
    abstract fun trustedDeviceDao(): TrustedDeviceDao
    abstract fun deviceChangeRequestDao(): DeviceChangeRequestDao
    abstract fun waterOrderRequestDao(): WaterOrderRequestDao
    abstract fun voucherDao(): VoucherDao
    abstract fun pumpingSessionDao(): PumpingSessionDao
    abstract fun deliveryDao(): DeliveryDao
    abstract fun meterReadingDao(): MeterReadingDao
    abstract fun equipmentStatusDao(): EquipmentStatusDao
    abstract fun operationReportDao(): OperationReportDao
    abstract fun maintenanceRecordDao(): MaintenanceRecordDao
    abstract fun shiftDao(): ShiftDao
    abstract fun supplierDao(): SupplierDao
    abstract fun inventoryItemDao(): InventoryItemDao
    abstract fun stockMovementDao(): StockMovementDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun purchaseDao(): PurchaseDao
    abstract fun supplyOrderDao(): SupplyOrderDao
    abstract fun depositRecordDao(): DepositRecordDao
    abstract fun paymentDao(): PaymentDao
    abstract fun accountingEntryDao(): AccountingEntryDao
    abstract fun invoiceDao(): InvoiceDao
    abstract fun financialStatementDao(): FinancialStatementDao
    abstract fun pettyCashFundDao(): PettyCashFundDao
    abstract fun pettyCashRequestDao(): PettyCashRequestDao
    abstract fun pettyCashMovementDao(): PettyCashMovementDao
    abstract fun notificationDao(): AppNotificationDao
    abstract fun auditEntryDao(): AuditEntryDao
    abstract fun auditNoteDao(): AuditNoteDao
    abstract fun auditReportDao(): AuditReportDao
    abstract fun executedTransactionDao(): ExecutedTransactionDao
    abstract fun counterDao(): CounterDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun backupSnapshotDao(): BackupSnapshotDao
    abstract fun draftDao(): DraftDao

    companion object {
        const val DB_NAME = "water_system.db"

        @Volatile
        private var INSTANCE: WaterDatabase? = null

        private val foreignKeyCallback = object : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.setForeignKeyConstraintsEnabled(true)
                db.execSQL("PRAGMA foreign_keys = ON")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE pumping_sessions ADD COLUMN pausedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE pumping_sessions ADD COLUMN resumedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE pumping_sessions ADD COLUMN operatorRole TEXT")
                db.execSQL("ALTER TABLE pumping_sessions ADD COLUMN operationId TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE deliveries ADD COLUMN status TEXT NOT NULL DEFAULT 'COMPLETED'")
                db.execSQL("ALTER TABLE deliveries ADD COLUMN startedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE deliveries ADD COLUMN pausedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE deliveries ADD COLUMN resumedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE deliveries ADD COLUMN endedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE deliveries ADD COLUMN distributorId TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE deliveries SET startedAt = deliveredAt, endedAt = deliveredAt WHERE deliveredAt > 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE organizations ADD COLUMN workspaceId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE invitations ADD COLUMN workspaceId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE invitations ADD COLUMN inviteLink TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE invitations ADD COLUMN codeHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE invitations ADD COLUMN acceptedByUid TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE invitations ADD COLUMN acceptedAt INTEGER")
                db.execSQL("ALTER TABLE invitations ADD COLUMN failedAttempts INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sync_queue ADD COLUMN collectionName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sync_queue ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sync_queue ADD COLUMN lastError TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sync_queue ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): WaterDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDiskDatabase(context.applicationContext).also { INSTANCE = it }
            }

        fun buildDiskDatabase(context: Context, name: String = DB_NAME): WaterDatabase =
            Room.databaseBuilder(context.applicationContext, WaterDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .addCallback(foreignKeyCallback)
                .build()

        fun buildInMemoryDatabase(context: Context): WaterDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, WaterDatabase::class.java)
                .allowMainThreadQueries()
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .addCallback(foreignKeyCallback)
                .build()
    }
}
