package com.agon.app

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.agon.app.data.*
import com.agon.app.data.local.WaterDatabase
import com.agon.app.data.local.waterPreferencesDataStore
import com.agon.app.ui.screens.landingRoute
import com.agon.app.viewmodel.AppViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoleAndInviteLoginTest {

    private lateinit var app: Application
    private lateinit var context: Context
    private val createdDbs = mutableListOf<Pair<String, WaterDatabase>>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app.applicationContext
        runBlocking { context.waterPreferencesDataStore.edit { it.clear() } }
    }

    @After
    fun tearDown() {
        createdDbs.forEach { (name, db) ->
            runCatching { db.close() }
            context.deleteDatabase(name)
        }
        createdDbs.clear()
        runBlocking { context.waterPreferencesDataStore.edit { it.clear() } }
    }

    private fun newViewModel(initial: AppState? = null): Pair<AppRepository, AppViewModel> {
        val name = "test_role_login_${UUID.randomUUID()}.db"
        val db = WaterDatabase.buildDiskDatabase(context, name)
        createdDbs += name to db
        val repo = AppRepository(context, db)
        runBlocking {
            repo.load()
            if (initial != null) repo.mutate { initial }
        }
        return repo to AppViewModel(app, repo)
    }

    private fun submitLoginBlocking(vm: AppViewModel, loginId: String, password: String): Pair<String?, String?> {
        val done = AtomicBoolean(false)
        var errOut: String? = "NOT_RUN"
        var routeOut: String? = null
        vm.submitLogin(loginId, password) { err, route ->
            errOut = err
            routeOut = route
            done.set(true)
        }
        val deadline = System.currentTimeMillis() + 10_000L
        while (!done.get()) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() >= deadline) break
            Thread.sleep(20)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("انتهت مهلة submitLogin لـ $loginId", done.get())
        return errOut to routeOut
    }

    @Test(timeout = 25_000)
    fun allNineRolesCanLogInAndReachExpectedLandingRoute() {
        val (_, vm) = newViewModel(initial = seededTestState())

        val devResult = submitLoginBlocking(vm, "DEV@WATER.SYS", "Wm#2026Dev")
        assertNull(devResult.first)
        assertEquals(Routes.DEVELOPER, devResult.second)
        assertEquals(Role.DEVELOPER, vm.role)
        vm.logout()

        val roleCredentials = listOf(
            Role.MANAGER to "0500000001",
            Role.ACCOUNTANT to "0500000002",
            Role.TREASURER to "0500000003",
            Role.OPERATOR to "0500000004",
            Role.AUDITOR to "0500000005",
            Role.STOREKEEPER to "0500000006",
            Role.DISTRIBUTOR to "0500000007",
            Role.BENEFICIARY to "0500000008"
        )

        for ((role, phone) in roleCredentials) {
            val (err, route) = submitLoginBlocking(vm, phone, "123456")
            assertNull("فشل دخول الدور $role: $err", err)
            assertEquals("وجهة غير متوقعة للدور $role", Routes.DASHBOARD, route)
            assertEquals(role, vm.role)
            assertEquals(WELL_ID, vm.wellId)
            assertEquals(Routes.DASHBOARD, landingRoute(vm))
            vm.logout()
        }
    }

    @Test(timeout = 25_000)
    fun managerInviteAcceptAndLoginWorkAcrossPhoneFormatsAndRoomReload() {
        val (repo, vm) = newViewModel()

        // 1) المطوّر ينشئ مؤسسة وبئر ثم دعوة مدير بصيغة مختلفة (صفر بادئ ومسافات وأرقام عربية)
        assertNull(vm.login("dev@water.sys", "Wm#2026Dev"))
        assertNull(vm.createOrganization("مؤسسة الميزان", "MIZAN"))
        val orgId = vm.state.value.organizations.single().id
        assertNull(
            vm.createManagerInvite(
                orgId = orgId,
                wellId = null,
                phone = "0770 880 092",
                allowCreateWell = true,
                managerName = "مدير البئر",
                allowedPermissions = listOf(Perm.MANAGE_INVITES, Perm.MANAGE_BENEFICIARIES)
            )
        )
        val inv = vm.state.value.invitations.single()
        assertEquals("0770880092", inv.phone)
        assertTrue(Perm.MANAGE_WELLS.name in inv.allowedPermissions)
        vm.logout()

        // 2) المدير يقبل الدعوة برمز فيه علامات اتجاه وحروف صغيرة وشرطة طويلة وهاتف بصيغة أخرى
        val messyCode = "\u200E ${inv.code.lowercase().replace('-', '–')} \u200F"
        assertNull(vm.acceptInvite(messyCode, "+967 770 880 092", "مدير جديد", "123456"))

        // 3) إعادة تحميل الحالة من Room للتأكد من حفظ المستخدم والدعوة المقبولة في SQLite
        runBlocking { repo.reloadFromDatabase() }
        val accepted = vm.state.value.invitations.single()
        assertEquals(InviteStatus.ACCEPTED, accepted.status)

        // 4) الدخول بالرقم 770880092 (كما في لقطة الشاشة) أو بأرقام عربية
        val (err1, route1) = submitLoginBlocking(vm, "770880092", "123456")
        assertNull(err1)
        assertEquals(Routes.WELLS, route1)
        assertEquals(Role.MANAGER, vm.role)
        assertTrue(vm.can(Perm.MANAGE_WELLS))
        vm.logout()

        val (err2, route2) = submitLoginBlocking(vm, "٧٧٠٨٨٠٠٩٢", "123456")
        assertNull(err2)
        assertEquals(Routes.WELLS, route2)
    }

    @Test(timeout = 25_000)
    fun legacyStoredPhoneVariantsLoginAndRecoverSuccessfully() {
        val base = seededTestState()
        val legacyMgr = User(
            id = "U-LEGACY-MGR",
            name = "مدير سابق",
            phone = "+967 770 880 092",
            loginId = "0770880092",
            passwordHash = hashPassword("pass999"),
            createdAt = 2L
        )
        val legacyMembership = Membership("M-LEGACY", legacyMgr.id, ORG_ID, WELL_ID, Role.MANAGER, createdAt = 2L)
        val acceptedInv = Invitation(
            id = "INV-LEG",
            code = "INV-MGR-LEG12345",
            phone = "0770880092",
            role = Role.MANAGER,
            orgId = ORG_ID,
            wellId = WELL_ID,
            type = InviteType.EXISTING_WELL,
            status = InviteStatus.ACCEPTED,
            createdAt = 1L,
            expiresAt = Long.MAX_VALUE,
            createdBy = "DEV",
            createdByName = "المطوّر"
        )
        val state = base.copy(
            users = base.users + legacyMgr,
            memberships = base.memberships + legacyMembership,
            invitations = base.invitations + acceptedInv
        )
        val (_, vm) = newViewModel(initial = state)

        val (err, route) = submitLoginBlocking(vm, "770880092", "pass999")
        assertNull(err)
        assertEquals(Routes.DASHBOARD, route)
        assertEquals(Role.MANAGER, vm.role)
        vm.logout()

        // استعادة كلمة المرور عبر الجهاز الموثوق ورمز البئر ثم عبر رمز الدعوة السابق بالرقم 770880092
        assertNull(vm.recoverPasswordOnTrustedDevice("770880092", "W-001", "newPass1"))
        assertNull(vm.login("770880092", "newPass1"))
        vm.logout()

        assertNull(vm.recoverAccess("٧٧٠٨٨٠٠٩٢", "inv-mgr-leg12345", "newPass2"))
        assertNull(vm.login("0770880092", "newPass2"))
    }

    @Test(timeout = 25_000)
    fun beneficiarySelfRegistrationApprovalAndLoginEndToEnd() {
        val base = seededTestState()
        val (_, vm) = newViewModel(initial = base)

        assertNull(vm.submitBeneficiaryRegistration(WELL_ID, "سعيد المستفيد", "٠٧٧١ ٩٩٠ ٠١١", "ben1234"))
        // قبل الاعتماد يظهر سبب واضح مع صيغة الرقم المختصرة
        val pendingMsg = vm.login("771990011", "ben1234")
        assertNotNull(pendingMsg)
        assertTrue(pendingMsg!!.contains("بانتظار اعتماد"))

        // أمين الصندوق يعتمد الطلب
        assertNull(vm.login("0500000003", "123456"))
        val reqId = vm.pendingBeneficiaryRegistrations().single().id
        assertNull(vm.approveBeneficiaryRegistration(reqId))
        vm.logout()

        // المستفيد يدخل بالرقم 771990011 بعد الاعتماد
        val (err, route) = submitLoginBlocking(vm, "771990011", "ben1234")
        assertNull(err)
        assertEquals(Routes.DASHBOARD, route)
        assertEquals(Role.BENEFICIARY, vm.role)
    }
}
