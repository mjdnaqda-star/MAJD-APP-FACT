package com.agon.app.data.local

import androidx.room.withTransaction
import com.agon.app.data.AppState
import com.agon.app.data.defaultFeatures

/**
 * مخزن الحالة الموحد فوق Room / SQLite:
 * ينفّذ كل قراءة وكتابة وحذف وإعادة ضبط داخل معاملة SQLite ذرية واحدة مع احترام ترتيب المفاتيح الخارجية
 * وإنفاذ القيود الفريدة (ABORT عند أي تعارض لإلغاء المعاملة بالكامل).
 */
class RoomStateStore(private val db: WaterDatabase) {

    suspend fun hasOperationalData(): Boolean =
        db.organizationDao().count() > 0 ||
            db.wellDao().count() > 0 ||
            db.userDao().count() > 0 ||
            db.voucherDao().count() > 0 ||
            db.paymentDao().count() > 0 ||
            db.auditEntryDao().count() > 0 ||
            db.backupSnapshotDao().count() > 0

    suspend fun loadState(prefs: AppPreferences): AppState = db.withTransaction {
        AppState(
            schemaVersion = prefs.schemaVersion,
            session = prefs.session,
            organizations = db.organizationDao().getAll().map { it.toDomain() },
            wells = db.wellDao().getAll().map { it.toDomain() },
            users = db.userDao().getAll().map { it.toDomain() },
            memberships = db.membershipDao().getAll().map { it.toDomain() },
            invitations = db.invitationDao().getAll().map { it.toDomain() },
            beneficiaries = db.beneficiaryDao().getAll().map { it.toDomain() },
            vouchers = db.voucherDao().getAll().map { it.toDomain() },
            payments = db.paymentDao().getAll().map { it.toDomain() },
            pumpingSessions = db.pumpingSessionDao().getAll().map { it.toDomain() },
            deliveries = db.deliveryDao().getAll().map { it.toDomain() },
            expenses = db.expenseDao().getAll().map { it.toDomain() },
            purchases = db.purchaseDao().getAll().map { it.toDomain() },
            suppliers = db.supplierDao().getAll().map { it.toDomain() },
            inventoryItems = db.inventoryItemDao().getAll().map { it.toDomain() },
            stockMovements = db.stockMovementDao().getAll().map { it.toDomain() },
            shifts = db.shiftDao().getAll().map { it.toDomain() },
            notifications = db.notificationDao().getAll().map { it.toDomain() },
            audit = db.auditEntryDao().getAll().map { it.toDomain() },
            features = defaultFeatures() + prefs.features,
            settings = prefs.settings,
            counters = db.counterDao().getAll().associate { it.counterKey to it.value },
            backups = db.backupSnapshotDao().getAll().map { it.toDomain() },
            drafts = db.draftDao().getAll().map { it.content },
            executedTransactionIds = db.executedTransactionDao().getAllKeys(),
            auditNotes = db.auditNoteDao().getAll().map { it.toDomain() },
            maintenanceRecords = db.maintenanceRecordDao().getAll().map { it.toDomain() },
            deposits = db.depositRecordDao().getAll().map { it.toDomain() },
            accountingEntries = db.accountingEntryDao().getAll().map { it.toDomain() },
            invoices = db.invoiceDao().getAll().map { it.toDomain() },
            statements = db.financialStatementDao().getAll().map { it.toDomain() },
            supplyOrders = db.supplyOrderDao().getAll().map { it.toDomain() },
            pettyCashFunds = db.pettyCashFundDao().getAll().map { it.toDomain() },
            pettyCashMovements = db.pettyCashMovementDao().getAll().map { it.toDomain() },
            meterReadings = db.meterReadingDao().getAll().map { it.toDomain() },
            equipmentStatuses = db.equipmentStatusDao().getAll().map { it.toDomain() },
            operationReports = db.operationReportDao().getAll().map { it.toDomain() },
            auditReports = db.auditReportDao().getAll().map { it.toDomain() },
            pettyCashRequests = db.pettyCashRequestDao().getAll().map { it.toDomain() },
            roleFeatures = prefs.roleFeatures,
            beneficiaryRegistrations = db.beneficiaryRegistrationDao().getAll().map { it.toDomain() },
            trustedDevices = db.trustedDeviceDao().getAll().map { it.toDomain() },
            deviceChangeRequests = db.deviceChangeRequestDao().getAll().map { it.toDomain() },
            waterRequests = db.waterOrderRequestDao().getAll().map { it.toDomain() },
            syncQueue = db.syncQueueDao().getAll().map { it.toDomain() },
            isRemoteSyncConfigured = prefs.isRemoteSyncConfigured
        )
    }

