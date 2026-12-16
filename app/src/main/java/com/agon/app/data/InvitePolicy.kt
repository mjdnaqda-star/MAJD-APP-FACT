package com.agon.app.data

import java.util.UUID

/*
 * سياسات وتنفيذ الدعوات — طبقة خالصة مستقلة عن الواجهة.
 * تُفرض قبل كل إنشاء/إلغاء/إعادة إصدار/قبول، وتُسجّل كل محاولة (نجاحاً أو رفضاً) في سجل التدقيق.
 */

sealed class InviteOutcome {
    data class Success(val state: AppState, val invite: Invitation?) : InviteOutcome()
    data class Denied(val stateWithAudit: AppState, val reason: String) : InviteOutcome()
}

private fun inviteAuditId(): String = "A-" + UUID.randomUUID().toString().take(8).uppercase()

private fun deniedAudit(
    state: AppState,
    actor: Actor,
    action: String,
    entityId: String,
    wellId: String?,
    now: Long,
    reason: String,
    auditId: String = inviteAuditId()
): InviteOutcome.Denied {
    val entry = AuditEntry(
        id = auditId,
        actorId = actor.id.ifBlank { "-" },
        actorName = actor.name.ifBlank { "غير معروف" },
        action = action,
        entity = "دعوة",
        entityId = entityId,
        wellId = wellId,
        at = now,
        details = reason,
        actorRole = actor.role?.name,
        result = "مرفوض"
    )
    return InviteOutcome.Denied(state.copy(audit = state.audit + entry), reason)
}

/** التحقق من صلاحية إنشاء دعوة مدير — محصور بالمطوّر الأساسي فقط. */
fun checkCreateManagerInvite(state: AppState, actor: Actor): PolicyResult {
    if (actor.role == null) return PolicyResult.Denied("لا توجد جلسة مصرّح بها")
    if (actor.role == Role.MANAGER) return PolicyResult.Denied("لا يسمح للمدير بإنشاء دعوة مدير آخر")
    if (actor.role != Role.DEVELOPER) return PolicyResult.Denied("إنشاء دعوة مدير للمطوّر الأساسي فقط")
    val devPerms = rolePermissions[Role.DEVELOPER].orEmpty()
    if (Perm.CREATE_MANAGER_INVITE !in devPerms || Perm.MANAGE_USERS_INVITES !in devPerms) {
        return PolicyResult.Denied("حساب المطوّر لا يملك صلاحية إدارة المستخدمين والدعوات")
    }
    val manageCap = requireCapability(state, actor, Res.INVITE, Cap.MANAGE_USERS, null)
    if (manageCap is PolicyResult.Denied) return manageCap
    return requireCapability(state, actor, Res.INVITE, Cap.CREATE, null)
}

/** التحقق من صلاحية إنشاء دعوة موظف/محاسب — محصور بمدير البئر ولنفس بئره فقط. */
fun checkCreateStaffInvite(
    state: AppState,
    actor: Actor,
    requestedWellId: String?,
    targetRole: Role
): PolicyResult {
    if (actor.role == null) return PolicyResult.Denied("لا توجد جلسة مصرّح بها")
    if (actor.role == Role.DEVELOPER) {
        return PolicyResult.Denied("دعوات الموظفين والمحاسبين مخصصة لمدير البئر فقط")
    }
    if (actor.role != Role.MANAGER) {
        return PolicyResult.Denied("إنشاء دعوات الموظفين لمدير البئر فقط")
    }
    if (targetRole == Role.DEVELOPER || targetRole == Role.MANAGER) {
        return PolicyResult.Denied("لا يمكن للمدير إنشاء دعوة مدير أو مطوّر")
    }
    val wid = requestedWellId?.trim().takeIf { !it.isNullOrBlank() }
        ?: return PolicyResult.Denied("اختر البئر أولًا")
    if (actor.wellId != null && actor.wellId != wid) {
        return PolicyResult.Denied("ممنوع إنشاء دعوة مستخدم لبئر آخر خارج البئر المخصص لك")
    }
    val manageCap = requireCapability(state, actor, Res.INVITE, Cap.MANAGE_USERS, wid)
    if (manageCap is PolicyResult.Denied) return manageCap
    val createCap = requireCapability(state, actor, Res.INVITE, Cap.CREATE, wid)
    if (createCap is PolicyResult.Denied) return createCap
    if (state.wells.none { it.id == wid }) {
        return PolicyResult.Denied("البئر غير موجود")
    }
    return PolicyResult.Allowed(Role.MANAGER)
}

