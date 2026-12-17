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
import com.google.firebase.firestore.Query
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

data class CloudMember(
    val email: String,
    val role: String,
    val appRole: String = "ALL",
    val allowedWellIds: List<String> = listOf("*")
)

data class CloudSyncStatus(
    val phase: CloudPhase = CloudPhase.NOT_CONFIGURED,
    val projectId: String? = null,
    val email: String? = null,
    val workspaceId: String? = null,
    val workspaceName: String? = null,
    val isAdmin: Boolean = false,
    val isOwner: Boolean = false,
    val appRole: String = "ALL",
    val allowedWellIds: List<String> = emptyList(),
    val members: List<CloudMember> = emptyList(),
    val pendingBatches: Int = 0,
    val pendingLocalChanges: Int = 0,
    val lastSyncAt: Long = 0L,
    val error: String? = null,
    val notice: String? = null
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
    private var currentAppRole: String = "ALL"
    private var currentAllowedWells: List<String> = listOf("*")
    private var fullWellAccess: Boolean = true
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
        bindRepositoryObserver()
        auth().addAuthStateListener { worker.execute { refreshAuthPhase() } }
        worker.execute { _status.update { it.copy(workspaceId = workspaceId, pendingLocalChanges = dirty.size) } }
        worker.execute { refreshAuthPhase() }
    }

    /** ربط مراقب التزامات Room بصندوق الصادر الدائم (متاح للاختبار والتحقق). */
    fun bindRepositoryObserver() {
        repo.commitObserver = { prev, next -> worker.execute { onLocalCommit(prev, next) } }
    }

    fun pendingDirtyKeysSnapshot(): Set<String> = HashSet(prefs.getStringSet(KEY_DIRTY, emptySet()).orEmpty())

    fun attachWorkspaceForTest(ws: String) {
        workspaceId = ws
        prefs.edit().putString(KEY_WORKSPACE, ws).commit()
        _status.update { it.copy(workspaceId = ws, pendingLocalChanges = dirty.size) }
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
        runCatching {
            current.reload().awaitTask()
            current.getIdToken(true).awaitTask()
        }
        val refreshed = auth().currentUser ?: return null to "سجّل الدخول أولاً"
        if (!refreshed.isEmailVerified) {
            worker.execute { refreshAuthPhase() }
            return null to "أكّد بريدك الإلكتروني أولاً"
        }
        val email = refreshed.email?.trim()?.lowercase().orEmpty()
        if (email.isBlank()) return null to "الحساب لا يحتوي على بريد إلكتروني صالح"
        return refreshed to null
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
            .exceptionOrNull()?.let { return@guardAvailable firestoreError(it) }

        attachWorkspace(ws, workspaceName = name, notice = "تم إنشاء مساحة العمل بنجاح — المعرّف: $ws")
        null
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
        } else if (isInvitedMember && memberSnap!!.getString("uid") != user.uid) {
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
        appRoleRaw: String = "ALL",
        allowedWellIdsRaw: List<String> = listOf("*")
    ): String? = guardAvailable {
        val ws = workspaceId ?: return@guardAvailable "لا توجد مساحة عمل مربوطة"
        val user = auth().currentUser ?: return@guardAvailable "سجّل الدخول أولاً"
        val email = SecurityManager.sanitizeLoginId(emailRaw).lowercase()
        if (!EMAIL.matches(email)) return@guardAvailable "بريد إلكتروني غير صالح"
        if (email == user.email?.trim()?.lowercase()) return@guardAvailable "لا يمكنك تعديل صلاحياتك كعضو من هنا"
        val appRole = appRoleRaw.trim().uppercase().takeIf { it in INVITABLE_APP_ROLES }
            ?: return@guardAvailable "الدور التشغيلي المحدد غير صالح"
        val allowedWells = normalizeAllowedWellIds(allowedWellIdsRaw)
        val role = if (admin) "admin" else "member"
        val perms = if (admin) ADMIN_PERMISSIONS else MEMBER_PERMISSIONS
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
        val cleanWell = wellId.trim().ifBlank { "*" }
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

    private suspend fun attachWorkspace(ws: String, workspaceName: String? = null, notice: String? = null) {
        runOnWorker {
            workspaceId = ws
            prefs.edit().putString(KEY_WORKSPACE, ws).commit()
        }
        repo.applyRemote { it.copy(isRemoteSyncConfigured = true) }
        worker.execute {
            _status.update {
                it.copy(
                    workspaceId = ws,
                    workspaceName = workspaceName ?: it.workspaceName,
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
                attachCollectionListeners(ws, listOf("*"), fullAccess = true)
            } else {
                db().collection("workspaces").document(ws).collection("members").document(email).get()
                    .addOnCompleteListener(worker) { m ->
                        if (!running || workspaceId != ws) return@addOnCompleteListener
                        val mDoc = if (m.isSuccessful) m.result else null
                        if (mDoc == null || !mDoc.exists()) {
                            fail("عضويتك غير موجودة في مساحة العمل أو تم سحبها")
                            return@addOnCompleteListener
                        }
                        val role = mDoc.getString("role") ?: "member"
                        val admin = role in setOf("owner", "admin")
                        val resolvedAppRole = mDoc.getString("appRole")?.uppercase()?.takeIf { it in VALID_CLOUD_ROLES } ?: "ALL"
                        val rawWells = (mDoc.get("allowedWellIds") as? List<*>)
                            ?.mapNotNull { it as? String }
                            ?: listOf("*")
                        val normalizedWells = normalizeAllowedWellIds(rawWells)
                        val hasAllWells = "*" in normalizedWells
                        currentAppRole = resolvedAppRole
                        currentAllowedWells = normalizedWells
                        fullWellAccess = hasAllWells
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
                        attachCollectionListeners(ws, normalizedWells, fullAccess = hasAllWells)
                    }
            }
        }
    }

    private fun attachCollectionListeners(ws: String, allowedWells: List<String>, fullAccess: Boolean) {
        if (!running || workspaceId != ws) return
        val filterWells = (allowedWells.filter { it != "*" }.take(9) + "*").distinct()
        cloudCollections.forEach { col ->
            val query: Query = if (fullAccess) {
                itemsRef(ws, col.name)
            } else {
                itemsRef(ws, col.name).whereIn("wellId", filterWells)
            }
            listeners += query.addSnapshotListener(worker, MetadataChanges.INCLUDE) { snap, err ->
                if (!running || workspaceId != ws) return@addSnapshotListener
                if (err != null) {
                    fail(if (err.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) "لا تملك صلاحية الوصول لبيانات هذه البئر" else firestoreError(err))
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
                val members = snap?.documents.orEmpty().map { doc ->
                    val rawWells = (doc.get("allowedWellIds") as? List<*>)?.mapNotNull { it as? String } ?: listOf("*")
                    CloudMember(
                        email = doc.id,
                        role = doc.getString("role") ?: "member",
                        appRole = doc.getString("appRole") ?: "ALL",
                        allowedWellIds = normalizeAllowedWellIds(rawWells)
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
            if (initialized.size == cloudCollections.size) {
                _status.update { it.copy(phase = CloudPhase.ONLINE, error = null, lastSyncAt = nowMillis()) }
            }
        }
        scheduleFlush()
    }

    private fun isRecordAllowedToPush(collection: String, record: CloudRecord): Boolean {
        if (!roleCanWriteCollection(currentAppRole, collection)) return false
        if (fullWellAccess || record.wellId == "*") return true
        return record.wellId in currentAllowedWells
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
            if ((key !in remoteKeys || isDirty) && isRecordAllowedToPush(col.name, rec)) {
                upserts[key] = rec
            } else if (isDirty && !isRecordAllowedToPush(col.name, rec)) {
                dirty -= tag(col.name, key)
            }
        }
        val deletes = if (col.allowDelete && roleCanWriteCollection(currentAppRole, col.name)) {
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
        val rawDeltas = cloudCollections.mapNotNull { it.changes(prev, next, json) }
        if (rawDeltas.isEmpty()) return
        val filteredDeltas = rawDeltas.mapNotNull { d ->
            val allowedUpserts = d.upserts.filterValues { rec -> isRecordAllowedToPush(d.name, rec) }
            val canDelete = byName[d.name]?.allowDelete == true && roleCanWriteCollection(currentAppRole, d.name)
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
        if (running && auth().currentUser != null) push(ws, filteredDeltas)
    }

    private fun containsCredentialLeak(rawJson: String): Boolean =
        Regex("\"passwordHash\"\\s*:\\s*\"[^\"]+\"").containsMatchIn(rawJson) ||
            Regex("\"sessionId\"\\s*:\\s*\"[^\"]+\"").containsMatchIn(rawJson) ||
            Regex("\"isDeveloper\"\\s*:\\s*true").containsMatchIn(rawJson)

    private fun push(ws: String, deltas: List<CollectionDelta>) {
        val uid = auth().currentUser?.uid ?: return
        val device = runCatching { deviceId() }.getOrDefault("")
        data class Op(val collection: String, val key: String, val record: CloudRecord?)
        val ops = deltas.flatMap { d ->
            val canDelete = byName[d.name]?.allowDelete == true
            d.upserts.mapNotNull { (k, rec) ->
                if (!isRecordAllowedToPush(d.name, rec) || containsCredentialLeak(rec.json)) null
                else Op(d.name, k, rec)
            } + if (canDelete && roleCanWriteCollection(currentAppRole, d.name)) d.deletes.map { Op(d.name, it, null) } else emptyList()
        }
        if (ops.isEmpty()) return
        ops.chunked(BATCH_LIMIT).forEach { chunk ->
            val batch = db().batch()
            chunk.forEach { op ->
                val ref = itemsRef(ws, op.collection).document(cloudDocId(op.key))
                if (op.record == null) batch.delete(ref)
                else batch.set(ref, mapOf(
                    "key" to op.key,
                    "wellId" to op.record.wellId,
                    "json" to op.record.json,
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

    /** حفظ فوري لصندوق الصادر على القرص عبر commit() داخل خيط العامل لمنع فقدان التعديلات عند إغلاق التطبيق. */
    private fun persistDirty() {
        prefs.edit().putStringSet(KEY_DIRTY, HashSet(dirty)).commit()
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
        private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
        private val WS_REGEX = Regex("^WS-[A-Z0-9]{6,32}$")
        private val OWNER_PERMISSIONS = listOf("OWNER_ALL", "MANAGE_MEMBERS", "SYNC_READ", "SYNC_WRITE")
        private val ADMIN_PERMISSIONS = listOf("MANAGE_MEMBERS", "SYNC_READ", "SYNC_WRITE")
        private val MEMBER_PERMISSIONS = listOf("SYNC_READ", "SYNC_WRITE")

        val INVITABLE_APP_ROLES = setOf(
            "ALL", "MANAGER", "ACCOUNTANT", "TREASURER", "OPERATOR",
            "DISTRIBUTOR", "AUDITOR", "STOREKEEPER", "BENEFICIARY"
        )
        val VALID_CLOUD_ROLES = INVITABLE_APP_ROLES + "OWNER"

        fun normalizeAllowedWellIds(raw: List<String>): List<String> {
            val cleaned = raw.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            return if (cleaned.isEmpty() || "*" in cleaned) listOf("*") else cleaned.take(9)
        }

        /** مصفوفة صلاحيات المزامنة على مستوى المجموعة لكل دور تشغيلي (تطابق firestore.rules حرفياً). */
        fun roleCanWriteCollection(appRole: String, collection: String): Boolean {
            if (appRole in setOf("OWNER", "ALL")) return true
            if (collection in setOf("audit", "notifications", "deviceChangeRequests", "executedTransactions", "counters")) return true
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
