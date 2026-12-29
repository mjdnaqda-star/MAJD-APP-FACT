package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/**
 * اختبارات التدقيق والإصلاح الدقيق لمنظومة المطوّر والدعوات:
 * 1) تسجيل دخول المطوّر والتحقق من صلاحياته الفعلية وعدم ظهور رفض وهمي على الدعوات.
 * 2) إنشاء دعوة مدير بالمؤسسة والبئر والصلاحيات المسموحة وتطبيقها عند القبول.
 * 3) إنشاء دعوة موظف/محاسب من قِبل المدير وربطها الإلزامي ببئره.
 * 4) منع المدير من إنشاء دعوة مدير أو دعوة لبئر آخر حتى عند استدعاء الدوال مباشرة.
 * 5) التحقق من صلاحيات الإلغاء وإعادة الإصدار وتسجيل كل عملية (نجاحاً ورفضاً) في سجل التدقيق.
 */
class DeveloperInvitesFixTest {

    private fun multiWellState(): AppState {
        val base = seededTestState()
        val org2 = Organization("ORG-002", "مؤسسة ثانية", "ORG2", createdAt = 1L)
        val well2 = Well(
            id = "W-002", orgId = ORG_ID, name = "بئر شرقي", code = "W-002",
            energy = EnergyType.SOLAR, saleMethod = SaleMethod.QUANTITY,
            currency = Currency.YER, pricePerUnit = 90000L, unitName = "خزان", createdAt = 1L
        )
        val well3 = Well(
            id = "W-003", orgId = "ORG-002", name = "بئر مؤسسة ثانية", code = "W-003",
            energy = EnergyType.DIESEL, saleMethod = SaleMethod.QUANTITY,
            currency = Currency.YER, pricePerUnit = 80000L, unitName = "خزان", createdAt = 1L
        )
        return base.copy(
            organizations = base.organizations + org2,
            wells = base.wells + well2 + well3
        )
    }

    @Test
    fun developerLoginAndPermissionsStayAccessibleEvenIfFeatureMapWasToggled() {
        val session = SecurityManager.developerSession(BuildConfig.DEV_LOGIN, "Wm#2026Dev")
        assertNotNull(session)
        assertTrue(session!!.loginAt > 0L)
        assertTrue(session.lastActiveAt > 0L)

        // حتى لو كانت features أو roleFeatures تحتوي تعطيلًا قديماً لشاشة الدعوات أو الآبار، المطوّر لا يُقفل
        val corruptedFlagsState = multiWellState().copy(
            session = session,
            features = defaultFeatures() + (Routes.INVITES to false) + (Routes.WELLS to false),
            roleFeatures = defaultRoleFeatures() + (Role.DEVELOPER.name to mapOf(Routes.INVITES to false, Routes.WELLS to false))
        )
        assertTrue(isPageEnabled(corruptedFlagsState, Role.DEVELOPER, Routes.INVITES))
        assertTrue(isPageEnabled(corruptedFlagsState, Role.DEVELOPER, Routes.WELLS))
        assertTrue(canOpen(corruptedFlagsState, Routes.INVITES))
        assertTrue(canOpen(corruptedFlagsState, Routes.WELLS))
        assertTrue(hasPerm(corruptedFlagsState, Perm.MANAGE_USERS_INVITES))
        assertTrue(hasPerm(corruptedFlagsState, Perm.CREATE_MANAGER_INVITE))
        assertTrue(hasPerm(corruptedFlagsState, Perm.VIEW_INVITES))
        assertTrue(hasPerm(corruptedFlagsState, Perm.CANCEL_INVITE))
        assertTrue(CentralPermissions.buttonAllowed(corruptedFlagsState, "إنشاء دعوة مدير"))
        assertTrue(checkCreateManagerInvite(corruptedFlagsState, corruptedFlagsState.actor()) is PolicyResult.Allowed)

        // هوية مطوّر مزوّرة تُرفض في طبقة المنطق والمستودع
        val forgedDev = Actor("FAKE-DEV", "مزور", Role.DEVELOPER, null)
        assertTrue(checkCreateManagerInvite(corruptedFlagsState, forgedDev) is PolicyResult.Denied)
        assertFalse(RepositoryGuard.evaluate(corruptedFlagsState, forgedDev, Res.INVITE, Cap.MANAGE_USERS, null, "dev-forged").allowed)
    }

