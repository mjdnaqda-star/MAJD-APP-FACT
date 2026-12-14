package com.agon.app.data.local

import androidx.room.TypeConverter
import com.agon.app.data.Approval
import com.agon.app.data.Currency
import com.agon.app.data.DeviceRequestStatus
import com.agon.app.data.DocStatus
import com.agon.app.data.EnergyType
import com.agon.app.data.InviteStatus
import com.agon.app.data.InviteType
import com.agon.app.data.MembershipStatus
import com.agon.app.data.PaymentKind
import com.agon.app.data.PaymentMethod
import com.agon.app.data.RegistrationStatus
import com.agon.app.data.Role
import com.agon.app.data.SaleMethod
import com.agon.app.data.ShiftStatus
import com.agon.app.data.StatementType
import com.agon.app.data.SyncItemStatus
import com.agon.app.data.VoucherAction
import com.agon.app.data.VoucherAudit
import com.agon.app.data.VoucherStatus
import com.agon.app.data.VoucherType
import com.agon.app.data.WaterRequestStatus
import com.agon.app.data.WaterRequestType
import org.json.JSONArray
import org.json.JSONObject

class RoomConverters {

    @TypeConverter
    fun fromStringList(value: List<String>?): String {
        val arr = JSONArray()
        value.orEmpty().forEach { arr.put(it) }
        return arr.toString()
    }

