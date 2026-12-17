package com.agon.app.data

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/*
 * محرك المستفيد والأجهزة الموثوقة وطلبات المياه/الزيادة وملفي وحساباتي.
 * دوال خالصة قابلة للاختبار، تُطبّق في المستودع والـ ViewModel داخل معاملات ذرية.
 */

private fun bid(prefix: String) = "$prefix-" + UUID.randomUUID().toString().take(10).uppercase()

sealed class BeneficiaryOutcome {
    data class Success(val state: AppState, val entityId: String, val message: String = "") : BeneficiaryOutcome()
    data class Denied(val reason: String, val stateWithAudit: AppState? = null) : BeneficiaryOutcome()
}

sealed class DeviceLoginCheck {
    data class Allowed(val state: AppState) : DeviceLoginCheck()
    data class Blocked(val reason: String, val stateWithAudit: AppState, val boundDeviceId: String) : DeviceLoginCheck()
}

data class UserProfileStatement(
    val user: User?,
    val role: Role?,
    val activeWell: Well?,
    val organization: Organization?,
    val trustedDevice: TrustedDevice?,
    val activityLog: List<AuditEntry>,
    val isBeneficiary: Boolean,
    val beneficiary: Beneficiary?,
    val beneficiaryVouchers: List<Voucher>,
    val beneficiaryPayments: List<Payment>,
    val totalBilled: Long,
    val totalPaid: Long,
    val totalRemaining: Long,
    val staffPayments: List<Payment>,
    val staffPettyFunds: List<PettyCashFund>,
    val staffPettyRequests: List<PettyCashRequest>,
    val operationsSummary: UserOperationsSummary = UserOperationsSummary()
)

object BeneficiaryExecution {

    fun nextCounter(
        state: AppState,
        key: String,
        prefix: String,
        deviceId: String = state.session?.deviceId.orEmpty()
    ): Pair<Map<String, Long>, String> {
        val deviceTag = SecurityManager.shortDeviceTag(deviceId)
        val counterKey = if (deviceTag.isNotEmpty() && !key.endsWith("|$deviceTag")) "$key|$deviceTag" else key
        val effectivePrefix = if (deviceTag.isNotEmpty()) "$prefix-$deviceTag" else prefix
        var nextNum = (state.counters[counterKey] ?: 0L) + 1L
        var formatted: String
        while (true) {
            formatted = "$effectivePrefix-" + nextNum.toString().padStart(4, '0')
            val collision = state.waterRequests.any { it.requestNumber == formatted } ||
                state.vouchers.any { it.number == formatted }
            if (!collision) break
            nextNum++
        }
        val updated = state.counters + (counterKey to nextNum)
        return updated to formatted
    }

    fun appendSyncItem(
        state: AppState,
        entityType: String,
        entityId: String,
        action: String,
        wellId: String?,
        now: Long,
        deviceId: String = "",
        transactionKey: String = ""
    ): List<SyncQueueItem> = state.syncQueue + SyncQueueItem(
        id = bid("SYNC"),
        entityType = entityType,
        entityId = entityId,
        action = action,
        wellId = wellId,
        createdAt = now,
        status = if (state.isRemoteSyncConfigured) SyncItemStatus.PENDING_SYNC else SyncItemStatus.LOCAL_SAVED,
        deviceId = deviceId,
        transactionKey = transactionKey
    )

    // ===================== 1) التسجيل الذاتي للمستفيد =====================

    fun submitRegistration(
        state: AppState,
        wellId: String,
        name: String,
        phone: String,
        passwordRaw: String,
        address: String = "",
        notes: String = "",
        deviceId: String = "",
        now: Long
    ): BeneficiaryOutcome {
        val cleanName = name.trim()
        val cleanPhone = SecurityManager.normalizePhone(phone)
        if (cleanName.isBlank()) return BeneficiaryOutcome.Denied("اسم المستفيد مطلوب")
        if (cleanPhone.length < 6) return BeneficiaryOutcome.Denied("رقم الهاتف غير صحيح")
        if (passwordRaw.length < 4) return BeneficiaryOutcome.Denied("كلمة المرور يجب أن لا تقل عن 4 أحرف/أرقام")
        val well = state.wells.firstOrNull { it.id == wellId || it.code.equals(wellId.trim(), ignoreCase = true) }
            ?: return BeneficiaryOutcome.Denied("البئر المحدد غير موجود")

        // منع التكرار: مستخدم أو طلب معلق أو مستفيد مسجل بنفس رقم الهاتف
        if (state.users.any { SecurityManager.phoneMatches(it.phone, cleanPhone) || SecurityManager.phoneMatches(it.loginId, cleanPhone) })
            return BeneficiaryOutcome.Denied("رقم الهاتف مسجل مسبقاً في النظام — لا يمكن إنشاء حساب مكرر")
        if (state.beneficiaryRegistrations.any { SecurityManager.phoneMatches(it.phone, cleanPhone) && it.status == RegistrationStatus.PENDING_APPROVAL })
            return BeneficiaryOutcome.Denied("يوجد طلب تسجيل معلق بالفعل لهذا الرقم")
        if (state.beneficiaries.any { !it.archived && SecurityManager.phoneMatches(it.phone, cleanPhone) && it.userId != null })
            return BeneficiaryOutcome.Denied("يوجد مستفيد مرتبط مسبقاً بهذا الرقم")

        val req = BeneficiaryRegistrationRequest(
            id = bid("BREG"),
            wellId = well.id,
            name = cleanName,
            phone = cleanPhone,
            passwordHash = hashPassword(passwordRaw),
            address = address.trim(),
            notes = notes.trim(),
            status = RegistrationStatus.PENDING_APPROVAL,
            createdAt = now,
            deviceId = deviceId
        )
        val next = state.copy(
            beneficiaryRegistrations = state.beneficiaryRegistrations + req,
            notifications = state.notifications + AppNotification(
                bid("N"), well.id, listOf(Role.TREASURER.name),
                "طلب تسجيل مستفيد جديد", "$cleanName · $cleanPhone · ${well.name}", now, refId = req.id
            ),
            audit = state.audit + AuditEntry(
                bid("A"), req.id, cleanName, "تقديم طلب تسجيل مستفيد",
                "طلب تسجيل مستفيد", req.id, well.id, now,
                "هاتف: $cleanPhone · البئر: ${well.name}", Role.BENEFICIARY.name, "نجاح",
                previousStatus = "-", newStatus = RegistrationStatus.PENDING_APPROVAL.label(),
                deviceId = deviceId
            )
        ).let { st ->
            st.copy(syncQueue = appendSyncItem(st, "BeneficiaryRegistrationRequest", req.id, "CREATE", well.id, now, deviceId))
        }
        return BeneficiaryOutcome.Success(next, req.id, "تم إرسال طلب التسجيل وينتظر اعتماد أمين الصندوق")
    }

