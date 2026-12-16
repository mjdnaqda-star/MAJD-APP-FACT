package com.agon.app.data.cloud

import android.util.Base64
import com.agon.app.data.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

@Serializable
data class CounterValue(val key: String, val value: Long)

/** فرق مجموعة واحدة بين حالتين: عناصر أُضيفت أو عُدّلت (key → JSON) ومفاتيح حُذفت. */
data class CollectionDelta(val name: String, val upserts: Map<String, String>, val deletes: List<String>)

/**
 * وصف مجموعة من حالة التطبيق تُزامَن مع Firestore كمستندات مستقلة
 * (مستند لكل سجل) لتقليل التعارض وحجم الكتابة.
 */
class CloudCollection<T>(
    val name: String,
    private val serializer: KSerializer<T>,
    private val read: (AppState) -> List<T>,
    private val write: (AppState, List<T>) -> AppState,
    private val keyOf: (T) -> String,
    private val merge: ((local: T, remote: T) -> T)? = null,
    /** السجلات المالية والتدقيقية لا تُحذف من السحابة ولا يُقبل حذفها القادم من السحابة. */
    val allowDelete: Boolean = true
) {
    fun changes(prev: AppState, next: AppState, json: Json): CollectionDelta? {
        val before = read(prev)
        val after = read(next)
        if (before === after) return null
        val beforeByKey = before.associateBy(keyOf)
        val upserts = LinkedHashMap<String, String>()
        val seen = HashSet<String>(after.size)
        for (item in after) {
            val key = keyOf(item)
            seen += key
            if (beforeByKey[key] != item) upserts[key] = json.encodeToString(serializer, item)
        }
        val deletes = beforeByKey.keys.filter { it !in seen }
        return if (upserts.isEmpty() && deletes.isEmpty()) null else CollectionDelta(name, upserts, deletes)
    }

    fun keys(state: AppState): Set<String> = read(state).mapTo(HashSet(), keyOf)

    fun encode(state: AppState, key: String, json: Json): String? =
        read(state).firstOrNull { keyOf(it) == key }?.let { json.encodeToString(serializer, it) }

    fun applyRemote(state: AppState, upserts: Map<String, String>, removals: Set<String>, json: Json): AppState {
        if (upserts.isEmpty() && removals.isEmpty()) return state
        val result = read(state).toMutableList()
        val index = HashMap<String, Int>(result.size)
        result.forEachIndexed { i, item -> index[keyOf(item)] = i }
        var changed = false
        val upsertedKeys = HashSet<String>()
        for ((expectedKey, raw) in upserts) {
            val remote = runCatching { json.decodeFromString(serializer, raw) }.getOrNull() ?: continue
            val key = keyOf(remote)
            if (key != expectedKey) continue
            upsertedKeys += key
            val i = index[key]
            if (i == null) {
                index[key] = result.size
                result += remote
                changed = true
            } else {
                val local = result[i]
                val value = merge?.invoke(local, remote) ?: remote
                if (value != local) {
                    result[i] = value
                    changed = true
                }
            }
        }
        if (allowDelete) {
            val toRemove = removals - upsertedKeys
            if (toRemove.isNotEmpty() && result.removeAll { keyOf(it) in toRemove }) changed = true
        }
        return if (changed) write(state, result) else state
    }
}