    @TypeConverter
    fun toStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx -> arr.optString(idx, "") }
        }.getOrDefault(emptyList())
    }

    @TypeConverter
    fun fromVoucherAuditList(value: List<VoucherAudit>?): String {
        val arr = JSONArray()
        value.orEmpty().forEach { item ->
            val obj = JSONObject()
            obj.put("action", item.action.name)
            obj.put("actorId", item.actorId)
            obj.put("actorName", item.actorName)
            obj.put("actorRole", item.actorRole?.name ?: JSONObject.NULL)
            obj.put("at", item.at)
            obj.put("status", item.status.name)
            obj.put("effectAmount", item.effectAmount)
            obj.put("detail", item.detail)
            arr.put(obj)
        }
        return arr.toString()
    }

    @TypeConverter
    fun toVoucherAuditList(raw: String?): List<VoucherAudit> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                val roleStr = if (obj.isNull("actorRole")) null else obj.optString("actorRole", "").ifBlank { null }
                VoucherAudit(
                    action = runCatching { VoucherAction.valueOf(obj.getString("action")) }.getOrDefault(VoucherAction.CREATED),
                    actorId = obj.optString("actorId", ""),
                    actorName = obj.optString("actorName", ""),
                    actorRole = roleStr?.let { runCatching { Role.valueOf(it) }.getOrNull() },
                    at = obj.optLong("at", 0L),
                    status = runCatching { VoucherStatus.valueOf(obj.getString("status")) }.getOrDefault(VoucherStatus.PENDING),
                    effectAmount = obj.optLong("effectAmount", 0L),
                    detail = obj.optString("detail", "")
                )
            }
        }.getOrDefault(emptyList())
    }

    @TypeConverter
    fun fromApproval(value: Approval?): String? {
        if (value == null) return null
        return JSONObject().apply {
            put("userId", value.userId)
            put("userName", value.userName)
            put("at", value.at)
            put("decision", value.decision)
        }.toString()
    }

    @TypeConverter
    fun toApproval(raw: String?): Approval? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            Approval(
                userId = obj.getString("userId"),
                userName = obj.optString("userName", ""),
                at = obj.optLong("at", 0L),
                decision = obj.optString("decision", "موافقة")
            )
        }.getOrNull()
    }

    @TypeConverter fun fromRole(v: Role?): String? = v?.name
    @TypeConverter fun toRole(s: String?): Role? = s?.let { runCatching { Role.valueOf(it) }.getOrNull() }

    @TypeConverter fun fromEnergy(v: EnergyType): String = v.name
    @TypeConverter fun toEnergy(s: String): EnergyType = runCatching { EnergyType.valueOf(s) }.getOrDefault(EnergyType.DIESEL)

    @TypeConverter fun fromSaleMethod(v: SaleMethod): String = v.name
    @TypeConverter fun toSaleMethod(s: String): SaleMethod = runCatching { SaleMethod.valueOf(s) }.getOrDefault(SaleMethod.QUANTITY)

    @TypeConverter fun fromCurrency(v: Currency): String = v.name
    @TypeConverter fun toCurrency(s: String): Currency = runCatching { Currency.valueOf(s) }.getOrDefault(Currency.YER)

    @TypeConverter fun fromPaymentMethod(v: PaymentMethod): String = v.name
    @TypeConverter fun toPaymentMethod(s: String): PaymentMethod = runCatching { PaymentMethod.valueOf(s) }.getOrDefault(PaymentMethod.CASH)

    @TypeConverter fun fromVoucherType(v: VoucherType): String = v.name
    @TypeConverter fun toVoucherType(s: String): VoucherType = runCatching { VoucherType.valueOf(s) }.getOrDefault(VoucherType.WATER)

    @TypeConverter fun fromVoucherStatus(v: VoucherStatus): String = v.name
    @TypeConverter fun toVoucherStatus(s: String): VoucherStatus = runCatching { VoucherStatus.valueOf(s) }.getOrDefault(VoucherStatus.PENDING)

    @TypeConverter fun fromInviteType(v: InviteType): String = v.name
    @TypeConverter fun toInviteType(s: String): InviteType = runCatching { InviteType.valueOf(s) }.getOrDefault(InviteType.STAFF)

    @TypeConverter fun fromInviteStatus(v: InviteStatus): String = v.name
    @TypeConverter fun toInviteStatus(s: String): InviteStatus = runCatching { InviteStatus.valueOf(s) }.getOrDefault(InviteStatus.PENDING)

    @TypeConverter fun fromPaymentKind(v: PaymentKind): String = v.name
    @TypeConverter fun toPaymentKind(s: String): PaymentKind = runCatching { PaymentKind.valueOf(s) }.getOrDefault(PaymentKind.COLLECTION)

    @TypeConverter fun fromDocStatus(v: DocStatus): String = v.name
    @TypeConverter fun toDocStatus(s: String): DocStatus = runCatching { DocStatus.valueOf(s) }.getOrDefault(DocStatus.WAITING_MANAGER)

    @TypeConverter fun fromShiftStatus(v: ShiftStatus): String = v.name
    @TypeConverter fun toShiftStatus(s: String): ShiftStatus = runCatching { ShiftStatus.valueOf(s) }.getOrDefault(ShiftStatus.OPEN)

    @TypeConverter fun fromMembershipStatus(v: MembershipStatus): String = v.name
    @TypeConverter fun toMembershipStatus(s: String): MembershipStatus = runCatching { MembershipStatus.valueOf(s) }.getOrDefault(MembershipStatus.ACTIVE)

    @TypeConverter fun fromStatementType(v: StatementType): String = v.name
    @TypeConverter fun toStatementType(s: String): StatementType = runCatching { StatementType.valueOf(s) }.getOrDefault(StatementType.DAILY_REVENUE)

    @TypeConverter fun fromRegStatus(v: RegistrationStatus): String = v.name
    @TypeConverter fun toRegStatus(s: String): RegistrationStatus = runCatching { RegistrationStatus.valueOf(s) }.getOrDefault(RegistrationStatus.PENDING_APPROVAL)

    @TypeConverter fun fromDevReqStatus(v: DeviceRequestStatus): String = v.name
    @TypeConverter fun toDevReqStatus(s: String): DeviceRequestStatus = runCatching { DeviceRequestStatus.valueOf(s) }.getOrDefault(DeviceRequestStatus.PENDING)

    @TypeConverter fun fromWaterReqType(v: WaterRequestType): String = v.name
    @TypeConverter fun toWaterReqType(s: String): WaterRequestType = runCatching { WaterRequestType.valueOf(s) }.getOrDefault(WaterRequestType.WATER)

    @TypeConverter fun fromWaterReqStatus(v: WaterRequestStatus): String = v.name
    @TypeConverter fun toWaterReqStatus(s: String): WaterRequestStatus = runCatching { WaterRequestStatus.valueOf(s) }.getOrDefault(WaterRequestStatus.SUBMITTED)

    @TypeConverter fun fromSyncStatus(v: SyncItemStatus): String = v.name
    @TypeConverter fun toSyncStatus(s: String): SyncItemStatus = runCatching { SyncItemStatus.valueOf(s) }.getOrDefault(SyncItemStatus.LOCAL_SAVED)
}
