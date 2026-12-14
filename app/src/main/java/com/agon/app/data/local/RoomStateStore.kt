package com.agon.app.data.local

import androidx.room.withTransaction
import com.agon.app.data.AppState
import com.agon.app.data.defaultFeatures

/**
 * مخزن الحالة الموحد فوق Room / SQLite:
 * ينفّذ كل قراءة وكتابة وحذف وإعادة ضبط داخل معاملة SQLite ذرية واحدة مع احترام ترتيب المفاتيح الخارجية.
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
     * في التعديلات الاعتيادية يتم احتساب الفروقات وحذف المحذوفات عكسياً ثم إدراج/تحديث السجلات.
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
        if (state.organizations.isNotEmpty()) db.organizationDao().upsertAll(state.organizations.map { it.toEntity() })
        if (state.users.isNotEmpty()) db.userDao().upsertAll(state.users.map { it.toEntity() })
        if (state.wells.isNotEmpty()) db.wellDao().upsertAll(state.wells.map { it.toEntity() })

        if (state.memberships.isNotEmpty()) db.membershipDao().upsertAll(state.memberships.map { it.toEntity() })
        if (state.invitations.isNotEmpty()) db.invitationDao().upsertAll(state.invitations.map { it.toEntity() })
        if (state.trustedDevices.isNotEmpty()) db.trustedDeviceDao().upsertAll(state.trustedDevices.map { it.toEntity() })

        if (state.beneficiaries.isNotEmpty()) db.beneficiaryDao().upsertAll(state.beneficiaries.map { it.toEntity() })
        if (state.beneficiaryRegistrations.isNotEmpty()) db.beneficiaryRegistrationDao().upsertAll(state.beneficiaryRegistrations.map { it.toEntity() })
        if (state.deviceChangeRequests.isNotEmpty()) db.deviceChangeRequestDao().upsertAll(state.deviceChangeRequests.map { it.toEntity() })
        if (state.suppliers.isNotEmpty()) db.supplierDao().upsertAll(state.suppliers.map { it.toEntity() })
        if (state.inventoryItems.isNotEmpty()) db.inventoryItemDao().upsertAll(state.inventoryItems.map { it.toEntity() })
        if (state.shifts.isNotEmpty()) db.shiftDao().upsertAll(state.shifts.map { it.toEntity() })
        if (state.equipmentStatuses.isNotEmpty()) db.equipmentStatusDao().upsertAll(state.equipmentStatuses.map { it.toEntity() })
        if (state.operationReports.isNotEmpty()) db.operationReportDao().upsertAll(state.operationReports.map { it.toEntity() })
        if (state.maintenanceRecords.isNotEmpty()) db.maintenanceRecordDao().upsertAll(state.maintenanceRecords.map { it.toEntity() })
        if (state.invoices.isNotEmpty()) db.invoiceDao().upsertAll(state.invoices.map { it.toEntity() })
        if (state.statements.isNotEmpty()) db.financialStatementDao().upsertAll(state.statements.map { it.toEntity() })
        if (state.pettyCashFunds.isNotEmpty()) db.pettyCashFundDao().upsertAll(state.pettyCashFunds.map { it.toEntity() })
        if (state.supplyOrders.isNotEmpty()) db.supplyOrderDao().upsertAll(state.supplyOrders.map { it.toEntity() })

        if (state.waterRequests.isNotEmpty()) db.waterOrderRequestDao().upsertAll(state.waterRequests.map { it.toEntity() })
        if (state.vouchers.isNotEmpty()) db.voucherDao().upsertAll(state.vouchers.map { it.toEntity() })
        if (state.expenses.isNotEmpty()) db.expenseDao().upsertAll(state.expenses.map { it.toEntity() })
        if (state.purchases.isNotEmpty()) db.purchaseDao().upsertAll(state.purchases.map { it.toEntity() })
        if (state.stockMovements.isNotEmpty()) db.stockMovementDao().upsertAll(state.stockMovements.map { it.toEntity() })
        if (state.pettyCashRequests.isNotEmpty()) db.pettyCashRequestDao().upsertAll(state.pettyCashRequests.map { it.toEntity() })
        if (state.pettyCashMovements.isNotEmpty()) db.pettyCashMovementDao().upsertAll(state.pettyCashMovements.map { it.toEntity() })
        if (state.deposits.isNotEmpty()) db.depositRecordDao().upsertAll(state.deposits.map { it.toEntity() })
        if (state.accountingEntries.isNotEmpty()) db.accountingEntryDao().upsertAll(state.accountingEntries.map { it.toEntity() })

        if (state.payments.isNotEmpty()) db.paymentDao().upsertAll(state.payments.map { it.toEntity() })
        if (state.pumpingSessions.isNotEmpty()) db.pumpingSessionDao().upsertAll(state.pumpingSessions.map { it.toEntity() })
        if (state.deliveries.isNotEmpty()) db.deliveryDao().upsertAll(state.deliveries.map { it.toEntity() })
        if (state.meterReadings.isNotEmpty()) db.meterReadingDao().upsertAll(state.meterReadings.map { it.toEntity() })

        if (state.notifications.isNotEmpty()) db.notificationDao().upsertAll(state.notifications.map { it.toEntity() })
        if (state.audit.isNotEmpty()) db.auditEntryDao().upsertAll(state.audit.map { it.toEntity() })
        if (state.auditNotes.isNotEmpty()) db.auditNoteDao().upsertAll(state.auditNotes.map { it.toEntity() })
        if (state.auditReports.isNotEmpty()) db.auditReportDao().upsertAll(state.auditReports.map { it.toEntity() })
        if (state.executedTransactionIds.isNotEmpty()) {
            db.executedTransactionDao().insertIgnoreAll(
                state.executedTransactionIds.distinct().map { ExecutedTransactionEntity(it) }
            )
        }
        if (state.counters.isNotEmpty()) {
            db.counterDao().upsertAll(state.counters.map { CounterEntity(it.key, it.value) })
        }
        if (state.syncQueue.isNotEmpty()) db.syncQueueDao().upsertAll(state.syncQueue.map { it.toEntity() })
        if (state.backups.isNotEmpty()) db.backupSnapshotDao().upsertAll(state.backups.map { it.toEntity() })
        if (state.drafts.isNotEmpty()) db.draftDao().upsertAll(state.drafts.mapIndexed { i, d -> DraftEntity(i, d) })
    }

    private suspend fun applyDiffInTransaction(prev: AppState, next: AppState) {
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

        // 2. إدراج وتحديث العناصر المضافة أو المعدلة بترتيب المفاتيح الخارجية
        diffChanged(prev.organizations, next.organizations) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.organizationDao().upsertAll(it) }
        diffChanged(prev.users, next.users) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.userDao().upsertAll(it) }
        diffChanged(prev.wells, next.wells) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.wellDao().upsertAll(it) }

        diffChanged(prev.memberships, next.memberships) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.membershipDao().upsertAll(it) }
        diffChanged(prev.invitations, next.invitations) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.invitationDao().upsertAll(it) }
        diffChanged(prev.trustedDevices, next.trustedDevices) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.trustedDeviceDao().upsertAll(it) }

        diffChanged(prev.beneficiaries, next.beneficiaries) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.beneficiaryDao().upsertAll(it) }
        diffChanged(prev.beneficiaryRegistrations, next.beneficiaryRegistrations) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.beneficiaryRegistrationDao().upsertAll(it) }
        diffChanged(prev.deviceChangeRequests, next.deviceChangeRequests) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.deviceChangeRequestDao().upsertAll(it) }
        diffChanged(prev.suppliers, next.suppliers) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.supplierDao().upsertAll(it) }
        diffChanged(prev.inventoryItems, next.inventoryItems) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.inventoryItemDao().upsertAll(it) }
        diffChanged(prev.shifts, next.shifts) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.shiftDao().upsertAll(it) }
        diffChanged(prev.equipmentStatuses, next.equipmentStatuses) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.equipmentStatusDao().upsertAll(it) }
        diffChanged(prev.operationReports, next.operationReports) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.operationReportDao().upsertAll(it) }
        diffChanged(prev.maintenanceRecords, next.maintenanceRecords) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.maintenanceRecordDao().upsertAll(it) }
        diffChanged(prev.invoices, next.invoices) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.invoiceDao().upsertAll(it) }
        diffChanged(prev.statements, next.statements) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.financialStatementDao().upsertAll(it) }
        diffChanged(prev.pettyCashFunds, next.pettyCashFunds) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.pettyCashFundDao().upsertAll(it) }
        diffChanged(prev.supplyOrders, next.supplyOrders) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.supplyOrderDao().upsertAll(it) }

        diffChanged(prev.waterRequests, next.waterRequests) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.waterOrderRequestDao().upsertAll(it) }
        diffChanged(prev.vouchers, next.vouchers) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.voucherDao().upsertAll(it) }
        diffChanged(prev.expenses, next.expenses) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.expenseDao().upsertAll(it) }
        diffChanged(prev.purchases, next.purchases) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.purchaseDao().upsertAll(it) }
        diffChanged(prev.stockMovements, next.stockMovements) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.stockMovementDao().upsertAll(it) }
        diffChanged(prev.pettyCashRequests, next.pettyCashRequests) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.pettyCashRequestDao().upsertAll(it) }
        diffChanged(prev.pettyCashMovements, next.pettyCashMovements) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.pettyCashMovementDao().upsertAll(it) }
        diffChanged(prev.deposits, next.deposits) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.depositRecordDao().upsertAll(it) }
        diffChanged(prev.accountingEntries, next.accountingEntries) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.accountingEntryDao().upsertAll(it) }

        diffChanged(prev.payments, next.payments) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.paymentDao().upsertAll(it) }
        diffChanged(prev.pumpingSessions, next.pumpingSessions) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.pumpingSessionDao().upsertAll(it) }
        diffChanged(prev.deliveries, next.deliveries) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.deliveryDao().upsertAll(it) }
        diffChanged(prev.meterReadings, next.meterReadings) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.meterReadingDao().upsertAll(it) }

        diffChanged(prev.notifications, next.notifications) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.notificationDao().upsertAll(it) }
        diffChanged(prev.audit, next.audit) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.auditEntryDao().upsertAll(it) }
        diffChanged(prev.auditNotes, next.auditNotes) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.auditNoteDao().upsertAll(it) }
        diffChanged(prev.auditReports, next.auditReports) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.auditReportDao().upsertAll(it) }

        val addedTxKeys = next.executedTransactionIds.distinct().filter { it !in prev.executedTransactionIds.toSet() }
        for (txKey in addedTxKeys) {
            db.executedTransactionDao().insertStrict(ExecutedTransactionEntity(txKey))
        }

        val changedCounters = next.counters.entries
            .filter { (k, v) -> prev.counters[k] != v }
            .map { CounterEntity(it.key, it.value) }
        if (changedCounters.isNotEmpty()) db.counterDao().upsertAll(changedCounters)

        diffChanged(prev.syncQueue, next.syncQueue) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.syncQueueDao().upsertAll(it) }
        diffChanged(prev.backups, next.backups) { it.id }.map { it.toEntity() }.takeIf { it.isNotEmpty() }?.let { db.backupSnapshotDao().upsertAll(it) }

        if (prev.drafts != next.drafts) {
            db.draftDao().deleteAll()
            if (next.drafts.isNotEmpty()) {
                db.draftDao().upsertAll(next.drafts.mapIndexed { i, d -> DraftEntity(i, d) })
            }
        }
    }

    private inline fun <T> diffRemovedIds(prev: List<T>, next: List<T>, idOf: (T) -> String): List<String> {
        if (prev.isEmpty()) return emptyList()
        val nextIds = next.mapTo(HashSet(next.size)) { idOf(it) }
        return prev.mapNotNull { item -> val id = idOf(item); if (id !in nextIds) id else null }
    }

    private inline fun <T> diffChanged(prev: List<T>, next: List<T>, idOf: (T) -> String): List<T> {
        if (next.isEmpty()) return emptyList()
        if (prev.isEmpty()) return next
        val prevById = prev.associateBy { idOf(it) }
        return next.filter { item -> prevById[idOf(item)] != item }
    }
}
