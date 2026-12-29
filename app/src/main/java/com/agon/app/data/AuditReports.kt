package com.agon.app.data

/* تقرير رقابي محسوب من الملاحظات والمخالفات وسجل التدقيق الفعلي فقط. */

data class AuditReportData(
    val lines: List<String>, val notes: Int, val violations: Int,
    val recommendations: Int, val deniedActions: Int
)

object AuditReports {
    fun build(state: AppState, wellId: String?, period: String): AuditReportData {
        val notes = state.auditNotes.filter { it.wellId == wellId && FinancialReports.matchesPeriod(it.createdAt, period) }
        val audit = state.audit.filter { (it.wellId == wellId || it.wellId == null) && FinancialReports.matchesPeriod(it.at, period) }
        val violations = notes.count { it.kind == "مخالفة" }
        val recommendations = notes.count { it.kind == "توصية" || it.recommendation.isNotBlank() }
        val denied = audit.count { it.result == "مرفوض" }
        val lines = buildList {
            add("الفترة: ${period.ifBlank { "كامل السجل" }}")
            add("الملاحظات الرقابية: ${notes.size}")
            add("المخالفات: $violations")
            add("التوصيات: $recommendations")
            add("أحداث سجل التدقيق: ${audit.size}")
            add("محاولات مرفوضة موثقة: $denied")
            add("السندات: ${state.vouchers.count { it.wellId == wellId && FinancialReports.matchesPeriod(it.createdAt, period) }}")
            add("حركات الصندوق: ${state.payments.count { it.wellId == wellId && FinancialReports.matchesPeriod(it.createdAt, period) }}")
            add("جلسات الضخ: ${state.pumpingSessions.count { it.wellId == wellId && FinancialReports.matchesPeriod(it.createdAt, period) }}")
            add("حركات المخزون: ${state.stockMovements.count { it.wellId == wellId && FinancialReports.matchesPeriod(it.createdAt, period) }}")
            notes.sortedByDescending { it.createdAt }.forEach {
                add("${it.kind} · ${it.title} · ${formatTime(it.createdAt)}${if (it.attachment.isNotBlank()) " · دليل: ${it.attachment}" else ""}")
            }
        }
        return AuditReportData(lines, notes.size, violations, recommendations, denied)
    }
}
