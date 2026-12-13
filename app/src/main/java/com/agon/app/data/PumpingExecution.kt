package com.agon.app.data

import java.util.UUID

/*
 * المرحلة الخامسة — عملية الضخ سجل مستقل مرتبط بسند المياه.
 * تحويلات خالصة تُستخدم من AppViewModel داخل معاملة ذرية، وقابلة للاختبار دون أندرويد.
 */

sealed class PumpingOutcome {
    data class Success(val state: AppState, val sessionId: String, val executed: Int, val remaining: Int) : PumpingOutcome()
    data class Denied(val reason: String) : PumpingOutcome()
}

private fun pid() = "PS-" + UUID.randomUUID().toString().take(10).uppercase()

data class PumpingTechnical(
    val meterBefore: String = "", val meterAfter: String = "",
    val energySource: String = "", val durationMinutes: Long = 0L,
    val fuelLiters: Long = 0L, val energyKwh: Long = 0L,
    val solarReading: String = "", val generatorHours: Long = 0L,
    val stopReason: String = "", val note: String = ""
)

object PumpingExecution {

    fun startKey(voucherId: String, seq: Int) = "pump-start:$voucherId:$seq"
    fun completeKey(sessionId: String) = "pump-complete:$sessionId"

    /** بدء عملية الضخ: سند معتمد + مهمة مُسندة + مشغّل مخول فقط. */
    fun start(state: AppState, actor: Actor, voucher: Voucher, tech: PumpingTechnical, now: Long): PumpingOutcome {
        val check = checkPumpingPermission(state, actor, voucher)
        if (check is PolicyResult.Denied) return PumpingOutcome.Denied(check.reason)
        val existing = state.pumpingSessions.filter { it.voucherId == voucher.id && it.wellId == voucher.wellId }
        if (existing.any { it.status == "RUNNING" })
            return PumpingOutcome.Denied("توجد عملية ضخ قيد التشغيل لهذا السند")
        if (voucher.pumpRemaining <= 0 || voucher.pumpingLocked)
            return PumpingOutcome.Denied("اكتملت كمية الضخ لهذا السند")
        val seq = existing.size + 1
        val session = PumpingSession(pid(), voucher.id, voucher.wellId, seq, 0, voucher.energy,
            now, 0L, actor.name, tech.meterBefore, "", tech.note, now,
            operatorId = actor.id, status = "RUNNING", energySource = tech.energySource)
        val boundVouchers = state.vouchers.map {
            if (it.id == voucher.id && it.assignedOperatorId == null)
                it.copy(assignedOperatorId = actor.id, assignedOperatorName = actor.name)
            else it
        }
        val next = state.copy(
            vouchers = boundVouchers,
            pumpingSessions = state.pumpingSessions + session,
            audit = state.audit + AuditEntry(pid(), actor.id, actor.name, "بدء عملية ضخ",
                voucher.type.label(), voucher.id, voucher.wellId, now,
                "${voucher.number} · جلسة $seq · قراءة قبل ${tech.meterBefore.ifBlank { "-" }}",
                actor.role?.name, "نجاح")
        )
        return PumpingOutcome.Success(next, session.id, 0, voucher.pumpRemaining)
    }