    @Test
    fun developerCreatesManagerInviteWithOrgWellAndScopedPermissions() {
        val devSession = SecurityManager.developerSession(BuildConfig.DEV_LOGIN, "Wm#2026Dev")!!
        val state = multiWellState().copy(session = devSession)
        val devActor = state.actor()

        // رفض ربط دعوة مدير ببئر يتبع مؤسسة أخرى
        val wrongOrgOut = InviteExecution.createManagerInvite(
            state = state, actor = devActor, orgId = ORG_ID, wellId = "W-003",
            phone = "0550001111", allowCreateWell = false, managerName = "خالد",
            allowedPermissions = listOf(Perm.MANAGE_WELLS),
            inviteId = "INV-BAD", code = "INV-MGR-BAD", now = 1000L, auditId = "A-BAD"
        )
        assertTrue(wrongOrgOut is InviteOutcome.Denied)
        assertEquals("مرفوض", (wrongOrgOut as InviteOutcome.Denied).stateWithAudit.audit.last().result)

        // رفض تمرير صلاحيات المطوّر الحصرية داخل دعوة مدير
        val escalatedOut = InviteExecution.createManagerInvite(
            state = state, actor = devActor, orgId = ORG_ID, wellId = WELL_ID,
            phone = "0550001111", allowCreateWell = false, managerName = "خالد",
            allowedPermissions = listOf(Perm.MANAGE_WELLS, Perm.MANAGE_PLATFORM),
            inviteId = "INV-ESC", code = "INV-MGR-ESC", now = 1001L, auditId = "A-ESC"
        )
        assertTrue(escalatedOut is InviteOutcome.Denied)
        assertEquals("مرفوض", (escalatedOut as InviteOutcome.Denied).stateWithAudit.audit.last().result)

        val now = nowMillis()
        // إنشاء ناجح بدعوة مدير مع تحديد المؤسسة والبئر والصلاحيات المسموحة فقط (دون APPROVE_MANAGER مثلاً)
        val scopedPerms = listOf(Perm.MANAGE_WELLS, Perm.MANAGE_INVITES, Perm.VIEW_INVITES)
        val created = InviteExecution.createManagerInvite(
            state = state, actor = devActor, orgId = ORG_ID, wellId = "W-002",
            phone = "0550002222", allowCreateWell = false, managerName = "سالم المدير",
            allowedPermissions = scopedPerms,
            inviteId = "INV-MGR-1", code = "INV-MGR-SCOPED01", now = now, auditId = "A-MGR-1"
        )
        assertTrue(created is InviteOutcome.Success)
        val s1 = (created as InviteOutcome.Success).state
        val inv = created.invite!!
        assertEquals(Role.MANAGER, inv.role)
        assertEquals(ORG_ID, inv.orgId)
        assertEquals("W-002", inv.wellId)
        assertEquals(InviteType.EXISTING_WELL, inv.type)
        assertEquals(scopedPerms.map { it.name }, inv.allowedPermissions)
        assertEquals("نجاح", s1.audit.last().result)
        assertEquals("إنشاء دعوة مدير", s1.audit.last().action)

        // قبول الدعوة يطبّق الصلاحيات المسموحة على العضوية الجديدة ويمنع تكرار القبول
        val accepted = InviteExecution.acceptInvite(
            state = s1, codeRaw = inv.code, phoneRaw = "0550002222",
            name = "سالم المدير", password = "Secret#123",
            userId = "U-MGR-NEW", membershipId = "M-MGR-NEW", notificationId = "N-1",
            now = now + 1000L, auditId = "A-ACC-1"
        )
        assertTrue(accepted is InviteOutcome.Success)
        val s2 = (accepted as InviteOutcome.Success).state
        val newMgrState = s2.copy(session = Session("U-MGR-NEW", Role.MANAGER, "W-002", now, now))
        assertTrue(hasPerm(newMgrState, Perm.MANAGE_WELLS))
        assertTrue(hasPerm(newMgrState, Perm.MANAGE_INVITES))
        assertFalse(hasPerm(newMgrState, Perm.APPROVE_MANAGER))
        assertFalse(hasPerm(newMgrState, Perm.CREATE_MANAGER_INVITE))

        // إعادة قبول نفس الرمز تُرفض وتُسجّل
        val duplicateAccept = InviteExecution.acceptInvite(
            state = s2, codeRaw = inv.code, phoneRaw = "0550002222",
            name = "سالم", password = "Secret#123",
            userId = "U-DUP", membershipId = "M-DUP", notificationId = "N-2",
            now = now + 1500L, auditId = "A-ACC-DUP"
        )
        assertTrue(duplicateAccept is InviteOutcome.Denied)
        assertEquals("مرفوض", (duplicateAccept as InviteOutcome.Denied).stateWithAudit.audit.last().result)
    }

