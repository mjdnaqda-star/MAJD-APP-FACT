package com.agon.app.data.cloud

import android.content.Context
import com.agon.app.data.AppRepository
import com.agon.app.data.AppState
import com.agon.app.data.Invitation
import com.agon.app.data.InviteLinks
import com.agon.app.data.InviteStatus
import com.agon.app.data.InviteType
import com.agon.app.data.Organization
import com.agon.app.data.Role
import com.agon.app.data.SecurityManager
import com.agon.app.data.SyncItemStatus
import com.agon.app.data.SyncQueueItem
import com.agon.app.data.Well
import com.agon.app.data.label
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
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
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
import kotlin.math.min

enum class CloudPhase { NOT_CONFIGURED, SIGNED_OUT, NEEDS_VERIFICATION, NO_WORKSPACE, CONNECTING, ONLINE, ERROR }

data class CloudMember(
    val email: String,
    val role: String,
    val appRole: String = "NONE",
    val allowedWellIds: List<String> = emptyList()
)

data class CloudSyncStatus(
    val phase: CloudPhase = CloudPhase.NOT_CONFIGURED,
    val projectId: String? = null,
    val email: String? = null,
    val workspaceId: String? = null,
    val workspaceName: String? = null,
    val isAdmin: Boolean = false,
    val isOwner: Boolean = false,
    val appRole: String = "NONE",
    val allowedWellIds: List<String> = emptyList(),
    val members: List<CloudMember> = emptyList(),
    val pendingBatches: Int = 0,
    val pendingLocalChanges: Int = 0,
    val lastSyncAt: Long = 0L,
    val error: String? = null,
    val notice: String? = null,
    val failedLocalChanges: Int = 0,
    val lastErrorDetail: String? = null,
    val lastServerCheckAt: Long = 0L,
    val retryAttempt: Int = 0
)

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}

