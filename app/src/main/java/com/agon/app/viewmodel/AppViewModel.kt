package com.agon.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.agon.app.BuildConfig
import com.agon.app.data.*
import com.agon.app.data.cloud.CloudPhase
import com.agon.app.data.cloud.CloudSyncEngine
import com.agon.app.data.cloud.CloudSyncStatus
import com.agon.app.data.cloud.ServerInvitePreview
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.UUID

class AppViewModel @JvmOverloads constructor(
    app: Application,
    private val repo: AppRepository = AppRepository(app.applicationContext)
) : AndroidViewModel(app) {
    val state: StateFlow<AppState> = repo.state
    val isStorageReady: StateFlow<Boolean> = repo.isReady
    private val secureRandom = SecureRandom()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()
    private val _selectedVoucherId = MutableStateFlow<String?>(null)
    private val _selectedPumpingVoucherId = MutableStateFlow<String?>(null)
    private val _runningSessionId = MutableStateFlow<String?>(null)
    val selectedVoucherId: StateFlow<String?> = _selectedVoucherId.asStateFlow()
    val selectedPumpingVoucherId: StateFlow<String?> = _selectedPumpingVoucherId.asStateFlow()
    private val _diagnostics = MutableStateFlow<List<String>>(emptyList())
    val diagnostics: StateFlow<List<String>> = _diagnostics.asStateFlow()
    private val _blockedDeviceUserId = MutableStateFlow<String?>(null)
    val blockedDeviceUserId: StateFlow<String?> = _blockedDeviceUserId.asStateFlow()
    private val _blockedDeviceReason = MutableStateFlow<String?>(null)
    val blockedDeviceReason: StateFlow<String?> = _blockedDeviceReason.asStateFlow()
    private val _isLoggingIn = MutableStateFlow(false)
    val isLoggingIn: StateFlow<Boolean> = _isLoggingIn.asStateFlow()
    private val _pendingInviteToken = MutableStateFlow<String?>(null)
    val pendingInviteToken: StateFlow<String?> = _pendingInviteToken.asStateFlow()
    private val _cloudInviteSyncError = MutableStateFlow<String?>(null)
    val cloudInviteSyncError: StateFlow<String?> = _cloudInviteSyncError.asStateFlow()

    val currentDeviceId: String by lazy { SecurityManager.getOrCreateDeviceToken(app.applicationContext) }
    val currentDeviceLabel: String by lazy { SecurityManager.deviceLabel() }

    fun loadRememberedLoginId(onLoaded: (String) -> Unit) {
        viewModelScope.launch {
            onLoaded(runCatching { repo.preferencesRepository.getLastLoginId() }.getOrDefault(""))
        }
    }

    fun rememberSuccessfulLoginId(loginId: String) {
        viewModelScope.launch {
            runCatching { repo.preferencesRepository.saveLastLoginId(loginId) }
        }
    }

    private val cloud = CloudSyncEngine(app.applicationContext, repo) { currentDeviceId }
    val cloudStatus: StateFlow<CloudSyncStatus> = cloud.status

    init {
        if (!repo.isReady.value) {
            viewModelScope.launch { repo.load() }
        }
        viewModelScope.launch { cloud.init() }
    }

    override fun onCleared() {
        cloud.shutdown()
        super.onCleared()
    }

    private fun cloudAction(onDone: (String?) -> Unit, block: suspend CloudSyncEngine.() -> String?) {
        viewModelScope.launch { onDone(runCatching { cloud.block() }.getOrElse { it.message ?: "خطأ غير متوقع" }) }
    }

    fun cloudSignIn(email: String, password: String, onDone: (String?) -> Unit) = cloudAction(onDone) { signIn(email, password) }
    fun cloudRegister(email: String, password: String, onDone: (String?) -> Unit) = cloudAction(onDone) { register(email, password) }
    fun cloudResendVerification(onDone: (String?) -> Unit) = cloudAction(onDone) { resendVerification() }
    fun cloudCheckVerification(onDone: (String?) -> Unit) = cloudAction(onDone) { checkVerification() }
    fun cloudSignOut(onDone: (String?) -> Unit) = cloudAction(onDone) { signOut() }
    fun cloudCreateWorkspace(name: String, onDone: (String?) -> Unit) = cloudAction(onDone) { createWorkspace(name) }
    fun cloudJoinWorkspace(id: String, onDone: (String?) -> Unit) = cloudAction(onDone) { joinWorkspace(id) }
    fun cloudAddMember(
        email: String,
        admin: Boolean,
        appRole: String = "TREASURER",
        allowedWellIds: List<String> = emptyList(),
        onDone: (String?) -> Unit
    ) = cloudAction(onDone) { addMember(email, admin, appRole, allowedWellIds) }
    fun cloudRemoveMember(email: String, onDone: (String?) -> Unit) = cloudAction(onDone) { removeMember(email) }
    fun cloudVerifyConnectivity(onDone: (String?) -> Unit) = cloudAction(onDone) { verifyServerConnectivity() }
    fun cloudRetryPendingSync(onDone: (String?) -> Unit) = cloudAction(onDone) { retryPendingSync() }
    fun cloudRefreshData(onDone: (String?) -> Unit) = cloudAction(onDone) { refreshCloudData() }

    fun cloudEnsureDeveloperHosting(orgId: String? = null, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            val st = state.value
            val org = if (!orgId.isNullOrBlank()) {
                st.organizations.firstOrNull { it.id == orgId }
            } else {
                st.organizations.firstOrNull()
            }
            if (org == null) {
                onDone("أنشئ مؤسسة أولاً قبل ربط الاستضافة السحابية")
                return@launch
            }
            val wellsForOrg = st.wells.filter { it.orgId == org.id }
            val (_, err) = cloud.ensureOrganizationWorkspace(org, wellsForOrg)
            onDone(err)
        }
    }

    fun handleIncomingInviteUri(uriString: String?) {
        if (uriString.isNullOrBlank()) return
        val parsed = InviteLinks.parseInviteTokenFromInput(uriString)
        if (!parsed.inviteId.isNullOrBlank() || parsed.code.isNotBlank()) {
            _pendingInviteToken.value = uriString.trim()
        }
    }

    fun clearPendingInviteToken() {
        _pendingInviteToken.value = null
    }

    fun clearCloudInviteSyncError() {
        _cloudInviteSyncError.value = null
    }

    fun verifyInviteFromCloud(tokenOrCode: String, onDone: (ServerInvitePreview?, String?) -> Unit) {
        viewModelScope.launch {
            val res = runCatching { cloud.verifyInviteOnServer(tokenOrCode) }
                .getOrElse { null to (it.message ?: "تعذر التحقق من الدعوة عبر الخادم") }
            onDone(res.first, res.second)
        }
    }

    fun acceptInviteFromCloud(
        tokenOrCode: String,
        phone: String,
        name: String,
        password: String,
        onDone: (String?) -> Unit
    ) {
        if (name.trim().length < 2) {
            onDone("أدخل الاسم الكامل")
            return
        }
        if (password.length < 6) {
            onDone("كلمة المرور يجب أن تكون 6 أحرف على الأقل")
            return
        }
        if (SecurityManager.normalizePhone(phone).length < 6) {
            onDone("أدخل رقم الهاتف المرتبط بالدعوة")
            return
        }
        viewModelScope.launch {
            val (remoteRes, err) = runCatching { cloud.acceptInviteOnServer(tokenOrCode, phone) }
                .getOrElse { null to (it.message ?: "تعذر قبول الدعوة عبر الخادم") }
            if (err != null || remoteRes == null) {
                onDone(err ?: "تعذر قبول الدعوة")
                return@launch
            }
            val localErr = withContext(Dispatchers.IO) {
                repo.ensureLoaded()
                val now = nowMillis()
                repo.executeInvite(key = "invite-accept:${remoteRes.invite.id}") { st ->
                    InviteExecution.acceptRemoteVerifiedInvite(
                        state = st,
                        remoteInvite = remoteRes.invite,
                        orgSeed = remoteRes.orgSeed,
                        wellSeed = remoteRes.wellSeed,
                        phoneRaw = remoteRes.phoneNormalized,
                        name = name,
                        password = password,
                        userId = uid("U"),
                        membershipId = uid("M"),
                        notificationId = uid("N"),
                        deviceId = currentDeviceId,
                        deviceLabel = currentDeviceLabel,
                        now = now,
                        auditId = uid("A"),
                        acceptedByUid = remoteRes.acceptedByUid
                    )
                }
            }
            if (localErr == null) {
                _pendingInviteToken.value = null
            }
            onDone(localErr)
        }
    }

    fun showToast(msg: String?) { _toast.value = msg }
    fun clearToast() { _toast.value = null }
    fun selectVoucher(id: String?) { _selectedVoucherId.value = id }
    fun selectPumpingVoucher(id: String?) { _selectedPumpingVoucherId.value = id }

    /* ----------------------------- الجلسة والصلاحيات ---------------------------- */
    val session: Session? get() = state.value.session
    val role: Role? get() = session?.role
    val wellId: String? get() = session?.activeWellId
    val currentWell: Well? get() = state.value.wells.firstOrNull { it.id == wellId }
    val currentUser: User? get() = state.value.users.firstOrNull { it.id == session?.userId }
    val actorName: String get() = if (role == Role.DEVELOPER) "المطوّر الأساسي" else (currentUser?.name ?: "مستخدم")

    fun can(perm: Perm) = hasPerm(state.value, perm)

    /** فحص الصلاحية الدقيقة للواجهة. */
    /** فحص صلاحية زر فعلي بالاسم — من السجل المركزي. */
    fun buttonAllowed(label: String) = CentralPermissions.buttonAllowed(state.value, label)
    fun allowed(res: Res, cap: Cap, targetWellId: String? = null): Boolean =
        CentralPermissions.require(state.value, state.value.actor(), res, cap, targetWellId) is PolicyResult.Allowed

    /** حارس منطق الأعمال: يرفض العملية ويسجّل المحاولة المرفوضة في سجل التدقيق. */
    private fun guard(res: Res, cap: Cap, targetWellId: String? = null): String? {
        val actor = state.value.actor()
        val check = CentralPermissions.require(state.value, actor, res, cap, targetWellId)
        if (check is PolicyResult.Denied) {
            repo.mutate { st -> st.copy(audit = st.audit + AuditEntry(
                uid("A"), actor.id, actor.name, "محاولة ${cap.label()} على ${res.label()}",
                res.label(), "-", targetWellId ?: wellId, nowMillis(), check.reason,
                actor.role?.name, "مرفوض")) }
            return check.reason
        }
        return null
    }
    fun canNavigate(route: String) = canOpen(state.value, route)
    /** عنوان لوحة الدخول الخاصة بالدور الحالي. */
    fun boardTitle() = role?.boardTitle() ?: "الرئيسية"
    fun visibleScreens() = allScreens.filter { it.showInDrawer && canNavigate(it.route) }
        .map { if (it.route == Routes.DASHBOARD && role != Role.DEVELOPER) it.copy(title = boardTitle()) else it }
    private fun uid(prefix: String) = "$prefix-" + UUID.randomUUID().toString().take(8).uppercase()
    private fun secureCode(prefix: String): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val sb = StringBuilder(prefix).append('-')
        repeat(8) { sb.append(alphabet[secureRandom.nextInt(alphabet.length)]) }
        return sb.toString()
    }
    private fun audit(
        action: String, entity: String, id: String, details: String = "", well: String? = wellId,
        previousStatus: String = "", newStatus: String = ""
    ) = AuditEntry(
        uid("A"), session?.userId ?: "SYSTEM", actorName, action, entity, id, well,
        nowMillis(), details, role?.name, "نجاح",
        previousStatus = previousStatus, newStatus = newStatus,
        deviceId = session?.deviceId.orEmpty(), sessionId = session?.sessionId.orEmpty()
    )
    private fun notify(title: String, body: String, roles: List<Role>, refId: String = "") =
        AppNotification(uid("N"), wellId, roles.map { it.name }, title, body, nowMillis(), refId = refId)
    private fun nextNo(
        well: String,
        kind: String,
        counters: Map<String, Long>,
        existingState: AppState = state.value
    ): Pair<String, Map<String, Long>> {
        val tag = SecurityManager.shortDeviceTag(currentDeviceId)
        val key = if (tag.isNotEmpty()) "$well|$kind|$tag" else "$well|$kind"
        val prefix = if (tag.isNotEmpty()) "$well-$kind-$tag" else "$well-$kind"
        var n = (counters[key] ?: 0L) + 1L
        var candidate: String
        while (true) {
            candidate = "$prefix-${n.toString().padStart(6, '0')}"
            val exists = existingState.vouchers.any { it.number == candidate } ||
                existingState.payments.any { it.number == candidate } ||
                existingState.deliveries.any { it.number == candidate } ||
                existingState.expenses.any { it.number == candidate } ||
                existingState.purchases.any { it.number == candidate } ||
                existingState.invoices.any { it.number == candidate } ||
                existingState.supplyOrders.any { it.number == candidate }
            if (!exists) break
            n++
        }
        return Pair(candidate, counters + (key to n))
    }

    fun clearBlockedDevicePrompt() {
        _blockedDeviceUserId.value = null
        _blockedDeviceReason.value = null
    }

    fun touchSession() {
        val s = state.value.session ?: return
        val now = nowMillis()
        if (s.role != Role.DEVELOPER) {
            val u = state.value.users.firstOrNull { it.id == s.userId && it.active }
            val activeDev = state.value.trustedDevices.firstOrNull { it.userId == s.userId && it.active && it.trusted }
            if (u == null || u.sessionGeneration != s.sessionGeneration ||
                (activeDev != null && s.deviceId.isNotBlank() && activeDev.deviceId != s.deviceId)
            ) {
                repo.mutate { st -> st.copy(session = null) }
                _selectedVoucherId.value = null
                _selectedPumpingVoucherId.value = null
                _toast.value = "تم إنهاء الجلسة تلقائياً لعدم تطابق الجهاز الموثوق"
                return
            }
        }
        if (isSessionExpired(state.value, now)) {
            repo.mutate { st ->
                st.copy(session = null, audit = st.audit + AuditEntry(
                    uid("A"), s.userId, actorName, "انتهاء مهلة الجلسة", "الجلسة", s.userId,
                    s.activeWellId, now, "تسجيل خروج تلقائي بعد انتهاء المهلة",
                    s.role.name, "نجاح", deviceId = s.deviceId, sessionId = s.sessionId
                ))
            }
            _selectedVoucherId.value = null
            _selectedPumpingVoucherId.value = null
            _toast.value = "انتهت مهلة الجلسة — يرجى تسجيل الدخول مجدداً"
            return
        }
        val ref = if (s.lastActiveAt > 0L) s.lastActiveAt else s.loginAt
        if (now - ref > 60_000L) {
            repo.mutate { st -> st.copy(session = st.session?.copy(lastActiveAt = now)) }
        }
    }

    fun submitLogin(
        loginIdRaw: String,
        password: String,
        onResult: (error: String?, targetRoute: String?) -> Unit
    ) {
        if (_isLoggingIn.value) return
        _isLoggingIn.value = true
        viewModelScope.launch {
            try {
                val err = withContext(Dispatchers.IO) {
                    repo.ensureLoaded()
                    login(loginIdRaw, password)
                }
                if (err != null) {
                    onResult(err, null)
                    return@launch
                }
                val activeSession = state.value.session
                if (activeSession == null) {
                    onResult("تعذر تفعيل جلسة الدخول — حاول مجدداً", null)
                    return@launch
                }
                val target = landingRouteFor(
                    activeSession.role,
                    activeSession.activeWellId,
                    membershipsForSession().size
                )
                _toast.value = if (activeSession.role == Role.DEVELOPER) {
                    "تم تسجيل دخول المطوّر الأساسي بنجاح"
                } else {
                    "تم تسجيل الدخول بنجاح"
                }
                onResult(null, target)
            } catch (t: Throwable) {
                onResult(t.message ?: "حدث خطأ غير متوقع أثناء تسجيل الدخول", null)
            } finally {
                _isLoggingIn.value = false
            }
        }
    }

    fun login(loginIdRaw: String, password: String): String? {
        val loginId = SecurityManager.sanitizeLoginId(loginIdRaw)
        if (loginId.isEmpty() || password.isEmpty()) return "أدخل معرف الدخول وكلمة المرور"
        if (!repo.isReady.value) {
            runBlocking(Dispatchers.IO) { repo.ensureLoaded() }
        }
        clearBlockedDevicePrompt()
        val now = nowMillis()
        val devSession = SecurityManager.developerSession(loginId, password, currentDeviceId)?.copy(lastActiveAt = now)
        if (devSession != null) {
            val updated = repo.mutate { s ->
                expire(s).copy(
                    session = devSession,
                    audit = s.audit + AuditEntry(
                        uid("A"), "DEV", "المطوّر الأساسي", "دخول المطوّر", "الجلسة", "DEV", null, now,
                        "دخول آمن", Role.DEVELOPER.name, "نجاح",
                        deviceId = currentDeviceId, sessionId = devSession.sessionId
                    )
                )
            }
            val storageErr = repo.lastStorageError.value
            val created = updated.session
            if (storageErr != null || created == null || created.role != Role.DEVELOPER || created.userId != "DEV") {
                return "حدث خطأ أثناء حفظ جلسة المطوّر: ${storageErr ?: "تعذر حفظ بيانات الجلسة"}"
            }
            return null
        }
        if (loginId.equals(BuildConfig.DEV_LOGIN, ignoreCase = true)) {
            return "كلمة مرور المطوّر غير صحيحة"
        }
        val user = state.value.users.firstOrNull { SecurityManager.loginMatches(it, loginIdRaw) }
        if (user == null) {
            val pendingReg = state.value.beneficiaryRegistrations.firstOrNull {
                SecurityManager.phoneMatches(it.phone, loginIdRaw)
            }
            return when (pendingReg?.status) {
                RegistrationStatus.PENDING_APPROVAL -> "طلب تسجيلك كمستفيد بانتظار اعتماد أمين الصندوق"
                RegistrationStatus.REJECTED -> "تم رفض طلب التسجيل: ${pendingReg.rejectionReason}"
                else -> "الحساب غير موجود أو غير معتمد"
            }
        }
        if (!user.active) return "الحساب موقوف — راجع الإدارة"
        if (user.passwordHash != hashPassword(password)) return "كلمة المرور غير صحيحة"
        val memberships = state.value.memberships.filter {
            it.userId == user.id && it.status == MembershipStatus.ACTIVE
        }
        val primaryRole = memberships.firstOrNull()?.role ?: Role.OPERATOR
        val primaryWell = if (memberships.size == 1) memberships.first().wellId else memberships.firstOrNull()?.wellId
        val devCheck = BeneficiaryExecution.verifyOrBindDeviceOnLogin(
            state.value, user, primaryRole, primaryWell, currentDeviceId, currentDeviceLabel, now
        )
        if (devCheck is DeviceLoginCheck.Blocked) {
            repo.mutate { devCheck.stateWithAudit }
            _blockedDeviceUserId.value = user.id
            _blockedDeviceReason.value = devCheck.reason
            return devCheck.reason
        }
        val stateAfterDevice = (devCheck as DeviceLoginCheck.Allowed).state
        val sessId = SecurityManager.newSessionId()
        val updated = when {
            memberships.isEmpty() -> repo.mutate { _ ->
                expire(stateAfterDevice).copy(
                    session = Session(user.id, Role.OPERATOR, null, now, now, sessId, currentDeviceId, user.sessionGeneration)
                )
            }
            memberships.size > 1 && primaryRole != Role.BENEFICIARY -> repo.mutate { _ ->
                expire(stateAfterDevice).copy(
                    session = Session(user.id, memberships.first().role, null, now, now, sessId, currentDeviceId, user.sessionGeneration)
                )
            }
            else -> {
                val m = memberships.first()
                repo.mutate { _ ->
                    expire(stateAfterDevice).copy(
                        session = Session(user.id, m.role, m.wellId, now, now, sessId, currentDeviceId, user.sessionGeneration),
                        audit = stateAfterDevice.audit + AuditEntry(
                            uid("A"), user.id, user.name, "تسجيل دخول", "الجلسة", user.id, m.wellId, now,
                            m.role.label(), m.role.name, "نجاح",
                            deviceId = currentDeviceId, sessionId = sessId
                        )
                    )
                }
            }
        }
        val storageErr = repo.lastStorageError.value
        if (storageErr != null || updated.session?.userId != user.id) {
            return storageErr?.let { "تعذر حفظ جلسة الدخول: $it" } ?: "تعذر حفظ جلسة الدخول: يرجى المحاولة مرة أخرى"
        }
        return null
    }

    private fun expire(s: AppState): AppState {
        val now = nowMillis()
        return s.copy(invitations = s.invitations.map {
            if (it.status == InviteStatus.PENDING && it.expiresAt < now) it.copy(status = InviteStatus.EXPIRED) else it
        })
    }

    fun logout() {
        repo.mutate { s ->
            s.copy(session = null, audit = s.audit + audit("تسجيل خروج", "الجلسة", session?.userId ?: "-", well = null))
        }
        _selectedVoucherId.value = null
        _selectedPumpingVoucherId.value = null
    }

    fun membershipsForSession() = state.value.memberships.filter {
        it.userId == session?.userId && it.status == MembershipStatus.ACTIVE
    }

    fun selectWell(id: String): String? {
        val m = membershipsForSession().firstOrNull { it.wellId == id } ?: return "لا تملك عضوية فعالة في هذا البئر"
        val now = nowMillis()
        repo.mutate { s -> s.copy(session = s.session?.copy(activeWellId = id, role = m.role, lastActiveAt = now)) }
        return null
    }

    /* ----------------------------- المؤسسات والآبار ---------------------------- */
    fun createOrganization(name: String, code: String): String? {
        guard(Res.WELL_SETTINGS, Cap.CREATE)?.let { return it }
        if (!can(Perm.MANAGE_PLATFORM)) return "الصلاحية للمطوّر فقط"
        if (name.isBlank()) return "أدخل اسم المؤسسة"
        val org = Organization(uid("ORG"), name.trim(), code.ifBlank { uid("CODE") }, nowMillis())
        repo.mutate { s -> s.copy(organizations = s.organizations + org, audit = s.audit + audit("إنشاء مؤسسة", "مؤسسة", org.id, org.name, null)) }
        val storageErr = repo.lastStorageError.value?.let { "تعذر حفظ المؤسسة: رمز المؤسسة مكرر أو غير صالح" }
        if (storageErr == null && cloud.isAvailable) {
            val phase = cloudStatus.value.phase
            if (phase in setOf(CloudPhase.NO_WORKSPACE, CloudPhase.CONNECTING, CloudPhase.ONLINE)) {
                viewModelScope.launch {
                    val wellsForOrg = state.value.wells.filter { it.orgId == org.id }
                    val (_, err) = cloud.ensureOrganizationWorkspace(org, wellsForOrg)
                    if (err != null) _cloudInviteSyncError.value = err
                }
            }
        }
        return storageErr
    }

    fun createWell(name: String, code: String, orgId: String, location: String, managerName: String, managerPhone: String, energy: EnergyType, saleMethod: SaleMethod, currency: Currency, priceText: String, unit: String, timePriceText: String = "0"): String? {
        guard(Res.WELL_SETTINGS, Cap.CREATE)?.let { return it }
        if (!can(Perm.MANAGE_WELLS)) return "لا تملك صلاحية إنشاء بئر"
        if (name.isBlank() || orgId.isBlank()) return "أدخل اسم البئر واختر المؤسسة"
        val price = parseMoney(priceText)
        val timePrice = parseMoney(timePriceText)
        if (price <= 0 && timePrice <= 0) return "أدخل سعرًا صحيحًا"
        val pendingAuth = state.value.memberships.firstOrNull { it.userId == session?.userId && it.wellId.startsWith("PENDING") }
        val effectiveOrgId = pendingAuth?.orgId ?: orgId
        val cleanManagerPhone = managerPhone.trim().let {
            if (it.isBlank()) "" else SecurityManager.normalizePhone(it)
        }
        val well = Well(
            id = uid("W"), orgId = effectiveOrgId, name = name.trim(), code = code.ifBlank { uid("WC") },
            location = location, managerName = managerName.ifBlank { currentWell?.managerName ?: "مدير البئر" },
            managerPhone = cleanManagerPhone, energy = energy, saleMethod = saleMethod, currency = currency,
            pricePerUnit = if (price > 0) price else timePrice, unitName = unit.ifBlank { "خزان" }, createdAt = nowMillis(),
            timePricePerUnit = timePrice
        )
        repo.mutate { s ->
            val pendingMemberships = s.memberships.map {
                if (it.userId == session?.userId && it.wellId.startsWith("PENDING")) it.copy(wellId = well.id, orgId = well.orgId) else it
            }
            val activated = pendingMemberships.any { it.userId == session?.userId && it.wellId == well.id }
            s.copy(
                wells = s.wells + well, memberships = pendingMemberships,
                session = if (activated) s.session?.copy(activeWellId = well.id) else s.session,
                audit = s.audit + audit("إنشاء بئر بتفويض واعتماده", "بئر", well.id, well.name, well.id),
                notifications = s.notifications + notify("بئر جديد", well.name, listOf(Role.DEVELOPER, Role.MANAGER), well.id)
            )
        }
        val storageErr = repo.lastStorageError.value?.let { "تعذر حفظ البئر: رمز البئر مكرر أو مرتبط بمؤسسة غير صالحة" }
        if (storageErr == null && cloud.isAvailable) {
            val phase = cloudStatus.value.phase
            if (phase in setOf(CloudPhase.NO_WORKSPACE, CloudPhase.CONNECTING, CloudPhase.ONLINE)) {
                val org = state.value.organizations.firstOrNull { it.id == well.orgId }
                if (org != null) {
                    viewModelScope.launch {
                        val wellsForOrg = state.value.wells.filter { it.orgId == org.id }
                        val (_, err) = cloud.ensureOrganizationWorkspace(org, wellsForOrg)
                        if (err != null) _cloudInviteSyncError.value = err
                    }
                }
            }
        }
        return storageErr
    }

    fun updateWell(well: Well): String? {
        guard(Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS, well.id)?.let { return it }
        if (!can(Perm.MANAGE_WELLS)) return "لا تملك صلاحية تعديل إعدادات البئر"
        if (state.value.wells.none { it.id == well.id }) return "البئر غير موجود"
        repo.mutate { s -> s.copy(wells = s.wells.map { if (it.id == well.id) well else it }, audit = s.audit + audit("تعديل إعدادات البئر", "بئر", well.id,
            "السابق: ${s.wells.firstOrNull { it.id == well.id }?.let { "${it.name} / ${formatMoney(it.pricePerUnit)}" } ?: "-"} → الجديد: ${well.name} / ${formatMoney(well.pricePerUnit)}", well.id)) }
        return null
    }

    /* -------------------------------- الدعوات -------------------------------- */
    fun canCreateManagerInvite(): Boolean =
        checkCreateManagerInvite(state.value, state.value.actor()) is PolicyResult.Allowed

    fun canCreateStaffInvite(targetWellId: String? = wellId): Boolean =
        checkCreateStaffInvite(state.value, state.value.actor(), targetWellId, Role.ACCOUNTANT) is PolicyResult.Allowed

    fun canCancelInvite(inv: Invitation): Boolean =
        checkCancelInvite(state.value, state.value.actor(), inv) is PolicyResult.Allowed

    fun canReissueInvite(inv: Invitation): Boolean =
        checkReissueInvite(state.value, state.value.actor(), inv) is PolicyResult.Allowed

    fun inviteFormDenialReason(): String? {
        val actor = state.value.actor()
        val result = if (actor.role == Role.DEVELOPER) {
            checkCreateManagerInvite(state.value, actor)
        } else {
            checkCreateStaffInvite(state.value, actor, wellId, Role.ACCOUNTANT)
        }
        return (result as? PolicyResult.Denied)?.reason
    }

    fun createManagerInvite(
        orgId: String,
        wellId: String?,
        phone: String,
        allowCreateWell: Boolean,
        managerName: String = "",
        allowedPermissions: List<Perm> = emptyList()
    ): String? {
        val actor = state.value.actor()
        val now = nowMillis()
        val inviteId = uid("INV")
        val err = repo.executeInvite { st ->
            InviteExecution.createManagerInvite(
                state = st,
                actor = actor,
                orgId = orgId,
                wellId = wellId,
                phone = phone,
                allowCreateWell = allowCreateWell,
                managerName = managerName,
                allowedPermissions = allowedPermissions,
                inviteId = inviteId,
                code = secureCode("INV-MGR"),
                now = now,
                auditId = uid("A")
            )
        }
        if (err == null && cloud.isAvailable) {
            val phase = cloudStatus.value.phase
            if (phase in setOf(CloudPhase.NO_WORKSPACE, CloudPhase.CONNECTING, CloudPhase.ONLINE)) {
                viewModelScope.launch {
                    val st = state.value
                    var inv = st.invitations.firstOrNull { it.id == inviteId } ?: return@launch
                    val org = st.organizations.firstOrNull { it.id == inv.orgId }
                    if (org != null && org.workspaceId.isBlank()) {
                        val (ws, wsErr) = cloud.ensureOrganizationWorkspace(org, st.wells.filter { it.orgId == org.id })
                        if (wsErr != null) {
                            _cloudInviteSyncError.value = wsErr
                            return@launch
                        }
                        if (!ws.isNullOrBlank()) inv = inv.copy(workspaceId = ws)
                    }
                    val orgName = org?.name.orEmpty()
                    val wellName = inv.wellId?.let { wid -> st.wells.firstOrNull { it.id == wid }?.name }.orEmpty()
                    cloud.publishInviteToCloud(inv, orgName, wellName)?.let { _cloudInviteSyncError.value = it }
                }
            }
        }
        return err
    }

    fun createStaffInvite(
        phone: String,
        targetRole: Role,
        targetName: String = "",
        requestedWellId: String? = wellId
    ): String? {
        val actor = state.value.actor()
        val now = nowMillis()
        val inviteId = uid("INV")
        val err = repo.executeInvite { st ->
            InviteExecution.createStaffInvite(
                state = st,
                actor = actor,
                requestedWellId = requestedWellId,
                phone = phone,
                targetRole = targetRole,
                targetName = targetName,
                inviteId = inviteId,
                code = secureCode("INV-STF"),
                now = now,
                auditId = uid("A")
            )
        }
        if (err == null && cloud.isAvailable) {
            val phase = cloudStatus.value.phase
            if (phase in setOf(CloudPhase.CONNECTING, CloudPhase.ONLINE)) {
                viewModelScope.launch {
                    val st = state.value
                    val inv = st.invitations.firstOrNull { it.id == inviteId } ?: return@launch
                    val orgName = st.organizations.firstOrNull { it.id == inv.orgId }?.name.orEmpty()
                    val wellName = inv.wellId?.let { wid -> st.wells.firstOrNull { it.id == wid }?.name }.orEmpty()
                    cloud.publishInviteToCloud(inv, orgName, wellName)?.let { _cloudInviteSyncError.value = it }
                }
            }
        }
        return err
    }

    fun cancelInvite(id: String): String? {
        val actor = state.value.actor()
        val now = nowMillis()
        val err = repo.executeInvite { st ->
            InviteExecution.cancelInvite(
                state = st,
                actor = actor,
                inviteId = id,
                now = now,
                auditId = uid("A")
            )
        }
        if (err == null && cloud.isAvailable) {
            val phase = cloudStatus.value.phase
            if (phase in setOf(CloudPhase.CONNECTING, CloudPhase.ONLINE)) {
                viewModelScope.launch {
                    state.value.invitations.firstOrNull { it.id == id }?.let { inv ->
                        cloud.syncInviteStatusToCloud(inv)?.let { _cloudInviteSyncError.value = it }
                    }
                }
            }
        }
        return err
    }

    /** إعادة إصدار دعوة برمز آمن جديد مع إلغاء الدعوة السابقة تلقائياً. */
    fun reissueInvite(id: String): String? {
        val actor = state.value.actor()
        val now = nowMillis()
        val replacementId = uid("INV")
        val err = repo.executeInvite { st ->
            val existing = st.invitations.firstOrNull { it.id == id }
            val prefix = if (existing?.role == Role.MANAGER) "INV-MGR" else "INV-STF"
            InviteExecution.reissueInvite(
                state = st,
                actor = actor,
                inviteId = id,
                replacementId = replacementId,
                replacementCode = secureCode(prefix),
                now = now,
                auditId = uid("A")
            )
        }
        if (err == null && cloud.isAvailable) {
            val phase = cloudStatus.value.phase
            if (phase in setOf(CloudPhase.CONNECTING, CloudPhase.ONLINE)) {
                viewModelScope.launch {
                    val st = state.value
                    st.invitations.firstOrNull { it.id == id }?.let { oldInv ->
                        cloud.syncInviteStatusToCloud(oldInv)
                    }
                    st.invitations.firstOrNull { it.id == replacementId }?.let { newInv ->
                        val orgName = st.organizations.firstOrNull { it.id == newInv.orgId }?.name.orEmpty()
                        val wellName = newInv.wellId?.let { wid -> st.wells.firstOrNull { it.id == wid }?.name }.orEmpty()
                        cloud.publishInviteToCloud(newInv, orgName, wellName)?.let { _cloudInviteSyncError.value = it }
                    }
                }
            }
        }
        return err
    }

    /** التحقق الصحيح من رمز الدعوة عند التسجيل: ذري، مرة واحدة، ومقيد بالهاتف والمؤسسة والبئر والدور. */
    fun acceptInvite(codeRaw: String, phoneRaw: String, name: String, password: String): String? {
        if (!repo.isReady.value) {
            runBlocking(Dispatchers.IO) { repo.ensureLoaded() }
        }
        val now = nowMillis()
        val code = SecurityManager.sanitizeInviteCode(codeRaw)
        val existingId = state.value.invitations.firstOrNull {
            SecurityManager.sanitizeInviteCode(it.code) == code
        }?.id
        return repo.executeInvite(key = existingId?.let { "invite-accept:$it" }) { st ->
            InviteExecution.acceptInvite(
                state = st,
                codeRaw = codeRaw,
                phoneRaw = phoneRaw,
                name = name,
                password = password,
                userId = uid("U"),
                membershipId = uid("M"),
                notificationId = uid("N"),
                now = now,
                auditId = uid("A")
            )
        }
    }

    fun rejectInvite(codeRaw: String, phoneRaw: String): String? {
        if (!repo.isReady.value) {
            runBlocking(Dispatchers.IO) { repo.ensureLoaded() }
        }
        val code = SecurityManager.sanitizeInviteCode(codeRaw)
        val phone = SecurityManager.normalizePhone(phoneRaw)
        val inv = state.value.invitations.firstOrNull {
            SecurityManager.sanitizeInviteCode(it.code) == code
        } ?: return "رمز الدعوة غير صحيح"
        if (!SecurityManager.phoneMatches(inv.phone, phone)) return "رقم الهاتف لا يطابق الدعوة"
        if (inv.status != InviteStatus.PENDING) return "الدعوة غير معلقة"
        repo.mutate { s -> s.copy(invitations = s.invitations.map { if (it.id == inv.id) it.copy(status = InviteStatus.REJECTED, attempts = it.attempts + "رفض: $phone") else it }, audit = s.audit + AuditEntry(uid("A"), "-", phone, "رفض دعوة", "دعوة", inv.id, inv.wellId, nowMillis(), inv.code)) }
        if (cloud.isAvailable && cloudStatus.value.workspaceId != null) {
            viewModelScope.launch {
                cloud.syncInviteStatusToCloud(inv.copy(status = InviteStatus.REJECTED))
            }
        }
        return null
    }

    /** استعادة الوصول برمز الدعوة: التحقق من رمز دعوة مقبول سابقاً مع حفظ معرّف المستخدم وسجلاته. */
    fun recoverAccess(phoneRaw: String, codeRaw: String, newPassword: String): String? {
        if (!repo.isReady.value) {
            runBlocking(Dispatchers.IO) { repo.ensureLoaded() }
        }
        val phone = SecurityManager.normalizePhone(phoneRaw)
        val code = SecurityManager.sanitizeInviteCode(codeRaw)
        val user = state.value.users.firstOrNull { SecurityManager.loginMatches(it, phoneRaw) }
            ?: return "لا يوجد حساب بهذا الرقم"
        if (!user.active) return "الحساب موقوف — راجع الإدارة"
        val inv = state.value.invitations.firstOrNull {
            SecurityManager.sanitizeInviteCode(it.code) == code
        } ?: return "رمز الدعوة السابق غير صحيح"
        if (!SecurityManager.phoneMatches(inv.phone, phone)) return "الرمز غير مرتبط بهذا الرقم"
        if (inv.status != InviteStatus.ACCEPTED) return "الرمز غير مقبول أو ملغى"
        if (newPassword.length < 6) return "كلمة المرور 6 أحرف على الأقل"
        val now = nowMillis()
        repo.mutate { s ->
            s.copy(
                users = s.users.map { if (it.id == user.id) it.copy(passwordHash = hashPassword(newPassword)) else it },
                audit = s.audit + AuditEntry(
                    uid("A"), user.id, user.name, "استعادة الوصول", "حساب", user.id, inv.wellId, now,
                    "تحقق برمز دعوة مقبول", deviceId = currentDeviceId
                )
            ).let { st ->
                st.copy(
                    syncQueue = BeneficiaryExecution.appendSyncItem(
                        st, "User", user.id, "RECOVER_PASSWORD", inv.wellId, now,
                        currentDeviceId, "recover:${user.id}:$now"
                    )
                )
            }
        }
        return repo.lastStorageError.value
    }

    /**
     * استعادة الحساب وإعادة تعيين كلمة المرور عبر الجهاز الموثوق ورمز البئر دون إنشاء مستخدم مكرر.
     * يحافظ على معرّف المستخدم (User.id) وكل سجلاته وعضوياته وأرصدته كما هي.
     */
    fun recoverPasswordOnTrustedDevice(phoneRaw: String, wellCodeRaw: String, newPassword: String): String? {
        if (!repo.isReady.value) {
            runBlocking(Dispatchers.IO) { repo.ensureLoaded() }
        }
        val phone = SecurityManager.normalizePhone(phoneRaw)
        val wellCode = SecurityManager.sanitizeLoginId(wellCodeRaw)
        if (phone.isBlank() || wellCode.isBlank()) return "أدخل رقم الهاتف ورمز البئر المرتبط بالحساب"
        if (newPassword.length < 6) return "كلمة المرور الجديدة يجب أن تكون 6 أحرف على الأقل"
        val user = state.value.users.firstOrNull { SecurityManager.loginMatches(it, phoneRaw) }
            ?: return "لا يوجد حساب مسجل بهذا الرقم"
        if (!user.active) return "الحساب موقوف — راجع الإدارة"
        val activeMemberships = state.value.memberships.filter {
            it.userId == user.id && it.status == MembershipStatus.ACTIVE
        }
        if (activeMemberships.isEmpty()) return "الحساب لا يملك عضوية فعالة في أي بئر"
        val matchedWell = activeMemberships.mapNotNull { m ->
            state.value.wells.firstOrNull {
                it.id == m.wellId && (
                    SecurityManager.sanitizeLoginId(it.code).equals(wellCode, ignoreCase = true) ||
                        it.id.equals(wellCode, ignoreCase = true) ||
                        SecurityManager.sanitizeLoginId(it.name).equals(wellCode, ignoreCase = true)
                    )
            }
        }.firstOrNull() ?: return "رمز البئر لا يطابق البئر المرتبط بالحساب"

        val activeDevices = state.value.trustedDevices.filter { it.userId == user.id && it.active && it.trusted }
        val trustedHere = currentDeviceId.isNotBlank() && activeDevices.any { it.deviceId == currentDeviceId }
        val now = nowMillis()
        if (!trustedHere) {
            repo.mutate { st ->
                st.copy(
                    audit = st.audit + AuditEntry(
                        uid("A"), user.id, user.name, "محاولة استعادة حساب من جهاز غير موثوق",
                        "الأمان", user.id, matchedWell.id, now,
                        "الجهاز: ${currentDeviceId.take(10)}", null, "مرفوض",
                        deviceId = currentDeviceId
                    )
                )
            }
            return "لا يمكن إعادة تعيين كلمة المرور إلا من الجهاز الموثوق المسجل للحساب — استخدم طلب تغيير الجهاز أو رمز الدعوة"
        }

        repo.mutate { s ->
            s.copy(
                users = s.users.map { if (it.id == user.id) it.copy(passwordHash = hashPassword(newPassword)) else it },
                audit = s.audit + AuditEntry(
                    uid("A"), user.id, user.name, "استعادة الحساب وإعادة تعيين كلمة المرور",
                    "حساب", user.id, matchedWell.id, now,
                    "تحقق عبر الجهاز الموثوق والبئر ${matchedWell.code}",
                    activeMemberships.firstOrNull { it.wellId == matchedWell.id }?.role?.name,
                    "نجاح", deviceId = currentDeviceId
                )
            ).let { st ->
                st.copy(
                    syncQueue = BeneficiaryExecution.appendSyncItem(
                        st, "User", user.id, "RECOVER_PASSWORD", matchedWell.id, now,
                        currentDeviceId, "recover-device:${user.id}:$now"
                    )
                )
            }
        }
        return repo.lastStorageError.value
    }

    /* ------------------------------- المستفيدون ------------------------------- */
    fun beneficiaries() = state.value.beneficiaries.filter { it.wellId == wellId && !it.archived }
    fun addBeneficiary(name: String, phone: String, address: String, notes: String): String? {
        guard(Res.BENEFICIARY, Cap.CREATE)?.let { return it }
        if (!can(Perm.MANAGE_BENEFICIARIES)) return "لا تملك صلاحية إضافة مستفيد"
        if (name.isBlank()) return "أدخل اسم المستفيد"
        val wid = wellId ?: return "اختر البئر"
        val b = Beneficiary(uid("B"), wid, name.trim(), phone, address, notes, createdAt = nowMillis())
        repo.mutate { s -> s.copy(beneficiaries = s.beneficiaries + b, audit = s.audit + audit("إضافة مستفيد", "مستفيد", b.id, b.name, wid)) }
        return null
    }
    fun archiveBeneficiary(id: String): String? {
        guard(Res.BENEFICIARY, Cap.ARCHIVE)?.let { return it }
        if (!can(Perm.MANAGE_BENEFICIARIES)) return "غير مصرح"
        repo.mutate { s -> s.copy(beneficiaries = s.beneficiaries.map { if (it.id == id && it.wellId == wellId) it.copy(archived = true) else it }, audit = s.audit + audit("أرشفة مستفيد", "مستفيد", id, well = wellId)) }
        return null
    }

    /* -------------------------------- السندات -------------------------------- */
    fun vouchers() = state.value.vouchers.filter { it.wellId == wellId }.distinctBy { it.id }
    fun visibleVouchers() = vouchersVisibleTo(state.value, role, session?.userId, wellId)
    fun isConsolidatedIncrease(v: Voucher) = state.value.isConsolidatedIncrease(v)
    fun linkedIncreasesFor(voucherId: String): List<Voucher> = state.value.vouchers.filter {
        it.wellId == wellId &&
            it.type == VoucherType.INCREASE &&
            it.linkedVoucherId == voucherId &&
            it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
    }.distinctBy { it.id }
    fun financialVouchers(type: VoucherType? = null) = visibleVouchers().filter {
        it.type.category() == VoucherCategory.FINANCIAL_ADMIN && (type == null || it.type == type)
    }
    fun waterVouchers() = visibleVouchers().filter { it.type.category() == VoucherCategory.WATER_SALE }
    fun voucher(id: String) = visibleVouchers().firstOrNull { it.id == id }
    fun paymentsForVoucher(id: String) = state.value.payments.filter { it.voucherId == id && it.wellId == wellId }
    fun voucherAudit(id: String) = voucher(id)?.auditTrail.orEmpty()
    fun operators() = members().filter { it.role == Role.OPERATOR && it.status == MembershipStatus.ACTIVE }.mapNotNull { m ->
        state.value.users.firstOrNull { it.id == m.userId }?.let { m.userId to it.name }
    }
    fun collectors() = members().filter { it.role == Role.TREASURER && it.status == MembershipStatus.ACTIVE }.mapNotNull { m ->
        state.value.users.firstOrNull { it.id == m.userId }?.let { m.userId to it.name }
    }
    fun distributors() = members().filter { it.role == Role.DISTRIBUTOR && it.status == MembershipStatus.ACTIVE }.mapNotNull { m ->
        state.value.users.firstOrNull { it.id == m.userId }?.let { m.userId to it.name }
    }
    fun canCreateWaterVoucher() = allowed(Res.WATER_VOUCHER, Cap.CREATE) && allowed(Res.WATER_VOUCHER, Cap.APPROVE)
    fun canCreateFinancialVoucher() = role?.let { canCreateVoucher(it, VoucherType.DISBURSEMENT) } == true
    fun canApproveVoucher(v: Voucher) = checkApproval(state.value, v, session?.userId ?: "", role) is PolicyResult.Allowed
    fun approvalLabel(v: Voucher): String {
        val r = approverRoleFor(v.type, v.creatorRole) ?: return "اعتماد"
        return if (v.type.category() == VoucherCategory.WATER_SALE) "اعتماد وتفعيل (أمين الصندوق)"
        else "اعتماد وتنفيذ (${r.label()})"
    }
    fun requiredApproverLabel(v: Voucher) = approverRoleFor(v.type, v.creatorRole)?.label() ?: "-"

    /** حساب مبلغ سند المياه تلقائياً وفق إعدادات البئر وطريقة البيع. */
    fun calculateWaterVoucherTotal(well: Well?, qty: Int, durationUnits: Int = 1): Long {
        if (well == null || qty <= 0) return 0L
        val dur = durationUnits.coerceAtLeast(1)
        return when (well.saleMethod) {
            SaleMethod.QUANTITY -> well.pricePerUnit * qty
            SaleMethod.TIME -> well.pricePerUnit * dur
            SaleMethod.MIXED -> well.pricePerUnit * qty * dur
        }
    }

    /**
     * دورة أمين الصندوق المتكاملة من الصفحة نفسها:
     * إنشاء السند + التحقق من اكتمال البيانات + الاعتماد الفوري + التحويل لقائمة الضخ — دون تسجيل أي قبض نقدي تلقائي.
     */
    fun createAndApproveWaterVoucher(
        type: VoucherType = VoucherType.WATER,
        beneficiaryId: String?,
        beneficiaryName: String,
        method: PaymentMethod,
        qtyText: String,
        durationText: String = "1",
        discountText: String = "0",
        notes: String = "",
        linkedVoucherId: String? = null,
        partialPaidText: String = ""
    ): Result<Voucher> {
        val wid = wellId ?: return Result.failure(IllegalStateException("اختر البئر"))
        val check = checkCreateVoucher(state.value, session?.userId ?: "", role, wid, type)
        if (check is PolicyResult.Denied) return Result.failure(IllegalStateException(check.reason))
        if (type.category() != VoucherCategory.WATER_SALE) {
            return Result.failure(IllegalStateException("هذه الدورة لسندات المياه فقط"))
        }
        guard(Res.WATER_VOUCHER, Cap.CREATE, wid)?.let { return Result.failure(IllegalStateException(it)) }
        guard(Res.WATER_VOUCHER, Cap.APPROVE, wid)?.let { return Result.failure(IllegalStateException(it)) }

        val linkedBase = if (linkedVoucherId != null) {
            if (type != VoucherType.INCREASE) {
                return Result.failure(IllegalStateException("الربط بسند سابق متاح لسندات الزيادة الموثقة فقط"))
            }
            val base = state.value.vouchers.firstOrNull { it.id == linkedVoucherId && it.wellId == wid }
                ?: return Result.failure(IllegalStateException("السند الأصلي غير موجود في هذا البئر"))
            if (base.type.category() != VoucherCategory.WATER_SALE ||
                base.status !in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
            ) {
                return Result.failure(IllegalStateException("سند الزيادة المستقل يُربط بسند مياه معتمد فقط"))
            }
            if (state.value.isConsolidatedIncrease(base)) {
                return Result.failure(IllegalStateException("لا يمكن ربط سند زيادة بسند زيادة مُرحّل — اربطه بالسند الأصلي"))
            }
            base
        } else null

        val well = state.value.wells.firstOrNull { it.id == wid }
            ?: return Result.failure(IllegalStateException("بيانات البئر غير متوفرة"))
        if (beneficiaryName.isBlank()) return Result.failure(IllegalStateException("أدخل اسم المستفيد أو اختره من القائمة"))
        val qty = qtyText.toIntOrNull() ?: return Result.failure(IllegalStateException("أدخل كمية صحيحة"))
        if (qty <= 0 || qty > 9999) return Result.failure(IllegalStateException("الكمية يجب أن تكون بين 1 و 9999"))
        val duration = durationText.toIntOrNull()?.coerceIn(1, 9999) ?: 1
        val rawTotal = calculateWaterVoucherTotal(well, qty, duration)
        if (rawTotal <= 0L) return Result.failure(IllegalStateException("سعر الوحدة في إعدادات البئر غير صحيح"))
        val discount = parseMoney(discountText)
        if (discount < 0L || discount >= rawTotal) {
            return Result.failure(IllegalStateException("الخصم يجب أن يكون أقل من إجمالي السند"))
        }
        val netAmount = (rawTotal - discount).coerceAtLeast(0L)
        // النقدي والجزئي يسجلان المبلغ الذي أدخله أمين الصندوق قبل الاعتماد.
        // ترك الحقل فارغاً في استدعاءات API القديمة يحافظ على توافق الاختبارات والعملاء السابقين؛
        // واجهة إنشاء السند تتحقق من إدخال المبلغ صراحةً قبل استدعاء هذه الدالة.
        val initialPaid = when (method) {
            PaymentMethod.CASH -> if (partialPaidText.isBlank()) netAmount else parseMoney(partialPaidText)
            PaymentMethod.DEFERRED -> 0L
            PaymentMethod.PARTIAL -> parseMoney(partialPaidText)
        }
        if (initialPaid < 0L || initialPaid > netAmount) {
            return Result.failure(IllegalStateException("المبلغ المدفوع يجب أن يكون بين صفر وصافي السند"))
        }
        if (method == PaymentMethod.PARTIAL && (initialPaid <= 0L || initialPaid >= netAmount)) {
            return Result.failure(IllegalStateException("في الدفع الجزئي أدخل مبلغاً أكبر من صفر وأقل من صافي السند"))
        }

        val id = uid("V")
        val now = nowMillis()
        val actorId = session?.userId ?: "-"
        val executionId = "EX-$id"
        var createdVoucher: Voucher? = null
        val baseRef = linkedBase?.let { " · مرجع السند الأصلي: ${it.number} (${it.id})" } ?: ""

        val ok = repo.transactGuarded(VoucherExecution.keyFor(id), state.value.actor(), Res.WATER_VOUCHER, Cap.APPROVE, wid) { s ->
            val (no, counters) = nextNo(well.code, type.name, s.counters, s)
            val detail = buildString {
                append("الطريقة: ${well.saleMethod.label()}")
                if (well.saleMethod != SaleMethod.QUANTITY) append(" · المدة: $duration")
                if (notes.isNotBlank()) append(" · ${notes.trim()}")
            }
            val approvalNote = "اعتماد أمين الصندوق: $actorName ($actorId) · تاريخ الاعتماد: ${formatTime(now)}$baseRef · المدفوع عند الاعتماد: ${formatMoney(initialPaid)} · المتبقي: ${formatMoney(netAmount - initialPaid)}"
            val execNote = if (linkedBase != null) {
                "ربط وتحديث السند الأصلي ${linkedBase.number} وإتاحة الزيادة للتشغيل والتوزيع والحسابات"
            } else {
                "تفعيل السند مباشرة للتشغيل والتوزيع والحسابات (دون إسناد مدير)"
            }
            val v = Voucher(
                id = id, number = no, wellId = wid, orgId = well.orgId, type = type,
                beneficiaryId = beneficiaryId, beneficiaryName = beneficiaryName.trim(),
                amount = rawTotal, paidAmount = initialPaid, discount = discount,
                currency = well.currency, paymentMethod = method,
                requestedQty = qty, unit = well.unitName, priceSnapshot = well.pricePerUnit,
                energy = well.energy, saleMethod = well.saleMethod,
                status = VoucherStatus.APPROVED,
                approvedBy = actorName, approvedAt = now,
                createdBy = actorId, createdByName = actorName, createdAt = now,
                wellName = well.name, wellCode = well.code, managerName = well.managerName,
                notes = detail, linkedVoucherId = linkedVoucherId,
                creatorRole = role, requiredApproverRole = Role.TREASURER,
                approverId = actorId, approverName = actorName, approverRole = role,
                executionId = executionId, executedAt = now, effectAmount = 0L,
                operationId = "OP-$id",
                auditTrail = listOf(
                    VoucherAudit(VoucherAction.CREATED, actorId, actorName, role, now, VoucherStatus.PENDING, 0L,
                        "إنشاء ${type.label()} · ${moneyWithCurrency(rawTotal, well.currency)} · $qty ${well.unitName}$baseRef"),
                    VoucherAudit(VoucherAction.APPROVED, actorId, actorName, role, now, VoucherStatus.APPROVED, 0L,
                        approvalNote),
                    VoucherAudit(VoucherAction.EXECUTED, actorId, actorName, role, now, VoucherStatus.APPROVED, 0L,
                        execNote)
                )
            )
            createdVoucher = v
            val initialPayment = if (initialPaid > 0L) listOf(Payment(
                id = uid("PAY"), number = uid("RC"), wellId = wid, voucherId = id,
                beneficiaryId = beneficiaryId, amount = initialPaid, currency = well.currency,
                method = method, kind = PaymentKind.INITIAL, beforeApproval = true,
                createdBy = actorId, createdByName = actorName, createdAt = now,
                note = "دفعة عند إنشاء واعتماد سند المياه $no", operationId = "OP-$id"
            )) else emptyList()
            val rawNext = s.copy(
                vouchers = (s.vouchers + v).distinctBy { it.id },
                payments = s.payments + initialPayment,
                counters = counters,
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    s, "Voucher", id, "CREATE_AND_APPROVE", wid, now, s.session?.deviceId.orEmpty(), VoucherExecution.keyFor(id)
                ),
                notifications = s.notifications + notify(
                    if (linkedBase != null) "اعتماد سند زيادة وتحديث ${linkedBase.number}" else "سند مياه معتمد جاهز للتشغيل والتوزيع",
                    "$no · ${v.beneficiaryName} · $qty ${well.unitName}$baseRef",
                    listOf(Role.OPERATOR, Role.DISTRIBUTOR, Role.ACCOUNTANT, Role.MANAGER),
                    linkedVoucherId ?: id
                ),
                audit = s.audit + AuditEntry(
                    id = uid("A"),
                    actorId = actorId,
                    actorName = actorName,
                    action = if (linkedBase != null) "إنشاء واعتماد سند زيادة وربطه بالأصل" else "إنشاء واعتماد سند مياه",
                    entity = type.label(),
                    entityId = id,
                    wellId = wid,
                    at = now,
                    details = "$no · المعتمد: $actorName ($actorId) · تاريخ الاعتماد: ${formatTime(now)}$baseRef · ${moneyWithCurrency(rawTotal, well.currency)} · معتمد · المدفوع ${formatMoney(initialPaid)} · المتبقي ${formatMoney(netAmount - initialPaid)}",
                    actorRole = role?.name,
                    result = "نجاح"
                )
            )
            VoucherExecution.propagateIncreaseToBase(rawNext, v, actorId, actorName, role, now)
        }
        val finalVoucher = createdVoucher
        return if (ok && finalVoucher != null) {
            _selectedVoucherId.value = finalVoucher.id
            Result.success(finalVoucher)
        } else {
            Result.failure(IllegalStateException("تعذّر حفظ واعتماد السند"))
        }
    }

    /**
     * إصدار سند زيادة موثق ومستقل مرتبط بسند مياه معتمد دون تعديل السند الأصلي مباشرة.
     */
    fun createAndApproveIncreaseVoucher(
        baseVoucherId: String,
        additionalQtyText: String,
        durationText: String = "1",
        method: PaymentMethod = PaymentMethod.CASH,
        reason: String
    ): Result<Voucher> {
        val wid = wellId ?: return Result.failure(IllegalStateException("اختر البئر"))
        val base = state.value.vouchers.firstOrNull { it.id == baseVoucherId && it.wellId == wid }
            ?: return Result.failure(IllegalStateException("السند الأصلي غير موجود"))
        val qty = additionalQtyText.toIntOrNull()
            ?: return Result.failure(IllegalStateException("أدخل كمية إضافية صحيحة"))
        val check = checkIncreaseVoucher(state.value, base, state.value.actor(), qty, reason)
        if (check is PolicyResult.Denied) {
            guard(Res.WATER_VOUCHER, Cap.CREATE, wid)
            return Result.failure(IllegalStateException(check.reason))
        }
        return createAndApproveWaterVoucher(
            type = VoucherType.INCREASE,
            beneficiaryId = base.beneficiaryId,
            beneficiaryName = base.beneficiaryName,
            method = method,
            qtyText = qty.toString(),
            durationText = durationText,
            discountText = "0",
            notes = "زيادة موثقة على ${base.number}: ${reason.trim()}",
            linkedVoucherId = base.id
        )
    }

    /** الإنشاء: سند المياه لأمين الصندوق فقط، والسندات المالية للمدير أو المحاسب. */
    fun createVoucher(
        type: VoucherType, beneficiaryId: String?, beneficiaryName: String, amountText: String,
        method: PaymentMethod, paidText: String, qtyText: String, notes: String,
        supplierId: String? = null, supplierName: String = "", itemName: String = "",
        itemUnit: String = "", itemQty: Int = 0, receivedQty: Int = 0,
        settlementDirection: Int = 1, invoiceNumber: String = "",
        attachments: List<String> = emptyList()
    ): String? {
        val wid = wellId ?: return "اختر البئر"
        val check = checkCreateVoucher(state.value, session?.userId ?: "", role, wid, type)
        if (check is PolicyResult.Denied) return check.reason
        guard(if (type.category() == VoucherCategory.WATER_SALE) Res.WATER_VOUCHER else Res.FINANCIAL_VOUCHER,
            Cap.CREATE, wid)?.let { return it }
        val well = currentWell ?: return "بيانات البئر غير متوفرة"
        val amount = parseMoney(amountText)
        if (amount <= 0) return "أدخل مبلغًا صحيحًا"
        val isWater = type.category() == VoucherCategory.WATER_SALE
        if (isWater && beneficiaryName.isBlank()) return "أدخل اسم المستفيد أو اختره من القائمة"
        val qty = qtyText.toIntOrNull()?.coerceIn(1, 9999) ?: return "أدخل كمية صحيحة"
        val id = uid("V")
        val now = nowMillis()
        val reqRole = approverRoleFor(type, role)
        repo.mutate { s ->
            val (no, counters) = nextNo(well.code, type.name, s.counters, s)
            val v = Voucher(
                id = id, number = no, wellId = wid, orgId = well.orgId, type = type,
                beneficiaryId = beneficiaryId, beneficiaryName = beneficiaryName.trim(),
                amount = amount, paidAmount = 0L, currency = well.currency, paymentMethod = method,
                requestedQty = qty, unit = if (isWater) well.unitName else itemUnit,
                priceSnapshot = well.pricePerUnit, energy = well.energy, saleMethod = well.saleMethod,
                status = VoucherStatus.PENDING, createdBy = session?.userId ?: "-",
                createdByName = actorName, createdAt = now, wellName = well.name,
                wellCode = well.code, managerName = well.managerName, notes = notes,
                maxSessions = qty.coerceIn(1, 9999), creatorRole = role,
                requiredApproverRole = reqRole,
                auditTrail = listOf(VoucherAudit(VoucherAction.CREATED, session?.userId ?: "-",
                    actorName, role, now, VoucherStatus.PENDING, 0L,
                    "النوع ${type.label()} · المبلغ ${moneyWithCurrency(amount, well.currency)}")),
                supplierId = supplierId, supplierName = supplierName, itemName = itemName,
                itemQty = itemQty, itemUnit = itemUnit, receivedQty = receivedQty,
                settlementDirection = settlementDirection, invoiceNumber = invoiceNumber,
                attachments = attachments,
                operationId = "OP-$id"
            )
            val initialPayment = paymentsOnVoucherCreation(v)
            s.copy(
                vouchers = s.vouchers + v, payments = s.payments + initialPayment, counters = counters,
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    s, "Voucher", id, "CREATE", wid, now, s.session?.deviceId.orEmpty(), id
                ),
                notifications = s.notifications + notify("سند بانتظار اعتماد الطرف المخول", no,
                    listOfNotNull(reqRole), id),
                audit = s.audit + audit("إنشاء سند", type.label(), id,
                    "$no · ${moneyWithCurrency(amount, well.currency)} · بلا قبض نقدي · المعتمد المطلوب ${reqRole?.label() ?: "-"}", wid)
            )
        }
        return repo.lastStorageError.value?.let { "تعذر حفظ السند: رقم السند مكرر أو البيانات غير صالحة" }
    }

    /** السندات المالية والإدارية: إنشاء موحّد مع تحديد المعتمد الإلزامي. */
    fun createFinancialVoucher(
        type: VoucherType, amountText: String, subject: String, method: PaymentMethod,
        supplierId: String? = null, supplierName: String = "", itemName: String = "",
        itemUnit: String = "", itemQty: Int = 0, receivedQty: Int = 0,
        beneficiaryId: String? = null, settlementDirection: Int = 1,
        invoiceNumber: String = "", notes: String = "", attachments: List<String> = emptyList()
    ): String? {
        if (type.category() != VoucherCategory.FINANCIAL_ADMIN) return "استخدم إنشاء سند المياه"
        return createVoucher(type, beneficiaryId, subject, amountText, method, "", "1", notes,
            supplierId, supplierName, itemName, itemUnit, itemQty, receivedQty,
            settlementDirection, invoiceNumber, attachments = attachments)
    }

    /** الاعتماد = التنفيذ الذري. */
    fun approveVoucher(id: String): String? {
        val v = state.value.vouchers.firstOrNull { it.id == id && it.wellId == wellId }
            ?: return "السند غير موجود في البئر الحالي"
        val res = if (v.type.category() == VoucherCategory.WATER_SALE) Res.WATER_VOUCHER else Res.FINANCIAL_VOUCHER
        guard(res, Cap.APPROVE, v.wellId)?.let { return it }
        val actor = state.value.actor()
        val outcome = VoucherExecution.apply(state.value, id, actor.id, actor.name, actor.role, nowMillis())
        if (outcome is ExecutionOutcome.Denied) return outcome.reason
        val next = (outcome as ExecutionOutcome.Success).state
        val ok = repo.transactGuarded(VoucherExecution.keyFor(id), actor, res, Cap.APPROVE, v.wellId) { next }
        if (!ok) return "منع التكرار: تم تنفيذ هذا السند مسبقاً"
        return null
    }

    fun cancelVoucher(id: String, reason: String = ""): String? {
        val v = state.value.vouchers.firstOrNull { it.id == id && it.wellId == wellId } ?: return "السند غير موجود"
        val check = checkCancelVoucher(state.value, v, state.value.actor())
        if (check is PolicyResult.Denied) {
            if (v.status != VoucherStatus.PENDING) {
                repo.mutate { s ->
                    s.copy(audit = s.audit + audit("محاولة إلغاء سند معتمد", v.type.label(), id,
                        "${v.number} · ${check.reason}", v.wellId).copy(result = "مرفوض"))
                }
            }
            return check.reason
        }
        guard(if (v.type.category() == VoucherCategory.WATER_SALE) Res.WATER_VOUCHER else Res.FINANCIAL_VOUCHER, Cap.ARCHIVE, v.wellId)?.let { return it }
        val now = nowMillis()
        repo.mutate { s ->
            s.copy(
                vouchers = s.vouchers.map {
                    if (it.id == id) recordVoucherChange(it, VoucherAction.CANCELLED,
                        session?.userId ?: "-", actorName, role, now, VoucherStatus.CANCELLED,
                        reason.ifBlank { "إلغاء السند" }) else it
                },
                audit = s.audit + audit("إلغاء سند", "سند", id, "${v.number} · $reason", v.wellId)
            )
        }
        return null
    }

    fun modifyVoucher(id: String, newAmountText: String, newNotes: String): String? {
        val initial = state.value.vouchers.firstOrNull { it.id == id && it.wellId == wellId }
            ?: return "السند غير موجود"
        val initialCheck = checkModifyVoucher(state.value, initial, state.value.actor())
        if (initialCheck is PolicyResult.Denied) return initialCheck.reason
        guard(
            if (initial.type.category() == VoucherCategory.WATER_SALE) Res.WATER_VOUCHER else Res.FINANCIAL_VOUCHER,
            Cap.EDIT, initial.wellId
        )?.let { return it }
        val amount = parseMoney(newAmountText)
        if (amount <= 0L) return "أدخل مبلغًا صحيحًا"
        val now = nowMillis()
        var failure: String? = null
        repo.mutate { current ->
            val latest = current.vouchers.firstOrNull { it.id == id && it.wellId == initial.wellId }
            if (latest == null) {
                failure = "السند غير موجود"
                current
            } else {
                // Re-check against the latest state inside the serialized mutation.
                val check = checkModifyVoucher(current, latest, current.actor())
                if (check is PolicyResult.Denied) {
                    failure = check.reason
                    current.copy(audit = current.audit + audit(
                        "محاولة تعديل سند بعد الاعتماد", latest.type.label(), id,
                        "${latest.number} · ${check.reason}", latest.wellId
                    ).copy(result = "مرفوض"))
                } else {
                    current.copy(
                        vouchers = current.vouchers.map {
                            if (it.id == id) recordVoucherChange(
                                it, VoucherAction.MODIFIED, session?.userId ?: "-",
                                actorName, role, now, it.status,
                                "من ${formatMoney(it.amount)} إلى ${formatMoney(amount)}"
                            ).copy(amount = amount, notes = newNotes) else it
                        },
                        audit = current.audit + audit("تعديل سند معلق", "سند", id, latest.number, latest.wellId)
                    )
                }
            }
        }
        return failure ?: repo.lastStorageError.value
    }

    fun assignOperator(id: String, operatorId: String): String? {
        val v = state.value.vouchers.firstOrNull { it.id == id && it.wellId == wellId } ?: return "السند غير موجود"
        guard(Res.TASK, Cap.ASSIGN, v.wellId)?.let { return it }
        if (!can(Perm.ASSIGN_OPERATOR)) return "إسناد المشغّل للمدير فقط"
        if (v.type.category() != VoucherCategory.WATER_SALE) return "الإسناد لسندات المياه فقط"
        if (v.status != VoucherStatus.APPROVED) return "يُسند السند بعد اعتماده"
        val name = state.value.users.firstOrNull { it.id == operatorId }?.name ?: return "المشغّل غير موجود"
        val now = nowMillis()
        repo.mutate { s -> s.copy(vouchers = s.vouchers.map {
            if (it.id == id) recordVoucherChange(it, VoucherAction.ASSIGNED,
                session?.userId ?: "-", actorName, role, now, it.status, name)
                .copy(assignedOperatorId = operatorId, assignedOperatorName = name) else it
        }, audit = s.audit + audit("إسناد مشغّل", "سند", id, "${v.number} · $name", v.wellId)) }
        return null
    }

    /** تسوية المتبقي أو الدين عبر سند قبض مستقل — لا يتجاوز المتبقي ولا يسجّل تحصيلاً وهمياً. */
    fun payRemainingVoucher(id: String, amountText: String): String? {
        val wid = wellId ?: return "اختر البئر"
        guard(Res.FUND, Cap.COLLECT, wid)?.let { return it }
        if (!(can(Perm.PAY_REMAINING) || can(Perm.COLLECT))) return "تسوية المتبقي لأمين الصندوق المخول فقط"
        val amount = parseMoney(amountText)
        if (amount <= 0L) return "أدخل مبلغاً صحيحاً"
        val actor = state.value.actor()
        var failure: String? = null
        repo.mutate { current ->
            val v = current.vouchers.firstOrNull { it.id == id && it.wellId == wid }
            if (v == null) {
                failure = "السند غير موجود"
                current
            } else if (v.status !in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED)) {
                failure = "التحصيل اللاحق متاح للسند المعتمد فقط"
                current
            } else if (v.remaining <= 0L) {
                failure = "لا يوجد متبقي على هذا السند"
                current
            } else {
                val receiptNo = v.number + "-R" + (current.payments.count { it.voucherId == id } + 1)
                val outcome = ReceiptExecution.apply(
                    current, wid, actor, id, v.beneficiaryId, amount, receiptNo, nowMillis()
                )
                if (outcome is ReceiptOutcome.Success) outcome.state
                else {
                    failure = (outcome as ReceiptOutcome.Denied).reason
                    current
                }
            }
        }
        return failure ?: repo.lastStorageError.value
    }

    /** تحصيل مديونية مستفيد واحدة وتوزيعها على أقدم سنداته أولاً. */
    fun collectBeneficiaryDebt(beneficiaryId: String, amountText: String, receiptNo: String): String? {
        if (role != Role.TREASURER || !can(Perm.COLLECT)) return "تحصيل المديونية متاح لأمين الصندوق فقط"
        val wid = wellId ?: return "اختر البئر"
        guard(Res.FUND, Cap.COLLECT, wid)?.let { return it }
        val amount = parseMoney(amountText)
        if (amount <= 0L) return "أدخل مبلغاً صحيحاً"
        val normalizedReceipt = receiptNo.trim()
        if (normalizedReceipt.isBlank()) return "أدخل رقم إيصال التحصيل"
        val actor = state.value.actor()
        var failure: String? = null
        repo.mutate { current ->
            val outcome = ReceiptExecution.applyAcrossBeneficiary(
                current, wid, actor, beneficiaryId, amount, normalizedReceipt, nowMillis()
            )
            if (outcome is ReceiptOutcome.Success) outcome.state
            else {
                failure = (outcome as ReceiptOutcome.Denied).reason
                current
            }
        }
        return failure ?: repo.lastStorageError.value
    }


    /** تسجيل دفعة عامة: تحديد المستفيد أو السند أو المورد أو عملية الشراء. */
    fun recordPayment(voucherId: String?, beneficiaryId: String?, supplierId: String?, purchaseId: String?, expenseId: String?, amountText: String, note: String): String? {
        guard(Res.FUND, Cap.EXECUTE)?.let { return it }
        val amount = parseMoney(amountText)
        if (amount <= 0) return "أدخل مبلغًا صحيحًا"
        val wid = wellId ?: return "اختر البئر"
        val s = state.value
        val v = voucherId?.let { id -> s.vouchers.firstOrNull { it.id == id && it.wellId == wid } }
        val purchase = purchaseId?.let { id -> s.purchases.firstOrNull { it.id == id && it.wellId == wid } }
        val expense = expenseId?.let { id -> s.expenses.firstOrNull { it.id == id && it.wellId == wid } }
        if (v != null) {
            if (v.type.category() == VoucherCategory.WATER_SALE) {
                if (v.status !in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)) {
                    return "لا يُسجّل تحصيل لسند مياه غير معتمد — اعتمد السند أولاً ثم أصدر سند قبض مستقل"
                }
                return payRemainingVoucher(v.id, amountText)
            }
            if (v.status != VoucherStatus.APPROVED && v.status != VoucherStatus.EXECUTED) {
                return "لا يُسجّل صرف أو دفعة لسند غير معتمد"
            }
            if (v.type == VoucherType.DISBURSEMENT || v.type == VoucherType.PURCHASE) {
                if (v.approverId.isNullOrBlank() || v.coApproverId.isNullOrBlank() || v.approverId == v.coApproverId) {
                    return "التوقيعان المستقلان (المدير والمحاسب) مطلوبان قبل أي صرف مالي"
                }
                if (s.executedTransactionIds.contains(VoucherExecution.disburseKey(v.id))) {
                    return "تم تنفيذ صرف هذا السند مسبقاً — يُمنع التكرار"
                }
            }
            if (!(can(Perm.PAY_REMAINING) || can(Perm.COLLECT) || can(Perm.DISBURSE))) {
                return "تسوية المتبقي لأمين الصندوق المخول فقط"
            }
            if (amount > v.remaining) return "المبلغ أكبر من المتبقي"
        } else if (purchase != null) {
            if (!(can(Perm.PAY_REMAINING) || can(Perm.DISBURSE))) return "الدفع اللاحق للمشتريات لأمين الصندوق المخول فقط"
            if (purchase.status != DocStatus.APPROVED && purchase.status != DocStatus.EXECUTED) return "الشراء غير معتمد اعتمادًا مزدوجًا"
            val mAp = purchase.managerApproval; val aAp = purchase.accountantApproval
            if (mAp == null || aAp == null || mAp.userId == aAp.userId || mAp.userId == purchase.createdBy || aAp.userId == purchase.createdBy) {
                return "موافقتا المدير والمحاسب المستقلتان مطلوبتان قبل الدفع"
            }
            if (purchase.voucherId != null && s.executedTransactionIds.contains(VoucherExecution.disburseKey(purchase.voucherId))) {
                return "تم صرف هذه المشتريات مسبقاً — يُمنع التكرار"
            }
            if (amount > purchase.remaining) return "المبلغ أكبر من المتبقي"
        } else if (expense != null) {
            if (!(can(Perm.DISBURSE) || can(Perm.PAY_REMAINING))) return "لا تملك صلاحية الصرف"
            if (expense.status != DocStatus.APPROVED && expense.status != DocStatus.EXECUTED) return "المصروف غير معتمد"
            val mAp = expense.managerApproval; val aAp = expense.accountantApproval
            if (mAp == null || aAp == null || mAp.userId == aAp.userId || mAp.userId == expense.createdBy || aAp.userId == expense.createdBy) {
                return "موافقتا المدير والمحاسب المستقلتان مطلوبتان قبل الصرف"
            }
            if (expense.voucherId != null && s.executedTransactionIds.contains(VoucherExecution.disburseKey(expense.voucherId))) {
                return "تم صرف هذا المصروف مسبقاً — يُمنع التكرار"
            }
            if (amount > expense.remaining) return "المبلغ أكبر من المتبقي"
        } else if (!can(Perm.RECORD_PAYMENT)) return "لا تملك صلاحية تسجيل دفعة"
        repo.mutate { st ->
            val p = Payment(uid("P"), uid("PAY"), wid, voucherId = voucherId, beneficiaryId = beneficiaryId,
                supplierId = supplierId, purchaseId = purchaseId, expenseId = expenseId,
                amount = amount, currency = currentWell?.currency ?: Currency.YER,
                method = PaymentMethod.CASH, kind = when {
                    purchase != null -> PaymentKind.PURCHASE
                    expense != null -> PaymentKind.EXPENSE
                    supplierId != null -> PaymentKind.SUPPLIER
                    v != null -> PaymentKind.REMAINING
                    else -> PaymentKind.COLLECTION
                },
                beforeApproval = false, createdBy = session?.userId ?: "-",
                createdByName = actorName, createdAt = nowMillis(), note = note)
            var vouchers = st.vouchers
            if (v != null) vouchers = vouchers.map { if (it.id == v.id) it.copy(paidAmount = it.paidAmount + amount) else it }
            var purchases = st.purchases
            if (purchase != null) purchases = purchases.map { if (it.id == purchase.id) it.copy(paid = it.paid + amount) else it }
            var expenses = st.expenses
            if (expense != null) expenses = expenses.map { if (it.id == expense.id) it.copy(paid = it.paid + amount) else it }
            val linkedVId = v?.id ?: purchase?.voucherId ?: expense?.voucherId
            val fullyPaid = when {
                v != null -> v.paidAmount + amount >= (v.amount - v.discount)
                purchase != null -> purchase.paid + amount >= purchase.amount
                expense != null -> expense.paid + amount >= expense.amount
                else -> false
            }
            val nextExecuted = if (fullyPaid && linkedVId != null) {
                st.executedTransactionIds + VoucherExecution.disburseKey(linkedVId)
            } else st.executedTransactionIds
            st.copy(vouchers = vouchers, purchases = purchases, expenses = expenses, payments = st.payments + p,
                executedTransactionIds = nextExecuted,
                audit = st.audit + audit("تسجيل دفعة", "دفعة", p.id, note, wid))
        }
        return null
    }

    /* --------------------------------- الضخ ---------------------------------- */
    fun pumpingSessions(voucherId: String) = state.value.pumpingSessions.filter { it.voucherId == voucherId && it.wellId == wellId }.sortedBy { it.seq }
    fun pumpableVouchers() = pumpableVouchersFor(state.value, role, session?.userId, wellId)

    fun addPumpingSession(
        voucherId: String, qtyText: String, meterBefore: String, meterAfter: String, note: String,
        durationText: String = "", fuelText: String = "", kwhText: String = "",
        solarText: String = "", generatorHoursText: String = "", energySource: String = "",
        stopReason: String = ""
    ): String? {
        val v = state.value.vouchers.firstOrNull { it.id == voucherId && it.wellId == wellId }
            ?: return "السند غير موجود"
        val pumpingCheck = checkPumpingPermission(state.value, state.value.actor(), v)
        if (pumpingCheck is PolicyResult.Denied) {
            guard(Res.PUMPING, Cap.EXECUTE, v.wellId)
            return pumpingCheck.reason
        }
        val qty = qtyText.toIntOrNull() ?: return "أدخل كمية صحيحة"
        val actor = state.value.actor()
        val tech = PumpingTechnical(meterBefore, meterAfter, energySource,
            durationText.toLongOrNull() ?: 0L, parseMoney(fuelText), parseMoney(kwhText),
            solarText, generatorHoursText.toLongOrNull() ?: 0L, stopReason, note)
        val outcome = PumpingExecution.record(state.value, actor, v, qty, tech, nowMillis())
        if (outcome is PumpingOutcome.Denied) return outcome.reason
        val next = (outcome as PumpingOutcome.Success).state
        val ok = repo.transactGuarded(PumpingExecution.completeKey(outcome.sessionId), actor,
            Res.PUMPING, Cap.EXECUTE, v.wellId) { next }
        return if (ok) null else repo.lastStorageError.value ?: "رُفض تسجيل الجلسة أو سُجّلت مسبقاً"
    }

    /** بدء عملية ضخ مستقلة (تُنهى لاحقاً بـ completePumping). */
    fun startPumping(voucherId: String, meterBefore: String, energySource: String): String? {
        val v = state.value.vouchers.firstOrNull { it.id == voucherId && it.wellId == wellId }
            ?: return "السند غير موجود"
        val check = checkPumpingPermission(state.value, state.value.actor(), v)
        if (check is PolicyResult.Denied) return check.reason
        val actor = state.value.actor()
        val outcome = PumpingExecution.start(state.value, actor, v,
            PumpingTechnical(meterBefore = meterBefore, energySource = energySource), nowMillis())
        if (outcome is PumpingOutcome.Denied) return outcome.reason
        val success = outcome as PumpingOutcome.Success
        repo.mutate { success.state }
        repo.lastStorageError.value?.let { return it }
        _runningSessionId.value = success.sessionId
        return null
    }

    fun pausePumping(sessionId: String, reason: String): String? {
        guard(Res.PUMPING, Cap.EXECUTE)?.let { return it }
        val outcome = PumpingExecution.pause(state.value, state.value.actor(), sessionId, reason, nowMillis())
        if (outcome is PumpingOutcome.Denied) return outcome.reason
        repo.mutate { (outcome as PumpingOutcome.Success).state }
        return repo.lastStorageError.value
    }

    fun resumePumping(sessionId: String): String? {
        guard(Res.PUMPING, Cap.EXECUTE)?.let { return it }
        val outcome = PumpingExecution.resume(state.value, state.value.actor(), sessionId, nowMillis())
        if (outcome is PumpingOutcome.Denied) return outcome.reason
        repo.mutate { (outcome as PumpingOutcome.Success).state }
        return repo.lastStorageError.value
    }

    /** إنهاء الجلسة: الكمية المنفذة فقط + المتبقي + القراءات + سبب التوقف + بيانات الطاقة. */
    fun completePumping(sessionId: String, qtyText: String, meterAfter: String,
                        durationText: String, fuelText: String, kwhText: String,
                        solarText: String, generatorHoursText: String,
                        stopReason: String, note: String): String? {
        guard(Res.PUMPING, Cap.EXECUTE)?.let { return it }
        val qty = qtyText.toIntOrNull() ?: return "أدخل كمية صحيحة"
        val actor = state.value.actor()
        val tech = PumpingTechnical(meterAfter = meterAfter, durationMinutes = durationText.toLongOrNull() ?: 0L,
            fuelLiters = parseMoney(fuelText), energyKwh = parseMoney(kwhText), solarReading = solarText,
            generatorHours = generatorHoursText.toLongOrNull() ?: 0L, stopReason = stopReason, note = note)
        val outcome = PumpingExecution.complete(state.value, actor, sessionId, qty, tech, nowMillis())
        if (outcome is PumpingOutcome.Denied) return outcome.reason
        val next = (outcome as PumpingOutcome.Success).state
        val ok = repo.transactGuarded(PumpingExecution.completeKey(sessionId), actor,
            Res.PUMPING, Cap.EXECUTE, wellId) { next }
        if (ok) _runningSessionId.value = null
        return if (ok) null else repo.lastStorageError.value ?: "رُفض الإنهاء أو أُنهيت الجلسة مسبقاً"
    }

    val runningSessionId: StateFlow<String?> = _runningSessionId
    fun runningSessions() = state.value.pumpingSessions.filter {
        it.wellId == wellId && (it.status == "RUNNING" || it.status == "PAUSED") && it.operatorId == session?.userId
    }
    fun equipmentStatuses() = state.value.equipmentStatuses.filter { it.wellId == wellId }
    fun operationReports() = state.value.operationReports.filter { it.wellId == wellId }

    fun setEquipmentStatus(name: String, status: String, note: String): String? {
        guard(Res.EQUIPMENT, Cap.CREATE)?.let { return it }
        if (name.isBlank() || status.isBlank()) return "أدخل اسم المعدة وحالتها"
        val wid = wellId ?: return "اختر البئر"; val actor = state.value.actor(); val id = uid("EQ")
        repo.mutate { st -> st.copy(
            equipmentStatuses = st.equipmentStatuses + EquipmentStatus(id, wid, name.trim(),
                status.trim(), note, actor.id, actor.name, nowMillis()),
            audit = st.audit + audit("تسجيل حالة المعدات", status.trim(), id, name.trim(), wid)) }
        return null
    }

    fun reportFault(description: String): String? {
        guard(Res.MAINTENANCE, Cap.CREATE)?.let { return it }
        return recordFault("عطل", description)
    }

    fun requestMaintenance(description: String): String? {
        guard(Res.MAINTENANCE, Cap.CREATE)?.let { return it }
        return recordFault("طلب صيانة", description)
    }

    /** تسجيل الكمية المتبقية كأثر موثق دون اعتبارها منفذة. */
    fun recordRemaining(voucherId: String, note: String): String? {
        guard(Res.PUMPING, Cap.CREATE)?.let { return it }
        val v = state.value.vouchers.firstOrNull { it.id == voucherId && it.wellId == wellId }
            ?: return "السند غير موجود"
        val actor = state.value.actor(); val now = nowMillis()
        repo.mutate { st -> st.copy(
            vouchers = st.vouchers.map { if (it.id == voucherId) it.copy(
                auditTrail = it.auditTrail + VoucherAudit(VoucherAction.REMAINING, actor.id,
                    actor.name, actor.role, now, it.status, 0L,
                    "المتبقي ${it.pumpRemaining} ${it.unit} · ${note.ifBlank { "تسجيل متبقي" }}")) else it },
            audit = st.audit + audit("تسجيل الكمية المتبقية", v.type.label(), voucherId,
                "المتبقي ${v.pumpRemaining} ${v.unit} — لم تُعتبر منفذة", v.wellId)) }
        return null
    }

    /** إرسال تقرير تشغيل محسوب من جلسات الضخ الفعلية. */
    fun submitOperationReport(period: String): String? {
        guard(Res.REPORT, Cap.SUBMIT)?.let { return it }
        val wid = wellId ?: return "اختر البئر"
        val data = OperationReports.build(state.value, wid)
        val actor = state.value.actor(); val id = uid("OPR")
        repo.mutate { st -> st.copy(
            operationReports = st.operationReports + OperationReport(id, wid, period, data.lines,
                data.sessions, data.totalQty, data.totalMinutes, actor.id, actor.name, nowMillis()),
            pumpingSessions = st.pumpingSessions.map { if (it.wellId == wid && it.status != "RUNNING") it.copy(reportSent = true) else it },
            audit = st.audit + audit("إرسال تقرير التشغيل", "تقرير", id,
                "$period · ${data.sessions} جلسة · ${data.totalQty} وحدة", wid)) }
        return null
    }

    fun readyForDeliveryVouchers() = readyForDeliveryVouchersFor(state.value, role, session?.userId, wellId)

    fun deliveries(voucherId: String) = state.value.deliveries.filter { it.voucherId == voucherId && it.wellId == wellId }
    fun addDelivery(voucherId: String, qtyText: String, responsible: String, note: String): String? {
        val v = voucher(voucherId) ?: return "السند غير موجود"
        guard(Res.DELIVERY, Cap.CREATE, v.wellId)?.let { return it }
        val qty = qtyText.toIntOrNull() ?: return "أدخل كمية صحيحة"
        val actor = state.value.actor()
        val now = nowMillis()
        val deliveryId = uid("D")
        val (deliveryNo, _) = nextNo(currentWell?.code ?: "W", "DLV", state.value.counters, state.value)
        val preview = DeliveryExecution.apply(state.value, actor, voucherId, qty, responsible, note, deliveryId, deliveryNo, now)
        if (preview is DeliveryOutcome.Denied) return preview.reason
        val ok = repo.transactGuarded(DeliveryExecution.deliveryKey(deliveryNo), actor, Res.DELIVERY, Cap.CREATE, v.wellId) { s ->
            val (no, counters) = nextNo(currentWell?.code ?: "W", "DLV", s.counters, s)
            when (val step = DeliveryExecution.apply(s, actor, voucherId, qty, responsible, note, deliveryId, no, now)) {
                is DeliveryOutcome.Success -> step.state.copy(counters = counters)
                is DeliveryOutcome.Denied -> s
            }
        }
        return if (ok) null else "تم تسجيل دفعة التسليم هذه مسبقاً أو تعذّر التنفيذ"
    }

    /* -------------------------- المالية: المصروفات -------------------------- */
    fun expenses() = state.value.expenses.filter { it.wellId == wellId }
    fun createExpense(category: String, amountText: String, reason: String, method: PaymentMethod): String? =
        createFinancialVoucher(VoucherType.DISBURSEMENT, amountText, category, method,
            notes = "$category: $reason")

    private fun approval() = Approval(session?.userId ?: "-", actorName, nowMillis())
    private fun buildDisbursementVoucher(
        st: AppState,
        wid: String,
        amount: Long,
        name: String,
        method: PaymentMethod,
        refId: String,
        createdById: String,
        createdByName: String,
        managerApproval: Approval?,
        accountantApproval: Approval?
    ): Pair<Voucher, Map<String, Long>> {
        val well = st.wells.firstOrNull { it.id == wid }
        val (no, counters) = nextNo(well?.code ?: "W", "DIS", st.counters, st)
        val now = nowMillis()
        val v = Voucher(
            id = uid("V"), number = no, wellId = wid, orgId = well?.orgId ?: "",
            type = VoucherType.DISBURSEMENT, beneficiaryId = null, beneficiaryName = name,
            amount = amount, paidAmount = 0L, discount = 0L,
            currency = well?.currency ?: Currency.YER, paymentMethod = method,
            requestedQty = 1, unit = well?.unitName ?: "", priceSnapshot = well?.pricePerUnit ?: 0L,
            energy = well?.energy ?: EnergyType.DIESEL, saleMethod = well?.saleMethod ?: SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED, createdBy = createdById, createdByName = createdByName,
            createdAt = now, approverId = managerApproval?.userId, approverName = managerApproval?.userName ?: "",
            approverRole = Role.MANAGER, approvedBy = managerApproval?.userName ?: "",
            approvedAt = managerApproval?.at ?: 0L,
            coApproverId = accountantApproval?.userId, coApproverName = accountantApproval?.userName ?: "",
            coApproverRole = Role.ACCOUNTANT, coApprovedAt = accountantApproval?.at ?: 0L,
            wellName = well?.name ?: "", wellCode = well?.code ?: "", managerName = well?.managerName ?: "",
            notes = "مرتبط بـ $refId", maxSessions = 1
        )
        return v to counters
    }
    fun approveExpenseManager(id: String): String? {
        val e = expenses().firstOrNull { it.id == id } ?: return "الطلب غير موجود"
        guard(Res.EXPENSE, Cap.APPROVE, e.wellId)?.let { return it }
        if (!can(Perm.APPROVE_MANAGER)) return "الموافقة الأولى للمدير فقط"
        if (e.createdBy == session?.userId) return "يُمنع اعتماد المصروف الذي أنشأه المستخدم نفسه"
        if (e.status != DocStatus.WAITING_MANAGER) return "الطلب ليس بانتظار موافقة المدير"
        repo.mutate { s -> s.copy(expenses = s.expenses.map { if (it.id == id) it.copy(managerApproval = approval(), status = DocStatus.WAITING_ACCOUNTANT) else it }, audit = s.audit + audit("موافقة المدير على مصروف", "مصروف", id, e.number, e.wellId)) }
        return null
    }
    fun approveExpenseAccountant(id: String): String? {
        val e = expenses().firstOrNull { it.id == id } ?: return "الطلب غير موجود"
        guard(Res.EXPENSE, Cap.APPROVE, e.wellId)?.let { return it }
        if (!can(Perm.APPROVE_ACCOUNTANT)) return "الموافقة الثانية للمحاسب فقط"
        if (e.createdBy == session?.userId) return "يُمنع اعتماد المصروف الذي أنشأه المستخدم نفسه"
        if (e.status != DocStatus.WAITING_ACCOUNTANT) return "الطلب ليس بانتظار موافقة المحاسب"
        if (e.managerApproval == null || e.managerApproval.userId == session?.userId) return "يُمنع جمع الموافقتين في شخص واحد"
        val acctAp = approval()
        repo.mutate { s ->
            val (v, counters) = buildDisbursementVoucher(
                s, e.wellId, e.amount, "مصروف: ${e.category}", e.paymentMethod, e.number,
                e.createdBy, e.createdByName, e.managerApproval, acctAp
            )
            s.copy(expenses = s.expenses.map { if (it.id == id) it.copy(accountantApproval = acctAp, status = DocStatus.APPROVED, voucherId = v.id) else it },
                vouchers = s.vouchers + v, counters = counters,
                notifications = s.notifications + notify("اكتمال الاعتماد المزدوج", e.number, listOf(Role.TREASURER, Role.MANAGER), id),
                audit = s.audit + audit("موافقة المحاسب على مصروف", "مصروف", id, e.number, e.wellId))
        }
        return null
    }
    fun rejectExpense(id: String): String? {
        val e = expenses().firstOrNull { it.id == id } ?: return "الطلب غير موجود"
        guard(Res.EXPENSE, Cap.REJECT, e.wellId)?.let { return it }
        if (!(can(Perm.APPROVE_MANAGER) || can(Perm.APPROVE_ACCOUNTANT))) return "غير مصرح"
        repo.mutate { s -> s.copy(expenses = s.expenses.map { if (it.id == id && it.wellId == wellId) it.copy(status = DocStatus.REJECTED) else it }, audit = s.audit + audit("رفض مصروف", "مصروف", id, well = e.wellId)) }
        return null
    }
    fun disburseExpense(id: String, amountText: String): String? {
        val e = expenses().firstOrNull { it.id == id } ?: return "الطلب غير موجود"
        guard(Res.FUND, Cap.DISBURSE, e.wellId)?.let { return it }
        if (!can(Perm.DISBURSE)) return "صرف المصروف المعتمد لأمين الصندوق فقط"
        if (e.status != DocStatus.APPROVED && e.status != DocStatus.EXECUTED) return "لا صرف قبل اكتمال موافقتي المدير والمحاسب"
        if (e.managerApproval == null || e.accountantApproval == null) return "موافقتا المدير والمحاسب مطلوبتان قبل الصرف"
        if (e.voucherId != null && state.value.executedTransactionIds.contains(VoucherExecution.disburseKey(e.voucherId)))
            return "تم صرف هذا السند مسبقاً — يُمنع التكرار"
        val amount = parseMoney(amountText)
        if (amount <= 0 || amount > e.remaining) return "المبلغ غير صحيح أو أكبر من المتبقي"
        repo.mutate { s ->
            val p = Payment(uid("P"), uid("PAY"), e.wellId, expenseId = id, voucherId = e.voucherId,
                amount = amount, currency = e.currency, method = PaymentMethod.CASH, kind = PaymentKind.EXPENSE,
                beforeApproval = false, createdBy = session?.userId ?: "-", createdByName = actorName,
                createdAt = nowMillis(), note = "صرف مصروف ${e.number}")
            val done = e.paid + amount >= e.amount
            val nextIds = if (done && e.voucherId != null) s.executedTransactionIds + VoucherExecution.disburseKey(e.voucherId) else s.executedTransactionIds
            s.copy(
                expenses = s.expenses.map { if (it.id == id) it.copy(paid = it.paid + amount, status = if (done) DocStatus.EXECUTED else it.status) else it },
                payments = s.payments + p,
                executedTransactionIds = nextIds,
                audit = s.audit + audit("صرف مصروف", "مصروف", id, moneyWithCurrency(amount, e.currency), e.wellId)
            )
        }
        return null
    }

    /* -------------------------- المالية: المشتريات ------------------------- */
    fun purchases() = state.value.purchases.filter { it.wellId == wellId }
    fun suppliers() = state.value.suppliers.filter { it.wellId == wellId && !it.archived }
    fun addSupplier(name: String, phone: String, notes: String): String? {
        val wid = wellId ?: return "اختر البئر"
        guard(Res.PURCHASE, Cap.CREATE, wid)?.let { return it }
        if (!can(Perm.MANAGE_FINANCE)) return "غير مصرح"
        if (name.isBlank()) return "أدخل اسم المورد"
        val sup = Supplier(uid("S"), wid, name.trim(), phone, notes, createdAt = nowMillis())
        repo.mutate { s -> s.copy(suppliers = s.suppliers + sup, audit = s.audit + audit("إضافة مورد", "مورد", sup.id, sup.name, wid)) }
        return null
    }
    fun createPurchase(supplierId: String?, supplierName: String, item: String, qtyText: String, unit: String, priceText: String, method: PaymentMethod, note: String): String? {
        val qty = qtyText.toIntOrNull() ?: return "أدخل كمية صحيحة"
        val unitPrice = parseMoney(priceText)
        if (qty <= 0 || unitPrice <= 0) return "أدخل كمية وسعرًا صحيحين"
        if (item.isBlank()) return "أدخل اسم الصنف"
        return createFinancialVoucher(VoucherType.PURCHASE, formatMoney(unitPrice * qty),
            supplierName.ifBlank { "مورد" }, method, supplierId, supplierName, item, unit, qty,
            qty, invoiceNumber = note, notes = item)
    }

    fun approvePurchaseManager(id: String): String? {
        val p = purchases().firstOrNull { it.id == id } ?: return "الطلب غير موجود"
        guard(Res.PURCHASE, Cap.APPROVE, p.wellId)?.let { return it }
        if (!can(Perm.APPROVE_MANAGER)) return "الموافقة الأولى للمدير فقط"
        if (p.createdBy == session?.userId) return "يُمنع اعتماد الشراء الذي أنشأه المستخدم نفسه"
        if (p.status != DocStatus.WAITING_MANAGER) return "الطلب ليس بانتظار موافقة المدير"
        repo.mutate { s -> s.copy(purchases = s.purchases.map { if (it.id == id) it.copy(managerApproval = approval(), status = DocStatus.WAITING_ACCOUNTANT) else it }, audit = s.audit + audit("موافقة المدير على شراء", "شراء", id, p.number, p.wellId)) }
        return null
    }
    fun approvePurchaseAccountant(id: String): String? {
        val p = purchases().firstOrNull { it.id == id } ?: return "الطلب غير موجود"
        guard(Res.PURCHASE, Cap.APPROVE, p.wellId)?.let { return it }
        if (!can(Perm.APPROVE_ACCOUNTANT)) return "الموافقة الثانية للمحاسب فقط"
        if (p.createdBy == session?.userId) return "يُمنع اعتماد الشراء الذي أنشأه المستخدم نفسه"
        if (p.status != DocStatus.WAITING_ACCOUNTANT) return "الطلب ليس بانتظار موافقة المحاسب"
        if (p.managerApproval == null || p.managerApproval.userId == session?.userId) return "يُمنع جمع الموافقتين في شخص واحد"
        val acctAp = approval()
        repo.mutate { s ->
            val (v, counters) = buildDisbursementVoucher(
                s, p.wellId, p.amount, "شراء: ${p.supplierName}", p.paymentMethod, p.number,
                p.createdBy, p.createdByName, p.managerApproval, acctAp
            )
            s.copy(purchases = s.purchases.map { if (it.id == id) it.copy(accountantApproval = acctAp, status = DocStatus.APPROVED, voucherId = v.id) else it },
                vouchers = s.vouchers + v, counters = counters,
                notifications = s.notifications + notify("اكتمال اعتماد الشراء", p.number, listOf(Role.TREASURER, Role.MANAGER), id),
                audit = s.audit + audit("موافقة المحاسب على شراء", "شراء", id, p.number, p.wellId))
        }
        return null
    }
    fun rejectPurchase(id: String): String? {
        val p = purchases().firstOrNull { it.id == id } ?: return "الطلب غير موجود"
        guard(Res.PURCHASE, Cap.REJECT, p.wellId)?.let { return it }
        if (!(can(Perm.APPROVE_MANAGER) || can(Perm.APPROVE_ACCOUNTANT))) return "غير مصرح"
        repo.mutate { s -> s.copy(purchases = s.purchases.map { if (it.id == id && it.wellId == wellId) it.copy(status = DocStatus.REJECTED) else it }, audit = s.audit + audit("رفض شراء", "شراء", id, well = p.wellId)) }
        return null
    }
    fun receivePurchase(id: String, qtyText: String): String? {
        val p = purchases().firstOrNull { it.id == id } ?: return "الطلب غير موجود"
        guard(Res.INVENTORY, Cap.RECEIVE, p.wellId)?.let { return it }
        if (!(can(Perm.RECEIVE_GOODS) || can(Perm.MANAGE_INVENTORY))) return "الاستلام لأمين المخزن / المدير"
        if (p.status != DocStatus.APPROVED && p.status != DocStatus.EXECUTED) return "لا استلام قبل اكتمال الموافقتين"
        if (p.managerApproval == null || p.accountantApproval == null) return "موافقتا المدير والمحاسب مطلوبتان قبل الاستلام"
        if (p.voucherId != null && state.value.executedTransactionIds.contains(VoucherExecution.receiveKey(p.voucherId)))
            return "تم الاستلام مسبقاً — يُمنع التكرار"
        val qty = qtyText.toIntOrNull() ?: return "أدخل كمية صحيحة"
        if (qty <= 0 || p.receivedQty + qty > p.qty) return "الكمية تتجاوز المطلوب"
        repo.mutate { s ->
            val itemName = p.item
            val existing = s.inventoryItems.firstOrNull { it.wellId == p.wellId && it.name == itemName }
            val newId = uid("I")
            val items = if (existing != null) s.inventoryItems.map { if (it.id == existing.id) it.copy(qty = it.qty + qty) else it }
                else s.inventoryItems + InventoryItem(newId, p.wellId, itemName, p.unit, qty, 0, "المخزن الرئيسي")
            val (no, counters) = nextNo(currentWell?.code ?: "W", "RCV", s.counters, s)
            val fullReceived = p.receivedQty + qty >= p.qty
            val nextIds = if (fullReceived && p.voucherId != null) s.executedTransactionIds + VoucherExecution.receiveKey(p.voucherId) else s.executedTransactionIds
            s.copy(
                purchases = s.purchases.map { if (it.id == id) it.copy(receivedQty = it.receivedQty + qty, status = if (fullReceived) DocStatus.EXECUTED else it.status) else it },
                inventoryItems = items,
                stockMovements = s.stockMovements + StockMovement(uid("SM"), p.wellId, existing?.id ?: newId, itemName, qty, "استلام شراء", id, nowMillis(), "سند استلام $no"),
                counters = counters,
                executedTransactionIds = nextIds,
                audit = s.audit + audit("استلام فعلي", "شراء", id, "$qty ${p.unit} · $no", p.wellId)
            )
        }
        return null
    }
    fun payPurchaseRemaining(id: String, amountText: String): String? {
        val p = purchases().firstOrNull { it.id == id } ?: return "الطلب غير موجود"
        guard(Res.FUND, Cap.DISBURSE, p.wellId)?.let { return it }
        if (!(can(Perm.DISBURSE) || can(Perm.PAY_REMAINING))) return "الدفع اللاحق للمشتريات لأمين الصندوق المخول"
        if (p.status != DocStatus.APPROVED && p.status != DocStatus.EXECUTED) return "لا دفع قبل اكتمال الاعتماد المزدوج"
        if (p.paymentMethod == PaymentMethod.CASH && p.paid > 0) return "عملية نقدية مسددة — يُمنع التكرار"
        val amount = parseMoney(amountText)
        if (amount <= 0 || amount > p.remaining) return "المبلغ غير صحيح أو أكبر من المتبقي"
        repo.mutate { s ->
            val pay = Payment(uid("P"), uid("PAY"), p.wellId, voucherId = p.voucherId, supplierId = p.supplierId,
                purchaseId = id, amount = amount, currency = p.currency, method = PaymentMethod.CASH,
                kind = PaymentKind.PURCHASE, beforeApproval = false, createdBy = session?.userId ?: "-",
                createdByName = actorName, createdAt = nowMillis(), note = "دفع لاحق للمورد ${p.supplierName} · ${p.number}")
            s.copy(purchases = s.purchases.map { if (it.id == id) it.copy(paid = it.paid + amount) else it },
                payments = s.payments + pay,
                audit = s.audit + audit("دفع لاحق لمورد", "شراء", id, "${moneyWithCurrency(amount, p.currency)} · ${p.number}", p.wellId))
        }
        return null
    }

    /* ------------------------------ المخزون والورديات ------------------------ */
    fun inventoryItems() = state.value.inventoryItems.filter { it.wellId == wellId }
    fun addInventoryItem(name: String, unit: String, qtyText: String, minText: String, location: String): String? {
        guard(Res.INVENTORY, Cap.CREATE)?.let { return it }
        if (!can(Perm.MANAGE_INVENTORY)) return "غير مصرح"
        if (name.isBlank()) return "أدخل اسم الصنف"
        val wid = wellId ?: return "اختر البئر"
        val qty = qtyText.toIntOrNull() ?: 0
        val item = InventoryItem(uid("I"), wid, name.trim(), unit, qty, minText.toIntOrNull() ?: 0, location)
        repo.mutate { s -> s.copy(inventoryItems = s.inventoryItems + item,
            stockMovements = s.stockMovements + StockMovement(uid("SM"), wid, item.id, item.name, qty, "جرد افتتاحي", item.id, nowMillis()),
            audit = s.audit + audit("إضافة صنف مخزون", "مخزون", item.id, item.name, wid)) }
        return repo.lastStorageError.value?.let { "تعذر إضافة الصنف: اسم الصنف موجود مسبقاً في المخزن" }
    }
    fun adjustInventory(itemId: String, deltaText: String, note: String): String? {
        guard(Res.INVENTORY, Cap.EDIT)?.let { return it }
        if (!can(Perm.MANAGE_INVENTORY)) return "غير مصرح"
        val item = inventoryItems().firstOrNull { it.id == itemId } ?: return "الصنف غير موجود"
        val delta = deltaText.toIntOrNull() ?: return "أدخل كمية صحيحة"
        if (delta == 0) return "أدخل فرقًا غير صفري"
        if (item.qty + delta < 0) return "لا يمكن صرف أكثر من الرصيد المتاح"
        repo.mutate { s -> s.copy(inventoryItems = s.inventoryItems.map { if (it.id == itemId) it.copy(qty = it.qty + delta) else it },
            stockMovements = s.stockMovements + StockMovement(uid("SM"), item.wellId, item.id, item.name, delta, "تسوية جرد", itemId, nowMillis(), note),
            audit = s.audit + audit("تسوية مخزون", "مخزون", itemId, "$delta ${item.unit}", item.wellId)) }
        return null
    }
    fun shifts() = state.value.shifts.filter { it.wellId == wellId }
    fun openShift(openingText: String): String? {
        guard(Res.FUND, Cap.CREATE)?.let { return it }
        val wid = wellId ?: return "اختر البئر"
        val check = checkShiftOpen(state.value, state.value.actor(), wid)
        if (check is PolicyResult.Denied) return check.reason
        val sh = Shift(uid("SH"), wid, actorName, nowMillis(), parseMoney(openingText))
        repo.mutate { s -> s.copy(shifts = s.shifts + sh, audit = s.audit + audit("فتح وردية", "وردية", sh.id, well = wid)) }
        return null
    }
    fun closeShift(id: String, actualText: String, note: String): String? {
        guard(Res.FUND, Cap.EDIT)?.let { return it }
        val sh = shifts().firstOrNull { it.id == id } ?: return "الوردية غير موجودة"
        val check = checkShiftClose(state.value, state.value.actor(), sh)
        if (check is PolicyResult.Denied) return check.reason
        val actual = parseMoney(actualText)
        val income = state.value.payments.filter { it.wellId == wellId && it.createdAt >= sh.openedAt }.sumOf { it.amount }
        val outcome = state.value.payments.filter { it.wellId == wellId && it.createdAt >= sh.openedAt && (it.kind == PaymentKind.EXPENSE || it.kind == PaymentKind.PURCHASE) }.sumOf { it.amount }
        val expected = sh.openingBalance + income - outcome
        repo.mutate { s -> s.copy(shifts = s.shifts.map { if (it.id == id) it.copy(status = ShiftStatus.CLOSED, closedAt = nowMillis(), actualBalance = actual, expectedBalance = expected, difference = actual - expected, note = note) else it },
            audit = s.audit + audit("إغلاق وردية", "وردية", id, "الفرق ${formatMoney(actual - expected)}", wellId)) }
        return null
    }

    /* --------------------------- الموظفون والإشعارات ------------------------ */
    fun members() = state.value.memberships.filter { it.wellId == wellId }
    fun setMemberActive(id: String, active: Boolean): String? {
        val m = members().firstOrNull { it.id == id } ?: return "العضوية غير موجودة"
        guard(Res.EMPLOYEE, Cap.MANAGE_USERS, m.wellId)?.let { return it }
        if (!can(Perm.MANAGE_EMPLOYEES)) return "إدارة الموظفين للمدير فقط"
        repo.mutate { s ->
            val nextSession = if (!active && s.session?.userId == m.userId && s.session.activeWellId == m.wellId) null else s.session
            s.copy(
                memberships = s.memberships.map { if (it.id == id) it.copy(status = if (active) MembershipStatus.ACTIVE else MembershipStatus.SUSPENDED) else it },
                session = nextSession,
                audit = s.audit + audit(if (active) "تفعيل عضوية" else "إيقاف عضوية", "عضوية", id, well = m.wellId)
            )
        }
        return null
    }
    fun changeMemberRole(id: String, newRole: Role): String? {
        val m = members().firstOrNull { it.id == id } ?: return "العضوية غير موجودة"
        guard(Res.EMPLOYEE, Cap.MANAGE_USERS, m.wellId)?.let { return it }
        if (!can(Perm.MANAGE_EMPLOYEES)) return "إدارة الصلاحيات للمدير فقط"
        if (newRole == Role.DEVELOPER) return "يُمنع ترقية أي حساب إلى مطوّر"
        repo.mutate { s ->
            val nextSession = if (s.session?.userId == m.userId && s.session.activeWellId == m.wellId) {
                s.session.copy(role = newRole)
            } else s.session
            s.copy(
                memberships = s.memberships.map { if (it.id == id) it.copy(role = newRole) else it },
                session = nextSession,
                audit = s.audit + audit("تغيير دور", "عضوية", id, "${m.role.label()} ← ${newRole.label()}", m.wellId)
            )
        }
        return null
    }
    fun notifications() = state.value.notifications.filter {
        (it.wellId == null || it.wellId == wellId) && (role?.name in it.targetRoles || role == Role.DEVELOPER)
    }.sortedByDescending { it.createdAt }
    fun markNotificationRead(id: String) {
        guard(Res.REPORT, Cap.VIEW)?.let { return }
        repo.mutate { s -> s.copy(notifications = s.notifications.map { if (it.id == id && session?.userId !in it.readBy) it.copy(readBy = it.readBy + (session?.userId ?: "-")) else it }) }
    }
    fun auditEntries() = state.value.audit.filter { role == Role.DEVELOPER || it.wellId == null || it.wellId == wellId }.sortedByDescending { it.at }

    /* ------------------------------ الإعدادات الشاملة -------------------------------- */
    fun setDarkMode(dark: Boolean) {
        guard(Res.REPORT, Cap.VIEW)?.let { return }
        updateThemeMode(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
    }

    fun updateThemeMode(mode: ThemeMode) {
        guard(Res.REPORT, Cap.VIEW)?.let { return }
        repo.mutate { s ->
            s.copy(
                settings = s.settings.copy(themeMode = mode, darkMode = mode == ThemeMode.DARK),
                audit = s.audit + audit("تغيير المظهر", "إعدادات", mode.name, mode.label(), null)
            )
        }
    }

    fun setBiometricEnabled(enabled: Boolean) {
        guard(Res.REPORT, Cap.VIEW)?.let { return }
        repo.mutate { s ->
            s.copy(
                settings = s.settings.copy(biometricEnabled = enabled),
                audit = s.audit + audit("قفل البصمة", "إعدادات", if (enabled) "ON" else "OFF", if (enabled) "تفعيل" else "تعطيل", null)
            )
        }
    }

    fun setSessionTimeoutMinutes(minutes: Int) {
        if (role != Role.DEVELOPER && !can(Perm.MANAGE_SYSTEM_SETTINGS) && !can(Perm.MANAGE_SETTINGS)) return
        val safe = minutes.coerceIn(5, 240)
        repo.mutate { s ->
            s.copy(
                settings = s.settings.copy(sessionTimeoutMinutes = safe),
                audit = s.audit + audit("تحديث مهلة الجلسة", "إعدادات", "$safe", "$safe دقيقة", null)
            )
        }
    }

    fun setAutoBackupEnabled(enabled: Boolean) {
        if (role != Role.DEVELOPER) return
        repo.mutate { s ->
            s.copy(
                settings = s.settings.copy(autoBackupEnabled = enabled),
                audit = s.audit + audit("النسخ الاحتياطي التلقائي", "إعدادات", if (enabled) "ON" else "OFF", "", null)
            )
        }
    }

    fun updatePrintSettings(paperSize: PaperSize, thermalEnabled: Boolean, printerName: String, printerAddress: String) {
        guard(Res.REPORT, Cap.VIEW)?.let { return }
        repo.mutate { s ->
            s.copy(
                settings = s.settings.copy(
                    preferredPaperSize = paperSize,
                    thermalPrintEnabled = thermalEnabled,
                    pairedPrinterName = printerName,
                    pairedPrinterAddress = printerAddress
                ),
                audit = s.audit + audit("تحديث إعدادات الطباعة", "طباعة", paperSize.name, printerName.ifBlank { "طابعة النظام" }, wellId)
            )
        }
    }

    fun auditVoucherDocumentAction(voucherId: String, actionLabel: String) {
        val v = voucher(voucherId) ?: return
        repo.mutate { s ->
            s.copy(audit = s.audit + audit(actionLabel, "سند مياه", voucherId, v.number, v.wellId))
        }
    }

    fun changePassword(currentPassword: String, newPassword: String): String? {
        val sess = session ?: return "لا توجد جلسة نشطة"
        if (sess.role == Role.DEVELOPER) return "كلمة مرور المطوّر الأساسي مُدارة أمنياً عبر إعدادات المنصة"
        val user = state.value.users.firstOrNull { it.id == sess.userId } ?: return "الحساب غير موجود"
        if (user.passwordHash != hashPassword(currentPassword)) return "كلمة المرور الحالية غير صحيحة"
        if (newPassword.length < 6) return "كلمة المرور الجديدة 6 أحرف على الأقل"
        repo.mutate { s ->
            s.copy(
                users = s.users.map { if (it.id == user.id) it.copy(passwordHash = hashPassword(newPassword)) else it },
                audit = s.audit + audit("تغيير كلمة المرور", "حساب", user.id, "تم التحديث بنجاح", sess.activeWellId)
            )
        }
        return null
    }

    fun updatePhoneNumber(newPhoneRaw: String, currentPassword: String): String? {
        val sess = session ?: return "لا توجد جلسة نشطة"
        if (sess.role == Role.DEVELOPER) return "رقم المطوّر الأساسي مُدار عبر إعدادات المنصة"
        val newPhone = SecurityManager.normalizePhone(newPhoneRaw)
        if (newPhone.length < 7) return "أدخل رقم هاتف صحيحاً"
        val user = state.value.users.firstOrNull { it.id == sess.userId } ?: return "الحساب غير موجود"
        if (user.passwordHash != hashPassword(currentPassword)) return "كلمة المرور غير صحيحة لتأكيد التعديل"
        if (state.value.users.any {
                it.id != user.id && (SecurityManager.phoneMatches(it.phone, newPhone) || SecurityManager.phoneMatches(it.loginId, newPhone))
            }
        ) {
            return "رقم الهاتف مستخدم في حساب آخر"
        }
        repo.mutate { s ->
            s.copy(
                users = s.users.map { if (it.id == user.id) it.copy(phone = newPhone, loginId = newPhone) else it },
                audit = s.audit + audit("تحديث رقم الهاتف", "حساب", user.id, "${user.phone} ← $newPhone", sess.activeWellId)
            )
        }
        return repo.lastStorageError.value
    }

    fun toggleFeature(route: String, enabled: Boolean) {
        if (role != Role.DEVELOPER) return
        if (!enabled && route in setOf(Routes.DEVELOPER, Routes.SETTINGS, Routes.AUDIT, Routes.INVITES)) return
        repo.mutate { s -> s.copy(features = s.features + (route to enabled), audit = s.audit + audit(if (enabled) "تفعيل واجهة" else "تعطيل واجهة", "ميزة", route, well = null)) }
    }

    fun toggleRoleFeature(targetRole: Role, route: String, enabled: Boolean): String? {
        if (role != Role.DEVELOPER && !can(Perm.MANAGE_APP_PAGES)) return "التحكم بصفحات الأدوار للمطوّر فقط"
        if (targetRole == Role.DEVELOPER && !enabled && route in developerProtectedRoutes) {
            return "لا يمكن تعطيل شاشات المطوّر الأساسية"
        }
        repo.mutate { s ->
            val currentMap = s.roleFeatures[targetRole.name] ?: roleRoutes[targetRole].orEmpty().associateWith { true }
            val nextMap = currentMap + (route to enabled)
            s.copy(
                roleFeatures = s.roleFeatures + (targetRole.name to nextMap),
                audit = s.audit + audit(
                    if (enabled) "تفعيل صفحة لدور" else "تعطيل صفحة لدور",
                    "صلاحيات الصفحات",
                    route,
                    "${targetRole.label()} · ${screenDef(route)?.title ?: route}",
                    null
                )
            )
        }
        return null
    }

    /** تصدير كامل لحالة قاعدة بيانات التطبيق بصيغة JSON — للمطوّر فقط. */
    fun exportDatabaseSnapshot(): String? {
        val current = state.value
        val activeRole = role ?: return null
        val wid = wellId
        val snapshot = if (activeRole == Role.DEVELOPER) current else {
            if (wid.isNullOrBlank()) return null
            val memberships = current.memberships.filter { it.wellId == wid }
            val userIds = memberships.map { it.userId }.toSet() + (session?.userId ?: "")
            current.copy(
                session = null, backups = emptyList(),
                organizations = current.organizations.filter { org -> current.wells.any { it.id == wid && it.organizationId == org.id } },
                wells = current.wells.filter { it.id == wid },
                users = current.users.filter { it.id in userIds }, memberships = memberships,
                invitations = current.invitations.filter { it.wellId == wid },
                beneficiaries = current.beneficiaries.filter { it.wellId == wid },
                vouchers = current.vouchers.filter { it.wellId == wid },
                payments = current.payments.filter { it.wellId == wid },
                pumpingSessions = current.pumpingSessions.filter { it.wellId == wid },
                deliveries = current.deliveries.filter { it.wellId == wid },
                expenses = current.expenses.filter { it.wellId == wid },
                purchases = current.purchases.filter { it.wellId == wid },
                stockMovements = current.stockMovements.filter { it.wellId == wid },
                shifts = current.shifts.filter { it.wellId == wid },
                notifications = current.notifications.filter { it.wellId == wid },
                audit = current.audit.filter { it.wellId == wid },
                auditNotes = current.auditNotes.filter { it.wellId == wid },
                maintenanceRecords = current.maintenanceRecords.filter { it.wellId == wid },
                deposits = current.deposits.filter { it.wellId == wid },
                accountingEntries = current.accountingEntries.filter { it.wellId == wid },
                invoices = current.invoices.filter { it.wellId == wid },
                statements = current.statements.filter { it.wellId == wid },
                supplyOrders = current.supplyOrders.filter { it.wellId == wid },
                pettyCashFunds = current.pettyCashFunds.filter { it.wellId == wid },
                pettyCashMovements = current.pettyCashMovements.filter { it.wellId == wid },
                meterReadings = current.meterReadings.filter { it.wellId == wid },
                equipmentStatuses = current.equipmentStatuses.filter { it.wellId == wid },
                operationReports = current.operationReports.filter { it.wellId == wid },
                auditReports = current.auditReports.filter { it.wellId == wid },
                pettyCashRequests = current.pettyCashRequests.filter { it.wellId == wid },
                beneficiaryRegistrations = current.beneficiaryRegistrations.filter { it.wellId == wid },
                deviceChangeRequests = current.deviceChangeRequests.filter { it.wellId == wid },
                waterRequests = current.waterRequests.filter { it.wellId == wid },
                syncQueue = emptyList(), trustedDevices = current.trustedDevices.filter { it.userId in userIds }
            )
        }
        val safeSnapshot = snapshot.copy(session = null, backups = emptyList())
        return kotlinx.serialization.json.Json { encodeDefaults = true; prettyPrint = true }
            .encodeToString(AppState.serializer(), safeSnapshot)
    }

    /** استيراد نسخة JSON بعد التحقق منها، مع أخذ نسخة رجوع قبل الاستبدال. */
    fun importDatabaseSnapshot(raw: String): String? {
        if (role != Role.DEVELOPER && role != Role.MANAGER) return "استيراد قاعدة البيانات متاح للمطوّر والمدير فقط"
        if (raw.isBlank() || raw.length > 50_000_000) return "الملف فارغ أو حجمه أكبر من الحد المسموح"
        val parsed = runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
                .decodeFromString<AppState>(raw)
        }.getOrNull() ?: return "ملف غير صالح أو لا يطابق بنية قاعدة بيانات النظام"
        if (parsed.organizations.any { it.id.isBlank() } || parsed.wells.any { it.id.isBlank() }) {
            return "الملف يحتوي على مؤسسة أو بئر بمعرّف غير صالح"
        }
        if (role == Role.MANAGER) {
            val activeWell = wellId ?: return "لا يوجد بئر نشط للاستيراد"
            if (parsed.wells.map { it.id }.distinct() != listOf(activeWell) || state.value.wells.any { it.id != activeWell }) {
                return "استيراد المدير مسموح فقط لنسخة تخص بئره وحده؛ لحماية بيانات الآبار الأخرى استخدم المطوّر للاستيراد المركزي"
            }
        }
        val safeImported = parsed.copy(session = null)
        val normalizedImport = kotlinx.serialization.json.Json { encodeDefaults = true }
            .encodeToString(AppState.serializer(), safeImported)
        val beforeImport = repo.snapshot()
        val backupAt = nowMillis()
        val rollback = BackupSnapshot(uid("BK"), backupAt, actorName, beforeImport)
        if (!repo.restore(normalizedImport)) return "فشل الاستيراد؛ لم يتم اعتماد الملف"
        repo.mutate { st ->
            st.copy(
                backups = (st.backups + rollback).takeLast(15),
                settings = st.settings.copy(lastBackupAt = backupAt),
                audit = st.audit + audit(
                    "استيراد قاعدة البيانات", "نظام", "IMPORT",
                    "استيراد نسخة JSON بعد التحقق؛ نسخة الرجوع: ${rollback.id}", null
                )
            )
        }
        return null
    }

    fun createManualBackup(): String? {
        if (role != Role.DEVELOPER && !can(Perm.MANAGE_SYSTEM_SETTINGS)) return "النسخ الاحتياطي للمطوّر فقط"
        val now = nowMillis()
        val snap = BackupSnapshot(uid("BK"), now, actorName, repo.snapshot())
        repo.mutate { s ->
            s.copy(
                backups = (s.backups + snap).takeLast(15),
                settings = s.settings.copy(lastBackupAt = now),
                audit = s.audit + audit("إنشاء نسخة احتياطية", "نظام", snap.id, "حفظ محلي فوري", null)
            )
        }
        return null
    }

    fun addListItem(kind: String, value: String): String? {
        guard(Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS)?.let { return it }
        if (!can(Perm.MANAGE_SETTINGS)) return "غير مصرح"
        if (value.isBlank()) return "أدخل قيمة"
        repo.mutate { s ->
            val st = s.settings
            val updated = when (kind) {
                "time" -> st.copy(timeUnits = st.timeUnits + value.trim())
                "quantity" -> st.copy(quantityUnits = st.quantityUnits + value.trim())
                "expense" -> st.copy(expenseTypes = st.expenseTypes + value.trim())
                "purchase" -> st.copy(purchaseTypes = st.purchaseTypes + value.trim())
                "maintenance" -> st.copy(maintenanceTypes = st.maintenanceTypes + value.trim())
                else -> st.copy(paymentMethods = st.paymentMethods + value.trim())
            }
            s.copy(settings = updated, audit = s.audit + audit("إضافة عنصر قائمة", "إعدادات", kind, value.trim(), well = null))
        }
        return null
    }
    fun removeListItem(kind: String, value: String) {
        guard(Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS)?.let { return }
        if (!can(Perm.MANAGE_SETTINGS)) return
        val actor = state.value.actor()
        val deletedId = uid("DEL")
        repo.mutate { s ->
            val st = s.settings
            val updated = when (kind) {
                "time" -> st.copy(timeUnits = st.timeUnits - value)
                "quantity" -> st.copy(quantityUnits = st.quantityUnits - value)
                "expense" -> st.copy(expenseTypes = st.expenseTypes - value)
                "purchase" -> st.copy(purchaseTypes = st.purchaseTypes - value)
                "maintenance" -> st.copy(maintenanceTypes = st.maintenanceTypes - value)
                else -> st.copy(paymentMethods = st.paymentMethods - value)
            }
            s.copy(settings = updated, deletedSettingItems = s.deletedSettingItems + DeletedSettingItem(deletedId, kind, value, actor.name, nowMillis()),
                audit = s.audit + audit("نقل عنصر إلى سلة المحذوفات", "إعدادات", deletedId, "$kind · $value", well = null))
        }
    }

    fun restoreDeletedSettingItem(id: String): String? {
        guard(Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS)?.let { return it }
        if (!can(Perm.MANAGE_SETTINGS)) return "غير مصرح باستعادة عناصر الإعدادات"
        val item = state.value.deletedSettingItems.firstOrNull { it.id == id } ?: return "العنصر غير موجود"
        repo.mutate { s ->
            val st = s.settings
            val restored = when (item.kind) {
                "time" -> st.copy(timeUnits = (st.timeUnits + item.value).distinct())
                "quantity" -> st.copy(quantityUnits = (st.quantityUnits + item.value).distinct())
                "expense" -> st.copy(expenseTypes = (st.expenseTypes + item.value).distinct())
                "purchase" -> st.copy(purchaseTypes = (st.purchaseTypes + item.value).distinct())
                "maintenance" -> st.copy(maintenanceTypes = (st.maintenanceTypes + item.value).distinct())
                else -> st.copy(paymentMethods = (st.paymentMethods + item.value).distinct())
            }
            s.copy(settings = restored, deletedSettingItems = s.deletedSettingItems.filterNot { it.id == id },
                audit = s.audit + audit("استعادة عنصر من سلة المحذوفات", "إعدادات", id, item.value, well = null))
        }
        return null
    }

    /** حذف بيانات الأعمال فقط مع حفظ إعدادات النظام وسجل نسخة احتياطية وإبقاء جلسة المطوّر. */
    fun deleteBusinessData(confirmation: String): String? {
        if (role != Role.DEVELOPER && !can(Perm.RESET_APP)) return "حذف بيانات الأعمال للمطوّر فقط"
        if (confirmation.trim() != "حذف بيانات الأعمال" && confirmation.trim() != "إعادة ضبط") {
            return "اكتب «حذف بيانات الأعمال» للتأكيد"
        }
        val now = nowMillis()
        val backup = BackupSnapshot(uid("BK"), now, actorName, repo.snapshot())
        repo.purge { s ->
            AppState(
                session = s.session,
                features = s.features,
                roleFeatures = s.roleFeatures,
                settings = s.settings.copy(lastBackupAt = now),
                backups = (s.backups + backup).takeLast(15),
                audit = listOf(
                    AuditEntry(uid("A"), "DEV", "المطوّر الأساسي", "حذف بيانات الأعمال", "النظام", backup.id, null, now, "تم حذف بيانات الأعمال مع الإبقاء على إعدادات النظام وإنشاء نسخة رجوع")
                )
            )
        }
        _selectedVoucherId.value = null
        return null
    }

    /** إعادة ضبط كاملة مرتبطة بجميع البيانات مع نسخة رجوع وسجل تدقيق. */
    fun resetAll(confirmation: String): String? {
        if (role != Role.DEVELOPER) return "إعادة الضبط الكاملة للمطوّر فقط"
        if (confirmation.trim() != "إعادة ضبط") return "اكتب «إعادة ضبط» للتأكيد"
        val backup = BackupSnapshot(uid("BK"), nowMillis(), actorName, repo.snapshot())
        repo.purge {
            AppState(
                session = null, features = defaultFeatures(), roleFeatures = defaultRoleFeatures(),
                settings = AppSettings(), backups = listOf(backup),
                audit = listOf(AuditEntry(uid("A"), "DEV", "المطوّر الأساسي", "إعادة ضبط كاملة", "النظام", backup.id, null, nowMillis(), "تم حذف جميع البيانات وإنشاء نسخة رجوع"))
            )
        }
        return null
    }
    fun restoreBackup(id: String): String? {
        if (role != Role.DEVELOPER) return "الاستعادة للمطوّر فقط"
        val b = state.value.backups.firstOrNull { it.id == id } ?: return "النسخة غير موجودة"
        return if (repo.restore(b.json)) null else "تعذرت الاستعادة — النسخة تالفة"
    }

    /** فحص التعارضات: مقصور على بئر الجلسة، ولا يعدّل أي سجل. */
    fun runDiagnostics() {
        val wid = wellId ?: run { _diagnostics.value = listOf("لا يوجد بئر نشط للفحص"); return }
        val s = state.value
        val issues = mutableListOf<String>()
        val validWells = s.wells.map { it.id }.toSet()
        val vouchers = s.vouchers.filter { it.wellId == wid }
        val payments = s.payments.filter { it.wellId == wid }
        if (vouchers.any { it.wellId !in validWells }) issues.add("سندات مرتبطة بآبار غير موجودة")
        if (payments.any { it.wellId !in validWells }) issues.add("مدفوعات مرتبطة بآبار غير موجودة")
        if (s.invitations.any { (it.wellId == null || it.wellId == wid) && it.status == InviteStatus.PENDING && it.expiresAt < nowMillis() }) issues.add("دعوات معلقة منتهية الصلاحية")
        if (vouchers.any { it.paidAmount > it.amount }) issues.add("مدفوعات تتجاوز قيمة السند")
        if (vouchers.any { it.pumpedQty > it.requestedQty }) issues.add("كمية ضخ تتجاوز كمية السند")
        if (vouchers.any { it.pumpRemaining == 0 && !it.pumpingLocked }) issues.add("سندات نفدت كميتها وغير مؤمّنة")
        if (s.purchases.any { it.wellId == wid && it.managerApproval?.userId == it.accountantApproval?.userId && it.accountantApproval != null }) issues.add("اعتماد مزدوج من نفس الشخص")
        val dupNums = vouchers.groupBy { it.number }.filter { it.value.size > 1 }
        if (dupNums.isNotEmpty()) issues.add("أرقام سندات مكررة: ${dupNums.size}")
        if (s.memberships.any { it.wellId == wid && it.role == Role.DEVELOPER }) issues.add("عضوية مطوّر داخل بئر (مخالفة الفصل)")
        _diagnostics.value = if (issues.isEmpty()) listOf("✅ لا توجد تعارضات — الصلاحيات والبيانات والعمليات متسقة") else issues
    }

    /**
     * إصلاح التعارضات: محكوم بصلاحية MANAGE_SETTINGS، ومقصور على بئر الجلسة فقط،
     * ولا يمس أي سجل مالي منفّذ. يُسجّل في سجل التدقيق.
     */
    fun fixDiagnostics(): String? {
        val wid = wellId
        val check = DiagnosticsFix.guardFor(state.value, state.value.actor(), wid)
        if (check is PolicyResult.Denied) {
            guard(Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS)
            return check.reason
        }
        val now = nowMillis()
        repo.mutate { s -> DiagnosticsFix.apply(s, wid!!, now,
            audit("فحص وإصلاح النظام", "النظام", "-", "تصحيح تلقائي ضمن البئر $wid فقط", wid)) }
        runDiagnostics()
        return null
    }

    /* ------------------- صلاحيات المدير العام (المرحلة الثانية) -------------- */
    /** طلبات الاعتماد التي تخص المدير: الطلبات المالية والإدارية التي أنشأها المحاسب. */
    fun pendingManagerApprovals() = visibleVouchers().filter {
        it.status == VoucherStatus.PENDING &&
            it.type.category() != VoucherCategory.WATER_SALE &&
            approverRoleFor(it.type, it.creatorRole) == Role.MANAGER
    }.sortedByDescending { it.createdAt }
    fun waterVoucherApprovals() = emptyList<Voucher>()
    fun canRejectVoucher(v: Voucher) = checkReject(state.value, v, state.value.actor()) is PolicyResult.Allowed
    fun canCoApprove(v: Voucher) = checkCoApproval(state.value, state.value.actor(), v) is PolicyResult.Allowed

    /** رفض مع سبب إلزامي، مسجّل في سجل التدقيق وسجل السند. */
    fun rejectVoucher(id: String, reason: String): String? {
        val v = state.value.vouchers.firstOrNull { it.id == id && it.wellId == wellId }
            ?: return "السند غير موجود"
        val check = checkReject(state.value, v, state.value.actor())
        if (check is PolicyResult.Denied) {
            guard(if (v.type.category() == VoucherCategory.WATER_SALE) Res.WATER_VOUCHER else Res.FINANCIAL_VOUCHER, Cap.REJECT, v.wellId)
            return check.reason
        }
        if (reason.isBlank()) return "سبب الرفض إلزامي"
        val now = nowMillis()
        val actor = state.value.actor()
        repo.mutate { st -> st.copy(
            vouchers = st.vouchers.map { if (it.id == id) recordVoucherChange(it,
                VoucherAction.CANCELLED, actor.id, actor.name, actor.role, now,
                VoucherStatus.REJECTED, "رفض: $reason").copy(rejectReason = reason) else it },
            audit = st.audit + audit("رفض طلب", v.type.label(), id, "السبب: $reason", v.wellId)
        ) }
        return null
    }

    /** التوقيع الثاني المستقل قبل تنفيذ الصرف/التوريد. */
    fun coApproveVoucher(id: String): String? {
        val v = state.value.vouchers.firstOrNull { it.id == id && it.wellId == wellId } ?: return "السند غير موجود"
        guard(Res.FINANCIAL_VOUCHER, Cap.APPROVE, v.wellId)?.let { return it }
        val outcome = VoucherExecution.coApprove(state.value, id, state.value.actor(), nowMillis())
        if (outcome is ExecutionOutcome.Denied) return outcome.reason
        val next = (outcome as ExecutionOutcome.Success).state
        val ok = repo.transactGuarded("coapprove:$id", state.value.actor(),
            Res.FINANCIAL_VOUCHER, Cap.APPROVE, v.wellId) { next }
        return if (ok) null else "رُفض تسجيل التوقيع الثاني أو سُجّل مسبقاً"
    }

    /* ------------------- عمليات المرحلة الثانية الحساسة ---------------------- */
    fun canExecuteDisbursement(v: Voucher) =
        checkDisbursementExecution(state.value, state.value.actor(), v) is PolicyResult.Allowed
    fun canReceiveGoods(v: Voucher) =
        checkGoodsReceipt(state.value, state.value.actor(), v) is PolicyResult.Allowed

    /** أمين الصندوق ينفّذ صرف سند معتمد ونقدي فقط، مرة واحدة، دون تغيير المبلغ أو المستفيد. */
    fun executeDisbursement(id: String): String? {
        val v = state.value.vouchers.firstOrNull { it.id == id && it.wellId == wellId } ?: return "السند غير موجود"
        guard(Res.FUND, Cap.DISBURSE, v.wellId)?.let { return it }
        val outcome = VoucherExecution.executeDisbursement(state.value, id, state.value.actor(), nowMillis())
        if (outcome is ExecutionOutcome.Denied) return outcome.reason
        val next = (outcome as ExecutionOutcome.Success).state
        val ok = repo.transactGuarded(VoucherExecution.disburseKey(id), state.value.actor(),
            Res.FINANCIAL_VOUCHER, Cap.DISBURSE, v.wellId) { next }
        return if (ok) null else "رُفض الالتزام في المستودع أو نُفّذ مسبقاً"
    }

    /** إثبات الاستلام الفعلي: المخزون لا يزيد إلا بالكمية المقبولة فعلياً، مع توثيق المرفوض والتالف والعجز. */
    fun receiveGoods(
        id: String,
        qtyText: String,
        proof: String,
        rejectedQtyText: String = "0",
        damagedQtyText: String = "0",
        shortageNote: String = ""
    ): String? {
        val v = state.value.vouchers.firstOrNull { it.id == id && it.wellId == wellId } ?: return "السند غير موجود"
        guard(Res.INVENTORY, Cap.RECEIVE, v.wellId)?.let { return it }
        val qty = qtyText.toIntOrNull() ?: return "أدخل كمية مقبولة صحيحة"
        val rejected = rejectedQtyText.trim().ifBlank { "0" }.toIntOrNull() ?: return "كمية مرفوضة غير صحيحة"
        val damaged = damagedQtyText.trim().ifBlank { "0" }.toIntOrNull() ?: return "كمية تالفة غير صحيحة"
        val outcome = VoucherExecution.receiveGoods(
            state.value, id, qty, proof, state.value.actor(), nowMillis(), rejected, damaged, shortageNote
        )
        if (outcome is ExecutionOutcome.Denied) return outcome.reason
        val next = (outcome as ExecutionOutcome.Success).state
        val ok = repo.transactGuarded(VoucherExecution.receiveKey(id), state.value.actor(),
            Res.INVENTORY, Cap.RECEIVE, v.wellId) { next }
        return if (ok) null else "رُفض الالتزام في المستودع أو استُلم مسبقاً"
    }

    /** تسجيل إيداع مع إثبات — المحصّل فقط. */
    fun recordDeposit(amountText: String, proof: String): String? {
        guard(Res.DEPOSIT, Cap.DEPOSIT)?.let { return it }
        val amount = parseMoney(amountText)
        if (amount <= 0) return "أدخل مبلغًا صحيحًا"
        if (proof.isBlank()) return "إرفاق إثبات الإيداع إلزامي"
        val wid = wellId ?: return "اختر البئر"
        val actor = state.value.actor()
        val now = nowMillis()
        val id = uid("DEP")
        val ok = repo.transactGuarded("deposit:$id", actor, Res.DEPOSIT, Cap.CREATE, wid) { st ->
            st.copy(
                deposits = st.deposits + DepositRecord(id, wid, amount,
                    currentWell?.currency ?: Currency.YER, proof, actor.id, actor.name, now),
                payments = st.payments + Payment(uid("P"), uid("PAY"), wid, amount = amount,
                    currency = currentWell?.currency ?: Currency.YER, method = PaymentMethod.CASH,
                    kind = PaymentKind.DEPOSIT, beforeApproval = false, createdBy = actor.id,
                    createdByName = actor.name, createdAt = now, note = "إيداع · إثبات: $proof"),
                audit = st.audit + audit("تسجيل إيداع", "إيداع", id, "الإثبات: $proof", wid)
            )
        }
        return if (ok) null else "رُفض تسجيل الإيداع"
    }

    /**
     * «إصدار إيصال قبض» — مسار موحّد يمرّ عبر recordReceipt / ReceiptExecution فقط.
     * يمنع التكرار برقم الإيصال، ويربط الدفعة بالسند والمستفيد، ويحدّث المديونية.
     */
    fun recordCollection(beneficiaryId: String?, amountText: String, receiptNo: String,
                         voucherId: String? = null): String? =
        recordReceipt(voucherId, beneficiaryId, amountText, receiptNo)

    /** ملاحظة / مخالفة / توصية رقابية — الإنشاء الوحيد المسموح للرقابة. */
    fun addAuditNote(kind: String, title: String, body: String, refId: String = "",
                      attachment: String = "", recommendation: String = ""): String? {
        guard(Res.AUDIT_NOTE, Cap.AUDIT)?.let { return it }
        if (title.isBlank()) return "أدخل عنوان الملاحظة"
        val wid = wellId ?: return "اختر البئر"
        val actor = state.value.actor()
        val id = uid("NOTE")
        repo.mutate { st -> st.copy(
            auditNotes = st.auditNotes + AuditNote(id, wid, kind, title.trim(), body,
                actor.id, actor.name, nowMillis(), refId, attachment.trim(), recommendation.trim()),
            audit = st.audit + audit("ملاحظة رقابية", kind, id,
                "${title.trim()}${if (attachment.isNotBlank()) " · دليل: $attachment" else ""}", wid)) }
        return null
    }

    fun auditReports() = state.value.auditReports.filter { it.wellId == wellId }
    fun searchAuditNotes(query: String) = auditNotes().filter {
        query.isBlank() || it.title.contains(query) || it.body.contains(query) || it.kind.contains(query)
    }.sortedByDescending { it.createdAt }
    fun reviewVouchers() = state.value.vouchers.filter { it.wellId == wellId }
    fun reviewPayments() = state.value.payments.filter { it.wellId == wellId }
    fun reviewPumping() = state.value.pumpingSessions.filter { it.wellId == wellId }
    fun reviewInventory() = state.value.stockMovements.filter { it.wellId == wellId }
    fun reviewUsers() = state.value.users.filter { u -> state.value.memberships.any { it.userId == u.id && it.wellId == wellId } }

    /** إرفاق دليل بملاحظة رقابية قائمة — لا يعدّل السجل الأصلي المراجَع. */
    fun attachEvidence(noteId: String, doc: String): String? {
        guard(Res.AUDIT_NOTE, Cap.EDIT)?.let { return it }
        if (doc.isBlank()) return "أدخل وصف الدليل أو المستند"
        val n = state.value.auditNotes.firstOrNull { it.id == noteId && it.wellId == wellId }
            ?: return "الملاحظة غير موجودة"
        repo.mutate { st -> st.copy(
            auditNotes = st.auditNotes.map { if (it.id == noteId) it.copy(attachment = doc.trim()) else it },
            audit = st.audit + audit("إرفاق دليل رقابي", n.kind, noteId, doc.trim(), n.wellId)) }
        return null
    }

    /** إعداد تقرير رقابي من البيانات الفعلية فقط. */
    fun prepareAuditReport(title: String, period: String): String? {
        guard(Res.REPORT, Cap.CREATE)?.let { return it }
        if (title.isBlank()) return "أدخل عنوان التقرير"
        val wid = wellId ?: return "اختر البئر"
        val d = AuditReports.build(state.value, wid, period)
        val actor = state.value.actor(); val id = uid("AR")
        repo.mutate { st -> st.copy(
            auditReports = st.auditReports + AuditReport(id, wid, title.trim(), period, d.lines,
                d.notes, d.violations, actor.id, actor.name, nowMillis()),
            audit = st.audit + audit("إعداد تقرير رقابي", "تقرير", id,
                "$title · ${d.lines.size} سطراً · ${d.violations} مخالفة", wid)) }
        return null
    }

    fun exportAuditReport(id: String): String? {
        guard(Res.REPORT, Cap.EXPORT)?.let { return it }
        val r = state.value.auditReports.firstOrNull { it.id == id && it.wellId == wellId }
            ?: return "التقرير غير موجود"
        repo.mutate { st -> st.copy(audit = st.audit + audit("تصدير تقرير رقابي", "تقرير", id, r.title, r.wellId)) }
        return "تصدير ${r.title} · ${r.lines.size} سطراً"
    }

    fun printAuditReport(id: String): String? {
        guard(Res.REPORT, Cap.PRINT)?.let { return it }
        val r = state.value.auditReports.firstOrNull { it.id == id && it.wellId == wellId }
            ?: return "التقرير غير موجود"
        repo.mutate { st -> st.copy(audit = st.audit + audit("طباعة تقرير رقابي", "تقرير", id, r.title, r.wellId)) }
        return "طباعة ${r.title} · ${r.lines.size} سطراً"
    }

    /** بلاغ عطل / احتياج صيانة / تقرير فني — المشغّل فقط. */
    fun recordFault(kind: String, description: String): String? {
        guard(Res.MAINTENANCE, Cap.CREATE)?.let { return it }
        if (description.isBlank()) return "أدخل وصف البلاغ"
        val wid = wellId ?: return "اختر البئر"
        val actor = state.value.actor()
        val id = uid("FLT")
        repo.mutate { st -> st.copy(
            maintenanceRecords = st.maintenanceRecords + MaintenanceRecord(id, wid, kind,
                description.trim(), actor.id, actor.name, nowMillis()),
            audit = st.audit + audit("بلاغ صيانة", kind, id, description.trim(), wid)) }
        return null
    }

    /** إعداد وتصدير وطباعة تقرير — المحاسب والرقابة والمدير. */
    fun exportReport(type: String): String? {
        guard(Res.REPORT, Cap.EXPORT)?.let { return it }
        val sum = summary()
        val snapshot = "تقرير $type · السندات ${sum.vouchers} · التحصيل ${formatMoney(sum.income)} · المصروفات ${formatMoney(sum.expenses)}"
        repo.mutate { st -> st.copy(audit = st.audit + audit("تصدير/طباعة تقرير", "تقرير", type, snapshot, wellId)) }
        return snapshot
    }

    /** طباعة تقرير — صلاحية PRINT مستقلة عن EXPORT. */
    fun printReport(type: String): String? {
        guard(Res.REPORT, Cap.PRINT)?.let { return it }
        val snapshot = "طباعة $type · ${formatMoney(summary().income)}"
        repo.mutate { st -> st.copy(audit = st.audit + audit("طباعة تقرير", "تقرير", type, snapshot, wellId)) }
        return snapshot
    }

    /** متابعة الشكاوى والملاحظات — المدير. */
    fun manageNotification(id: String, note: String): String? {
        guard(Res.REPORT, Cap.EDIT)?.let { return it }
        markNotificationRead(id)
        repo.mutate { st -> st.copy(audit = st.audit + audit("متابعة شكوى/ملاحظة", "إشعار", id, note, wellId)) }
        return null
    }

    fun auditNotes() = state.value.auditNotes.filter { it.wellId == wellId }
    fun maintenanceRecords() = state.value.maintenanceRecords.filter { it.wellId == wellId }
    fun deposits() = state.value.deposits.filter { it.wellId == wellId }

    /* ------------------- المرحلة الثالثة: المحاسب / المسؤول المالي ------------ */
    fun accountingEntries() = state.value.accountingEntries.filter { it.wellId == wellId }
    fun invoices() = state.value.invoices.filter { it.wellId == wellId }
    fun statements() = state.value.statements.filter { it.wellId == wellId }
    fun fundMovements() = state.value.payments.filter { it.wellId == wellId }.sortedByDescending { it.createdAt }
    fun stockMovements() = state.value.stockMovements.filter { it.wellId == wellId }.sortedByDescending { it.createdAt }
    fun reportData(type: StatementType, period: String) = FinancialReports.build(state.value, wellId, type, period)

    /** قيد دفتري: تسجيل إيراد/مصروف محاسبي بلا أثر نقدي على الصندوق. */
    fun addAccountingEntry(kind: String, amountText: String, account: String,
                            description: String, attachment: String = ""): String? {
        guard(Res.ACCOUNT_ENTRY, Cap.CREATE)?.let { return it }
        val amount = parseMoney(amountText)
        if (amount <= 0) return "أدخل مبلغًا صحيحًا"
        if (account.isBlank()) return "أدخل الحساب"
        val wid = wellId ?: return "اختر البئر"
        val actor = state.value.actor()
        val id = uid("AE")
        repo.mutate { st -> st.copy(
            accountingEntries = st.accountingEntries + AccountingEntry(id, wid, kind, amount,
                currentWell?.currency ?: Currency.YER, account.trim(), description.trim(),
                actor.id, actor.name, nowMillis(), listOfNotNull(attachment.trim().takeIf { it.isNotBlank() })),
            audit = st.audit + audit("إضافة قيد محاسبي", kind, id, "$account · ${formatMoney(amount)}", wid)) }
        return null
    }

    /** إصدار فاتورة: مستند فقط، القبض الفعلي للمحصّل. */
    fun issueInvoice(party: String, amountText: String, description: String,
                      attachment: String = ""): String? {
        guard(Res.INVOICE, Cap.CREATE)?.let { return it }
        val amount = parseMoney(amountText)
        if (amount <= 0) return "أدخل مبلغًا صحيحًا"
        if (party.isBlank()) return "أدخل اسم الطرف"
        val wid = wellId ?: return "اختر البئر"
        val actor = state.value.actor()
        val id = uid("INV")
        repo.mutate { st ->
            val (no, counters) = nextNo(currentWell?.code ?: "W", "FAC", st.counters, st)
            st.copy(
                invoices = st.invoices + Invoice(id, wid, no, party.trim(), amount,
                    currentWell?.currency ?: Currency.YER, description.trim(), actor.id, actor.name,
                    nowMillis(), listOfNotNull(attachment.trim().takeIf { it.isNotBlank() })),
                counters = counters,
                audit = st.audit + audit("إصدار فاتورة", "فاتورة", id, "$no · ${formatMoney(amount)}", wid)
            )
        }
        return null
    }

    /** إرفاق مستند مالي بسند قائم، مع أثر موثق. */
    fun attachDocument(voucherId: String, doc: String): String? {
        guard(Res.FINANCIAL_VOUCHER, Cap.EDIT)?.let { return it }
        if (doc.isBlank()) return "أدخل رقم/وصف المستند"
        val v = state.value.vouchers.firstOrNull { it.id == voucherId && it.wellId == wellId }
            ?: return "السند غير موجود"
        repo.mutate { st -> st.copy(
            vouchers = st.vouchers.map { if (it.id == voucherId) it.copy(attachments = it.attachments + doc.trim()) else it },
            audit = st.audit + audit("إرفاق مستند مالي", v.type.label(), voucherId, doc.trim(), v.wellId)) }
        return null
    }

    /** مراجعة سند (قراءة موثقة في سجل السند). */
    fun reviewVoucher(voucherId: String, note: String): String? {
        guard(Res.FINANCIAL_VOUCHER, Cap.VIEW)?.let { return it }
        val v = state.value.vouchers.firstOrNull { it.id == voucherId && it.wellId == wellId }
            ?: return "السند غير موجود"
        val actor = state.value.actor()
        val now = nowMillis()
        repo.mutate { st -> st.copy(
            vouchers = st.vouchers.map { if (it.id == voucherId) it.copy(
                auditTrail = it.auditTrail + VoucherAudit(VoucherAction.REVIEWED, actor.id,
                    actor.name, actor.role, now, it.status, 0L, note.ifBlank { "مراجعة محاسبية" })) else it },
            audit = st.audit + audit("مراجعة سند", v.type.label(), voucherId, note, v.wellId)) }
        return null
    }

    /** مطابقة رصيد الصندوق: كشف موثق بالمتوقع والفعلي والفرق. */
    fun reconcileFund(actualText: String, note: String): String? {
        guard(Res.FUND, Cap.RECONCILE)?.let { return it }
        val actual = parseMoney(actualText)
        val expected = boxBalance()
        val wid = wellId ?: return "اختر البئر"
        val actor = state.value.actor()
        val id = uid("REC")
        val lines = listOf("الرصيد المتوقع: ${formatMoney(expected)}",
            "الرصيد الفعلي: ${formatMoney(actual)}",
            "الفرق: ${formatMoney(actual - expected)}",
            "ملاحظة: ${note.ifBlank { "-" }}")
        repo.mutate { st -> st.copy(
            statements = st.statements + FinancialStatement(id, wid, StatementType.FUND_BALANCE,
                todayOnly(nowMillis()), lines, 0L, 0L, actual - expected, actor.id, actor.name, nowMillis()),
            audit = st.audit + audit("مطابقة رصيد الصندوق", "كشف", id,
                "متوقع ${formatMoney(expected)} / فعلي ${formatMoney(actual)} / فرق ${formatMoney(actual - expected)}", wid)) }
        return null
    }

    /** إرسال طلب اعتماد إلى الطرف الآخر (المدير للمحاسب، والمحاسب للمدير). */
    fun submitForApproval(voucherId: String): String? {
        guard(Res.FINANCIAL_VOUCHER, Cap.SUBMIT)?.let { return it }
        val v = state.value.vouchers.firstOrNull { it.id == voucherId && it.wellId == wellId }
            ?: return "السند غير موجود"
        if (v.createdBy != session?.userId) return "إرسال الاعتماد لمنشئ الطلب فقط"
        if (v.status != VoucherStatus.PENDING) return "الطلب أُرسل أو عُولج بالفعل"
        val target = approverRoleFor(v.type, v.creatorRole) ?: return "لا يوجد معتمد محدد"
        repo.mutate { st -> st.copy(
            notifications = st.notifications + notify("طلب اعتماد مالي", v.number, listOf(target), voucherId),
            audit = st.audit + audit("إرسال طلب اعتماد", v.type.label(), voucherId,
                "إلى ${target.label()}", v.wellId)) }
        return null
    }

    /** أمر توريد / صرف: يُعدّه المحاسب ويُرسل للاعتماد، ولا يُنفّذ نقداً بمجرد الإنشاء. */
    fun createSupplyOrder(amountText: String, supplier: String, item: String,
                           qtyText: String, unit: String, attachment: String = ""): String? {
        guard(Res.PURCHASE, Cap.SUBMIT)?.let { return it }
        val qty = qtyText.toIntOrNull() ?: return "أدخل كمية صحيحة"
        if (qty <= 0 || item.isBlank()) return "أدخل الصنف والكمية"
        return createFinancialVoucher(VoucherType.PURCHASE, amountText, supplier, PaymentMethod.DEFERRED,
            supplierName = supplier, itemName = item, itemUnit = unit, itemQty = qty,
            notes = item, attachments = listOfNotNull(attachment.trim().takeIf { it.isNotBlank() }))
    }

    fun createDisbursementOrder(amountText: String, purpose: String, attachment: String = ""): String? {
        guard(Res.EXPENSE, Cap.SUBMIT)?.let { return it }
        if (purpose.isBlank()) return "أدخل الغرض"
        return createFinancialVoucher(VoucherType.DISBURSEMENT, amountText, purpose,
            PaymentMethod.CASH, notes = purpose,
            attachments = listOfNotNull(attachment.trim().takeIf { it.isNotBlank() }))
    }

    /** إعداد كشف مالي بلقطة محسوبة من السجلات الفعلية، وحفظه في سجل الكشوف. */
    fun prepareStatement(type: StatementType, period: String): String? {
        guard(Res.STATEMENT, Cap.CREATE)?.let { return it }
        val data = FinancialReports.build(state.value, wellId, type, period)
        if (!data.available) return data.note
        val wid = wellId ?: return "اختر البئر"
        val actor = state.value.actor()
        val id = uid("ST")
        repo.mutate { st -> st.copy(
            statements = st.statements + FinancialStatement(id, wid, type, period, data.lines,
                data.totalIncome, data.totalExpense, data.surplus, actor.id, actor.name, nowMillis()),
            audit = st.audit + audit("إعداد كشف مالي", type.label(), id,
                "الفترة $period · ${data.lines.size} سطراً", wid)) }
        return null
    }

    /* ------------------- المرحلة الرابعة: المحصّل / أمين الصندوق -------------- */
    fun supplyOrders() = state.value.supplyOrders.filter { it.wellId == wellId }
    fun pettyCashFunds() = state.value.pettyCashFunds.filter { it.wellId == wellId }
    fun pettyCashRequests() = state.value.pettyCashRequests.filter { it.wellId == wellId }
    fun pettyCashMovements(fundId: String) = state.value.pettyCashMovements.filter { it.fundId == fundId && it.wellId == wellId }
    fun meterReadings() = state.value.meterReadings.filter { it.wellId == wellId }
    fun dailyCollection() = FinancialReports.build(state.value, wellId, StatementType.DAILY_REVENUE, todayOnly(nowMillis()))
    fun receipts() = state.value.payments.filter { it.wellId == wellId && it.kind == PaymentKind.COLLECTION }
        .sortedByDescending { it.createdAt }

    /**
     * سند قبض عند استلام المال فعلياً فقط. يرتبط بالمستفيد والسند/الدين،
     * يدعم القبض الجزئي، يحدّث المتبقي والصندوق، ويمنع تكرار نفس الإيصال.
     */
    fun recordReceipt(voucherId: String?, beneficiaryId: String?, amountText: String, receiptNo: String): String? {
        guard(Res.FUND, Cap.COLLECT)?.let { return it }
        val wid = wellId ?: return "اختر البئر"
        val actor = state.value.actor()
        var failure: String? = null
        repo.mutate { current ->
            val outcome = ReceiptExecution.apply(
                current, wid, actor, voucherId, beneficiaryId, parseMoney(amountText), receiptNo, nowMillis()
            )
            if (outcome is ReceiptOutcome.Success) outcome.state
            else {
                failure = (outcome as ReceiptOutcome.Denied).reason
                current
            }
        }
        return failure ?: repo.lastStorageError.value
    }

    /** المحاسب يُعد أمر التوريد؛ المحصّل فقط ينفّذ الإيداع الفعلي. */
    fun createBankSupplyOrder(amountText: String, purpose: String): String? {
        guard(Res.PURCHASE, Cap.CREATE)?.let { return it }
        val amount = parseMoney(amountText)
        if (amount <= 0) return "أدخل مبلغًا صحيحًا"
        if (purpose.isBlank()) return "أدخل الغرض"
        val wid = wellId ?: return "اختر البئر"
        val actor = state.value.actor(); val id = uid("SO")
        repo.mutate { st ->
            val (no, counters) = nextNo(currentWell?.code ?: "W", "SUP", st.counters, st)
            st.copy(
                supplyOrders = st.supplyOrders + SupplyOrder(id, wid, no, amount,
                    currentWell?.currency ?: Currency.YER, purpose.trim(), actor.id, actor.name, nowMillis()),
                counters = counters,
                notifications = st.notifications + notify("أمر توريد بانتظار الاعتماد", no, listOf(Role.MANAGER, Role.TREASURER), id),
                audit = st.audit + audit("إنشاء أمر توريد", "أمر توريد", id, "$no · ${formatMoney(amount)}", wid)
            )
        }
        return null
    }

    /** اعتماد أمر التوريد من المدير قبل السماح للمحصّل بتنفيذ الإيداع. */
    fun approveSupplyOrder(id: String): String? {
        guard(Res.SUPPLY_ORDER, Cap.APPROVE)?.let { return it }
        val order = state.value.supplyOrders.firstOrNull { it.id == id && it.wellId == wellId }
            ?: return "أمر التوريد غير موجود"
        val actor = state.value.actor()
        val check = checkSupplyOrderApproval(state.value, actor, order)
        if (check is PolicyResult.Denied) return check.reason
        repo.mutate { st -> st.copy(
            supplyOrders = st.supplyOrders.map {
                if (it.id == id) it.copy(approvedBy = actor.id, approvedByName = actor.name,
                    approvedAt = nowMillis(), status = "APPROVED") else it
            },
            audit = st.audit + audit("اعتماد أمر توريد", "أمر توريد", id,
                "${order.number} · ${actor.name}", order.wellId)) }
        return null
    }

    /** تسجيل الإيداع بعد حدوثه فعلياً: إشعار بنك + مرفق + تأكيد المبلغ، مرة واحدة. */
    fun executeBankDeposit(orderId: String, bankNoticeNo: String, attachment: String,
                           confirmedAmountText: String): String? {
        guard(Res.DEPOSIT, Cap.DEPOSIT)?.let { return it }
        val wid = wellId ?: return "اختر البئر"
        val order = state.value.supplyOrders.firstOrNull { it.id == orderId && it.wellId == wid }
            ?: return "أمر التوريد غير موجود"
        val actor = state.value.actor()
        val check = checkBankDeposit(state.value, actor, order, bankNoticeNo, attachment,
            parseMoney(confirmedAmountText))
        if (check is PolicyResult.Denied) return check.reason
        val amount = order.amount
        val key = "bank-deposit:$orderId"
        val now = nowMillis(); val depId = uid("DEP")
        val ok = repo.transactGuarded(key, actor, Res.DEPOSIT, Cap.DEPOSIT, wid) { st ->
            st.copy(
                deposits = st.deposits + DepositRecord(depId, wid, amount, order.currency,
                    "إشعار $bankNoticeNo", actor.id, actor.name, now, supplyOrderId = orderId,
                    bankNoticeNo = bankNoticeNo, attachment = attachment),
                payments = st.payments + Payment(uid("P"), uid("PAY"), wid, amount = amount,
                    currency = order.currency, method = PaymentMethod.CASH, kind = PaymentKind.DEPOSIT,
                    beforeApproval = false, createdBy = actor.id, createdByName = actor.name,
                    createdAt = now, note = "إيداع بنكي · إشعار $bankNoticeNo · ${order.number}"),
                supplyOrders = st.supplyOrders.map { if (it.id == orderId) it.copy(status = "EXECUTED", depositId = depId) else it },
                audit = st.audit + audit("تسجيل إيداع فعلي", "إيداع", depId,
                    "${order.number} · إشعار $bankNoticeNo · ${formatMoney(amount)}", wid)
            )
        }
        return if (ok) null else "رُفض تسجيل الإيداع"
    }

    fun reconcileDeposit(depositId: String): String? {
        guard(Res.DEPOSIT, Cap.RECONCILE)?.let { return it }
        val d = state.value.deposits.firstOrNull { it.id == depositId && it.wellId == wellId }
            ?: return "الإيداع غير موجود"
        if (d.reconciled) return "تمت المطابقة مسبقاً"
        val actor = state.value.actor()
        repo.mutate { st -> st.copy(
            deposits = st.deposits.map { if (it.id == depositId) it.copy(reconciled = true,
                reconciledBy = actor.name, reconciledAt = nowMillis()) else it },
            audit = st.audit + audit("مطابقة إيداع بنكي", "إيداع", depositId, d.bankNoticeNo, d.wellId)) }
        return null
    }

    /** عهدة نقدية: توقيعان مستقلان قبل التفعيل، ولا تجاوز للسقف. */
    fun createPettyCashFund(ceilingText: String, openingText: String): String? {
        guard(Res.PETTY_CASH, Cap.CREATE)?.let { return it }
        val ceiling = parseMoney(ceilingText); val opening = parseMoney(openingText)
        if (ceiling <= 0) return "أدخل سقف العهدة"
        if (opening < 0 || opening > ceiling) return "الرصيد الافتتاحي يجب أن يكون ضمن سقف العهدة"
        val wid = wellId ?: return "اختر البئر"; val actor = state.value.actor(); val id = uid("PC")
        repo.mutate { st -> st.copy(
            pettyCashFunds = st.pettyCashFunds + PettyCashFund(id, wid, ceiling, opening, opening,
                "PENDING", null, null, actor.id, actor.name, nowMillis()),
            audit = st.audit + audit("إنشاء عهدة نقدية", "عهدة", id, "السقف ${formatMoney(ceiling)}", wid)) }
        return null
    }

    fun approvePettyCashFund(id: String): String? {
        guard(Res.PETTY_CASH, Cap.APPROVE)?.let { return it }
        val f = state.value.pettyCashFunds.firstOrNull { it.id == id && it.wellId == wellId }
            ?: return "العهدة غير موجودة"
        if (f.status == "ACTIVE") return "العهدة مفعّلة بالفعل"
        val actor = state.value.actor()
        if (f.managerApproval?.userId == actor.id || f.accountantApproval?.userId == actor.id)
            return "يُمنع جمع التوقيعين في حساب واحد"
        val ap = Approval(actor.id, actor.name, nowMillis())
        val updated = when (actor.role) {
            Role.MANAGER -> f.copy(managerApproval = ap)
            Role.ACCOUNTANT -> f.copy(accountantApproval = ap)
            else -> return "التوقيع للمدير أو المحاسب فقط"
        }
        val active = updated.managerApproval != null && updated.accountantApproval != null
        repo.mutate { st -> st.copy(
            pettyCashFunds = st.pettyCashFunds.map { if (it.id == id) updated.copy(status = if (active) "ACTIVE" else "PENDING") else it },
            audit = st.audit + audit("توقيع عهدة نقدية", "عهدة", id,
                "${actor.role?.label()} · ${if (active) "اكتمل التوقيعان" else "بانتظار التوقيع الثاني"}", f.wellId)) }
        return null
    }

    /**
     * طلب صرف من العهدة (إنشاء فقط). لا يُصرف المبلغ هنا،
     * ولا يُعدّل رصيد العهدة قبل توقيع المسؤول المالي والمدير.
     */
    fun requestPettyCashExpense(fundId: String, amountText: String, description: String,
                               attachment: String): String? {
        guard(Res.PETTY_CASH, Cap.CREATE)?.let { return it }
        val f = state.value.pettyCashFunds.firstOrNull { it.id == fundId && it.wellId == wellId }
            ?: return "العهدة غير موجودة"
        val amount = parseMoney(amountText)
        if (amount <= 0) return "أدخل مبلغًا صحيحًا"
        if (amount > f.ceiling || amount > f.remaining) return "المبلغ خارج حدود العهدة"
        if (description.isBlank() || attachment.isBlank()) return "البيان والمرفق إلزاميان"
        val wid = wellId ?: return "اختر البئر"; val actor = state.value.actor(); val id = uid("PCR")
        repo.mutate { st -> st.copy(
            pettyCashRequests = st.pettyCashRequests + PettyCashRequest(id, wid, fundId, amount,
                description.trim(), attachment.trim(), actor.id, actor.name, nowMillis()),
            audit = st.audit + audit("طلب صرف عهدة", "عهدة", id,
                "${formatMoney(amount)} · $description", wid)) }
        return null
    }

    /** توقيع مستقل على طلب صرف العهدة — المدير والمحاسب، بلا اعتماد ذاتي. */
    fun approvePettyCashRequest(id: String): String? {
        guard(Res.PETTY_CASH, Cap.APPROVE)?.let { return it }
        val req = state.value.pettyCashRequests.firstOrNull { it.id == id && it.wellId == wellId }
            ?: return "الطلب غير موجود"
        val actor = state.value.actor()
        val check = checkPettyCashRequestApproval(state.value, actor, req)
        if (check is PolicyResult.Denied) return check.reason
        val ap = Approval(actor.id, actor.name, nowMillis())
        val updated = when (actor.role) {
            Role.MANAGER -> req.copy(managerApproval = ap)
            Role.ACCOUNTANT -> req.copy(accountantApproval = ap)
            else -> return "التوقيع للمدير أو المسؤول المالي فقط"
        }
        val approved = updated.managerApproval != null && updated.accountantApproval != null
        repo.mutate { st -> st.copy(
            pettyCashRequests = st.pettyCashRequests.map {
                if (it.id == id) updated.copy(status = if (approved) "APPROVED" else "PENDING") else it
            },
            audit = st.audit + audit("توقيع طلب عهدة", "عهدة", id,
                "${actor.role?.label()} · ${if (approved) "اكتمل التوقيعان" else "بانتظار التوقيع الثاني"}", req.wellId)) }
        return null
    }

    /** تنفيذ صرف العهدة بعد التوقيعين فقط، مرة واحدة، مع حركة موثقة. */
    fun executePettyCashRequest(id: String): String? {
        guard(Res.PETTY_CASH, Cap.EXECUTE)?.let { return it }
        val req = state.value.pettyCashRequests.firstOrNull { it.id == id && it.wellId == wellId }
            ?: return "الطلب غير موجود"
        val fund = state.value.pettyCashFunds.firstOrNull { it.id == req.fundId && it.wellId == wellId }
            ?: return "العهدة غير موجودة"
        val actor = state.value.actor()
        val check = checkPettyCashRequestExecution(state.value, actor, fund, req)
        if (check is PolicyResult.Denied) return check.reason
        val ok = repo.transactGuarded("petty-exec:$id", actor, Res.PETTY_CASH, Cap.EXECUTE, req.wellId) { st ->
            st.copy(
                pettyCashFunds = st.pettyCashFunds.map { if (it.id == fund.id) it.copy(remaining = it.remaining - req.amount) else it },
                pettyCashRequests = st.pettyCashRequests.map {
                    if (it.id == id) it.copy(status = "EXECUTED", executedAt = nowMillis()) else it
                },
                pettyCashMovements = st.pettyCashMovements + PettyCashMovement(uid("PCM"), req.wellId, fund.id,
                    "EXPENSE", req.amount, req.description, req.attachment, actor.id, actor.name, nowMillis()),
                audit = st.audit + audit("تنفيذ صرف عهدة", "عهدة", id,
                    "${formatMoney(req.amount)} · بعد توقيعي المدير والمحاسب", req.wellId)
            )
        }
        return if (ok) null else "رُفض التنفيذ أو نُفّذ مسبقاً"
    }

    /** مسار قديم محكوم: لا يسمح بصرف مباشر دون طلب معتمد بتوقيعين. */
    fun recordPettyCashExpense(fundId: String, amountText: String, description: String,
                               attachment: String, requestId: String = ""): String? {
        if (requestId.isBlank())
            return "يلزم طلب صرف عهدة معتمد بتوقيعي المسؤول المالي والمدير"
        return executePettyCashRequest(requestId)
    }

    fun settlePettyCash(fundId: String, amountText: String, note: String): String? {
        guard(Res.PETTY_CASH, Cap.EDIT)?.let { return it }
        val f = state.value.pettyCashFunds.firstOrNull { it.id == fundId && it.wellId == wellId }
            ?: return "العهدة غير موجودة"
        val actor = state.value.actor()
        val check = checkPettyCashSettlement(state.value, actor, f, parseMoney(amountText))
        if (check is PolicyResult.Denied) return check.reason
        val amount = parseMoney(amountText)
        val id = uid("PCM")
        repo.mutate { st -> st.copy(
            pettyCashFunds = st.pettyCashFunds.map { if (it.id == fundId) it.copy(remaining = it.remaining + amount) else it },
            pettyCashMovements = st.pettyCashMovements + PettyCashMovement(id, f.wellId, fundId,
                "SETTLEMENT", amount, note.ifBlank { "تسوية العهدة" }, "تسوية موثقة", actor.id, actor.name, nowMillis()),
            audit = st.audit + audit("تسوية عهدة نقدية", "عهدة", id, formatMoney(amount), f.wellId)) }
        return null
    }

    /** تكليف المحصّل بقراءة العدادات عند عدم توفر قارئ عدادات. */
    fun assignCollector(voucherId: String, collectorId: String): String? {
        guard(Res.METER_READING, Cap.ASSIGN)?.let { return it }
        val v = state.value.vouchers.firstOrNull { it.id == voucherId && it.wellId == wellId }
            ?: return "السند غير موجود"
        if (v.status != VoucherStatus.APPROVED) return "التكليف لسند معتمد فقط"
        val name = state.value.users.firstOrNull { it.id == collectorId }?.name ?: return "المحصّل غير موجود"
        repo.mutate { st -> st.copy(
            vouchers = st.vouchers.map { if (it.id == voucherId) it.copy(assignedCollectorId = collectorId,
                assignedCollectorName = name) else it },
            audit = st.audit + audit("تكليف بقراءة العدادات", "سند", voucherId, name, v.wellId)) }
        return null
    }

    fun recordMeterReading(voucherId: String, before: String, after: String): String? {
        guard(Res.METER_READING, Cap.CREATE)?.let { return it }
        val v = state.value.vouchers.firstOrNull { it.id == voucherId && it.wellId == wellId }
            ?: return "السند غير موجود"
        val check = checkMeterReading(state.value, state.value.actor(), v)
        if (check is PolicyResult.Denied) return check.reason
        if (before.isBlank() || after.isBlank()) return "أدخل القراءتين"
        val beforeNorm = SecurityManager.normalizeDigits(before).trim().replace('٫', '.').replace(',', '.')
        val afterNorm = SecurityManager.normalizeDigits(after).trim().replace('٫', '.').replace(',', '.')
        val beforeVal = runCatching { java.math.BigDecimal(beforeNorm) }.getOrNull()
            ?: return "القراءة السابقة غير صالحة رقمياً"
        val afterVal = runCatching { java.math.BigDecimal(afterNorm) }.getOrNull()
            ?: return "القراءة الحالية غير صالحة رقمياً"
        if (beforeVal < java.math.BigDecimal.ZERO || afterVal < java.math.BigDecimal.ZERO) {
            return "قراءة العداد لا تقبل قيماً سالبة"
        }
        if (afterVal < beforeVal) {
            return "يُمنع إنقاص العداد: القراءة اللاحقة أصغر من السابقة"
        }
        val prevWellAfter = state.value.meterReadings
            .filter { it.wellId == v.wellId }
            .mapNotNull { r -> runCatching { java.math.BigDecimal(SecurityManager.normalizeDigits(r.after).trim().replace('٫', '.').replace(',', '.')) }.getOrNull() }
            .maxOrNull()
        if (prevWellAfter != null && beforeVal < prevWellAfter) {
            return "القراءة السابقة ($beforeNorm) أقل من آخر قراءة عداد مسجلة للبئر (${prevWellAfter.toPlainString()})"
        }
        val actor = state.value.actor(); val id = uid("MR")
        repo.mutate { st -> st.copy(
            meterReadings = st.meterReadings + MeterReading(id, v.wellId, voucherId, beforeNorm, afterNorm,
                actor.id, actor.name, nowMillis()),
            audit = st.audit + audit("تسجيل قراءة عداد", "عداد", id, "$beforeNorm → $afterNorm", v.wellId)) }
        return null
    }

    /* ------------------------------- تقارير محسوبة --------------------------- */
    data class Summary(val vouchers: Int, val pending: Int, val approved: Int, val income: Long,
                       val dues: Long, val expenses: Long, val pumped: Int, val delivered: Int,
                       val payments: Int, val purchaseDue: Long)
    fun summary(): Summary {
        val s = state.value
        val vs = s.vouchers.filter { it.wellId == wellId }.distinctBy { it.id }
        val effectiveWaterOrAdmin = vs.filterNot { s.isConsolidatedIncrease(it) }
        val ps = s.payments.filter { it.wellId == wellId }
        val ex = s.expenses.filter { it.wellId == wellId }
        val pu = s.purchases.filter { it.wellId == wellId }
        return Summary(
            vouchers = vs.size,
            pending = vs.count { it.status == VoucherStatus.PENDING },
            approved = vs.count { it.status in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED) },
            income = ps.filter { it.kind == PaymentKind.INITIAL || it.kind == PaymentKind.REMAINING || it.kind == PaymentKind.COLLECTION }.sumOf { it.amount },
            dues = effectiveWaterOrAdmin.sumOf { it.remaining },
            expenses = ex.sumOf { it.paid } + pu.sumOf { it.paid },
            pumped = effectiveWaterOrAdmin.sumOf { it.pumpedQty },
            delivered = effectiveWaterOrAdmin.sumOf { it.deliveredQty },
            payments = ps.size,
            purchaseDue = pu.sumOf { it.remaining }
        )
    }
    fun boxBalance(): Long = boxBalanceOf(state.value, wellId)

    /* ---------- بوابة المستفيد والأجهزة الموثوقة والتصنيف والملف الشخصي --------- */

    fun calculateWaterOrderExact(
        well: Well?,
        qtyText: String,
        durationMinutesText: String = "0",
        litersText: String = "0"
    ): Long {
        if (well == null) return 0L
        return calculateWaterOrderTotalExact(
            well = well,
            quantityUnits = parseDecimalSafe(qtyText),
            durationMinutes = parseDecimalSafe(durationMinutesText),
            liters = parseDecimalSafe(litersText)
        )
    }

    fun submitBeneficiaryRegistration(
        wellId: String,
        name: String,
        phone: String,
        password: String,
        address: String = "",
        notes: String = ""
    ): String? {
        if (!repo.isReady.value) {
            runBlocking(Dispatchers.IO) { repo.ensureLoaded() }
        }
        val outcome = BeneficiaryExecution.submitRegistration(
            state.value, wellId, name, phone, password, address, notes, currentDeviceId, nowMillis()
        )
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        repo.mutate { (outcome as BeneficiaryOutcome.Success).state }
        return repo.lastStorageError.value
    }

    fun pendingBeneficiaryRegistrations() = state.value.beneficiaryRegistrations
        .filter { it.wellId == wellId && it.status == RegistrationStatus.PENDING_APPROVAL }
        .sortedByDescending { it.createdAt }

    fun approveBeneficiaryRegistration(requestId: String): String? {
        val wid = wellId ?: return "اختر البئر"
        guard(Res.BENEFICIARY, Cap.APPROVE, wid)?.let { return it }
        val outcome = BeneficiaryExecution.approveRegistration(state.value, requestId, state.value.actor(), nowMillis())
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        val ok = repo.transactGuarded("ben-reg-approve:$requestId", state.value.actor(), Res.BENEFICIARY, Cap.APPROVE, wid) {
            (outcome as BeneficiaryOutcome.Success).state
        }
        return if (ok) null else "تعذر اعتماد طلب تسجيل المستفيد"
    }

    fun rejectBeneficiaryRegistration(requestId: String, reason: String): String? {
        val wid = wellId ?: return "اختر البئر"
        guard(Res.BENEFICIARY, Cap.REJECT, wid)?.let { return it }
        val outcome = BeneficiaryExecution.rejectRegistration(state.value, requestId, state.value.actor(), reason, nowMillis())
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        repo.mutate { (outcome as BeneficiaryOutcome.Success).state }
        return null
    }

    fun submitDeviceChangeRequest(reason: String, userIdOverride: String? = null): String? {
        val targetUserId = userIdOverride ?: _blockedDeviceUserId.value ?: session?.userId ?: return "لا يوجد مستخدم محدد"
        val outcome = BeneficiaryExecution.submitDeviceChangeRequest(
            state.value, targetUserId, currentDeviceId, currentDeviceLabel, reason, nowMillis()
        )
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        repo.mutate { (outcome as BeneficiaryOutcome.Success).state }
        clearBlockedDevicePrompt()
        return null
    }

    fun pendingDeviceChangeRequests(): List<DeviceChangeRequest> {
        val st = state.value
        val actorRole = role ?: return emptyList()
        return st.deviceChangeRequests.filter { req ->
            if (req.status != DeviceRequestStatus.PENDING) return@filter false
            val targetIsBen = st.memberships.any {
                it.userId == req.userId && (req.wellId.isBlank() || it.wellId == req.wellId) &&
                    it.role == Role.BENEFICIARY && it.status == MembershipStatus.ACTIVE
            }
            when (actorRole) {
                Role.TREASURER -> targetIsBen && req.wellId == wellId
                Role.MANAGER -> !targetIsBen && (req.wellId == wellId || req.wellId.isBlank())
                Role.DEVELOPER -> !targetIsBen
                else -> false
            }
        }.sortedByDescending { it.createdAt }
    }

    fun trustedDevicesForUser(userId: String? = session?.userId) =
        state.value.trustedDevices.filter { it.userId == userId }.sortedByDescending { it.boundAt }

    fun deviceChangeRequestsForUser(userId: String? = session?.userId) =
        state.value.deviceChangeRequests.filter { it.userId == userId }.sortedByDescending { it.createdAt }

    fun reviewDeviceChangeRequest(requestId: String, approve: Boolean, note: String): String? {
        val req = state.value.deviceChangeRequests.firstOrNull { it.id == requestId } ?: return "الطلب غير موجود"
        val targetWell = req.wellId.ifBlank { null }
        guard(Res.DEVICE_ACCESS, if (approve) Cap.APPROVE else Cap.REJECT, targetWell)?.let { return it }
        val outcome = BeneficiaryExecution.reviewDeviceChangeRequest(
            state.value, requestId, state.value.actor(), approve, note, nowMillis()
        )
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        val next = (outcome as BeneficiaryOutcome.Success).state
        return if (approve) {
            val ok = repo.transactGuarded("device-approve:$requestId", state.value.actor(), Res.DEVICE_ACCESS, Cap.APPROVE, targetWell) { next }
            if (ok) null else "تم اعتماد طلب تغيير الجهاز مسبقاً"
        } else {
            repo.mutate { next }
            null
        }
    }

    fun myBeneficiary(): Beneficiary? = beneficiaryForUser(state.value, session?.userId, wellId)

    fun myWaterRequests(): List<WaterOrderRequest> = state.value.waterRequests
        .filter { it.wellId == wellId && it.beneficiaryUserId == session?.userId }
        .sortedByDescending { it.createdAt }

    fun wellWaterRequests(): List<WaterOrderRequest> = state.value.waterRequests
        .filter { it.wellId == wellId }
        .sortedByDescending { it.createdAt }

    fun pendingWaterRequests(): List<WaterOrderRequest> = wellWaterRequests()
        .filter { it.status in setOf(WaterRequestStatus.SUBMITTED, WaterRequestStatus.UNDER_REVIEW, WaterRequestStatus.RETURNED_FOR_EDIT) }

    fun submitBeneficiaryWaterRequest(
        requestType: WaterRequestType,
        linkedVoucherId: String?,
        qtyDecimalInput: String,
        durationMinutesText: String,
        litersText: String,
        paymentMethod: PaymentMethod,
        notes: String,
        saveAsDraft: Boolean = false
    ): String? {
        guard(Res.WATER_REQUEST, Cap.CREATE, wellId)?.let { return it }
        val mins = durationMinutesText.trim().toLongOrNull() ?: 0L
        val liters = litersText.trim().toLongOrNull() ?: 0L
        val outcome = BeneficiaryExecution.createWaterOrderRequest(
            state.value, state.value.actor(), requestType, linkedVoucherId,
            qtyDecimalInput, mins, liters, paymentMethod, notes, nowMillis(), saveAsDraft
        )
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        repo.mutate { (outcome as BeneficiaryOutcome.Success).state }
        return null
    }

    fun editBeneficiaryWaterRequest(
        requestId: String,
        qtyDecimalInput: String,
        durationMinutesText: String,
        litersText: String,
        paymentMethod: PaymentMethod,
        notes: String,
        submitNow: Boolean = true
    ): String? {
        guard(Res.WATER_REQUEST, Cap.EDIT, wellId)?.let { return it }
        val mins = durationMinutesText.trim().toLongOrNull() ?: 0L
        val liters = litersText.trim().toLongOrNull() ?: 0L
        val outcome = BeneficiaryExecution.editWaterOrderRequest(
            state.value, state.value.actor(), requestId, qtyDecimalInput, mins, liters,
            paymentMethod, notes, submitNow, nowMillis()
        )
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        repo.mutate { (outcome as BeneficiaryOutcome.Success).state }
        return null
    }

    fun cancelBeneficiaryWaterRequest(requestId: String, reason: String = ""): String? {
        guard(Res.WATER_REQUEST, Cap.ARCHIVE, wellId)?.let { return it }
        val outcome = BeneficiaryExecution.cancelWaterOrderRequest(
            state.value, state.value.actor(), requestId, reason, nowMillis()
        )
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        repo.mutate { (outcome as BeneficiaryOutcome.Success).state }
        return null
    }

    fun reviewBeneficiaryWaterRequest(requestId: String, action: WaterRequestStatus, reason: String): String? {
        guard(Res.WATER_REQUEST, if (action == WaterRequestStatus.REJECTED) Cap.REJECT else Cap.EDIT, wellId)?.let { return it }
        val outcome = BeneficiaryExecution.treasurerReturnOrRejectWaterRequest(
            state.value, state.value.actor(), requestId, action, reason, nowMillis()
        )
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        repo.mutate { (outcome as BeneficiaryOutcome.Success).state }
        return null
    }

    fun approveBeneficiaryWaterRequest(requestId: String): String? {
        val wid = wellId ?: return "اختر البئر"
        guard(Res.WATER_REQUEST, Cap.APPROVE, wid)?.let { return it }
        val outcome = BeneficiaryExecution.treasurerApproveWaterRequest(
            state.value, state.value.actor(), requestId, nowMillis()
        )
        if (outcome is BeneficiaryOutcome.Denied) return outcome.reason
        val ok = repo.transactGuarded("water-req-approve:$requestId", state.value.actor(), Res.WATER_REQUEST, Cap.APPROVE, wid) {
            (outcome as BeneficiaryOutcome.Success).state
        }
        return if (ok) {
            _selectedVoucherId.value = (outcome as BeneficiaryOutcome.Success).entityId
            null
        } else "تعذر اعتماد الطلب أو تم اعتماده مسبقاً"
    }

    fun classifyVisibleVouchers(classification: VoucherClassification): List<Voucher> =
        classifyVouchers(state.value, visibleVouchers(), classification)

    fun voucherInventorySummary(): VoucherInventorySummary =
        buildVoucherInventorySummary(state.value, visibleVouchers())

    fun myProfileStatement(): UserProfileStatement =
        BeneficiaryExecution.buildUserProfileStatement(state.value, session?.userId ?: "", role, wellId)

    fun centralOperations(filter: OperationFilter = OperationFilter.ALL): List<CentralOperation> =
        CentralOperations.operationsFor(state.value, role, session?.userId ?: "", wellId, filter)

    fun centralOperationById(operationId: String): CentralOperation? =
        centralOperations(OperationFilter.ALL).firstOrNull { it.operationId == operationId }

    fun syncQueueItems(): List<SyncQueueItem> = state.value.syncQueue
        .filter { role == Role.DEVELOPER || it.wellId == null || it.wellId == wellId }
        .sortedByDescending { it.createdAt }
}
