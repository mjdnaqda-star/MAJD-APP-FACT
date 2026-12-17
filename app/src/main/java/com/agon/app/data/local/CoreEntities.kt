package com.agon.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.agon.app.data.Beneficiary
import com.agon.app.data.BeneficiaryRegistrationRequest
import com.agon.app.data.Currency
import com.agon.app.data.DeviceChangeRequest
import com.agon.app.data.DeviceRequestStatus
import com.agon.app.data.EnergyType
import com.agon.app.data.Invitation
import com.agon.app.data.InviteStatus
import com.agon.app.data.InviteType
import com.agon.app.data.Membership
import com.agon.app.data.MembershipStatus
import com.agon.app.data.Organization
import com.agon.app.data.RegistrationStatus
import com.agon.app.data.Role
import com.agon.app.data.SaleMethod
import com.agon.app.data.TrustedDevice
import com.agon.app.data.User
import com.agon.app.data.Well

internal fun String?.nullIfBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

@Entity(
    tableName = "organizations",
    indices = [Index(value = ["code"], unique = true)]
)
data class OrganizationEntity(
    @PrimaryKey val id: String,
    val name: String,
    val code: String,
    val createdAt: Long,
    val active: Boolean,
    val workspaceId: String = ""
)

fun Organization.toEntity() = OrganizationEntity(id, name, code, createdAt, active, workspaceId)
fun OrganizationEntity.toDomain() = Organization(id, name, code, createdAt, active, workspaceId)