/** التحقق من صلاحية إلغاء الدعوة مع عزل البئر والدور. */
fun checkCancelInvite(state: AppState, actor: Actor, inv: Invitation): PolicyResult {
    if (actor.role == null) return PolicyResult.Denied("لا توجد جلسة مصرّح بها")
    if (actor.role != Role.DEVELOPER && actor.role != Role.MANAGER) {
        return PolicyResult.Denied("إلغاء الدعوات للمطوّر أو المدير فقط")
    }
    if (actor.role == Role.DEVELOPER) {
        if (Perm.CANCEL_INVITE !in rolePermissions[Role.DEVELOPER].orEmpty()) {
            return PolicyResult.Denied("لا تملك صلاحية إلغاء الدعوات")
        }
        val cap = requireCapability(state, actor, Res.INVITE, Cap.ARCHIVE, null)
        if (cap is PolicyResult.Denied) return cap
    } else {
        if (inv.role == Role.MANAGER || inv.role == Role.DEVELOPER) {
            return PolicyResult.Denied("الدعوة خارج نطاق صلاحيتك — لا يمكن للمدير إلغاء دعوة مدير")
        }
        if (inv.wellId.isNullOrBlank() || (actor.wellId != null && inv.wellId != actor.wellId)) {
            return PolicyResult.Denied("ممنوع إلغاء دعوة خارج البئر المخصص لك")
        }
        val cap = requireCapability(state, actor, Res.INVITE, Cap.ARCHIVE, inv.wellId)
        if (cap is PolicyResult.Denied) return cap
        val m = state.memberships.firstOrNull {
            it.userId == actor.id && it.wellId == inv.wellId &&
                it.status == MembershipStatus.ACTIVE && it.role == Role.MANAGER
        }
        if (m != null && m.allowedPermissions.isNotEmpty() && Perm.CANCEL_INVITE.name !in m.allowedPermissions) {
            return PolicyResult.Denied("صلاحية إلغاء الدعوات غير ممنوحة لهذا المدير")
        }
    }
    if (inv.status != InviteStatus.PENDING) {
        return PolicyResult.Denied("لا يمكن إلغاء دعوة غير معلقة")
    }
    return PolicyResult.Allowed(actor.role)
}