/**
 * مزامنة ثنائية الاتجاه بين قاعدة Room المحلية و Cloud Firestore:
 * - Room تبقى المصدر المحلي ويعمل التطبيق كاملاً دون إنترنت.
 * - كل التزام محلي يُحوَّل إلى فروقات مستندات معزولة بالبئر (`wellId`) ومنقّاة من أي أسرار،
 *   وتُدفع عبر صندوق الصادر (Outbox) المحفوظ فورياً على القرص إلى
 *   `workspaces/{ws}/data/{collection}/items/{doc}`.
 * - مستمعو اللقطات يستعلمون فقط عن الآبار المصرّح بها للعضو (`whereIn("wellId", ...)` مطابق لقواعد الأمان)
 *   ويطبّقون التحديثات ذرياً على Room.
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

    private val firebaseApp: FirebaseApp? = runCatching { FirebaseApp.getApps(appContext).firstOrNull() }.getOrNull()
    val isAvailable: Boolean = firebaseApp != null
    val configuredProjectId: String? = runCatching { firebaseApp?.options?.projectId }.getOrNull()

    private val _status = MutableStateFlow(
        CloudSyncStatus(
            phase = if (isAvailable) CloudPhase.SIGNED_OUT else CloudPhase.NOT_CONFIGURED,
            projectId = configuredProjectId
        )
    )
    val status: StateFlow<CloudSyncStatus> = _status.asStateFlow()

    // الحقول التالية يصل إليها خيط العامل فقط.
    private var workspaceId: String? = prefs.getString(KEY_WORKSPACE, null)
    private val dirty: MutableSet<String> = HashSet(prefs.getStringSet(KEY_DIRTY, emptySet()).orEmpty())
    private var currentUid: String = ""
    private var currentWorkspaceOwnerUid: String = ""
    private var currentAppRole: String = "NONE"
    private var currentAllowedWells: List<String> = emptyList()
    private var fullWellAccess: Boolean = false
    private var running = false
    private val listeners = mutableListOf<ListenerRegistration>()
    private var membersListener: ListenerRegistration? = null
    private val initialized = HashSet<String>()
    private val activeListenerCollections = HashSet<String>()
    private val pendingUpserts = HashMap<String, MutableMap<String, String>>()
    private val pendingRemovals = HashMap<String, MutableSet<String>>()
    private var flushFuture: ScheduledFuture<*>? = null
    private var retryFuture: ScheduledFuture<*>? = null
    private var flushFailures = 0
    private var inFlightBatches = 0
    private var retryAttempts = 0
    private var lastPushFailed = false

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
        migrateLegacyDirtyIntoRoomIfNeeded()
        bindRepositoryObserver()
        auth().addAuthStateListener { worker.execute { refreshAuthPhase() } }
        worker.execute { updateOutboxCounters() }
        worker.execute { refreshAuthPhase() }
    }

    private fun migrateLegacyDirtyIntoRoomIfNeeded() {
        if (dirty.isEmpty()) return
        val existingQueue = repo.state.value.syncQueue
        val additions = mutableListOf<SyncQueueItem>()
        val now = nowMillis()
        dirty.forEach { tagKey ->
            val colName = tagKey.substringBefore(SEP)
            val entityId = tagKey.substringAfter(SEP)
            if (entityId.isBlank()) return@forEach
            val alreadyTracked = existingQueue.any {
                it.entityId == entityId && it.status != SyncItemStatus.SYNCED
            }
            if (!alreadyTracked) {
                additions += SyncQueueItem(
                    id = "SQ-" + UUID.randomUUID().toString().take(8).uppercase(),
                    entityType = colName,
                    entityId = entityId,
                    action = "OUTBOX_PENDING",
                    wellId = null,
                    createdAt = now,
                    status = SyncItemStatus.PENDING_SYNC,
                    deviceId = runCatching { deviceId() }.getOrDefault(""),
                    transactionKey = "outbox:$tagKey",
                    collectionName = colName,
                    updatedAt = now
                )
            }
        }
        if (additions.isNotEmpty()) {
            repo.applyRemote { st -> st.copy(syncQueue = st.syncQueue + additions) }
        }
    }

    /** ربط مراقب التزامات Room بصندوق الصادر الدائم (متاح للاختبار والتحقق). */
    fun bindRepositoryObserver() {
        repo.commitObserver = { prev, next -> worker.execute { onLocalCommit(prev, next) } }
    }

    fun pendingDirtyKeysSnapshot(): Set<String> = HashSet(prefs.getStringSet(KEY_DIRTY, emptySet()).orEmpty())

    fun attachWorkspaceForTest(
        ws: String,
        appRole: String = "OWNER",
        allowedWells: Set<String> = emptySet()
    ) {
        workspaceId = ws
        currentAppRole = appRole
        fullWellAccess = appRole == "OWNER"
        currentAllowedWells = allowedWells.toList()
        prefs.edit().putString(KEY_WORKSPACE, ws).commit()
        _status.update {
            it.copy(
                workspaceId = ws,
                appRole = appRole,
                isOwner = appRole == "OWNER",
                allowedWellIds = if (appRole == "OWNER") listOf("*") else allowedWells.toList(),
                pendingLocalChanges = dirty.size
            )
        }
    }

    fun flushWorkerForTest() {
        val latch = java.util.concurrent.CountDownLatch(1)
        worker.execute { latch.countDown() }
        latch.await(3, TimeUnit.SECONDS)
    }

    fun shutdown() {
        worker.execute { stopListening() }
        worker.shutdown()
    }

    /* ------------------------------ الحساب السحابي ------------------------------ */

    suspend fun signIn(email: String, password: String): String? = guardAvailable {
        val (e, p) = validateCredentials(email, password) ?: return@guardAvailable "أدخل بريداً صحيحاً وكلمة مرور من 6 أحرف على الأقل"
        runCatching { auth().signInWithEmailAndPassword(e, p).awaitTask() }.exceptionOrNull()?.let { return@guardAvailable authError(it) }
        runCatching {
            auth().currentUser?.reload()?.awaitTask()
            auth().currentUser?.getIdToken(true)?.awaitTask()
        }
        worker.execute { refreshAuthPhase() }
        null
    }

    suspend fun register(email: String, password: String): String? = guardAvailable {
        val (e, p) = validateCredentials(email, password) ?: return@guardAvailable "أدخل بريداً صحيحاً وكلمة مرور من 6 أحرف على الأقل"
        val result = runCatching { auth().createUserWithEmailAndPassword(e, p).awaitTask() }
        result.exceptionOrNull()?.let { return@guardAvailable authError(it) }
        val verifyErr = runCatching { result.getOrNull()?.user?.sendEmailVerification()?.awaitTask() }.exceptionOrNull()
        worker.execute {
            refreshAuthPhase()
            if (verifyErr != null) {
                _status.update { it.copy(error = "تم إنشاء الحساب، لكن تعذر إرسال رابط التفعيل: ${authError(verifyErr)}") }
            }
        }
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
        val tokenResult = runCatching {
            user.reload().awaitTask()
            user.getIdToken(true).awaitTask()
        }.getOrElse { return@guardAvailable authError(it) }
        val claimVerified = (tokenResult?.claims?.get("email_verified") as? Boolean) == true
        worker.execute { refreshAuthPhase() }
        if (auth().currentUser?.isEmailVerified == true && claimVerified) null
        else "لم يتم تأكيد البريد بعد في رمز التحقق — افتح رابط التفعيل ثم أعد المحاولة"
    }

    suspend fun signOut(): String? = guardAvailable {
        runOnWorker {
            stopListening()
            workspaceId = null
            dirty.clear()
            prefs.edit().remove(KEY_WORKSPACE).remove(KEY_DIRTY).commit()
        }
        auth().signOut()
        runCatching {
            db().terminate().awaitTask()
            db().clearPersistence().awaitTask()
        }
        repo.applyRemote { it.copy(isRemoteSyncConfigured = false) }
        _status.value = CloudSyncStatus(phase = CloudPhase.SIGNED_OUT, projectId = configuredProjectId)
        null
    }

    /* ------------------------------ مساحة العمل ------------------------------ */

    private suspend fun refreshVerifiedUser(): Pair<com.google.firebase.auth.FirebaseUser?, String?> {
        val current = auth().currentUser ?: return null to "سجّل الدخول أولاً"
        val tokenResult = runCatching {
            current.reload().awaitTask()
            current.getIdToken(true).awaitTask()
        }.getOrElse { err ->
            return null to "تعذر تحديث رمز المصادقة (Firebase ID Token): ${authError(err)}"
        }
        val refreshed = auth().currentUser ?: return null to "سجّل الدخول أولاً"
        val claimVerified = (tokenResult?.claims?.get("email_verified") as? Boolean) == true
        if (!refreshed.isEmailVerified || !claimVerified) {
            worker.execute { refreshAuthPhase() }
            return null to "أكّد بريدك الإلكتروني أولاً ثم اضغط «تحققت من بريدي» لتحديث رمز التحقق"
        }
        val email = refreshed.email?.trim()?.lowercase().orEmpty()
        if (email.isBlank()) return null to "الحساب لا يحتوي على بريد إلكتروني صالح"
        return refreshed to null
    }

    private fun workspaceBatchPermissionError(err: Throwable, ws: String, ownerEmail: String, uid: String): String {
        if (err.isPermissionDenied()) {
            val detail = err.localizedMessage?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            return "تم رفض إنشاء مساحة العمل من قواعد Firestore (PERMISSION_DENIED)$detail على المسارات: " +
                "workspaces/$ws و workspaces/$ws/members/$ownerEmail و users/$uid/workspaces/$ws — " +
                "السبب المعتاد: قواعد firestore.rules المحدّثة لم تُنشر بعد على قاعدة (default) في مشروع Firebase ($configuredProjectId)، " +
                "أو أن App Check مفعّل على Firestore في وحدة تحكم Firebase."
        }
        return firestoreError(err)
    }

    suspend fun createWorkspace(nameRaw: String): String? = guardAvailable {
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return@guardAvailable authErr
        val ownerEmail = user.email!!.trim().lowercase()
        val name = validateWorkspaceName(nameRaw) ?: return@guardAvailable "أدخل اسم المنظومة أولاً"
        val ws = generateWorkspaceId()

        val wsRef = db().collection("workspaces").document(ws)
        val memberRef = wsRef.collection("members").document(ownerEmail)
        val userWsRef = db().collection("users").document(user.uid).collection("workspaces").document(ws)

        val batch = db().batch()
        batch.set(
            wsRef,
            mapOf(
                "ownerUid" to user.uid,
                "ownerEmail" to ownerEmail,
                "name" to name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
        batch.set(
            memberRef,
            mapOf(
                "email" to ownerEmail,
                "uid" to user.uid,
                "role" to "owner",
                "appRole" to "OWNER",
                "allowedWellIds" to listOf("*"),
                "permissions" to OWNER_PERMISSIONS,
                "addedBy" to user.uid,
                "addedAt" to FieldValue.serverTimestamp(),
                "joinedAt" to FieldValue.serverTimestamp()
            )
        )
        batch.set(
            userWsRef,
            mapOf(
                "workspaceId" to ws,
                "name" to name,
                "role" to "owner",
                "ownerUid" to user.uid,
                "email" to ownerEmail,
                "joinedAt" to FieldValue.serverTimestamp()
            )
        )
        runCatching { batch.commit().awaitTask() }
            .exceptionOrNull()?.let { return@guardAvailable workspaceBatchPermissionError(it, ws, ownerEmail, user.uid) }

        attachWorkspace(
            ws = ws,
            workspaceName = name,
            notice = "تم إنشاء مساحة العمل بنجاح — المعرّف: $ws",
            ownerUid = user.uid
        )
        null
    }

    /**
     * ربط المؤسسة الحالية والآبار التابعة لها تلقائياً بمساحة عمل سحابية في الاستضافة دون إدخال يدوي لـ Workspace ID.
     */
    suspend fun ensureOrganizationWorkspace(
        org: Organization,
        wellsForOrg: List<Well>
    ): Pair<String?, String?> {
        if (!isAvailable) {
            return null to "لم يتم إعداد Firebase بعد"
        }
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return null to authErr
        val ownerEmail = user.email!!.trim().lowercase()

        val existingOrgWs = org.workspaceId.trim().takeIf { isValidWorkspaceId(it) }
        val activeWs = workspaceId?.takeIf { isValidWorkspaceId(it) }
        val targetWs = existingOrgWs ?: activeWs

        if (targetWs != null) {
            val wsCheckErr = runCatching {
                db().collection("workspaces").document(targetWs).get(Source.SERVER).awaitTask()
            }.exceptionOrNull()
            if (wsCheckErr != null && wsCheckErr.isPermissionDenied()) {
                return null to "تعذر الوصول إلى مساحة العمل ($targetWs) على المسار workspaces/$targetWs (PERMISSION_DENIED) — تأكد من نشر firestore.rules ووجود عضوية هذا البريد فيها."
            }
            if (org.workspaceId != targetWs) {
                val updatedOrg = org.copy(workspaceId = targetWs)
                repo.applyRemote { st ->
                    st.copy(organizations = st.organizations.map { if (it.id == org.id) updatedOrg else it })
                }
            }
            if (workspaceId != targetWs) {
                attachWorkspace(targetWs, workspaceName = org.name, notice = "تم ربط المؤسسة تلقائياً بمساحة العمل: $targetWs")
            }
            if (roleCanWriteCollection(currentAppRole, "organizations")) {
                pushCollectionSubset(targetWs, "organizations", listOf(org.id))?.let { return null to it }
            }
            if (wellsForOrg.isNotEmpty() && roleCanWriteCollection(currentAppRole, "wells")) {
                pushCollectionSubset(targetWs, "wells", wellsForOrg.map { it.id })?.let { return null to it }
            }
            return targetWs to null
        }

        val ws = generateWorkspaceId()
        val wsRef = db().collection("workspaces").document(ws)
        val memberRef = wsRef.collection("members").document(ownerEmail)
        val userWsRef = db().collection("users").document(user.uid).collection("workspaces").document(ws)
        val wsName = validateWorkspaceName(org.name) ?: "منظومة المياه"

        val batch = db().batch()
        batch.set(
            wsRef,
            mapOf(
                "ownerUid" to user.uid,
                "ownerEmail" to ownerEmail,
                "name" to wsName,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
        batch.set(
            memberRef,
            mapOf(
                "email" to ownerEmail,
                "uid" to user.uid,
                "role" to "owner",
                "appRole" to "OWNER",
                "allowedWellIds" to listOf("*"),
                "permissions" to OWNER_PERMISSIONS,
                "addedBy" to user.uid,
                "addedAt" to FieldValue.serverTimestamp(),
                "joinedAt" to FieldValue.serverTimestamp()
            )
        )
        batch.set(
            userWsRef,
            mapOf(
                "workspaceId" to ws,
                "name" to wsName,
                "role" to "owner",
                "ownerUid" to user.uid,
                "email" to ownerEmail,
                "joinedAt" to FieldValue.serverTimestamp()
            )
        )
        runCatching { batch.commit().awaitTask() }
            .exceptionOrNull()?.let { return null to workspaceBatchPermissionError(it, ws, ownerEmail, user.uid) }

        val updatedOrg = org.copy(workspaceId = ws)
        repo.applyRemote { st ->
            st.copy(organizations = st.organizations.map { if (it.id == org.id) updatedOrg else it })
        }
        attachWorkspace(
            ws = ws,
            workspaceName = wsName,
            notice = "تم تأسيس الاستضافة السحابية للمؤسسة تلقائياً: $ws",
            ownerUid = user.uid
        )
        pushCollectionSubset(ws, "organizations", listOf(org.id))?.let { return null to it }
        if (wellsForOrg.isNotEmpty()) {
            pushCollectionSubset(ws, "wells", wellsForOrg.map { it.id })?.let { return null to it }
        }
        return ws to null
    }

    /** فحص الاتصال الحقيقي بخادم Firestore عبر قراءة وكتابة مباشرة على الخادم (بدون الاعتماد على الكاش). */
    suspend fun verifyServerConnectivity(): String? = guardAvailable {
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return@guardAvailable authErr
        val ws = workspaceId ?: return@guardAvailable "لا توجد مساحة عمل مربوطة بعد"
        val healthRef = db().collection("workspaces").document(ws).collection("health").document(user.uid)
        val dev = runCatching { deviceId() }.getOrDefault("")
        val writeErr = runCatching {
            healthRef.set(
                mapOf(
                    "uid" to user.uid,
                    "checkedAt" to FieldValue.serverTimestamp(),
                    "deviceId" to dev
                )
            ).awaitTask()
        }.exceptionOrNull()
        if (writeErr != null) {
            val mapped = firestoreError(writeErr)
            _status.update { it.copy(error = mapped, lastErrorDetail = mapped) }
            return@guardAvailable mapped
        }
        val readErr = runCatching { healthRef.get(Source.SERVER).awaitTask() }.exceptionOrNull()
        if (readErr != null) {
            val mapped = firestoreError(readErr)
            _status.update { it.copy(error = mapped, lastErrorDetail = mapped) }
            return@guardAvailable mapped
        }
        val now = nowMillis()
        _status.update {
            it.copy(
                lastServerCheckAt = now,
                error = null,
                lastErrorDetail = null,
                notice = "تم التحقق الفعلي من الاتصال بخادم Firestore والكتابة عليه بنجاح"
            )
        }
        null
    }

    /**
     * تحديث يدوي مساعد: يجلب نسخة خادمية حديثة للأقسام التي تسمح بها عضوية المستخدم.
     * المزامنة الأساسية تبقى تلقائية عبر مراقبي Firestore وصندوق الصادر.
     */
    suspend fun refreshCloudData(): String? = guardAvailable {
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return@guardAvailable authErr
        val syncStatus = _status.value
        val ws = syncStatus.workspaceId ?: return@guardAvailable "لا توجد مساحة عمل مرتبطة بهذا الحساب"
        val appRole = syncStatus.appRole
        val fullAccess = syncStatus.isOwner
        val wells = syncStatus.allowedWellIds.filter { it != "*" }.distinct()
        if (!fullAccess && wells.isEmpty()) return@guardAvailable "لا توجد آبار مصرح بها لجلب بياناتها"
        val localDirty = pendingDirtyKeysSnapshot()
        return@guardAvailable try {
            cloudCollections.forEach { col ->
                if (!roleCanReadCollection(appRole, col.name)) return@forEach
                val query: Query = when {
                    fullAccess -> itemsRef(ws, col.name)
                    col.name == "organizations" -> itemsRef(ws, col.name)
                    appRole == "BENEFICIARY" && col.name == "wells" ->
                        itemsRef(ws, col.name).whereIn("wellId", wells.take(10))
                    appRole == "BENEFICIARY" ->
                        itemsRef(ws, col.name).whereEqualTo("ownerUid", user.uid)
                    col.name == "users" && appRole in setOf("MANAGER", "TREASURER", "AUDITOR") ->
                        itemsRef(ws, col.name)
                    else -> itemsRef(ws, col.name).whereIn("wellId", wells.take(10))
                }
                val snapshot = query.get(Source.SERVER).awaitTask()
                val upserts = LinkedHashMap<String, String>()
                snapshot.documents.forEach { doc ->
                    val key = doc.getString("key") ?: return@forEach
                    if (tag(col.name, key) in localDirty) return@forEach
                    val raw = doc.getString("json") ?: return@forEach
                    upserts[key] = raw
                }
                if (upserts.isNotEmpty()) {
                    val applied = repo.applyRemote { state -> col.applyRemote(state, upserts, emptySet(), json) }
                    check(applied) { "تعذر تطبيق بيانات القسم ${col.name} محلياً" }
                }
            }
            _status.update { it.copy(lastSyncAt = nowMillis(), error = null, lastErrorDetail = null, notice = "تم جلب أحدث البيانات المصرح بها من السحابة") }
            null
        } catch (err: Throwable) {
            val message = firestoreError(err)
            _status.update { it.copy(error = message, lastErrorDetail = message) }
            message
        }
    }

    /** إعادة محاولة دفع جميع التعديلات المعلقة أو الفاشلة من صندوق الصادر يدوياً. */
    suspend fun retryPendingSync(): String? = guardAvailable {
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return@guardAvailable authErr
        val ws = workspaceId ?: return@guardAvailable "لا توجد مساحة عمل مربوطة"
        runOnWorker {
            retryFuture?.cancel(false)
            retryFuture = null
            retryAttempts = 0
            lastPushFailed = false
            flushFailures = 0
            pushAllDirtyOrQueued(ws)
            refreshAuthPhase()
        }
        null
    }

    /** نشر دعوة جديدة أو معاد إصدارها إلى Firestore (`workspaces/{ws}/invites`, `inviteLookups/{hash}`, `inviteLinks/{id}`). */
    suspend fun publishInviteToCloud(inv: Invitation, orgName: String, wellName: String): String? = guardAvailable {
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return@guardAvailable authErr
        val ws = inv.workspaceId.trim().takeIf { isValidWorkspaceId(it) }
            ?: repo.state.value.organizations.firstOrNull { it.id == inv.orgId }?.workspaceId?.trim()?.takeIf { isValidWorkspaceId(it) }
            ?: workspaceId
            ?: return@guardAvailable "المؤسسة غير مربوطة بمساحة عمل سحابية بعد"

        if (inv.role.name !in INVITABLE_APP_ROLES) {
            return@guardAvailable "لا يمكن إصدار دعوة سحابية لهذا الدور (${inv.role.name})"
        }
        val callerIsOwner = _status.value.isOwner || currentAppRole == "OWNER"
        if (!callerIsOwner && inv.role == Role.MANAGER) {
            return@guardAvailable "مالك مساحة العمل فقط يملك صلاحية دعوة مدير"
        }
        val targetWell = inv.wellId?.trim()?.takeIf { it.isNotEmpty() && it != "*" }
        if (targetWell == null) {
            return@guardAvailable "يجب تحديد بئر صالح وموجود للدعوة السحابية"
        }
        if (!fullWellAccess && currentAllowedWells.isNotEmpty() && targetWell !in currentAllowedWells) {
            return@guardAvailable "لا يمكنك إصدار دعوة لبئر خارج نطاق آبارك المصرّح بها"
        }

        val orgDoc = runCatching {
            itemsRef(ws, "organizations").document(cloudDocId(inv.orgId)).get(Source.SERVER).awaitTask()
        }.getOrElse { return@guardAvailable "تعذر التحقق من المؤسسة في السحابة: ${firestoreError(it)}" }
        if (!orgDoc.exists()) return@guardAvailable "لا يمكن نشر الدعوة: المؤسسة غير موجودة في السحابة بعد"
        val orgRaw = orgDoc.getString("json")
            ?: return@guardAvailable "لا يمكن نشر الدعوة: بيانات المؤسسة السحابية غير مكتملة"
        val cloudOrg = runCatching { json.decodeFromString(Organization.serializer(), orgRaw) }.getOrElse {
            return@guardAvailable "تعذر قراءة بيانات المؤسسة المحفوظة في السحابة"
        }
        if (cloudOrg.id != inv.orgId) return@guardAvailable "المؤسسة السحابية لا تطابق المؤسسة المرتبطة بالدعوة"

        val wellDoc = runCatching {
            itemsRef(ws, "wells").document(cloudDocId(targetWell)).get(Source.SERVER).awaitTask()
        }.getOrElse { return@guardAvailable "تعذر التحقق من البئر في السحابة: ${firestoreError(it)}" }
        if (!wellDoc.exists()) return@guardAvailable "لا يمكن نشر الدعوة: البئر غير موجود في السحابة بعد؛ أعد مزامنة بيانات البئر"
        val wellRaw = wellDoc.getString("json")
            ?: return@guardAvailable "لا يمكن نشر الدعوة: بيانات البئر السحابية غير مكتملة"
        val cloudWell = runCatching { json.decodeFromString(Well.serializer(), wellRaw) }.getOrElse {
            return@guardAvailable "تعذر قراءة بيانات البئر المحفوظة في السحابة"
        }
        if (cloudWell.id != targetWell || cloudWell.orgId != inv.orgId) {
            return@guardAvailable "البئر الموجود في السحابة لا يطابق المؤسسة والبئر المحددين في الدعوة"
        }

        val codeHash = inv.codeHash.ifBlank { InviteLinks.codeHash(inv.code) }
        val phoneHashes = InviteLinks.phoneHashes(inv.phone)
        if (codeHash.isBlank() || phoneHashes.isEmpty()) {
            return@guardAvailable "بيانات الدعوة غير مكتملة للنشر السحابي"
        }
        val wsOwnerUid = currentWorkspaceOwnerUid.ifBlank {
            runCatching {
                db().collection("workspaces").document(ws).get(Source.SERVER).awaitTask().getString("ownerUid").orEmpty()
            }.getOrDefault("")
        }
        val cloudRole = if (inv.role == Role.MANAGER) "admin" else "member"
        val allowedWells = listOf(targetWell)
        val wsName = _status.value.workspaceName?.takeIf { it.isNotBlank() } ?: orgName.ifBlank { "منظومة المياه" }

        val wsInviteRef = db().collection("workspaces").document(ws).collection("invites").document(inv.id)
        val lookupRef = db().collection("inviteLookups").document(codeHash)
        val linkRef = db().collection("inviteLinks").document(inv.id)

        val batch = db().batch()
        batch.set(
            wsInviteRef,
            mapOf(
                "inviteId" to inv.id,
                "codeHash" to codeHash,
                "workspaceId" to ws,
                "orgId" to inv.orgId,
                "wellId" to targetWell,
                "type" to inv.type.name,
                "role" to inv.role.name,
                "targetName" to inv.targetName,
                "status" to inv.status.name,
                "createdBy" to inv.createdBy,
                "createdByName" to inv.createdByName,
                "createdByUid" to user.uid,
                "createdAtMs" to inv.createdAt,
                "expiresAtMs" to inv.expiresAt,
                "allowedPermissions" to inv.allowedPermissions
            )
        )
        batch.set(
            lookupRef,
            mapOf(
                "inviteId" to inv.id,
                "codeHash" to codeHash,
                "workspaceId" to ws,
                "workspaceName" to wsName,
                "workspaceOwnerUid" to wsOwnerUid,
                "orgId" to inv.orgId,
                "orgName" to orgName,
                "wellId" to targetWell,
                "wellName" to wellName,
                "type" to inv.type.name,
                "role" to inv.role.name,
                "cloudRole" to cloudRole,
                "allowedWellIds" to allowedWells,
                "allowedPermissions" to inv.allowedPermissions,
                "phoneHashes" to phoneHashes,
                "targetName" to inv.targetName,
                "createdBy" to inv.createdBy,
                "createdByName" to inv.createdByName,
                "createdByUid" to user.uid,
                "createdAtMs" to inv.createdAt,
                "expiresAtMs" to inv.expiresAt,
                "status" to inv.status.name,
                "failedAttempts" to inv.failedAttempts
            )
        )
        batch.set(
            linkRef,
            mapOf(
                "inviteId" to inv.id,
                "codeHash" to codeHash,
                "workspaceId" to ws,
                "createdByUid" to user.uid,
                "createdAtMs" to inv.createdAt
            )
        )
        runCatching { batch.commit().awaitTask() }
            .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }
        null
    }

    /** مزامنة إلغاء الدعوة أو تغيير حالتها على الخادم لمنع استخدامها لاحقاً من هاتف آخر. */
    suspend fun syncInviteStatusToCloud(inv: Invitation): String? = guardAvailable {
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return@guardAvailable authErr
        val ws = inv.workspaceId.trim().takeIf { isValidWorkspaceId(it) }
            ?: workspaceId
            ?: return@guardAvailable null
        val codeHash = inv.codeHash.ifBlank { InviteLinks.codeHash(inv.code) }
        val wsInviteRef = db().collection("workspaces").document(ws).collection("invites").document(inv.id)
        val lookupRef = db().collection("inviteLookups").document(codeHash)

        val batch = db().batch()
        batch.update(wsInviteRef, mapOf("status" to inv.status.name))
        batch.update(lookupRef, mapOf("status" to inv.status.name))
        runCatching { batch.commit().awaitTask() }
            .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }
        null
    }

    /** التحقق من صلاحية الدعوة (بالرابط المباشر أو بالرمز) مباشرة من خادم Firestore. */
    suspend fun verifyInviteOnServer(tokenOrCodeRaw: String): Pair<ServerInvitePreview?, String?> {
        if (!isAvailable) return null to "لم يتم إعداد Firebase بعد"
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return null to authErr

        val parsed = InviteLinks.parseInviteTokenFromInput(tokenOrCodeRaw)
        val resolvedCodeHash = when {
            parsed.code.isNotBlank() -> InviteLinks.codeHash(parsed.code)
            !parsed.inviteId.isNullOrBlank() -> {
                val linkSnapRes = runCatching {
                    db().collection("inviteLinks").document(parsed.inviteId).get(Source.SERVER).awaitTask()
                }
                val linkErr = linkSnapRes.exceptionOrNull()
                if (linkErr != null) {
                    val msg = if (linkErr.isPermissionDenied()) {
                        "رابط الدعوة غير متاح حالياً (قد تكون الدعوة منتهية الصلاحية أو ملغاة أو مستخدمة أو محظورة)"
                    } else firestoreError(linkErr)
                    return null to msg
                }
                val linkSnap = linkSnapRes.getOrNull()
                if (linkSnap == null || !linkSnap.exists()) {
                    return null to "رابط الدعوة غير صالح أو غير موجود على الخادم"
                }
                linkSnap.getString("codeHash").orEmpty()
            }
            else -> ""
        }
        if (resolvedCodeHash.isBlank()) {
            return null to "أدخل رمز الدعوة أو افتح رابط الدعوة الصحيح"
        }

        val lookupSnapRes = runCatching {
            db().collection("inviteLookups").document(resolvedCodeHash).get(Source.SERVER).awaitTask()
        }
        lookupSnapRes.exceptionOrNull()?.let { err ->
            val msg = if (err.isPermissionDenied()) {
                "الدعوة غير متاحة حالياً (قد تكون منتهية الصلاحية أو ملغاة أو مستخدمة أو محظورة بعد محاولات خاطئة)"
            } else firestoreError(err)
            return null to msg
        }
        val snap = lookupSnapRes.getOrNull()
        if (snap == null || !snap.exists()) {
            return null to "الدعوة غير موجودة على الخادم"
        }

        val roleStr = snap.getString("role") ?: ROLE_STAFF_FALLBACK_UNUSED
        val role = runCatching { Role.valueOf(roleStr) }.getOrElse { return null to "بيانات دور الدعوة غير صالحة" }
        val type = runCatching { InviteType.valueOf(snap.getString("type").orEmpty()) }.getOrDefault(InviteType.STAFF)
        val status = runCatching { InviteStatus.valueOf(snap.getString("status").orEmpty()) }.getOrDefault(InviteStatus.PENDING)
        val rawWell = snap.getString("wellId").orEmpty()
        val wellId = if (rawWell == "*" || rawWell.isBlank()) null else rawWell
        val expiresAt = snap.getLong("expiresAtMs") ?: 0L
        val globalAttempts = (snap.getLong("failedAttempts") ?: 0L).toInt()
        val userAttempts = runCatching {
            db().collection("inviteLookups").document(resolvedCodeHash)
                .collection("attempts").document(user.uid).get(Source.SERVER).awaitTask()
                .getLong("count")?.toInt() ?: 0
        }.getOrDefault(0)
        val failedAttempts = maxOf(globalAttempts, userAttempts)
        val preview = ServerInvitePreview(
            inviteId = snap.getString("inviteId").orEmpty(),
            codeHash = resolvedCodeHash,
            workspaceId = snap.getString("workspaceId").orEmpty(),
            workspaceName = snap.getString("workspaceName").orEmpty(),
            orgId = snap.getString("orgId").orEmpty(),
            orgName = snap.getString("orgName").orEmpty(),
            wellId = wellId,
            wellName = snap.getString("wellName").orEmpty(),
            type = type,
            role = role,
            targetName = snap.getString("targetName").orEmpty(),
            status = status,
            expiresAt = expiresAt,
            failedAttempts = failedAttempts,
            createdBy = snap.getString("createdBy").orEmpty(),
            createdByName = snap.getString("createdByName").orEmpty(),
            createdByUid = snap.getString("createdByUid").orEmpty(),
            allowedWellIds = (snap.get("allowedWellIds") as? List<*>)?.mapNotNull { it as? String }?.filter { it.isNotBlank() && it != "*" } ?: listOfNotNull(wellId),
            allowedPermissions = (snap.get("allowedPermissions") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
            phoneHashes = (snap.get("phoneHashes") as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
            workspaceOwnerUid = snap.getString("workspaceOwnerUid").orEmpty()
        )
        return when {
            status == InviteStatus.ACCEPTED -> preview to "تم قبول هذه الدعوة مسبقاً ولا يمكن استخدامها مرة ثانية"
            status in setOf(InviteStatus.CANCELLED, InviteStatus.REJECTED, InviteStatus.EXPIRED) -> preview to "هذه الدعوة ${status.label()} ولا يمكن استخدامها"
            expiresAt <= nowMillis() -> preview to "انتهت صلاحية الدعوة"
            failedAttempts >= MAX_INVITE_PHONE_ATTEMPTS -> preview to "تم حظر الدعوة بعد $MAX_INVITE_PHONE_ATTEMPTS محاولات خاطئة"
            else -> preview to null
        }
    }

    /**
     * قبول الدعوة ذرياً عبر الخادم (مرة واحدة فقط)، مع مطابقة الهاتف وربط مساحة العمل وسحب بيانات المؤسسة والبئر تلقائياً.
     */
    suspend fun acceptInviteOnServer(
        tokenOrCodeRaw: String,
        phoneRaw: String
    ): Pair<RemoteAcceptedInviteResult?, String?> {
        if (!isAvailable) return null to "لم يتم إعداد Firebase بعد"
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return null to authErr
        val myEmail = user.email!!.trim().lowercase()

        val (preview, verifyErr) = verifyInviteOnServer(tokenOrCodeRaw)
        if (verifyErr != null || preview == null) {
            return null to (verifyErr ?: "تعذر التحقق من الدعوة")
        }

        val normalizedPhone = SecurityManager.normalizePhone(phoneRaw)
        val candidateHashes = InviteLinks.phoneHashes(normalizedPhone)
        if (candidateHashes.isEmpty() || candidateHashes.none { it in preview.phoneHashes }) {
            runCatching {
                val attemptRef = db().collection("inviteLookups").document(preview.codeHash)
                    .collection("attempts").document(user.uid)
                db().runTransaction { tx ->
                    val cur = tx.get(attemptRef)
                    val nextCount = ((cur.getLong("count") ?: 0L) + 1L).coerceAtMost(MAX_INVITE_PHONE_ATTEMPTS.toLong())
                    tx.set(
                        attemptRef,
                        mapOf(
                            "uid" to user.uid,
                            "count" to nextCount,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    null
                }.awaitTask()
            }
            return null to "رقم الهاتف لا يطابق رقم المدعو المسجل في الدعوة"
        }

        if (preview.role.name !in INVITABLE_APP_ROLES) {
            return null to "دور الدعوة غير صالح للتفعيل السحابي"
        }
        val cleanAllowedWells = normalizeAllowedWellIds(preview.allowedWellIds)
        if (cleanAllowedWells.isEmpty()) {
            return null to "الدعوة لا تحتوي على بئر مخصص صالح"
        }

        val ws = preview.workspaceId
        val lookupRef = db().collection("inviteLookups").document(preview.codeHash)
        val memberRef = db().collection("workspaces").document(ws).collection("members").document(myEmail)
        val wsInviteRef = db().collection("workspaces").document(ws).collection("invites").document(preview.inviteId)
        val userWsRef = db().collection("users").document(user.uid).collection("workspaces").document(ws)
        val cloudRole = if (preview.role == Role.MANAGER) "admin" else "member"
        val perms = if (preview.role == Role.MANAGER) ADMIN_PERMISSIONS else MEMBER_PERMISSIONS
        val atomicOwnerUid = preview.workspaceOwnerUid.trim()
        val initialWsName = preview.workspaceName.ifBlank { "منظومة المياه" }

        // لا نقبل الدعوة ولا ننشئ العضوية قبل التأكد من وجود بذور المؤسسة والبئر على الخادم.
        val orgDoc = runCatching {
            itemsRef(ws, "organizations").document(cloudDocId(preview.orgId)).get(Source.SERVER).awaitTask()
        }.getOrElse { return null to "تعذر تحميل المؤسسة من السحابة: ${firestoreError(it)}" }
        if (!orgDoc.exists()) return null to "لا يمكن قبول الدعوة: المؤسسة المرتبطة بها غير موجودة في السحابة"
        val orgRaw = orgDoc.getString("json")
            ?: return null to "بيانات المؤسسة غير مكتملة في السحابة؛ اطلب من المطوّر مزامنة المؤسسة"
        val orgSeed = runCatching { json.decodeFromString(Organization.serializer(), orgRaw) }.getOrElse {
            return null to "تعذر قراءة بيانات المؤسسة من السحابة"
        }
        if (orgSeed.id != preview.orgId) return null to "معرّف المؤسسة في السحابة لا يطابق الدعوة"

        val wellId = preview.wellId?.trim().orEmpty()
        if (wellId.isBlank() || wellId == "*") return null to "الدعوة لا تشير إلى بئر صالح"
        val wellDoc = runCatching {
            itemsRef(ws, "wells").document(cloudDocId(wellId)).get(Source.SERVER).awaitTask()
        }.getOrElse { return null to "تعذر تحميل البئر من السحابة: ${firestoreError(it)}" }
        if (!wellDoc.exists()) return null to "لا يمكن قبول الدعوة: البئر غير موجود في السحابة؛ اطلب إعادة مزامنة البئر"
        val wellRaw = wellDoc.getString("json")
            ?: return null to "بيانات البئر غير مكتملة في السحابة؛ اطلب من المطوّر مزامنة البئر"
        val wellSeed = runCatching { json.decodeFromString(Well.serializer(), wellRaw) }.getOrElse {
            return null to "تعذر قراءة بيانات البئر من السحابة"
        }
        if (wellSeed.id != wellId || wellSeed.orgId != preview.orgId) {
            return null to "البئر المحفوظ في السحابة لا يطابق المؤسسة المرتبطة بالدعوة"
        }

        val txErr = runCatching {
            db().runTransaction { tx ->
                // أعد فحص المؤسسة والبئر داخل المعاملة نفسها لمنع حذفهما بين التحقق والقبول.
                val orgInTransaction = tx.get(itemsRef(ws, "organizations").document(cloudDocId(preview.orgId)))
                val wellInTransaction = tx.get(itemsRef(ws, "wells").document(cloudDocId(wellId)))
                val snap = tx.get(lookupRef)
                if (!orgInTransaction.exists() || !wellInTransaction.exists()) {
                    throw IllegalStateException("تعذر قبول الدعوة لأن المؤسسة أو البئر لم يعد موجوداً في السحابة")
                }
                val transactionWellJson = wellInTransaction.getString("json").orEmpty()
                val transactionWell = runCatching {
                    json.decodeFromString(Well.serializer(), transactionWellJson)
                }.getOrNull()
                if (transactionWell == null || transactionWell.id != wellId || transactionWell.orgId != preview.orgId) {
                    throw IllegalStateException("بيانات البئر تغيرت أو لم تعد تطابق المؤسسة المرتبطة بالدعوة")
                }
                val status = snap.getString("status").orEmpty()
                val expiresAt = snap.getLong("expiresAtMs") ?: 0L
                val attempts = (snap.getLong("failedAttempts") ?: 0L).toInt()
                if (status != InviteStatus.PENDING.name) {
                    throw IllegalStateException("الدعوة لم تعد متاحة (الحالة: $status)")
                }
                if (expiresAt <= System.currentTimeMillis()) {
                    throw IllegalStateException("انتهت صلاحية الدعوة")
                }
                if (attempts >= MAX_INVITE_PHONE_ATTEMPTS) {
                    throw IllegalStateException("تم قفل الدعوة لتجاوز حد المحاولات الخاطئة")
                }
                val resolvedOwnerUid = snap.getString("workspaceOwnerUid").orEmpty().ifBlank { atomicOwnerUid }
                val resolvedWsName = snap.getString("workspaceName").orEmpty().ifBlank { initialWsName }
                tx.update(
                    lookupRef,
                    mapOf(
                        "status" to InviteStatus.ACCEPTED.name,
                        "usedAt" to FieldValue.serverTimestamp(),
                        "acceptedByUid" to user.uid,
                        "acceptedByEmail" to myEmail
                    )
                )
                tx.set(
                    memberRef,
                    mapOf(
                        "email" to myEmail,
                        "uid" to user.uid,
                        "role" to cloudRole,
                        "appRole" to preview.role.name,
                        "allowedWellIds" to cleanAllowedWells,
                        "permissions" to perms,
                        "addedBy" to preview.createdByUid,
                        "addedAt" to FieldValue.serverTimestamp(),
                        "joinedAt" to FieldValue.serverTimestamp(),
                        "inviteToken" to preview.codeHash
                    )
                )
                tx.update(
                    wsInviteRef,
                    mapOf(
                        "status" to InviteStatus.ACCEPTED.name,
                        "acceptedByUid" to user.uid
                    )
                )
                if (resolvedOwnerUid.isNotBlank()) {
                    tx.set(
                        userWsRef,
                        mapOf(
                            "workspaceId" to ws,
                            "name" to resolvedWsName,
                            "role" to cloudRole,
                            "ownerUid" to resolvedOwnerUid,
                            "email" to myEmail,
                            "joinedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                resolvedOwnerUid to resolvedWsName
            }.awaitTask()
        }.exceptionOrNull()

        if (txErr != null) {
            return null to (txErr.message?.takeIf { txErr is IllegalStateException } ?: firestoreError(txErr))
        }

        val wsSnap = runCatching { db().collection("workspaces").document(ws).get(Source.SERVER).awaitTask() }.getOrNull()
        val ownerUid = wsSnap?.getString("ownerUid").orEmpty().ifBlank { atomicOwnerUid }
        val wsName = wsSnap?.getString("name").orEmpty().ifBlank { initialWsName }
        if (atomicOwnerUid.isBlank() && ownerUid.isNotBlank()) {
            runCatching {
                userWsRef.set(
                    mapOf(
                        "workspaceId" to ws,
                        "name" to wsName,
                        "role" to cloudRole,
                        "ownerUid" to ownerUid,
                        "email" to myEmail,
                        "joinedAt" to FieldValue.serverTimestamp()
                    )
                ).awaitTask()
            }
        }

        val parsedInput = InviteLinks.parseInviteTokenFromInput(tokenOrCodeRaw)
        val now = nowMillis()
        val inv = Invitation(
            id = preview.inviteId,
            code = parsedInput.code.ifBlank { preview.inviteId },
            phone = normalizedPhone,
            role = preview.role,
            orgId = preview.orgId,
            wellId = preview.wellId,
            type = preview.type,
            status = InviteStatus.ACCEPTED,
            createdAt = now,
            expiresAt = preview.expiresAt,
            createdBy = preview.createdBy,
            createdByName = preview.createdByName,
            usedAt = now,
            targetName = preview.targetName,
            allowedPermissions = preview.allowedPermissions,
            workspaceId = ws,
            inviteLink = InviteLinks.buildInviteUrl(preview.inviteId),
            codeHash = preview.codeHash,
            acceptedByUid = user.uid,
            acceptedAt = now,
            failedAttempts = preview.failedAttempts
        )

        attachWorkspace(ws, workspaceName = wsName, notice = "تم قبول الدعوة والربط التلقائي بمساحة العمل: $ws")
        return RemoteAcceptedInviteResult(inv, orgSeed, wellSeed, user.uid, normalizedPhone) to null
    }

    /**
     * رفع مجموعة محددة بشكل متزامن مع المستدعي. لا ترجع الدالة نجاحاً قبل تأكيد
     * commit ثم قراءة المستندات من الخادم نفسه؛ وهذا يمنع نشر دعوة لبئر لم يصل بعد.
     */
    private suspend fun pushCollectionSubset(
        ws: String,
        collectionName: String,
        keys: List<String>
    ): String? {
        val col = byName[collectionName] ?: return "قسم البيانات غير معروف: $collectionName"
        val uid = auth().currentUser?.uid ?: return "انتهت جلسة Firebase؛ سجّل الدخول ثم أعد المحاولة"
        val state = repo.state.value
        val upserts = LinkedHashMap<String, CloudRecord>()
        keys.distinct().forEach { key ->
            val record = col.encodeRecord(state, key, json)
                ?: return "تعذر تجهيز سجل $key للرفع إلى السحابة"
            if (containsCredentialLeak(record.json)) return "تم إيقاف رفع سجل يحتوي على بيانات اعتماد غير مسموح بها"
            upserts[key] = record
        }
        if (upserts.isEmpty()) return "لا توجد بيانات محلية لرفعها في قسم $collectionName"

        return runCatching {
            val batch = db().batch()
            upserts.forEach { (key, record) ->
                val ref = itemsRef(ws, collectionName).document(cloudDocId(key))
                batch.set(
                    ref,
                    mapOf(
                        "key" to key,
                        "wellId" to record.wellId,
                        "ownerUid" to record.ownerUid,
                        "meta" to record.meta,
                        "json" to record.json,
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "updatedBy" to uid,
                        "deviceId" to runCatching { deviceId() }.getOrDefault("")
                    )
                )
            }
            batch.commit().awaitTask()
            upserts.forEach { (key, expected) ->
                val serverDoc = itemsRef(ws, collectionName)
                    .document(cloudDocId(key)).get(Source.SERVER).awaitTask()
                check(serverDoc.exists()) { "لم يؤكد الخادم حفظ السجل $key" }
                check(serverDoc.getString("key") == key && serverDoc.getString("json") == expected.json) {
                    "بيانات السجل $key لم تتطابق مع البيانات المرفوعة"
                }
            }
            null
        }.getOrElse { firestoreError(it) }
    }

    suspend fun joinWorkspace(idRaw: String): String? = guardAvailable {
        val (user, authErr) = refreshVerifiedUser()
        if (user == null) return@guardAvailable authErr
        val myEmail = user.email!!.trim().lowercase()
        val ws = sanitizeWorkspaceId(idRaw)
        if (ws.isEmpty()) return@guardAvailable "أدخل معرّف مساحة العمل أولاً"
        if (!isValidWorkspaceId(ws)) return@guardAvailable "معرّف مساحة العمل غير صالح (مثال: WS-AB12CD34EF56)"

        val wsRef = db().collection("workspaces").document(ws)
        val memberRef = wsRef.collection("members").document(myEmail)
        val userWsRef = db().collection("users").document(user.uid).collection("workspaces").document(ws)

        val wsSnapRes = runCatching { wsRef.get().awaitTask() }
        val memberSnapRes = runCatching { memberRef.get().awaitTask() }

        wsSnapRes.exceptionOrNull()?.let { err ->
            return@guardAvailable when {
                err.isPermissionDenied() -> {
                    val mSnap = memberSnapRes.getOrNull()
                    if (mSnap != null && mSnap.exists()) {
                        "تعذر قراءة بيانات مساحة العمل من الخادم — تحقق من نشر قواعد Firestore"
                    } else {
                        "مساحة العمل غير موجودة أو أن بريدك غير مضاف إليها — اطلب من مديرها إضافة بريدك أولاً"
                    }
                }
                else -> firestoreError(err)
            }
        }
        val wsSnap = wsSnapRes.getOrNull()
        if (wsSnap == null || !wsSnap.exists()) return@guardAvailable "مساحة العمل غير موجودة"

        val ownerUid = wsSnap.getString("ownerUid").orEmpty()
        val wsName = wsSnap.getString("name").orEmpty().ifBlank { "منظومة المياه" }
        val isOwner = ownerUid == user.uid
        val memberSnap = memberSnapRes.getOrNull()
        val isInvitedMember = memberSnap != null && memberSnap.exists()
        if (!isOwner && !isInvitedMember) {
            return@guardAvailable "بريدك غير مضاف إلى هذه المساحة — اطلب من مديرها إضافته"
        }

        val role = when {
            isOwner -> "owner"
            else -> memberSnap!!.getString("role")?.takeIf { it in setOf("admin", "member", "owner") } ?: "member"
        }

        val batch = db().batch()
        if (isOwner && (memberSnap == null || !memberSnap.exists())) {
            batch.set(
                memberRef,
                mapOf(
                    "email" to myEmail,
                    "uid" to user.uid,
                    "role" to "owner",
                    "appRole" to "OWNER",
                    "allowedWellIds" to listOf("*"),
                    "permissions" to OWNER_PERMISSIONS,
                    "addedBy" to user.uid,
                    "addedAt" to FieldValue.serverTimestamp(),
                    "joinedAt" to FieldValue.serverTimestamp()
                )
            )
        } else if (isInvitedMember && memberSnap.getString("uid") != user.uid) {
            batch.update(
                memberRef,
                mapOf(
                    "uid" to user.uid,
                    "joinedAt" to FieldValue.serverTimestamp()
                )
            )
        }
        batch.set(
            userWsRef,
            mapOf(
                "workspaceId" to ws,
                "name" to wsName,
                "role" to role,
                "ownerUid" to ownerUid,
                "email" to myEmail,
                "joinedAt" to FieldValue.serverTimestamp()
            )
        )
        runCatching { batch.commit().awaitTask() }
            .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }

        attachWorkspace(ws, workspaceName = wsName, notice = "تم الانضمام إلى مساحة العمل بنجاح: $ws")
        null
    }

    suspend fun addMember(
        emailRaw: String,
        admin: Boolean,
        appRoleRaw: String = "TREASURER",
        allowedWellIdsRaw: List<String> = emptyList()
    ): String? = guardAvailable {
        val ws = workspaceId ?: return@guardAvailable "لا توجد مساحة عمل مربوطة"
        val user = auth().currentUser ?: return@guardAvailable "سجّل الدخول أولاً"
        val email = SecurityManager.sanitizeLoginId(emailRaw).lowercase()
        if (!EMAIL.matches(email)) return@guardAvailable "بريد إلكتروني غير صالح"
        if (email == user.email?.trim()?.lowercase()) return@guardAvailable "لا يمكنك تعديل صلاحياتك كعضو من هنا"
        val appRole = appRoleRaw.trim().uppercase().takeIf { it in INVITABLE_APP_ROLES }
            ?: return@guardAvailable "الدور التشغيلي المحدد غير صالح"
        val callerIsOwner = _status.value.isOwner || currentAppRole == "OWNER"
        if (!callerIsOwner && (admin || appRole == "MANAGER")) {
            return@guardAvailable "مالك المساحة فقط يملك صلاحية تعيين مدير أو مشرف"
        }
        val allowedWells = normalizeAllowedWellIds(allowedWellIdsRaw)
        if (allowedWells.isEmpty()) {
            return@guardAvailable "يجب تخصيص بئر صالح واحد على الأقل للعضو"
        }
        if (!callerIsOwner && !fullWellAccess && allowedWells.any { it !in currentAllowedWells }) {
            return@guardAvailable "لا يمكنك منح صلاحية على بئر خارج نطاق آبارك المصرّح بها"
        }
        val role = if (admin && callerIsOwner) "admin" else "member"
        val perms = if (role == "admin") ADMIN_PERMISSIONS else MEMBER_PERMISSIONS
        val memberRef = db().collection("workspaces").document(ws).collection("members").document(email)
        val existing = runCatching { memberRef.get().awaitTask() }.getOrNull()
        if (existing != null && existing.exists()) {
            if (existing.getString("role") == "owner") return@guardAvailable "لا يمكن تعديل دور مالك المساحة"
            val updateData = mapOf(
                "role" to role,
                "appRole" to appRole,
                "allowedWellIds" to allowedWells,
                "permissions" to perms,
                "addedBy" to user.uid,
                "addedAt" to FieldValue.serverTimestamp()
            )
            runCatching { memberRef.update(updateData).awaitTask() }
                .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }
        } else {
            val createData = mapOf(
                "email" to email,
                "role" to role,
                "appRole" to appRole,
                "allowedWellIds" to allowedWells,
                "permissions" to perms,
                "addedBy" to user.uid,
                "addedAt" to FieldValue.serverTimestamp()
            )
            runCatching { memberRef.set(createData).awaitTask() }
                .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }
        }
        null
    }

    suspend fun removeMember(emailRaw: String): String? = guardAvailable {
        val ws = workspaceId ?: return@guardAvailable "لا توجد مساحة عمل مربوطة"
        val email = SecurityManager.sanitizeLoginId(emailRaw).lowercase()
        val memberRef = db().collection("workspaces").document(ws).collection("members").document(email)
        val existing = runCatching { memberRef.get().awaitTask() }.getOrNull()
        if (existing?.getString("role") == "owner") return@guardAvailable "لا يمكن إزالة مالك مساحة العمل"
        runCatching { memberRef.delete().awaitTask() }
            .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }
        null
    }

    /** حجز رقم متسلسل فريد ذرياً على خادم Firestore (`sequences`) لمنع أي تعارض بين الأجهزة المتصلة. */
    suspend fun allocateCloudSequence(wellId: String, kind: String): Long? {
        if (!isAvailable) return null
        val ws = workspaceId ?: return null
        val uid = auth().currentUser?.uid ?: return null
        val cleanWell = wellId.trim()
        if (cleanWell.isEmpty() || cleanWell == "*") return null
        val cleanKind = kind.trim().ifBlank { "SEQ" }
        val seqRef = db().collection("workspaces").document(ws)
            .collection("sequences").document(cloudDocId("$cleanWell|$cleanKind"))
        return runCatching {
            db().runTransaction { tx ->
                val snap = tx.get(seqRef)
                val next = (snap.getLong("value") ?: 0L) + 1L
                tx.set(
                    seqRef,
                    mapOf(
                        "wellId" to cleanWell,
                        "value" to next,
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "updatedBy" to uid
                    )
                )
                next
            }.awaitTask()
        }.getOrNull()
    }

    private suspend fun attachWorkspace(
        ws: String,
        workspaceName: String? = null,
        notice: String? = null,
        ownerUid: String? = null
    ) {
        runOnWorker {
            workspaceId = ws
            if (!ownerUid.isNullOrBlank()) {
                currentWorkspaceOwnerUid = ownerUid
                currentAppRole = "OWNER"
                currentAllowedWells = listOf("*")
                fullWellAccess = true
            }
            prefs.edit().putString(KEY_WORKSPACE, ws).commit()
        }
        repo.applyRemote { it.copy(isRemoteSyncConfigured = true) }
        worker.execute {
            _status.update {
                it.copy(
                    workspaceId = ws,
                    workspaceName = workspaceName ?: it.workspaceName,
                    isOwner = if (!ownerUid.isNullOrBlank()) true else it.isOwner,
                    isAdmin = if (!ownerUid.isNullOrBlank()) true else it.isAdmin,
                    appRole = if (!ownerUid.isNullOrBlank()) "OWNER" else it.appRole,
                    allowedWellIds = if (!ownerUid.isNullOrBlank()) listOf("*") else it.allowedWellIds,
                    error = null,
                    notice = notice
                )
            }
            refreshAuthPhase()
        }
    }

    /* ------------------------------ حالة الاتصال ------------------------------ */

    private fun refreshAuthPhase() {
        val user = auth().currentUser
        val ws = workspaceId
        when {
            user == null -> {
                stopListening()
                _status.update { CloudSyncStatus(phase = CloudPhase.SIGNED_OUT, projectId = configuredProjectId, pendingLocalChanges = dirty.size) }
            }
            !user.isEmailVerified -> {
                stopListening()
                _status.update { it.copy(phase = CloudPhase.NEEDS_VERIFICATION, projectId = configuredProjectId, email = user.email, workspaceId = ws) }
            }
            ws == null -> {
                stopListening()
                _status.update { it.copy(phase = CloudPhase.NO_WORKSPACE, projectId = configuredProjectId, email = user.email, workspaceId = null, error = null, notice = null) }
            }
            !running -> startListening(ws, user.uid, user.email.orEmpty().lowercase())
        }
    }

    private fun startListening(ws: String, uid: String, email: String) {
        stopListening()
        running = true
        currentUid = uid
        initialized.clear()
        activeListenerCollections.clear()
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
            val ownerUid = doc.getString("ownerUid").orEmpty()
            currentWorkspaceOwnerUid = ownerUid
            val owner = ownerUid == uid
            if (owner) {
                currentAppRole = "OWNER"
                currentAllowedWells = listOf("*")
                fullWellAccess = true
                _status.update {
                    it.copy(
                        workspaceName = doc.getString("name"),
                        isOwner = true,
                        isAdmin = true,
                        appRole = "OWNER",
                        allowedWellIds = listOf("*")
                    )
                }
                listenMembers(ws)
                attachCollectionListeners(ws, uid, listOf("*"), fullAccess = true)
            } else {
                db().collection("workspaces").document(ws).collection("members").document(email).get()
                    .addOnCompleteListener(worker) { m ->
                        if (!running || workspaceId != ws) return@addOnCompleteListener
                        val mDoc = if (m.isSuccessful) m.result else null
                        if (mDoc == null || !mDoc.exists()) {
                            fail("عضويتك غير موجودة في مساحة العمل أو تم سحبها")
                            return@addOnCompleteListener
                        }
                        if (mDoc.getString("uid") != uid) {
                            fail("عضويتك غير مربوطة بمعرّف المستخدم الموثق — أعد الانضمام إلى مساحة العمل")
                            return@addOnCompleteListener
                        }
                        val role = mDoc.getString("role") ?: "member"
                        val admin = role in setOf("owner", "admin")
                        val resolvedAppRole = mDoc.getString("appRole")?.uppercase()?.takeIf { it in INVITABLE_APP_ROLES }
                            ?: if (admin) "MANAGER" else "NONE"
                        if (resolvedAppRole == "NONE") {
                            fail("دورك الوظيفي في مساحة العمل غير معرّف — اطلب من المالك تعيين دور صالح")
                            return@addOnCompleteListener
                        }
                        val rawWells = (mDoc.get("allowedWellIds") as? List<*>)
                            ?.mapNotNull { it as? String }
                            ?: emptyList()
                        val normalizedWells = normalizeAllowedWellIds(rawWells)
                        if (normalizedWells.isEmpty()) {
                            fail("لا توجد آبار مخصصة لعضويتك — اطلب من المالك أو المدير تحديد البئر")
                            return@addOnCompleteListener
                        }
                        currentAppRole = resolvedAppRole
                        currentAllowedWells = normalizedWells
                        fullWellAccess = false
                        _status.update {
                            it.copy(
                                workspaceName = doc.getString("name"),
                                isOwner = false,
                                isAdmin = admin,
                                appRole = resolvedAppRole,
                                allowedWellIds = normalizedWells
                            )
                        }
                        if (admin) listenMembers(ws)
                        attachCollectionListeners(ws, uid, normalizedWells, fullAccess = false)
                    }
            }
        }
    }

    private fun attachCollectionListeners(ws: String, uid: String, allowedWells: List<String>, fullAccess: Boolean) {
        if (!running || workspaceId != ws) return
        val filterWells = allowedWells.filter { it != "*" }.take(10).distinct()
        activeListenerCollections.clear()
        cloudCollections.forEach { col ->
            if (!roleCanReadCollection(currentAppRole, col.name)) return@forEach
            val query: Query = when {
                fullAccess -> itemsRef(ws, col.name)
                col.name == "organizations" -> itemsRef(ws, col.name)
                currentAppRole == "BENEFICIARY" && col.name == "wells" ->
                    itemsRef(ws, col.name).whereIn("wellId", filterWells)
                currentAppRole == "BENEFICIARY" ->
                    itemsRef(ws, col.name).whereEqualTo("ownerUid", uid)
                col.name == "users" && currentAppRole in setOf("MANAGER", "TREASURER", "AUDITOR") ->
                    itemsRef(ws, col.name)
                else ->
                    itemsRef(ws, col.name).whereIn("wellId", filterWells)
            }
            activeListenerCollections += col.name
            listeners += query.addSnapshotListener(worker, MetadataChanges.INCLUDE) { snap, err ->
                if (!running || workspaceId != ws) return@addSnapshotListener
                if (err != null) {
                    fail(if (err.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) "لا تملك صلاحية الوصول لبيانات هذه البئر (${col.name})" else firestoreError(err))
                    return@addSnapshotListener
                }
                if (snap != null) onSnapshot(ws, col, snap)
            }
        }
        updateOnlineStatusIfReady()
    }

    private fun listenMembers(ws: String) {
        membersListener?.remove()
        membersListener = db().collection("workspaces").document(ws).collection("members")
            .addSnapshotListener(worker) { snap, _ ->
                val members = snap?.documents.orEmpty().map { doc ->
                    val rawWells = (doc.get("allowedWellIds") as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                    val mRole = doc.getString("role") ?: "member"
                    CloudMember(
                        email = doc.id,
                        role = mRole,
                        appRole = doc.getString("appRole")?.uppercase()?.takeIf { it in VALID_CLOUD_ROLES }
                            ?: if (mRole == "owner") "OWNER" else if (mRole == "admin") "MANAGER" else "NONE",
                        allowedWellIds = if (mRole == "owner") listOf("*") else normalizeAllowedWellIds(rawWells)
                    )
                }.sortedBy { it.email }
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
        activeListenerCollections.clear()
        pendingUpserts.clear()
        pendingRemovals.clear()
        flushFuture?.cancel(false)
        flushFuture = null
        retryFuture?.cancel(false)
        retryFuture = null
    }

    private fun fail(message: String) {
        stopListening()
        _status.update { it.copy(phase = CloudPhase.ERROR, error = message, lastErrorDetail = message) }
    }

    /* ------------------------------ السحب من السحابة ------------------------------ */

    private fun onSnapshot(ws: String, col: CloudCollection<*>, snap: QuerySnapshot) {
        if (snap.documentChanges.isNotEmpty()) {
            flushFailures = 0
        }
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
            updateOnlineStatusIfReady()
        }
        scheduleFlush()
    }

    private fun updateOnlineStatusIfReady() {
        val failedCount = repo.state.value.syncQueue.count { it.status == SyncItemStatus.FAILED }
        val fullySynced = running && activeListenerCollections.isNotEmpty() &&
            initialized.containsAll(activeListenerCollections) &&
            inFlightBatches == 0 && dirty.isEmpty() && !lastPushFailed && failedCount == 0
        if (fullySynced) {
            _status.update {
                it.copy(
                    phase = CloudPhase.ONLINE,
                    error = null,
                    lastErrorDetail = null,
                    retryAttempt = 0,
                    lastSyncAt = nowMillis(),
                    pendingLocalChanges = 0,
                    failedLocalChanges = 0
                )
            }
        }
    }

    private fun isRecordAllowedToPush(collection: String, record: CloudRecord, key: String = ""): Boolean {
        if (!roleCanWriteCollection(currentAppRole, collection)) return false
        if (!fullWellAccess) {
            if (record.wellId == "*") {
                if (collection !in WORKSPACE_LEVEL_ALLOWED_COLLECTIONS || currentAppRole !in setOf("MANAGER", "TREASURER")) {
                    return false
                }
            } else if (record.wellId !in currentAllowedWells) {
                return false
            }
        }
        if (currentAppRole == "BENEFICIARY") {
            if (record.wellId == "*") return false
            if (collection == "counters" && key.isNotEmpty() && !key.startsWith("waterReq:")) return false
        }
        return true
    }

    /** أول لقطة من الخادم: دفع السجلات المحلية غير الموجودة سحابياً والتعديلات المحلية المعلّقة. */
    private fun reconcile(ws: String, col: CloudCollection<*>, snap: QuerySnapshot) {
        val state = repo.state.value
        val remoteKeys = snap.documents.mapNotNullTo(HashSet()) { it.getString("key") }
        val localKeys = col.keys(state)
        val upserts = LinkedHashMap<String, CloudRecord>()
        localKeys.forEach { key ->
            val rec = col.encodeRecord(state, key, json) ?: return@forEach
            val isDirty = tag(col.name, key) in dirty
            if ((key !in remoteKeys || isDirty) && isRecordAllowedToPush(col.name, rec, key)) {
                upserts[key] = rec
            } else if (isDirty && !isRecordAllowedToPush(col.name, rec, key)) {
                dirty -= tag(col.name, key)
            }
        }
        val deletes = if (col.allowDelete && col.name !in PROTECTED_NO_DELETE_COLLECTIONS && roleCanWriteCollection(currentAppRole, col.name)) {
            dirty.asSequence()
                .filter { it.startsWith(col.name + SEP) }
                .map { it.substringAfter(SEP) }
                .filter { it !in localKeys && it in remoteKeys }
                .toList()
        } else emptyList()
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
            updateOnlineStatusIfReady()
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
            updateOnlineStatusIfReady()
        }
    }

    private fun applyAll(state: AppState, ups: Map<String, Map<String, String>>, rems: Map<String, Set<String>>): AppState =
        cloudCollections.fold(state) { acc, col ->
            col.applyRemote(acc, ups[col.name].orEmpty(), rems[col.name].orEmpty(), json)
        }

    /* ------------------------------ الدفع إلى السحابة ------------------------------ */

    private fun onLocalCommit(prev: AppState, next: AppState) {
        val ws = workspaceId ?: return
        val rawDeltas = cloudCollections.mapNotNull { it.changes(prev, next, json) }
        if (rawDeltas.isEmpty()) return
        val filteredDeltas = rawDeltas.mapNotNull { d ->
            val allowedUpserts = d.upserts.filter { (k, rec) -> isRecordAllowedToPush(d.name, rec, k) }
            val canDelete = byName[d.name]?.allowDelete == true &&
                d.name !in PROTECTED_NO_DELETE_COLLECTIONS &&
                roleCanWriteCollection(currentAppRole, d.name)
            val allowedDeletes = if (canDelete) d.deletes else emptyList()
            if (allowedUpserts.isEmpty() && allowedDeletes.isEmpty()) null
            else CollectionDelta(d.name, allowedUpserts, allowedDeletes)
        }
        if (filteredDeltas.isEmpty()) return
        filteredDeltas.forEach { d ->
            d.upserts.keys.forEach { dirty += tag(d.name, it) }
            d.deletes.forEach { dirty += tag(d.name, it) }
        }
        persistDirty()
        syncRoomOutboxForDeltas(filteredDeltas)
        if (running && auth().currentUser != null) push(ws, filteredDeltas)
    }

    private fun syncRoomOutboxForDeltas(deltas: List<CollectionDelta>) {
        val now = nowMillis()
        val dev = runCatching { deviceId() }.getOrDefault("")
        repo.applyRemote { st ->
            var items = st.syncQueue
            deltas.forEach { d ->
                val keys = d.upserts.keys + d.deletes
                keys.forEach { key ->
                    val wellId = d.upserts[key]?.wellId?.takeIf { it != "*" }
                    val existingIdx = items.indexOfFirst {
                        it.entityId == key && it.status != SyncItemStatus.SYNCED
                    }
                    if (existingIdx >= 0) {
                        val existing = items[existingIdx]
                        if (existing.status == SyncItemStatus.LOCAL_SAVED) {
                            val updated = existing.copy(
                                status = SyncItemStatus.PENDING_SYNC,
                                collectionName = d.name,
                                updatedAt = now
                            )
                            items = items.mapIndexed { idx, it -> if (idx == existingIdx) updated else it }
                        }
                    } else {
                        items = items + SyncQueueItem(
                            id = "SQ-" + UUID.randomUUID().toString().take(8).uppercase(),
                            entityType = d.name,
                            entityId = key,
                            action = if (key in d.upserts) "UPSERT" else "DELETE",
                            wellId = wellId,
                            createdAt = now,
                            status = SyncItemStatus.PENDING_SYNC,
                            deviceId = dev,
                            transactionKey = "outbox:${d.name}:$key",
                            collectionName = d.name,
                            updatedAt = now
                        )
                    }
                }
            }
            if (items == st.syncQueue) st else st.copy(syncQueue = items)
        }
        updateOutboxCounters()
    }

    private fun containsCredentialLeak(rawJson: String): Boolean =
        Regex("\"passwordHash\"\\s*:\\s*\"[^\"]+\"").containsMatchIn(rawJson) ||
            Regex("\"sessionId\"\\s*:\\s*\"[^\"]+\"").containsMatchIn(rawJson) ||
            Regex("\"isDeveloper\"\\s*:\\s*true").containsMatchIn(rawJson)

    private fun pushAllDirtyOrQueued(ws: String) {
        if (dirty.isEmpty()) return
        val state = repo.state.value
        val byCollection = HashMap<String, MutableList<String>>()
        dirty.forEach { t ->
            val colName = t.substringBefore(SEP)
            val key = t.substringAfter(SEP)
            if (colName.isNotBlank() && key.isNotBlank()) {
                byCollection.getOrPut(colName) { mutableListOf() } += key
            }
        }
        val deltas = cloudCollections.mapNotNull { col ->
            val keys = byCollection[col.name] ?: return@mapNotNull null
            val upserts = LinkedHashMap<String, CloudRecord>()
            val deletes = mutableListOf<String>()
            keys.forEach { k ->
                val rec = col.encodeRecord(state, k, json)
                if (rec != null && isRecordAllowedToPush(col.name, rec, k)) {
                    upserts[k] = rec
                } else if (col.allowDelete && col.name !in PROTECTED_NO_DELETE_COLLECTIONS && roleCanWriteCollection(currentAppRole, col.name) && col.keys(state).none { it == k }) {
                    deletes += k
                }
            }
            if (upserts.isEmpty() && deletes.isEmpty()) null else CollectionDelta(col.name, upserts, deletes)
        }
        if (deltas.isNotEmpty()) push(ws, deltas)
    }

    private fun push(ws: String, deltas: List<CollectionDelta>) {
        val uid = auth().currentUser?.uid ?: return
        val device = runCatching { deviceId() }.getOrDefault("")
        data class Op(val collection: String, val key: String, val record: CloudRecord?)
        val orderMap = cloudCollections.withIndex().associate { it.value.name to it.index }
        val orderedDeltas = deltas.sortedBy { orderMap[it.name] ?: Int.MAX_VALUE }
        val ops = orderedDeltas.flatMap { d ->
            val canDelete = byName[d.name]?.allowDelete == true && d.name !in PROTECTED_NO_DELETE_COLLECTIONS
            d.upserts.mapNotNull { (k, rec) ->
                if (!isRecordAllowedToPush(d.name, rec, k) || containsCredentialLeak(rec.json)) null
                else Op(d.name, k, rec)
            } + if (canDelete && roleCanWriteCollection(currentAppRole, d.name)) d.deletes.map { Op(d.name, it, null) } else emptyList()
        }
        if (ops.isEmpty()) return
        ops.chunked(BATCH_LIMIT).forEach { chunk ->
            val batch = db().batch()
            chunk.forEach { op ->
                val ref = itemsRef(ws, op.collection).document(cloudDocId(op.key))
                val rec = op.record
                if (rec == null) batch.delete(ref)
                else {
                    val effectiveOwnerUid = rec.ownerUid.ifBlank {
                        if (currentAppRole == "BENEFICIARY" && op.collection in setOf("waterRequests", "deviceChangeRequests", "notifications", "counters")) uid else ""
                    }
                    batch.set(
                        ref,
                        mapOf(
                            "key" to op.key,
                            "wellId" to rec.wellId,
                            "ownerUid" to effectiveOwnerUid,
                            "meta" to rec.meta,
                            "json" to rec.json,
                            "updatedAt" to FieldValue.serverTimestamp(),
                            "updatedBy" to uid,
                            "deviceId" to device
                        )
                    )
                }
            }
            inFlightBatches++
            _status.update { it.copy(pendingBatches = inFlightBatches) }
            batch.commit().addOnCompleteListener(worker) { task ->
                inFlightBatches--
                if (task.isSuccessful) {
                    val committedKeys = chunk.mapTo(HashSet()) { it.key }
                    chunk.forEach { dirty -= tag(it.collection, it.key) }
                    lastPushFailed = false
                    retryAttempts = 0
                    persistDirty()
                    markOutboxKeysSynced(committedKeys)
                    _status.update {
                        it.copy(
                            pendingBatches = inFlightBatches,
                            lastSyncAt = nowMillis(),
                            error = null,
                            lastErrorDetail = null,
                            retryAttempt = 0
                        )
                    }
                    markQueueSyncedIfIdle()
                    updateOnlineStatusIfReady()
                } else {
                    val err = task.exception
                    val msg = err?.let(::firestoreError) ?: "تعذر رفع التعديلات إلى السحابة"
                    lastPushFailed = true
                    retryAttempts++
                    val failedKeys = chunk.mapTo(HashSet()) { it.key }
                    markOutboxKeysFailed(failedKeys, msg)
                    updateOutboxCounters()
                    _status.update {
                        it.copy(
                            pendingBatches = inFlightBatches,
                            phase = if (running) CloudPhase.ERROR else it.phase,
                            error = msg,
                            lastErrorDetail = err?.localizedMessage ?: msg,
                            retryAttempt = retryAttempts
                        )
                    }
                    scheduleOutboxRetry(ws)
                }
            }
        }
    }

    private fun scheduleOutboxRetry(ws: String) {
        if (!running || dirty.isEmpty()) return
        if (retryFuture?.isDone == false) return
        val delayMs = RETRY_DELAY_MS * min(retryAttempts.coerceAtLeast(1), 6)
        retryFuture = worker.schedule({
            if (running && workspaceId == ws && auth().currentUser != null && dirty.isNotEmpty()) {
                pushAllDirtyOrQueued(ws)
            }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun markOutboxKeysSynced(keys: Set<String>) {
        if (keys.isEmpty()) return
        val now = nowMillis()
        repo.applyRemote { st ->
            val updated = st.syncQueue.map { item ->
                if (item.entityId in keys && item.status != SyncItemStatus.SYNCED) {
                    item.copy(status = SyncItemStatus.SYNCED, lastError = "", updatedAt = now)
                } else item
            }
            if (updated == st.syncQueue) st else st.copy(syncQueue = updated)
        }
        updateOutboxCounters()
    }

    private fun markOutboxKeysFailed(keys: Set<String>, errMsg: String) {
        if (keys.isEmpty()) return
        val now = nowMillis()
        repo.applyRemote { st ->
            val updated = st.syncQueue.map { item ->
                if (item.entityId in keys && item.status != SyncItemStatus.SYNCED) {
                    item.copy(
                        status = SyncItemStatus.FAILED,
                        attempts = item.attempts + 1,
                        lastError = errMsg,
                        updatedAt = now
                    )
                } else item
            }
            if (updated == st.syncQueue) st else st.copy(syncQueue = updated)
        }
    }

    /** عند تأكيد الخادم لكل التعديلات المحلية تُعلَّم عناصر قائمة المزامنة كمتزامنة. */
    private fun markQueueSyncedIfIdle() {
        if (inFlightBatches > 0 || dirty.isNotEmpty() || activeListenerCollections.isEmpty() || !initialized.containsAll(activeListenerCollections) || lastPushFailed) return
        if (repo.state.value.syncQueue.none { it.status != SyncItemStatus.SYNCED }) return
        val now = nowMillis()
        repo.applyRemote { st ->
            st.copy(syncQueue = st.syncQueue.map {
                if (it.status != SyncItemStatus.SYNCED) it.copy(status = SyncItemStatus.SYNCED, lastError = "", updatedAt = now) else it
            })
        }
        updateOutboxCounters()
    }

    private fun updateOutboxCounters() {
        val failedCount = repo.state.value.syncQueue.count { it.status == SyncItemStatus.FAILED }
        _status.update {
            it.copy(
                workspaceId = workspaceId,
                pendingLocalChanges = dirty.size,
                failedLocalChanges = failedCount
            )
        }
    }

    /** حفظ فوري لصندوق الصادر على القرص عبر commit() داخل خيط العامل لمنع فقدان التعديلات عند إغلاق التطبيق. */
    private fun persistDirty() {
        prefs.edit().putStringSet(KEY_DIRTY, HashSet(dirty)).commit()
        updateOutboxCounters()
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

    private fun authError(t: Throwable): String = mapAuthError(t)

    private fun firestoreError(t: Throwable): String = mapFirestoreError(t)

    private fun Throwable.isPermissionDenied() =
        this is FirebaseFirestoreException && code == FirebaseFirestoreException.Code.PERMISSION_DENIED

    private fun tag(collection: String, key: String) = collection + SEP + key

    companion object {
        private const val PREFS = "cloud_sync_state"
        private const val KEY_WORKSPACE = "workspace_id"
        private const val KEY_DIRTY = "dirty_keys"
        private const val SEP = "\u001F"
        private const val BATCH_LIMIT = 400
        private const val FLUSH_DELAY_MS = 400L
        private const val RETRY_DELAY_MS = 3_000L
        private const val MAX_FLUSH_RETRIES = 5
        private const val MAX_INVITE_PHONE_ATTEMPTS = 5
        private const val ROLE_STAFF_FALLBACK_UNUSED = "ACCOUNTANT"
        private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
        private val WS_REGEX = Regex("^WS-[A-Z0-9]{6,32}$")
        private val OWNER_PERMISSIONS = listOf("OWNER_ALL", "MANAGE_MEMBERS", "SYNC_READ", "SYNC_WRITE")
        private val ADMIN_PERMISSIONS = listOf("MANAGE_MEMBERS", "SYNC_READ", "SYNC_WRITE")
        private val MEMBER_PERMISSIONS = listOf("SYNC_READ", "SYNC_WRITE")

        val INVITABLE_APP_ROLES = setOf(
            "MANAGER", "ACCOUNTANT", "TREASURER", "OPERATOR",
            "DISTRIBUTOR", "AUDITOR", "STOREKEEPER", "BENEFICIARY"
        )
        val VALID_CLOUD_ROLES = INVITABLE_APP_ROLES + "OWNER"

        fun normalizeAllowedWellIds(raw: List<String>): List<String> =
            raw.map { it.trim() }.filter { it.isNotEmpty() && it != "*" }.distinct().take(9)

        private val WORKSPACE_LEVEL_ALLOWED_COLLECTIONS = setOf(
            "users", "trustedDevices"
        )

        private val PROTECTED_NO_DELETE_COLLECTIONS = setOf(
            "vouchers", "payments", "deposits", "expenses", "purchases",
            "invoices", "statements", "supplyOrders",
            "pettyCashFunds", "pettyCashRequests", "pettyCashMovements",
            "accountingEntries", "shifts",
            "pumpingSessions", "deliveries", "meterReadings", "operationReports",
            "waterRequests", "audit", "auditNotes", "auditReports",
            "executedTransactions", "counters", "deviceChangeRequests", "notifications",
            "organizations", "wells", "users", "memberships", "invitations", "trustedDevices",
            "beneficiaries", "beneficiaryRegistrations", "suppliers", "inventoryItems",
            "stockMovements", "maintenanceRecords", "equipmentStatuses"
        )

        /** مصفوفة القراءة لكل دور تشغيلي (تطابق firestore.rules). */
        fun roleCanReadCollection(appRole: String, collection: String): Boolean {
            if (appRole == "OWNER") return true
            if (appRole == "NONE" || appRole == "DEVELOPER") return false
            if (collection in setOf("organizations", "wells")) return true
            if (appRole == "BENEFICIARY") {
                return collection in setOf(
                    "organizations", "wells", "users", "memberships",
                    "beneficiaries", "waterRequests", "deviceChangeRequests",
                    "vouchers", "payments", "deliveries", "notifications"
                )
            }
            if (appRole == "AUDITOR") return true
            if (appRole in setOf("MANAGER", "ACCOUNTANT", "TREASURER")) return true
            return when (appRole) {
                "OPERATOR" -> collection in setOf(
                    "vouchers", "pumpingSessions", "meterReadings",
                    "maintenanceRecords", "equipmentStatuses", "operationReports",
                    "pettyCashRequests", "pettyCashMovements", "notifications",
                    "audit", "executedTransactions", "counters", "deviceChangeRequests"
                )
                "DISTRIBUTOR" -> collection in setOf(
                    "vouchers", "deliveries", "beneficiaries", "notifications",
                    "audit", "executedTransactions", "counters", "deviceChangeRequests"
                )
                "STOREKEEPER" -> collection in setOf(
                    "suppliers", "inventoryItems", "purchases", "stockMovements",
                    "vouchers", "notifications", "audit", "executedTransactions",
                    "counters", "deviceChangeRequests"
                )
                else -> false
            }
        }

        /** مصفوفة صلاحيات المزامنة على مستوى المجموعة لكل دور تشغيلي (تطابق firestore.rules حرفياً). */
        fun roleCanWriteCollection(appRole: String, collection: String): Boolean {
            if (appRole == "OWNER") return true
            if (appRole == "NONE" || appRole == "DEVELOPER" || appRole == "ALL") return false
            val operationalWriter = appRole in setOf(
                "MANAGER", "ACCOUNTANT", "TREASURER", "OPERATOR", "DISTRIBUTOR", "STOREKEEPER"
            )
            val staffOrAuditor = operationalWriter || appRole == "AUDITOR"
            if (collection == "audit") return staffOrAuditor
            if (collection == "executedTransactions") return operationalWriter
            if (collection == "counters") return operationalWriter || appRole == "BENEFICIARY"
            if (collection == "notifications") return staffOrAuditor || appRole == "BENEFICIARY"
            if (collection == "deviceChangeRequests") return staffOrAuditor || appRole == "BENEFICIARY"
            return when (appRole) {
                "MANAGER" -> collection in setOf(
                    "wells", "users", "memberships", "invitations", "trustedDevices",
                    "beneficiaries", "beneficiaryRegistrations", "suppliers", "inventoryItems",
                    "vouchers", "expenses", "purchases", "stockMovements", "supplyOrders",
                    "pettyCashFunds", "pettyCashRequests", "maintenanceRecords"
                )
                "ACCOUNTANT" -> collection in setOf(
                    "suppliers", "inventoryItems", "vouchers", "expenses", "purchases",
                    "stockMovements", "accountingEntries", "invoices", "statements",
                    "supplyOrders", "pettyCashFunds", "pettyCashRequests", "pettyCashMovements"
                )
                "TREASURER" -> collection in setOf(
                    "users", "memberships", "trustedDevices", "beneficiaries",
                    "beneficiaryRegistrations", "waterRequests", "vouchers", "payments",
                    "meterReadings", "shifts", "deposits", "expenses", "purchases",
                    "supplyOrders", "pettyCashFunds", "pettyCashRequests",
                    "pettyCashMovements", "accountingEntries"
                )
                "OPERATOR" -> collection in setOf(
                    "vouchers", "pumpingSessions", "meterReadings", "maintenanceRecords",
                    "equipmentStatuses", "operationReports", "pettyCashRequests", "pettyCashMovements"
                )
                "DISTRIBUTOR" -> collection in setOf("vouchers", "deliveries")
                "STOREKEEPER" -> collection in setOf("suppliers", "inventoryItems", "purchases", "stockMovements", "vouchers")
                "AUDITOR" -> collection in setOf("auditNotes", "auditReports")
                "BENEFICIARY" -> collection in setOf("waterRequests")
                else -> false
            }
        }

        fun sanitizeWorkspaceId(raw: String): String =
            SecurityManager.sanitizeInviteCode(raw)

        fun isValidWorkspaceId(ws: String): Boolean =
            WS_REGEX.matches(ws)

        fun validateWorkspaceName(raw: String): String? =
            SecurityManager.normalizeDigits(raw).trim().takeIf { it.isNotEmpty() }?.take(120)

        fun generateWorkspaceId(): String =
            "WS-" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase()

        fun mapAuthError(t: Throwable): String = when (t) {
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

        fun mapFirestoreError(t: Throwable): String = when {
            t is FirebaseFirestoreException && t.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "تم رفض العملية من قواعد الأمان في Firestore — تأكد من نشر firestore.rules وتأكيد البريد الإلكتروني وصلاحية البئر"
            t is FirebaseFirestoreException && t.code == FirebaseFirestoreException.Code.UNAVAILABLE ->
                "الخادم غير متاح حالياً — ستتم المزامنة عند عودة الاتصال"
            else -> t.message ?: "خطأ في Firestore"
        }
    }
}
