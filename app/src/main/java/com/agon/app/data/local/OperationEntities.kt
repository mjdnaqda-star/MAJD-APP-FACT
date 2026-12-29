package com.agon.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.agon.app.data.Currency
import com.agon.app.data.Delivery
import com.agon.app.data.EnergyType
import com.agon.app.data.EquipmentStatus
import com.agon.app.data.MaintenanceRecord
import com.agon.app.data.MeterReading
import com.agon.app.data.OperationReport
import com.agon.app.data.PaymentMethod
import com.agon.app.data.PumpingSession
import com.agon.app.data.Role
import com.agon.app.data.SaleMethod
import com.agon.app.data.Shift
import com.agon.app.data.ShiftStatus
import com.agon.app.data.Voucher
import com.agon.app.data.VoucherAudit
import com.agon.app.data.VoucherStatus
import com.agon.app.data.VoucherType
import com.agon.app.data.WaterOrderRequest
import com.agon.app.data.WaterRequestStatus
import com.agon.app.data.WaterRequestType

@Entity(
    tableName = "water_order_requests",
    foreignKeys = [
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = BeneficiaryEntity::class,
            parentColumns = ["id"],
            childColumns = ["beneficiaryId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["beneficiaryId"]),
        Index(value = ["wellId", "requestNumber"], unique = true)
    ]
)
data class WaterOrderRequestEntity(
    @PrimaryKey val id: String,
    val requestNumber: String,
    val wellId: String,
    val orgId: String,
    val beneficiaryId: String,
    val beneficiaryUserId: String,
    val beneficiaryName: String,
    val requestType: WaterRequestType,
    val linkedVoucherId: String?,
    val requestedQty: Int,
    val requestedQtyDecimal: String,
    val durationMinutes: Long,
    val requestedLiters: Long,
    val unit: String,
    val calculatedAmount: Long,
    val currency: Currency,
    val paymentMethod: PaymentMethod,
    val notes: String,
    val status: WaterRequestStatus,
    val createdAt: Long,
    val updatedAt: Long,
    val reviewedBy: String?,
    val reviewedByName: String,
    val reviewedAt: Long,
    val returnOrRejectReason: String,
    val generatedVoucherId: String?,
    val operationId: String,
    val editHistory: List<String>
)

fun WaterOrderRequest.toEntity() = WaterOrderRequestEntity(
    id, requestNumber, wellId, orgId, beneficiaryId, beneficiaryUserId, beneficiaryName,
    requestType, linkedVoucherId.nullIfBlank(), requestedQty, requestedQtyDecimal,
    durationMinutes, requestedLiters, unit, calculatedAmount, currency, paymentMethod,
    notes, status, createdAt, updatedAt, reviewedBy.nullIfBlank(), reviewedByName,
    reviewedAt, returnOrRejectReason, generatedVoucherId.nullIfBlank(), operationId, editHistory
)

fun WaterOrderRequestEntity.toDomain() = WaterOrderRequest(
    id, requestNumber, wellId, orgId, beneficiaryId, beneficiaryUserId, beneficiaryName,
    requestType, linkedVoucherId, requestedQty, requestedQtyDecimal,
    durationMinutes, requestedLiters, unit, calculatedAmount, currency, paymentMethod,
    notes, status, createdAt, updatedAt, reviewedBy, reviewedByName,
    reviewedAt, returnOrRejectReason, generatedVoucherId, operationId, editHistory
)

@Entity(
    tableName = "vouchers",
    foreignKeys = [
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = OrganizationEntity::class,
            parentColumns = ["id"],
            childColumns = ["orgId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = BeneficiaryEntity::class,
            parentColumns = ["id"],
            childColumns = ["beneficiaryId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["orgId"]),
        Index(value = ["beneficiaryId"]),
        Index(value = ["linkedVoucherId"]),
        Index(value = ["wellId", "number"], unique = true)
    ]
)
data class VoucherEntity(
    @PrimaryKey val id: String,
    val number: String,
    val wellId: String,
    val orgId: String,
    val type: VoucherType,
    val beneficiaryId: String?,
    val beneficiaryName: String,
    val amount: Long,
    val paidAmount: Long,
    val discount: Long,
    val currency: Currency,
    val paymentMethod: PaymentMethod,
    val requestedQty: Int,
    val unit: String,
    val priceSnapshot: Long,
    val energy: EnergyType,
    val saleMethod: SaleMethod,
    val status: VoucherStatus,
    val approvedBy: String,
    val approvedAt: Long,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long,
    val wellName: String,
    val wellCode: String,
    val managerName: String,
    val notes: String,
    val pumpedQty: Int,
    val deliveredQty: Int,
    val maxSessions: Int,
    val pumpingLocked: Boolean,
    val linkedVoucherId: String?,
    val creatorRole: Role?,
    val requiredApproverRole: Role?,
    val approverId: String?,
    val approverName: String,
    val approverRole: Role?,
    val executionId: String?,
    val executedAt: Long,
    val effectAmount: Long,
    val auditTrail: List<VoucherAudit>,
    val assignedOperatorId: String?,
    val assignedOperatorName: String,
    val supplierId: String?,
    val supplierName: String,
    val itemName: String,
    val itemQty: Int,
    val itemUnit: String,
    val receivedQty: Int,
    val settlementDirection: Int,
    val invoiceNumber: String,
    val coApproverId: String?,
    val coApproverName: String,
    val coApproverRole: Role?,
    val coApprovedAt: Long,
    val attachments: List<String>,
    val rejectReason: String,
    val assignedCollectorId: String?,
    val assignedCollectorName: String,
    val operationId: String,
    val requestId: String?,
    val durationMinutes: Long,
    val requestedQtyDecimal: String,
    val rejectedQty: Int,
    val damagedQty: Int,
    val shortageNote: String
)

fun Voucher.toEntity() = VoucherEntity(
    id, number, wellId, orgId, type, beneficiaryId.nullIfBlank(), beneficiaryName,
    amount, paidAmount, discount, currency, paymentMethod, requestedQty, unit,
    priceSnapshot, energy, saleMethod, status, approvedBy, approvedAt, createdBy,
    createdByName, createdAt, wellName, wellCode, managerName, notes, pumpedQty,
    deliveredQty, maxSessions, pumpingLocked, linkedVoucherId.nullIfBlank(),
    creatorRole, requiredApproverRole, approverId.nullIfBlank(), approverName,
    approverRole, executionId.nullIfBlank(), executedAt, effectAmount, auditTrail,
    assignedOperatorId.nullIfBlank(), assignedOperatorName, supplierId.nullIfBlank(),
    supplierName, itemName, itemQty, itemUnit, receivedQty, settlementDirection,
    invoiceNumber, coApproverId.nullIfBlank(), coApproverName, coApproverRole,
    coApprovedAt, attachments, rejectReason, assignedCollectorId.nullIfBlank(),
    assignedCollectorName, operationId, requestId.nullIfBlank(), durationMinutes,
    requestedQtyDecimal, rejectedQty, damagedQty, shortageNote
)

fun VoucherEntity.toDomain() = Voucher(
    id, number, wellId, orgId, type, beneficiaryId, beneficiaryName,
    amount, paidAmount, discount, currency, paymentMethod, requestedQty, unit,
    priceSnapshot, energy, saleMethod, status, approvedBy, approvedAt, createdBy,
    createdByName, createdAt, wellName, wellCode, managerName, notes, pumpedQty,
    deliveredQty, maxSessions, pumpingLocked, linkedVoucherId,
    creatorRole, requiredApproverRole, approverId, approverName,
    approverRole, executionId, executedAt, effectAmount, auditTrail,
    assignedOperatorId, assignedOperatorName, supplierId,
    supplierName, itemName, itemQty, itemUnit, receivedQty, settlementDirection,
    invoiceNumber, coApproverId, coApproverName, coApproverRole,
    coApprovedAt, attachments, rejectReason, assignedCollectorId,
    assignedCollectorName, operationId, requestId, durationMinutes,
    requestedQtyDecimal, rejectedQty, damagedQty, shortageNote
)

@Entity(
    tableName = "pumping_sessions",
    foreignKeys = [
        ForeignKey(
            entity = VoucherEntity::class,
            parentColumns = ["id"],
            childColumns = ["voucherId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["voucherId"]),
        Index(value = ["wellId"])
    ]
)
data class PumpingSessionEntity(
    @PrimaryKey val id: String,
    val voucherId: String,
    val wellId: String,
    val seq: Int,
    val qty: Int,
    val energy: EnergyType,
    val startTime: Long,
    val endTime: Long,
    val operatorName: String,
    val meterBefore: String,
    val meterAfter: String,
    val note: String,
    val createdAt: Long,
    val operatorId: String,
    val status: String,
    val stopReason: String,
    val durationMinutes: Long,
    val energySource: String,
    val fuelLiters: Long,
    val energyKwh: Long,
    val solarReading: String,
    val generatorHours: Long,
    val reportSent: Boolean,
    val pausedAt: Long,
    val resumedAt: Long,
    val operatorRole: Role?,
    val operationId: String
)

fun PumpingSession.toEntity() = PumpingSessionEntity(
    id, voucherId, wellId, seq, qty, energy, startTime, endTime, operatorName,
    meterBefore, meterAfter, note, createdAt, operatorId, status, stopReason,
    durationMinutes, energySource, fuelLiters, energyKwh, solarReading,
    generatorHours, reportSent, pausedAt, resumedAt, operatorRole, operationId
)

fun PumpingSessionEntity.toDomain() = PumpingSession(
    id, voucherId, wellId, seq, qty, energy, startTime, endTime, operatorName,
    meterBefore, meterAfter, note, createdAt, operatorId, status, stopReason,
    durationMinutes, energySource, fuelLiters, energyKwh, solarReading,
    generatorHours, reportSent, pausedAt, resumedAt, operatorRole, operationId
)

@Entity(
    tableName = "deliveries",
    foreignKeys = [
        ForeignKey(
            entity = VoucherEntity::class,
            parentColumns = ["id"],
            childColumns = ["voucherId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["voucherId"]),
        Index(value = ["wellId"]),
        Index(value = ["wellId", "number"], unique = true)
    ]
)
data class DeliveryEntity(
    @PrimaryKey val id: String,
    val number: String,
    val voucherId: String,
    val wellId: String,
    val qty: Int,
    val responsible: String,
    val deliveredAt: Long,
    val note: String,
    val status: String,
    val startedAt: Long,
    val pausedAt: Long,
    val resumedAt: Long,
    val endedAt: Long,
    val distributorId: String
)

fun Delivery.toEntity() = DeliveryEntity(
    id, number, voucherId, wellId, qty, responsible, deliveredAt, note,
    status, startedAt, pausedAt, resumedAt, endedAt, distributorId
)
fun DeliveryEntity.toDomain() = Delivery(
    id, number, voucherId, wellId, qty, responsible, deliveredAt, note,
    status, startedAt, pausedAt, resumedAt, endedAt, distributorId
)

@Entity(
    tableName = "meter_readings",
    foreignKeys = [
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = VoucherEntity::class,
            parentColumns = ["id"],
            childColumns = ["voucherId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["voucherId"])
    ]
)
data class MeterReadingEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val voucherId: String,
    val meterBefore: String,
    val meterAfter: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long
)

fun MeterReading.toEntity() = MeterReadingEntity(id, wellId, voucherId, before, after, createdBy, createdByName, createdAt)
fun MeterReadingEntity.toDomain() = MeterReading(id, wellId, voucherId, meterBefore, meterAfter, createdBy, createdByName, createdAt)

@Entity(
    tableName = "equipment_statuses",
    foreignKeys = [
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [Index(value = ["wellId"])]
)
data class EquipmentStatusEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val name: String,
    val status: String,
    val note: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long
)

fun EquipmentStatus.toEntity() = EquipmentStatusEntity(id, wellId, name, status, note, createdBy, createdByName, createdAt)
fun EquipmentStatusEntity.toDomain() = EquipmentStatus(id, wellId, name, status, note, createdBy, createdByName, createdAt)

@Entity(
    tableName = "operation_reports",
    foreignKeys = [
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [Index(value = ["wellId"])]
)
data class OperationReportEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val period: String,
    val lines: List<String>,
    val sessions: Int,
    val totalQty: Int,
    val totalMinutes: Long,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long
)

fun OperationReport.toEntity() = OperationReportEntity(id, wellId, period, lines, sessions, totalQty, totalMinutes, createdBy, createdByName, createdAt)
fun OperationReportEntity.toDomain() = OperationReport(id, wellId, period, lines, sessions, totalQty, totalMinutes, createdBy, createdByName, createdAt)

@Entity(
    tableName = "maintenance_records",
    foreignKeys = [
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [Index(value = ["wellId"])]
)
data class MaintenanceRecordEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val kind: String,
    val description: String,
    val createdBy: String,
    val createdByName: String,
    val createdAt: Long
)

fun MaintenanceRecord.toEntity() = MaintenanceRecordEntity(id, wellId, kind, description, createdBy, createdByName, createdAt)
fun MaintenanceRecordEntity.toDomain() = MaintenanceRecord(id, wellId, kind, description, createdBy, createdByName, createdAt)

@Entity(
    tableName = "shifts",
    foreignKeys = [
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [Index(value = ["wellId"])]
)
data class ShiftEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val openedBy: String,
    val openedAt: Long,
    val openingBalance: Long,
    val status: ShiftStatus,
    val closedAt: Long,
    val actualBalance: Long,
    val expectedBalance: Long,
    val difference: Long,
    val note: String
)

fun Shift.toEntity() = ShiftEntity(id, wellId, openedBy, openedAt, openingBalance, status, closedAt, actualBalance, expectedBalance, difference, note)
fun ShiftEntity.toDomain() = Shift(id, wellId, openedBy, openedAt, openingBalance, status, closedAt, actualBalance, expectedBalance, difference, note)