@Entity(
    tableName = "wells",
    foreignKeys = [
        ForeignKey(
            entity = OrganizationEntity::class,
            parentColumns = ["id"],
            childColumns = ["orgId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["orgId"]),
        Index(value = ["code"], unique = true)
    ]
)
data class WellEntity(
    @PrimaryKey val id: String,
    val orgId: String,
    val name: String,
    val code: String,
    val location: String,
    val description: String,
    val managerName: String,
    val managerPhone: String,
    val energy: EnergyType,
    val saleMethod: SaleMethod,
    val currency: Currency,
    val pricePerUnit: Long,
    val unitName: String,
    val conversionFactor: Long,
    val hybridSources: List<String>,
    val waterMeterShared: Boolean?,
    val status: String,
    val createdAt: Long,
    val notes: String,
    val timePricePerUnit: Long
)

fun Well.toEntity() = WellEntity(
    id, orgId, name, code, location, description, managerName, managerPhone,
    energy, saleMethod, currency, pricePerUnit, unitName, conversionFactor,
    hybridSources, waterMeterShared, status, createdAt, notes, timePricePerUnit
)

fun WellEntity.toDomain() = Well(
    id, orgId, name, code, location, description, managerName, managerPhone,
    energy, saleMethod, currency, pricePerUnit, unitName, conversionFactor,
    hybridSources, waterMeterShared, status, createdAt, notes, timePricePerUnit
)

@Entity(
    tableName = "users",
    indices = [
        Index(value = ["loginId"], unique = true),
        Index(value = ["phoneNormalized"], unique = true)
    ]
)
data class UserEntity(
    @PrimaryKey val id: String,
    val name: String,
    val phone: String,
    val phoneNormalized: String?,
    val loginId: String,
    val passwordHash: String,
    val active: Boolean,
    val createdAt: Long,
    val isDeveloper: Boolean,
    val sessionGeneration: Int
)

fun User.toEntity() = UserEntity(
    id, name, phone, phone.nullIfBlank(), loginId, passwordHash,
    active, createdAt, isDeveloper, sessionGeneration
)

fun UserEntity.toDomain() = User(
    id, name, phone, loginId, passwordHash, active, createdAt, isDeveloper, sessionGeneration
)

@Entity(
    tableName = "memberships",
    foreignKeys = [
        ForeignKey(
            entity = UserEntity::class,
            parentColumns = ["id"],
            childColumns = ["userId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = OrganizationEntity::class,
            parentColumns = ["id"],
            childColumns = ["orgId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["userId"]),
        Index(value = ["orgId"]),
        Index(value = ["wellId"]),
        Index(value = ["userId", "orgId", "wellId", "role"], unique = true)
    ]
)
data class MembershipEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val orgId: String,
    val wellId: String,
    val role: Role,
    val status: MembershipStatus,
    val extraPermissions: List<String>,
    val createdAt: Long,
    val allowedPermissions: List<String>
)

fun Membership.toEntity() = MembershipEntity(
    id, userId, orgId, wellId, role, status, extraPermissions, createdAt, allowedPermissions
)

fun MembershipEntity.toDomain() = Membership(
    id, userId, orgId, wellId, role, status, extraPermissions, createdAt, allowedPermissions
)

@Entity(
    tableName = "invitations",
    foreignKeys = [
        ForeignKey(
            entity = OrganizationEntity::class,
            parentColumns = ["id"],
            childColumns = ["orgId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["orgId"]),
        Index(value = ["wellId"]),
        Index(value = ["code"], unique = true)
    ]
)
data class InvitationEntity(
    @PrimaryKey val id: String,
    val code: String,
    val phone: String,
    val role: Role,
    val orgId: String,
    val wellId: String?,
    val type: InviteType,
    val status: InviteStatus,
    val createdAt: Long,
    val expiresAt: Long,
    val createdBy: String,
    val createdByName: String,
    val usedAt: Long?,
    val attempts: List<String>,
    val targetName: String,
    val reissuedFromId: String?,
    val allowedPermissions: List<String>,
    val workspaceId: String = "",
    val inviteLink: String = "",
    val codeHash: String = "",
    val acceptedByUid: String = "",
    val acceptedAt: Long? = null,
    val failedAttempts: Int = 0
)

fun Invitation.toEntity() = InvitationEntity(
    id, code, phone, role, orgId, wellId.nullIfBlank(), type, status, createdAt,
    expiresAt, createdBy, createdByName, usedAt, attempts, targetName,
    reissuedFromId.nullIfBlank(), allowedPermissions,
    workspaceId, inviteLink, codeHash, acceptedByUid, acceptedAt, failedAttempts
)

fun InvitationEntity.toDomain() = Invitation(
    id, code, phone, role, orgId, wellId, type, status, createdAt,
    expiresAt, createdBy, createdByName, usedAt, attempts, targetName,
    reissuedFromId, allowedPermissions,
    workspaceId, inviteLink, codeHash, acceptedByUid, acceptedAt, failedAttempts
)

@Entity(
    tableName = "beneficiaries",
    foreignKeys = [
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["userId"])
    ]
)
data class BeneficiaryEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val name: String,
    val phone: String,
    val address: String,
    val notes: String,
    val archived: Boolean,
    val createdAt: Long,
    val userId: String?
)

fun Beneficiary.toEntity() = BeneficiaryEntity(
    id, wellId, name, phone, address, notes, archived, createdAt, userId.nullIfBlank()
)

fun BeneficiaryEntity.toDomain() = Beneficiary(
    id, wellId, name, phone, address, notes, archived, createdAt, userId
)

@Entity(
    tableName = "beneficiary_registrations",
    foreignKeys = [
        ForeignKey(
            entity = WellEntity::class,
            parentColumns = ["id"],
            childColumns = ["wellId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["wellId"]),
        Index(value = ["phone"])
    ]
)
data class BeneficiaryRegistrationEntity(
    @PrimaryKey val id: String,
    val wellId: String,
    val name: String,
    val phone: String,
    val passwordHash: String,
    val address: String,
    val notes: String,
    val status: RegistrationStatus,
    val createdAt: Long,
    val deviceId: String,
    val reviewedBy: String?,
    val reviewedByName: String,
    val reviewedAt: Long,
    val rejectionReason: String,
    val createdUserId: String?,
    val createdBeneficiaryId: String?
)

fun BeneficiaryRegistrationRequest.toEntity() = BeneficiaryRegistrationEntity(
    id, wellId, name, phone, passwordHash, address, notes, status, createdAt,
    deviceId, reviewedBy.nullIfBlank(), reviewedByName, reviewedAt, rejectionReason,
    createdUserId.nullIfBlank(), createdBeneficiaryId.nullIfBlank()
)

fun BeneficiaryRegistrationEntity.toDomain() = BeneficiaryRegistrationRequest(
    id, wellId, name, phone, passwordHash, address, notes, status, createdAt,
    deviceId, reviewedBy, reviewedByName, reviewedAt, rejectionReason,
    createdUserId, createdBeneficiaryId
)

@Entity(
    tableName = "trusted_devices",
    foreignKeys = [
        ForeignKey(
            entity = UserEntity::class,
            parentColumns = ["id"],
            childColumns = ["userId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["userId"]),
        Index(value = ["userId", "deviceId"])
    ]
)
data class TrustedDeviceEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val deviceId: String,
    val deviceLabel: String,
    val trusted: Boolean,
    val boundAt: Long,
    val lastUsedAt: Long,
    val active: Boolean,
    val revokedAt: Long,
    val revokedReason: String
)

fun TrustedDevice.toEntity() = TrustedDeviceEntity(
    id, userId, deviceId, deviceLabel, trusted, boundAt, lastUsedAt, active, revokedAt, revokedReason
)

fun TrustedDeviceEntity.toDomain() = TrustedDevice(
    id, userId, deviceId, deviceLabel, trusted, boundAt, lastUsedAt, active, revokedAt, revokedReason
)

@Entity(
    tableName = "device_change_requests",
    foreignKeys = [
        ForeignKey(
            entity = UserEntity::class,
            parentColumns = ["id"],
            childColumns = ["userId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["userId"]),
        Index(value = ["wellId"])
    ]
)
data class DeviceChangeRequestEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val userName: String,
    val wellId: String,
    val oldDeviceId: String,
    val newDeviceId: String,
    val newDeviceLabel: String,
    val reason: String,
    val status: DeviceRequestStatus,
    val createdAt: Long,
    val reviewedBy: String?,
    val reviewedByName: String,
    val reviewedAt: Long,
    val reviewNote: String
)

fun DeviceChangeRequest.toEntity() = DeviceChangeRequestEntity(
    id, userId, userName, wellId, oldDeviceId, newDeviceId, newDeviceLabel,
    reason, status, createdAt, reviewedBy.nullIfBlank(), reviewedByName, reviewedAt, reviewNote
)

fun DeviceChangeRequestEntity.toDomain() = DeviceChangeRequest(
    id, userId, userName, wellId, oldDeviceId, newDeviceId, newDeviceLabel,
    reason, status, createdAt, reviewedBy, reviewedByName, reviewedAt, reviewNote
)
