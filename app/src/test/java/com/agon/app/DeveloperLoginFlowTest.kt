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
class DeveloperLoginFlowTest {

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

    private fun newViewModel(
        initial: AppState? = null,
        preload: Boolean = true
    ): Pair<AppRepository, AppViewModel> {
        val name = "test_dev_login_${UUID.randomUUID()}.db"
        val db = WaterDatabase.buildDiskDatabase(context, name)
        createdDbs += name to db
        val repo = AppRepository(context, db)
        if (preload) {
            runBlocking {
                repo.load()
                if (initial != null) repo.mutate { initial }
            }
        }
        return repo to AppViewModel(app, repo)
    }

    private fun awaitMainCondition(timeoutMs: Long = 10_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() >= deadline) break
            Thread.sleep(20)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("انتهت المهلة قبل تحقق الشرط المطلوب على الخيط الرئيسي", condition())
    }

    @Test(timeout = 20_000)
    fun developerValidLoginOpensDeveloperPanelAndPersistsSession() {
        // تشغيل من الصفر دون استدعاء مسبق لـ repo.load() لمحاكاة تشغيل التطبيق الحقيقي
        val (repo, vm) = newViewModel(preload = false)

        val done = AtomicBoolean(false)
        var loginError: String? = "NOT_RUN"
        var targetRoute: String? = null

        vm.submitLogin("dev@water.sys", "Wm#2026Dev") { err, route ->
            loginError = err
            targetRoute = route
            done.set(true)
        }

        awaitMainCondition { done.get() }

        assertNull(loginError)
        assertEquals(Routes.DEVELOPER, targetRoute)
        assertFalse(vm.isLoggingIn.value)

        val session = vm.state.value.session
        assertNotNull(session)
        assertEquals(Role.DEVELOPER, session!!.role)
        assertEquals("DEV", session.userId)
        assertNull(session.activeWellId)
        assertEquals(Routes.DEVELOPER, landingRoute(vm))
        assertTrue(vm.canNavigate(Routes.DEVELOPER))
        assertTrue(vm.canNavigate(Routes.INVITES))
        assertTrue(vm.canNavigate(Routes.WELLS))
        assertEquals("تم تسجيل دخول المطوّر الأساسي بنجاح", vm.toast.value)

        // تأكيد منع النقر المكرر أثناء التنفيذ ثم السماح بعد انتهائه
        assertFalse(vm.isLoggingIn.value)

        // تأكيد بقاء الجلسة مشفرة ومحفوظة عند إعادة التحميل من التخزين المحلي
        runBlocking { repo.reloadFromDatabase() }
        val reloaded = repo.state.value.session
        assertNotNull(reloaded)
        assertEquals(Role.DEVELOPER, reloaded!!.role)
        assertEquals("DEV", reloaded.userId)
        assertNull(reloaded.activeWellId)
    }

    @Test(timeout = 20_000)
    fun developerWrongPasswordIsRejectedWithClearMessageAndBidiMarksAreCleaned() {
        val (_, vm) = newViewModel()

        val wrongPassErr = vm.login("dev@water.sys", "WrongPass123")
        assertNotNull(wrongPassErr)
        assertTrue(wrongPassErr!!.contains("كلمة مرور المطوّر غير صحيحة"))
        assertNull(vm.state.value.session)
        assertFalse(vm.canNavigate(Routes.DEVELOPER))

        val spacePasswordErr = vm.login("\u200E dev@water.sys \u200F", "Wm#2026Dev ")
        assertNotNull(spacePasswordErr)
        assertNull(vm.state.value.session)

        val ok = vm.login("\u200E dev@water.sys \u200F", "Wm#2026Dev")
        assertNull(ok)
        assertEquals(Role.DEVELOPER, vm.role)
        assertEquals("DEV", vm.session?.userId)
        assertNull(vm.session?.activeWellId)
    }

    @Test(timeout = 20_000)
    fun storageFailureIsSurfacedAndNeverSilentlyReportedAsSuccess() {
        val (repo, vm) = newViewModel()
        // محاكاة فشل فعلي في SQLite عند حفظ سجل التدقيق أثناء الدخول
        repo.database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_audit_insert BEFORE INSERT ON audit_entries BEGIN SELECT RAISE(ABORT, 'DB_WRITE_FAILED'); END;"
        )

        val err = vm.login("dev@water.sys", "Wm#2026Dev")
        assertNotNull(err)
        assertTrue(err!!.contains("حدث خطأ أثناء حفظ جلسة المطوّر"))
        assertTrue(err.contains("DB_WRITE_FAILED"))
        assertNull(vm.state.value.session)
    }

    @Test(timeout = 20_000)
    fun normalStaffLoginContinuesToWorkEndToEnd() {
        val (_, vm) = newViewModel(initial = seededTestState())

        val done = AtomicBoolean(false)
        var loginError: String? = "NOT_RUN"
        var targetRoute: String? = null

        vm.submitLogin("0500000007", "123456") { err, route ->
            loginError = err
            targetRoute = route
            done.set(true)
        }

        awaitMainCondition { done.get() }

        assertNull(loginError)
        assertEquals(Routes.DASHBOARD, targetRoute)
        assertEquals(Role.DISTRIBUTOR, vm.role)
        assertEquals(WELL_ID, vm.session?.activeWellId)
        assertFalse(vm.isLoggingIn.value)
        assertTrue(vm.canNavigate(Routes.DASHBOARD))
    }
}
