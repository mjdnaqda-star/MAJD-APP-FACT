package com.agon.app.data.cloud

import android.util.Base64
import com.agon.app.data.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

@Serializable
data class CounterValue(val key: String, val value: Long)

/** حمولة مستند سحابي واحدة مع معرّف البئر على المستوى الأعلى لعزل القواعد والاستعلامات. */
data class CloudRecord(val json: String, val wellId: String)

/** فرق مجموعة واحدة بين حالتين: عناصر أُضيفت أو عُدّلت (key → CloudRecord) ومفاتيح حُذفت. */
data class CollectionDelta(val name: String, val upserts: Map<String, CloudRecord>, val deletes: List<String>)

/**
 * وصف مجموعة من حالة التطبيق تُزامَن مع Firestore كمستندات مستقلة
 * (مستند لكل سجل) لتقليل التعارض وحجم الكتابة مع:
 * - عزل سحابي بمستوى البئر (`wellId` صريح على كل مستند).
 * - تنقية كاملة لبيانات الاعتماد والأسرار قبل الرفع (`sanitizeForCloud`).
 * - حل تعارض الأرقام الفريدة محلياً قبل الكتابة إلى Room.
 */
class CloudCollection<T>(
    val name: String,
    private val serializer: KSerializer<T>,
    private val read: (AppState) -> List<T>,
    private val write: (AppState, List<T>) -> AppState,
    private val keyOf: (T) -> String,
    private val wellIdOf: (AppState, T) -> String,
    private val sanitizeForCloud: ((T) -> T)? = null,
    private val merge: ((local: T, remote: T) -> T)? = null,
    private val resolveConflict: ((existing: List<T>, incoming: T) -> T)? = null,
    /** السجلات المالية والتدقيقية لا تُحذف من السحابة ولا يُقبل حذفها القادم من السحابة. */
    val allowDelete: Boolean = true
) {
    private fun sanitize(item: T): T = sanitizeForCloud?.invoke(item) ?: item

    fun changes(prev: AppState, next: AppState, json: Json): CollectionDelta? {
        val before = read(prev)
        val after = read(next)
        if (before === after) return null
        val beforeByKey = before.associateBy(keyOf)
        val upserts = LinkedHashMap<String, CloudRecord>()
        val seen = HashSet<String>(after.size)
        for (item in after) {
            val key = keyOf(item)
            seen += key
            val safeAfter = sanitize(item)
            val safeBefore = beforeByKey[key]?.let(::sanitize)
            if (safeBefore != safeAfter) {
                upserts[key] = CloudRecord(
                    json = json.encodeToString(serializer, safeAfter),
                    wellId = normalizedCloudWellId(wellIdOf(next, item))
                )
            }
        }
        val deletes = beforeByKey.keys.filter { it !in seen }
        return if (upserts.isEmpty() && deletes.isEmpty()) null else CollectionDelta(name, upserts, deletes)
    }

    fun keys(state: AppState): Set<String> = read(state).mapTo(HashSet(), keyOf)

    fun encodeRecord(state: AppState, key: String, json: Json): CloudRecord? =
        read(state).firstOrNull { keyOf(it) == key }?.let { item ->
            CloudRecord(
                json = json.encodeToString(serializer, sanitize(item)),
                wellId = normalizedCloudWellId(wellIdOf(state, item))
            )
        }

    fun encode(state: AppState, key: String, json: Json): String? =
        encodeRecord(state, key, json)?.json

    fun applyRemote(state: AppState, upserts: Map<String, String>, removals: Set<String>, json: Json): AppState {
        if (upserts.isEmpty() && removals.isEmpty()) return state
        val result = read(state).toMutableList()
        val index = HashMap<String, Int>(result.size)
        result.forEachIndexed { i, item -> index[keyOf(item)] = i }
        var changed = false
        val upsertedKeys = HashSet<String>()
        for ((expectedKey, raw) in upserts) {
            val decoded = runCatching { json.decodeFromString(serializer, raw) }.getOrNull() ?: continue
            val remote = sanitize(decoded)
            val key = keyOf(remote)
            if (key != expectedKey) continue
            upsertedKeys += key
            val i = index[key]
            if (i == null) {
                val safeIncoming = resolveConflict?.invoke(result, remote) ?: remote
                index[key] = result.size
                result += safeIncoming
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

private fun normalizedCloudWellId(raw: String?): String =
    raw?.trim()?.takeIf { it.isNotEmpty() } ?: "*"

private fun resolveCounterWellId(state: AppState, key: String): String {
    val seg = when {
        key.startsWith("waterReq:") -> key.removePrefix("waterReq:").substringBefore("|")
        key.startsWith("voucher:") -> key.removePrefix("voucher:").substringBefore(":")
        else -> key.substringBefore("|")
    }.trim()
    if (seg.isEmpty()) return "*"
    return state.wells.firstOrNull { it.id == seg || it.code == seg }?.id ?: "*"
}

private fun resolveExecutedTxWellId(state: AppState, txKey: String): String {
    val colonIdx = txKey.indexOf(':')
    if (colonIdx <= 0) return "*"
    val kind = txKey.substring(0, colonIdx)
    val ref = txKey.substring(colonIdx + 1)
    return when (kind) {
        "voucher", "exec", "pumping", "disburse", "receive" ->
            state.vouchers.firstOrNull { it.id == ref }?.wellId ?: "*"
        "water-req-approve" ->
            state.waterRequests.firstOrNull { it.id == ref }?.wellId ?: "*"
        "delivery" ->
            state.deliveries.firstOrNull { it.number == ref || it.id == ref }?.wellId ?: "*"
        "receipt" ->
            state.payments.firstOrNull { it.receiptNo == ref || it.number == ref }?.wellId ?: "*"
        else -> "*"
    }
}

private fun disambiguateSuffix(id: String): String {
    val clean = id.replace(Regex("[^A-Za-z0-9]"), "")
    return (clean.takeLast(4).ifBlank { id.hashCode().toUInt().toString(16).take(4) }).uppercase()
}

/** ترتيب المجموعات يتبع العلاقات (المؤسسات ثم الآبار ثم المستخدمين ...). */
val cloudCollections: List<CloudCollection<*>> = listOf(
    CloudCollection(
        name = "organizations",
        serializer = Organization.serializer(),
        read = { it.organizations },
        write = { s, l -> s.copy(organizations = l) },
        keyOf = { it.id },
        wellIdOf = { _, _ -> "*" },
        merge = { local, remote ->
            if (local.workspaceId.isNotBlank() && remote.workspaceId.isBlank()) {
                remote.copy(workspaceId = local.workspaceId)
            } else remote
        }
    ),
    CloudCollection(
        name = "wells",
        serializer = Well.serializer(),
        read = { it.wells },
        write = { s, l -> s.copy(wells = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.id }
    ),
    CloudCollection(
        name = "users",
        serializer = User.serializer(),
        read = { it.users },
        write = { s, l -> s.copy(users = l) },
        keyOf = { it.id },
        wellIdOf = { _, _ -> "*" },
        // ممنوع رفع بصمة كلمة المرور أو علم المطوّر المحلي إلى Firestore؛ تبقى بيانات الاعتماد محلية فقط.
        sanitizeForCloud = { it.copy(passwordHash = "", isDeveloper = false) },
        merge = { local, remote ->
            remote.copy(
                passwordHash = local.passwordHash,
                isDeveloper = local.isDeveloper
            )
        }
    ),
    CloudCollection(
        name = "memberships",
        serializer = Membership.serializer(),
        read = { it.memberships },
        write = { s, l -> s.copy(memberships = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "invitations",
        serializer = Invitation.serializer(),
        read = { it.invitations },
        write = { s, l -> s.copy(invitations = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId ?: "*" },
        merge = { local, remote ->
            val localTerminal = local.status in setOf(InviteStatus.ACCEPTED, InviteStatus.CANCELLED, InviteStatus.REJECTED)
            val remoteTerminal = remote.status in setOf(InviteStatus.ACCEPTED, InviteStatus.CANCELLED, InviteStatus.REJECTED)
            val chosenStatus = when {
                local.status == InviteStatus.ACCEPTED || remote.status == InviteStatus.ACCEPTED -> InviteStatus.ACCEPTED
                localTerminal && !remoteTerminal -> local.status
                else -> remote.status
            }
            remote.copy(
                status = chosenStatus,
                usedAt = listOfNotNull(local.usedAt, remote.usedAt).maxOrNull(),
                acceptedAt = listOfNotNull(local.acceptedAt, remote.acceptedAt).maxOrNull(),
                acceptedByUid = remote.acceptedByUid.ifBlank { local.acceptedByUid },
                inviteLink = remote.inviteLink.ifBlank { local.inviteLink },
                codeHash = remote.codeHash.ifBlank { local.codeHash },
                workspaceId = remote.workspaceId.ifBlank { local.workspaceId },
                failedAttempts = maxOf(local.failedAttempts, remote.failedAttempts),
                attempts = (local.attempts + remote.attempts).distinct()
            )
        }
    ),
    CloudCollection(
        name = "trustedDevices",
        serializer = TrustedDevice.serializer(),
        read = { it.trustedDevices },
        write = { s, l -> s.copy(trustedDevices = l) },
        keyOf = { it.id },
        wellIdOf = { state, it ->
            val wells = state.memberships
                .filter { m -> m.userId == it.userId && m.status == MembershipStatus.ACTIVE }
                .map { m -> m.wellId }
                .distinct()
            if (wells.size == 1) wells.first() else "*"
        }
    ),
    CloudCollection(
        name = "deviceChangeRequests",
        serializer = DeviceChangeRequest.serializer(),
        read = { it.deviceChangeRequests },
        write = { s, l -> s.copy(deviceChangeRequests = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "beneficiaries",
        serializer = Beneficiary.serializer(),
        read = { it.beneficiaries },
        write = { s, l -> s.copy(beneficiaries = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "beneficiaryRegistrations",
        serializer = BeneficiaryRegistrationRequest.serializer(),
        read = { it.beneficiaryRegistrations },
        write = { s, l -> s.copy(beneficiaryRegistrations = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId },
        // ممنوع رفع بصمة كلمة مرور طلب التسجيل إلى السحابة.
        sanitizeForCloud = { it.copy(passwordHash = "") },
        merge = { local, remote -> remote.copy(passwordHash = local.passwordHash) }
    ),
    CloudCollection(
        name = "suppliers",
        serializer = Supplier.serializer(),
        read = { it.suppliers },
        write = { s, l -> s.copy(suppliers = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "inventoryItems",
        serializer = InventoryItem.serializer(),
        read = { it.inventoryItems },
        write = { s, l -> s.copy(inventoryItems = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "vouchers",
        serializer = Voucher.serializer(),
        read = { it.vouchers },
        write = { s, l -> s.copy(vouchers = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId },
        merge = { local, remote ->
            val localLocked = local.status in setOf(VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
            val remoteLocked = remote.status in setOf(VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
            val base = when {
                localLocked && !remoteLocked -> local
                remoteLocked && !localLocked -> remote
                else -> remote
            }
            base.copy(
                paidAmount = maxOf(local.paidAmount, remote.paidAmount),
                pumpedQty = maxOf(local.pumpedQty, remote.pumpedQty),
                deliveredQty = maxOf(local.deliveredQty, remote.deliveredQty),
                receivedQty = maxOf(local.receivedQty, remote.receivedQty),
                pumpingLocked = local.pumpingLocked || remote.pumpingLocked,
                executionId = base.executionId ?: remote.executionId ?: local.executionId,
                executedAt = maxOf(local.executedAt, remote.executedAt),
                effectAmount = if (base.effectAmount != 0L) base.effectAmount else maxOf(local.effectAmount, remote.effectAmount),
                auditTrail = (local.auditTrail + remote.auditTrail).distinctBy {
                    "${it.at}|${it.action}|${it.actorId}|${it.status}"
                }
            )
        },
        resolveConflict = { existing, incoming ->
            if (existing.any { it.id != incoming.id && it.wellId == incoming.wellId && it.number == incoming.number }) {
                incoming.copy(number = "${incoming.number}-${disambiguateSuffix(incoming.id)}")
            } else incoming
        },
        allowDelete = false
    ),
    CloudCollection(
        name = "payments",
        serializer = Payment.serializer(),
        read = { it.payments },
        write = { s, l -> s.copy(payments = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId },
        resolveConflict = { existing, incoming ->
            if (existing.any { it.id != incoming.id && it.wellId == incoming.wellId && it.number == incoming.number }) {
                incoming.copy(number = "${incoming.number}-${disambiguateSuffix(incoming.id)}")
            } else incoming
        },
        allowDelete = false
    ),
    CloudCollection(
        name = "waterRequests",
        serializer = WaterOrderRequest.serializer(),
        read = { it.waterRequests },
        write = { s, l -> s.copy(waterRequests = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId },
        resolveConflict = { existing, incoming ->
            if (existing.any { it.id != incoming.id && it.wellId == incoming.wellId && it.requestNumber == incoming.requestNumber }) {
                incoming.copy(requestNumber = "${incoming.requestNumber}-${disambiguateSuffix(incoming.id)}")
            } else incoming
        }
    ),
    CloudCollection(
        name = "pumpingSessions",
        serializer = PumpingSession.serializer(),
        read = { it.pumpingSessions },
        write = { s, l -> s.copy(pumpingSessions = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "deliveries",
        serializer = Delivery.serializer(),
        read = { it.deliveries },
        write = { s, l -> s.copy(deliveries = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId },
        resolveConflict = { existing, incoming ->
            if (existing.any { it.id != incoming.id && it.wellId == incoming.wellId && it.number == incoming.number }) {
                incoming.copy(number = "${incoming.number}-${disambiguateSuffix(incoming.id)}")
            } else incoming
        }
    ),
    CloudCollection(
        name = "meterReadings",
        serializer = MeterReading.serializer(),
        read = { it.meterReadings },
        write = { s, l -> s.copy(meterReadings = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "expenses",
        serializer = Expense.serializer(),
        read = { it.expenses },
        write = { s, l -> s.copy(expenses = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId },
        resolveConflict = { existing, incoming ->
            if (existing.any { it.id != incoming.id && it.wellId == incoming.wellId && it.number == incoming.number }) {
                incoming.copy(number = "${incoming.number}-${disambiguateSuffix(incoming.id)}")
            } else incoming
        }
    ),
    CloudCollection(
        name = "purchases",
        serializer = Purchase.serializer(),
        read = { it.purchases },
        write = { s, l -> s.copy(purchases = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId },
        resolveConflict = { existing, incoming ->
            if (existing.any { it.id != incoming.id && it.wellId == incoming.wellId && it.number == incoming.number }) {
                incoming.copy(number = "${incoming.number}-${disambiguateSuffix(incoming.id)}")
            } else incoming
        }
    ),
    CloudCollection(
        name = "stockMovements",
        serializer = StockMovement.serializer(),
        read = { it.stockMovements },
        write = { s, l -> s.copy(stockMovements = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "shifts",
        serializer = Shift.serializer(),
        read = { it.shifts },
        write = { s, l -> s.copy(shifts = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "deposits",
        serializer = DepositRecord.serializer(),
        read = { it.deposits },
        write = { s, l -> s.copy(deposits = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "accountingEntries",
        serializer = AccountingEntry.serializer(),
        read = { it.accountingEntries },
        write = { s, l -> s.copy(accountingEntries = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId },
        allowDelete = false
    ),
    CloudCollection(
        name = "invoices",
        serializer = Invoice.serializer(),
        read = { it.invoices },
        write = { s, l -> s.copy(invoices = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "statements",
        serializer = FinancialStatement.serializer(),
        read = { it.statements },
        write = { s, l -> s.copy(statements = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "supplyOrders",
        serializer = SupplyOrder.serializer(),
        read = { it.supplyOrders },
        write = { s, l -> s.copy(supplyOrders = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId },
        resolveConflict = { existing, incoming ->
            if (existing.any { it.id != incoming.id && it.wellId == incoming.wellId && it.number == incoming.number }) {
                incoming.copy(number = "${incoming.number}-${disambiguateSuffix(incoming.id)}")
            } else incoming
        }
    ),
    CloudCollection(
        name = "pettyCashFunds",
        serializer = PettyCashFund.serializer(),
        read = { it.pettyCashFunds },
        write = { s, l -> s.copy(pettyCashFunds = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "pettyCashRequests",
        serializer = PettyCashRequest.serializer(),
        read = { it.pettyCashRequests },
        write = { s, l -> s.copy(pettyCashRequests = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "pettyCashMovements",
        serializer = PettyCashMovement.serializer(),
        read = { it.pettyCashMovements },
        write = { s, l -> s.copy(pettyCashMovements = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "maintenanceRecords",
        serializer = MaintenanceRecord.serializer(),
        read = { it.maintenanceRecords },
        write = { s, l -> s.copy(maintenanceRecords = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "equipmentStatuses",
        serializer = EquipmentStatus.serializer(),
        read = { it.equipmentStatuses },
        write = { s, l -> s.copy(equipmentStatuses = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "operationReports",
        serializer = OperationReport.serializer(),
        read = { it.operationReports },
        write = { s, l -> s.copy(operationReports = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "auditNotes",
        serializer = AuditNote.serializer(),
        read = { it.auditNotes },
        write = { s, l -> s.copy(auditNotes = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "auditReports",
        serializer = AuditReport.serializer(),
        read = { it.auditReports },
        write = { s, l -> s.copy(auditReports = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId }
    ),
    CloudCollection(
        name = "notifications",
        serializer = AppNotification.serializer(),
        read = { it.notifications },
        write = { s, l -> s.copy(notifications = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId ?: "*" }
    ),
    CloudCollection(
        name = "audit",
        serializer = AuditEntry.serializer(),
        read = { it.audit },
        write = { s, l -> s.copy(audit = l) },
        keyOf = { it.id },
        wellIdOf = { _, it -> it.wellId ?: "*" },
        // إزالة معرّف الجلسة المحلية من سجل التدقيق السحابي.
        sanitizeForCloud = { it.copy(sessionId = "") },
        merge = { local, remote -> remote.copy(sessionId = local.sessionId) },
        allowDelete = false
    ),
    CloudCollection(
        name = "executedTransactions",
        serializer = String.serializer(),
        read = { it.executedTransactionIds },
        write = { s, l -> s.copy(executedTransactionIds = l) },
        keyOf = { it },
        wellIdOf = ::resolveExecutedTxWellId,
        allowDelete = false
    ),
    CloudCollection(
        name = "counters",
        serializer = CounterValue.serializer(),
        read = { s -> s.counters.map { (k, v) -> CounterValue(k, v) } },
        write = { s, l -> s.copy(counters = l.associate { it.key to it.value }) },
        keyOf = { it.key },
        wellIdOf = { state, it -> resolveCounterWellId(state, it.key) },
        merge = { local, remote -> if (remote.value > local.value) remote else local },
        allowDelete = false
    )
)

private val plainDocId = Regex("^[A-Za-z0-9_\\-.|:@+]{1,500}$")

/** معرّفات Firestore لا تقبل "/" ولا تبدأ بـ "__"، فتُرمَّز المفاتيح غير الآمنة بـ Base64. */
fun cloudDocId(key: String): String =
    if (plainDocId.matches(key) && key != "." && key != ".." && !key.startsWith("__")) key
    else "b64_" + Base64.encodeToString(key.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