/** التحقق من صلاحية إعادة إصدار الدعوة مع عزل البئر والدور. */
fun checkReissueInvite(state: AppState, actor: Actor, inv: Invitation): PolicyResult {
    if (actor.role == null) return PolicyResult.Denied("لا توجد جلسة مصرّح بها")
    if (actor.role != Role.DEVELOPER && actor.role != Role.MANAGER) {
        return PolicyResult.Denied("إعادة إصدار الدعوات للمطوّر أو المدير فقط")
    }
    if (actor.role == Role.DEVELOPER) {
        val devPerms = rolePermissions[Role.DEVELOPER].orEmpty()
        if (Perm.MANAGE_USERS_INVITES !in devPerms ||
            (inv.role == Role.MANAGER && Perm.CREATE_MANAGER_INVITE !in devPerms)
        ) {
            return PolicyResult.Denied("لا تملك صلاحية إعادة إصدار هذه الدعوة")
        }
        val manageCap = requireCapability(state, actor, Res.INVITE, Cap.MANAGE_USERS, null)
        if (manageCap is PolicyResult.Denied) return manageCap
        val createCap = requireCapability(state, actor, Res.INVITE, Cap.CREATE, null)
        if (createCap is PolicyResult.Denied) return createCap
    } else {
        if (inv.role == Role.MANAGER || inv.role == Role.DEVELOPER) {
            return PolicyResult.Denied("الدعوة خارج نطاق صلاحيتك — لا يمكن للمدير إعادة إصدار دعوة مدير")
        }
        if (inv.wellId.isNullOrBlank() || (actor.wellId != null && inv.wellId != actor.wellId)) {
            return PolicyResult.Denied("ممنوع إعادة إصدار دعوة خارج البئر المخصص لك")
        }
        val manageCap = requireCapability(state, actor, Res.INVITE, Cap.MANAGE_USERS, inv.wellId)
        if (manageCap is PolicyResult.Denied) return manageCap
        val createCap = requireCapability(state, actor, Res.INVITE, Cap.CREATE, inv.wellId)
        if (createCap is PolicyResult.Denied) return createCap
        val m = state.memberships.firstOrNull {
            it.userId == actor.id && it.wellId == inv.wellId &&
                it.status == MembershipStatus.ACTIVE && it.role == Role.MANAGER
        }
        if (m != null && m.allowedPermissions.isNotEmpty() && Perm.MANAGE_INVITES.name !in m.allowedPermissions) {
            return PolicyResult.Denied("صلاحية إعادة إصدار الدعوات غير ممنوحة لهذا المدير")
        }
    }
    if (inv.status == InviteStatus.ACCEPTED) {
        return PolicyResult.Denied("لا يمكن إعادة إصدار دعوة مقبولة بالفعل")
    }
    return PolicyResult.Allowed(actor.role)
}

object InviteExecution {

    fun createManagerInvite(
        state: AppState,
        actor: Actor,
        orgId: String,
        wellId: String?,
        phone: String,
        allowCreateWell: Boolean,
        managerName: String = "",
        allowedPermissions: List<Perm> = emptyList(),
        inviteId: String,
        code: String,
        now: Long,
        auditId: String = inviteAuditId()
    ): InviteOutcome {
        val check = checkCreateManagerInvite(state, actor)
        if (check is PolicyResult.Denied) {
            return deniedAudit(state, actor, "محاولة إنشاء دعوة مدير", "-", wellId, now, check.reason, auditId)
        }
        if (orgId.isBlank() || state.organizations.none { it.id == orgId }) {
            return deniedAudit(state, actor, "محاولة إنشاء دعوة مدير", "-", wellId, now, "اختر مؤسسة صحيحة", auditId)
        }
        val cleanPhone = SecurityManager.normalizePhone(phone)
        if (cleanPhone.isBlank()) {
            return deniedAudit(state, actor, "محاولة إنشاء دعوة مدير", "-", wellId, now, "أدخل رقم هاتف المدير", auditId)
        }
        if (!allowCreateWell && wellId.isNullOrBlank()) {
            return deniedAudit(state, actor, "محاولة إنشاء دعوة مدير", "-", null, now, "اختر البئر الموجود", auditId)
        }
        if (!allowCreateWell && state.wells.none { it.id == wellId && it.orgId == orgId }) {
            return deniedAudit(
                state, actor, "محاولة إنشاء دعوة مدير", "-", wellId, now,
                "البئر المحدد لا يتبع المؤسسة المختارة", auditId
            )
        }
        if (allowedPermissions.any { it in developerExclusivePermissions }) {
            return deniedAudit(
                state, actor, "محاولة إنشاء دعوة مدير", "-", wellId, now,
                "لا يُسمح بمنح صلاحيات المطوّر الأساسي ضمن دعوة مدير", auditId
            )
        }
        val basePerms = if (allowCreateWell && allowedPermissions.isNotEmpty() && Perm.MANAGE_WELLS !in allowedPermissions) {
            allowedPermissions + Perm.MANAGE_WELLS
        } else allowedPermissions
        val cleanPerms = sanitizeManagerPermissions(basePerms).map { it.name }
        val targetWell = if (allowCreateWell) null else wellId
        val type = if (allowCreateWell) InviteType.CREATE_WELL else InviteType.EXISTING_WELL
        val inv = Invitation(
            id = inviteId,
            code = code,
            phone = cleanPhone,
            role = Role.MANAGER,
            orgId = orgId,
            wellId = targetWell,
            type = type,
            createdAt = now,
            expiresAt = now + 7L * 24 * 3600 * 1000,
            createdBy = actor.id,
            createdByName = actor.name,
            targetName = managerName.trim(),
            allowedPermissions = cleanPerms
        )
        val permSummary = if (cleanPerms.isEmpty()) "الصلاحيات القياسية للمدير" else "${cleanPerms.size} صلاحيات محددة"
        val entry = AuditEntry(
            id = auditId,
            actorId = actor.id,
            actorName = actor.name,
            action = "إنشاء دعوة مدير",
            entity = "دعوة",
            entityId = inv.id,
            wellId = targetWell,
            at = now,
            details = "${inv.code} · ${managerName.trim().ifBlank { cleanPhone }} · $permSummary",
            actorRole = actor.role?.name,
            result = "نجاح"
        )
        val next = state.copy(
            invitations = state.invitations + inv,
            audit = state.audit + entry
        )
        return InviteOutcome.Success(next, inv)
    }