    @Test
    fun managerCreatesStaffInviteStrictlyBoundToOwnWell() {
        val now = nowMillis()
        val state = multiWellState().copy(session = Session("U-MGR", Role.MANAGER, WELL_ID, now, now))
        val mgrActor = state.actor()

        val staffOut = InviteExecution.createStaffInvite(
            state = state, actor = mgrActor, requestedWellId = WELL_ID,
            phone = "0551234567", targetRole = Role.ACCOUNTANT, targetName = "محاسب البئر",
            inviteId = "INV-STF-1", code = "INV-STF-ACC001", now = now, auditId = "A-STF-1"
        )
        assertTrue(staffOut is InviteOutcome.Success)
        val inv = (staffOut as InviteOutcome.Success).invite!!
        assertEquals(WELL_ID, inv.wellId)
        assertEquals(ORG_ID, inv.orgId)
        assertEquals(Role.ACCOUNTANT, inv.role)
        assertEquals(InviteType.STAFF, inv.type)
        assertEquals("نجاح", staffOut.state.audit.last().result)
        assertEquals("إنشاء دعوة موظف", staffOut.state.audit.last().action)
    }

    @Test
    fun eachWellAllowsOnlyOneActiveOrPendingDistributorInvite() {
        val now = nowMillis()
        val base = multiWellState()
        val state = base.copy(
            session = Session("U-MGR", Role.MANAGER, WELL_ID, now, now),
            memberships = base.memberships.filterNot { it.wellId == WELL_ID && it.role == Role.DISTRIBUTOR }
        )
        val actor = state.actor()
        val first = InviteExecution.createStaffInvite(
            state = state, actor = actor, requestedWellId = WELL_ID,
            phone = "0551234501", targetRole = Role.DISTRIBUTOR, targetName = "الموزّع الأول",
            inviteId = "INV-DST-1", code = "INV-STF-DST001", now = now, auditId = "A-DST-1"
        )
        assertTrue(first is InviteOutcome.Success)
        val pendingState = (first as InviteOutcome.Success).state
        val second = InviteExecution.createStaffInvite(
            state = pendingState, actor = actor, requestedWellId = WELL_ID,
            phone = "0551234502", targetRole = Role.DISTRIBUTOR, targetName = "موزّع ثانٍ",
            inviteId = "INV-DST-2", code = "INV-STF-DST002", now = now + 1L, auditId = "A-DST-2"
        )
        assertTrue(second is InviteOutcome.Denied)
        assertTrue((second as InviteOutcome.Denied).reason.contains("موزّع واحد"))

        val activeDistributorState = state.copy(
            memberships = state.memberships + Membership(
                id = "M-DST-ACTIVE", userId = "U-DST", orgId = ORG_ID, wellId = WELL_ID,
                role = Role.DISTRIBUTOR, status = MembershipStatus.ACTIVE, createdAt = now
            )
        )
        assertTrue(checkCreateStaffInvite(activeDistributorState, actor, WELL_ID, Role.DISTRIBUTOR) is PolicyResult.Denied)
    }

