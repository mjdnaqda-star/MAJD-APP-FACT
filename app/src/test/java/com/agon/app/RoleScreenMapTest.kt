package com.agon.app

import com.agon.app.data.*
import org.junit.Assert.*
import org.junit.Test

/** المرحلة الأولى: توزيع الواجهات ومسارات الدخول فقط. */
class RoleScreenMapTest {

    private fun stateFor(role: Role): AppState {
        val base = seededTestState()
        return base.copy(session = Session(testUserIdFor(role), role, if (role == Role.DEVELOPER) null else WELL_ID))
    }

    @Test
    fun exactlySevenOperationalRolesAndDeveloperIsSeparate() {
        assertEquals(7, operationalRoles.size)
        assertFalse(operationalRoles.contains(Role.DEVELOPER))
        assertEquals(operationalRoles.toSet(), Role.entries.toSet() - Role.DEVELOPER - Role.BENEFICIARY)
        assertEquals("المدير", Role.MANAGER.label())
        assertEquals("المحاسب", Role.ACCOUNTANT.label())
        assertEquals("أمين الصندوق", Role.TREASURER.label())
        assertEquals("موظف التشغيل", Role.OPERATOR.label())
        assertEquals("الموزع", Role.DISTRIBUTOR.label())
        assertEquals("المدقق", Role.AUDITOR.label())
    }

    @Test
    fun eachRoleHasItsOwnBoardTitle() {
        val titles = operationalRoles.map { it.boardTitle() }.toSet()
        assertEquals(7, titles.size)
        assertEquals("لوحة الإدارة", Role.MANAGER.boardTitle())
        assertEquals("لوحة المحاسبة", Role.ACCOUNTANT.boardTitle())
        assertEquals("لوحة الصندوق", Role.TREASURER.boardTitle())
        assertEquals("لوحة التشغيل", Role.OPERATOR.boardTitle())
        assertEquals("لوحة التوزيع", Role.DISTRIBUTOR.boardTitle())
        assertEquals("لوحة التدقيق والرقابة", Role.AUDITOR.boardTitle())
        assertEquals("لوحة المخزن", Role.STOREKEEPER.boardTitle())
        assertEquals("لوحة المطوّر", Role.DEVELOPER.boardTitle())
    }

    @Test
    fun loginGoesDirectlyToRoleBoard() {
        operationalRoles.forEach {
            assertEquals(Routes.DASHBOARD, landingRouteFor(it, WELL_ID, 1))
            assertEquals(Routes.DASHBOARD, boardRouteFor(it))
        }
        assertEquals(Routes.DEVELOPER, landingRouteFor(Role.DEVELOPER, null, 0))
        assertEquals(Routes.LOGIN, landingRouteFor(null, null, 0))
        assertEquals(Routes.WELL_PICKER, landingRouteFor(Role.MANAGER, null, 2))
    }

    @Test
    fun everyMappedRouteIsAnExistingScreenAndNoRoleSeesAllScreens() {
        val known = allScreens.map { it.route }.toSet()
        roleRoutes.forEach { (role, routes) ->
            assertTrue("$role يشير إلى مسار غير موجود", routes.all { it in known })
            assertTrue("$role يرى كل الواجهات", routes.size < known.size)
            assertTrue("$role لا يملك لوحته", Routes.DASHBOARD in routes)
        }
    }

    @Test
    fun sideMenuShowsOnlyRoleScreens() {
        val operator = stateFor(Role.OPERATOR)
        val menu = allScreens.filter { it.showInDrawer && canOpen(operator, it.route) }.map { it.route }
        assertTrue(Routes.VOUCHERS in menu)
        assertTrue(Routes.PUMPING in menu)
        assertTrue(Routes.MAINTENANCE in menu)
        assertFalse(Routes.FINANCE in menu)
        assertFalse(Routes.EMPLOYEES in menu)
        assertFalse(Routes.BENEFICIARIES in menu)
        assertFalse(Routes.INVITES in menu)

        val distributor = stateFor(Role.DISTRIBUTOR)
        val distMenu = allScreens.filter { it.showInDrawer && canOpen(distributor, it.route) }.map { it.route }
        assertTrue(Routes.DELIVERY in distMenu)
        assertTrue(Routes.VOUCHERS in distMenu)
        assertFalse(Routes.FINANCE in distMenu)
        assertFalse(Routes.PUMPING in distMenu)

        val accountant = stateFor(Role.ACCOUNTANT)
        val accMenu = allScreens.filter { it.showInDrawer && canOpen(accountant, it.route) }.map { it.route }
        assertTrue(Routes.FINANCE in accMenu)
        assertTrue(Routes.VOUCHERS in accMenu)
        assertFalse(Routes.PUMPING in accMenu)
        assertFalse(Routes.BENEFICIARIES in accMenu)

        val auditor = stateFor(Role.AUDITOR)
        assertTrue(canOpen(auditor, Routes.FINANCE))
        assertTrue(canOpen(auditor, Routes.AUDIT))
        assertFalse(canOpen(auditor, Routes.EMPLOYEES))
        assertFalse(canOpen(auditor, Routes.PUMPING))

        val treasurer = stateFor(Role.TREASURER)
        assertTrue(canOpen(treasurer, Routes.DELIVERY))
        assertTrue(canOpen(treasurer, Routes.FINANCE))
        assertTrue(canOpen(treasurer, Routes.BENEFICIARIES))
        assertFalse(canOpen(treasurer, Routes.INVITES))

        val manager = stateFor(Role.MANAGER)
        assertTrue(canOpen(manager, Routes.EMPLOYEES))
        assertTrue(canOpen(manager, Routes.INVITES))
        assertTrue(canOpen(manager, Routes.BENEFICIARIES))
        assertTrue(canOpen(manager, Routes.PUMPING))
    }

    @Test
    fun developerIsSeparatedFromOperationalScreens() {
        val dev = stateFor(Role.DEVELOPER)
        assertTrue(canOpen(dev, Routes.DEVELOPER))
        assertTrue(canOpen(dev, Routes.WELLS))
        assertFalse(canOpen(dev, Routes.FINANCE))
        assertFalse(canOpen(dev, Routes.VOUCHERS))
        assertFalse(canOpen(dev, Routes.PUMPING))
        operationalRoles.forEach { assertFalse(canOpen(stateFor(it), Routes.DEVELOPER)) }
    }

    @Test
    fun noExistingFunctionWasRemoved() {
        val known = allScreens.map { it.route }.toSet()
        val union = roleRoutes.values.flatten().toSet()
        assertEquals("كل واجهة موجودة يجب أن تبقى مُسندة لدور واحد على الأقل", known, union)
    }
}
