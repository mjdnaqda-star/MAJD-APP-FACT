package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationalRoleReportsTest {
    @Test
    fun pumpingAndDeliveryReportsShowSeparateBalancesAndBeneficiaryIdentity() {
        val base = seededTestState()
        val beneficiary = base.beneficiaries.first()
        val voucher = Voucher(
            id = "V-REPORT-ROLE",
            number = "WTR-REPORT-ROLE",
            wellId = beneficiary.wellId,
            orgId = ORG_ID,
            type = VoucherType.WATER,
            beneficiaryId = beneficiary.id,
            beneficiaryName = beneficiary.name,
            amount = 1_000_000L,
            currency = Currency.YER,
            paymentMethod = PaymentMethod.CASH,
            requestedQty = 10,
            unit = "خزان",
            energy = EnergyType.DIESEL,
            saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.APPROVED,
            createdBy = "U-TRS",
            createdByName = "أمين الصندوق",
            createdAt = 100L,
            wellName = "البئر الرئيسي",
            pumpedQty = 6,
            deliveredQty = 2,
            pumpingLocked = false
        )
        val session = PumpingSession(
            id = "PS-REPORT-ROLE",
            voucherId = voucher.id,
            wellId = voucher.wellId,
            seq = 1,
            qty = 6,
            energy = voucher.energy,
            startTime = 100L,
            endTime = 200L,
            operatorName = "مشغّل الاختبار",
            operatorId = "U-OPR",
            operatorRole = Role.OPERATOR,
            createdAt = 200L
        )
        val delivery = Delivery(
            id = "D-REPORT-ROLE",
            number = "DLV-REPORT-ROLE",
            voucherId = voucher.id,
            wellId = voucher.wellId,
            qty = 2,
            responsible = "موزّع الاختبار",
            deliveredAt = 300L
        )
        val activeDistribution = Delivery(
            id = "D-REPORT-PAUSED",
            number = "DLV-REPORT-PAUSED",
            voucherId = voucher.id,
            wellId = voucher.wellId,
            qty = 3,
            responsible = "موزّع الاختبار",
            deliveredAt = 0L,
            status = "PAUSED",
            startedAt = 150L,
            pausedAt = 180L,
            distributorId = "U-DST"
        )
        val state = base.copy(
            vouchers = listOf(voucher),
            pumpingSessions = listOf(session),
            deliveries = listOf(delivery, activeDistribution)
        )

        val pumping = OperationalReports.build(
            state, voucher.wellId, OperationalReportKind.PUMPING, ""
        )
        assertTrue(pumping.lines.any { it.contains("المتبقي للموزّعين: 4") })
        assertTrue(pumping.lines.any { it.contains(beneficiary.name) && it.contains("4") })
        assertTrue(pumping.lines.any { it.contains("مشغّل الاختبار") })

        val distribution = OperationalReports.build(
            state, voucher.wellId, OperationalReportKind.DELIVERY, ""
        )
        assertTrue(distribution.lines.any { it.contains("المتبقي للمستفيدين: 5") })
        assertTrue(distribution.lines.any { it.contains(beneficiary.name) })
        assertTrue(distribution.lines.any { it.contains("موزّع الاختبار") })
        assertTrue(distribution.lines.any { it.contains("DLV-REPORT-PAUSED") && it.contains("متوقف مؤقتاً") && it.contains("الموزع حتى الآن 3") })
        if (beneficiary.phone.isNotBlank()) {
            assertTrue(distribution.lines.any { it.contains(beneficiary.phone) })
        }
    }
}