    /**
     * إنهاء الجلسة: تُسجّل الكمية المنفذة فعلياً فقط، ويُحسب المتبقي،
     * وتُحفظ القراءات والوقت وسبب التوقف وبيانات الطاقة، دون إغلاق السند عند الضخ الجزئي.
     */
    fun complete(state: AppState, actor: Actor, sessionId: String, qty: Int,
                 tech: PumpingTechnical, now: Long): PumpingOutcome {
        val session = state.pumpingSessions.firstOrNull { it.id == sessionId }
            ?: return PumpingOutcome.Denied("جلسة الضخ غير موجودة")
        if (session.status != "RUNNING") return PumpingOutcome.Denied("الجلسة منتهية بالفعل")
        if (session.operatorId != actor.id) return PumpingOutcome.Denied("إنهاء الجلسة للمشغّل الذي بدأها فقط")
        val v = state.vouchers.firstOrNull { it.id == session.voucherId && it.wellId == session.wellId }
            ?: return PumpingOutcome.Denied("السند المرتبط غير موجود")
        if (v.status != VoucherStatus.APPROVED) return PumpingOutcome.Denied("السند غير معتمد")
        if (v.pumpingLocked) return PumpingOutcome.Denied("كمية السند نفدت والعملية مقفلة")
        if (qty <= 0) return PumpingOutcome.Denied("أدخل الكمية المنفذة فعلياً")
        if (qty > v.pumpRemaining)
            return PumpingOutcome.Denied("الكمية المضخوخة أكبر من المتبقي (${v.pumpRemaining}) — يلزم تصحيح موثق")

        val newPumped = v.pumpedQty + qty
        val remaining = (v.requestedQty - newPumped).coerceAtLeast(0)
        val exhausted = remaining == 0
        val status = if (exhausted) "COMPLETED" else "STOPPED"
        val updatedSession = session.copy(
            qty = qty, endTime = now, meterAfter = tech.meterAfter, note = tech.note,
            status = status, stopReason = tech.stopReason, durationMinutes = tech.durationMinutes,
            energySource = tech.energySource.ifBlank { session.energySource },
            fuelLiters = tech.fuelLiters, energyKwh = tech.energyKwh,
            solarReading = tech.solarReading, generatorHours = tech.generatorHours
        )
        val updatedVoucher = v.copy(
            pumpedQty = newPumped,
            pumpingLocked = exhausted,
            auditTrail = v.auditTrail + VoucherAudit(VoucherAction.EXECUTED, actor.id, actor.name,
                actor.role, now, v.status, 0L,
                "ضخ ${if (exhausted) "كامل" else "جزئي"} · المنفذ $qty · المتبقي $remaining · ${tech.stopReason.ifBlank { "بدون توقف" }}")
        )
        val next = state.copy(
            pumpingSessions = state.pumpingSessions.map { if (it.id == sessionId) updatedSession else it },
            vouchers = state.vouchers.map { if (it.id == v.id) updatedVoucher else it },
            notifications = state.notifications + AppNotification(pid(), v.wellId,
                listOf(Role.MANAGER.name, Role.ACCOUNTANT.name),
                if (exhausted) "اكتملت كمية الضخ" else "ضخ جزئي مسجّل",
                "${v.number} · المنفذ $newPumped / ${v.requestedQty} · المتبقي $remaining", now, refId = v.id),
            audit = state.audit + AuditEntry(pid(), actor.id, actor.name, "تسجيل كمية مضخوخة",
                v.type.label(), v.id, v.wellId, now,
                "جلسة ${session.seq} · المنفذ $qty · الإجمالي $newPumped · المتبقي $remaining · ${v.energy.label()}",
                actor.role?.name, "نجاح")
        )
        return PumpingOutcome.Success(next, sessionId, qty, remaining)
    }

    /** مسار الجلسة الواحدة: بدء ثم إنهاء داخل تحويل واحد (يستخدمه addPumpingSession). */
    fun record(state: AppState, actor: Actor, voucher: Voucher, qty: Int,
               tech: PumpingTechnical, now: Long): PumpingOutcome {
        val started = start(state, actor, voucher, tech, now - (tech.durationMinutes * 60_000L))
        if (started is PumpingOutcome.Denied) return started
        val ok = started as PumpingOutcome.Success
        return complete(ok.state, actor, ok.sessionId, qty, tech, now)
    }
}

data class OperationReportData(
    val lines: List<String>, val sessions: Int, val totalQty: Int, val totalMinutes: Long
)

/** تقرير التشغيل محسوب من جلسات الضخ الفعلية فقط (لا أرقام وهمية). */
object OperationReports {
    fun build(state: AppState, wellId: String?): OperationReportData {
        val sessions = state.pumpingSessions.filter { it.wellId == wellId && it.status != "RUNNING" }
            .sortedByDescending { it.createdAt }
        val lines = sessions.map { ps ->
            val v = state.vouchers.firstOrNull { it.id == ps.voucherId }
            "${formatTime(ps.createdAt)} · ${v?.number ?: "-"} · جلسة ${ps.seq} · ${ps.qty} · ${ps.energy.label()} · ${ps.status} · ${ps.stopReason.ifBlank { "-" }}"
        }
        return OperationReportData(lines, sessions.size, sessions.sumOf { it.qty },
            sessions.sumOf { it.durationMinutes })
    }
}
