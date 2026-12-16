package com.agon.app.data.cloud

import android.content.Context
import com.agon.app.data.AppRepository
import com.agon.app.data.AppState
import com.agon.app.data.SecurityManager
import com.agon.app.data.SyncItemStatus
import com.agon.app.data.nowMillis
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class CloudPhase { NOT_CONFIGURED, SIGNED_OUT, NEEDS_VERIFICATION, NO_WORKSPACE, CONNECTING, ONLINE, ERROR }

data class CloudMember(val email: String, val role: String)

data class CloudSyncStatus(
    val phase: CloudPhase = CloudPhase.NOT_CONFIGURED,
    val email: String? = null,
    val workspaceId: String? = null,
    val workspaceName: String? = null,
    val isAdmin: Boolean = false,
    val isOwner: Boolean = false,
    val members: List<CloudMember> = emptyList(),
    val pendingBatches: Int = 0,
    val pendingLocalChanges: Int = 0,
    val lastSyncAt: Long = 0L,
    val error: String? = null
)

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}

/**
 * مزامنة ثنائية الاتجاه بين قاعدة Room المحلية و Cloud Firestore:
 * - Room تبقى المصدر المحلي ويعمل التطبيق كاملاً دون إنترنت.
 * - كل التزام محلي يُحوَّل إلى فروقات مستندات تُدفع إلى
 *   workspaces/{ws}/data/{collection}/items/{doc} (Firestore يحفظها محلياً حتى عودة الاتصال).
 * - مستمعو اللقطات يسحبون تعديلات الأجهزة الأخرى ويطبقونها ذرياً على Room.
 * - المفاتيح المعدّلة محلياً ولم تُؤكَّد بعد تُحفظ كـ "dirty" فتتغلب على النسخة السحابية عند إعادة الاتصال.
 */