    fun createStaffInvite(
        state: AppState,
        actor: Actor,
        requestedWellId: String?,
        phone: String,
        targetRole: Role,
        targetName: String = "",
        inviteId: String,
        code: String,
        now: Long,
        auditId: String = inviteAuditId()
    ): InviteOutcome {
        val check = checkCreateStaffInvite(state, actor, requestedWellId, targetRole)
        if (check is PolicyResult.Denied) {
            return deniedAudit(
                state, actor, "محاولة إنشاء دعوة موظف", "-",
                requestedWellId ?: actor.wellId, now, check.reason, auditId
            )
        }
        val wid = requestedWellId!!.trim()
        val well = state.wells.firstOrNull { it.id == wid }
            ?: return deniedAudit(state, actor, "محاولة إنشاء دعوة موظف", "-", wid, now, "البئر غير موجود", auditId)
        val cleanPhone = SecurityManager.normalizePhone(phone)
        if (cleanPhone.isBlank()) {
            return deniedAudit(state, actor, "محاولة إنشاء دعوة موظف", "-", wid, now, "أدخل رقم هاتف الموظف", auditId)
        }
        val inv = Invitation(
            id = inviteId,
            code = code,
            phone = cleanPhone,
            role = targetRole,
            orgId = well.orgId,
            wellId = wid,
            type = InviteType.STAFF,
            createdAt = now,
            expiresAt = now + 7L * 24 * 3600 * 1000,
            createdBy = actor.id,
            createdByName = actor.name,
            targetName = targetName.trim()
        )
        val entry = AuditEntry(
            id = auditId,
            actorId = actor.id,
            actorName = actor.name,
            action = "إنشاء دعوة موظف",
            entity = "دعوة",
            entityId = inv.id,
            wellId = wid,
            at = now,
            details = "${inv.code} · ${targetRole.label()} · ${well.name}",
            actorRole = actor.role?.name,
            result = "نجاح"
        )
        val next = state.copy(
            invitations = state.invitations + inv,
            audit = state.audit + entry
        )
        return InviteOutcome.Success(next, inv)
    }

