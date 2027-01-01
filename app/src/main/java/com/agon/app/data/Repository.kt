package com.agon.app.data

import android.content.Context
import com.agon.app.data.local.AppPreferences
import com.agon.app.data.local.DataStoreToRoomMigration
import com.agon.app.data.local.FinanceRoomRepository
import com.agon.app.data.local.MigrationOutcome
import com.agon.app.data.local.OperationsRoomRepository
import com.agon.app.data.local.PreferencesRepository
import com.agon.app.data.local.RoomStateStore
import com.agon.app.data.local.SyncQueueRoomRepository
import com.agon.app.data.local.VoucherRoomRepository
import com.agon.app.data.local.WaterDatabase
import com.agon.app.data.local.WellRoomRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** قيد على مستوى قاعدة البيانات: عدم حذف السجلات المالية المنفذة حذفاً نهائياً (قابل للاختبار). */
fun financialRecordsPreserved(before: AppState, after: AppState): Boolean {
    val removedVouchers = before.vouchers.filter { b -> after.vouchers.none { it.id == b.id } }
    if (removedVouchers.any { it.status == VoucherStatus.EXECUTED || it.effectAmount != 0L }) return false
    val removedPayments = before.payments.filter { b -> after.payments.none { it.id == b.id } }
    if (removedPayments.isNotEmpty()) return false
    return true
}

/**
 * المستودع الرئيسي للتطبيق:
 * - Room / SQLite هي قاعدة البيانات الأساسية لجميع السجلات المالية والتشغيلية وصف المزامنة.
 * - DataStore مخصص حصراً للإعدادات والتفضيلات وحالة الجلسة وعلامة الترحيل.
 * - كل التعديلات والمعاملات تُنفّذ ذرياً عبر Room withTransaction مع التراجع التلقائي عند الفشل أو خرق القيود.
 */
