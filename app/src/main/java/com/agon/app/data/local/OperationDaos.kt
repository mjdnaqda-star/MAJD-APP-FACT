package com.agon.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface WaterOrderRequestDao {
    @Query("SELECT * FROM water_order_requests ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<WaterOrderRequestEntity>>

    @Query("SELECT * FROM water_order_requests WHERE wellId = :wellId ORDER BY createdAt DESC")
    fun observeByWell(wellId: String): Flow<List<WaterOrderRequestEntity>>

    @Query("SELECT * FROM water_order_requests ORDER BY createdAt DESC")
    suspend fun getAll(): List<WaterOrderRequestEntity>

    @Query("SELECT COUNT(*) FROM water_order_requests")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: WaterOrderRequestEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<WaterOrderRequestEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<WaterOrderRequestEntity>)

    @Upsert
    suspend fun upsertAll(items: List<WaterOrderRequestEntity>)

    @Query("DELETE FROM water_order_requests WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM water_order_requests")
    suspend fun deleteAll()
}

@Dao
interface VoucherDao {
    @Query("SELECT * FROM vouchers ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<VoucherEntity>>

    @Query("SELECT * FROM vouchers WHERE wellId = :wellId ORDER BY createdAt DESC")
    fun observeByWell(wellId: String): Flow<List<VoucherEntity>>

    @Query("SELECT * FROM vouchers ORDER BY createdAt ASC")
    suspend fun getAll(): List<VoucherEntity>

    @Query("SELECT * FROM vouchers WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): VoucherEntity?

    @Query("SELECT COUNT(*) FROM vouchers")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: VoucherEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<VoucherEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(item: VoucherEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<VoucherEntity>)

    @Upsert
    suspend fun upsertAll(items: List<VoucherEntity>)

    @Query("DELETE FROM vouchers WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM vouchers")
    suspend fun deleteAll()
}

@Dao
interface PumpingSessionDao {
    @Query("SELECT * FROM pumping_sessions ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<PumpingSessionEntity>>

    @Query("SELECT * FROM pumping_sessions WHERE voucherId = :voucherId ORDER BY seq ASC")
    fun observeByVoucher(voucherId: String): Flow<List<PumpingSessionEntity>>

    @Query("SELECT * FROM pumping_sessions ORDER BY createdAt ASC")
    suspend fun getAll(): List<PumpingSessionEntity>

    @Query("SELECT COUNT(*) FROM pumping_sessions")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: PumpingSessionEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<PumpingSessionEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<PumpingSessionEntity>)

    @Upsert
    suspend fun upsertAll(items: List<PumpingSessionEntity>)

    @Query("DELETE FROM pumping_sessions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM pumping_sessions")
    suspend fun deleteAll()
}

@Dao
interface DeliveryDao {
    @Query("SELECT * FROM deliveries ORDER BY deliveredAt ASC")
    fun observeAll(): Flow<List<DeliveryEntity>>

    @Query("SELECT * FROM deliveries WHERE wellId = :wellId ORDER BY deliveredAt DESC")
    fun observeByWell(wellId: String): Flow<List<DeliveryEntity>>

    @Query("SELECT * FROM deliveries ORDER BY deliveredAt ASC")
    suspend fun getAll(): List<DeliveryEntity>

    @Query("SELECT COUNT(*) FROM deliveries")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: DeliveryEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<DeliveryEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<DeliveryEntity>)

    @Upsert
    suspend fun upsertAll(items: List<DeliveryEntity>)

    @Query("DELETE FROM deliveries WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM deliveries")
    suspend fun deleteAll()
}

@Dao
interface MeterReadingDao {
    @Query("SELECT * FROM meter_readings ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<MeterReadingEntity>>

    @Query("SELECT * FROM meter_readings ORDER BY createdAt ASC")
    suspend fun getAll(): List<MeterReadingEntity>

    @Query("SELECT COUNT(*) FROM meter_readings")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: MeterReadingEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<MeterReadingEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<MeterReadingEntity>)

    @Upsert
    suspend fun upsertAll(items: List<MeterReadingEntity>)

    @Query("DELETE FROM meter_readings WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM meter_readings")
    suspend fun deleteAll()
}

@Dao
interface EquipmentStatusDao {
    @Query("SELECT * FROM equipment_statuses ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<EquipmentStatusEntity>>

    @Query("SELECT * FROM equipment_statuses ORDER BY createdAt ASC")
    suspend fun getAll(): List<EquipmentStatusEntity>

    @Query("SELECT COUNT(*) FROM equipment_statuses")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<EquipmentStatusEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<EquipmentStatusEntity>)

    @Upsert
    suspend fun upsertAll(items: List<EquipmentStatusEntity>)

    @Query("DELETE FROM equipment_statuses WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM equipment_statuses")
    suspend fun deleteAll()
}

@Dao
interface OperationReportDao {
    @Query("SELECT * FROM operation_reports ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<OperationReportEntity>>

    @Query("SELECT * FROM operation_reports ORDER BY createdAt ASC")
    suspend fun getAll(): List<OperationReportEntity>

    @Query("SELECT COUNT(*) FROM operation_reports")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<OperationReportEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<OperationReportEntity>)

    @Upsert
    suspend fun upsertAll(items: List<OperationReportEntity>)

    @Query("DELETE FROM operation_reports WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM operation_reports")
    suspend fun deleteAll()
}

@Dao
interface MaintenanceRecordDao {
    @Query("SELECT * FROM maintenance_records ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<MaintenanceRecordEntity>>

    @Query("SELECT * FROM maintenance_records ORDER BY createdAt ASC")
    suspend fun getAll(): List<MaintenanceRecordEntity>

    @Query("SELECT COUNT(*) FROM maintenance_records")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<MaintenanceRecordEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<MaintenanceRecordEntity>)

    @Upsert
    suspend fun upsertAll(items: List<MaintenanceRecordEntity>)

    @Query("DELETE FROM maintenance_records WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM maintenance_records")
    suspend fun deleteAll()
}

@Dao
interface ShiftDao {
    @Query("SELECT * FROM shifts ORDER BY openedAt ASC")
    fun observeAll(): Flow<List<ShiftEntity>>

    @Query("SELECT * FROM shifts ORDER BY openedAt ASC")
    suspend fun getAll(): List<ShiftEntity>

    @Query("SELECT COUNT(*) FROM shifts")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<ShiftEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<ShiftEntity>)

    @Upsert
    suspend fun upsertAll(items: List<ShiftEntity>)

    @Query("DELETE FROM shifts WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM shifts")
    suspend fun deleteAll()
}