    @Test
    fun managerCannotCreateManagerInviteEvenViaDirectCallAndAuditRecordsAttempt() {
        val now = nowMillis()
        val state = multiWellState().copy(session = Session("U-MGR", Role.MANAGER, WELL_ID, now, now))
        val mgrActor = state.actor()

        // 1) زر إنشاء دعوة مدير محجوب في الواجهة والمرجع المركزي
        assertFalse(CentralPermissions.buttonAllowed(state, "إنشاء دعوة مدير"))
        assertFalse(hasPerm(state, Perm.CREATE_MANAGER_INVITE))

        // 2) استدعاء مباشر لدالة إنشاء دعوة مدير
        val directMgrAttempt = InviteExecution.createManagerInvite(
            state = state, actor = mgrActor, orgId = ORG_ID, wellId = WELL_ID,
            phone = "0559998888", allowCreateWell = false, managerName = "مدير متسلل",
            inviteId = "INV-FAIL-1", code = "INV-MGR-FAIL", now = now, auditId = "A-FAIL-1"
        )
        assertTrue(directMgrAttempt is InviteOutcome.Denied)
        val denied1 = directMgrAttempt as InviteOutcome.Denied
        assertTrue(denied1.reason.contains("مدير"))
        assertEquals("مرفوض", denied1.stateWithAudit.audit.last().result)
        assertEquals("U-MGR", denied1.stateWithAudit.audit.last().actorId)

        // 3) استدعاء مباشر لدالة دعوة الموظفين مع تمرير Role.MANAGER أو Role.DEVELOPER
        val escalateStaffRole = InviteExecution.createStaffInvite(
            state = state, actor = mgrActor, requestedWellId = WELL_ID,
            phone = "0559997777", targetRole = Role.MANAGER, targetName = "ترقية مرفوضة",
            inviteId = "INV-FAIL-2", code = "INV-STF-FAIL", now = now + 100L, auditId = "A-FAIL-2"
        )
        assertTrue(escalateStaffRole is InviteOutcome.Denied)
        assertTrue((escalateStaffRole as InviteOutcome.Denied).reason.contains("مدير"))
        assertEquals("مرفوض", escalateStaffRole.stateWithAudit.audit.last().result)
    }

    @Test
    fun crossWellInviteAccessIsBlockedInPolicyGuardAndAuditLog() {
        val now = nowMillis()
        val state = multiWellState().copy(session = Session("U-MGR", Role.MANAGER, WELL_ID, now, now))
        val mgrActor = state.actor()

        // محاولة المدير إنشاء دعوة موظف لبئر آخر (W-002)
        val crossCreate = InviteExecution.createStaffInvite(
            state = state, actor = mgrActor, requestedWellId = "W-002",
            phone = "0554443333", targetRole = Role.OPERATOR, targetName = "مشغل بئر آخر",
            inviteId = "INV-CROSS", code = "INV-STF-CRS", now = now, auditId = "A-CROSS-1"
        )
        assertTrue(crossCreate is InviteOutcome.Denied)
        val deniedCreate = crossCreate as InviteOutcome.Denied
        assertTrue(deniedCreate.reason.contains("بئر آخر"))
        assertEquals("مرفوض", deniedCreate.stateWithAudit.audit.last().result)
        assertFalse(RepositoryGuard.evaluate(state, mgrActor, Res.INVITE, Cap.MANAGE_USERS, "W-002", "cross-inv").allowed)

        // تحضير دعوة موظف لبئر آخر + دعوة مدير منشأة من المطوّر
        val otherWellInvite = Invitation(
            id = "INV-OTHER-WELL", code = "INV-STF-W2", phone = "0554440000", role = Role.TREASURER,
            orgId = ORG_ID, wellId = "W-002", type = InviteType.STAFF, createdAt = now,
            expiresAt = now + 900_000L, createdBy = "U-MGR-W2", createdByName = "مدير 2"
        )
        val managerInvite = Invitation(
            id = "INV-BY-DEV", code = "INV-MGR-W1", phone = "0554441111", role = Role.MANAGER,
            orgId = ORG_ID, wellId = WELL_ID, type = InviteType.EXISTING_WELL, createdAt = now,
            expiresAt = now + 900_000L, createdBy = "DEV", createdByName = "المطوّر الأساسي"
        )
        val stateWithInvites = state.copy(invitations = listOf(otherWellInvite, managerInvite))

        // منع مدير W-001 من إلغاء أو إعادة إصدار دعوة بئر W-002 أو دعوة مدير
        val crossCancel = InviteExecution.cancelInvite(stateWithInvites, mgrActor, otherWellInvite.id, now + 100L, "A-CC")
        assertTrue(crossCancel is InviteOutcome.Denied)
        assertTrue((crossCancel as InviteOutcome.Denied).reason.contains("خارج"))
        assertEquals("مرفوض", crossCancel.stateWithAudit.audit.last().result)

        val crossReissue = InviteExecution.reissueInvite(stateWithInvites, mgrActor, otherWellInvite.id, "INV-R", "INV-STF-R", now + 200L, "A-CR")
        assertTrue(crossReissue is InviteOutcome.Denied)
        assertTrue((crossReissue as InviteOutcome.Denied).reason.contains("خارج"))
        assertEquals("مرفوض", crossReissue.stateWithAudit.audit.last().result)

        val mgrCancelMgrInvite = InviteExecution.cancelInvite(stateWithInvites, mgrActor, managerInvite.id, now + 300L, "A-CM")
        assertTrue(mgrCancelMgrInvite is InviteOutcome.Denied)
        assertTrue((mgrCancelMgrInvite as InviteOutcome.Denied).reason.contains("دعوة مدير"))
        assertEquals("مرفوض", mgrCancelMgrInvite.stateWithAudit.audit.last().result)

        val mgrReissueMgrInvite = InviteExecution.reissueInvite(stateWithInvites, mgrActor, managerInvite.id, "INV-R2", "INV-MGR-R2", now + 400L, "A-RM")
        assertTrue(mgrReissueMgrInvite is InviteOutcome.Denied)
        assertTrue((mgrReissueMgrInvite as InviteOutcome.Denied).reason.contains("دعوة مدير"))
        assertEquals("مرفوض", mgrReissueMgrInvite.stateWithAudit.audit.last().result)
    }

