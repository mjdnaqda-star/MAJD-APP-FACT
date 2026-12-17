package com.agon.app.data

import java.math.BigDecimal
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

    private fun parseMeterDecimal(raw: String): BigDecimal? {
        val norm = SecurityManager.normalizeDigits(raw).trim()
            .replace('٫', '.').replace(',', '.').replace("؜", "")
        if (norm.isEmpty()) return null
        return runCatching { BigDecimal(norm) }.getOrNull()
    }

    private fun latestWellMeterAfter(state: AppState, wellId: String): BigDecimal? {
        val sessionMax = state.pumpingSessions
            .filter { it.wellId == wellId && it.meterAfter.isNotBlank() }
            .mapNotNull { parseMeterDecimal(it.meterAfter) }
            .maxOrNull()
        val meterMax = state.meterReadings
            .filter { it.wellId == wellId && it.after.isNotBlank() }
            .mapNotNull { parseMeterDecimal(it.after) }
            .maxOrNull()
        return listOfNotNull(sessionMax, meterMax).maxOrNull()
    }

    /** بدء عملية الضخ: سند معتمد + مشغّل مخوّل ضمن البئر فقط مع فحص تصاعد قراءة العداد. */
    fun start(state: AppState, actor: Actor, voucher: Voucher, tech: PumpingTechnical, now: Long): PumpingOutcome {
        val check = checkPumpingPermission(state, actor, voucher)
        if (check is PolicyResult.Denied) return PumpingOutcome.Denied(check.reason)
        val existing = state.pumpingSessions.filter { it.voucherId == voucher.id && it.wellId == voucher.wellId }
        if (existing.any { it.status == "RUNNING" || it.status == "PAUSED" })
            return PumpingOutcome.Denied("توجد عملية ضخ مفتوحة أو متوقفة مؤقتاً لهذا السند")
        if (voucher.pumpRemaining <= 0 || voucher.pumpingLocked)
            return PumpingOutcome.Denied("اكتملت كمية الضخ لهذا السند")
        if (tech.meterBefore.isNotBlank()) {
            val beforeVal = parseMeterDecimal(tech.meterBefore)
                ?: return PumpingOutcome.Denied("قراءة العداد قبل التشغيل غير صالحة")
            if (beforeVal < BigDecimal.ZERO)
                return PumpingOutcome.Denied("قراءة العداد لا تقبل قيماً سالبة")
            val prevAfter = latestWellMeterAfter(state, voucher.wellId)
            if (prevAfter != null && beforeVal < prevAfter) {
                return PumpingOutcome.Denied("يُمنع إنقاص العداد عن آخر قراءة مسجلة (${prevAfter.toPlainString()})")
            }
        }
        val seq = existing.size + 1
        val opId = voucher.operationId.ifBlank { "OP-${voucher.id}" }
        val sessionId = pid()
        val session = PumpingSession(
            id = sessionId, voucherId = voucher.id, wellId = voucher.wellId, seq = seq,
            qty = 0, energy = voucher.energy, startTime = now, endTime = 0L,
            operatorName = actor.name, meterBefore = tech.meterBefore, meterAfter = "",
            note = tech.note, createdAt = now, operatorId = actor.id, status = "RUNNING",
            energySource = tech.energySource, operatorRole = actor.role, operationId = opId
        )
        val sess = state.session
        val next = state.copy(
            pumpingSessions = state.pumpingSessions + session,
            audit = state.audit + AuditEntry(
                pid(), actor.id, actor.name, "بدء عملية ضخ",
                voucher.type.label(), voucher.id, voucher.wellId, now,
                "${voucher.number} · جلسة $seq · المنفذ ${actor.role?.label() ?: "-"} · قراءة قبل ${tech.meterBefore.ifBlank { "-" }}",
                actor.role?.name, "نجاح",
                previousStatus = "انتظار", newStatus = "قيد التنفيذ",
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "PumpingSession", session.id, "START", voucher.wellId, now,
                    sess?.deviceId.orEmpty(), startKey(voucher.id, seq)
                )
            )
        }
        return PumpingOutcome.Success(next, session.id, 0, voucher.pumpRemaining)
    }

    /** إيقاف مؤقت لجلسة ضخ جارية مع حفظ وقت التوقف والسبب دون إغلاق السند. */
    fun pause(state: AppState, actor: Actor, sessionId: String, reason: String, now: Long): PumpingOutcome {
        val session = state.pumpingSessions.firstOrNull { it.id == sessionId }
            ?: return PumpingOutcome.Denied("جلسة الضخ غير موجودة")
        if (session.status != "RUNNING") return PumpingOutcome.Denied("يمكن إيقاف جلسة قيد التشغيل فقط")
        if (session.operatorId != actor.id) return PumpingOutcome.Denied("إيقاف الجلسة للمنفّذ الذي بدأها فقط")
        val v = state.vouchers.firstOrNull { it.id == session.voucherId && it.wellId == session.wellId }
            ?: return PumpingOutcome.Denied("السند المرتبط غير موجود")
        val check = requireCapability(state, actor, Res.PUMPING, Cap.EXECUTE, v.wellId)
        if (check is PolicyResult.Denied) return PumpingOutcome.Denied(check.reason)
        val cleanReason = reason.trim().ifBlank { "إيقاف مؤقت من المنفّذ" }
        val updatedSession = session.copy(
            status = "PAUSED",
            pausedAt = now,
            stopReason = cleanReason,
            note = listOf(session.note, cleanReason).filter { it.isNotBlank() }.joinToString(" | ")
        )
        val sess = state.session
        val next = state.copy(
            pumpingSessions = state.pumpingSessions.map { if (it.id == sessionId) updatedSession else it },
            vouchers = state.vouchers.map {
                if (it.id == v.id) it.copy(
                    auditTrail = it.auditTrail + VoucherAudit(
                        VoucherAction.EXECUTED, actor.id, actor.name, actor.role, now, it.status, 0L,
                        "إيقاف مؤقت لجلسة الضخ ${session.seq} · السبب: $cleanReason"
                    )
                ) else it
            },
            audit = state.audit + AuditEntry(
                pid(), actor.id, actor.name, "إيقاف مؤقت للضخ",
                v.type.label(), v.id, v.wellId, now,
                "${v.number} · جلسة ${session.seq} · $cleanReason",
                actor.role?.name, "نجاح",
                previousStatus = "قيد التنفيذ", newStatus = "متوقف مؤقتاً",
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "PumpingSession", sessionId, "PAUSE", v.wellId, now,
                    sess?.deviceId.orEmpty(), "pump-pause:$sessionId:$now"
                )
            )
        }
        return PumpingOutcome.Success(next, sessionId, 0, v.pumpRemaining)
    }

    /** استئناف جلسة ضخ متوقفة مؤقتاً مع تسجيل وقت الاستئناف. */
    fun resume(state: AppState, actor: Actor, sessionId: String, now: Long): PumpingOutcome {
        val session = state.pumpingSessions.firstOrNull { it.id == sessionId }
            ?: return PumpingOutcome.Denied("جلسة الضخ غير موجودة")
        if (session.status != "PAUSED") return PumpingOutcome.Denied("الجلسة ليست في حالة إيقاف مؤقت")
        if (session.operatorId != actor.id) return PumpingOutcome.Denied("استئناف الجلسة للمنفّذ الذي بدأها فقط")
        val v = state.vouchers.firstOrNull { it.id == session.voucherId && it.wellId == session.wellId }
            ?: return PumpingOutcome.Denied("السند المرتبط غير موجود")
        val check = checkPumpingPermission(state, actor, v)
        if (check is PolicyResult.Denied) return PumpingOutcome.Denied(check.reason)
        val updatedSession = session.copy(status = "RUNNING", resumedAt = now)
        val sess = state.session
        val next = state.copy(
            pumpingSessions = state.pumpingSessions.map { if (it.id == sessionId) updatedSession else it },
            vouchers = state.vouchers.map {
                if (it.id == v.id) it.copy(
                    auditTrail = it.auditTrail + VoucherAudit(
                        VoucherAction.EXECUTED, actor.id, actor.name, actor.role, now, it.status, 0L,
                        "استئناف جلسة الضخ ${session.seq}"
                    )
                ) else it
            },
            audit = state.audit + AuditEntry(
                pid(), actor.id, actor.name, "استئناف عملية الضخ",
                v.type.label(), v.id, v.wellId, now,
                "${v.number} · جلسة ${session.seq}",
                actor.role?.name, "نجاح",
                previousStatus = "متوقف مؤقتاً", newStatus = "قيد التنفيذ",
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty()
            )
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "PumpingSession", sessionId, "RESUME", v.wellId, now,
                    sess?.deviceId.orEmpty(), "pump-resume:$sessionId:$now"
                )
            )
        }
        return PumpingOutcome.Success(next, sessionId, 0, v.pumpRemaining)
    }

    /**
     * إنهاء الجلسة: تُسجّل الكمية المنفذة فعلياً فقط، ويُحسب المتبقي،
     * وتُحفظ القراءات والوقت وسبب التوقف وبيانات الطاقة، دون إغلاق السند عند الضخ الجزئي.
     */
    fun complete(state: AppState, actor: Actor, sessionId: String, qty: Int,
                 tech: PumpingTechnical, now: Long): PumpingOutcome {
        val session = state.pumpingSessions.firstOrNull { it.id == sessionId }
            ?: return PumpingOutcome.Denied("جلسة الضخ غير موجودة")
        if (session.status != "RUNNING" && session.status != "PAUSED")
            return PumpingOutcome.Denied("الجلسة منتهية بالفعل")
        if (session.operatorId != actor.id) return PumpingOutcome.Denied("إنهاء الجلسة للمنفّذ الذي بدأها فقط")
        val v = state.vouchers.firstOrNull { it.id == session.voucherId && it.wellId == session.wellId }
            ?: return PumpingOutcome.Denied("السند المرتبط غير موجود")
        if (v.status != VoucherStatus.APPROVED) return PumpingOutcome.Denied("السند غير معتمد")
        if (v.pumpingLocked) return PumpingOutcome.Denied("كمية السند نفدت والعملية مقفلة")
        if (qty <= 0) return PumpingOutcome.Denied("أدخل الكمية المنفذة فعلياً")
        if (qty > v.pumpRemaining)
            return PumpingOutcome.Denied("الكمية المضخوخة أكبر من المتبقي (${v.pumpRemaining}) — يلزم تصحيح موثق")
        if (tech.meterAfter.isNotBlank()) {
            val afterVal = parseMeterDecimal(tech.meterAfter)
                ?: return PumpingOutcome.Denied("قراءة العداد بعد التشغيل غير صالحة")
            if (afterVal < BigDecimal.ZERO)
                return PumpingOutcome.Denied("قراءة العداد لا تقبل قيماً سالبة")
            if (session.meterBefore.isNotBlank()) {
                val beforeVal = parseMeterDecimal(session.meterBefore)
                if (beforeVal != null && afterVal < beforeVal) {
                    return PumpingOutcome.Denied("يُمنع إنقاص العداد: القراءة بعد التشغيل (${afterVal.toPlainString()}) أقل من قبل التشغيل (${beforeVal.toPlainString()})")
                }
            }
            val prevAfter = latestWellMeterAfter(state, v.wellId)
            if (prevAfter != null && afterVal < prevAfter) {
                return PumpingOutcome.Denied("يُمنع إنقاص العداد عن آخر قراءة مسجلة (${prevAfter.toPlainString()})")
            }
        }

        val prevLabel = if (session.status == "PAUSED") "متوقف مؤقتاً" else "قيد التنفيذ"
        val newPumped = v.pumpedQty + qty
        val remaining = (v.requestedQty - newPumped).coerceAtLeast(0)
        val exhausted = remaining == 0
        val status = if (exhausted) "COMPLETED" else "STOPPED"
        val updatedSession = session.copy(
            qty = qty, endTime = now, meterAfter = tech.meterAfter, note = tech.note,
            status = status, stopReason = tech.stopReason, durationMinutes = tech.durationMinutes,
            energySource = tech.energySource.ifBlank { session.energySource },
            fuelLiters = tech.fuelLiters, energyKwh = tech.energyKwh,
            solarReading = tech.solarReading, generatorHours = tech.generatorHours,
            operatorRole = session.operatorRole ?: actor.role,
            operationId = session.operationId.ifBlank { v.operationId.ifBlank { "OP-${v.id}" } }
        )
        val updatedVoucher = v.copy(
            pumpedQty = newPumped,
            pumpingLocked = exhausted,
            auditTrail = v.auditTrail + VoucherAudit(VoucherAction.EXECUTED, actor.id, actor.name,
                actor.role, now, v.status, 0L,
                "ضخ ${if (exhausted) "كامل" else "جزئي"} · المنفذ $qty · المتبقي $remaining · ${tech.stopReason.ifBlank { "بدون توقف" }}")
        )
        val sess = state.session
        val next = state.copy(
            pumpingSessions = state.pumpingSessions.map { if (it.id == sessionId) updatedSession else it },
            vouchers = state.vouchers.map { if (it.id == v.id) updatedVoucher else it },
            notifications = state.notifications + AppNotification(pid(), v.wellId,
                listOf(Role.MANAGER.name, Role.ACCOUNTANT.name, Role.BENEFICIARY.name, Role.DISTRIBUTOR.name),
                if (exhausted) "اكتملت كمية الضخ" else "ضخ جزئي مسجّل",
                "${v.number} · المنفذ $newPumped / ${v.requestedQty} · المتبقي $remaining", now, refId = v.id),
            audit = state.audit + AuditEntry(pid(), actor.id, actor.name, "تسجيل كمية مضخوخة",
                v.type.label(), v.id, v.wellId, now,
                "جلسة ${session.seq} · المنفذ $qty · الإجمالي $newPumped · المتبقي $remaining · ${v.energy.label()}",
                actor.role?.name, "نجاح",
                previousStatus = prevLabel,
                newStatus = if (exhausted) "مكتمل" else "توقف جزئي",
                deviceId = sess?.deviceId.orEmpty(), sessionId = sess?.sessionId.orEmpty())
        ).let { st ->
            st.copy(
                syncQueue = BeneficiaryExecution.appendSyncItem(
                    st, "PumpingSession", sessionId, "COMPLETE", v.wellId, now,
                    sess?.deviceId.orEmpty(), completeKey(sessionId)
                )
            )
        }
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
