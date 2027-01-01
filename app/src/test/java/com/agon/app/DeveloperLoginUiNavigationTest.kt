package com.agon.app

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.agon.app.data.AppRepository
import com.agon.app.data.Role
import com.agon.app.data.Routes
import com.agon.app.data.local.WaterDatabase
import com.agon.app.data.local.waterPreferencesDataStore
import com.agon.app.ui.theme.AgonAppTheme
import com.agon.app.viewmodel.AppViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class DeveloperLoginUiNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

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

    private fun newViewModel(): AppViewModel {
        val name = "test_dev_ui_${UUID.randomUUID()}.db"
        val db = WaterDatabase.buildDiskDatabase(context, name)
        createdDbs += name to db
        val repo = AppRepository(context, db)
        runBlocking { repo.load() }
        return AppViewModel(app, repo)
    }

    private fun advanceUi() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.mainClock.advanceTimeBy(100L)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun pumpUntil(timeoutMs: Long = 10_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        advanceUi()
        while (!condition()) {
            if (System.currentTimeMillis() >= deadline) break
            Thread.sleep(20)
            advanceUi()
        }
        assertTrue("انتهت المهلة أثناء انتظار تحديث الواجهة", condition())
    }

    @Test(timeout = 30_000)
    fun clickingLoginButtonWithDeveloperCredentialsNavigatesToDeveloperScreen() {
        composeRule.mainClock.autoAdvance = false
        val vm = newViewModel()
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AgonAppTheme(darkTheme = false) { RootApp(vm) }
            }
        }
        advanceUi()

        composeRule.onNodeWithTag("input_login_id").performScrollTo().performTextInput("dev@water.sys")
        advanceUi()
        composeRule.onNodeWithTag("input_login_password").performScrollTo().performTextInput("Wm#2026Dev")
        advanceUi()
        composeRule.onNodeWithTag("btn_login_submit").performScrollTo().performClick()

        pumpUntil { vm.state.value.session != null && !vm.isLoggingIn.value }

        val session = vm.state.value.session!!
        assertEquals(Role.DEVELOPER, session.role)
        assertEquals("DEV", session.userId)
        assertNull(session.activeWellId)
        assertTrue(vm.canNavigate(Routes.DEVELOPER))

        pumpUntil {
            composeRule.onAllNodesWithText("لوحة المطوّر وإدارة المنصة").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("لوحة المطوّر وإدارة المنصة").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_refresh_cloud_data_role").assertIsDisplayed()
    }

    @Test(timeout = 30_000)
    fun clickingLoginButtonWithWrongPasswordShowsErrorAndStaysOnLoginScreen() {
        composeRule.mainClock.autoAdvance = false
        val vm = newViewModel()
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AgonAppTheme(darkTheme = false) { RootApp(vm) }
            }
        }
        advanceUi()

        composeRule.onNodeWithTag("input_login_id").performScrollTo().performTextInput("dev@water.sys")
        advanceUi()
        composeRule.onNodeWithTag("input_login_password").performScrollTo().performTextInput("WrongPass")
        advanceUi()
        composeRule.onNodeWithTag("btn_login_submit").performScrollTo().performClick()

        pumpUntil {
            !vm.isLoggingIn.value &&
                composeRule.onAllNodesWithTag("login_error_text").fetchSemanticsNodes().isNotEmpty()
        }

        assertNull(vm.state.value.session)
        composeRule.onNodeWithTag("login_error_text").assertIsDisplayed()
        composeRule.onNodeWithText("لوحة المطوّر وإدارة المنصة").assertDoesNotExist()
    }
}
