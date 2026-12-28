package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class OperationalReportsTest {
    private fun at(day: String): Long =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(day)!!.time

    private fun waterVoucher(id: String, beneficiaryId: String, name: String, createdAt: Long) = Voucher(
        id = id, number = id, wellId = WELL_ID, orgId = ORG_ID,
        type = VoucherType.WATER, beneficiaryId = beneficiaryId, beneficiaryName = name,
        amount = 100_000L, paidAmount = 25_000L, currency = Currency.YER,
        paymentMethod = PaymentMethod.PARTIAL, energy = EnergyType.DIESEL,
        saleMethod = SaleMethod.QUANTITY, requestedQty = 2, unit = "خزان",
        createdBy = "TREASURER", createdByName = "أمين الصندوق", createdAt = createdAt
    )

    @Test
    fun inclusiveDateRangeIncludesBothBoundsAndRejectsOutsideDates() {
        assertTrue(FinancialReports.matchesPeriod(at("2026-12-01"), "2026-12-01..2026-12-31"))
        assertTrue(FinancialReports.matchesPeriod(at("2026-12-31"), "2026-12-01..2026-12-31"))
        assertFalse(FinancialReports.matchesPeriod(at("2026-11-30"), "2026-12-01..2026-12-31"))
        assertFalse(FinancialReports.matchesPeriod(at("2027-01-01"), "2026-12-01..2026-12-31"))
        assertFalse(FinancialReports.matchesPeriod(at("2026-12-15"), "2026-12-31..2026-12-01"))
    }

    @Test
    fun beneficiaryReportOnlyShowsTheSignedInBeneficiaryRecords() {
        val own = Beneficiary("BEN-OWN", WELL_ID, "المستفيد الأول", userId = "USER-OWN")
        val other = Beneficiary("BEN-OTHER", WELL_ID, "المستفيد الثاني", userId = "USER-OTHER")
        val state = seededTestState().copy(
            session = Session("USER-OWN", Role.BENEFICIARY, WELL_ID),
            beneficiaries = listOf(own, other),
            vouchers = listOf(
                waterVoucher("V-OWN", own.id, own.name, at("2026-12-15")),
                waterVoucher("V-OTHER", other.id, other.name, at("2026-12-15"))
            )
        )
        val report = OperationalReports.build(state, WELL_ID, OperationalReportKind.BENEFICIARIES, "2026-12")
        assertTrue(report.lines.any { it.contains("المستفيد الأول") })
        assertFalse(report.lines.any { it.contains("المستفيد الثاني") })
        assertEquals(75_000L, report.totalDue)
    }

    @Test
    fun pumpingReportUsesRealSessionsAndSelectedDatePeriod() {
        val state = seededTestState().copy(
            pumpingSessions = listOf(
                PumpingSession("P-IN", "V-1", WELL_ID, 1, 4, EnergyType.DIESEL, at("2026-12-12"), at("2026-12-12") + 3_600_000L, "المشغل", createdAt = at("2026-12-12")),
                PumpingSession("P-OUT", "V-2", WELL_ID, 2, 9, EnergyType.SOLAR, at("2026-11-12"), at("2026-11-12") + 3_600_000L, "مشغل آخر", createdAt = at("2026-11-12"))
            )
        )
        val report = OperationalReports.build(state, WELL_ID, OperationalReportKind.PUMPING, "2026-12-01..2026-12-31")
        assertEquals(4L, report.waterPumped)
        assertTrue(report.lines.any { it.contains("P-IN") })
        assertFalse(report.lines.any { it.contains("P-OUT") })
    }
}