    @Test
    fun cancelAndReissueRespectPermissionsAndLogEveryStepToAudit() {
        val now = nowMillis()
        val devState = multiWellState().copy(session = Session("DEV", Role.DEVELOPER, null, now, now))
        val devActor = devState.actor()

        val c = InviteExecution.createManagerInvite(
            devState, devActor, ORG_ID, WELL_ID, "0558887777", false, "مدير",
            inviteId = "INV-D1", code = "INV-MGR-01", now = now, auditId = "A-1"
        ) as InviteOutcome.Success

        // المطوّر يعيد إصدار الدعوة -> تلغى القديمة ويُنشأ رمز جديد ويسجل في التدقيق
        val reissued = InviteExecution.reissueInvite(
            c.state, devActor, "INV-D1", "INV-D2", "INV-MGR-02", now = now + 1000L, auditId = "A-2"
        ) as InviteOutcome.Success
        assertEquals(InviteStatus.CANCELLED, reissued.state.invitations.first { it.id == "INV-D1" }.status)
        val replacement = reissued.state.invitations.first { it.id == "INV-D2" }
        assertEquals(InviteStatus.PENDING, replacement.status)
        assertEquals("INV-D1", replacement.reissuedFromId)
        assertEquals("إعادة إصدار دعوة", reissued.state.audit.last().action)
        assertEquals("نجاح", reissued.state.audit.last().result)

        // المطوّر يلغي الدعوة الجديدة
        val cancelled = InviteExecution.cancelInvite(
            reissued.state, devActor, "INV-D2", now = now + 2000L, auditId = "A-3"
        ) as InviteOutcome.Success
        assertEquals(InviteStatus.CANCELLED, cancelled.state.invitations.first { it.id == "INV-D2" }.status)
        assertEquals("إلغاء دعوة", cancelled.state.audit.last().action)
        assertEquals("نجاح", cancelled.state.audit.last().result)

        // دور تشغيلي غير مخول (أمين الصندوق) لا يستطيع الإلغاء أو إعادة الإصدار حتى على دعوة في نفس البئر
        val trsState = cancelled.state.copy(session = Session("U-TRS", Role.TREASURER, WELL_ID, now, now))
        val staffInv = Invitation(
            id = "INV-S1", code = "INV-STF-S1", phone = "0552223333", role = Role.OPERATOR,
            orgId = ORG_ID, wellId = WELL_ID, type = InviteType.STAFF, createdAt = now,
            expiresAt = now + 900_000L, createdBy = "U-MGR", createdByName = "مدير"
        )
        val sWithStaff = trsState.copy(invitations = trsState.invitations + staffInv)
        val deniedTrsCancel = InviteExecution.cancelInvite(sWithStaff, sWithStaff.actor(), staffInv.id, now + 3000L, "A-4")
        assertTrue(deniedTrsCancel is InviteOutcome.Denied)
        assertEquals("مرفوض", (deniedTrsCancel as InviteOutcome.Denied).stateWithAudit.audit.last().result)
    }
}
