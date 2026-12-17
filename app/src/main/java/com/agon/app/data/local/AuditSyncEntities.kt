package com.agon.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.agon.app.data.AppNotification
import com.agon.app.data.AuditEntry
import com.agon.app.data.AuditNote
import com.agon.app.data.AuditReport
import com.agon.app.data.BackupSnapshot
import com.agon.app.data.SyncItemStatus
import com.agon.app.data.SyncQueueItem

@Entity(
    tableName = "notifications",
    indices = [Index(value = ["wellId"]), Index(value = ["createdAt"])]
)
data class AppNotificationEntity(
    @PrimaryKey val id: String,
    val wellId: String?,
    val targetRoles: List<String>,
    val title: String,
    val body: String,
    val createdAt: Long,
    val readBy: List<String>,
    val refId: String
)

fun AppNotification.toEntity() = AppNotificationEntity(id, wellId.nullIfBlank(), targetRoles, title, body, createdAt, readBy, refId)
fun AppNotificationEntity.toDomain() = AppNotification(id, wellId, targetRoles, title, body, createdAt, readBy, refId)

@Entity(
    tableName = "audit_entries",
    indices = [Index(value = ["wellId"]), Index(value = ["entityId"]), Index(value = ["at"])]
)
data class AuditEntryEntity(
    @PrimaryKey val id: String,
    val actorId: String,
    val actorName: String,
    val action: String,
    val entity: String,
    val entityId: String,
    val wellId: String?,
    val at: Long,
    val details: String,
    val actorRole: String?,
    val result: String,
    val previousStatus: String,
    val newStatus: String,
    val deviceId: String,
    val sessionId: String
)

fun AuditEntry.toEntity() = AuditEntryEntity(
    id, actorId, actorName, action, entity, entityId, wellId.nullIfBlank(), at,
    details, actorRole, result, previousStatus, newStatus, deviceId, sessionId
)

fun AuditEntryEntity.toDomain() = AuditEntry(
    id, actorId, actorName, action, entity, entityId, wellId, at,
    details, actorRole, result, previousStatus, newStatus, deviceId, sessionId
)

@Entity(
    tableName = "audit_notes",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index(value = ["wellId"])]
)
data class AuditNoteEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val kind: String,
    val title: String,
    val body: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val refId: String,
    val attachment: String,
    val recommendation: String
)

fun AuditNote.toEntity() = AuditNoteEntity(id, wellId, kind, title, body, createdBy, createdByName, createdAt, refId, attachment, recommendation)
fun AuditNoteEntity.toDomain() = AuditNote(id, wellId, kind, title, body, createdBy, createdByName, createdAt, refId, attachment, recommendation)

@Entity(
    tableName = "audit_reports",
    foreignKeys = [
        ForeignKey(entity = WellEntity::class, parentColumns = ["id"], childColumns = ["wellId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index(value = ["wellId"])]
)
data class AuditReportEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val title: String,
    val period: String,
    val lines: List<String>,
    val notes: Int,
    val violations: Int,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long
)

fun AuditReport.toEntity() = AuditReportEntity(id, wellId, title, period, lines, notes, violations, createdBy, createdByName, createdAt)
fun AuditReportEntity.toDomain() = AuditReport(id, wellId, title, period, lines, notes, violations, createdBy, createdByName, createdAt)

@Entity(tableName = "executed_transactions")
data class ExecutedTransactionEntity(
    @PrimaryKey val txKey: String,
    val executedAt: Long = 0L
)

@Entity(tableName = "counters")
data class CounterEntity(
    @PrimaryKey val counterKey: String,
    val value: Long
)

@Entity(
    tableName = "sync_queue",
    indices = [Index(value = ["wellId"]), Index(value = ["status"]), Index(value = ["createdAt"])]
)
data class SyncQueueEntity(
    @PrimaryKey val id: String,
    val entityType: String,
    val entityId: String,
    val action: String,
    val wellId: String?,
    val createdAt: Long,
    val status: SyncItemStatus,
    val deviceId: String,
    val transactionKey: String,
    val collectionName: String = "",
    val attempts: Int = 0,
    val lastError: String = "",
    val updatedAt: Long = createdAt
)

fun SyncQueueItem.toEntity() = SyncQueueEntity(
    id, entityType, entityId, action, wellId.nullIfBlank(), createdAt, status, deviceId, transactionKey,
    collectionName, attempts, lastError, updatedAt
)
fun SyncQueueEntity.toDomain() = SyncQueueItem(
    id, entityType, entityId, action, wellId, createdAt, status, deviceId, transactionKey,
    collectionName, attempts, lastError, updatedAt
)

@Entity(tableName = "backups")
data class BackupSnapshotEntity(
    @PrimaryKey val id: String,
    val at: Long,
    val actorName: String,
    val json: String
)

fun BackupSnapshot.toEntity() = BackupSnapshotEntity(id, at, actorName, json)
fun BackupSnapshotEntity.toDomain() = BackupSnapshot(id, at, actorName, json)

@Entity(tableName = "drafts")
data class DraftEntity(
    @PrimaryKey val seq: Int,
    val content: String
)
