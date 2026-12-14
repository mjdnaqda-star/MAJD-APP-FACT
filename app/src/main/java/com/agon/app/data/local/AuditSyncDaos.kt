package com.agon.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.agon.app.data.SyncItemStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface AppNotificationDao {
    @Query("SELECT * FROM notifications ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<AppNotificationEntity>>

    @Query("SELECT * FROM notifications ORDER BY createdAt ASC")
    suspend fun getAll(): List<AppNotificationEntity>

    @Query("SELECT COUNT(*) FROM notifications")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<AppNotificationEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<AppNotificationEntity>)

    @Upsert
    suspend fun upsertAll(items: List<AppNotificationEntity>)

    @Query("DELETE FROM notifications WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM notifications")
    suspend fun deleteAll()
}

@Dao
interface AuditEntryDao {
    @Query("SELECT * FROM audit_entries ORDER BY at ASC")
    fun observeAll(): Flow<List<AuditEntryEntity>>

    @Query("SELECT * FROM audit_entries ORDER BY at ASC")
    suspend fun getAll(): List<AuditEntryEntity>

    @Query("SELECT COUNT(*) FROM audit_entries")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<AuditEntryEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<AuditEntryEntity>)

    @Upsert
    suspend fun upsertAll(items: List<AuditEntryEntity>)

    @Query("DELETE FROM audit_entries WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM audit_entries")
    suspend fun deleteAll()
}

@Dao
interface AuditNoteDao {
    @Query("SELECT * FROM audit_notes ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<AuditNoteEntity>>

    @Query("SELECT * FROM audit_notes ORDER BY createdAt ASC")
    suspend fun getAll(): List<AuditNoteEntity>

    @Query("SELECT COUNT(*) FROM audit_notes")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<AuditNoteEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<AuditNoteEntity>)

    @Upsert
    suspend fun upsertAll(items: List<AuditNoteEntity>)

    @Query("DELETE FROM audit_notes WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM audit_notes")
    suspend fun deleteAll()
}

@Dao
interface AuditReportDao {
    @Query("SELECT * FROM audit_reports ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<AuditReportEntity>>

    @Query("SELECT * FROM audit_reports ORDER BY createdAt ASC")
    suspend fun getAll(): List<AuditReportEntity>

    @Query("SELECT COUNT(*) FROM audit_reports")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<AuditReportEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<AuditReportEntity>)

    @Upsert
    suspend fun upsertAll(items: List<AuditReportEntity>)

    @Query("DELETE FROM audit_reports WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM audit_reports")
    suspend fun deleteAll()
}

@Dao
interface ExecutedTransactionDao {
    @Query("SELECT txKey FROM executed_transactions ORDER BY executedAt ASC")
    fun observeAllKeys(): Flow<List<String>>

    @Query("SELECT txKey FROM executed_transactions ORDER BY executedAt ASC")
    suspend fun getAllKeys(): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM executed_transactions WHERE txKey = :key)")
    suspend fun exists(key: String): Boolean

    @Query("SELECT COUNT(*) FROM executed_transactions")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: ExecutedTransactionEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreAll(items: List<ExecutedTransactionEntity>)

    @Query("DELETE FROM executed_transactions WHERE txKey IN (:keys)")
    suspend fun deleteByKeys(keys: List<String>)

    @Query("DELETE FROM executed_transactions")
    suspend fun deleteAll()
}

@Dao
interface CounterDao {
    @Query("SELECT * FROM counters")
    suspend fun getAll(): List<CounterEntity>

    @Query("SELECT COUNT(*) FROM counters")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<CounterEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<CounterEntity>)

    @Upsert
    suspend fun upsertAll(items: List<CounterEntity>)

    @Query("DELETE FROM counters WHERE counterKey IN (:keys)")
    suspend fun deleteByKeys(keys: List<String>)

    @Query("DELETE FROM counters")
    suspend fun deleteAll()
}

@Dao
interface SyncQueueDao {
    @Query("SELECT * FROM sync_queue ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<SyncQueueEntity>>

    @Query("SELECT * FROM sync_queue WHERE status != :synced ORDER BY createdAt ASC")
    fun observePending(synced: SyncItemStatus = SyncItemStatus.SYNCED): Flow<List<SyncQueueEntity>>

    @Query("SELECT * FROM sync_queue ORDER BY createdAt ASC")
    suspend fun getAll(): List<SyncQueueEntity>

    @Query("SELECT COUNT(*) FROM sync_queue")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<SyncQueueEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<SyncQueueEntity>)

    @Upsert
    suspend fun upsertAll(items: List<SyncQueueEntity>)

    @Query("DELETE FROM sync_queue WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM sync_queue")
    suspend fun deleteAll()
}

@Dao
interface BackupSnapshotDao {
    @Query("SELECT * FROM backups ORDER BY at ASC")
    fun observeAll(): Flow<List<BackupSnapshotEntity>>

    @Query("SELECT * FROM backups ORDER BY at ASC")
    suspend fun getAll(): List<BackupSnapshotEntity>

    @Query("SELECT COUNT(*) FROM backups")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<BackupSnapshotEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<BackupSnapshotEntity>)

    @Upsert
    suspend fun upsertAll(items: List<BackupSnapshotEntity>)

    @Query("DELETE FROM backups WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM backups")
    suspend fun deleteAll()
}

@Dao
interface DraftDao {
    @Query("SELECT * FROM drafts ORDER BY seq ASC")
    suspend fun getAll(): List<DraftEntity>

    @Query("SELECT COUNT(*) FROM drafts")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<DraftEntity>)

    @Upsert
    suspend fun upsertAll(items: List<DraftEntity>)

    @Query("DELETE FROM drafts")
    suspend fun deleteAll()
}