    fun cancelInvite(
        state: AppState,
        actor: Actor,
        inviteId: String,
        now: Long,
        auditId: String = inviteAuditId()
    ): InviteOutcome {
        val inv = state.invitations.firstOrNull { it.id == inviteId }
            ?: return deniedAudit(state, actor, "محاولة إلغاء دعوة", inviteId, actor.wellId, now, "الدعوة غير موجودة", auditId)
        val check = checkCancelInvite(state, actor, inv)
        if (check is PolicyResult.Denied) {
            return deniedAudit(state, actor, "محاولة إلغاء دعوة", inv.id, inv.wellId, now, check.reason, auditId)
        }
        val entry = AuditEntry(
            id = auditId,
            actorId = actor.id,
            actorName = actor.name,
            action = "إلغاء دعوة",
            entity = "دعوة",
            entityId = inv.id,
            wellId = inv.wellId,
            at = now,
            details = "${inv.code} · ${inv.role.label()}",
            actorRole = actor.role?.name,
            result = "نجاح"
        )
        val next = state.copy(
            invitations = state.invitations.map {
                if (it.id == inv.id) it.copy(status = InviteStatus.CANCELLED) else it
            },
            audit = state.audit + entry
        )
        return InviteOutcome.Success(next, next.invitations.first { it.id == inv.id })
    }

    fun reissueInvite(
        state: AppState,
        actor: Actor,
        inviteId: String,
        replacementId: String,
        replacementCode: String,
        now: Long,
        auditId: String = inviteAuditId()
    ): InviteOutcome {
        val inv = state.invitations.firstOrNull { it.id == inviteId }
            ?: return deniedAudit(state, actor, "محاولة إعادة إصدار دعوة", inviteId, actor.wellId, now, "الدعوة غير موجودة", auditId)
        val check = checkReissueInvite(state, actor, inv)
        if (check is PolicyResult.Denied) {
            return deniedAudit(state, actor, "محاولة إعادة إصدار دعوة", inv.id, inv.wellId, now, check.reason, auditId)
        }
        val replacement = inv.copy(
            id = replacementId,
            code = replacementCode,
            status = InviteStatus.PENDING,
            createdAt = now,
            expiresAt = now + 7L * 24 * 3600 * 1000,
            usedAt = null,
            attempts = emptyList(),
            reissuedFromId = inv.id
        )
        val entry = AuditEntry(
            id = auditId,
            actorId = actor.id,
            actorName = actor.name,
            action = "إعادة إصدار دعوة",
            entity = "دعوة",
            entityId = replacement.id,
            wellId = inv.wellId,
            at = now,
            details = "${inv.code} ← ${replacement.code} · ${inv.role.label()}",
            actorRole = actor.role?.name,
            result = "نجاح"
        )
        val next = state.copy(
            invitations = state.invitations.map {
                if (it.id == inv.id && it.status == InviteStatus.PENDING) it.copy(status = InviteStatus.CANCELLED) else it
            } + replacement,
            audit = state.audit + entry
        )
        return InviteOutcome.Success(next, replacement)
    }

