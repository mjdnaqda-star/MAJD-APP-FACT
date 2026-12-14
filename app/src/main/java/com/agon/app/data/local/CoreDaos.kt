package com.agon.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface OrganizationDao {
    @Query("SELECT * FROM organizations ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<OrganizationEntity>>

    @Query("SELECT * FROM organizations ORDER BY createdAt ASC")
    suspend fun getAll(): List<OrganizationEntity>

    @Query("SELECT COUNT(*) FROM organizations")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: OrganizationEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<OrganizationEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<OrganizationEntity>)

    @Upsert
    suspend fun upsertAll(items: List<OrganizationEntity>)

    @Query("DELETE FROM organizations WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM organizations")
    suspend fun deleteAll()
}

@Dao
interface WellDao {
    @Query("SELECT * FROM wells ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<WellEntity>>

    @Query("SELECT * FROM wells WHERE orgId = :orgId ORDER BY createdAt ASC")
    fun observeByOrg(orgId: String): Flow<List<WellEntity>>

    @Query("SELECT * FROM wells ORDER BY createdAt ASC")
    suspend fun getAll(): List<WellEntity>

    @Query("SELECT * FROM wells WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): WellEntity?

    @Query("SELECT COUNT(*) FROM wells")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: WellEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<WellEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<WellEntity>)

    @Upsert
    suspend fun upsertAll(items: List<WellEntity>)

    @Query("DELETE FROM wells WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM wells")
    suspend fun deleteAll()
}

@Dao
interface UserDao {
    @Query("SELECT * FROM users ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<UserEntity>>

    @Query("SELECT * FROM users ORDER BY createdAt ASC")
    suspend fun getAll(): List<UserEntity>

    @Query("SELECT * FROM users WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): UserEntity?

    @Query("SELECT COUNT(*) FROM users")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: UserEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<UserEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<UserEntity>)

    @Upsert
    suspend fun upsertAll(items: List<UserEntity>)

    @Query("DELETE FROM users WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM users")
    suspend fun deleteAll()
}

@Dao
interface MembershipDao {
    @Query("SELECT * FROM memberships ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<MembershipEntity>>

    @Query("SELECT * FROM memberships WHERE wellId = :wellId")
    fun observeByWell(wellId: String): Flow<List<MembershipEntity>>

    @Query("SELECT * FROM memberships ORDER BY createdAt ASC")
    suspend fun getAll(): List<MembershipEntity>

    @Query("SELECT COUNT(*) FROM memberships")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: MembershipEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<MembershipEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<MembershipEntity>)

    @Upsert
    suspend fun upsertAll(items: List<MembershipEntity>)

    @Query("DELETE FROM memberships WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM memberships")
    suspend fun deleteAll()
}

@Dao
interface InvitationDao {
    @Query("SELECT * FROM invitations ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<InvitationEntity>>

    @Query("SELECT * FROM invitations ORDER BY createdAt DESC")
    suspend fun getAll(): List<InvitationEntity>

    @Query("SELECT COUNT(*) FROM invitations")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: InvitationEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<InvitationEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<InvitationEntity>)

    @Upsert
    suspend fun upsertAll(items: List<InvitationEntity>)

    @Query("DELETE FROM invitations WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM invitations")
    suspend fun deleteAll()
}

@Dao
interface BeneficiaryDao {
    @Query("SELECT * FROM beneficiaries ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<BeneficiaryEntity>>

    @Query("SELECT * FROM beneficiaries WHERE wellId = :wellId AND archived = 0 ORDER BY name ASC")
    fun observeActiveByWell(wellId: String): Flow<List<BeneficiaryEntity>>

    @Query("SELECT * FROM beneficiaries ORDER BY createdAt ASC")
    suspend fun getAll(): List<BeneficiaryEntity>

    @Query("SELECT COUNT(*) FROM beneficiaries")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: BeneficiaryEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<BeneficiaryEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<BeneficiaryEntity>)

    @Upsert
    suspend fun upsertAll(items: List<BeneficiaryEntity>)

    @Query("DELETE FROM beneficiaries WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM beneficiaries")
    suspend fun deleteAll()
}

@Dao
interface BeneficiaryRegistrationDao {
    @Query("SELECT * FROM beneficiary_registrations ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<BeneficiaryRegistrationEntity>>

    @Query("SELECT * FROM beneficiary_registrations ORDER BY createdAt DESC")
    suspend fun getAll(): List<BeneficiaryRegistrationEntity>

    @Query("SELECT COUNT(*) FROM beneficiary_registrations")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: BeneficiaryRegistrationEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<BeneficiaryRegistrationEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<BeneficiaryRegistrationEntity>)

    @Upsert
    suspend fun upsertAll(items: List<BeneficiaryRegistrationEntity>)

    @Query("DELETE FROM beneficiary_registrations WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM beneficiary_registrations")
    suspend fun deleteAll()
}

@Dao
interface TrustedDeviceDao {
    @Query("SELECT * FROM trusted_devices ORDER BY boundAt DESC")
    fun observeAll(): Flow<List<TrustedDeviceEntity>>

    @Query("SELECT * FROM trusted_devices ORDER BY boundAt DESC")
    suspend fun getAll(): List<TrustedDeviceEntity>

    @Query("SELECT COUNT(*) FROM trusted_devices")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: TrustedDeviceEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<TrustedDeviceEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<TrustedDeviceEntity>)

    @Upsert
    suspend fun upsertAll(items: List<TrustedDeviceEntity>)

    @Query("DELETE FROM trusted_devices WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM trusted_devices")
    suspend fun deleteAll()
}

@Dao
interface DeviceChangeRequestDao {
    @Query("SELECT * FROM device_change_requests ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DeviceChangeRequestEntity>>

    @Query("SELECT * FROM device_change_requests ORDER BY createdAt DESC")
    suspend fun getAll(): List<DeviceChangeRequestEntity>

    @Query("SELECT COUNT(*) FROM device_change_requests")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertStrict(item: DeviceChangeRequestEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAllStrict(items: List<DeviceChangeRequestEntity>)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun updateAllStrict(items: List<DeviceChangeRequestEntity>)

    @Upsert
    suspend fun upsertAll(items: List<DeviceChangeRequestEntity>)

    @Query("DELETE FROM device_change_requests WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM device_change_requests")
    suspend fun deleteAll()
}