class CloudSyncEngine(
    context: Context,
    private val repo: AppRepository,
    private val deviceId: () -> String
) {
    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "cloud-sync").apply { isDaemon = true } }
    private val byName = cloudCollections.associateBy { it.name }

    val isAvailable: Boolean = runCatching { FirebaseApp.getApps(appContext).isNotEmpty() }.getOrDefault(false)

    private val _status = MutableStateFlow(CloudSyncStatus(phase = if (isAvailable) CloudPhase.SIGNED_OUT else CloudPhase.NOT_CONFIGURED))
    val status: StateFlow<CloudSyncStatus> = _status.asStateFlow()

    // الحقول التالية يصل إليها خيط العامل فقط.
    private var workspaceId: String? = prefs.getString(KEY_WORKSPACE, null)
    private val dirty: MutableSet<String> = HashSet(prefs.getStringSet(KEY_DIRTY, emptySet()).orEmpty())
    private var running = false
    private val listeners = mutableListOf<ListenerRegistration>()
    private var membersListener: ListenerRegistration? = null
    private val initialized = HashSet<String>()
    private val pendingUpserts = HashMap<String, MutableMap<String, String>>()
    private val pendingRemovals = HashMap<String, MutableSet<String>>()
    private var flushFuture: ScheduledFuture<*>? = null
    private var flushFailures = 0
    private var inFlightBatches = 0

    private fun auth() = FirebaseAuth.getInstance()
    private fun db() = FirebaseFirestore.getInstance()
    private fun itemsRef(ws: String, collection: String): CollectionReference =
        db().collection("workspaces").document(ws).collection("data").document(collection).collection("items")

    /** يُستدعى مرة واحدة من ViewModel: يربط مراقب الالتزامات ويستأنف المزامنة إن كانت مهيأة. */
    suspend fun init() {
        repo.isReady.first { it }
        if (!isAvailable) {
            if (repo.state.value.isRemoteSyncConfigured) {
                repo.applyRemote { it.copy(isRemoteSyncConfigured = false) }
            }
            return
        }
        repo.commitObserver = { prev, next -> worker.execute { onLocalCommit(prev, next) } }
        auth().addAuthStateListener { worker.execute { refreshAuthPhase() } }
        worker.execute { _status.update { it.copy(workspaceId = workspaceId, pendingLocalChanges = dirty.size) } }
        worker.execute { refreshAuthPhase() }
    }

    fun shutdown() {
        worker.execute { stopListening() }
        worker.shutdown()
    }

    /* ------------------------------ الحساب السحابي ------------------------------ */

    suspend fun signIn(email: String, password: String): String? = guardAvailable {
        val (e, p) = validateCredentials(email, password) ?: return@guardAvailable "أدخل بريداً صحيحاً وكلمة مرور من 6 أحرف على الأقل"
        runCatching { auth().signInWithEmailAndPassword(e, p).awaitTask() }.exceptionOrNull()?.let { return@guardAvailable authError(it) }
        worker.execute { refreshAuthPhase() }
        null
    }

    suspend fun register(email: String, password: String): String? = guardAvailable {
        val (e, p) = validateCredentials(email, password) ?: return@guardAvailable "أدخل بريداً صحيحاً وكلمة مرور من 6 أحرف على الأقل"
        val result = runCatching { auth().createUserWithEmailAndPassword(e, p).awaitTask() }
        result.exceptionOrNull()?.let { return@guardAvailable authError(it) }
        runCatching { result.getOrNull()?.user?.sendEmailVerification()?.awaitTask() }
        worker.execute { refreshAuthPhase() }
        null
    }

    suspend fun resendVerification(): String? = guardAvailable {
        val user = auth().currentUser ?: return@guardAvailable "سجّل الدخول أولاً"
        runCatching { user.sendEmailVerification().awaitTask() }.exceptionOrNull()?.let { return@guardAvailable authError(it) }
        null
    }

    /** إعادة تحميل الحساب وتحديث الرمز ليحمل email_verified=true المطلوب في قواعد الأمان. */
    suspend fun checkVerification(): String? = guardAvailable {
        val user = auth().currentUser ?: return@guardAvailable "سجّل الدخول أولاً"
        runCatching {
            user.reload().awaitTask()
            user.getIdToken(true).awaitTask()
        }.exceptionOrNull()?.let { return@guardAvailable authError(it) }
        worker.execute { refreshAuthPhase() }
        if (auth().currentUser?.isEmailVerified == true) null else "لم يتم تأكيد البريد بعد — افتح رابط التفعيل في بريدك"
    }

    suspend fun signOut(): String? = guardAvailable {
        runOnWorker {
            stopListening()
            workspaceId = null
            dirty.clear()
            prefs.edit().remove(KEY_WORKSPACE).remove(KEY_DIRTY).apply()
        }
        auth().signOut()
        runCatching {
            db().terminate().awaitTask()
            db().clearPersistence().awaitTask()
        }
        repo.applyRemote { it.copy(isRemoteSyncConfigured = false) }
        _status.value = CloudSyncStatus(phase = CloudPhase.SIGNED_OUT)
        null
    }

    /* ------------------------------ مساحة العمل ------------------------------ */

    suspend fun createWorkspace(nameRaw: String): String? = guardAvailable {
        val user = auth().currentUser ?: return@guardAvailable "سجّل الدخول أولاً"
        if (!user.isEmailVerified) return@guardAvailable "أكّد بريدك الإلكتروني أولاً"
        val name = nameRaw.trim().ifBlank { "منظومة المياه" }.take(120)
        val ws = "WS-" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
        val data = mapOf(
            "ownerUid" to user.uid,
            "ownerEmail" to (user.email ?: "").lowercase(),
            "name" to name,
            "createdAt" to FieldValue.serverTimestamp()
        )
        runCatching { db().collection("workspaces").document(ws).set(data).awaitTask() }
            .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }
        attachWorkspace(ws)
        null
    }

    suspend fun joinWorkspace(idRaw: String): String? = guardAvailable {
        val user = auth().currentUser ?: return@guardAvailable "سجّل الدخول أولاً"
        if (!user.isEmailVerified) return@guardAvailable "أكّد بريدك الإلكتروني أولاً"
        val ws = idRaw.trim().uppercase()
        if (!Regex("^WS-[A-Z0-9]{6,32}$").matches(ws)) return@guardAvailable "معرّف مساحة العمل غير صالح (مثال: WS-AB12CD34EF56)"
        val snap = runCatching { db().collection("workspaces").document(ws).get().awaitTask() }
        snap.exceptionOrNull()?.let {
            return@guardAvailable if (it.isPermissionDenied()) "بريدك غير مضاف إلى هذه المساحة — اطلب من مديرها إضافته" else firestoreError(it)
        }
        if (snap.getOrNull()?.exists() != true) return@guardAvailable "مساحة العمل غير موجودة"
        attachWorkspace(ws)
        null
    }

    suspend fun addMember(emailRaw: String, admin: Boolean): String? = guardAvailable {
        val ws = workspaceId ?: return@guardAvailable "لا توجد مساحة عمل مربوطة"
        val user = auth().currentUser ?: return@guardAvailable "سجّل الدخول أولاً"
        val email = emailRaw.trim().lowercase()
        if (!EMAIL.matches(email)) return@guardAvailable "بريد إلكتروني غير صالح"
        val data = mapOf(
            "email" to email,
            "role" to if (admin) "admin" else "member",
            "addedBy" to user.uid,
            "addedAt" to FieldValue.serverTimestamp()
        )
        runCatching { db().collection("workspaces").document(ws).collection("members").document(email).set(data).awaitTask() }
            .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }
        null
    }

    suspend fun removeMember(emailRaw: String): String? = guardAvailable {
        val ws = workspaceId ?: return@guardAvailable "لا توجد مساحة عمل مربوطة"
        val email = emailRaw.trim().lowercase()
        runCatching { db().collection("workspaces").document(ws).collection("members").document(email).delete().awaitTask() }
            .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }
        null
    }

    private suspend fun attachWorkspace(ws: String) {
        runOnWorker {
            workspaceId = ws
            prefs.edit().putString(KEY_WORKSPACE, ws).apply()
        }
        repo.applyRemote { it.copy(isRemoteSyncConfigured = true) }
        worker.execute { refreshAuthPhase() }
    }

    /* ------------------------------ حالة الاتصال ------------------------------ */

    private fun refreshAuthPhase() {
        val user = auth().currentUser
        val ws = workspaceId
        when {
            user == null -> {
                stopListening()
                _status.update { CloudSyncStatus(phase = CloudPhase.SIGNED_OUT, pendingLocalChanges = dirty.size) }
            }
            !user.isEmailVerified -> {
                stopListening()
                _status.update { it.copy(phase = CloudPhase.NEEDS_VERIFICATION, email = user.email, workspaceId = ws) }
            }
            ws == null -> {
                stopListening()
                _status.update { it.copy(phase = CloudPhase.NO_WORKSPACE, email = user.email, workspaceId = null, error = null) }
            }
            !running -> startListening(ws, user.uid, user.email.orEmpty().lowercase())
        }
    }

    private fun startListening(ws: String, uid: String, email: String) {
        stopListening()
        running = true
        initialized.clear()
        flushFailures = 0
        _status.update { it.copy(phase = CloudPhase.CONNECTING, email = email, workspaceId = ws, error = null) }
        if (!repo.state.value.isRemoteSyncConfigured) repo.applyRemote { it.copy(isRemoteSyncConfigured = true) }

        db().collection("workspaces").document(ws).get().addOnCompleteListener(worker) { task ->
            if (!running || workspaceId != ws) return@addOnCompleteListener
            val doc = if (task.isSuccessful) task.result else null
            if (doc == null || !doc.exists()) {
                val err = task.exception
                fail(if (err != null && err.isPermissionDenied()) "تم سحب صلاحيتك من مساحة العمل" else err?.let(::firestoreError) ?: "مساحة العمل غير موجودة")
                return@addOnCompleteListener
            }
            val owner = doc.getString("ownerUid") == uid
            _status.update { it.copy(workspaceName = doc.getString("name"), isOwner = owner, isAdmin = owner) }
            if (owner) listenMembers(ws) else {
                db().collection("workspaces").document(ws).collection("members").document(email).get()
                    .addOnCompleteListener(worker) { m ->
                        val admin = m.isSuccessful && m.result?.getString("role") == "admin"
                        _status.update { it.copy(isAdmin = admin) }
                        if (admin && running) listenMembers(ws)
                    }
            }
        }

        cloudCollections.forEach { col ->
            listeners += itemsRef(ws, col.name).addSnapshotListener(worker, MetadataChanges.INCLUDE) { snap, err ->
                if (!running || workspaceId != ws) return@addSnapshotListener
                if (err != null) {
                    fail(if (err.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) "لا تملك صلاحية الوصول لبيانات مساحة العمل" else firestoreError(err))
                    return@addSnapshotListener
                }
                if (snap != null) onSnapshot(ws, col, snap)
            }
        }
    }

    private fun listenMembers(ws: String) {
        membersListener?.remove()
        membersListener = db().collection("workspaces").document(ws).collection("members")
            .addSnapshotListener(worker) { snap, _ ->
                val members = snap?.documents.orEmpty().map { CloudMember(it.id, it.getString("role") ?: "member") }.sortedBy { it.email }
                _status.update { it.copy(members = members) }
            }
    }

    private fun stopListening() {
        running = false
        listeners.forEach { it.remove() }
        listeners.clear()
        membersListener?.remove()
        membersListener = null
        initialized.clear()
        pendingUpserts.clear()
        pendingRemovals.clear()
        flushFuture?.cancel(false)
        flushFuture = null
    }

    private fun fail(message: String) {
        stopListening()
        _status.update { it.copy(phase = CloudPhase.ERROR, error = message) }
    }

    /* ------------------------------ السحب من السحابة ------------------------------ */

    private fun onSnapshot(ws: String, col: CloudCollection<*>, snap: QuerySnapshot) {
        for (change in snap.documentChanges) {
            val doc = change.document
            if (doc.metadata.hasPendingWrites()) continue
            val key = doc.getString("key") ?: continue
            if (tag(col.name, key) in dirty) continue
            when (change.type) {
                DocumentChange.Type.ADDED, DocumentChange.Type.MODIFIED -> {
                    val raw = doc.getString("json") ?: continue
                    pendingRemovals[col.name]?.remove(key)
                    pendingUpserts.getOrPut(col.name) { LinkedHashMap() }[key] = raw
                }
                DocumentChange.Type.REMOVED -> {
                    pendingUpserts[col.name]?.remove(key)
                    pendingRemovals.getOrPut(col.name) { HashSet() } += key
                }
            }
        }
        if (!snap.metadata.isFromCache && col.name !in initialized) {
            initialized += col.name
            reconcile(ws, col, snap)
            if (initialized.size == cloudCollections.size) {
                _status.update { it.copy(phase = CloudPhase.ONLINE, error = null, lastSyncAt = nowMillis()) }
            }
        }
        scheduleFlush()
    }

    /** أول لقطة من الخادم: دفع السجلات المحلية غير الموجودة سحابياً والتعديلات المحلية المعلّقة. */
    private fun reconcile(ws: String, col: CloudCollection<*>, snap: QuerySnapshot) {
        val state = repo.state.value
        val remoteKeys = snap.documents.mapNotNullTo(HashSet()) { it.getString("key") }
        val localKeys = col.keys(state)
        val upserts = LinkedHashMap<String, String>()
        localKeys.forEach { key ->
            if (key !in remoteKeys || tag(col.name, key) in dirty) col.encode(state, key, json)?.let { upserts[key] = it }
        }
        val deletes = dirty.asSequence()
            .filter { it.startsWith(col.name + SEP) }
            .map { it.substringAfter(SEP) }
            .filter { it !in localKeys && it in remoteKeys }
            .toList()
        dirty.removeAll { it.startsWith(col.name + SEP) && it.substringAfter(SEP) !in localKeys && it.substringAfter(SEP) !in remoteKeys }
        if (upserts.isNotEmpty() || deletes.isNotEmpty()) push(ws, listOf(CollectionDelta(col.name, upserts, deletes)))
        else persistDirty()
    }

    private fun scheduleFlush() {
        if (pendingUpserts.values.all { it.isEmpty() } && pendingRemovals.values.all { it.isEmpty() }) return
        if (flushFuture?.isDone == false) return
        flushFuture = worker.schedule({ flush() }, FLUSH_DELAY_MS, TimeUnit.MILLISECONDS)
    }

    private fun flush() {
        if (!running) return
        val ups = pendingUpserts.mapValues { HashMap(it.value) }
        val rems = pendingRemovals.mapValues { HashSet(it.value) }
        val all = repo.applyRemote { st -> applyAll(st, ups, rems) }
        if (all) {
            pendingUpserts.clear(); pendingRemovals.clear(); flushFailures = 0
            _status.update { it.copy(lastSyncAt = nowMillis(), error = null) }
            return
        }
        // قد يفشل الالتزام الكامل بسبب قيد مفتاح خارجي لسجل لم يصل أصله بعد؛ نطبق كل مجموعة على حدة.
        flushFailures++
        cloudCollections.forEach { col ->
            val u = ups[col.name].orEmpty(); val r = rems[col.name].orEmpty()
            if (u.isEmpty() && r.isEmpty()) return@forEach
            if (repo.applyRemote { st -> col.applyRemote(st, u, r, json) }) {
                pendingUpserts.remove(col.name); pendingRemovals.remove(col.name)
            }
        }
        val remaining = pendingUpserts.values.sumOf { it.size } + pendingRemovals.values.sumOf { it.size }
        if (remaining > 0) {
            _status.update { it.copy(error = "تعذر تطبيق $remaining سجل سحابي محلياً — ستتم إعادة المحاولة") }
            if (flushFailures < MAX_FLUSH_RETRIES) flushFuture = worker.schedule({ flush() }, RETRY_DELAY_MS, TimeUnit.MILLISECONDS)
        } else {
            flushFailures = 0
            _status.update { it.copy(lastSyncAt = nowMillis(), error = null) }
        }
    }

    private fun applyAll(state: AppState, ups: Map<String, Map<String, String>>, rems: Map<String, Set<String>>): AppState =
        cloudCollections.fold(state) { acc, col ->
            col.applyRemote(acc, ups[col.name].orEmpty(), rems[col.name].orEmpty(), json)
        }

    /* ------------------------------ الدفع إلى السحابة ------------------------------ */

    private fun onLocalCommit(prev: AppState, next: AppState) {
        val ws = workspaceId ?: return
        val deltas = cloudCollections.mapNotNull { it.changes(prev, next, json) }
        if (deltas.isEmpty()) return
        deltas.forEach { d ->
            d.upserts.keys.forEach { dirty += tag(d.name, it) }
            if (byName[d.name]?.allowDelete == true) d.deletes.forEach { dirty += tag(d.name, it) }
        }
        persistDirty()
        if (running && auth().currentUser != null) push(ws, deltas)
    }

    private fun push(ws: String, deltas: List<CollectionDelta>) {
        val uid = auth().currentUser?.uid ?: return
        val device = runCatching { deviceId() }.getOrDefault("")
        data class Op(val collection: String, val key: String, val raw: String?)
        val ops = deltas.flatMap { d ->
            val canDelete = byName[d.name]?.allowDelete == true
            d.upserts.map { Op(d.name, it.key, it.value) } +
                if (canDelete) d.deletes.map { Op(d.name, it, null) } else emptyList()
        }
        if (ops.isEmpty()) return
        ops.chunked(BATCH_LIMIT).forEach { chunk ->
            val batch = db().batch()
            chunk.forEach { op ->
                val ref = itemsRef(ws, op.collection).document(cloudDocId(op.key))
                if (op.raw == null) batch.delete(ref)
                else batch.set(ref, mapOf(
                    "key" to op.key,
                    "json" to op.raw,
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "updatedBy" to uid,
                    "deviceId" to device
                ))
            }
            inFlightBatches++
            _status.update { it.copy(pendingBatches = inFlightBatches) }
            batch.commit().addOnCompleteListener(worker) { task ->
                inFlightBatches--
                if (task.isSuccessful) {
                    chunk.forEach { dirty -= tag(it.collection, it.key) }
                    persistDirty()
                    _status.update { it.copy(pendingBatches = inFlightBatches, lastSyncAt = nowMillis()) }
                    markQueueSyncedIfIdle()
                } else {
                    val err = task.exception
                    _status.update { it.copy(pendingBatches = inFlightBatches, error = err?.let(::firestoreError) ?: "تعذر رفع التعديلات") }
                }
            }
        }
    }

    /** عند تأكيد الخادم لكل التعديلات المحلية تُعلَّم عناصر قائمة المزامنة كمتزامنة. */
    private fun markQueueSyncedIfIdle() {
        if (inFlightBatches > 0 || dirty.isNotEmpty() || initialized.size < cloudCollections.size) return
        if (repo.state.value.syncQueue.none { it.status != SyncItemStatus.SYNCED }) return
        repo.applyRemote { st ->
            st.copy(syncQueue = st.syncQueue.map { if (it.status != SyncItemStatus.SYNCED) it.copy(status = SyncItemStatus.SYNCED) else it })
        }
    }

    private fun persistDirty() {
        prefs.edit().putStringSet(KEY_DIRTY, HashSet(dirty)).apply()
        _status.update { it.copy(pendingLocalChanges = dirty.size) }
    }

    /* ------------------------------ أدوات مساعدة ------------------------------ */

    private suspend fun runOnWorker(block: () -> Unit) = suspendCancellableCoroutine<Unit> { cont ->
        worker.execute { runCatching(block); cont.resume(Unit) }
    }

    private suspend fun guardAvailable(block: suspend () -> String?): String? =
        if (!isAvailable) "لم يتم إعداد Firebase بعد: أضف ملف google-services.json إلى مجلد app ثم أعد البناء" else block()

    private fun validateCredentials(email: String, password: String): Pair<String, String>? {
        val e = SecurityManager.sanitizeLoginId(email).lowercase()
        if (!EMAIL.matches(e) || password.length < 6) return null
        return e to password
    }

    private fun authError(t: Throwable): String = when (t) {
        is FirebaseNetworkException -> "لا يوجد اتصال بالإنترنت"
        is FirebaseAuthWeakPasswordException -> "كلمة المرور ضعيفة — استخدم 6 أحرف على الأقل"
        is FirebaseAuthUserCollisionException -> "هذا البريد مسجل مسبقاً — استخدم تسجيل الدخول"
        is FirebaseAuthInvalidUserException -> "الحساب السحابي غير موجود أو معطّل"
        is FirebaseAuthInvalidCredentialsException -> "البريد أو كلمة المرور غير صحيحة"
        is FirebaseAuthException -> when (t.errorCode) {
            "ERROR_OPERATION_NOT_ALLOWED" ->
                "الدخول بالبريد وكلمة المرور غير مفعّل في Firebase Console لهذا المشروع. افتح Firebase Console ← Authentication ← Sign-in method ثم فعّل Email/Password."
            "ERROR_INVALID_EMAIL" -> "صيغة البريد الإلكتروني غير صحيحة"
            "ERROR_USER_DISABLED" -> "هذا الحساب السحابي معطّل في Firebase"
            "ERROR_TOO_MANY_REQUESTS" -> "تم إرسال محاولات كثيرة — انتظر قليلاً ثم أعد المحاولة"
            else -> t.message ?: "تعذر الاتصال بخدمة الحسابات"
        }
        else -> t.message ?: "تعذر الاتصال بخدمة الحسابات"
    }

    private fun firestoreError(t: Throwable): String = when {
        t.isPermissionDenied() -> "تم رفض العملية من قواعد الأمان في Firestore"
        t is FirebaseFirestoreException && t.code == FirebaseFirestoreException.Code.UNAVAILABLE -> "الخادم غير متاح حالياً — ستتم المزامنة عند عودة الاتصال"
        else -> t.message ?: "خطأ في Firestore"
    }

    private fun Throwable.isPermissionDenied() =
        this is FirebaseFirestoreException && code == FirebaseFirestoreException.Code.PERMISSION_DENIED

    private fun tag(collection: String, key: String) = collection + SEP + key

    private companion object {
        const val PREFS = "cloud_sync_state"
        const val KEY_WORKSPACE = "workspace_id"
        const val KEY_DIRTY = "dirty_keys"
        const val SEP = "\u001F"
        const val BATCH_LIMIT = 400
        const val FLUSH_DELAY_MS = 400L
        const val RETRY_DELAY_MS = 3_000L
        const val MAX_FLUSH_RETRIES = 5
        val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}