/** ترتيب المجموعات يتبع العلاقات (المؤسسات ثم الآبار ثم المستخدمين ...). */
val cloudCollections: List<CloudCollection<*>> = listOf(
    CloudCollection("organizations", Organization.serializer(), { it.organizations }, { s, l -> s.copy(organizations = l) }, { it.id }),
    CloudCollection("wells", Well.serializer(), { it.wells }, { s, l -> s.copy(wells = l) }, { it.id }),
    CloudCollection("users", User.serializer(), { it.users }, { s, l -> s.copy(users = l) }, { it.id }),
    CloudCollection("memberships", Membership.serializer(), { it.memberships }, { s, l -> s.copy(memberships = l) }, { it.id }),
    CloudCollection("invitations", Invitation.serializer(), { it.invitations }, { s, l -> s.copy(invitations = l) }, { it.id }),
    CloudCollection("trustedDevices", TrustedDevice.serializer(), { it.trustedDevices }, { s, l -> s.copy(trustedDevices = l) }, { it.id }),
    CloudCollection("deviceChangeRequests", DeviceChangeRequest.serializer(), { it.deviceChangeRequests }, { s, l -> s.copy(deviceChangeRequests = l) }, { it.id }),
    CloudCollection("beneficiaries", Beneficiary.serializer(), { it.beneficiaries }, { s, l -> s.copy(beneficiaries = l) }, { it.id }),
    CloudCollection("beneficiaryRegistrations", BeneficiaryRegistrationRequest.serializer(), { it.beneficiaryRegistrations }, { s, l -> s.copy(beneficiaryRegistrations = l) }, { it.id }),
    CloudCollection("suppliers", Supplier.serializer(), { it.suppliers }, { s, l -> s.copy(suppliers = l) }, { it.id }),
    CloudCollection("inventoryItems", InventoryItem.serializer(), { it.inventoryItems }, { s, l -> s.copy(inventoryItems = l) }, { it.id }),
    CloudCollection("vouchers", Voucher.serializer(), { it.vouchers }, { s, l -> s.copy(vouchers = l) }, { it.id }, allowDelete = false),
    CloudCollection("payments", Payment.serializer(), { it.payments }, { s, l -> s.copy(payments = l) }, { it.id }, allowDelete = false),
    CloudCollection("waterRequests", WaterOrderRequest.serializer(), { it.waterRequests }, { s, l -> s.copy(waterRequests = l) }, { it.id }),
    CloudCollection("pumpingSessions", PumpingSession.serializer(), { it.pumpingSessions }, { s, l -> s.copy(pumpingSessions = l) }, { it.id }),
    CloudCollection("deliveries", Delivery.serializer(), { it.deliveries }, { s, l -> s.copy(deliveries = l) }, { it.id }),
    CloudCollection("meterReadings", MeterReading.serializer(), { it.meterReadings }, { s, l -> s.copy(meterReadings = l) }, { it.id }),
    CloudCollection("expenses", Expense.serializer(), { it.expenses }, { s, l -> s.copy(expenses = l) }, { it.id }),
    CloudCollection("purchases", Purchase.serializer(), { it.purchases }, { s, l -> s.copy(purchases = l) }, { it.id }),
    CloudCollection("stockMovements", StockMovement.serializer(), { it.stockMovements }, { s, l -> s.copy(stockMovements = l) }, { it.id }),
    CloudCollection("shifts", Shift.serializer(), { it.shifts }, { s, l -> s.copy(shifts = l) }, { it.id }),
    CloudCollection("deposits", DepositRecord.serializer(), { it.deposits }, { s, l -> s.copy(deposits = l) }, { it.id }),
    CloudCollection("accountingEntries", AccountingEntry.serializer(), { it.accountingEntries }, { s, l -> s.copy(accountingEntries = l) }, { it.id }, allowDelete = false),
    CloudCollection("invoices", Invoice.serializer(), { it.invoices }, { s, l -> s.copy(invoices = l) }, { it.id }),
    CloudCollection("statements", FinancialStatement.serializer(), { it.statements }, { s, l -> s.copy(statements = l) }, { it.id }),
    CloudCollection("supplyOrders", SupplyOrder.serializer(), { it.supplyOrders }, { s, l -> s.copy(supplyOrders = l) }, { it.id }),
    CloudCollection("pettyCashFunds", PettyCashFund.serializer(), { it.pettyCashFunds }, { s, l -> s.copy(pettyCashFunds = l) }, { it.id }),
    CloudCollection("pettyCashRequests", PettyCashRequest.serializer(), { it.pettyCashRequests }, { s, l -> s.copy(pettyCashRequests = l) }, { it.id }),
    CloudCollection("pettyCashMovements", PettyCashMovement.serializer(), { it.pettyCashMovements }, { s, l -> s.copy(pettyCashMovements = l) }, { it.id }),
    CloudCollection("maintenanceRecords", MaintenanceRecord.serializer(), { it.maintenanceRecords }, { s, l -> s.copy(maintenanceRecords = l) }, { it.id }),
    CloudCollection("equipmentStatuses", EquipmentStatus.serializer(), { it.equipmentStatuses }, { s, l -> s.copy(equipmentStatuses = l) }, { it.id }),
    CloudCollection("operationReports", OperationReport.serializer(), { it.operationReports }, { s, l -> s.copy(operationReports = l) }, { it.id }),
    CloudCollection("auditNotes", AuditNote.serializer(), { it.auditNotes }, { s, l -> s.copy(auditNotes = l) }, { it.id }),
    CloudCollection("auditReports", AuditReport.serializer(), { it.auditReports }, { s, l -> s.copy(auditReports = l) }, { it.id }),
    CloudCollection("notifications", AppNotification.serializer(), { it.notifications }, { s, l -> s.copy(notifications = l) }, { it.id }),
    CloudCollection("audit", AuditEntry.serializer(), { it.audit }, { s, l -> s.copy(audit = l) }, { it.id }, allowDelete = false),
    CloudCollection(
        "executedTransactions", String.serializer(),
        { it.executedTransactionIds }, { s, l -> s.copy(executedTransactionIds = l) }, { it },
        allowDelete = false
    ),
    CloudCollection(
        "counters", CounterValue.serializer(),
        { s -> s.counters.map { (k, v) -> CounterValue(k, v) } },
        { s, l -> s.copy(counters = l.associate { it.key to it.value }) },
        { it.key },
        merge = { local, remote -> if (remote.value > local.value) remote else local },
        allowDelete = false
    )
)

private val plainDocId = Regex("^[A-Za-z0-9_\\-.|:@+]{1,500}$")

/** معرّفات Firestore لا تقبل "/" ولا تبدأ بـ "__"، فتُرمَّز المفاتيح غير الآمنة بـ Base64. */
fun cloudDocId(key: String): String =
    if (plainDocId.matches(key) && key != "." && key != ".." && !key.startsWith("__")) key
    else "b64_" + Base64.encodeToString(key.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
