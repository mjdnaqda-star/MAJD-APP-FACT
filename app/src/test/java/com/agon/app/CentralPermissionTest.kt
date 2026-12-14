package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/** المرحلة الأولى — نظام الصلاحيات المركزي والقواعد الأمنية. */
class CentralPermissionTest {

    private val MGR = "U-MGR"; private val ACC = "U-ACC"; private val TRS = "U-TRS"
    private val OPR = "U-OPR"; private val AUD = "U-AUD"; private val WID = WELL_ID

    private fun stateFor(role: Role): AppState {
        val base = seededTestState()
        return base.copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WID))
    }

    // ---------- 1) الأدوار والصلاحيات العشرون ----------

    @Test fun exactlySevenOperationalRolesAndSeparateDeveloper() {
        assertEquals(7, operationalRoles.size)
        assertFalse(operationalRoles.contains(Role.DEVELOPER))
        assertEquals(operationalRoles.toSet(), Role.entries.toSet() - Role.DEVELOPER - Role.BENEFICIARY)
        assertEquals(20, CentralPermissions.capabilities.size)
        assertTrue(CentralPermissions.capabilities.containsAll(listOf(
            Cap.VIEW, Cap.CREATE, Cap.EDIT, Cap.DELETE, Cap.ARCHIVE, Cap.SUBMIT,
            Cap.APPROVE, Cap.REJECT, Cap.EXECUTE, Cap.COLLECT, Cap.DISBURSE,
            Cap.RECEIVE, Cap.DEPOSIT, Cap.RECONCILE, Cap.EXPORT, Cap.PRINT,
            Cap.AUDIT, Cap.ASSIGN, Cap.MANAGE_USERS, Cap.MANAGE_SETTINGS)))
    }

    @Test fun openingScreenGrantsOnlyViewNeverOtherCapabilities() {
        // المشغّل يفتح شاشة السندات لكن لا يملك إنشاء/تعديل/اعتماد/تنفيذ مالي
        val s = stateFor(Role.OPERATOR)
        assertTrue(canOpen(s, Routes.VOUCHERS))
        assertFalse(allowed(Role.OPERATOR, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(Role.OPERATOR, Res.WATER_VOUCHER, Cap.EDIT))
        assertFalse(allowed(Role.OPERATOR, Res.WATER_VOUCHER, Cap.APPROVE))
        assertFalse(allowed(Role.OPERATOR, Res.FINANCIAL_VOUCHER, Cap.EXECUTE))
        // الرقابة تفتح المالية لكن بلا صرف أو قبض
        assertTrue(canOpen(stateFor(Role.AUDITOR), Routes.FINANCE))
        assertFalse(allowed(Role.AUDITOR, Res.FUND, Cap.DISBURSE))
        assertFalse(allowed(Role.AUDITOR, Res.FUND, Cap.COLLECT))
    }

    @Test fun deleteIsGrantedToNoOne() {
        Role.entries.forEach { role ->
            Res.entries.forEach { res ->
                assertFalse("DELETE must not be granted to $role on $res", allowed(role, res, Cap.DELETE))
            }
        }
    }

    @Test fun developerHasPlatformUserAndInviteManagementOnly() {
        assertTrue(allowed(Role.DEVELOPER, Res.EMPLOYEE, Cap.MANAGE_USERS))
        assertTrue(allowed(Role.DEVELOPER, Res.INVITE, Cap.MANAGE_USERS))
        assertFalse(allowed(Role.DEVELOPER, Res.FUND, Cap.VIEW))
        assertFalse(allowed(Role.DEVELOPER, Res.WATER_VOUCHER, Cap.CREATE))
        assertFalse(allowed(Role.MANAGER, Res.REPORT, Cap.PRINT))
        assertFalse(allowed(Role.MANAGER, Res.FUND, Cap.RECONCILE))
        assertFalse(allowed(Role.MANAGER, Res.FUND, Cap.AUDIT))
        assertFalse(allowed(Role.TREASURER, Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS))
        assertFalse(allowed(Role.ACCOUNTANT, Res.TASK, Cap.ASSIGN))
        assertFalse(allowed(Role.ACCOUNTANT, Res.DEPOSIT, Cap.DEPOSIT))
        assertFalse(allowed(Role.OPERATOR, Res.FINANCIAL_VOUCHER, Cap.SUBMIT))
        assertFalse(allowed(Role.AUDITOR, Res.FINANCIAL_VOUCHER, Cap.APPROVE))
    }

    @Test fun confirmedCapabilitiesAreGranted() {
        assertTrue(allowed(Role.MANAGER, Res.TASK, Cap.ASSIGN))
        assertTrue(allowed(Role.MANAGER, Res.EMPLOYEE, Cap.MANAGE_USERS))
        assertTrue(allowed(Role.MANAGER, Res.INVITE, Cap.MANAGE_USERS))
        assertTrue(allowed(Role.MANAGER, Res.WELL_SETTINGS, Cap.MANAGE_SETTINGS))
        assertTrue(allowed(Role.TREASURER, Res.WATER_VOUCHER, Cap.CREATE))
        assertTrue(allowed(Role.TREASURER, Res.WATER_VOUCHER, Cap.APPROVE))
        assertTrue(allowed(Role.ACCOUNTANT, Res.REPORT, Cap.PRINT))
        assertTrue(allowed(Role.ACCOUNTANT, Res.FUND, Cap.RECONCILE))
        assertTrue(allowed(Role.TREASURER, Res.DEPOSIT, Cap.DEPOSIT))
        assertTrue(allowed(Role.TREASURER, Res.FUND, Cap.RECONCILE))
        assertTrue(allowed(Role.DISTRIBUTOR, Res.DELIVERY, Cap.EXECUTE))
        assertTrue(allowed(Role.AUDITOR, Res.FUND, Cap.AUDIT))
    }

    // ---------- 2) السجل المركزي للأزرار والقائمة الديناميكية ----------

    @Test fun everyActualButtonHasAnExplicitPermission() {
        val actualButtons = listOf(
            "دخول إلى المنظومة", "لدي رمز دعوة — قبول الدعوة", "استعادة الوصول برمز دعوة سابق",
            "قبول الدعوة وإنشاء الحساب", "رفض الدعوة", "التحقق وتحديث كلمة المرور",
            "الدخول إلى هذا البئر", "تسجيل الخروج", "العودة إلى الرئيسية",
            "حفظ الدفعة", "دفع المتبقي", "إنشاء سند تسوية لسداد المورد (اعتماد متبادل)",
            "إرسال للطرف الآخر للاعتماد والتنفيذ", "إصدار إيصال قبض", "تسجيل الإيداع مع الإثبات",
            "إعداد وتصدير التقرير المالي", "طباعة التقرير", "تنفيذ الصرف المعتمد (المحصّل)",
            "إثبات الاستلام الفعلي وإضافة المخزون", "حفظ المورد", "دفع لاحق للمورد",
            "حفظ الصنف", "تسوية جرد", "فتح الوردية", "إغلاق ومطابقة", "التفاصيل",
            "إنشاء مؤسسة", "الآبار وإعداداتها", "إدارة دعوات المديرين", "سجل التدقيق",
            "الإعدادات وإعادة الضبط", "إنشاء دعوة مدير", "إنشاء دعوة فريدة", "إعادة إصدار الدعوة",
            "إلغاء الدعوة", "حفظ البئر واعتماده", "تعديل الإعدادات والبيانات الثابتة",
            "حفظ المستفيد", "أرشفة المستفيد", "حفظ الملاحظة الرقابية", "سند مياه جديد",
            "حفظ واعتماد السند", "مشاركة السند PDF", "حفظ السند PDF", "مشاركة كصورة",
            "طباعة السند", "طباعة Bluetooth", "المالية والمدفوعات", "تسجيل ضخ",
            "معاينة المسودة", "حفظ البلاغ الفني", "حفظ إعدادات البئر", "إعادة ضبط كاملة",
            "إنشاء سند مياه", "إسناد مشغّل للتنفيذ",
            "تعديل / إلغاء السند", "إلغاء السند", "دفع المتبقي (المحصّل)",
            "حفظ جلسة الضخ", "إصدار سند التسليم", "العودة إلى السندات", "العودة للسندات"
        )
        actualButtons.forEach { label ->
            assertTrue("زر بلا صلاحية: $label", CentralPermissions.buttonPermissions.containsKey(label))
        }
        assertTrue(CentralPermissions.buttonPermissions.size >= actualButtons.distinct().size)
    }

    @Test fun drawerIsBuiltDynamicallyFromCapabilities() {
        val operator = stateFor(Role.OPERATOR)
        val menu = allScreens.filter { it.showInDrawer && canOpen(operator, it.route) }.map { it.route }
        assertTrue(Routes.VOUCHERS in menu)
        assertFalse(Routes.FINANCE in menu)
        assertFalse(Routes.EMPLOYEES in menu)
        assertFalse(Routes.BENEFICIARIES in menu)
        assertFalse(Routes.DEVELOPER in menu)
        // لا مسار جديد: كل عنصر في القائمة له ScreenDef فعلي
        assertTrue(menu.all { r -> allScreens.any { it.route == r } })
        assertEquals(allScreens.map { it.route }.toSet(), roleRoutes.values.flatten().toSet())
    }

    @Test fun forbiddenDirectRouteIsRejected() {
        assertFalse(canOpen(stateFor(Role.OPERATOR), Routes.FINANCE))
        assertFalse(canOpen(stateFor(Role.ACCOUNTANT), Routes.PUMPING))
        assertFalse(canOpen(stateFor(Role.AUDITOR), Routes.MAINTENANCE))
        operationalRoles.forEach { assertFalse(canOpen(stateFor(it), Routes.DEVELOPER)) }
    }

    // ---------- 3) القواعد الأمنية ----------

    @Test fun identityRoleAndWellAreVerifiedOnEveryOperation() {
        val s = stateFor(Role.MANAGER)
        val actor = s.actor()
        assertTrue(CentralPermissions.require(s, actor, Res.BENEFICIARY, Cap.CREATE, WID) is PolicyResult.Allowed)
        // هوية مزوّرة
        assertTrue(CentralPermissions.require(s, Actor("FAKE", "x", Role.MANAGER, WID),
            Res.BENEFICIARY, Cap.CREATE, WID) is PolicyResult.Denied)
        // دور مُدعى لا يطابق العضوية
        assertTrue(CentralPermissions.require(s, Actor(MGR, "x", Role.ACCOUNTANT, WID),
            Res.BENEFICIARY, Cap.CREATE, WID) is PolicyResult.Denied)
        // بئر آخر
        val cross = CentralPermissions.require(s, actor, Res.BENEFICIARY, Cap.CREATE, "W-002")
        assertTrue(cross is PolicyResult.Denied)
        assertTrue((cross as PolicyResult.Denied).reason.contains("بئر آخر"))
    }

    @Test fun selfApprovalAndStateAndDuplicateRulesHold() {
        val v = Voucher("V1", "N1", WID, ORG_ID, VoucherType.DISBURSEMENT, null, "طرف",
            50000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            createdBy = MGR, createdByName = "مدير", createdAt = 1L,
            creatorRole = Role.MANAGER, requiredApproverRole = Role.ACCOUNTANT)
        val s = seededTestState().copy(vouchers = listOf(v))
        assertTrue(checkApproval(s, v, MGR, Role.MANAGER) is PolicyResult.Denied)
        assertTrue(checkApproval(s, v, ACC, Role.ACCOUNTANT) is PolicyResult.Allowed)
        // حالة السند تمنع إعادة الاعتماد
        val executed = s.copy(vouchers = listOf(v.copy(status = VoucherStatus.EXECUTED)))
        assertTrue(checkApproval(executed, executed.vouchers.first(), ACC, Role.ACCOUNTANT) is PolicyResult.Denied)
        // منع تكرار التنفيذ
        val withKey = s.copy(executedTransactionIds = listOf(VoucherExecution.keyFor("V1")))
        assertTrue(VoucherExecution.apply(withKey, "V1", ACC, "محاسب", Role.ACCOUNTANT, 3000L)
            is ExecutionOutcome.Denied)
    }

    @Test fun executedFinancialRecordsCannotBePermanentlyDeleted() {
        val v = Voucher("V1", "N1", WID, ORG_ID, VoucherType.DISBURSEMENT, null, "طرف",
            50000L, currency = Currency.YER, paymentMethod = PaymentMethod.CASH,
            energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            status = VoucherStatus.EXECUTED, effectAmount = -50000L,
            createdBy = MGR, createdByName = "مدير", createdAt = 1L,
            creatorRole = Role.MANAGER, requiredApproverRole = Role.ACCOUNTANT)
        val p = Payment("P1", "N", WID, amount = 50000L, currency = Currency.YER,
            method = PaymentMethod.CASH, kind = PaymentKind.EXPENSE, beforeApproval = false,
            createdBy = MGR, createdByName = "مدير", createdAt = 1L)
        val before = seededTestState().copy(vouchers = listOf(v), payments = listOf(p))
        assertFalse(financialRecordsPreserved(before, before.copy(vouchers = emptyList())))
        assertFalse(financialRecordsPreserved(before, before.copy(payments = emptyList())))
        assertTrue(financialRecordsPreserved(before, before.copy(vouchers = listOf(v.copy(notes = "تصحيح موثق")))))
    }

    @Test fun auditEntryRecordsActorRoleTimeAndResultAndOldNewValues() {
        val e = AuditEntry("A1", MGR, "مدير", "تعديل", "بئر", "W1", WID, 1234L,
            "السابق: 100 → الجديد: 200", Role.MANAGER.name, "نجاح")
        assertEquals(Role.MANAGER.name, e.actorRole)
        assertEquals("نجاح", e.result)
        assertTrue(e.details.contains("السابق") && e.details.contains("الجديد"))
        val denied = AuditEntry("A2", OPR, "عامل", "محاولة صرف", "صندوق", "-", WID,
            1235L, "خارج الصلاحية", Role.OPERATOR.name, "مرفوض")
        assertEquals("مرفوض", denied.result)
    }

    @Test fun capabilityReportCoversAllOperationalRoles() {
        val report = capabilityReport()
        assertEquals(7, report.map { it.substringBefore(" |") }.distinct().size)
        assertTrue(report.any { it.contains(Role.MANAGER.label()) })
        assertTrue(report.any { it.contains(Role.DISTRIBUTOR.label()) })
        assertTrue(report.any { it.contains(Role.AUDITOR.label()) })
    }
}