    /**
     * حفظ كامل التعديلات داخل معاملة SQLite ذرية واحدة.
     * عند resetMode = true يتم تفريغ الجداول بترتيب عكسي وإعادة إدراج الحالة الجديدة بترتيب المفاتيح الخارجية.
     * في التعديلات الاعتيادية يتم احتساب الفروقات وحذف المحذوفات عكسياً ثم إدراج الجديد بـ ABORT وتحديث المعدّل بـ ABORT.
     * أي تعارض في قيد فريد أو مفتاح خارجي يُلغي المعاملة كلها تلقائياً (Rollback).
     */
    suspend fun persistState(previous: AppState?, next: AppState, resetMode: Boolean = false) {
        db.withTransaction {
            if (resetMode || previous == null) {
                clearAllOperationalTablesInReverseOrder()
                insertAllOperationalTablesInTopologicalOrder(next)
            } else {
                applyDiffInTransaction(previous, next)
            }
        }
    }

    private suspend fun clearAllOperationalTablesInReverseOrder() {
        // المستوى 4 (أكثر الجداول تبعية)
        db.draftDao().deleteAll()
        db.backupSnapshotDao().deleteAll()
        db.syncQueueDao().deleteAll()
        db.counterDao().deleteAll()
        db.executedTransactionDao().deleteAll()
        db.auditReportDao().deleteAll()
        db.auditNoteDao().deleteAll()
        db.auditEntryDao().deleteAll()
        db.notificationDao().deleteAll()
        db.meterReadingDao().deleteAll()
        db.deliveryDao().deleteAll()
        db.pumpingSessionDao().deleteAll()
        db.paymentDao().deleteAll()

        // المستوى 3
        db.accountingEntryDao().deleteAll()
        db.depositRecordDao().deleteAll()
        db.pettyCashMovementDao().deleteAll()
        db.pettyCashRequestDao().deleteAll()
        db.stockMovementDao().deleteAll()
        db.purchaseDao().deleteAll()
        db.expenseDao().deleteAll()
        db.voucherDao().deleteAll()
        db.waterOrderRequestDao().deleteAll()

        // المستوى 2
        db.supplyOrderDao().deleteAll()
        db.pettyCashFundDao().deleteAll()
        db.financialStatementDao().deleteAll()
        db.invoiceDao().deleteAll()
        db.maintenanceRecordDao().deleteAll()
        db.operationReportDao().deleteAll()
        db.equipmentStatusDao().deleteAll()
        db.shiftDao().deleteAll()
        db.inventoryItemDao().deleteAll()
        db.supplierDao().deleteAll()
        db.deviceChangeRequestDao().deleteAll()
        db.beneficiaryRegistrationDao().deleteAll()
        db.beneficiaryDao().deleteAll()

        // المستوى 1
        db.trustedDeviceDao().deleteAll()
        db.invitationDao().deleteAll()
        db.membershipDao().deleteAll()

        // المستوى 0 (الآبار، المستخدمون، المؤسسات)
        db.wellDao().deleteAll()
        db.userDao().deleteAll()
        db.organizationDao().deleteAll()
    }

