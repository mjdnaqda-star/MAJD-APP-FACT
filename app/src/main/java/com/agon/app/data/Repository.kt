package com.agon.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

private val Context.waterDataStore: DataStore<Preferences> by preferencesDataStore(name = "water_system_v1")

/** قيد على مستوى قاعدة البيانات: عدم حذف السجلات المالية المنفذة حذفاً نهائياً (قابل للاختبار). */
fun financialRecordsPreserved(before: AppState, after: AppState): Boolean {
    val removedVouchers = before.vouchers.filter { b -> after.vouchers.none { it.id == b.id } }
    if (removedVouchers.any { it.status == VoucherStatus.EXECUTED || it.effectAmount != 0L }) return false
    val removedPayments = before.payments.filter { b -> after.payments.none { it.id == b.id } }
    if (removedPayments.isNotEmpty()) return false
    return true
}

class AppRepository(private val context: Context) {
    private val stateKey = stringPreferencesKey("app_state")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<AppState> = _state

    suspend fun load() {
        val raw = context.waterDataStore.data.first()[stateKey] ?: return
        val loaded = runCatching { json.decodeFromString<AppState>(raw) }.getOrNull() ?: return
        val features = defaultFeatures() + loaded.features
        val devRoleFeatures = loaded.roleFeatures[Role.DEVELOPER.name].orEmpty() +
            developerProtectedRoutes.associateWith { true }
        val sanitizedRoleFeatures = loaded.roleFeatures + (Role.DEVELOPER.name to devRoleFeatures)
        val validSession = if (loaded.session != null && isSessionExpired(loaded)) null else loaded.session
        _state.value = loaded.copy(
            session = validSession,
            features = features,
            roleFeatures = sanitizedRoleFeatures
        )
    }

    private fun commit(next: AppState) {
        _state.value = next
        scope.launch {
            mutex.withLock {
                runCatching {
                    context.waterDataStore.edit { it[stateKey] = json.encodeToString(AppState.serializer(), _state.value) }
                }
            }
        }
    }

    /** قفل يغطي دورة القراءة‑التعديل‑الكتابة كاملة لمنع فقدان التحديثات أو التنفيذ المزدوج. */
    private val stateLock = Any()

    /** تعديل ذري للحالة مع حفظ فوري على القرص + قيد عدم حذف السجلات المنفذة. */
    fun mutate(transform: (AppState) -> AppState): AppState = synchronized(stateLock) {
        val next = transform(_state.value)
        if (!financialRecordsPreserved(_state.value, next)) return@synchronized _state.value
        commit(next)
        next
    }

    /** المسار الوحيد الذي يسمح بإفراغ البيانات: إعادة الضبط الكاملة الموثقة بنسخة رجوع. */
    fun purge(transform: (AppState) -> AppState): AppState = synchronized(stateLock) {
        val next = transform(_state.value)
        commit(next)
        next
    }

    /**
     * معاملة ذرية once-only: فحص المفتاح والالتزام داخل نفس القفل،
     * فيُمنع تكرار الخصم حتى مع استدعاءين متزامنين بنفس المعرّف.
     */
    fun transact(key: String, transform: (AppState) -> AppState): Boolean = synchronized(stateLock) {
        if (_state.value.executedTransactionIds.contains(key)) return@synchronized false
        val candidate = transform(_state.value)
        val next = if (key in candidate.executedTransactionIds) candidate
        else candidate.copy(executedTransactionIds = candidate.executedTransactionIds + key)
        commit(next)
        true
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
        if (key != null && _state.value.executedTransactionIds.contains(key)) {
            return@synchronized "تم تنفيذ هذه العملية مسبقاً"
        }
        when (val outcome = runner(_state.value)) {
            is InviteOutcome.Denied -> {
                commit(outcome.stateWithAudit)
                outcome.reason
            }
            is InviteOutcome.Success -> {
                val next = if (key != null && key !in outcome.state.executedTransactionIds) {
                    outcome.state.copy(executedTransactionIds = outcome.state.executedTransactionIds + key)
                } else outcome.state
                commit(next)
                null
            }
        }
    }

    fun snapshot(): String = json.encodeToString(AppState.serializer(), _state.value)

    fun restore(raw: String): Boolean {
        val loaded = runCatching { json.decodeFromString<AppState>(raw) }.getOrNull() ?: return false
        _state.value = loaded.copy(features = defaultFeatures() + loaded.features)
        scope.launch { mutex.withLock { context.waterDataStore.edit { it[stateKey] = raw } } }
        return true
    }
}
