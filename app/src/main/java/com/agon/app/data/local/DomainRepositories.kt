package com.agon.app.data.local

import com.agon.app.data.Delivery
import com.agon.app.data.Expense
import com.agon.app.data.Organization
import com.agon.app.data.Payment
import com.agon.app.data.PumpingSession
import com.agon.app.data.Purchase
import com.agon.app.data.SyncItemStatus
import com.agon.app.data.SyncQueueItem
import com.agon.app.data.Voucher
import com.agon.app.data.WaterOrderRequest
import com.agon.app.data.Well
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class WellRoomRepository(private val db: WaterDatabase) {
    fun observeOrganizations(): Flow<List<Organization>> =
        db.organizationDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observeWells(): Flow<List<Well>> =
        db.wellDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observeWellsByOrganization(orgId: String): Flow<List<Well>> =
        db.wellDao().observeByOrg(orgId).map { list -> list.map { it.toDomain() } }

    suspend fun insertOrganization(org: Organization) = db.withTransaction {
        db.organizationDao().insertStrict(org.toEntity())
    }

    suspend fun insertWell(well: Well) = db.withTransaction {
        db.wellDao().insertStrict(well.toEntity())
    }
}

class VoucherRoomRepository(private val db: WaterDatabase) {
    fun observeAll(): Flow<List<Voucher>> =
        db.voucherDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observeByWell(wellId: String): Flow<List<Voucher>> =
        db.voucherDao().observeByWell(wellId).map { list -> list.map { it.toDomain() } }

    suspend fun insertStrict(voucher: Voucher) = db.withTransaction {
        db.voucherDao().insertStrict(voucher.toEntity())
    }

    suspend fun update(voucher: Voucher) = db.withTransaction {
        db.voucherDao().update(voucher.toEntity())
    }
}

class FinanceRoomRepository(private val db: WaterDatabase) {
    fun observePayments(): Flow<List<Payment>> =
        db.paymentDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observePaymentsByWell(wellId: String): Flow<List<Payment>> =
        db.paymentDao().observeByWell(wellId).map { list -> list.map { it.toDomain() } }

    fun observeExpenses(): Flow<List<Expense>> =
        db.expenseDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observePurchases(): Flow<List<Purchase>> =
        db.purchaseDao().observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun insertPaymentStrict(payment: Payment, txKey: String? = null) = db.withTransaction {
        if (!txKey.isNullOrBlank()) {
            db.executedTransactionDao().insertStrict(ExecutedTransactionEntity(txKey))
        }
        db.paymentDao().insertStrict(payment.toEntity())
    }
}

class OperationsRoomRepository(private val db: WaterDatabase) {
    fun observePumpingSessions(): Flow<List<PumpingSession>> =
        db.pumpingSessionDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observeDeliveries(wellId: String): Flow<List<Delivery>> =
        db.deliveryDao().observeByWell(wellId).map { list -> list.map { it.toDomain() } }

    fun observeWaterRequests(wellId: String): Flow<List<WaterOrderRequest>> =
        db.waterOrderRequestDao().observeByWell(wellId).map { list -> list.map { it.toDomain() } }
}

class SyncQueueRoomRepository(private val db: WaterDatabase) {
    fun observeAll(): Flow<List<SyncQueueItem>> =
        db.syncQueueDao().observeAll().map { list -> list.map { it.toDomain() } }

    fun observePending(): Flow<List<SyncQueueItem>> =
        db.syncQueueDao().observePending(SyncItemStatus.SYNCED).map { list -> list.map { it.toDomain() } }

    suspend fun enqueue(item: SyncQueueItem) = db.withTransaction {
        db.syncQueueDao().upsertAll(listOf(item.toEntity()))
    }
}