class AppRepository(
    private val context: Context,
    val database: WaterDatabase = WaterDatabase.getInstance(context)
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }

    val preferencesRepository = PreferencesRepository(context)
    val roomStateStore = RoomStateStore(database)
    val migrationManager = DataStoreToRoomMigration(database, preferencesRepository, roomStateStore)

    val wellRepository = WellRoomRepository(database)
    val voucherRepository = VoucherRoomRepository(database)
    val financeRepository = FinanceRoomRepository(database)
    val operationsRepository = OperationsRoomRepository(database)
    val syncQueueRepository = SyncQueueRoomRepository(database)

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _lastMigrationOutcome = MutableStateFlow<MigrationOutcome?>(null)
    val lastMigrationOutcome: StateFlow<MigrationOutcome?> = _lastMigrationOutcome.asStateFlow()

    private val _lastStorageError = MutableStateFlow<String?>(null)
    val lastStorageError: StateFlow<String?> = _lastStorageError.asStateFlow()

    /** قفل يغطي دورة القراءة‑التعديل‑الكتابة كاملة لمنع فقدان التحديثات أو التنفيذ المزدوج. */
    private val stateLock = Any()
    private val loadMutex = Mutex()

    suspend fun load() {
        loadMutex.withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val outcome = migrationManager.migrateIfNeeded()
                    _lastMigrationOutcome.value = outcome
                    loadFromStorageLocked()
                }.getOrElse { err ->
                    _lastStorageError.value = err.message ?: "تعذر تحميل بيانات التطبيق"
                    _isReady.value = true
                }
            }
        }
    }

    suspend fun ensureLoaded() {
        if (_isReady.value) return
        load()
    }

    suspend fun reloadFromDatabase() {
        loadMutex.withLock {
            withContext(Dispatchers.IO) {
                loadFromStorageLocked()
            }
        }
    }

    private fun loadFromStorageLocked() {
        synchronized(stateLock) {
            val prefs = runBlocking(Dispatchers.IO) { preferencesRepository.getPreferences() }
            val loaded = runBlocking(Dispatchers.IO) { roomStateStore.loadState(prefs) }
            val features = defaultFeatures() + loaded.features
            val devRoleFeatures = loaded.roleFeatures[Role.DEVELOPER.name].orEmpty() +
                developerProtectedRoutes.associateWith { true }
            val sanitizedRoleFeatures = loaded.roleFeatures + (Role.DEVELOPER.name to devRoleFeatures)
            val candidate = loaded.session
            val sessionValid = when {
                candidate == null -> false
                isSessionExpired(loaded) -> false
                candidate.role == Role.DEVELOPER -> true
                else -> {
                    val user = loaded.users.firstOrNull { it.id == candidate.userId && it.active }
                    val activeDev = loaded.trustedDevices.firstOrNull {
                        it.userId == candidate.userId && it.active && it.trusted
                    }
                    val deviceMatches = activeDev == null || candidate.deviceId.isBlank() ||
                        activeDev.deviceId == candidate.deviceId
                    val wellId = candidate.activeWellId
                    val membershipValid = when {
                        wellId == null -> true
                        wellId.startsWith("PENDING") -> loaded.memberships.any {
                            it.userId == candidate.userId && it.wellId == wellId &&
                                it.status == MembershipStatus.ACTIVE
                        }
                        else -> loaded.memberships.any {
                            it.userId == candidate.userId && it.wellId == wellId &&
                                it.role == candidate.role && it.status == MembershipStatus.ACTIVE
                        }
                    }
                    user != null && user.sessionGeneration == candidate.sessionGeneration &&
                        deviceMatches && membershipValid
                }
            }
            val validSession = if (sessionValid) candidate else null
            if (candidate != null && !sessionValid) {
                runBlocking(Dispatchers.IO) {
                    preferencesRepository.savePreferences(prefs.copy(session = null))
                }
            }
            _state.value = loaded.copy(
                session = validSession,
                features = features,
                roleFeatures = sanitizedRoleFeatures
            )
            _isReady.value = true
        }
    }

    private fun AppState.toPreferences() = AppPreferences(
        schemaVersion = schemaVersion,
        session = session,
        features = features,
        roleFeatures = roleFeatures,
        settings = settings,
        isRemoteSyncConfigured = isRemoteSyncConfigured
    )

    /**
     * يُستدعى بعد كل التزام محلي ناجح، بما في ذلك إعادة الضبط والاستعادة، لدفع الفروقات المسموح بها إلى المزامنة السحابية.
     * يجب أن يكون سريعاً ولا يحجب؛ يُستدعى داخل قفل الحالة.
     */
    @Volatile var commitObserver: ((previous: AppState, next: AppState) -> Unit)? = null

    private fun commit(previous: AppState, next: AppState, resetMode: Boolean = false, notify: Boolean = true): Boolean {
        _lastStorageError.value = null
        return runCatching {
            runBlocking(Dispatchers.IO) {
                roomStateStore.persistState(previous, next, resetMode = resetMode)
                val prevPrefs = previous.toPreferences()
                val nextPrefs = next.toPreferences()
                if (resetMode || prevPrefs != nextPrefs) {
                    preferencesRepository.savePreferences(nextPrefs)
                }
            }
            _state.value = next
            if (notify) runCatching { commitObserver?.invoke(previous, next) }
            true
        }.getOrElse { err ->
            _lastStorageError.value = err.message ?: "خطأ في قاعدة البيانات"
            false
        }
    }

    /** تعديل ذري للحالة في Room SQLite + قيد عدم حذف السجلات المنفذة. */
    fun mutate(transform: (AppState) -> AppState): AppState = synchronized(stateLock) {
        val prev = _state.value
        val next = transform(prev)
        if (!financialRecordsPreserved(prev, next)) {
            _lastStorageError.value = "تم رفض التعديل حفاظاً على السجلات المالية المنفذة"
            return@synchronized prev
        }
        if (commit(prev, next)) next else prev
    }

    /**
     * تطبيق تغييرات قادمة من السحابة ذرياً على Room دون إعادة دفعها إلى السحابة،
     * مع حماية السجلات المالية المنفذة وقيود المفاتيح الأجنبية.
     */
    fun applyRemote(transform: (AppState) -> AppState): Boolean = synchronized(stateLock) {
        val prev = _state.value
        val next = transform(prev)
        if (next === prev) return@synchronized true
        if (!financialRecordsPreserved(prev, next)) return@synchronized false
        commit(prev, next, notify = false)
    }

    /** المسار الوحيد الذي يسمح بإفراغ البيانات: إعادة الضبط الكاملة الموثقة بنسخة رجوع. */
    fun purge(transform: (AppState) -> AppState): AppState = synchronized(stateLock) {
        val prev = _state.value
        val next = transform(prev)
        if (commit(prev, next, resetMode = true)) next else prev
    }

    /**
     * معاملة ذرية once-only في Room SQLite:
     * فحص المفتاح وكتابته في جدول executed_transactions مع كافة الجداول داخل نفس المعاملة،
     * فيُمنع تكرار الخصم أو التكرار عند التزامن أو خرق القيود الفريدة.
     */
    fun transact(key: String, transform: (AppState) -> AppState): Boolean = synchronized(stateLock) {
        val prev = _state.value
        if (prev.executedTransactionIds.contains(key)) return@synchronized false
        val candidate = transform(prev)
        val next = if (key in candidate.executedTransactionIds) candidate
        else candidate.copy(executedTransactionIds = candidate.executedTransactionIds + key)
        commit(prev, next)
    }

    /** إعادة التحقق من الصلاحية داخل المستودع قبل الالتزام — لا يُكتفى بمنطق الأعمال أو الواجهة. */
    fun transactGuarded(
        key: String, actor: Actor, res: Res, cap: Cap,
        targetWellId: String? = null, transform: (AppState) -> AppState
    ): Boolean {
        val decision = RepositoryGuard.evaluate(_state.value, actor, res, cap, targetWellId, key)
        if (!decision.allowed) return false
        return transact(key, transform)
    }

    /** التزام ذري لعمليات الدعوات مع حفظ سجل التدقيق حتى في حالات الرفض. */
    fun executeInvite(key: String? = null, runner: (AppState) -> InviteOutcome): String? = synchronized(stateLock) {
        val prev = _state.value
        if (key != null && prev.executedTransactionIds.contains(key)) {
            return@synchronized "تم تنفيذ هذه العملية مسبقاً"
        }
        when (val outcome = runner(prev)) {
            is InviteOutcome.Denied -> {
                commit(prev, outcome.stateWithAudit)
                outcome.reason
            }
            is InviteOutcome.Success -> {
                val next = if (key != null && key !in outcome.state.executedTransactionIds) {
                    outcome.state.copy(executedTransactionIds = outcome.state.executedTransactionIds + key)
                } else outcome.state
                if (commit(prev, next)) null
                else _lastStorageError.value ?: "تعذر حفظ الدعوة في قاعدة البيانات"
            }
        }
    }

    fun snapshot(): String = json.encodeToString(AppState.serializer(), _state.value)

    fun restore(raw: String): Boolean = synchronized(stateLock) {
        val loaded = runCatching { json.decodeFromString<AppState>(raw) }.getOrNull() ?: return@synchronized false
        val sanitized = loaded.copy(features = defaultFeatures() + loaded.features)
        commit(_state.value, sanitized, resetMode = true)
    }
}