    fun approveRegistration(
        state: AppState,
        requestId: String,
        actor: Actor,
        now: Long
    ): BeneficiaryOutcome {
        val req = state.beneficiaryRegistrations.firstOrNull { it.id == requestId }
            ?: return BeneficiaryOutcome.Denied("طلب التسجيل غير موجود")
        val cap = requireCapability(state, actor, Res.BENEFICIARY, Cap.APPROVE, req.wellId)
        if (cap is PolicyResult.Denied) return BeneficiaryOutcome.Denied(cap.reason)
        if (actor.role != Role.TREASURER)
            return BeneficiaryOutcome.Denied("اعتماد تسجيل المستفيد من صلاحية أمين الصندوق فقط")
        if (req.status != RegistrationStatus.PENDING_APPROVAL)
            return BeneficiaryOutcome.Denied("تمت معالجة طلب التسجيل هذا مسبقاً")
        val well = state.wells.firstOrNull { it.id == req.wellId }
            ?: return BeneficiaryOutcome.Denied("البئر المرتبط غير موجود")

        // منع التكرار وربط المستفيد بأكثر من بئر
        if (state.users.any { SecurityManager.phoneMatches(it.phone, req.phone) || SecurityManager.phoneMatches(it.loginId, req.phone) })
            return BeneficiaryOutcome.Denied("الحساب مسجل مسبقاً — يُمنع التكرار")
        val existingBenMultiWell = state.beneficiaries.firstOrNull {
            !it.archived && SecurityManager.phoneMatches(it.phone, req.phone) && it.wellId != req.wellId && it.userId != null
        }
        if (existingBenMultiWell != null)
            return BeneficiaryOutcome.Denied("المستفيد مرتبط ببئر آخر — يُمنع ربط المستفيد بأكثر من بئر واحد")

        val txKey = "ben-reg-approve:$requestId"
        if (state.executedTransactionIds.contains(txKey))
            return BeneficiaryOutcome.Denied("تم اعتماد هذا الطلب مسبقاً")

        val userId = bid("U-BEN")
        val benId = bid("BEN")
        val memId = bid("M-BEN")
        val user = User(
            id = userId, name = req.name, phone = req.phone, loginId = req.phone,
            passwordHash = req.passwordHash, active = true, createdAt = now,
            isDeveloper = false, sessionGeneration = 1
        )
        val ben = Beneficiary(
            id = benId, wellId = req.wellId, name = req.name, phone = req.phone,
            address = req.address, notes = req.notes, archived = false, createdAt = now,
            userId = userId
        )
        val membership = Membership(
            id = memId, userId = userId, orgId = well.orgId, wellId = req.wellId,
            role = Role.BENEFICIARY, status = MembershipStatus.ACTIVE, createdAt = now
        )
        val devices = if (req.deviceId.isNotBlank()) {
            state.trustedDevices + TrustedDevice(
                id = bid("TD"), userId = userId, deviceId = req.deviceId,
                deviceLabel = "جهاز التسجيل", trusted = true, boundAt = now, active = true
            )
        } else state.trustedDevices

        val updatedReq = req.copy(
            status = RegistrationStatus.APPROVED,
            reviewedBy = actor.id, reviewedByName = actor.name, reviewedAt = now,
            createdUserId = userId, createdBeneficiaryId = benId
        )
        val sess = state.session
        val next = state.copy(
            users = state.users + user,
            beneficiaries = state.beneficiaries + ben,
            memberships = state.memberships + membership,
            trustedDevices = devices,
            beneficiaryRegistrations = state.beneficiaryRegistrations.map { if (it.id == requestId) updatedReq else it },
            executedTransactionIds = state.executedTransactionIds + txKey,
            notifications = state.notifications + AppNotification(
                bid("N"), req.wellId, listOf(Role.BENEFICIARY.name, Role.MANAGER.name),
                "تم اعتماد حساب مستفيد", "${req.name} · ${well.name}", now, refId = benId
            ),
            audit = state.audit + AuditEntry(
                bid("A"), actor.id, actor.name, "اعتماد تسجيل مستفيد",
                "مستفيد", benId, req.wellId, now,
                "الاسم: ${req.name} · الهاتف: ${req.phone} · البئر: ${well.name}",
                actor.role?.name, "نجاح",
                previousStatus = RegistrationStatus.PENDING_APPROVAL.label(),
                newStatus = RegistrationStatus.APPROVED.label(),
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        ).let { st ->
            st.copy(syncQueue = appendSyncItem(st, "BeneficiaryRegistrationRequest", requestId, "APPROVE", req.wellId, now, sess?.deviceId.orEmpty(), txKey))
        }
        return BeneficiaryOutcome.Success(next, benId, "تم اعتماد تسجيل المستفيد وتفعيل حسابه")
    }

    fun rejectRegistration(
        state: AppState,
        requestId: String,
        actor: Actor,
        reason: String,
        now: Long
    ): BeneficiaryOutcome {
        val req = state.beneficiaryRegistrations.firstOrNull { it.id == requestId }
            ?: return BeneficiaryOutcome.Denied("طلب التسجيل غير موجود")
        val cap = requireCapability(state, actor, Res.BENEFICIARY, Cap.REJECT, req.wellId)
        if (cap is PolicyResult.Denied) return BeneficiaryOutcome.Denied(cap.reason)
        if (actor.role != Role.TREASURER)
            return BeneficiaryOutcome.Denied("رفض تسجيل المستفيد من صلاحية أمين الصندوق فقط")
        if (req.status != RegistrationStatus.PENDING_APPROVAL)
            return BeneficiaryOutcome.Denied("تمت معالجة الطلب مسبقاً")
        if (reason.trim().isBlank())
            return BeneficiaryOutcome.Denied("سبب الرفض إلزامي")

        val updatedReq = req.copy(
            status = RegistrationStatus.REJECTED,
            reviewedBy = actor.id, reviewedByName = actor.name, reviewedAt = now,
            rejectionReason = reason.trim()
        )
        val sess = state.session
        val next = state.copy(
            beneficiaryRegistrations = state.beneficiaryRegistrations.map { if (it.id == requestId) updatedReq else it },
            audit = state.audit + AuditEntry(
                bid("A"), actor.id, actor.name, "رفض تسجيل مستفيد",
                "طلب تسجيل مستفيد", requestId, req.wellId, now,
                "الاسم: ${req.name} · السبب: ${reason.trim()}",
                actor.role?.name, "نجاح",
                previousStatus = RegistrationStatus.PENDING_APPROVAL.label(),
                newStatus = RegistrationStatus.REJECTED.label(),
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        )
        return BeneficiaryOutcome.Success(next, requestId, "تم رفض طلب التسجيل مع حفظ السبب")
    }

    /** منع ربط نفس حساب المستفيد بأكثر من بئر واحد عند إضافة العضوية مباشرة. */
    fun canBindBeneficiaryToWell(state: AppState, userId: String, wellId: String): PolicyResult {
        val existing = state.memberships.filter {
            it.userId == userId && it.role == Role.BENEFICIARY && it.status == MembershipStatus.ACTIVE
        }
        if (existing.any { it.wellId != wellId })
            return PolicyResult.Denied("المستفيد مرتبط ببئر آخر بالفعل — يُمنع ربطه بأكثر من بئر واحد")
        return PolicyResult.Allowed(Role.BENEFICIARY)
    }

    // ===================== 2) أمان الجهاز الموثوق =====================

    fun verifyOrBindDeviceOnLogin(
        state: AppState,
        user: User,
        role: Role,
        wellId: String?,
        deviceId: String,
        deviceLabel: String,
        now: Long
    ): DeviceLoginCheck {
        if (deviceId.isBlank()) return DeviceLoginCheck.Allowed(state)
        val activeDevices = state.trustedDevices.filter { it.userId == user.id && it.active && it.trusted }
        if (activeDevices.isEmpty()) {
            val bound = TrustedDevice(
                id = bid("TD"), userId = user.id, deviceId = deviceId,
                deviceLabel = deviceLabel.ifBlank { "الجهاز الأساسي" },
                trusted = true, boundAt = now, lastUsedAt = now, active = true
            )
            val next = state.copy(
                trustedDevices = state.trustedDevices + bound,
                audit = state.audit + AuditEntry(
                    bid("A"), user.id, user.name, "ربط جهاز موثوق",
                    "جهاز موثوق", bound.id, wellId, now,
                    "الربط الأول للجهاز ${deviceId.take(10)}", role.name, "نجاح",
                    previousStatus = "غير مربوط", newStatus = "مربوط", deviceId = deviceId
                )
            )
            return DeviceLoginCheck.Allowed(next)
        }
        val matched = activeDevices.firstOrNull { it.deviceId == deviceId }
        if (matched != null) {
            val next = state.copy(
                trustedDevices = state.trustedDevices.map {
                    if (it.id == matched.id) it.copy(lastUsedAt = now) else it
                }
            )
            return DeviceLoginCheck.Allowed(next)
        }
        val currentBoundId = activeDevices.first().deviceId
        val nextAudit = state.copy(
            audit = state.audit + AuditEntry(
                bid("A"), user.id, user.name, "محاولة دخول من جهاز غير موثوق",
                "الأمان", user.id, wellId, now,
                "الجهاز المرفوض: ${deviceId.take(10)} · الموثوق: ${currentBoundId.take(10)}",
                role.name, "مرفوض",
                previousStatus = "جهاز موثوق", newStatus = "محظور", deviceId = deviceId
            )
        )
        return DeviceLoginCheck.Blocked(
            "هذا الحساب مرتبط بجهاز موثوق آخر (${currentBoundId.take(10)}). يجب تقديم طلب تغيير جهاز واعتماده من أمين الصندوق أو المدير.",
            nextAudit,
            currentBoundId
        )
    }

    fun submitDeviceChangeRequest(
        state: AppState,
        userId: String,
        newDeviceId: String,
        newDeviceLabel: String,
        reason: String,
        now: Long
    ): BeneficiaryOutcome {
        val user = state.users.firstOrNull { it.id == userId && it.active }
            ?: return BeneficiaryOutcome.Denied("الحساب غير موجود أو موقوف")
        if (newDeviceId.isBlank()) return BeneficiaryOutcome.Denied("معرّف الجهاز الجديد غير متوفر")
        if (reason.trim().length < 3) return BeneficiaryOutcome.Denied("يرجى توضيح سبب طلب تغيير الجهاز")
        val existingPending = state.deviceChangeRequests.firstOrNull {
            it.userId == userId && it.newDeviceId == newDeviceId && it.status == DeviceRequestStatus.PENDING
        }
        if (existingPending != null)
            return BeneficiaryOutcome.Denied("يوجد طلب تغيير جهاز قيد المراجعة بالفعل لهذا الجهاز")
        val mem = state.memberships.firstOrNull { it.userId == userId && it.status == MembershipStatus.ACTIVE }
        val wellId = mem?.wellId ?: ""
        val oldId = state.trustedDevices.firstOrNull { it.userId == userId && it.active }?.deviceId.orEmpty()
        val req = DeviceChangeRequest(
            id = bid("DCR"), userId = userId, userName = user.name, wellId = wellId,
            oldDeviceId = oldId, newDeviceId = newDeviceId,
            newDeviceLabel = newDeviceLabel.ifBlank { "جهاز جديد" },
            reason = reason.trim(), status = DeviceRequestStatus.PENDING, createdAt = now
        )
        val isBen = mem?.role == Role.BENEFICIARY
        val next = state.copy(
            deviceChangeRequests = state.deviceChangeRequests + req,
            notifications = state.notifications + AppNotification(
                bid("N"), wellId.ifBlank { null },
                if (isBen) listOf(Role.TREASURER.name) else listOf(Role.MANAGER.name, Role.DEVELOPER.name),
                "طلب تغيير جهاز موثوق", "${user.name} · السبب: ${reason.trim()}", now, refId = req.id
            ),
            audit = state.audit + AuditEntry(
                bid("A"), user.id, user.name, "تقديم طلب تغيير جهاز",
                "جهاز موثوق", req.id, wellId.ifBlank { null }, now,
                "الجهاز الجديد: ${newDeviceId.take(10)} · السبب: ${reason.trim()}",
                mem?.role?.name, "نجاح",
                previousStatus = "جهاز قديم", newStatus = DeviceRequestStatus.PENDING.label(),
                deviceId = newDeviceId
            )
        )
        return BeneficiaryOutcome.Success(next, req.id, "تم إرسال طلب تغيير الجهاز للمراجعة والاعتماد")
    }

    fun reviewDeviceChangeRequest(
        state: AppState,
        requestId: String,
        actor: Actor,
        approve: Boolean,
        note: String,
        now: Long
    ): BeneficiaryOutcome {
        val req = state.deviceChangeRequests.firstOrNull { it.id == requestId }
            ?: return BeneficiaryOutcome.Denied("طلب تغيير الجهاز غير موجود")
        val cap = requireCapability(
            state, actor, Res.DEVICE_ACCESS,
            if (approve) Cap.APPROVE else Cap.REJECT,
            req.wellId.ifBlank { null }
        )
        if (cap is PolicyResult.Denied) return BeneficiaryOutcome.Denied(cap.reason)
        val targetIsBeneficiary = state.memberships.any {
            it.userId == req.userId && (req.wellId.isBlank() || it.wellId == req.wellId) &&
                it.role == Role.BENEFICIARY && it.status == MembershipStatus.ACTIVE
        }
        if (targetIsBeneficiary) {
            if (actor.role != Role.TREASURER)
                return BeneficiaryOutcome.Denied("الموافقة على تغيير جهاز المستفيد من صلاحية أمين الصندوق وحده")
        } else {
            if (actor.role !in listOf(Role.MANAGER, Role.DEVELOPER))
                return BeneficiaryOutcome.Denied("مراجعة طلب تغيير جهاز الموظف للمدير أو المطوّر فقط")
        }
        if (req.status != DeviceRequestStatus.PENDING)
            return BeneficiaryOutcome.Denied("تمت مراجعة هذا الطلب مسبقاً")
        if (!approve && note.trim().isBlank())
            return BeneficiaryOutcome.Denied("سبب الرفض إلزامي")

        val sess = state.session
        if (!approve) {
            val updated = req.copy(
                status = DeviceRequestStatus.REJECTED,
                reviewedBy = actor.id, reviewedByName = actor.name, reviewedAt = now,
                reviewNote = note.trim()
            )
            val next = state.copy(
                deviceChangeRequests = state.deviceChangeRequests.map { if (it.id == requestId) updated else it },
                audit = state.audit + AuditEntry(
                    bid("A"), actor.id, actor.name, "رفض تغيير جهاز",
                    "جهاز موثوق", requestId, req.wellId.ifBlank { null }, now,
                    "${req.userName} · السبب: ${note.trim()}", actor.role?.name, "نجاح",
                    previousStatus = DeviceRequestStatus.PENDING.label(),
                    newStatus = DeviceRequestStatus.REJECTED.label(),
                    deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
                )
            )
            return BeneficiaryOutcome.Success(next, requestId, "تم رفض طلب تغيير الجهاز")
        }

        val txKey = "device-approve:$requestId"
        if (state.executedTransactionIds.contains(txKey))
            return BeneficiaryOutcome.Denied("تم اعتماد هذا الطلب مسبقاً")

        val updatedDevices = state.trustedDevices.map {
            if (it.userId == req.userId && it.active) {
                it.copy(active = false, trusted = false, revokedAt = now, revokedReason = "اعتماد تغيير الجهاز (${req.id})")
            } else it
        } + TrustedDevice(
            id = bid("TD"), userId = req.userId, deviceId = req.newDeviceId,
            deviceLabel = req.newDeviceLabel.ifBlank { "الجهاز المعتمد" },
            trusted = true, boundAt = now, lastUsedAt = now, active = true
        )
        // ترقية جيل الجلسة لإبطال أي جلسة قديمة مفتوحة على الجهاز السابق مع الحفاظ على كامل الرصيد والسندات
        val updatedUsers = state.users.map {
            if (it.id == req.userId) it.copy(sessionGeneration = it.sessionGeneration + 1) else it
        }
        val invalidatedSession = if (state.session?.userId == req.userId && state.session.deviceId != req.newDeviceId) null else state.session
        val updatedReq = req.copy(
            status = DeviceRequestStatus.APPROVED,
            reviewedBy = actor.id, reviewedByName = actor.name, reviewedAt = now,
            reviewNote = note.trim().ifBlank { "تم الاعتماد" }
        )
        val next = state.copy(
            session = invalidatedSession,
            users = updatedUsers,
            trustedDevices = updatedDevices,
            deviceChangeRequests = state.deviceChangeRequests.map { if (it.id == requestId) updatedReq else it },
            executedTransactionIds = state.executedTransactionIds + txKey,
            notifications = state.notifications + AppNotification(
                bid("N"), req.wellId.ifBlank { null },
                listOf(Role.BENEFICIARY.name, Role.MANAGER.name, Role.TREASURER.name),
                "اعتماد تغيير الجهاز الموثوق",
                "${req.userName} · تم ربط الجهاز الجديد وإبطال الجهاز السابق", now, refId = req.id
            ),
            audit = state.audit + AuditEntry(
                bid("A"), actor.id, actor.name, "اعتماد تغيير جهاز وإبطال القديم",
                "جهاز موثوق", requestId, req.wellId.ifBlank { null }, now,
                "${req.userName} · القديم ${req.oldDeviceId.take(10)} → الجديد ${req.newDeviceId.take(10)}",
                actor.role?.name, "نجاح",
                previousStatus = DeviceRequestStatus.PENDING.label(),
                newStatus = DeviceRequestStatus.APPROVED.label(),
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        ).let { st ->
            st.copy(syncQueue = appendSyncItem(st, "DeviceChangeRequest", requestId, "APPROVE", req.wellId.ifBlank { null }, now, sess?.deviceId.orEmpty(), txKey))
        }
        return BeneficiaryOutcome.Success(next, requestId, "تم اعتماد الجهاز الجديد وإبطال الجهاز القديم مع الحفاظ على جميع السجلات")
    }

    // ===================== 3) طلبات المياه والزيادة للمستفيد =====================

    private val editableRequestStatuses = setOf(
        WaterRequestStatus.DRAFT,
        WaterRequestStatus.SUBMITTED,
        WaterRequestStatus.UNDER_REVIEW,
        WaterRequestStatus.RETURNED_FOR_EDIT
    )

    fun createWaterOrderRequest(
        state: AppState,
        actor: Actor,
        requestType: WaterRequestType,
        linkedVoucherId: String?,
        qtyDecimalInput: String,
        durationMinutes: Long,
        liters: Long,
        paymentMethod: PaymentMethod,
        notes: String,
        now: Long,
        saveAsDraft: Boolean = false
    ): BeneficiaryOutcome {
        val cap = requireCapability(state, actor, Res.WATER_REQUEST, Cap.CREATE, actor.wellId)
        if (cap is PolicyResult.Denied) return BeneficiaryOutcome.Denied(cap.reason)
        if (actor.role != Role.BENEFICIARY)
            return BeneficiaryOutcome.Denied("إرسال طلب المستفيد متاح لحساب المستفيد فقط")
        val wellId = actor.wellId ?: return BeneficiaryOutcome.Denied("لا يوجد بئر مرتبط بالحساب")
        val well = state.wells.firstOrNull { it.id == wellId }
            ?: return BeneficiaryOutcome.Denied("البئر غير موجود")
        val ben = beneficiaryForUser(state, actor.id, wellId)
            ?: return BeneficiaryOutcome.Denied("ملف المستفيد غير مربوط بهذا الحساب")

        val qtyBd = parseDecimalSafe(qtyDecimalInput)
        if (qtyBd <= BigDecimal.ZERO && durationMinutes <= 0L && liters <= 0L)
            return BeneficiaryOutcome.Denied("أدخل الكمية أو المدة أو اللترات المطلوبة")

        if (requestType == WaterRequestType.INCREASE) {
            val base = state.vouchers.firstOrNull {
                it.id == linkedVoucherId && it.wellId == wellId && it.beneficiaryId == ben.id
            } ?: return BeneficiaryOutcome.Denied("يجب ربط طلب الزيادة بسند مياه معتمد يخصك")
            if (base.type.category() != VoucherCategory.WATER_SALE ||
                base.status !in listOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
            ) return BeneficiaryOutcome.Denied("لا يُصدر طلب زيادة إلا لسند مياه معتمد")
            if (state.isConsolidatedIncrease(base))
                return BeneficiaryOutcome.Denied("اربِط طلب الزيادة بالسند الأصلي وليس بسند زيادة مُرحّل")
        }

        val effectiveUnits = when {
            qtyBd > BigDecimal.ZERO -> qtyBd
            liters > 0L -> BigDecimal(liters).divide(BigDecimal(well.conversionFactor.coerceAtLeast(1L)), 6, RoundingMode.HALF_UP)
            else -> BigDecimal.ZERO
        }
        val intQty = effectiveUnits.setScale(0, RoundingMode.CEILING).toInt().coerceAtLeast(1)
        val exactAmount = calculateWaterOrderTotalExact(
            well = well,
            quantityUnits = effectiveUnits,
            durationMinutes = BigDecimal(durationMinutes.coerceAtLeast(0L)),
            liters = BigDecimal(liters.coerceAtLeast(0L))
        )
        val (counters, reqNo) = nextCounter(state, "waterReq:$wellId", "REQ")
        val status = if (saveAsDraft) WaterRequestStatus.DRAFT else WaterRequestStatus.SUBMITTED
        val sess = state.session
        val req = WaterOrderRequest(
            id = bid("WR"),
            requestNumber = reqNo,
            wellId = well.id,
            orgId = well.orgId,
            beneficiaryId = ben.id,
            beneficiaryUserId = actor.id,
            beneficiaryName = ben.name,
            requestType = requestType,
            linkedVoucherId = if (requestType == WaterRequestType.INCREASE) linkedVoucherId else null,
            requestedQty = intQty,
            requestedQtyDecimal = effectiveUnits.stripTrailingZeros().toPlainString().ifBlank { "1" },
            durationMinutes = durationMinutes.coerceAtLeast(0L),
            requestedLiters = liters.coerceAtLeast(0L),
            unit = well.unitName,
            calculatedAmount = exactAmount,
            currency = well.currency,
            paymentMethod = paymentMethod,
            notes = notes.trim(),
            status = status,
            createdAt = now,
            updatedAt = now,
            operationId = bid("OP"),
            editHistory = listOf("${formatTime(now)}: إنشاء الطلب (${status.label()}) بواسطة ${ben.name}")
        )
        val next = state.copy(
            counters = counters,
            waterRequests = state.waterRequests + req,
            notifications = if (status == WaterRequestStatus.SUBMITTED) {
                state.notifications + AppNotification(
                    bid("N"), well.id, listOf(Role.TREASURER.name),
                    "${requestType.label()} جديد من مستفيد",
                    "$reqNo · ${ben.name} · ${moneyWithCurrency(exactAmount, well.currency)}", now, refId = req.id
                )
            } else state.notifications,
            audit = state.audit + AuditEntry(
                bid("A"), actor.id, actor.name, "إنشاء ${requestType.label()} مستفيد",
                requestType.label(), req.id, well.id, now,
                "$reqNo · الكمية ${req.requestedQtyDecimal} · المدة ${req.durationMinutes} د · ${moneyWithCurrency(exactAmount, well.currency)}",
                actor.role?.name, "نجاح",
                previousStatus = "-", newStatus = status.label(),
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        ).let { st ->
            st.copy(syncQueue = appendSyncItem(st, "WaterOrderRequest", req.id, "CREATE", well.id, now, sess?.deviceId.orEmpty()))
        }
        return BeneficiaryOutcome.Success(next, req.id, "تم حفظ الطلب (${status.label()})")
    }

    fun editWaterOrderRequest(
        state: AppState,
        actor: Actor,
        requestId: String,
        qtyDecimalInput: String,
        durationMinutes: Long,
        liters: Long,
        paymentMethod: PaymentMethod,
        notes: String,
        submitNow: Boolean = true,
        now: Long
    ): BeneficiaryOutcome {
        val req = state.waterRequests.firstOrNull { it.id == requestId }
            ?: return BeneficiaryOutcome.Denied("الطلب غير موجود")
        val cap = requireCapability(state, actor, Res.WATER_REQUEST, Cap.EDIT, req.wellId)
        if (cap is PolicyResult.Denied) return BeneficiaryOutcome.Denied(cap.reason)
        if (req.status !in editableRequestStatuses)
            return BeneficiaryOutcome.Denied("لا يمكن تعديل الطلب بعد اعتماده أو رفضه أو إلغائه (${req.status.label()})")
        val isOwner = actor.role == Role.BENEFICIARY && req.beneficiaryUserId == actor.id
        val isTreasurer = actor.role == Role.TREASURER
        if (!isOwner && !isTreasurer)
            return BeneficiaryOutcome.Denied("تعديل الطلب متاح لصاحبه المستفيد أو أمين الصندوق قبل الاعتماد فقط")

        val well = state.wells.firstOrNull { it.id == req.wellId }
            ?: return BeneficiaryOutcome.Denied("البئر غير موجود")
        val qtyBd = parseDecimalSafe(qtyDecimalInput)
        if (qtyBd <= BigDecimal.ZERO && durationMinutes <= 0L && liters <= 0L)
            return BeneficiaryOutcome.Denied("أدخل الكمية أو المدة أو اللترات المطلوبة")

        val effectiveUnits = when {
            qtyBd > BigDecimal.ZERO -> qtyBd
            liters > 0L -> BigDecimal(liters).divide(BigDecimal(well.conversionFactor.coerceAtLeast(1L)), 6, RoundingMode.HALF_UP)
            else -> BigDecimal.ZERO
        }
        val intQty = effectiveUnits.setScale(0, RoundingMode.CEILING).toInt().coerceAtLeast(1)
        val exactAmount = calculateWaterOrderTotalExact(
            well = well,
            quantityUnits = effectiveUnits,
            durationMinutes = BigDecimal(durationMinutes.coerceAtLeast(0L)),
            liters = BigDecimal(liters.coerceAtLeast(0L))
        )
        val nextStatus = if (isOwner && submitNow && (req.status == WaterRequestStatus.DRAFT || req.status == WaterRequestStatus.RETURNED_FOR_EDIT))
            WaterRequestStatus.SUBMITTED else req.status
        val sess = state.session
        val updated = req.copy(
            requestedQty = intQty,
            requestedQtyDecimal = effectiveUnits.stripTrailingZeros().toPlainString().ifBlank { "1" },
            durationMinutes = durationMinutes.coerceAtLeast(0L),
            requestedLiters = liters.coerceAtLeast(0L),
            calculatedAmount = exactAmount,
            paymentMethod = paymentMethod,
            notes = notes.trim(),
            status = nextStatus,
            updatedAt = now,
            editHistory = req.editHistory + "${formatTime(now)}: تعديل قبل الاعتماد بواسطة ${actor.name} (${actor.role?.label()}) -> كمية ${effectiveUnits.stripTrailingZeros().toPlainString()}, مدة $durationMinutes د"
        )
        val next = state.copy(
            waterRequests = state.waterRequests.map { if (it.id == requestId) updated else it },
            audit = state.audit + AuditEntry(
                bid("A"), actor.id, actor.name, "تعديل طلب مستفيد قبل الاعتماد",
                req.requestType.label(), req.id, req.wellId, now,
                "${req.requestNumber} · كمية ${req.requestedQtyDecimal} → ${updated.requestedQtyDecimal} · مبلغ ${moneyWithCurrency(exactAmount, well.currency)}",
                actor.role?.name, "نجاح",
                previousStatus = req.status.label(), newStatus = nextStatus.label(),
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        ).let { st ->
            st.copy(syncQueue = appendSyncItem(st, "WaterOrderRequest", req.id, "EDIT", req.wellId, now, sess?.deviceId.orEmpty()))
        }
        return BeneficiaryOutcome.Success(next, req.id, "تم حفظ التعديل قبل الاعتماد")
    }

    fun cancelWaterOrderRequest(
        state: AppState,
        actor: Actor,
        requestId: String,
        reason: String = "",
        now: Long
    ): BeneficiaryOutcome {
        val req = state.waterRequests.firstOrNull { it.id == requestId }
            ?: return BeneficiaryOutcome.Denied("الطلب غير موجود")
        val cap = requireCapability(state, actor, Res.WATER_REQUEST, Cap.ARCHIVE, req.wellId)
        if (cap is PolicyResult.Denied) return BeneficiaryOutcome.Denied(cap.reason)
        if (actor.role != Role.BENEFICIARY || req.beneficiaryUserId != actor.id)
            return BeneficiaryOutcome.Denied("إلغاء الطلب متاح للمستفيد صاحب الطلب فقط")
        if (req.status !in editableRequestStatuses)
            return BeneficiaryOutcome.Denied("ممنوع إلغاء الطلب بعد اعتماده أو معالجته نهائياً")

        val sess = state.session
        val updated = req.copy(
            status = WaterRequestStatus.CANCELLED_BEFORE_APPROVAL,
            returnOrRejectReason = reason.trim().ifBlank { "إلغاء من المستفيد قبل الاعتماد" },
            updatedAt = now,
            editHistory = req.editHistory + "${formatTime(now)}: إلغاء قبل الاعتماد بواسطة ${actor.name}"
        )
        val next = state.copy(
            waterRequests = state.waterRequests.map { if (it.id == requestId) updated else it },
            audit = state.audit + AuditEntry(
                bid("A"), actor.id, actor.name, "إلغاء طلب مستفيد قبل الاعتماد",
                req.requestType.label(), req.id, req.wellId, now,
                "${req.requestNumber} · ${updated.returnOrRejectReason}",
                actor.role?.name, "نجاح",
                previousStatus = req.status.label(), newStatus = WaterRequestStatus.CANCELLED_BEFORE_APPROVAL.label(),
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        )
        return BeneficiaryOutcome.Success(next, req.id, "تم إلغاء الطلب قبل الاعتماد")
    }

    fun treasurerReturnOrRejectWaterRequest(
        state: AppState,
        actor: Actor,
        requestId: String,
        action: WaterRequestStatus, // UNDER_REVIEW, RETURNED_FOR_EDIT, REJECTED
        reason: String,
        now: Long
    ): BeneficiaryOutcome {
        val req = state.waterRequests.firstOrNull { it.id == requestId }
            ?: return BeneficiaryOutcome.Denied("الطلب غير موجود")
        val neededCap = if (action == WaterRequestStatus.REJECTED) Cap.REJECT else Cap.EDIT
        val cap = requireCapability(state, actor, Res.WATER_REQUEST, neededCap, req.wellId)
        if (cap is PolicyResult.Denied) return BeneficiaryOutcome.Denied(cap.reason)
        if (actor.role != Role.TREASURER)
            return BeneficiaryOutcome.Denied("مراجعة طلبات المستفيدين لأمين الصندوق فقط")
        if (req.status == WaterRequestStatus.APPROVED || req.status == WaterRequestStatus.CANCELLED_BEFORE_APPROVAL || req.status == WaterRequestStatus.REJECTED)
            return BeneficiaryOutcome.Denied("لا يمكن تغيير حالة طلب منتهي (${req.status.label()})")
        if ((action == WaterRequestStatus.RETURNED_FOR_EDIT || action == WaterRequestStatus.REJECTED) && reason.trim().isBlank())
            return BeneficiaryOutcome.Denied("السبب إلزامي عند الإرجاع للتعديل أو الرفض")

        val sess = state.session
        val updated = req.copy(
            status = action,
            reviewedBy = actor.id, reviewedByName = actor.name, reviewedAt = now,
            updatedAt = now,
            returnOrRejectReason = reason.trim(),
            editHistory = req.editHistory + "${formatTime(now)}: ${action.label()} بواسطة ${actor.name} (${reason.trim()})"
        )
        val next = state.copy(
            waterRequests = state.waterRequests.map { if (it.id == requestId) updated else it },
            notifications = state.notifications + AppNotification(
                bid("N"), req.wellId, listOf(Role.BENEFICIARY.name),
                "تحديث حالة ${req.requestType.label()}",
                "${req.requestNumber} · ${action.label()} · ${reason.trim()}", now, refId = req.id
            ),
            audit = state.audit + AuditEntry(
                bid("A"), actor.id, actor.name, "مراجعة طلب مستفيد (${action.label()})",
                req.requestType.label(), req.id, req.wellId, now,
                "${req.requestNumber} · ${reason.trim()}", actor.role?.name, "نجاح",
                previousStatus = req.status.label(), newStatus = action.label(),
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        )
        return BeneficiaryOutcome.Success(next, req.id, "تم تحديث حالة الطلب إلى: ${action.label()}")
    }

    /**
     * اعتماد أمين الصندوق لطلب المستفيد:
     * 1) قفل الطلب نهائياً (APPROVED).
     * 2) توليد سند مياه أو زيادة معتمد تلقائياً برقم تسلسلي وبلا قبض نقدي تلقائي.
     * 3) إن كان زيادة يُربط بالسند الأصلي وتُحدّث أرصدته وكمياته تلقائياً.
     * 4) إطلاقه فوراً للتشغيل والتوزيع والحسابات دون تدخل المدير.
     */
    fun treasurerApproveWaterRequest(
        state: AppState,
        actor: Actor,
        requestId: String,
        now: Long
    ): BeneficiaryOutcome {
        val req = state.waterRequests.firstOrNull { it.id == requestId }
            ?: return BeneficiaryOutcome.Denied("الطلب غير موجود")
        val cap = requireCapability(state, actor, Res.WATER_REQUEST, Cap.APPROVE, req.wellId)
        if (cap is PolicyResult.Denied) return BeneficiaryOutcome.Denied(cap.reason)
        if (actor.role != Role.TREASURER)
            return BeneficiaryOutcome.Denied("اعتماد طلب المستفيد لأمين الصندوق فقط")
        if (req.status !in listOf(WaterRequestStatus.SUBMITTED, WaterRequestStatus.UNDER_REVIEW, WaterRequestStatus.RETURNED_FOR_EDIT))
            return BeneficiaryOutcome.Denied("يمكن اعتماد الطلب المرسل أو قيد المراجعة فقط (${req.status.label()})")

        val txKey = "water-req-approve:$requestId"
        if (state.executedTransactionIds.contains(txKey))
            return BeneficiaryOutcome.Denied("تم اعتماد هذا الطلب مسبقاً")

        val well = state.wells.firstOrNull { it.id == req.wellId }
            ?: return BeneficiaryOutcome.Denied("البئر غير موجود")
        val vType = if (req.requestType == WaterRequestType.INCREASE) VoucherType.INCREASE else VoucherType.WATER
        val prefix = if (vType == VoucherType.INCREASE) "INC" else "WTR"
        val (counters, voucherNo) = nextCounter(state, "voucher:${well.id}:${vType.name}", prefix)
        val voucherId = bid("V")
        val opId = req.operationId.ifBlank { "OP-$voucherId" }

        val pendingVoucher = Voucher(
            id = voucherId,
            number = voucherNo,
            wellId = well.id,
            orgId = well.orgId,
            type = vType,
            beneficiaryId = req.beneficiaryId,
            beneficiaryName = req.beneficiaryName,
            amount = req.calculatedAmount,
            paidAmount = 0L, // اعتماد السند لا يقبض مالاً تلقائياً
            discount = 0L,
            currency = req.currency,
            paymentMethod = req.paymentMethod,
            requestedQty = req.requestedQty.coerceAtLeast(1),
            unit = req.unit.ifBlank { well.unitName },
            priceSnapshot = well.pricePerUnit,
            energy = well.energy,
            saleMethod = well.saleMethod,
            status = VoucherStatus.PENDING,
            createdBy = actor.id,
            createdByName = actor.name,
            createdAt = now,
            wellName = well.name,
            wellCode = well.code,
            managerName = well.managerName,
            notes = buildString {
                append("مولّد من طلب المستفيد ${req.requestNumber}")
                if (req.notes.isNotBlank()) append(" · ${req.notes}")
            },
            maxSessions = req.requestedQty.coerceIn(1, 9999),
            linkedVoucherId = req.linkedVoucherId,
            creatorRole = Role.TREASURER,
            requiredApproverRole = Role.TREASURER,
            operationId = opId,
            requestId = req.id,
            durationMinutes = req.durationMinutes,
            requestedQtyDecimal = req.requestedQtyDecimal,
            auditTrail = listOf(
                VoucherAudit(
                    VoucherAction.CREATED, actor.id, actor.name, Role.TREASURER, now, VoucherStatus.PENDING, 0L,
                    "توليد سند من طلب المستفيد ${req.requestNumber} · المستفيد: ${req.beneficiaryName}"
                )
            )
        )

        val preApplyState = state.copy(
            counters = counters,
            vouchers = state.vouchers + pendingVoucher
        )
        val applied = VoucherExecution.apply(preApplyState, voucherId, actor.id, actor.name, actor.role, now)
        if (applied is ExecutionOutcome.Denied) return BeneficiaryOutcome.Denied(applied.reason)
        val afterExec = (applied as ExecutionOutcome.Success).state

        val updatedReq = req.copy(
            status = WaterRequestStatus.APPROVED,
            reviewedBy = actor.id, reviewedByName = actor.name, reviewedAt = now,
            updatedAt = now,
            generatedVoucherId = voucherId,
            operationId = opId,
            editHistory = req.editHistory + "${formatTime(now)}: اعتماد وتوليد السند $voucherNo بواسطة ${actor.name}"
        )
        val sess = state.session
        val next = afterExec.copy(
            waterRequests = afterExec.waterRequests.map { if (it.id == requestId) updatedReq else it },
            executedTransactionIds = afterExec.executedTransactionIds + txKey,
            audit = afterExec.audit + AuditEntry(
                bid("A"), actor.id, actor.name, "اعتماد طلب مستفيد وتوليد سند",
                req.requestType.label(), req.id, well.id, now,
                "${req.requestNumber} → $voucherNo · ${req.beneficiaryName} · ${moneyWithCurrency(req.calculatedAmount, req.currency)}",
                actor.role?.name, "نجاح",
                previousStatus = req.status.label(), newStatus = WaterRequestStatus.APPROVED.label(),
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        ).let { st ->
            st.copy(syncQueue = appendSyncItem(st, "WaterOrderRequest", req.id, "APPROVE", well.id, now, sess?.deviceId.orEmpty(), txKey))
        }
        return BeneficiaryOutcome.Success(next, voucherId, "تم اعتماد الطلب وتوليد السند $voucherNo وإطلاقه تلقائياً")
    }

    // ===================== 4) ملفي وحساباتي =====================

    fun buildUserProfileStatement(
        state: AppState,
        userId: String,
        role: Role?,
        wellId: String?
    ): UserProfileStatement {
        val user = if (role == Role.DEVELOPER) {
            User("DEV", "المطوّر الأساسي", "-", "dev", "", active = true, isDeveloper = true)
        } else {
            state.users.firstOrNull { it.id == userId }
        }
        val activeWell = wellId?.let { wid -> state.wells.firstOrNull { it.id == wid } }
        val org = activeWell?.let { w -> state.organizations.firstOrNull { it.id == w.orgId } }
        val device = state.trustedDevices.firstOrNull { it.userId == userId && it.active && it.trusted }
        val myActivity = state.audit.filter {
            it.actorId == userId && (wellId == null || it.wellId == null || it.wellId == wellId || role == Role.DEVELOPER)
        }.sortedByDescending { it.at }

        val opSummary = CentralOperations.userLinkedOperations(state, userId, role, wellId)

        if (role == Role.BENEFICIARY) {
            val ben = beneficiaryForUser(state, userId, wellId)
            val vouchers = if (ben != null) {
                state.vouchers.filter {
                    it.wellId == wellId && it.beneficiaryId == ben.id &&
                        it.type.category() == VoucherCategory.WATER_SALE
                }.sortedByDescending { it.createdAt }
            } else emptyList()
            val activeSales = vouchers.filter {
                !state.isConsolidatedIncrease(it) &&
                    it.status in setOf(VoucherStatus.APPROVED, VoucherStatus.EXECUTED, VoucherStatus.CLOSED)
            }
            val voucherIds = vouchers.map { it.id }.toSet()
            val payments = state.payments.filter {
                it.wellId == wellId &&
                    (it.kind == PaymentKind.COLLECTION || it.kind == PaymentKind.INITIAL || it.kind == PaymentKind.REMAINING) &&
                    ((ben != null && it.beneficiaryId == ben.id) || (it.voucherId != null && it.voucherId in voucherIds))
            }.sortedByDescending { it.createdAt }
            return UserProfileStatement(
                user = user,
                role = role,
                activeWell = activeWell,
                organization = org,
                trustedDevice = device,
                activityLog = myActivity,
                isBeneficiary = true,
                beneficiary = ben,
                beneficiaryVouchers = vouchers,
                beneficiaryPayments = payments,
                totalBilled = activeSales.sumOf { (it.amount - it.discount).coerceAtLeast(0L) },
                totalPaid = activeSales.sumOf { it.paidAmount },
                totalRemaining = activeSales.sumOf { it.remaining },
                staffPayments = emptyList(),
                staffPettyFunds = emptyList(),
                staffPettyRequests = emptyList(),
                operationsSummary = opSummary
            )
        }

        // للموظفين والمطوّر: حركات مالية حقيقية مرتبطة بالحساب فقط (بلا أرقام مصطنعة)
        val staffPays = if (wellId != null && role != Role.DEVELOPER) {
            state.payments.filter { it.wellId == wellId && it.createdBy == userId }.sortedByDescending { it.createdAt }
        } else emptyList()
        val staffFunds = if (wellId != null && role != Role.DEVELOPER) {
            state.pettyCashFunds.filter { it.wellId == wellId && it.createdBy == userId }
        } else emptyList()
        val staffReqs = if (wellId != null && role != Role.DEVELOPER) {
            state.pettyCashRequests.filter { it.wellId == wellId && it.createdBy == userId }
        } else emptyList()

        return UserProfileStatement(
            user = user,
            role = role,
            activeWell = activeWell,
            organization = org,
            trustedDevice = device,
            activityLog = myActivity,
            isBeneficiary = false,
            beneficiary = null,
            beneficiaryVouchers = emptyList(),
            beneficiaryPayments = emptyList(),
            totalBilled = 0L,
            totalPaid = 0L,
            totalRemaining = 0L,
            staffPayments = staffPays,
            staffPettyFunds = staffFunds,
            staffPettyRequests = staffReqs,
            operationsSummary = opSummary
        )
    }
}
