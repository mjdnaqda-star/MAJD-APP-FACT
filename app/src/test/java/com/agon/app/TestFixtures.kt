package com.agon.app

import com.agon.app.data.*

const val ORG_ID = "ORG-001"
const val WELL_ID = "W-001"
val STAFF_PASSWORD_HASH: String = hashPassword("123456")

fun seededTestState(): AppState {
    val org = Organization(ORG_ID, "مؤسسة اختبار المياه", "TEST-ORG", createdAt = 1L)
    val well = Well(
        id = WELL_ID, orgId = ORG_ID, name = "البئر الرئيسي", code = "W-001",
        energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
        currency = Currency.YER, pricePerUnit = 100000L, unitName = "خزان",
        createdAt = 1L
    )
    val users = listOf(
        User("U-MGR", "مدير الاختبار", "0500000001", "0500000001", STAFF_PASSWORD_HASH, createdAt = 1L),
        User("U-ACC", "محاسب الاختبار", "0500000002", "0500000002", STAFF_PASSWORD_HASH, createdAt = 1L),
        User("U-TRS", "أمين الصندوق", "0500000003", "0500000003", STAFF_PASSWORD_HASH, createdAt = 1L),
        User("U-OPR", "موظف التشغيل", "0500000004", "0500000004", STAFF_PASSWORD_HASH, createdAt = 1L),
        User("U-DST", "الموزع", "0500000007", "0500000007", STAFF_PASSWORD_HASH, createdAt = 1L),
        User("U-AUD", "المدقق", "0500000005", "0500000005", STAFF_PASSWORD_HASH, createdAt = 1L),
        User("U-STR", "أمين المخزن", "0500000006", "0500000006", STAFF_PASSWORD_HASH, createdAt = 1L),
        User("U-BEN", "مستفيد الاختبار", "0500000008", "0500000008", STAFF_PASSWORD_HASH, createdAt = 1L)
    )
    val memberships = listOf(
        Membership("M-MGR", "U-MGR", ORG_ID, WELL_ID, Role.MANAGER, createdAt = 1L),
        Membership("M-ACC", "U-ACC", ORG_ID, WELL_ID, Role.ACCOUNTANT, createdAt = 1L),
        Membership("M-TRS", "U-TRS", ORG_ID, WELL_ID, Role.TREASURER, createdAt = 1L),
        Membership("M-OPR", "U-OPR", ORG_ID, WELL_ID, Role.OPERATOR, createdAt = 1L),
        Membership("M-DST", "U-DST", ORG_ID, WELL_ID, Role.DISTRIBUTOR, createdAt = 1L),
        Membership("M-AUD", "U-AUD", ORG_ID, WELL_ID, Role.AUDITOR, createdAt = 1L),
        Membership("M-STR", "U-STR", ORG_ID, WELL_ID, Role.STOREKEEPER, createdAt = 1L),
        Membership("M-BEN", "U-BEN", ORG_ID, WELL_ID, Role.BENEFICIARY, createdAt = 1L)
    )
    val beneficiaries = listOf(
        Beneficiary("B-BEN", WELL_ID, "مستفيد الاختبار", "0500000008", createdAt = 1L, userId = "U-BEN")
    )
    return initialState().copy(
        organizations = listOf(org),
        wells = listOf(well),
        users = users,
        memberships = memberships,
        beneficiaries = beneficiaries
    )
}

fun testUserIdFor(role: Role): String = when (role) {
    Role.DEVELOPER -> "DEV"
    Role.MANAGER -> "U-MGR"
    Role.ACCOUNTANT -> "U-ACC"
    Role.TREASURER -> "U-TRS"
    Role.OPERATOR -> "U-OPR"
    Role.DISTRIBUTOR -> "U-DST"
    Role.AUDITOR -> "U-AUD"
    Role.STOREKEEPER -> "U-STR"
    Role.BENEFICIARY -> "U-BEN"
}
