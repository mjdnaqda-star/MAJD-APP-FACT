package com.agon.app.data

/*
 * حارس طبقة المستودع — دالة خالصة واحدة يستدعيها AppRepository.transactGuarded،
 * ويُختبر مباشرة في الاختبارات النهائية لمحاولات التنفيذ المباشر.
 */

data class RepositoryDecision(val allowed: Boolean, val reason: String = "", val duplicate: Boolean = false)

object RepositoryGuard {
    fun evaluate(
        state: AppState, actor: Actor, res: Res, cap: Cap,
        targetWellId: String?, key: String
    ): RepositoryDecision {
        val check = CentralPermissions.require(state, actor, res, cap, targetWellId)
        if (check is PolicyResult.Denied)
            return RepositoryDecision(false, check.reason)
        if (state.executedTransactionIds.contains(key))
            return RepositoryDecision(false, "منع التكرار: العملية نُفّذت بمعرّف $key", duplicate = true)
        return RepositoryDecision(true)
    }
}

/** المرحلة السابعة: الإصلاح التلقائي كتحويل خالص مقصور على بئر الجلسة، ولا يمس سجلاً منفّذاً. */
object DiagnosticsFix {
    fun guardFor(state: AppState, actor: Actor, wellId: String?): PolicyResult {
        if (wellId == null) return PolicyResult.Denied("لا يوجد بئر نشط للإصلاح")
        return CentralPermissions.require(state, actor, Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS, wellId)
    }

    fun apply(state: AppState, wellId: String, now: Long, entry: AuditEntry): AppState = state.copy(
        invitations = state.invitations.map {
            if ((it.wellId == null || it.wellId == wellId) &&
                it.status == InviteStatus.PENDING && it.expiresAt < now)
                it.copy(status = InviteStatus.EXPIRED) else it
        },
        vouchers = state.vouchers.map { v ->
            if (v.wellId != wellId || v.status == VoucherStatus.EXECUTED) v else v.copy(
                pumpedQty = v.pumpedQty.coerceAtMost(v.requestedQty),
                pumpingLocked = v.pumpingLocked || v.pumpedQty >= v.requestedQty
            )
        },
        memberships = state.memberships.filterNot { it.wellId == wellId && it.role == Role.DEVELOPER },
        audit = state.audit + entry
    )
}