    fun acceptInvite(
        state: AppState,
        codeRaw: String,
        phoneRaw: String,
        name: String,
        password: String,
        userId: String,
        membershipId: String,
        notificationId: String,
        now: Long,
        auditId: String = inviteAuditId()
    ): InviteOutcome {
        val code = SecurityManager.sanitizeInviteCode(codeRaw)
        val phone = SecurityManager.normalizePhone(phoneRaw)
        val expiredState = state.copy(
            invitations = state.invitations.map {
                if (it.status == InviteStatus.PENDING && it.expiresAt < now) it.copy(status = InviteStatus.EXPIRED) else it
            }
        )
        val inv = expiredState.invitations.firstOrNull { SecurityManager.sanitizeInviteCode(it.code) == code }
            ?: return deniedAudit(
                expiredState, Actor("-", phone.ifBlank { "-" }, null, null),
                "محاولة قبول دعوة", code.ifBlank { "-" }, null, now, "رمز الدعوة غير صحيح", auditId
            )
        val guestActor = Actor("-", phone.ifBlank { "-" }, inv.role, inv.wellId)
        if (inv.status == InviteStatus.EXPIRED || inv.expiresAt < now) {
            return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "انتهت صلاحية الدعوة", auditId)
        }
        if (inv.status != InviteStatus.PENDING) {
            return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "الدعوة ${inv.status.label()} ولا يمكن استخدامها", auditId)
        }
        if (!SecurityManager.phoneMatches(inv.phone, phone)) {
            return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "رقم الهاتف لا يطابق الدعوة", auditId)
        }
        val canonicalPhone = SecurityManager.normalizePhone(inv.phone).ifBlank { phone }
        if (expiredState.users.any { SecurityManager.phoneMatches(it.phone, canonicalPhone) || SecurityManager.phoneMatches(it.loginId, canonicalPhone) }) {
            return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "يوجد حساب مسجل بهذا الرقم — سجّل الدخول أو استعد الوصول", auditId)
        }
        if (expiredState.organizations.none { it.id == inv.orgId }) {
            return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "المؤسسة المرتبطة بالدعوة غير موجودة", auditId)
        }
        if (inv.type == InviteType.EXISTING_WELL || inv.type == InviteType.STAFF) {
            if (inv.wellId.isNullOrBlank() || expiredState.wells.none { it.id == inv.wellId && it.orgId == inv.orgId }) {
                return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "البئر المرتبط بالدعوة غير صالح", auditId)
            }
        }
        if (inv.type == InviteType.STAFF && (inv.role == Role.MANAGER || inv.role == Role.DEVELOPER)) {
            return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "دور الدعوة غير صالح لدعوات الموظفين", auditId)
        }
        val finalName = name.trim().ifBlank { inv.targetName.trim() }
        if (finalName.isBlank()) {
            return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "أدخل الاسم الكامل", auditId)
        }
        if (password.length < 6) {
            return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "كلمة المرور 6 أحرف على الأقل", auditId)
        }
        val acceptKey = "invite-accept:${inv.id}"
        if (expiredState.executedTransactionIds.contains(acceptKey)) {
            return deniedAudit(expiredState, guestActor, "محاولة قبول دعوة", inv.id, inv.wellId, now, "تم قبول هذه الدعوة مسبقاً", auditId)
        }
        val safePerms = if (inv.role == Role.MANAGER) sanitizeManagerPermissionNames(inv.allowedPermissions) else emptyList()
        val user = User(userId, finalName, canonicalPhone, canonicalPhone, hashPassword(password), createdAt = now)
        val membership = Membership(
            id = membershipId,
            userId = user.id,
            orgId = inv.orgId,
            wellId = inv.wellId ?: "PENDING-${inv.orgId}",
            role = inv.role,
            extraPermissions = safePerms,
            createdAt = now,
            allowedPermissions = safePerms
        )
        val acceptedInvite = inv.copy(
            status = InviteStatus.ACCEPTED,
            usedAt = now,
            attempts = inv.attempts + "قبول ناجح: $phone"
        )
        val next = expiredState.copy(
            users = expiredState.users + user,
            memberships = expiredState.memberships + membership,
            invitations = expiredState.invitations.map { if (it.id == inv.id) acceptedInvite else it },
            executedTransactionIds = expiredState.executedTransactionIds + acceptKey,
            audit = expiredState.audit + AuditEntry(
                id = auditId,
                actorId = user.id,
                actorName = user.name,
                action = "قبول دعوة",
                entity = "دعوة",
                entityId = inv.id,
                wellId = inv.wellId,
                at = now,
                details = "${inv.code} · ${inv.role.label()} · المؤسسة ${inv.orgId}",
                actorRole = inv.role.name,
                result = "نجاح"
            ),
            notifications = expiredState.notifications + AppNotification(
                id = notificationId,
                wellId = inv.wellId,
                targetRoles = listOf(Role.MANAGER.name, Role.DEVELOPER.name),
                title = "عضوية جديدة",
                body = "${user.name} (${inv.role.label()})",
                createdAt = now,
                refId = user.id
            )
        )
        return InviteOutcome.Success(next, acceptedInvite)
    }
}