    private suspend fun insertAllOperationalTablesInTopologicalOrder(state: AppState) {
        state.organizations.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.organizationDao().insertAllStrict(it) }
        state.users.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.userDao().insertAllStrict(it) }
        state.wells.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.wellDao().insertAllStrict(it) }

        state.memberships.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.membershipDao().insertAllStrict(it) }
        state.invitations.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.invitationDao().insertAllStrict(it) }
        state.trustedDevices.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.trustedDeviceDao().insertAllStrict(it) }

        state.beneficiaries.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.beneficiaryDao().insertAllStrict(it) }
        state.beneficiaryRegistrations.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.beneficiaryRegistrationDao().insertAllStrict(it) }
        state.deviceChangeRequests.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.deviceChangeRequestDao().insertAllStrict(it) }
        state.suppliers.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.supplierDao().insertAllStrict(it) }
        state.inventoryItems.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.inventoryItemDao().insertAllStrict(it) }
        state.shifts.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.shiftDao().insertAllStrict(it) }
        state.equipmentStatuses.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.equipmentStatusDao().insertAllStrict(it) }
        state.operationReports.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.operationReportDao().insertAllStrict(it) }
        state.maintenanceRecords.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.maintenanceRecordDao().insertAllStrict(it) }
        state.invoices.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.invoiceDao().insertAllStrict(it) }
        state.statements.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.financialStatementDao().insertAllStrict(it) }
        state.pettyCashFunds.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.pettyCashFundDao().insertAllStrict(it) }
        state.supplyOrders.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.supplyOrderDao().insertAllStrict(it) }

        state.waterRequests.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.waterOrderRequestDao().insertAllStrict(it) }
        state.vouchers.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.voucherDao().insertAllStrict(it) }
        state.expenses.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.expenseDao().insertAllStrict(it) }
        state.purchases.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.purchaseDao().insertAllStrict(it) }
        state.stockMovements.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.stockMovementDao().insertAllStrict(it) }
        state.pettyCashRequests.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.pettyCashRequestDao().insertAllStrict(it) }
        state.pettyCashMovements.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.pettyCashMovementDao().insertAllStrict(it) }
        state.deposits.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.depositRecordDao().insertAllStrict(it) }
        state.accountingEntries.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.accountingEntryDao().insertAllStrict(it) }

        state.payments.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.paymentDao().insertAllStrict(it) }
        state.pumpingSessions.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.pumpingSessionDao().insertAllStrict(it) }
        state.deliveries.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.deliveryDao().insertAllStrict(it) }
        state.meterReadings.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.meterReadingDao().insertAllStrict(it) }

        state.notifications.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.notificationDao().insertAllStrict(it) }
        state.audit.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.auditEntryDao().insertAllStrict(it) }
        state.auditNotes.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.auditNoteDao().insertAllStrict(it) }
        state.auditReports.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.auditReportDao().insertAllStrict(it) }
        if (state.executedTransactionIds.isNotEmpty()) {
            db.executedTransactionDao().insertIgnoreAll(
                state.executedTransactionIds.distinct().map { ExecutedTransactionEntity(it) }
            )
        }
        if (state.counters.isNotEmpty()) {
            db.counterDao().insertAllStrict(state.counters.map { CounterEntity(it.key, it.value) })
        }
        state.syncQueue.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.syncQueueDao().insertAllStrict(it) }
        state.backups.distinctBy { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.backupSnapshotDao().insertAllStrict(it) }
        if (state.drafts.isNotEmpty()) db.draftDao().insertAllStrict(state.drafts.mapIndexed { i, d -> DraftEntity(i, d) })
    }

    private suspend fun applyDiffInTransaction(prev: AppState, next: AppState) {
        applyDeletesInReverseOrder(prev, next)
        applyCoreAndOpsChanges(prev, next)
        applyFinanceAndAuditChanges(prev, next)
    }

    private suspend fun applyDeletesInReverseOrder(prev: AppState, next: AppState) {
        // 1. حذف السجلات المزالة بالترتيب العكسي للمفاتيح الخارجية
        diffRemovedIds(prev.backups, next.backups) { it.id }.takeIf { it.isNotEmpty() }?.let { db.backupSnapshotDao().deleteByIds(it) }
        diffRemovedIds(prev.syncQueue, next.syncQueue) { it.id }.takeIf { it.isNotEmpty() }?.let { db.syncQueueDao().deleteByIds(it) }
        val removedCounters = prev.counters.keys - next.counters.keys
        if (removedCounters.isNotEmpty()) db.counterDao().deleteByKeys(removedCounters.toList())
        val removedTxKeys = prev.executedTransactionIds.toSet() - next.executedTransactionIds.toSet()
        if (removedTxKeys.isNotEmpty()) db.executedTransactionDao().deleteByKeys(removedTxKeys.toList())
        diffRemovedIds(prev.auditReports, next.auditReports) { it.id }.takeIf { it.isNotEmpty() }?.let { db.auditReportDao().deleteByIds(it) }
        diffRemovedIds(prev.auditNotes, next.auditNotes) { it.id }.takeIf { it.isNotEmpty() }?.let { db.auditNoteDao().deleteByIds(it) }
        diffRemovedIds(prev.audit, next.audit) { it.id }.takeIf { it.isNotEmpty() }?.let { db.auditEntryDao().deleteByIds(it) }
        diffRemovedIds(prev.notifications, next.notifications) { it.id }.takeIf { it.isNotEmpty() }?.let { db.notificationDao().deleteByIds(it) }

        diffRemovedIds(prev.meterReadings, next.meterReadings) { it.id }.takeIf { it.isNotEmpty() }?.let { db.meterReadingDao().deleteByIds(it) }
        diffRemovedIds(prev.deliveries, next.deliveries) { it.id }.takeIf { it.isNotEmpty() }?.let { db.deliveryDao().deleteByIds(it) }
        diffRemovedIds(prev.pumpingSessions, next.pumpingSessions) { it.id }.takeIf { it.isNotEmpty() }?.let { db.pumpingSessionDao().deleteByIds(it) }
        diffRemovedIds(prev.payments, next.payments) { it.id }.takeIf { it.isNotEmpty() }?.let { db.paymentDao().deleteByIds(it) }

        diffRemovedIds(prev.accountingEntries, next.accountingEntries) { it.id }.takeIf { it.isNotEmpty() }?.let { db.accountingEntryDao().deleteByIds(it) }
        diffRemovedIds(prev.deposits, next.deposits) { it.id }.takeIf { it.isNotEmpty() }?.let { db.depositRecordDao().deleteByIds(it) }
        diffRemovedIds(prev.pettyCashMovements, next.pettyCashMovements) { it.id }.takeIf { it.isNotEmpty() }?.let { db.pettyCashMovementDao().deleteByIds(it) }
        diffRemovedIds(prev.pettyCashRequests, next.pettyCashRequests) { it.id }.takeIf { it.isNotEmpty() }?.let { db.pettyCashRequestDao().deleteByIds(it) }
        diffRemovedIds(prev.stockMovements, next.stockMovements) { it.id }.takeIf { it.isNotEmpty() }?.let { db.stockMovementDao().deleteByIds(it) }
        diffRemovedIds(prev.purchases, next.purchases) { it.id }.takeIf { it.isNotEmpty() }?.let { db.purchaseDao().deleteByIds(it) }
        diffRemovedIds(prev.expenses, next.expenses) { it.id }.takeIf { it.isNotEmpty() }?.let { db.expenseDao().deleteByIds(it) }
        diffRemovedIds(prev.vouchers, next.vouchers) { it.id }.takeIf { it.isNotEmpty() }?.let { db.voucherDao().deleteByIds(it) }
        diffRemovedIds(prev.waterRequests, next.waterRequests) { it.id }.takeIf { it.isNotEmpty() }?.let { db.waterOrderRequestDao().deleteByIds(it) }

        diffRemovedIds(prev.supplyOrders, next.supplyOrders) { it.id }.takeIf { it.isNotEmpty() }?.let { db.supplyOrderDao().deleteByIds(it) }
        diffRemovedIds(prev.pettyCashFunds, next.pettyCashFunds) { it.id }.takeIf { it.isNotEmpty() }?.let { db.pettyCashFundDao().deleteByIds(it) }
        diffRemovedIds(prev.statements, next.statements) { it.id }.takeIf { it.isNotEmpty() }?.let { db.financialStatementDao().deleteByIds(it) }
        diffRemovedIds(prev.invoices, next.invoices) { it.id }.takeIf { it.isNotEmpty() }?.let { db.invoiceDao().deleteByIds(it) }
        diffRemovedIds(prev.maintenanceRecords, next.maintenanceRecords) { it.id }.takeIf { it.isNotEmpty() }?.let { db.maintenanceRecordDao().deleteByIds(it) }
        diffRemovedIds(prev.operationReports, next.operationReports) { it.id }.takeIf { it.isNotEmpty() }?.let { db.operationReportDao().deleteByIds(it) }
        diffRemovedIds(prev.equipmentStatuses, next.equipmentStatuses) { it.id }.takeIf { it.isNotEmpty() }?.let { db.equipmentStatusDao().deleteByIds(it) }
        diffRemovedIds(prev.shifts, next.shifts) { it.id }.takeIf { it.isNotEmpty() }?.let { db.shiftDao().deleteByIds(it) }
        diffRemovedIds(prev.inventoryItems, next.inventoryItems) { it.id }.takeIf { it.isNotEmpty() }?.let { db.inventoryItemDao().deleteByIds(it) }
        diffRemovedIds(prev.suppliers, next.suppliers) { it.id }.takeIf { it.isNotEmpty() }?.let { db.supplierDao().deleteByIds(it) }
        diffRemovedIds(prev.deviceChangeRequests, next.deviceChangeRequests) { it.id }.takeIf { it.isNotEmpty() }?.let { db.deviceChangeRequestDao().deleteByIds(it) }
        diffRemovedIds(prev.beneficiaryRegistrations, next.beneficiaryRegistrations) { it.id }.takeIf { it.isNotEmpty() }?.let { db.beneficiaryRegistrationDao().deleteByIds(it) }
        diffRemovedIds(prev.beneficiaries, next.beneficiaries) { it.id }.takeIf { it.isNotEmpty() }?.let { db.beneficiaryDao().deleteByIds(it) }

        diffRemovedIds(prev.trustedDevices, next.trustedDevices) { it.id }.takeIf { it.isNotEmpty() }?.let { db.trustedDeviceDao().deleteByIds(it) }
        diffRemovedIds(prev.invitations, next.invitations) { it.id }.takeIf { it.isNotEmpty() }?.let { db.invitationDao().deleteByIds(it) }
        diffRemovedIds(prev.memberships, next.memberships) { it.id }.takeIf { it.isNotEmpty() }?.let { db.membershipDao().deleteByIds(it) }

        diffRemovedIds(prev.wells, next.wells) { it.id }.takeIf { it.isNotEmpty() }?.let { db.wellDao().deleteByIds(it) }
        diffRemovedIds(prev.users, next.users) { it.id }.takeIf { it.isNotEmpty() }?.let { db.userDao().deleteByIds(it) }
        diffRemovedIds(prev.organizations, next.organizations) { it.id }.takeIf { it.isNotEmpty() }?.let { db.organizationDao().deleteByIds(it) }
    }

    private suspend fun applyCoreAndOpsChanges(prev: AppState, next: AppState) {
        // 2. إدراج العناصر المضافة بـ INSERT OR ABORT وتحديث المعدلة بـ UPDATE OR ABORT بترتيب المفاتيح الخارجية
        applyStrictChanges(prev.organizations, next.organizations, { it.id }, { it.toEntity() }, db.organizationDao()::insertAllStrict, db.organizationDao()::updateAllStrict)
        applyStrictChanges(prev.users, next.users, { it.id }, { it.toEntity() }, db.userDao()::insertAllStrict, db.userDao()::updateAllStrict)
        applyStrictChanges(prev.wells, next.wells, { it.id }, { it.toEntity() }, db.wellDao()::insertAllStrict, db.wellDao()::updateAllStrict)

        applyStrictChanges(prev.memberships, next.memberships, { it.id }, { it.toEntity() }, db.membershipDao()::insertAllStrict, db.membershipDao()::updateAllStrict)
        applyStrictChanges(prev.invitations, next.invitations, { it.id }, { it.toEntity() }, db.invitationDao()::insertAllStrict, db.invitationDao()::updateAllStrict)
        applyStrictChanges(prev.trustedDevices, next.trustedDevices, { it.id }, { it.toEntity() }, db.trustedDeviceDao()::insertAllStrict, db.trustedDeviceDao()::updateAllStrict)

        applyStrictChanges(prev.beneficiaries, next.beneficiaries, { it.id }, { it.toEntity() }, db.beneficiaryDao()::insertAllStrict, db.beneficiaryDao()::updateAllStrict)
        applyStrictChanges(prev.beneficiaryRegistrations, next.beneficiaryRegistrations, { it.id }, { it.toEntity() }, db.beneficiaryRegistrationDao()::insertAllStrict, db.beneficiaryRegistrationDao()::updateAllStrict)
        applyStrictChanges(prev.deviceChangeRequests, next.deviceChangeRequests, { it.id }, { it.toEntity() }, db.deviceChangeRequestDao()::insertAllStrict, db.deviceChangeRequestDao()::updateAllStrict)
        applyStrictChanges(prev.suppliers, next.suppliers, { it.id }, { it.toEntity() }, db.supplierDao()::insertAllStrict, db.supplierDao()::updateAllStrict)
        applyStrictChanges(prev.inventoryItems, next.inventoryItems, { it.id }, { it.toEntity() }, db.inventoryItemDao()::insertAllStrict, db.inventoryItemDao()::updateAllStrict)
        applyStrictChanges(prev.shifts, next.shifts, { it.id }, { it.toEntity() }, db.shiftDao()::insertAllStrict, db.shiftDao()::updateAllStrict)
        applyStrictChanges(prev.equipmentStatuses, next.equipmentStatuses, { it.id }, { it.toEntity() }, db.equipmentStatusDao()::insertAllStrict, db.equipmentStatusDao()::updateAllStrict)
        applyStrictChanges(prev.operationReports, next.operationReports, { it.id }, { it.toEntity() }, db.operationReportDao()::insertAllStrict, db.operationReportDao()::updateAllStrict)
        applyStrictChanges(prev.maintenanceRecords, next.maintenanceRecords, { it.id }, { it.toEntity() }, db.maintenanceRecordDao()::insertAllStrict, db.maintenanceRecordDao()::updateAllStrict)
    }

    private suspend fun applyFinanceAndAuditChanges(prev: AppState, next: AppState) {
        applyStrictChanges(prev.invoices, next.invoices, { it.id }, { it.toEntity() }, db.invoiceDao()::insertAllStrict, db.invoiceDao()::updateAllStrict)
        applyStrictChanges(prev.statements, next.statements, { it.id }, { it.toEntity() }, db.financialStatementDao()::insertAllStrict, db.financialStatementDao()::updateAllStrict)
        applyStrictChanges(prev.pettyCashFunds, next.pettyCashFunds, { it.id }, { it.toEntity() }, db.pettyCashFundDao()::insertAllStrict, db.pettyCashFundDao()::updateAllStrict)
        applyStrictChanges(prev.supplyOrders, next.supplyOrders, { it.id }, { it.toEntity() }, db.supplyOrderDao()::insertAllStrict, db.supplyOrderDao()::updateAllStrict)

        applyStrictChanges(prev.waterRequests, next.waterRequests, { it.id }, { it.toEntity() }, db.waterOrderRequestDao()::insertAllStrict, db.waterOrderRequestDao()::updateAllStrict)
        applyStrictChanges(prev.vouchers, next.vouchers, { it.id }, { it.toEntity() }, db.voucherDao()::insertAllStrict, db.voucherDao()::updateAllStrict)
        applyStrictChanges(prev.expenses, next.expenses, { it.id }, { it.toEntity() }, db.expenseDao()::insertAllStrict, db.expenseDao()::updateAllStrict)
        applyStrictChanges(prev.purchases, next.purchases, { it.id }, { it.toEntity() }, db.purchaseDao()::insertAllStrict, db.purchaseDao()::updateAllStrict)
        applyStrictChanges(prev.stockMovements, next.stockMovements, { it.id }, { it.toEntity() }, db.stockMovementDao()::insertAllStrict, db.stockMovementDao()::updateAllStrict)
        applyStrictChanges(prev.pettyCashRequests, next.pettyCashRequests, { it.id }, { it.toEntity() }, db.pettyCashRequestDao()::insertAllStrict, db.pettyCashRequestDao()::updateAllStrict)
        applyStrictChanges(prev.pettyCashMovements, next.pettyCashMovements, { it.id }, { it.toEntity() }, db.pettyCashMovementDao()::insertAllStrict, db.pettyCashMovementDao()::updateAllStrict)
        applyStrictChanges(prev.deposits, next.deposits, { it.id }, { it.toEntity() }, db.depositRecordDao()::insertAllStrict, db.depositRecordDao()::updateAllStrict)
        applyStrictChanges(prev.accountingEntries, next.accountingEntries, { it.id }, { it.toEntity() }, db.accountingEntryDao()::insertAllStrict, db.accountingEntryDao()::updateAllStrict)

        applyStrictChanges(prev.payments, next.payments, { it.id }, { it.toEntity() }, db.paymentDao()::insertAllStrict, db.paymentDao()::updateAllStrict)
        applyStrictChanges(prev.pumpingSessions, next.pumpingSessions, { it.id }, { it.toEntity() }, db.pumpingSessionDao()::insertAllStrict, db.pumpingSessionDao()::updateAllStrict)
        applyStrictChanges(prev.deliveries, next.deliveries, { it.id }, { it.toEntity() }, db.deliveryDao()::insertAllStrict, db.deliveryDao()::updateAllStrict)
        applyStrictChanges(prev.meterReadings, next.meterReadings, { it.id }, { it.toEntity() }, db.meterReadingDao()::insertAllStrict, db.meterReadingDao()::updateAllStrict)

        applyStrictChanges(prev.notifications, next.notifications, { it.id }, { it.toEntity() }, db.notificationDao()::insertAllStrict, db.notificationDao()::updateAllStrict)
        applyStrictChanges(prev.audit, next.audit, { it.id }, { it.toEntity() }, db.auditEntryDao()::insertAllStrict, db.auditEntryDao()::updateAllStrict)
        applyStrictChanges(prev.auditNotes, next.auditNotes, { it.id }, { it.toEntity() }, db.auditNoteDao()::insertAllStrict, db.auditNoteDao()::updateAllStrict)
        applyStrictChanges(prev.auditReports, next.auditReports, { it.id }, { it.toEntity() }, db.auditReportDao()::insertAllStrict, db.auditReportDao()::updateAllStrict)

        val addedTxKeys = next.executedTransactionIds.distinct().filter { it !in prev.executedTransactionIds.toSet() }
        for (txKey in addedTxKeys) {
            db.executedTransactionDao().insertStrict(ExecutedTransactionEntity(txKey))
        }

        val addedCounters = next.counters.entries
            .filter { (k, _) -> k !in prev.counters }
            .map { CounterEntity(it.key, it.value) }
        if (addedCounters.isNotEmpty()) db.counterDao().insertAllStrict(addedCounters)
        val updatedCounters = next.counters.entries
            .filter { (k, v) -> k in prev.counters && prev.counters[k] != v }
            .map { CounterEntity(it.key, it.value) }
        if (updatedCounters.isNotEmpty()) db.counterDao().updateAllStrict(updatedCounters)

        applyStrictChanges(prev.syncQueue, next.syncQueue, { it.id }, { it.toEntity() }, db.syncQueueDao()::insertAllStrict, db.syncQueueDao()::updateAllStrict)
        applyStrictChanges(prev.backups, next.backups, { it.id }, { it.toEntity() }, db.backupSnapshotDao()::insertAllStrict, db.backupSnapshotDao()::updateAllStrict)

        if (prev.drafts != next.drafts) {
            db.draftDao().deleteAll()
            if (next.drafts.isNotEmpty()) {
                db.draftDao().insertAllStrict(next.drafts.mapIndexed { i, d -> DraftEntity(i, d) })
            }
        }
    }

    private suspend fun <D, E> applyStrictChanges(
        prev: List<D>,
        next: List<D>,
        idOf: (D) -> String,
        toEntity: (D) -> E,
        insertAll: suspend (List<E>) -> Unit,
        updateAll: suspend (List<E>) -> Unit
    ) {
        if (next.isEmpty()) return
        if (prev.isEmpty()) {
            insertAll(next.map(toEntity))
            return
        }
        val prevById = prev.associateBy(idOf)
        val added = ArrayList<E>()
        val updated = ArrayList<E>()
        for (item in next) {
            val existing = prevById[idOf(item)]
            if (existing == null) {
                added.add(toEntity(item))
            } else if (existing != item) {
                updated.add(toEntity(item))
            }
        }
        if (added.isNotEmpty()) insertAll(added)
        if (updated.isNotEmpty()) updateAll(updated)
    }

    private inline fun <T> diffRemovedIds(prev: List<T>, next: List<T>, idOf: (T) -> String): List<String> {
        if (prev.isEmpty()) return emptyList()
        val nextIds = next.mapTo(HashSet(next.size)) { idOf(it) }
        return prev.mapNotNull { item -> val id = idOf(item); if (id !in nextIds) id else null }
    }
}
